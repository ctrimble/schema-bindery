package com.xiantrimble.schemason.runtime;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Turns the regular expressions of schemas, which follow ECMAScript, into Java's.
 *
 * <p>They mean what they mean in ECMAScript with its {@code u} flag. What that flag forbids, such as
 * a lone <code>&#123;</code>, means what it does without the flag. What ECMAScript has no meaning
 * for, such as {@code (?i)}, is left to Java.
 *
 * <p>Two differences remain. A look-behind without a maximum length is refused, and a reference to a
 * group that took no part in the match fails, where ECMAScript matches nothing and goes on.
 */
public final class Patterns {
  private static final Map<String, Pattern> CACHE = new ConcurrentHashMap<>();
  private static final String SPACE =
      "\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF";

  /** Java knows the short names of these only. */
  private static final Map<String, String> CATEGORIES = new HashMap<>();

  static {
    String[] names = {
      "Letter L", "Cased_Letter LC", "Uppercase_Letter Lu", "Lowercase_Letter Ll",
      "Titlecase_Letter Lt", "Modifier_Letter Lm", "Other_Letter Lo", "Mark M", "Combining_Mark M",
      "Nonspacing_Mark Mn", "Spacing_Mark Mc", "Enclosing_Mark Me", "Number N", "Decimal_Number Nd",
      "digit Nd", "Letter_Number Nl", "Other_Number No", "Punctuation P", "punct P",
      "Connector_Punctuation Pc", "Dash_Punctuation Pd", "Open_Punctuation Ps",
      "Close_Punctuation Pe", "Initial_Punctuation Pi", "Final_Punctuation Pf",
      "Other_Punctuation Po", "Symbol S", "Math_Symbol Sm", "Currency_Symbol Sc",
      "Modifier_Symbol Sk", "Other_Symbol So", "Separator Z", "Space_Separator Zs",
      "Line_Separator Zl", "Paragraph_Separator Zp", "Other C", "Control Cc", "cntrl Cc",
      "Format Cf", "Surrogate Cs", "Private_Use Co", "Unassigned Cn"
    };
    for (String name : names) {
      String[] pair = name.split(" ");
      CATEGORIES.put(pair[0], pair[1]);
    }
  }

  private final String regex;
  private final StringBuilder out = new StringBuilder();
  private final Map<String, String> names = new HashMap<>();
  private int groups;
  private int i;

  private Patterns(String regex) {
    this.regex = regex;
  }

  /** Compiles a schema's regular expression. */
  public static Pattern compile(String regex) {
    return CACHE.computeIfAbsent(
        regex,
        r -> {
          try {
            return Pattern.compile(new Patterns(r).translate());
          } catch (PatternSyntaxException e) {
            throw new JsonException("Not a regular expression: " + r, e);
          }
        });
  }

  private String translate() {
    findGroups();
    while (i < regex.length()) {
      char c = regex.charAt(i++);
      switch (c) {
        case '\\' -> escape(false);
        case '[' -> characters();
        case '$' -> out.append("\\z");
        case '.' -> out.append("[^\\n\\r\\u2028\\u2029]");
        case '{' -> out.append(isCount() ? "{" : "\\{");
        case '(' -> {
          out.append(c);
          if (startsGroupName(i)) {
            int end = regex.indexOf('>', i);
            out.append("?<").append(names.get(regex.substring(i + 2, end))).append('>');
            i = end + 1;
          }
        }
        default -> out.append(c);
      }
    }
    return out.toString();
  }

  /** Counts the groups and gives those with names one that Java accepts. */
  private void findGroups() {
    boolean inClass = false;
    for (int at = 0; at < regex.length(); at++) {
      char c = regex.charAt(at);
      if (c == '\\') {
        at++;
      } else if (inClass) {
        inClass = c != ']';
      } else if (c == '[') {
        inClass = true;
      } else if (c == '(') {
        if (startsGroupName(at + 1)) {
          groups++;
          names.put(regex.substring(at + 3, regex.indexOf('>', at)), "group" + groups);
        } else if (!regex.startsWith("?", at + 1)) {
          groups++;
        }
      }
    }
  }

  private boolean startsGroupName(int at) {
    return regex.startsWith("?<", at)
        && !regex.startsWith("=", at + 2)
        && !regex.startsWith("!", at + 2)
        && regex.indexOf('>', at) > 0;
  }

  /** Whether what follows an opening brace makes it a count, such as {@code {2,5}}. */
  private boolean isCount() {
    int at = digits(i);
    if (at == i) {
      return false;
    }
    if (regex.startsWith(",", at)) {
      at = digits(at + 1);
    }
    return regex.startsWith("}", at);
  }

  private int digits(int at) {
    while (at < regex.length() && regex.charAt(at) >= '0' && regex.charAt(at) <= '9') {
      at++;
    }
    return at;
  }

  /** Copies what is between brackets. */
  private void characters() {
    boolean negated = regex.startsWith("^", i);
    if (negated) {
      i++;
    }
    if (regex.startsWith("]", i)) {
      // Nothing, or anything. Java would read on to the next bracket.
      i++;
      out.append(negated ? "[\\s\\S]" : "(?!)");
      return;
    }
    out.append(negated ? "[^" : "[");
    while (i < regex.length()) {
      char c = regex.charAt(i++);
      if (c == ']') {
        out.append(c);
        return;
      }
      if (c == '\\') {
        escape(true);
        continue;
      }
      if (c == '[' || c == '&' || c == '^') {
        out.append('\\');
      }
      out.append(c);
    }
  }

