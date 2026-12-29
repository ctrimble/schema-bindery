package com.xiantrimble.schemabindery.runtime;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Reads, writes and compares JSON held in plain Java values. */
public final class Json {
  private static final int MAX_DEPTH = 1000;
  /** Larger exponents are legal JSON, but arithmetic on them could take the machine down. */
  private static final int MAX_SCALE = 10_000;

  private Json() {}

  /**
   * Parses one JSON value.
   *
   * @throws JsonException if the text isn't JSON, or has the same key twice in one object
   */
  public static Object parse(String text) {
    return new Parser(text).document();
  }

  /** Writes a value with no whitespace, keeping the order of keys. */
  public static String write(Object value) {
    StringBuilder out = new StringBuilder();
    write(value, out, false, -1, 0);
    return out.toString();
  }

  /** Writes a value over several lines, keeping the order of keys. */
  public static String writePretty(Object value) {
    StringBuilder out = new StringBuilder();
    write(value, out, false, 2, 0);
    return out.append('\n').toString();
  }

  /**
   * Writes a value in its normal form: sorted keys, no whitespace, and one spelling for each string
   * and number. Two documents with the same normal form hold the same information.
   */
  public static String normalize(Object value) {
    StringBuilder out = new StringBuilder();
    write(value, out, true, -1, 0);
    return out.toString();
  }

  /** Compares two values as JSON does: {@code 1} equals {@code 1.0}, and key order is ignored. */
  public static boolean equal(Object a, Object b) {
    if (a == b) {
      return true;
    }
    if (a == null || b == null) {
      return false;
    }
    if (a instanceof Number x && b instanceof Number y) {
      return decimal(x).compareTo(decimal(y)) == 0;
    }
    if (a instanceof Map<?, ?> x && b instanceof Map<?, ?> y) {
      if (x.size() != y.size()) {
        return false;
      }
      for (Map.Entry<?, ?> entry : x.entrySet()) {
        if (!y.containsKey(entry.getKey()) || !equal(entry.getValue(), y.get(entry.getKey()))) {
          return false;
        }
      }
      return true;
    }
    if (a instanceof Collection<?> x && b instanceof Collection<?> y) {
      if (x.size() != y.size()) {
        return false;
      }
      Iterator<?> other = y.iterator();
      for (Object item : x) {
        if (!equal(item, other.next())) {
          return false;
        }
      }
      return true;
    }
    return a.equals(b);
  }

  /** Turns any Java number into a decimal without rounding what the number's text shows. */
  public static BigDecimal decimal(Number number) {
    if (number instanceof BigDecimal decimal) {
      return decimal;
    }
    if (number instanceof BigInteger integer) {
      return new BigDecimal(integer);
    }
    if (number instanceof Long || number instanceof Integer || number instanceof Short
        || number instanceof Byte) {
      return BigDecimal.valueOf(number.longValue());
    }
    try {
      return new BigDecimal(number.toString());
    } catch (NumberFormatException e) {
      throw new JsonException("JSON has no way to write the number " + number, e);
    }
  }

  /** The value as a map, if it is a JSON object. */
  @SuppressWarnings("unchecked")
  static Map<String, Object> object(Object value) {
    return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
  }

  /** The value as a list, if it is a JSON array. */
  @SuppressWarnings("unchecked")
  static List<Object> array(Object value) {
    return value instanceof List<?> list ? (List<Object>) list : null;
  }

  /** The JSON type of a value, by the names that schemas use. Whole numbers are "number" too. */
  static String typeName(Object value) {
    if (value == null) {
      return "null";
    }
    if (value instanceof Map) {
      return "object";
    }
    if (value instanceof Collection) {
      return "array";
    }
    if (value instanceof String) {
      return "string";
    }
    if (value instanceof Boolean) {
      return "boolean";
    }
    if (value instanceof Number) {
      return "number";
    }
    throw new JsonException("Not a JSON value: " + value.getClass().getName());
  }

