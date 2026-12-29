package com.xiantrimble.schemabindery.generator;

import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.runtime.Dialect;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.SchemaStore.Location;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Works out what a schema's values can't be.
 *
 * <p>For each kind of JSON value it keeps two answers: whether the schema might accept some values
 * of that kind, and whether it surely accepts all of them. Both are needed because {@code not} turns
 * one into the other. When in doubt, a kind stays possible and isn't sure, so the Java type is never
 * too narrow.
 */
final class Facts {
  /** The kinds of JSON values. Numbers are split, since {@code integer} rules out only some. */
  enum Kind {
    NULL, BOOLEAN, INTEGER, FRACTION, STRING, ARRAY, OBJECT
  }

  /** The kinds a schema might accept, and those it accepts whatever the value. */
  record Of(EnumSet<Kind> possible, EnumSet<Kind> sure) {
    static Of anything() {
      return new Of(EnumSet.allOf(Kind.class), EnumSet.allOf(Kind.class));
    }

    static Of nothing() {
      return new Of(EnumSet.noneOf(Kind.class), EnumSet.noneOf(Kind.class));
    }

    static Of unknown() {
      return new Of(EnumSet.allOf(Kind.class), EnumSet.noneOf(Kind.class));
    }

    Of and(Of other) {
      return new Of(both(possible, other.possible), both(sure, other.sure));
    }

    Of or(Of other) {
      return new Of(either(possible, other.possible), either(sure, other.sure));
    }

    Of not() {
      return new Of(EnumSet.complementOf(sure), EnumSet.complementOf(possible));
    }
  }

  private static final EnumSet<Kind> NUMBERS = EnumSet.of(Kind.INTEGER, Kind.FRACTION);

  /** The kinds that a keyword can turn down some values of. */
  private static final Map<String, EnumSet<Kind>> LIMITS = new HashMap<>();

  static {
    for (String keyword :
        List.of("multipleOf", "minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum")) {
      LIMITS.put(keyword, NUMBERS);
    }
    for (String keyword : List.of("minLength", "maxLength", "pattern")) {
      LIMITS.put(keyword, EnumSet.of(Kind.STRING));
    }
    for (String keyword :
        List.of("items", "prefixItems", "additionalItems", "unevaluatedItems", "contains",
            "minItems", "maxItems", "uniqueItems")) {
      LIMITS.put(keyword, EnumSet.of(Kind.ARRAY));
    }
    for (String keyword :
        List.of("properties", "patternProperties", "additionalProperties", "unevaluatedProperties",
            "required", "minProperties", "maxProperties", "propertyNames", "dependencies",
            "dependentRequired", "dependentSchemas")) {
      LIMITS.put(keyword, EnumSet.of(Kind.OBJECT));
    }
  }

  private final SchemaStore store;
  private final Map<Location, Of> known = new HashMap<>();
  private final Set<Location> open = new HashSet<>();
  private int loops;

  Facts(SchemaStore store) {
    this.store = store;
  }

  Of of(Location schema) {
    Of found = known.get(schema);
    if (found != null) {
      return found;
    }
    if (schema.schema() instanceof Boolean allowed) {
      return allowed ? Of.anything() : Of.nothing();
    }
    if (!open.add(schema)) {
      loops++;
      return Of.unknown();
    }
    int before = loops;
    Of result = compute(schema);
    open.remove(schema);
    if (loops == before) {
      // An answer that ran into itself depends on where the question started. It isn't kept, so
      // the order of questions can't change the output.
      known.put(schema, result);
    }
    return result;
  }

