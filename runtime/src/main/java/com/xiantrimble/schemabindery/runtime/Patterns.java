package com.xiantrimble.schemabindery.runtime;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Turns the regular expressions of schemas, which follow ECMAScript, into Java's.
 *
 * <p>Covers the constructs whose meaning differs: {@code $}, {@code [} and {@code &&} inside a
 * class, {@code \s}, {@code \cX} and the long names in {@code \p{...}}.
 */
public final class Patterns {
  private static final Map<String, Pattern> CACHE = new ConcurrentHashMap<>();
  private static final String SPACE =
      "\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF";
  private static final Map<String, String> CATEGORIES =
      Map.of(
          "Letter", "L", "Uppercase_Letter", "Lu", "Lowercase_Letter", "Ll", "Mark", "M",
          "Number", "N", "Decimal_Number", "Nd", "digit", "Nd", "Punctuation", "P", "Symbol", "S",
          "Separator", "Z");

  private Patterns() {}

  /** Compiles a schema's regular expression. */
  public static Pattern compile(String regex) {
    return CACHE.computeIfAbsent(
        regex,
        r -> {
          try {
            return Pattern.compile(translate(r));
          } catch (PatternSyntaxException e) {
            throw new JsonException("Not a regular expression: " + r, e);
          }
        });
  }

  private static String translate(String regex) {
    StringBuilder out = new StringBuilder();
    boolean inClass = false;
    for (int i = 0; i < regex.length(); i++) {
      char c = regex.charAt(i);
      if (c == '\\' && i + 1 < regex.length()) {
        char next = regex.charAt(++i);
        if (next == 's') {
          out.append(inClass ? SPACE : "[" + SPACE + "]");
        } else if (next == 'S') {
          out.append("[^").append(SPACE).append("]");
        } else if (next == 'd') {
          out.append(inClass ? "0-9" : "[0-9]");
        } else if ((next == 'p' || next == 'P') && regex.startsWith("{", i + 1)) {
          int end = regex.indexOf('}', i);
          if (end < 0) {
            out.append('\\').append(next);
            continue;
          }
          String name = regex.substring(i + 2, end);
          out.append('\\').append(next).append('{')
              .append(CATEGORIES.getOrDefault(name, name)).append('}');
          i = end;
        } else if (next == 'c' && i + 1 < regex.length() && isLetter(regex.charAt(i + 1))) {
          out.append(String.format("\\x%02x", regex.charAt(++i) % 32));
        } else {
          out.append('\\').append(next);
        }
      } else if (inClass) {
        if (c == ']') {
          inClass = false;
        }
        if (c == '[' || c == '&') {
          out.append('\\');
        }
        out.append(c);
      } else if (c == '[') {
        inClass = true;
        out.append(c);
        if (regex.startsWith("^", i + 1)) {
          out.append('^');
          i++;
        }
        if (regex.startsWith("]", i + 1)) {
          // [] matches nothing and [^] anything. Java would read on to the next bracket.
          out.setLength(out.lastIndexOf("["));
          out.append(regex.charAt(i) == '^' ? "[\\s\\S]" : "(?!)");
          inClass = false;
          i++;
        }
      } else if (c == '$') {
        out.append("\\z");
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }

  private static boolean isLetter(char c) {
    return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
  }
}