  private static void write(
      Object value, StringBuilder out, boolean normal, int indent, int level) {
    if (value == null || value instanceof Boolean) {
      out.append(value);
    } else if (value instanceof String text) {
      writeString(text, out);
    } else if (value instanceof Number number) {
      BigDecimal decimal = decimal(number);
      out.append(normal ? normalNumber(decimal) : decimal.toString());
    } else if (value instanceof Map<?, ?> map) {
      Map<?, ?> entries = normal ? new TreeMap<>(map) : map;
      out.append('{');
      boolean first = true;
      for (Map.Entry<?, ?> entry : entries.entrySet()) {
        if (!first) {
          out.append(',');
        }
        first = false;
        newLine(out, indent, level + 1);
        writeString((String) entry.getKey(), out);
        out.append(indent < 0 ? ":" : ": ");
        write(entry.getValue(), out, normal, indent, level + 1);
      }
      if (!first) {
        newLine(out, indent, level);
      }
      out.append('}');
    } else if (value instanceof Collection<?> list) {
      out.append('[');
      boolean first = true;
      for (Object item : list) {
        if (!first) {
          out.append(',');
        }
        first = false;
        newLine(out, indent, level + 1);
        write(item, out, normal, indent, level + 1);
      }
      if (!first) {
        newLine(out, indent, level);
      }
      out.append(']');
    } else {
      throw new JsonException("Not a JSON value: " + value.getClass().getName());
    }
  }

  private static void newLine(StringBuilder out, int indent, int level) {
    if (indent >= 0) {
      out.append('\n').append(" ".repeat(indent * level));
    }
  }

  private static String normalNumber(BigDecimal number) {
    if (number.signum() == 0) {
      return "0";
    }
    BigDecimal stripped = number.stripTrailingZeros();
    return stripped.scale() <= 0 && stripped.scale() > -20
        ? stripped.toPlainString()
        : stripped.toString();
  }

