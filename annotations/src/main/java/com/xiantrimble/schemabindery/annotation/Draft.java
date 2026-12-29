package com.xiantrimble.schemabindery.annotation;

/** The versions of JSON Schema. */
public enum Draft {
  /** Draft 4. */
  DRAFT_4("http://json-schema.org/draft-04/schema"),
  /** Draft 6. */
  DRAFT_6("http://json-schema.org/draft-06/schema"),
  /** Draft 7. */
  DRAFT_7("http://json-schema.org/draft-07/schema"),
  /** Draft 2019-09. */
  DRAFT_2019_09("https://json-schema.org/draft/2019-09/schema"),
  /** Draft 2020-12. */
  DRAFT_2020_12("https://json-schema.org/draft/2020-12/schema");

  private final String uri;

  Draft(String uri) {
    this.uri = uri;
  }

  /** The address of the version's meta-schema, without a {@code #}. */
  public String uri() {
    return uri;
  }

  /** Says whether this version is the given one or a later one. */
  public boolean from(Draft other) {
    return compareTo(other) >= 0;
  }

  /** The version that a {@code $schema} value names, or {@code null} if it names none of them. */
  public static Draft of(String schemaUri) {
    String plain = schemaUri.endsWith("#") ? schemaUri.substring(0, schemaUri.length() - 1) : schemaUri;
    for (Draft draft : values()) {
      if (draft.uri.equals(plain)
          || draft.uri.replace("http://", "https://").equals(plain)
          || draft.uri.replace("https://", "http://").equals(plain)) {
        return draft;
      }
    }
    return null;
  }
}
