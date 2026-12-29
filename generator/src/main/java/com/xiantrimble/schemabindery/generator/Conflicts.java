package com.xiantrimble.schemabindery.generator;

import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.generator.Facts.Kind;
import com.xiantrimble.schemabindery.runtime.Dialect;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.Patterns;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.SchemaStore.Location;
import com.xiantrimble.schemabindery.runtime.Validator;
import com.xiantrimble.schemabindery.runtime.Violation;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Finds schemas that nothing can match, and properties that can never be there.
 *
 * <p>It reports only what is certain. Two patterns that exclude each other, for example, go
 * unnoticed. It also leaves alone what looks deliberate: a schema that is simply {@code false}, and
 * anything under a {@code not} or an {@code if}.
 */
final class Conflicts {
  /** How many alternatives inside alternatives are followed. */
  private static final int MAX_NESTING = 3;

  private final SchemaStore store;
  private final Facts facts;
  private final Validator validator;
  private final List<Conflict> found = new ArrayList<>();

  private final Map<List<Location>, Reason> known = new HashMap<>();
  private final Set<List<Location>> open = new HashSet<>();

  /** What each schema says about the properties of an object. */
  private final Map<Location, Properties> properties = new HashMap<>();

  /** Counts answers that were cut short, which only hold for the question that led there. */
  private int guesses;

  Conflicts(SchemaStore store) {
    this.store = store;
    this.facts = new Facts(store);
    this.validator = new Validator(store);
  }

  /**
   * Why nothing matches.
   *
   * @param deliberate true if a schema just says {@code false}
   */
  private record Reason(String text, List<String> places, boolean deliberate) {
    static Reason of(String text, String... places) {
      return new Reason(text, List.of(places), false);
    }

    Reason with(String before, String... more) {
      List<String> all = new ArrayList<>(List.of(more));
      all.addAll(places);
      return new Reason(before + text, all.stream().distinct().toList(), false);
    }
  }

  /** All conflicts, in the order of the documents and of the places in them. */
  List<Conflict> find() {
    store.documents().stream()
        .filter(document -> !document.metaschema())
        .sorted(Comparator.comparing(SchemaStore.Document::uri))
        .forEach(document -> visit(document.location(), false));
    return List.copyOf(found);
  }

  /** Looks at a schema and at those in it. */
  private void visit(Location at, boolean optionalProperty) {
    if (at.map() == null) {
      return;
    }
    Reason reason = reason(List.of(at));
    if (reason != null && !reason.deliberate() && !inherited(at)) {
      Conflict.Kind kind = optionalProperty ? Conflict.Kind.PROPERTY : Conflict.Kind.SCHEMA;
      found.add(new Conflict(kind, at.toString(), null, reason.text(), reason.places()));
    }
    if (reason == null) {
      properties(at);
    }
    at.dialect().children(at.map()).stream()
        .filter(child -> !child.keyword().equals("not") && !child.keyword().equals("if"))
        .sorted(Comparator.comparing(Dialect.Child::pointer))
        .forEach(
            child ->
                visit(
                    store.child(at, child.pointer()),
                    child.keyword().equals("properties") && reason == null));
  }

  /** The schemas that a schema surely includes as they are. */
  private List<Location> included(Location at) {
    List<Location> out = new ArrayList<>(Facts.references(store, at));
    if (!Facts.referenceStandsAlone(at)) {
      out.addAll(Facts.list(store, at, "allOf"));
    }
    return out;
  }

  /** True if one of the schemas that this one includes has the conflict already. */
  private boolean inherited(Location at) {
    return included(at).stream()
        .map(part -> reason(List.of(part)))
        .anyMatch(reason -> reason != null && !reason.deliberate());
  }

