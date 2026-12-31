package com.xiantrimble.schemabindery.tests;

import com.xiantrimble.schemabindery.annotation.Catalog;
import com.xiantrimble.schemabindery.annotation.JsonSchema;
import com.xiantrimble.schemabindery.annotation.SchemaDocument;
import com.xiantrimble.schemabindery.annotation.Union;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.SchemaCatalog;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Follows generated types back to the schemas they come from, by their annotations alone. */
final class Origins {
  private Origins() {}

  /**
   * Lists the types that don't lead back to where they come from.
   *
   * @param types all classes that were compiled from the generated files
   * @param documents the original documents by their addresses
   */
  static List<String> problems(Iterable<Class<?>> types, Map<String, Object> documents) {
    List<String> out = new ArrayList<>();
    Map<String, Class<?>> owners = new HashMap<>();
    List<Class<?>> shared = new ArrayList<>();
    for (Class<?> type : types) {
      if (type.isAnnotationPresent(Catalog.class)
          || type.isAnnotationPresent(SchemaDocument.class)
          || type.isAnonymousClass()
          || type.isSynthetic()
          || isBuilder(type)) {
        continue;
      }
      JsonSchema schema = type.getAnnotation(JsonSchema.class);
      SchemaDocument document = documentOf(type);
      if (schema == null || document == null) {
        out.add(type.getName() + " doesn't say where it comes from");
        continue;
      }
      if (!documents.containsKey(document.uri())) {
        out.add(type.getName() + " names a document that isn't there: " + document.uri());
        continue;
      }
      Object found;
      try {
        found = at(documents.get(document.uri()), schema.at());
      } catch (IllegalArgumentException e) {
        out.add(type.getName() + ": there is no " + schema.at() + " in " + document.uri());
        continue;
      }
      Object recreated = SchemaCatalog.containing(type).schema(type);
      if (!Json.normalize(found).equals(Json.normalize(recreated))) {
        out.add(type.getName() + " gives another schema than " + schema.at());
      }
      if (schema.shared()) {
        shared.add(type);
      } else if (!schema.part()) {
        // Only one type stands for a whole schema.
        Class<?> other = owners.put(document.uri() + "#" + schema.at(), type);
        if (other != null) {
          out.add(type.getName() + " and " + other.getName() + " have the same place");
        }
      }
      Class<?> outer = type.getEnclosingClass();
      if (type.isRecord() && outer.isAnnotationPresent(Union.class)) {
        String around = outer.getAnnotation(JsonSchema.class).at();
        if (!schema.at().equals(around) && !schema.at().startsWith(around + "/")) {
          out.add(type.getName() + " isn't in its union's place");
        }
      }
    }
    for (Class<?> type : shared) {
      String place = documentOf(type).uri() + "#" + type.getAnnotation(JsonSchema.class).at();
      Class<?> owner = owners.get(place);
      if (!type.isInterface() || owner == null || !type.isAssignableFrom(owner)) {
        out.add(type.getName() + " shares nothing with " + owner);
      }
    }
    return out;
  }

  private static SchemaDocument documentOf(Class<?> type) {
    for (Class<?> outer = type; outer != null; outer = outer.getEnclosingClass()) {
      if (outer.isAnnotationPresent(SchemaDocument.class)) {
        return outer.getAnnotation(SchemaDocument.class);
      }
    }
    return null;
  }

  /** A builder, or one of the interfaces that a staged one has. */
  private static boolean isBuilder(Class<?> type) {
    if (type.isInterface() && type.getEnclosingClass() != null) {
      for (Class<?> beside : type.getEnclosingClass().getDeclaredClasses()) {
        for (Class<?> stage : beside.getInterfaces()) {
          if (stage.getEnclosingClass() == type && isBuilder(beside)) {
            return true;
          }
        }
      }
      return isBuilder(type.getEnclosingClass());
    }
    try {
      return type.getEnclosingClass() != null
          && type.getMethod("build").getReturnType() == type.getEnclosingClass();
    } catch (NoSuchMethodException e) {
      return false;
    }
  }

  /** Follows a JSON Pointer without any of the project's own code. */
  private static Object at(Object document, String pointer) {
    Object value = document;
    if (!pointer.isEmpty()) {
      for (String token : pointer.substring(1).split("/", -1)) {
        String name = token.replace("~1", "/").replace("~0", "~");
        if (value instanceof Map<?, ?> map && map.containsKey(name)) {
          value = map.get(name);
        } else if (value instanceof List<?> list && Integer.parseInt(name) < list.size()) {
          value = list.get(Integer.parseInt(name));
        } else {
          throw new IllegalArgumentException(pointer);
        }
      }
    }
    return value;
  }
}
