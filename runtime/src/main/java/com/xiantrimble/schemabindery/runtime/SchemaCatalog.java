package com.xiantrimble.schemabindery.runtime;

import com.xiantrimble.schemabindery.annotation.Catalog;
import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.annotation.JsonSchema;
import com.xiantrimble.schemabindery.annotation.SchemaDocument;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The schemas behind a set of generated classes, put back together from the classes' annotations.
 *
 * <pre>{@code
 * Object order = SchemaCatalog.of(Schemas.class).schema(Order.class);
 * String text = Json.writePretty(order);
 * }</pre>
 */
public final class SchemaCatalog {
  private static final ClassValue<SchemaCatalog> CATALOGS =
      new ClassValue<>() {
        @Override
        protected SchemaCatalog computeValue(Class<?> type) {
          return new SchemaCatalog(type);
        }
      };

  private static final ClassValue<Class<?>> DOCUMENTS =
      new ClassValue<>() {
        @Override
        protected Class<?> computeValue(Class<?> type) {
          for (Class<?> outer = type; outer != null; outer = outer.getEnclosingClass()) {
            if (outer.isAnnotationPresent(SchemaDocument.class)) {
              return outer;
            }
          }
          throw new JsonException(type.getName() + " isn't in the class of a schema document");
        }
      };

  private final Class<?> type;
  private final Map<String, Object> documents = new LinkedHashMap<>();
  private final SchemaStore store;
  private final Validator validator;

  private SchemaCatalog(Class<?> type) {
    Catalog catalog = type.getAnnotation(Catalog.class);
    if (catalog == null) {
      throw new JsonException(type.getName() + " isn't the catalog of a set of generated classes");
    }
    this.type = type;
    Map<String, SchemaStore> uses = new LinkedHashMap<>();
    for (Class<?> other : catalog.uses()) {
      uses.put(other.getPackageName(), of(other).store);
    }
    store = new SchemaStore(Draft.DRAFT_2020_12, uses);
    for (Class<?> each : catalog.value()) {
      SchemaDocument document = documentOf(each);
      Object schema = SchemaReader.read(document.root());
      documents.put(document.uri(), schema);
      store.add(document.uri(), schema, document.draft());
    }
    validator = new Validator(store);
  }

  /** The catalog with the given class, usually named {@code Schemas}. */
  public static SchemaCatalog of(Class<?> catalog) {
    return CATALOGS.get(catalog);
  }

  /** The catalog that a generated class belongs to. */
  public static SchemaCatalog containing(Class<?> generated) {
    return of(documentOf(generated).catalog());
  }

  /**
   * The documents by the address the generator was given. Treat them as read-only. Those that the
   * classes come from which these use are in catalogs of their own.
   */
  public Map<String, Object> documents() {
    return java.util.Collections.unmodifiableMap(documents);
  }

  /** The schema that a generated class was made from. */
  public Object schema(Class<?> generated) {
    return location(generated).schema();
  }

  /** The version of JSON Schema that a generated class's schema is written in. */
  public Draft draft(Class<?> generated) {
    Draft[] own = schemaOf(generated).draft();
    return own.length > 0 ? own[0] : documentOf(generated).draft();
  }

  /** Where a generated class's schema is in its document. */
  public SchemaStore.Location location(Class<?> generated) {
    SchemaDocument document = documentOf(generated);
    return document.catalog() == type
        ? store.at(document.uri(), schemaOf(generated).at())
        : of(document.catalog()).location(generated);
  }

  /** The documents as a store, for following references. */
  public SchemaStore store() {
    return store;
  }

  /** Checks values against these schemas. */
  public Validator validator() {
    return validator;
  }

  /** The class around all the types of a document. */
  static Class<?> documentClassOf(Class<?> generated) {
    return DOCUMENTS.get(generated);
  }

  private static SchemaDocument documentOf(Class<?> generated) {
    return documentClassOf(generated).getAnnotation(SchemaDocument.class);
  }

  static JsonSchema schemaOf(Class<?> generated) {
    JsonSchema schema = generated.getAnnotation(JsonSchema.class);
    if (schema == null) {
      throw new JsonException(generated.getName() + " wasn't generated from a schema");
    }
    return schema;
  }
}
