package com.xiantrimble.schemabindery.runtime;

import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.runtime.SchemaStore.Location;
import com.xiantrimble.schemabindery.runtime.SchemaStore.Resource;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Checks JSON values against the schemas of a store.
 *
 * <p>Every schema is checked by the rules of its own version, also when a reference crosses from
 * one version to another. Safe to use from several threads.
 */
public final class Validator {
  private static final int MAX_DEPTH = 500;

  private final SchemaStore store;
  private final boolean evaluates;
  private final Map<Location, Node> nodes = new ConcurrentHashMap<>();

  /** Creates a validator. Add all documents to the store first. */
  public Validator(SchemaStore store) {
    this.store = store;
    this.evaluates = store.usesUnevaluated();
  }

  /** Lists the rules a value breaks. The list is empty if it breaks none. */
  public List<Violation> validate(Location schema, Object value) {
    List<Violation> violations = new ArrayList<>();
    boolean ok = check(schema, value, new Run(violations));
    if (!ok && violations.isEmpty()) {
      violations.add(new Violation("", schema.toString(), "doesn't match the schema", null));
    }
    return ok ? List.of() : violations;
  }

  /** Lists the rules that a part of a value breaks, given the schemas that apply around it. */
  List<Violation> validate(Location schema, Object value, List<Location> around) {
    List<Violation> violations = new ArrayList<>();
    Run run = new Run(violations);
    for (Location outer : around) {
      run.scope.add(outer.resource);
    }
    return check(schema, value, run) ? List.of() : violations;
  }

  /** Says whether a value matches a schema. */
  public boolean isValid(Location schema, Object value) {
    return check(schema, value, new Run(null));
  }

  /**
   * Says whether a part of a value matches a schema, given the schemas that apply around it, from
   * the outside in. Dynamic references look through those.
   */
  boolean isValid(Location schema, Object value, List<Location> around) {
    Run run = new Run(null);
    for (Location outer : around) {
      run.scope.add(outer.resource);
    }
    return check(schema, value, run);
  }

  private boolean check(Location schema, Object value, Run run) {
    return node(schema).test(value, "", run, null);
  }

  /** What one check carries along. */
  private static final class Run {
    /** Where to put messages, or null when only the answer matters. */
    List<Violation> violations;

    /** The resources entered so far, which dynamic references look through. */
    final List<Resource> scope = new ArrayList<>();

    int depth;

    Run(List<Violation> violations) {
      this.violations = violations;
    }
  }

  /** The parts of an object or array that some rule has looked at. */
  private static final class Seen {
    Set<String> properties = new HashSet<>();
    BitSet items = new BitSet();

    void add(Seen other) {
      properties.addAll(other.properties);
      items.or(other.items);
    }
  }

  @FunctionalInterface
  private interface Check {
    boolean test(Object value, String at, Run run, Seen seen);
  }

  private Node node(Location location) {
    Node node = nodes.get(location);
    if (node == null) {
      node = new Node(location);
      Node before = nodes.putIfAbsent(location, node);
      node = before == null ? node : before;
    }
    return node;
  }

  private final class Node {
    private final Location location;
    private volatile List<Check> checks;

    Node(Location location) {
      this.location = location;
    }

    boolean test(Object value, String at, Run run, Seen seen) {
      if (location.schema() instanceof Boolean allowed) {
        return allowed || fail(run, at, location, "", "isn't allowed here", null);
      }
      if (++run.depth > MAX_DEPTH) {
        throw new JsonException("The check at " + location + " goes round in circles or too deep");
      }
      List<Check> all = checks;
      if (all == null) {
        all = new Compiler(location).compile();
        checks = all;
      }
      boolean entered =
          run.scope.isEmpty() || run.scope.get(run.scope.size() - 1) != location.resource;
      if (entered) {
        run.scope.add(location.resource);
      }
      // Checks on what is left over need to know what the other rules looked at.
      Seen own = evaluates ? new Seen() : null;
      boolean ok = true;
      for (Check check : all) {
        if (!check.test(value, at, run, own)) {
          ok = false;
          if (run.violations == null) {
            break;
          }
        }
      }
      if (ok && seen != null) {
        seen.add(own);
      }
      if (entered) {
        run.scope.remove(run.scope.size() - 1);
      }
      run.depth--;
      return ok;
    }

