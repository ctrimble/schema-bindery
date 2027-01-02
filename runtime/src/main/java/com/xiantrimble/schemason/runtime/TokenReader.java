package com.xiantrimble.schemason.runtime;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JSON that a parser gives token by token, for {@link Binder#readTokens(TokenReader, Class)}.
 *
 * <p>An adapter for a JSON library puts one of these around the library's parser.
 */
public interface TokenReader {
  /** What the parser is at. */
  enum Token {
    /** An object starts. */
    START_OBJECT,
    /** The name of a property. */
    NAME,
    /** An object ends. */
    END_OBJECT,
    /** An array starts. */
    START_ARRAY,
    /** An array ends. */
    END_ARRAY,
    /** A string. */
    STRING,
    /** A number. */
    NUMBER,
    /** {@code true}. */
    TRUE,
    /** {@code false}. */
    FALSE,
    /** {@code null}. */
    NULL,
    /** A Java value that isn't one of JSON's, for a converter. Parsers don't give this. */
    OTHER
  }

  /** The token that the parser is at. */
  Token token();

  /** Goes on to the next token. There always is one, as nobody goes past the end of a value. */
  Token next();

  /** The name, at a {@link Token#NAME}. */
  String name();

  /** The text, at a {@link Token#STRING}. */
  String text();

  /** The number with all its digits, at a {@link Token#NUMBER}. */
  BigDecimal number();

  /** Goes on to the last token of the value from wherever in it the parser is. */
  void skipRest();

  /**
   * An error at this place, of the kind that the library has for bad JSON.
   *
   * @param cause what is wrong, or null if the message says it all. It is a {@link
   *     SchemaViolationException} for broken rules.
   */
  RuntimeException error(String message, Throwable cause);

  /**
   * Reads the value that starts here as plain Java values, and stops at its last token.
   *
   * @return a map, a list, a {@code String}, a {@code BigDecimal}, a {@code Boolean} or {@code null}
   */
  default Object value() {
    return switch (token()) {
      case START_OBJECT -> {
        Map<String, Object> out = new LinkedHashMap<>();
        while (next() != Token.END_OBJECT) {
          String name = name();
          if (out.containsKey(name)) {
            throw twice(name);
          }
          next();
          out.put(name, value());
        }
        yield out;
      }
      case START_ARRAY -> {
        List<Object> out = new ArrayList<>();
        while (next() != Token.END_ARRAY) {
          out.add(value());
        }
        yield out;
      }
      case STRING -> text();
      case NUMBER -> number();
      case TRUE -> Boolean.TRUE;
      case FALSE -> Boolean.FALSE;
      case NULL -> null;
      default -> throw error("Unexpected " + token(), null);
    };
  }

  /** The error for an object that has a key twice. Nobody can say which of the two counts. */
  default RuntimeException twice(String name) {
    return error("The key \"" + name + "\" is there twice", null);
  }
}