  /** Reports the optional properties that no value fits, where the schema itself has no conflict. */
  private void properties(Location at) {
    List<Location> parts = together(List.of(at));
    Set<String> names = new TreeSet<>();
    parts.forEach(part -> names.addAll(Facts.named(store, part, "properties").keySet()));
    // Several properties can be shut out by the same rule.
    Map<String, List<String>> shutOut = new TreeMap<>();
    if (parts.size() < 2 && !at.map().containsKey("patternProperties")) {
      return;
    }
    List<List<Location>> included =
        included(at).stream().map(part -> together(List.of(part))).toList();
    for (String name : names) {
      List<Location> rules = rules(parts, name);
      Reason reason = rules.size() < 2 ? null : reason(rules);
      if (reason == null
          || rules.stream().anyMatch(rule -> !isClosing(rule) && reason(List.of(rule)) != null)
          || included.stream()
              .map(inside -> rules(inside, name))
              .anyMatch(
                  inner ->
                      !inner.stream().allMatch(Conflicts::isClosing) && reason(inner) != null)) {
        continue;
      }
      if (reason.deliberate()) {
        String closing =
            rules.stream().filter(Conflicts::isClosing).map(Location::toString).findFirst().orElseThrow();
        shutOut.computeIfAbsent(closing, key -> new ArrayList<>()).add(name);
      } else {
        found.add(
            new Conflict(
                Conflict.Kind.PROPERTY, at.toString(), name, reason.text(), reason.places()));
      }
    }
    shutOut.forEach(
        (closing, shut) -> {
          for (String name : shut) {
            String described =
                rules(parts, name).stream()
                    .filter(rule -> !isClosing(rule))
                    .map(Location::toString)
                    .findFirst()
                    .orElse(at.toString());
            found.add(
                new Conflict(
                    Conflict.Kind.PROPERTY,
                    at.toString(),
                    name,
                    "It is described at " + described + ", and " + closing + " allows no such property.",
                    List.of(described, closing)));
          }
        });
  }

  private static boolean isClosing(Location rule) {
    return Boolean.FALSE.equals(rule.schema()) && rule.pointer().endsWith("/additionalProperties");
  }

  // Why nothing matches several schemas at once

  private Reason reason(List<Location> schemas) {
    return reason(schemas, 0);
  }

  private Reason reason(List<Location> schemas, int nesting) {
    if (schemas.isEmpty()) {
      return null;
    }
    if (known.containsKey(schemas)) {
      return known.get(schemas);
    }
    if (!open.add(schemas)) {
      guesses++;
      return null;
    }
    int before = guesses;
    Reason out = compute(schemas, nesting);
    open.remove(schemas);
    if (out != null || guesses == before) {
      known.put(schemas, out);
    }
    return out;
  }

  private Reason compute(List<Location> schemas, int nesting) {
    List<Location> parts = new ArrayList<>();
    for (Location part : together(schemas)) {
      if (part.map() == null || rulesOutEverything(part)) {
        return new Reason(
            "There is no value that " + part + " allows.", List.of(part.toString()), true);
      }
      parts.add(part);
    }
    EnumSet<Kind> kinds = EnumSet.allOf(Kind.class);
    Reason reason = types(parts, kinds);
    if (reason != null) {
      return reason;
    }
    Map<Location, List<?>> lists = lists(parts);
    if (!lists.isEmpty()) {
      reason = values(schemas, lists);
    } else {
      reason = limits(parts, kinds);
    }
    return reason != null ? reason : alternatives(schemas, parts, nesting);
  }

  /** The schemas that all apply when these do, with {@code false} among them. */
  private List<Location> together(Collection<Location> schemas) {
    Set<Location> out = new LinkedHashSet<>();
    Set<Location> seen = new HashSet<>();
    schemas.forEach(schema -> collect(schema, out, seen));
    return List.copyOf(out);
  }

  private void collect(Location schema, Set<Location> out, Set<Location> seen) {
    if (!seen.add(schema) || Boolean.TRUE.equals(schema.schema())) {
      return;
    }
    if (schema.map() == null) {
      out.add(schema);
      return;
    }
    if (!Facts.referenceStandsAlone(schema)
        && schema.dialect().validation()
        && schema.dialect().applicators()) {
      out.add(schema);
    }
    included(schema).forEach(part -> collect(part, out, seen));
  }

  private boolean rulesOutEverything(Location part) {
    Location not = Facts.single(store, part, "not");
    return not != null
        && (Boolean.TRUE.equals(not.schema()) || not.map() != null && not.map().isEmpty());
  }

  private static String place(Location part, String keyword) {
    return part + "/" + Dialect.escape(keyword);
  }

  // Types