    /** Tests without reporting, for rules where a failure can be fine. */
    boolean quiet(Object value, String at, Run run, Seen seen) {
      List<Violation> before = run.violations;
      run.violations = null;
      try {
        return test(value, at, run, seen);
      } finally {
        run.violations = before;
      }
    }
  }

  private static boolean fail(
      Run run, String at, Location schema, String rule, String message, String missing) {
    if (run.violations != null) {
      run.violations.add(new Violation(at, schema + rule, message, missing));
    }
    return false;
  }

  /** Turns one schema into checks, by the rules of its version. */
  private final class Compiler {
    private final Location location;
    private final Map<String, Object> schema;
    private final Dialect dialect;
    private final List<Check> checks = new ArrayList<>();

    Compiler(Location location) {
      this.location = location;
      this.schema = location.map();
      this.dialect = location.dialect();
    }

    List<Check> compile() {
      if (schema.get("$ref") instanceof String reference) {
        Location target = store.resolve(location, reference);
        checks.add((value, at, run, seen) -> node(target).test(value, at, run, seen));
        if (dialect.refStandsAlone()) {
          return checks;
        }
      }
      dynamicReferences();
      if (dialect.validation()) {
        anyValue();
        numbers();
        strings();
      }
      if (dialect.applicators()) {
        combinations();
      }
      arrays();
      objects();
      if (dialect.unevaluated() && dialect.from(Draft.DRAFT_2019_09)) {
        leftovers();
      }
      return checks;
    }

    private boolean fail(Run run, String at, String keyword, String message) {
      return Validator.fail(run, at, location, "/" + Dialect.escape(keyword), message, null);
    }

    private Node sub(String... tokens) {
      StringBuilder pointer = new StringBuilder();
      for (String token : tokens) {
        pointer.append('/').append(Dialect.escape(token));
      }
      return node(store.child(location, pointer.toString()));
    }

    private boolean isSchema(String keyword) {
      return schema.containsKey(keyword)
          && dialect.holds(keyword, schema.get(keyword)) == Dialect.Holds.SCHEMA;
    }

    private List<Node> list(String keyword) {
      List<Object> all = Json.array(schema.get(keyword));
      if (all == null || dialect.holds(keyword, all) != Dialect.Holds.SCHEMAS) {
        return null;
      }
      List<Node> out = new ArrayList<>();
      for (int i = 0; i < all.size(); i++) {
        out.add(sub(keyword, Integer.toString(i)));
      }
      return out;
    }

    private Map<String, Node> named(String keyword) {
      Map<String, Object> all = Json.object(schema.get(keyword));
      if (all == null || dialect.holds(keyword, all) != Dialect.Holds.NAMED_SCHEMAS) {
        return Map.of();
      }
      Map<String, Node> out = new LinkedHashMap<>();
      all.forEach(
          (name, value) -> {
            if (Dialect.isSchema(value)) {
              out.put(name, sub(keyword, name));
            }
          });
      return out;
    }

    private void dynamicReferences() {
      if (dialect.from(Draft.DRAFT_2020_12)) {
        if (schema.get("$dynamicRef") instanceof String reference) {
          Location start = store.resolve(location, reference);
          String name = Uris.fragment(reference);
          boolean dynamic = SchemaStore.isDynamicTarget(start, name);
          checks.add(
              (value, at, run, seen) -> {
                Location target = start;
                if (dynamic) {
                  for (Resource resource : run.scope) {
                    Location found = resource.dynamicAnchors.get(name);
                    if (found != null) {
                      target = found;
                      break;
                    }
                  }
                }
                return node(target).test(value, at, run, seen);
              });
        }
      } else if (dialect.from(Draft.DRAFT_2019_09)
          && schema.get("$recursiveRef") instanceof String reference) {
        Location start = store.resolve(location, reference);
        checks.add(
            (value, at, run, seen) -> {
              Location target = start;
              if (start.resource.recursiveAnchor) {
                for (Resource resource : run.scope) {
                  if (resource.recursiveAnchor) {
                    target = resource.root;
                    break;
                  }
                }
              }
              return node(target).test(value, at, run, seen);
            });
      }
    }

