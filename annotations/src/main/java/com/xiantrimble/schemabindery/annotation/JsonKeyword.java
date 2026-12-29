package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an annotation as standing for one schema keyword.
 *
 * <p>The runtime recreates schemas from any annotation that carries this one, so an application can
 * add typed annotations for keywords of its own.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.ANNOTATION_TYPE)
public @interface JsonKeyword {
  /** The keyword as written in the schema. */
  String value();

  /** How the annotation's {@code value()} turns into JSON. */
  Form form();

  /** The ways an annotation member can hold a keyword's value. */
  enum Form {
    /** {@code String}: a JSON string. */
    STRING,
    /** {@code long}: a JSON integer. */
    INTEGER,
    /** {@code boolean}. */
    BOOLEAN,
    /** {@code String[]}: a list of strings. */
    STRINGS,
    /** {@code String[]} with a {@code list} member: one string, or a list of them. */
    STRING_OR_STRINGS,
    /** {@code String[]}: JSON text, joined. */
    JSON,
    /** {@code String[]}: a list with one JSON text per entry. */
    JSONS,
    /** {@link Sub}: a schema. */
    SCHEMA,
    /** {@code Sub[]}: a list of schemas. */
    SCHEMAS,
    /** {@code Sub[]} with a {@code list} member: one schema, or a list of them. */
    SCHEMA_OR_SCHEMAS,
    /** {@code Named[]}: an object whose values are schemas or other JSON. */
    NAMED
  }
}