  private Of compute(Location at) {
    Map<String, Object> schema = at.map();
    Dialect dialect = at.dialect();
    Of out = Of.anything();
    for (Location target : references(store, at)) {
      out = out.and(of(target));
    }
    if (referenceStandsAlone(at)) {
      return out;
    }
    if (hasOpenReference(store, at)) {
      out = out.and(Of.unknown());
    }
    if (dialect.validation()) {
      out = out.and(ownValues(schema, dialect));
    }
    if (!dialect.applicators()) {
      return out;
    }
    for (Location branch : list(store, at, "allOf")) {
      out = out.and(of(branch));
    }
    List<Location> any = list(store, at, "anyOf");
    if (!any.isEmpty()) {
      Of union = Of.nothing();
      for (Location branch : any) {
        union = union.or(of(branch));
      }
      out = out.and(union);
    }
    List<Location> one = list(store, at, "oneOf");
    if (!one.isEmpty()) {
      out = out.and(exactlyOne(one));
    }
    Location not = single(store, at, "not");
    if (not != null) {
      out = out.and(of(not).not());
    }
    Location condition = single(store, at, "if");
    if (condition != null) {
      Of when = of(condition);
      Location then = single(store, at, "then");
      Location otherwise = single(store, at, "else");
      Of first = then == null ? Of.anything() : of(then);
      Of second = otherwise == null ? Of.anything() : of(otherwise);
      Of possible = when.and(first).or(when.not().and(second));
      Of sure = when.not().or(first).and(when.or(second));
      out = out.and(new Of(possible.possible, sure.sure));
    }
    return out;
  }

  private Of exactlyOne(List<Location> branches) {
    EnumSet<Kind> possible = EnumSet.noneOf(Kind.class);
    EnumSet<Kind> sure = EnumSet.noneOf(Kind.class);
    for (Kind kind : Kind.values()) {
      int might = 0;
      int will = 0;
      for (Location branch : branches) {
        Of facts = of(branch);
        might += facts.possible.contains(kind) ? 1 : 0;
        will += facts.sure.contains(kind) ? 1 : 0;
      }
      // Two branches that both accept every value of a kind rule that kind out.
      if (might > 0 && will < 2) {
        possible.add(kind);
      }
      if (will == 1 && might == 1) {
        sure.add(kind);
      }
    }
    return new Of(possible, sure);
  }

  private static Of ownValues(Map<String, Object> schema, Dialect dialect) {
    EnumSet<Kind> possible = EnumSet.allOf(Kind.class);
    Object type = schema.get("type");
    if (type instanceof String || type instanceof List) {
      possible.clear();
      List<?> names = type instanceof List<?> list ? list : List.of(type);
      for (Object name : names) {
        possible.addAll(kinds(String.valueOf(name)));
      }
    }
    EnumSet<Kind> sure = EnumSet.copyOf(possible);
    for (Map.Entry<String, EnumSet<Kind>> limit : LIMITS.entrySet()) {
      if (schema.containsKey(limit.getKey())) {
        sure.removeAll(limit.getValue());
      }
    }
    if (schema.get("enum") instanceof List<?> values) {
      limitTo(values, possible, sure);
    }
    if (schema.containsKey("const") && dialect.draft().from(Draft.DRAFT_6)) {
      List<Object> one = new ArrayList<>();
      one.add(schema.get("const"));
      limitTo(one, possible, sure);
    }
    return new Of(possible, sure);
  }

  private static void limitTo(List<?> values, EnumSet<Kind> possible, EnumSet<Kind> sure) {
    EnumSet<Kind> listed = EnumSet.noneOf(Kind.class);
    for (Object value : values) {
      listed.add(kind(value));
      if (value instanceof BigDecimal number && number.signum() == 0) {
        listed.add(Kind.INTEGER);
      }
    }
    possible.retainAll(listed);
    boolean allBooleans = values.contains(true) && values.contains(false);
    sure.removeIf(
        kind ->
            !(kind == Kind.NULL && listed.contains(Kind.NULL)
                || kind == Kind.BOOLEAN && allBooleans));
  }

  static Kind kind(Object value) {
    if (value == null) {
      return Kind.NULL;
    }
    if (value instanceof Boolean) {
      return Kind.BOOLEAN;
    }
    if (value instanceof String) {
      return Kind.STRING;
    }
    if (value instanceof List) {
      return Kind.ARRAY;
    }
    if (value instanceof Map) {
      return Kind.OBJECT;
    }
    return ((BigDecimal) value).stripTrailingZeros().scale() <= 0 ? Kind.INTEGER : Kind.FRACTION;
  }