    private void anyValue() {
      Object type = schema.get("type");
      List<String> types = new ArrayList<>();
      if (type instanceof String name) {
        types.add(name);
      } else if (type instanceof List<?> names) {
        names.forEach(name -> types.add(String.valueOf(name)));
      }
      if (!types.isEmpty()) {
        boolean wholeDecimals = dialect.from(Draft.DRAFT_6);
        checks.add(
            (value, at, run, seen) -> {
              String actual = Json.typeName(value);
              for (String wanted : types) {
                if (wanted.equals(actual)
                    || wanted.equals("integer") && isInteger(value, wholeDecimals)) {
                  return true;
                }
              }
              return fail(run, at, "type",
                  "is " + word(actual) + ", not " + String.join(" or ", types.stream()
                      .map(Validator::word).toList()));
            });
      }
      if (schema.get("enum") instanceof List<?> allowed) {
        checks.add(
            (value, at, run, seen) -> {
              for (Object option : allowed) {
                if (Json.equal(option, value)) {
                  return true;
                }
              }
              return fail(run, at, "enum", "isn't one of " + shorten(Json.write(allowed)));
            });
      }
      if (schema.containsKey("const") && dialect.from(Draft.DRAFT_6)) {
        Object wanted = schema.get("const");
        checks.add(
            (value, at, run, seen) ->
                Json.equal(wanted, value)
                    || fail(run, at, "const", "isn't " + shorten(Json.write(wanted))));
      }
    }

    private void numbers() {
      if (schema.get("multipleOf") instanceof BigDecimal divisor && divisor.signum() != 0) {
        checks.add(
            (value, at, run, seen) ->
                !(value instanceof Number number)
                    || isMultiple(Json.decimal(number), divisor)
                    || fail(run, at, "multipleOf", "isn't a multiple of " + divisor));
      }
      bound("minimum", "exclusiveMinimum", 1);
      bound("maximum", "exclusiveMaximum", -1);
    }

    private void bound(String keyword, String exclusiveKeyword, int side) {
      boolean flag = dialect.draft() == Draft.DRAFT_4;
      if (schema.get(keyword) instanceof BigDecimal limit) {
        boolean exclusive = flag && Boolean.TRUE.equals(schema.get(exclusiveKeyword));
        checks.add(limit(keyword, limit, exclusive, side));
      }
      if (!flag && schema.get(exclusiveKeyword) instanceof BigDecimal limit) {
        checks.add(limit(exclusiveKeyword, limit, true, side));
      }
    }

    private Check limit(String keyword, BigDecimal limit, boolean exclusive, int side) {
      String message =
          "must be " + (side > 0 ? "more than " : "less than ") + (exclusive ? "" : "or equal to ")
              + limit;
      return (value, at, run, seen) -> {
        if (!(value instanceof Number number)) {
          return true;
        }
        int compared = Json.decimal(number).compareTo(limit) * side;
        return compared > 0 || compared == 0 && !exclusive || fail(run, at, keyword, message);
      };
    }

    private void strings() {
      Integer min = count("minLength");
      Integer max = count("maxLength");
      if (min != null || max != null) {
        checks.add(
            (value, at, run, seen) -> {
              if (!(value instanceof String text)) {
                return true;
              }
              int length = text.codePointCount(0, text.length());
              return size(length, min, max, "Length", "character", at, run);
            });
      }
      if (schema.get("pattern") instanceof String regex) {
        Pattern pattern = Patterns.compile(regex);
        checks.add(
            (value, at, run, seen) ->
                !(value instanceof String text)
                    || pattern.matcher(text).find()
                    || fail(run, at, "pattern", "doesn't match " + regex));
      }
    }

    /** Reads a limit on a size. It may be written {@code 2.0}, and may be too large to matter. */
    private Integer count(String keyword) {
      if (!(schema.get(keyword) instanceof BigDecimal number)) {
        return null;
      }
      return number.min(BigDecimal.valueOf(Integer.MAX_VALUE)).intValue();
    }