  /** Translates what follows a backslash. */
  private void escape(boolean inClass) {
    if (i == regex.length()) {
      out.append('\\');
      return;
    }
    char c = regex.charAt(i++);
    switch (c) {
      case 'd' -> out.append(inClass ? "0-9" : "[0-9]");
      case 's' -> out.append(inClass ? SPACE : "[" + SPACE + "]");
      case 'S' -> out.append("[^").append(SPACE).append(']');
      case 'D', 'w', 'W', 'n', 'r', 't', 'f' -> out.append('\\').append(c);
      case 'v' -> out.append("\\x0B");
      case 'b' ->
          out.append(
              inClass ? "\\x08" : "(?:(?<=[0-9A-Za-z_])(?![0-9A-Za-z_])|(?<![0-9A-Za-z_])(?=[0-9A-Za-z_]))");
      case 'B' ->
          out.append(
              inClass ? "B" : "(?:(?<=[0-9A-Za-z_])(?=[0-9A-Za-z_])|(?<![0-9A-Za-z_])(?![0-9A-Za-z_]))");
      case 'p', 'P' -> property(c);
      case 'x' -> hex(c, 2);
      case 'u' -> {
        int end = regex.startsWith("{", i) ? regex.indexOf('}', i) : -1;
        if (end > i + 1 && isHex(i + 1, end)) {
          out.append("\\x").append(regex, i, end + 1);
          i = end + 1;
        } else {
          hex(c, 4);
        }
      }
      case 'c' -> {
        if (i < regex.length() && isLetter(regex.charAt(i))) {
          literal(regex.charAt(i++) % 32);
        } else {
          out.append("\\\\c");
        }
      }
      case 'k' -> {
        int end = regex.startsWith("<", i) ? regex.indexOf('>', i) : -1;
        String name = end < 0 ? null : names.get(regex.substring(i + 1, end));
        if (name == null || inClass) {
          out.append(c);
        } else {
          out.append("\\k<").append(name).append('>');
          i = end + 1;
        }
      }
      case '0', '1', '2', '3', '4', '5', '6', '7', '8', '9' -> number(inClass);
      default -> {
        // Letters that mean something to Java alone, such as \h and \Z, are just those letters.
        if (!isLetter(c)) {
          out.append('\\');
        }
        out.append(c);
      }
    }
  }

  /** A reference to a group, or else a character by its octal code. */
  private void number(boolean inClass) {
    int start = i - 1;
    int end = digits(start);
    if (!inClass && regex.charAt(start) != '0' && end - start < 4) {
      int group = Integer.parseInt(regex.substring(start, end));
      if (group <= groups) {
        // The empty group keeps a digit that follows apart.
        out.append('\\').append(group).append("(?:)");
        i = end;
        return;
      }
    }
    int code = 0;
    i = start;
    while (i < end && i < start + 3 && regex.charAt(i) < '8' && code * 8 + regex.charAt(i) - '0' < 256) {
      code = code * 8 + regex.charAt(i++) - '0';
    }
    if (i == start) {
      out.append(regex.charAt(i++));
    } else {
      literal(code);
    }
  }

  private void property(char letter) {
    int end = regex.startsWith("{", i) ? regex.indexOf('}', i) : -1;
    if (end < 0) {
      out.append(letter);
      return;
    }
    String name = regex.substring(i + 1, end);
    i = end + 1;
    int equals = name.indexOf('=');
    if (equals > 0) {
      String kind = name.substring(0, equals);
      String value = name.substring(equals + 1);
      if (kind.equals("General_Category") || kind.equals("gc")) {
        name = CATEGORIES.getOrDefault(value, value);
      } else {
        name = kind + "=" + value;
      }
    } else if (CATEGORIES.containsKey(name)) {
      name = CATEGORIES.get(name);
    } else if (name.equals("Any")) {
      out.append(letter == 'p' ? "[\\s\\S]" : "[^\\s\\S]");
      return;
    } else if (name.equals("Assigned")) {
      name = "Cn";
      letter = letter == 'p' ? 'P' : 'p';
    } else if (isProperty("Is" + name)) {
      name = "Is" + name;
    }
    out.append('\\').append(letter).append('{').append(name).append('}');
  }

  /** Whether Java knows a yes-or-no property, such as {@code IsAlphabetic}. */
  private static boolean isProperty(String name) {
    // Java takes the short names of categories with this prefix too, which comes to the same.
    try {
      Pattern.compile("\\p{" + name + "}");
      return true;
    } catch (PatternSyntaxException e) {
      return false;
    }
  }

  private void hex(char letter, int length) {
    if (isHex(i, i + length)) {
      out.append('\\').append(letter).append(regex, i, i + length);
      i += length;
    } else {
      out.append(letter);
    }
  }

  private boolean isHex(int start, int end) {
    if (end > regex.length()) {
      return false;
    }
    for (int at = start; at < end; at++) {
      if (Character.digit(regex.charAt(at), 16) < 0) {
        return false;
      }
    }
    return true;
  }

  private void literal(int code) {
    out.append(String.format("\\x%02x", code));
  }

  private static boolean isLetter(char c) {
    return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
  }
}