  private static EnumSet<Kind> kinds(String type) {
    return switch (type) {
      case "null" -> EnumSet.of(Kind.NULL);
      case "boolean" -> EnumSet.of(Kind.BOOLEAN);
      case "integer" -> EnumSet.of(Kind.INTEGER);
      case "number" -> EnumSet.copyOf(NUMBERS);
      case "string" -> EnumSet.of(Kind.STRING);
      case "array" -> EnumSet.of(Kind.ARRAY);
      case "object" -> EnumSet.of(Kind.OBJECT);
      default -> EnumSet.noneOf(Kind.class);
    };
  }

  // What the analysis and the shapes both need to walk a schema.

  static boolean referenceStandsAlone(Location at) {
    return at.dialect().refStandsAlone() && at.map().get("$ref") instanceof String;
  }

  /** The schemas that a schema's references surely lead to. */
  static List<Location> references(SchemaStore store, Location at) {
    List<Location> out = new ArrayList<>();
    if (at.map().get("$ref") instanceof String reference) {
      out.add(store.resolve(at, reference));
    }
    String dynamic = dynamicReference(at);
    if (dynamic != null) {
      List<Location> targets = store.dynamicTargets(at, dynamic);
      if (targets.size() == 1) {
        out.add(targets.get(0));
      }
    }
    return out;
  }

  /** True when a dynamic reference could lead to more than one place. */
  static boolean hasOpenReference(SchemaStore store, Location at) {
    String dynamic = dynamicReference(at);
    return dynamic != null && store.dynamicTargets(at, dynamic).size() > 1;
  }

  private static String dynamicReference(Location at) {
    Draft draft = at.dialect().draft();
    String keyword =
        draft == Draft.DRAFT_2020_12
            ? "$dynamicRef"
            : draft == Draft.DRAFT_2019_09 ? "$recursiveRef" : "";
    return at.map().get(keyword) instanceof String reference ? reference : null;
  }

  static Location single(SchemaStore store, Location at, String keyword) {
    Object value = at.map().get(keyword);
    return at.map().containsKey(keyword)
            && at.dialect().holds(keyword, value) == Dialect.Holds.SCHEMA
        ? store.child(at, "/" + Dialect.escape(keyword))
        : null;
  }

  static List<Location> list(SchemaStore store, Location at, String keyword) {
    List<Location> out = new ArrayList<>();
    if (at.map().get(keyword) instanceof List<?> values
        && at.dialect().holds(keyword, values) == Dialect.Holds.SCHEMAS) {
      for (int i = 0; i < values.size(); i++) {
        if (values.get(i) instanceof Map || values.get(i) instanceof Boolean) {
          out.add(store.child(at, "/" + keyword + "/" + i));
        }
      }
    }
    return out;
  }

  static Map<String, Location> named(SchemaStore store, Location at, String keyword) {
    Map<String, Location> out = new java.util.LinkedHashMap<>();
    if (at.map().get(keyword) instanceof Map<?, ?> values
        && at.dialect().holds(keyword, values) == Dialect.Holds.NAMED_SCHEMAS) {
      for (Map.Entry<?, ?> entry : values.entrySet()) {
        if (entry.getValue() instanceof Map || entry.getValue() instanceof Boolean) {
          String name = (String) entry.getKey();
          out.put(name, store.child(at, "/" + keyword + "/" + Dialect.escape(name)));
        }
      }
    }
    return out;
  }

  private static EnumSet<Kind> both(EnumSet<Kind> a, EnumSet<Kind> b) {
    EnumSet<Kind> out = EnumSet.copyOf(a);
    out.retainAll(b);
    return out;
  }

  private static EnumSet<Kind> either(EnumSet<Kind> a, EnumSet<Kind> b) {
    EnumSet<Kind> out = EnumSet.copyOf(a);
    out.addAll(b);
    return out;
  }
}