    private boolean size(
        int size, Integer min, Integer max, String keyword, String unit, String at, Run run) {
      if (min != null && size < min) {
        return fail(run, at, "min" + keyword,
            "has " + plural(size, unit) + " and needs at least " + min);
      }
      if (max != null && size > max) {
        return fail(run, at, "max" + keyword,
            "has " + plural(size, unit) + " and may have at most " + max);
      }
      return true;
    }

    private void combinations() {
      List<Node> all = list("allOf");
      if (all != null) {
        checks.add(
            (value, at, run, seen) -> {
              boolean ok = true;
              for (Node node : all) {
                ok &= node.test(value, at, run, seen);
              }
              return ok;
            });
      }
      List<Node> any = list("anyOf");
      if (any != null) {
        checks.add(
            (value, at, run, seen) -> {
              boolean ok = false;
              for (Node node : any) {
                ok |= node.quiet(value, at, run, seen);
                if (ok && seen == null) {
                  return true;
                }
              }
              return ok || fail(run, at, "anyOf", "matches none of the " + any.size() + " options");
            });
      }
      List<Node> one = list("oneOf");
      if (one != null) {
        checks.add(
            (value, at, run, seen) -> {
              int matches = 0;
              for (Node node : one) {
                if (node.quiet(value, at, run, seen) && ++matches > 1) {
                  return fail(run, at, "oneOf", "matches more than one option");
                }
              }
              return matches == 1
                  || fail(run, at, "oneOf", "matches none of the " + one.size() + " options");
            });
      }
      if (isSchema("not")) {
        Node not = sub("not");
        checks.add(
            (value, at, run, seen) ->
                !not.quiet(value, at, run, null)
                    || fail(run, at, "not", "matches a schema that it must not"));
      }
      if (isSchema("if")) {
        Node condition = sub("if");
        Node then = isSchema("then") ? sub("then") : null;
        Node otherwise = isSchema("else") ? sub("else") : null;
        checks.add(
            (value, at, run, seen) -> {
              Node next = condition.quiet(value, at, run, seen) ? then : otherwise;
              return next == null || next.test(value, at, run, seen);
            });
      }
    }

    private void arrays() {
      if (dialect.validation()) {
        Integer min = count("minItems");
        Integer max = count("maxItems");
        if (min != null || max != null) {
          checks.add(
              (value, at, run, seen) ->
                  !(value instanceof List<?> list)
                      || size(list.size(), min, max, "Items", "item", at, run));
        }
        if (Boolean.TRUE.equals(schema.get("uniqueItems"))) {
          checks.add(
              (value, at, run, seen) -> {
                if (!(value instanceof List<?> list)) {
                  return true;
                }
                Set<String> before = new HashSet<>();
                for (Object item : list) {
                  if (!before.add(Json.normalize(item))) {
                    return fail(run, at, "uniqueItems", "holds the same item twice");
                  }
                }
                return true;
              });
        }
      }
      if (!dialect.applicators()) {
        return;
      }
      List<Node> prefix = list(dialect.from(Draft.DRAFT_2020_12) ? "prefixItems" : "items");
      Node rest = null;
      if (isSchema("items")) {
        rest = sub("items");
      } else if (prefix != null && isSchema("additionalItems")) {
        rest = sub("additionalItems");
      }
      if (prefix != null || rest != null) {
        List<Node> first = prefix == null ? List.of() : prefix;
        Node others = rest;
        checks.add(
            (value, at, run, seen) -> {
              if (!(value instanceof List<?> list)) {
                return true;
              }
              boolean ok = true;
              for (int i = 0; i < list.size(); i++) {
                Node node = i < first.size() ? first.get(i) : others;
                if (node != null) {
                  ok &= node.test(list.get(i), at + "/" + i, run, null);
                  if (seen != null) {
                    seen.items.set(i);
                  }
                }
              }
              return ok;
            });
      }
      if (isSchema("contains")) {
        Node contains = sub("contains");
        boolean counted = dialect.from(Draft.DRAFT_2019_09) && dialect.validation();
        Integer min = counted ? count("minContains") : null;
        Integer max = counted ? count("maxContains") : null;
        // Matches count as looked at from 2020-12 on.
        boolean marks = dialect.from(Draft.DRAFT_2020_12);
        checks.add(
            (value, at, run, seen) -> {
              if (!(value instanceof List<?> list)) {
                return true;
              }
              int found = 0;
              for (int i = 0; i < list.size(); i++) {
                if (contains.quiet(list.get(i), at + "/" + i, run, null)) {
                  found++;
                  if (marks && seen != null) {
                    seen.items.set(i);
                  }
                }
              }
              if (found < (min == null ? 1 : min)) {
                return fail(run, at, "contains",
                    "has " + found + " matching items and needs at least " + (min == null ? 1 : min));
              }
              return max == null || found <= max
                  || fail(run, at, "maxContains",
                      "has " + found + " matching items and may have at most " + max);
            });
      }
    }

