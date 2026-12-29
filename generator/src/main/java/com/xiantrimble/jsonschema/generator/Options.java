package com.xiantrimble.jsonschema.generator;

import com.xiantrimble.jsonschema.annotation.Draft;

/**
 * What to generate.
 *
 * @param basePackage the package of the generated classes
 * @param defaultDraft the version to assume for documents that don't name one
 * @param jackson whether to add Jackson's own annotations, so that simple classes work without this
 *     library's Jackson module
 * @param strictTypes whether every value a schema allows must fit the Java type. Schemas often leave
 *     out {@code "type": "object"}, and then this gives {@code Object} where a class would do.
 */
public record Options(
    String basePackage, Draft defaultDraft, boolean jackson, boolean strictTypes) {
  /** The defaults for a package. */
  public static Options of(String basePackage) {
    return new Options(basePackage, Draft.DRAFT_2020_12, true, false);
  }

  /** The same options with another default version. */
  public Options withDefaultDraft(Draft draft) {
    return new Options(basePackage, draft, jackson, strictTypes);
  }

  /** The same options, with Jackson's annotations or without. */
  public Options withJackson(boolean annotations) {
    return new Options(basePackage, defaultDraft, annotations, strictTypes);
  }

  /** The same options, with strict types or without. */
  public Options withStrictTypes(boolean strict) {
    return new Options(basePackage, defaultDraft, jackson, strict);
  }
}