  private static void writeString(String text, StringBuilder out) {
    out.append('"');
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        case '\b' -> out.append("\\b");
        case '\f' -> out.append("\\f");
        default -> {
          boolean pair =
              Character.isHighSurrogate(c)
                      && i + 1 < text.length()
                      && Character.isLowSurrogate(text.charAt(i + 1))
                  || Character.isLowSurrogate(c)
                      && i > 0
                      && Character.isHighSurrogate(text.charAt(i - 1));
          if (c < 0x20 || Character.isSurrogate(c) && !pair) {
            out.append(String.format("\\u%04x", (int) c));
          } else {
            out.append(c);
          }
        }
      }
    }
    out.append('"');
  }

  private static final class Parser {
    private final String text;
    private int at;

    Parser(String text) {
      this.text = text;
    }

    Object document() {
      if (text.startsWith("\uFEFF")) {
        at = 1;
      }
      Object value = value(0);
      space();
      if (at < text.length()) {
        throw error("Unexpected text after the JSON value");
      }
      return value;
    }

    private Object value(int depth) {
      if (depth > MAX_DEPTH) {
        throw error("Nested more than " + MAX_DEPTH + " levels deep");
      }
      space();
      if (at >= text.length()) {
        throw error("The JSON ends too early");
      }
      char c = text.charAt(at);
      switch (c) {
        case '{':
          return object(depth);
        case '[':
          return array(depth);
        case '"':
          return string();
        case 't':
          return word("true", Boolean.TRUE);
        case 'f':
          return word("false", Boolean.FALSE);
        case 'n':
          return word("null", null);
        default:
          return number();
      }
    }

    private Map<String, Object> object(int depth) {
      Map<String, Object> map = new LinkedHashMap<>();
      at++;
      space();
      if (peek('}')) {
        return map;
      }
      while (true) {
        space();
        if (at >= text.length() || text.charAt(at) != '"') {
          throw error("Expected a key in quotes");
        }
        String key = string();
        space();
        if (!peek(':')) {
          throw error("Expected ':'");
        }
        Object value = value(depth + 1);
        if (map.containsKey(key)) {
          throw error("The key \"" + key + "\" is in the same object twice");
        }
        map.put(key, value);
        space();
        if (peek('}')) {
          return map;
        }
        if (!peek(',')) {
          throw error("Expected ',' or '}'");
        }
      }
    }

    private List<Object> array(int depth) {
      List<Object> list = new ArrayList<>();
      at++;
      space();
      if (peek(']')) {
        return list;
      }
      while (true) {
        list.add(value(depth + 1));
        space();
        if (peek(']')) {
          return list;
        }
        if (!peek(',')) {
          throw error("Expected ',' or ']'");
        }
      }
    }

    private String string() {
      at++;
      StringBuilder out = new StringBuilder();
      while (at < text.length()) {
        char c = text.charAt(at++);
        if (c == '"') {
          return out.toString();
        }
        if (c < 0x20) {
          throw error("A string can't hold an unescaped control character");
        }
        if (c != '\\') {
          out.append(c);
          continue;
        }
        if (at >= text.length()) {
          break;
        }
        char escape = text.charAt(at++);
        switch (escape) {
          case '"', '\\', '/' -> out.append(escape);
          case 'n' -> out.append('\n');
          case 'r' -> out.append('\r');
          case 't' -> out.append('\t');
          case 'b' -> out.append('\b');
          case 'f' -> out.append('\f');
          case 'u' -> {
            int code = 0;
            for (int i = 0; i < 4; i++) {
              int digit = at < text.length() ? hexDigit(text.charAt(at)) : -1;
              if (digit < 0) {
                throw error("Expected four hex digits after \\u");
              }
              code = code * 16 + digit;
              at++;
            }
            out.append((char) code);
          }
          default -> throw error("Unknown escape \\" + escape);
        }
      }
      throw error("A string has no closing quote");
    }

    private static int hexDigit(char c) {
      if (c >= '0' && c <= '9') {
        return c - '0';
      }
      char lower = (char) (c | 0x20);
      return lower >= 'a' && lower <= 'f' ? lower - 'a' + 10 : -1;
    }

    private Object word(String word, Object value) {
      if (!text.startsWith(word, at)) {
        throw error("Unexpected text");
      }
      at += word.length();
      return value;
    }

    private BigDecimal number() {
      int start = at;
      if (peek('-')) {
        // The sign alone isn't a number. The digits below are required.
      }
      if (!peek('0')) {
        digits();
      }
      if (peek('.')) {
        digits();
      }
      if (at < text.length() && (text.charAt(at) | 0x20) == 'e') {
        at++;
        if (!peek('+')) {
          peek('-');
        }
        digits();
      }
      BigDecimal number;
      try {
        number = new BigDecimal(text.substring(start, at));
      } catch (NumberFormatException e) {
        throw error("This number is out of range");
      }
      if (Math.abs((long) number.scale()) > MAX_SCALE) {
        throw error("This number is out of range");
      }
      return number;
    }

    private void digits() {
      int start = at;
      while (at < text.length() && text.charAt(at) >= '0' && text.charAt(at) <= '9') {
        at++;
      }
      if (at == start) {
        throw error("Unexpected text");
      }
    }

    private boolean peek(char c) {
      if (at < text.length() && text.charAt(at) == c) {
        at++;
        return true;
      }
      return false;
    }

    private void space() {
      while (at < text.length()) {
        char c = text.charAt(at);
        if (c != ' ' && c != '\n' && c != '\r' && c != '\t') {
          return;
        }
        at++;
      }
    }

    private JsonException error(String message) {
      int line = 1;
      int column = 1;
      for (int i = 0; i < Math.min(at, text.length()); i++) {
        if (text.charAt(i) == '\n') {
          line++;
          column = 1;
        } else {
          column++;
        }
      }
      return new JsonException(message + " (line " + line + ", column " + column + ")");
    }
  }
}