    private void objects() {
      if (dialect.validation()) {
        Integer min = count("minProperties");
        Integer max = count("maxProperties");
        if (min != null || max != null) {
          checks.add(
              (value, at, run, seen) ->
                  !(value instanceof Map<?, ?> map)
                      || size(map.size(), min, max, "Properties", "property", at, run));
        }
        if (schema.get("required") instanceof List<?> names) {
          checks.add(
              (value, at, run, seen) ->
                  !(value instanceof Map<?, ?> map)
                      || hasAll(map, names, at, run, "required"));
        }
        if (dialect.from(Draft.DRAFT_2019_09)
            && schema.get("dependentRequired") instanceof Map<?, ?> names) {
          dependent("dependentRequired", names);
        }
      }
      if (!dialect.applicators()) {
        return;
      }
      if (schema.get("dependencies") instanceof Map<?, ?> names) {
        // Replaced in 2019-09. The later versions let implementations go on honoring it, and a
        // schema that still has it most likely means it.
        dependent("dependencies", names);
        dependentSchemas(named("dependencies"));
      }
      dependentSchemas(named("dependentSchemas"));
      members();
      if (isSchema("propertyNames")) {
        Node names = sub("propertyNames");
        checks.add(
            (value, at, run, seen) -> {
              if (!(value instanceof Map<?, ?> map)) {
                return true;
              }
              boolean ok = true;
              for (Object name : map.keySet()) {
                if (!names.quiet(name, at, run, null)) {
                  ok = fail(run, at, "propertyNames", "has a name that isn't allowed: " + name);
                }
              }
              return ok;
            });
      }
    }

    private boolean hasAll(Map<?, ?> map, List<?> names, String at, Run run, String keyword) {
      boolean ok = true;
      for (Object name : names) {
        if (!map.containsKey(name)) {
          ok =
              Validator.fail(
                  run, at, location, "/" + keyword, "has no \"" + name + "\"", (String) name);
        }
      }
      return ok;
    }

    private void dependent(String keyword, Map<?, ?> all) {
      Map<String, List<?>> names = new HashMap<>();
      all.forEach(
          (name, needs) -> {
            if (needs instanceof List<?> list) {
              names.put((String) name, list);
            } else if (needs instanceof String one) {
              names.put((String) name, List.of(one));
            }
          });
      if (names.isEmpty()) {
        return;
      }
      checks.add(
          (value, at, run, seen) -> {
            if (!(value instanceof Map<?, ?> map)) {
              return true;
            }
            boolean ok = true;
            for (Map.Entry<String, List<?>> entry : names.entrySet()) {
              if (map.containsKey(entry.getKey())) {
                ok &= hasAll(map, entry.getValue(), at, run, keyword);
              }
            }
            return ok;
          });
    }

    private void dependentSchemas(Map<String, Node> all) {
      if (all.isEmpty()) {
        return;
      }
      checks.add(
          (value, at, run, seen) -> {
            if (!(value instanceof Map<?, ?> map)) {
              return true;
            }
            boolean ok = true;
            for (Map.Entry<String, Node> entry : all.entrySet()) {
              if (map.containsKey(entry.getKey())) {
                ok &= entry.getValue().test(value, at, run, seen);
              }
            }
            return ok;
          });
    }

