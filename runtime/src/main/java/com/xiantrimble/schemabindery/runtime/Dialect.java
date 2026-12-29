package com.xiantrimble.schemabindery.runtime;

import com.xiantrimble.schemabindery.annotation.Draft;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The rules one schema resource is written in: a version of JSON Schema, less any vocabularies that
 * a custom meta-schema leaves out.
 */
public record Dialect(Draft draft, boolean applicators, boolean validation, boolean unevaluated) {
  private static final Set<String> ONE =
      Set.of("additionalProperties", "not");
  private static final Set<String> ONE_6 = Set.of("contains", "propertyNames");
  private static final Set<String> ONE_7 = Set.of("if", "then", "else");
  private static final Set<String> ONE_2019 =
      Set.of("unevaluatedItems", "unevaluatedProperties", "contentSchema");
  private static final Set<String> MANY = Set.of("allOf", "anyOf", "oneOf");
  private static final Set<String> NAMED = Set.of("properties", "patternProperties", "definitions");

  /** The full rules of a version. */
  public static Dialect of(Draft draft) {
    return new Dialect(draft, true, true, true);
  }

  boolean from(Draft other) {
    return draft.from(other);
  }

  /** The keyword that gives a schema its address. */
  public String idKeyword() {
    return draft == Draft.DRAFT_4 ? "id" : "$id";
  }

  /** True when keywords beside {@code $ref} have no effect, as up to draft 7. */
  public boolean refStandsAlone() {
    return !from(Draft.DRAFT_2019_09);
  }

  /** What a keyword's value is made of. */
  public enum Holds {
    /** One schema. */
    SCHEMA,
    /** A list of schemas. */
    SCHEMAS,
    /** An object whose values are schemas. */
    NAMED_SCHEMAS,
    /** No schemas, or none this dialect knows. */
    NONE
  }

  /** Says where a keyword's value holds schemas. */
  public Holds holds(String keyword, Object value) {
    if (value instanceof List) {
      if (MANY.contains(keyword)
          || keyword.equals("items") && !from(Draft.DRAFT_2020_12)
          || keyword.equals("prefixItems") && from(Draft.DRAFT_2020_12)) {
        return Holds.SCHEMAS;
      }
      return Holds.NONE;
    }
    if (ONE.contains(keyword)
        || keyword.equals("items")
        || keyword.equals("additionalItems") && !from(Draft.DRAFT_2020_12)
        || ONE_6.contains(keyword) && from(Draft.DRAFT_6)
        || ONE_7.contains(keyword) && from(Draft.DRAFT_7)
        || ONE_2019.contains(keyword) && from(Draft.DRAFT_2019_09)) {
      return isSchema(value) ? Holds.SCHEMA : Holds.NONE;
    }
    if (value instanceof Map
        && (NAMED.contains(keyword)
            || keyword.equals("dependencies")
            || (keyword.equals("$defs") || keyword.equals("dependentSchemas"))
                && from(Draft.DRAFT_2019_09))) {
      return Holds.NAMED_SCHEMAS;
    }
    return Holds.NONE;
  }

  /** A schema directly inside another one. */
  public record Child(String keyword, String pointer, Object schema) {}

  /** Lists the schemas directly inside one, with pointers relative to it. */
  public List<Child> children(Map<String, Object> schema) {
    List<Child> out = new ArrayList<>();
    schema.forEach(
        (keyword, value) -> {
          String pointer = "/" + escape(keyword);
          switch (holds(keyword, value)) {
            case SCHEMA -> out.add(new Child(keyword, pointer, value));
            case SCHEMAS -> {
              int i = 0;
              for (Object item : Json.array(value)) {
                if (isSchema(item)) {
                  out.add(new Child(keyword, pointer + "/" + i, item));
                }
                i++;
              }
            }
            case NAMED_SCHEMAS ->
                Json.object(value)
                    .forEach(
                        (name, item) -> {
                          if (isSchema(item)) {
                            out.add(new Child(keyword, pointer + "/" + escape(name), item));
                          }
                        });
            case NONE -> {}
          }
        });
    return out;
  }

  static boolean isSchema(Object value) {
    return value instanceof Map || value instanceof Boolean;
  }

  /** Escapes a name for use in a JSON Pointer. */
  public static String escape(String name) {
    return name.replace("~", "~0").replace("/", "~1");
  }

  static String unescape(String token) {
    return token.replace("~1", "/").replace("~0", "~");
  }
}
