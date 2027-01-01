package com.xiantrimble.schemabindery.generator;

import com.xiantrimble.schemabindery.annotation.Draft;

/**
 * What to generate.
 *
 * @param basePackage the package of the generated classes
 * @param defaultDraft the version to assume for documents that don't name one
 * @param jackson whether to add Jackson's own annotations, so that simple classes work without this
 *     library's Jackson module
 * @param strictTypes whether every value a schema allows must fit the Java type. Schemas often leave
 *     out {@code "type": "object"}, and then this gives {@code Object} where a class would do.
 * @param style mutable classes or records
 * @param validation whether to add the constraint that lets Jakarta Validation check the classes.
 *     They need the {@code schema-bindery-validation} library then.
 * @param builders which builders to add, or {@code null} for the usual ones: plain ones for records,
 *     none for mutable classes
 * @param sharedInterfaces whether the class of every document and definition gets an interface with
 *     its getters, such as {@code PersonLike}, even if no schema here builds on it. Classes that are
 *     generated elsewhere can share it then.
 */
public record Options(
    String basePackage,
    Draft defaultDraft,
    boolean jackson,
    boolean strictTypes,
    Style style,
    boolean validation,
    Builders builders,
    boolean sharedInterfaces) {
  /** The defaults for a package. */
  public static Options of(String basePackage) {
    return new Options(
        basePackage, Draft.DRAFT_2020_12, true, false, Style.MUTABLE, false, null, false);
  }

  /** The same options with another default version. */
  public Options withDefaultDraft(Draft draft) {
    return new Options(
        basePackage, draft, jackson, strictTypes, style, validation, builders,
        sharedInterfaces);
  }

  /** The same options, with Jackson's annotations or without. */
  public Options withJackson(boolean annotations) {
    return new Options(
        basePackage, defaultDraft, annotations, strictTypes, style, validation, builders,
        sharedInterfaces);
  }

  /** The same options, with strict types or without. */
  public Options withStrictTypes(boolean strict) {
    return new Options(
        basePackage, defaultDraft, jackson, strict, style, validation, builders,
        sharedInterfaces);
  }

  /** The same options with another style. */
  public Options withStyle(Style other) {
    return new Options(
        basePackage, defaultDraft, jackson, strictTypes, other, validation, builders,
        sharedInterfaces);
  }

  /** The same options, with the constraint for Jakarta Validation or without. */
  public Options withValidation(boolean constraint) {
    return new Options(
        basePackage, defaultDraft, jackson, strictTypes, style, constraint, builders,
        sharedInterfaces);
  }

  /** The same options with other builders. {@code null} means the usual ones for the style. */
  public Options withBuilders(Builders other) {
    return new Options(
        basePackage, defaultDraft, jackson, strictTypes, style, validation, other,
        sharedInterfaces);
  }

  /** The same options, with an interface for every document and definition or only where needed. */
  public Options withSharedInterfaces(boolean all) {
    return new Options(
        basePackage, defaultDraft, jackson, strictTypes, style, validation, builders, all);
  }
}