    private void members() {
      Map<String, Node> properties = named("properties");
      Map<Pattern, Node> patterns = new LinkedHashMap<>();
      named("patternProperties")
          .forEach((regex, node) -> patterns.put(Patterns.compile(regex), node));
      Node others = isSchema("additionalProperties") ? sub("additionalProperties") : null;
      if (properties.isEmpty() && patterns.isEmpty() && others == null) {
        return;
      }
      checks.add(
          (value, at, run, seen) -> {
            if (!(value instanceof Map<?, ?> map)) {
              return true;
            }
            boolean ok = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
              String name = (String) entry.getKey();
              String inner = at + "/" + Dialect.escape(name);
              boolean known = false;
              Node property = properties.get(name);
              if (property != null) {
                known = true;
                ok &= property.test(entry.getValue(), inner, run, null);
              }
              for (Map.Entry<Pattern, Node> pattern : patterns.entrySet()) {
                if (pattern.getKey().matcher(name).find()) {
                  known = true;
                  ok &= pattern.getValue().test(entry.getValue(), inner, run, null);
                }
              }
              if (!known && others != null) {
                known = true;
                ok &= others.test(entry.getValue(), inner, run, null);
              }
              if (known && seen != null) {
                seen.properties.add(name);
              }
            }
            return ok;
          });
    }

    private void leftovers() {
      if (isSchema("unevaluatedItems")) {
        Node node = sub("unevaluatedItems");
        checks.add(
            (value, at, run, seen) -> {
              if (!(value instanceof List<?> list)) {
                return true;
              }
              boolean ok = true;
              for (int i = 0; i < list.size(); i++) {
                if (!seen.items.get(i)) {
                  ok &= node.test(list.get(i), at + "/" + i, run, null);
                  seen.items.set(i);
                }
              }
              return ok;
            });
      }
      if (isSchema("unevaluatedProperties")) {
        Node node = sub("unevaluatedProperties");
        checks.add(
            (value, at, run, seen) -> {
              if (!(value instanceof Map<?, ?> map)) {
                return true;
              }
              boolean ok = true;
              for (Map.Entry<?, ?> entry : map.entrySet()) {
                String name = (String) entry.getKey();
                if (seen.properties.add(name)) {
                  ok &= node.test(entry.getValue(), at + "/" + Dialect.escape(name), run, null);
                }
              }
              return ok;
            });
      }
    }
  }

  static boolean isInteger(Object value, boolean wholeDecimals) {
    if (!(value instanceof Number number)) {
      return false;
    }
    BigDecimal decimal = Json.decimal(number);
    return decimal.scale() <= 0
        || wholeDecimals && decimal.stripTrailingZeros().scale() <= 0;
  }

  /** Whether a number is a multiple of another, in little time for any exponent. */
  static boolean isMultiple(BigDecimal number, BigDecimal divisor) {
    long shift = (long) divisor.scale() - number.scale();
    if (Math.abs(shift) < 100) {
      return number.remainder(divisor).signum() == 0;
    }
    // Written out, 1e1000000000 would have a billion digits. What is left over can do without them.
    BigInteger digits = number.unscaledValue();
    BigInteger by = divisor.unscaledValue().abs();
    if (shift > 0) {
      BigInteger power = BigInteger.TEN.modPow(BigInteger.valueOf(shift), by);
      return digits.multiply(power).mod(by).signum() == 0;
    }
    // The divisor's zeros have to be among the number's digits.
    return digits.signum() == 0
        || -shift < number.precision()
            && digits.mod(by.multiply(BigInteger.TEN.pow((int) -shift))).signum() == 0;
  }

  /** A JSON type with its article. */
  static String word(String type) {
    return switch (type) {
      case "null" -> "null";
      case "integer", "array", "object" -> "an " + type;
      default -> "a " + type;
    };
  }

  private static String plural(int count, String unit) {
    return count == 1
        ? "1 " + unit
        : count + " " + (unit.equals("property") ? "properties" : unit + "s");
  }

  private static String shorten(String text) {
    return text.length() <= 200 ? text : text.substring(0, 200) + "...";
  }
}