  /** Leaves the kinds that every {@code type} allows and no {@code not} surely rules out. */
  private Reason types(List<Location> parts, EnumSet<Kind> kinds) {
    Map<String, EnumSet<Kind>> limits = new LinkedHashMap<>();
    Map<String, String> words = new HashMap<>();
    for (Location part : parts) {
      Object type = part.map().get("type");
      List<?> names = type instanceof List<?> list ? list : type instanceof String ? List.of(type) : null;
      if (names != null) {
        EnumSet<Kind> allowed = EnumSet.noneOf(Kind.class);
        names.forEach(name -> allowed.addAll(Facts.kinds(String.valueOf(name))));
        limits.put(place(part, "type"), allowed);
        words.put(
            place(part, "type"),
            "allows only " + names.stream().map(String::valueOf).collect(Collectors.joining(" or ")));
      }
      Location not = Facts.single(store, part, "not");
      if (not != null) {
        limits.put(not.toString(), EnumSet.complementOf(facts.of(not).sure()));
        words.put(not.toString(), "rules that out");
      }
    }
    for (Map.Entry<String, EnumSet<Kind>> limit : limits.entrySet()) {
      if (limit.getValue().isEmpty()) {
        return new Reason(
            "There is no value that " + limit.getKey() + " allows.", List.of(limit.getKey()), true);
      }
      kinds.retainAll(limit.getValue());
      if (!kinds.isEmpty()) {
        continue;
      }
      // Names the first two that exclude each other, or else all of them.
      for (Map.Entry<String, EnumSet<Kind>> other : limits.entrySet()) {
        EnumSet<Kind> both = EnumSet.copyOf(limit.getValue());
        both.retainAll(other.getValue());
        if (both.isEmpty() && !other.getKey().equals(limit.getKey())) {
          return Reason.of(
              sentence(other.getKey(), words) + ", and " + sentence(limit.getKey(), words) + ".",
              other.getKey(),
              limit.getKey());
        }
      }
      return new Reason(
          "No type is left by "
              + limits.keySet().stream().collect(Collectors.joining(", "))
              + ".",
          List.copyOf(limits.keySet()),
          false);
    }
    return null;
  }

  private static String sentence(String place, Map<String, String> words) {
    return place + " " + words.get(place);
  }

  // Listed values

  private static Map<Location, List<?>> lists(List<Location> parts) {
    Map<Location, List<?>> out = new LinkedHashMap<>();
    for (Location part : parts) {
      if (hasConst(part)) {
        List<Object> one = new ArrayList<>();
        one.add(part.map().get("const"));
        out.put(part, one);
      } else if (part.map().get("enum") instanceof List<?> values) {
        out.put(part, values);
      }
    }
    return out;
  }

  private static boolean hasConst(Location part) {
    return part.map().containsKey("const") && part.dialect().draft().from(Draft.DRAFT_6);
  }

  private static String listPlace(Location part) {
    return place(part, hasConst(part) ? "const" : "enum");
  }

  /** With the values listed, it is enough to try each of them. */
  private Reason values(List<Location> schemas, Map<Location, List<?>> lists) {
    if (store.usesDynamicReferences()) {
      return null;
    }
    Location shortest =
        lists.entrySet().stream()
            .min(Comparator.comparingInt(entry -> entry.getValue().size()))
            .orElseThrow()
            .getKey();
    for (Map.Entry<Location, List<?>> other : lists.entrySet()) {
      if (!other.getKey().equals(shortest)
          && lists.get(shortest).stream()
              .noneMatch(a -> other.getValue().stream().anyMatch(b -> Json.equal(a, b)))) {
        return Reason.of(
            listPlace(shortest) + " and " + listPlace(other.getKey()) + " have no value in common.",
            listPlace(shortest),
            listPlace(other.getKey()));
      }
    }
    String broken = null;
    try {
      for (Object value : lists.get(shortest)) {
        Violation first = null;
        for (Location schema : schemas) {
          List<Violation> violations = validator.validate(schema, value);
          if (first == null && !violations.isEmpty()) {
            first = violations.get(0);
          }
        }
        if (first == null) {
          return null;
        }
        broken = broken == null ? first.rule() : broken;
      }
    } catch (JsonException e) {
      // The check goes round in circles, so nothing is certain.
      return null;
    }
    return broken == null
        ? Reason.of(listPlace(shortest) + " lists no value.", listPlace(shortest))
        : Reason.of(
            "No value of " + listPlace(shortest) + " passes " + broken + ".",
            listPlace(shortest),
            broken);
  }

  // Ranges, lengths and what objects and lists hold

