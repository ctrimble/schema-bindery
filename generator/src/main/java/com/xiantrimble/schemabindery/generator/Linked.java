package com.xiantrimble.schemabindery.generator;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeName;
import com.xiantrimble.schemabindery.annotation.Catalog;
import com.xiantrimble.schemabindery.annotation.JsonSchema;
import com.xiantrimble.schemabindery.annotation.SchemaDocument;
import com.xiantrimble.schemabindery.annotation.Union;
import com.xiantrimble.schemabindery.generator.JavaType.Form;
import com.xiantrimble.schemabindery.generator.JavaType.Key;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.SchemaCatalog;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.SchemaStore.Location;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The classes that were made from other sets of schemas, found by the places they come from.
 *
 * <p>All of it is read from the compiled classes: the schemas, which are put back together from the
 * annotations, and the names. So nothing else has to come with them.
 */
final class Linked {
  private final List<Class<?>> catalogs;
  private final Map<SchemaStore.Document, Class<?>> documents = new LinkedHashMap<>();
  private final Map<Location, Class<?>> types = new HashMap<>();
  private final Map<Location, Class<?>> shared = new HashMap<>();

  /**
   * Reads the classes.
   *
   * @param catalogs the {@code Schemas} class of each set. Those that they use come along.
   */
  Linked(Collection<Class<?>> catalogs) {
    this.catalogs = List.copyOf(new LinkedHashSet<>(catalogs));
    try {
      Set<Class<?>> seen = new LinkedHashSet<>();
      this.catalogs.forEach(catalog -> add(catalog, seen));
    } catch (LinkageError | TypeNotPresentException | ArrayStoreException e) {
      // The last one is what Java makes of an annotation with a class that isn't there.
      throw new JsonException(
          "Can't read the classes of " + packages() + ". Something they need is missing: "
              + e.getMessage(),
          e);
    }
  }

  private String packages() {
    return String.join(", ", catalogs.stream().map(Class::getPackageName).toList());
  }

  /** Finds the class that lists the schemas behind the classes of a package. */
  static Class<?> catalog(String packageName, ClassLoader classes) {
    String name = (packageName.isEmpty() ? "" : packageName + ".") + Names.CATALOG;
    try {
      Class<?> type = Class.forName(name, false, classes);
      if (type.isAnnotationPresent(Catalog.class)) {
        return type;
      }
    } catch (ClassNotFoundException | LinkageError e) {
      // The message says it all.
    }
    throw new JsonException(
        "There are no generated classes of the package " + packageName
            + " to use. There is no class " + name);
  }

  private void add(Class<?> catalog, Set<Class<?>> seen) {
    if (!seen.add(catalog)) {
      return;
    }
    SchemaCatalog schemas = SchemaCatalog.of(catalog);
    Catalog annotation = catalog.getAnnotation(Catalog.class);
    for (Class<?> document : annotation.value()) {
      String uri = document.getAnnotation(SchemaDocument.class).uri();
      documents.put(schemas.store().document(uri), document);
      addTypes(document, schemas);
    }
    for (Class<?> other : annotation.uses()) {
      add(other, seen);
    }
  }

  private void addTypes(Class<?> around, SchemaCatalog schemas) {
    for (Class<?> type : around.getDeclaredClasses()) {
      JsonSchema schema = type.getAnnotation(JsonSchema.class);
      if (schema != null && (schema.shared() || !schema.part())) {
        (schema.shared() ? shared : types).put(schemas.location(type), type);
      }
      addTypes(type, schemas);
    }
  }

  /** The sets to use, without those that they use. */
  List<Class<?>> catalogs() {
    return catalogs;
  }

  /** The stores with their schemas, by package. */
  Map<String, SchemaStore> stores() {
    Map<String, SchemaStore> out = new LinkedHashMap<>();
    for (Class<?> catalog : catalogs) {
      out.put(catalog.getPackageName(), SchemaCatalog.of(catalog).store());
    }
    return out;
  }

  /** The classes around the types of each document. */
  Collection<Class<?>> documents() {
    return documents.values();
  }

  /** Whether a schema is one of theirs. */
  boolean has(Location schema) {
    return documents.containsKey(schema.document());
  }

  /** Whether a schema's classes were made with types that fit every value. */
  boolean isStrict(Location schema) {
    return documents
        .get(schema.document())
        .getAnnotation(SchemaDocument.class)
        .catalog()
        .getAnnotation(Catalog.class)
        .strictTypes();
  }

  /**
   * The class for one of their schemas.
   *
   * @throws JsonException if it has none
   */
  ClassName name(Key key) {
    if (!hasClass(key)) {
      throw new JsonException(
          key.schema() + " has no class of the kind it needs in "
              + documents.get(key.schema().document()).getPackageName()
              + ". A schema gets one there if it is a whole document, if it is under $defs or"
              + " definitions, or if another schema there refers to it");
    }
    return ClassName.get(find(key));
  }

  boolean hasClass(Key key) {
    return find(key) != null && isA(find(key), key.form());
  }

  private Class<?> find(Key key) {
    return (key.form() == Form.SHARED ? shared : types).get(key.schema());
  }

  private static boolean isA(Class<?> type, Form form) {
    return switch (form) {
      case ENUM -> type.isEnum();
      case UNION -> type.isAnnotationPresent(Union.class);
      case SHARED -> type.isInterface();
      case OBJECT, TUPLE, TEXT, WRAPPER -> !type.isEnum() && !type.isInterface();
    };
  }

  /** The methods of a schema's shared interface, or {@code null} if it has no such interface. */
  Map<String, TypeName> sharedMethods(Location schema) {
    Class<?> type = shared.get(schema);
    if (type == null) {
      return null;
    }
    Map<String, TypeName> out = new TreeMap<>();
    for (Method method : type.getMethods()) {
      // A narrower type comes with the wider one of the interface above it.
      if (!method.isBridge() && isNarrowest(method, type)) {
        out.put(method.getName(), TypeName.get(method.getGenericReturnType()));
      }
    }
    return out;
  }

  private static boolean isNarrowest(Method method, Class<?> type) {
    for (Method other : type.getMethods()) {
      if (other.getName().equals(method.getName())
          && !other.getReturnType().equals(method.getReturnType())
          && method.getReturnType().isAssignableFrom(other.getReturnType())) {
        return false;
      }
    }
    return true;
  }

  /** A text that is another one whenever something here is that could matter. */
  String summary() {
    List<String> out = new ArrayList<>();
    documents.forEach(
        (document, type) -> {
          SchemaDocument about = type.getAnnotation(SchemaDocument.class);
          out.add(about + " " + Json.write(document.root()));
        });
    types.forEach(
        (at, type) -> out.add(at + " " + type.getName() + " " + type.isEnum() + type.isInterface()));
    shared.forEach((at, type) -> out.add(at + " " + type.getName() + " " + sharedMethods(at)));
    Set<String> sorted = new TreeSet<>(out);
    catalogs.forEach(catalog -> sorted.add(catalog.getAnnotation(Catalog.class).toString()));
    return String.join("\n", sorted);
  }
}
