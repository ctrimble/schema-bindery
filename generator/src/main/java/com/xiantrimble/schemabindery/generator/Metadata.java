package com.xiantrimble.schemabindery.generator;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.xiantrimble.schemabindery.annotation.BooleanSchema;
import com.xiantrimble.schemabindery.annotation.JsonKeyword;
import com.xiantrimble.schemabindery.annotation.Keyword;
import com.xiantrimble.schemabindery.annotation.Keywords;
import com.xiantrimble.schemabindery.annotation.Named;
import com.xiantrimble.schemabindery.annotation.Sub;
import com.xiantrimble.schemabindery.runtime.Dialect;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.SchemaStore.Location;
import java.lang.annotation.Annotation;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiFunction;

/**
 * Turns the keywords of a schema into annotations. Whatever the schema holds, something here can
 * hold it too.
 */
final class Metadata {
  /** A class file keeps at most 65535 bytes in one string. */
  private static final int MAX_BYTES = 60_000;

  private static final Map<String, Class<? extends Annotation>> TYPED = new LinkedHashMap<>();

  static {
    for (Class<? extends Annotation> type : Keywords.ALL) {
      TYPED.put(type.getAnnotation(JsonKeyword.class).value(), type);
    }
  }

  /** Finds the class of the schema at a pointer into a document, or {@code null}. */
  private final BiFunction<Location, String, ClassName> classes;

  Metadata(BiFunction<Location, String, ClassName> classes) {
    this.classes = classes;
  }

  /**
   * The annotations for a schema.
   *
   * @param leaveOut keywords that something else takes care of
   */
  List<AnnotationSpec> of(Location at, Set<String> leaveOut) {
    if (at.schema() instanceof Boolean allowed) {
      return List.of(
          AnnotationSpec.builder(BooleanSchema.class).addMember("value", "$L", allowed).build());
    }
    List<AnnotationSpec> out = new ArrayList<>();
    Map<String, Object> rest = new TreeMap<>(at.map());
    rest.keySet().removeAll(leaveOut);
    for (Map.Entry<String, Class<? extends Annotation>> typed : TYPED.entrySet()) {
      String keyword = typed.getKey();
      if (rest.containsKey(keyword)) {
        AnnotationSpec annotation = typed(at, keyword, rest.get(keyword), typed.getValue());
        if (annotation != null) {
          out.add(annotation);
          rest.remove(keyword);
        }
      }
    }
    rest.forEach(
        (keyword, value) ->
            out.add(
                AnnotationSpec.builder(Keyword.class)
                    .addMember("name", "$L", literal(keyword))
                    .addMember("json", texts(json(value)))
                    .build()));
    return out;
  }

  /** The annotation for a schema that has a class of its own. */
  static AnnotationSpec reference(ClassName type) {
    return AnnotationSpec.builder(Sub.class).addMember("value", "$T.class", type).build();
  }

  /** The keyword's own annotation, or {@code null} if it can't hold the value. */
  private AnnotationSpec typed(
      Location at, String keyword, Object value, Class<? extends Annotation> type) {
    AnnotationSpec.Builder out = AnnotationSpec.builder(type);
    String pointer = at.pointer() + "/" + Dialect.escape(keyword);
    switch (type.getAnnotation(JsonKeyword.class).form()) {
      case STRING -> {
        if (!(value instanceof String text) || !fits(text)) {
          return null;
        }
        out.addMember("value", "$L", literal(text));
      }
      case INTEGER -> {
        if (!(value instanceof BigDecimal number)
            || number.scale() != 0
            || number.toBigInteger().bitLength() > 63) {
          return null;
        }
        long whole = number.longValueExact();
        out.addMember("value", whole == (int) whole ? "$L" : "$LL", whole);
      }
      case BOOLEAN -> {
        if (!(value instanceof Boolean)) {
          return null;
        }
        if (value.equals(false)) {
          out.addMember("value", "false");
        }
      }
      case STRINGS -> {
        if (!areStrings(value)) {
          return null;
        }
        out.addMember("value", strings((List<?>) value));
      }
      case STRING_OR_STRINGS -> {
        if (value instanceof String text && fits(text)) {
          out.addMember("value", "$L", literal(text));
        } else if (areStrings(value)) {
          out.addMember("value", strings((List<?>) value));
          if (((List<?>) value).size() == 1) {
            out.addMember("list", "true");
          }
        } else {
          return null;
        }
      }
      case JSON -> out.addMember("value", texts(json(value)));
      case JSONS -> {
        if (!(value instanceof List<?> list) || !list.stream().allMatch(v -> fits(json(v)))) {
          return null;
        }
        out.addMember("value", strings(list.stream().map(Metadata::json).toList()));
      }
      case SCHEMA -> {
        if (!isSchema(value)) {
          return null;
        }
        out.addMember("value", "$L", sub(at, pointer, value));
      }
      case SCHEMAS -> {
        if (!areSchemas(value)) {
          return null;
        }
        out.addMember("value", subs(at, pointer, (List<?>) value));
      }
      case SCHEMA_OR_SCHEMAS -> {
        if (isSchema(value)) {
          out.addMember("value", "$L", sub(at, pointer, value));
        } else if (areSchemas(value)) {
          out.addMember("value", subs(at, pointer, (List<?>) value));
          if (((List<?>) value).size() == 1) {
            out.addMember("list", "true");
          }
        } else {
          return null;
        }
      }
      case NAMED -> {
        if (!(value instanceof Map<?, ?> map)
            || !map.keySet().stream().allMatch(name -> fits((String) name))) {
          return null;
        }
        List<CodeBlock> all = new ArrayList<>();
        new TreeMap<>(map)
            .forEach(
                (key, item) -> {
                  String name = (String) key;
                  AnnotationSpec.Builder named =
                      AnnotationSpec.builder(Named.class).addMember("name", "$L", literal(name));
                  ClassName found = classes.apply(at, pointer + "/" + Dialect.escape(name));
                  if (found != null) {
                    named.addMember("value", "$T.class", found);
                  } else {
                    named.addMember("json", texts(json(item)));
                  }
                  all.add(CodeBlock.of("$L", named.build()));
                });
        out.addMember("value", list(all));
      }
    }
    return out.build();
  }