  private Reason limits(List<Location> parts, EnumSet<Kind> kinds) {
    Set<Reason> reasons = new LinkedHashSet<>();
    for (Kind kind : kinds) {
      Reason reason =
          switch (kind) {
            case NULL, BOOLEAN -> null;
            case INTEGER, FRACTION -> numbers(parts, kind == Kind.INTEGER);
            case STRING -> counts(parts, "minLength", "maxLength", "characters");
            case ARRAY -> {
              Reason counts = counts(parts, "minItems", "maxItems", "items");
              yield counts != null ? counts : items(parts);
            }
            case OBJECT -> {
              Reason counts = counts(parts, "minProperties", "maxProperties", "properties");
              yield counts != null ? counts : required(parts);
            }
          };
      if (reason == null) {
        return null;
      }
      reasons.add(reason);
    }
    return new Reason(
        reasons.stream().map(Reason::text).collect(Collectors.joining(" ")),
        reasons.stream().flatMap(reason -> reason.places().stream()).distinct().toList(),
        false);
  }

  /** One end of a range. */
  private record End(BigDecimal limit, boolean excluded, String place) {}

  private static End end(List<Location> parts, String plain, String exclusive, int sign) {
    End out = null;
    for (Location part : parts) {
      Map<String, Object> map = part.map();
      List<End> ends = new ArrayList<>();
      if (map.get(plain) instanceof BigDecimal limit) {
        boolean excluded = Boolean.TRUE.equals(map.get(exclusive)) && !part.dialect().draft().from(Draft.DRAFT_6);
        ends.add(new End(limit, excluded, place(part, plain)));
      }
      if (exclusive != null
          && map.get(exclusive) instanceof BigDecimal limit
          && part.dialect().draft().from(Draft.DRAFT_6)) {
        ends.add(new End(limit, true, place(part, exclusive)));
      }
      for (End end : ends) {
        int order = out == null ? 1 : sign * end.limit.compareTo(out.limit);
        if (order > 0 || order == 0 && end.excluded && !out.excluded) {
          out = end;
        }
      }
    }
    return out;
  }

  private static Reason numbers(List<Location> parts, boolean whole) {
    End low = end(parts, "minimum", "exclusiveMinimum", 1);
    End high = end(parts, "maximum", "exclusiveMaximum", -1);
    if (low == null || high == null) {
      return null;
    }
    int order = low.limit.compareTo(high.limit);
    if (order > 0 || order == 0 && (low.excluded || high.excluded)) {
      return Reason.of(
          low.place + " asks for " + (low.excluded ? "more than " : "at least ") + low.limit
              + ", and " + high.place + " for " + (high.excluded ? "less than " : "at most ")
              + high.limit + ".",
          low.place,
          high.place);
    }
    if (whole) {
      BigDecimal first = low.limit.setScale(0, RoundingMode.CEILING);
      if (low.excluded && first.compareTo(low.limit) == 0) {
        first = first.add(BigDecimal.ONE);
      }
      BigDecimal last = high.limit.setScale(0, RoundingMode.FLOOR);
      if (high.excluded && last.compareTo(high.limit) == 0) {
        last = last.subtract(BigDecimal.ONE);
      }
      if (first.compareTo(last) > 0) {
        return Reason.of(
            "There is no whole number between " + low.place + " and " + high.place + ".",
            low.place,
            high.place);
      }
    }
    return null;
  }

  private static Reason counts(List<Location> parts, String min, String max, String word) {
    End low = end(parts, min, null, 1);
    End high = end(parts, max, null, -1);
    return low == null || high == null || low.limit.compareTo(high.limit) <= 0
        ? null
        : Reason.of(
            low.place + " asks for at least " + low.limit + " " + word + ", and " + high.place
                + " for at most " + high.limit + ".",
            low.place,
            high.place);
  }

  private Reason items(List<Location> parts) {
    End low = end(parts, "minItems", null, 1);
    if (low == null) {
      return null;
    }
    int positions = 0;
    for (Location part : parts) {
      positions = Math.max(positions, positions(part).size());
    }
    for (int i = 0; i <= positions && BigDecimal.valueOf(i).compareTo(low.limit) < 0; i++) {
      List<Location> rules = new ArrayList<>();
      for (Location part : parts) {
        List<Location> first = positions(part);
        Location rest = Facts.single(store, part, "items");
        if (rest == null && part.map().get("items") instanceof List) {
          rest = Facts.single(store, part, "additionalItems");
        }
        if (i < first.size()) {
          rules.add(first.get(i));
        } else if (rest != null) {
          rules.add(rest);
        }
      }
      Reason reason = reason(rules);
      if (reason != null) {
        return reason.with(
            low.place + " asks for at least " + low.limit + " items, and item " + (i + 1)
                + " can't be there. ",
            low.place);
      }
    }
    return null;
  }

