package com.xiantrimble.schemabindery.runtime;

import com.xiantrimble.schemabindery.annotation.BooleanSchema;
import com.xiantrimble.schemabindery.annotation.JsonKeyword;
import com.xiantrimble.schemabindery.annotation.JsonSchema;
import com.xiantrimble.schemabindery.annotation.Keyword;
import com.xiantrimble.schemabindery.annotation.Named;
import com.xiantrimble.schemabindery.annotation.Property;
import com.xiantrimble.schemabindery.annotation.Sub;
import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Puts a schema back together from the annotations of a generated class. */
final class SchemaReader {
  private SchemaReader() {}

  /** The schema a generated class was made from. */
  static Object read(Class<?> type) {
    if (!type.isAnnotationPresent(JsonSchema.class)) {
      throw new JsonException(type.getName() + " wasn't generated from a schema");
    }
    Object keywords = keywords(type);
    Map<String, Object> schema = Json.object(keywords);
    if (schema == null) {
      return keywords;
    }
    Map<String, Object> properties = new LinkedHashMap<>();
    for (Field field : type.getDeclaredFields()) {
      Property property = field.getAnnotation(Property.class);
      if (property != null && property.from().isEmpty()) {
        properties.put(property.value(), keywords(field));
      }
    }
    if (!properties.isEmpty()) {
      schema.put("properties", properties);
    }
    return schema;
  }

  private static Object keywords(AnnotatedElement element) {
    BooleanSchema constant = element.getAnnotation(BooleanSchema.class);
    if (constant != null) {
      return constant.value();
    }
    Sub whole = element.getAnnotation(Sub.class);
    if (whole != null) {
      return sub(whole.value(), whole.json());
    }
    Map<String, Object> schema = new LinkedHashMap<>();
    for (Annotation annotation : element.getAnnotations()) {
      JsonKeyword keyword = annotation.annotationType().getAnnotation(JsonKeyword.class);
      if (keyword != null) {
        schema.put(keyword.value(), value(annotation, keyword.form()));
      }
    }
    for (Keyword keyword : element.getAnnotationsByType(Keyword.class)) {
      schema.put(keyword.name(), Json.parse(String.join("", keyword.json())));
    }
    return schema;
  }

  private static Object value(Annotation annotation, JsonKeyword.Form form) {
    Object value = member(annotation, "value");
    return switch (form) {
      case STRING, BOOLEAN -> value;
      case INTEGER -> BigDecimal.valueOf((Long) value);
      case STRINGS -> strings((String[]) value);
      case STRING_OR_STRINGS -> {
        String[] names = (String[]) value;
        yield names.length == 1 && !(Boolean) member(annotation, "list")
            ? names[0]
            : strings(names);
      }
      case JSON -> Json.parse(String.join("", (String[]) value));
      case JSONS -> {
        List<Object> out = new ArrayList<>();
        for (String text : (String[]) value) {
          out.add(Json.parse(text));
        }
        yield out;
      }
      case SCHEMA -> sub(((Sub) value).value(), ((Sub) value).json());
      case SCHEMAS -> subs((Sub[]) value);
      case SCHEMA_OR_SCHEMAS -> {
        Sub[] all = (Sub[]) value;
        yield all.length == 1 && !(Boolean) member(annotation, "list")
            ? sub(all[0].value(), all[0].json())
            : subs(all);
      }
      case NAMED -> {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Named named : (Named[]) value) {
          out.put(named.name(), sub(named.value(), named.json()));
        }
        yield out;
      }
    };
  }

  private static Object sub(Class<?> type, String[] json) {
    return type == Sub.None.class ? Json.parse(String.join("", json)) : read(type);
  }

  private static List<Object> subs(Sub[] all) {
    List<Object> out = new ArrayList<>();
    for (Sub sub : all) {
      out.add(sub(sub.value(), sub.json()));
    }
    return out;
  }

  private static List<Object> strings(String[] all) {
    return new ArrayList<>(List.of(all));
  }

  private static Object member(Annotation annotation, String name) {
    try {
      return annotation.annotationType().getMethod(name).invoke(annotation);
    } catch (InvocationTargetException | IllegalAccessException | NoSuchMethodException e) {
      throw new JsonException("Can't read " + annotation, e);
    }
  }
}