  private AnnotationSpec sub(Location at, String pointer, Object value) {
    ClassName found = classes.apply(at, pointer);
    return found != null
        ? reference(found)
        : AnnotationSpec.builder(Sub.class).addMember("json", texts(json(value))).build();
  }

  private CodeBlock subs(Location at, String pointer, List<?> values) {
    List<CodeBlock> all = new ArrayList<>();
    for (int i = 0; i < values.size(); i++) {
      all.add(CodeBlock.of("$L", sub(at, pointer + "/" + i, values.get(i))));
    }
    return list(all);
  }

  /** JSON text with sorted keys. Numbers keep the spelling they had. */
  static String json(Object value) {
    return Json.write(sorted(value));
  }

  private static Object sorted(Object value) {
    if (value instanceof Map<?, ?> map) {
      Map<Object, Object> out = new TreeMap<>();
      map.forEach((name, item) -> out.put(name, sorted(item)));
      return out;
    }
    if (value instanceof List<?> list) {
      List<Object> out = new ArrayList<>();
      list.forEach(item -> out.add(sorted(item)));
      return out;
    }
    return value;
  }

  private static boolean isSchema(Object value) {
    return value instanceof Map || value instanceof Boolean;
  }

  private static boolean areSchemas(Object value) {
    return value instanceof List<?> list && list.stream().allMatch(Metadata::isSchema);
  }

  private static boolean areStrings(Object value) {
    return value instanceof List<?> list
        && list.stream().allMatch(item -> item instanceof String text && fits(text));
  }

  private static boolean fits(String text) {
    return text.length() <= MAX_BYTES / 3
        || text.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES && text.indexOf('\0') < 0;
  }

  static CodeBlock strings(List<?> values) {
    return list(values.stream().map(value -> CodeBlock.of("$L", literal((String) value))).toList());
  }

  /** One string, or several that add up to it if it is too long for one. */
  static CodeBlock texts(String text) {
    if (fits(text)) {
      return CodeBlock.of("$L", literal(text));
    }
    List<CodeBlock> parts = new ArrayList<>();
    int size = MAX_BYTES / 3;
    int start = 0;
    while (start < text.length()) {
      int end = Math.min(text.length(), start + size);
      if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) {
        end--;
      }
      parts.add(CodeBlock.of("$L", literal(text.substring(start, end))));
      start = end;
    }
    return list(parts);
  }

  private static CodeBlock list(List<CodeBlock> items) {
    return items.size() == 1 ? items.get(0) : CodeBlock.of("{$L}", CodeBlock.join(items, ", "));
  }

  /** A Java string literal. */
  static String literal(String text) {
    StringBuilder out = new StringBuilder("\"");
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        default -> {
          boolean pair =
              Character.isHighSurrogate(c)
                      && i + 1 < text.length()
                      && Character.isLowSurrogate(text.charAt(i + 1))
                  || Character.isLowSurrogate(c)
                      && i > 0
                      && Character.isHighSurrogate(text.charAt(i - 1));
          boolean plain =
              Character.isLetterOrDigit(c)
                  || pair
                  || c >= 0x20 && c < 0x7f
                  || Character.getType(c) == Character.OTHER_SYMBOL
                  || Character.getType(c) == Character.CURRENCY_SYMBOL;
          out.append(plain && c != 0x7f ? String.valueOf(c) : String.format("\\u%04x", (int) c));
        }
      }
    }
    return out.append('"').toString();
  }
}