  private List<Location> positions(Location part) {
    return Facts.list(
        store, part, part.dialect().draft().from(Draft.DRAFT_2020_12) ? "prefixItems" : "items");
  }

  private Reason required(List<Location> parts) {
    Map<String, String> required = new LinkedHashMap<>();
    for (Location part : parts) {
      if (part.map().get("required") instanceof List<?> names) {
        names.stream()
            .filter(String.class::isInstance)
            .forEach(name -> required.putIfAbsent((String) name, place(part, "required")));
      }
    }
    End high = end(parts, "maxProperties", null, -1);
    if (high != null && BigDecimal.valueOf(required.size()).compareTo(high.limit) > 0) {
      List<String> places = new ArrayList<>(new LinkedHashSet<>(required.values()));
      places.add(high.place);
      return new Reason(
          required.size() + " properties are required, and " + high.place + " allows at most "
              + high.limit + ".",
          places,
          false);
    }
    for (Map.Entry<String, String> name : required.entrySet()) {
      Reason reason = reason(rules(parts, name.getKey()));
      if (reason != null) {
        return reason.with(
            name.getValue() + " asks for \"" + name.getKey() + "\", which can never be there. ",
            name.getValue());
      }
    }
    return null;
  }

  /** The schemas that apply to a property. */
  private List<Location> rules(List<Location> parts, String name) {
    Set<Location> out = new LinkedHashSet<>();
    for (Location part : parts) {
      if (part.map() == null) {
        continue;
      }
      Properties said = properties.computeIfAbsent(part, this::said);
      Location declared = said.named.get(name);
      boolean mentioned = declared != null;
      if (mentioned) {
        out.add(declared);
      }
      for (Map.Entry<Pattern, Location> pattern : said.matching.entrySet()) {
        if (pattern.getKey().matcher(name).find()) {
          mentioned = true;
          out.add(pattern.getValue());
        }
      }
      if (!mentioned && said.others != null) {
        out.add(said.others);
      }
    }
    return List.copyOf(out);
  }

  private record Properties(
      Map<String, Location> named, Map<Pattern, Location> matching, Location others) {}

  private Properties said(Location part) {
    Map<Pattern, Location> matching = new LinkedHashMap<>();
    new TreeMap<>(Facts.named(store, part, "patternProperties"))
        .forEach((pattern, schema) -> matching.put(Patterns.compile(pattern), schema));
    return new Properties(
        Facts.named(store, part, "properties"),
        matching,
        Facts.single(store, part, "additionalProperties"));
  }

  // Alternatives

  /** Nothing matches if none of the branches of an {@code anyOf} or {@code oneOf} can. */
  private Reason alternatives(List<Location> schemas, List<Location> parts, int nesting) {
    for (Location part : parts) {
      for (String keyword : List.of("anyOf", "oneOf")) {
        List<Location> branches = Facts.list(store, part, keyword);
        if (branches.isEmpty()) {
          continue;
        }
        if (nesting >= MAX_NESTING) {
          guesses++;
          return null;
        }
        List<Reason> reasons = new ArrayList<>();
        for (Location branch : branches) {
          Reason reason = branch(schemas, parts, branch, nesting);
          if (reason == null) {
            break;
          }
          reasons.add(reason);
        }
        if (reasons.size() == branches.size()) {
          Reason first =
              reasons.stream().filter(r -> !r.deliberate()).findFirst().orElse(reasons.get(0));
          return reasons.stream().allMatch(Reason::deliberate)
              ? first
              : first.with(
                  "None of the alternatives at " + place(part, keyword) + " can match. ",
                  place(part, keyword));
        }
      }
    }
    return null;
  }

  /** The reason for one branch, together with everything around it but other alternatives. */
  private Reason branch(
      List<Location> schemas, List<Location> parts, Location branch, int nesting) {
    Reason alone = reason(List.of(branch), nesting + 1);
    if (alone != null) {
      return alone;
    }
    List<Location> all = new ArrayList<>(parts);
    together(List.of(branch)).stream().filter(part -> !all.contains(part)).forEach(all::add);
    EnumSet<Kind> kinds = EnumSet.allOf(Kind.class);
    Reason reason = types(all, kinds);
    if (reason != null) {
      return reason;
    }
    Map<Location, List<?>> lists = lists(all);
    if (lists.isEmpty()) {
      return limits(all, kinds);
    }
    List<Location> with = new ArrayList<>(schemas);
    with.add(branch);
    return values(with, lists);
  }
}
