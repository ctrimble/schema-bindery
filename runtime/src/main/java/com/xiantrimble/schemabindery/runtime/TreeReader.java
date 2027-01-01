package com.xiantrimble.schemabindery.runtime;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Iterator;
import java.util.Map;

/** Gives the tokens of JSON that is held in plain Java values. */
final class TreeReader implements TokenReader {
  private Token token;

  /** The value that starts here, or the entry at a name. */
  private Object current;

  private Open open;

  /** An object or array that was entered, and what is left of it. */
  private record Open(boolean object, Iterator<?> rest, Open outer) {}

  TreeReader(Object json) {
    enter(json);
  }

  private Token enter(Object json) {
    current = json;
    token =
        json == null
            ? Token.NULL
            : json instanceof String
                ? Token.STRING
                : json instanceof Number
                    ? Token.NUMBER
                    : json instanceof Boolean flag
                        ? flag ? Token.TRUE : Token.FALSE
                        : json instanceof Map
                            ? Token.START_OBJECT
                            : json instanceof Collection ? Token.START_ARRAY : Token.OTHER;
    return token;
  }

  @Override
  public Token token() {
    return token;
  }

  @Override
  public Token next() {
    if (token == Token.NAME) {
      return enter(((Map.Entry<?, ?>) current).getValue());
    }
    if (token == Token.START_OBJECT) {
      open = new Open(true, ((Map<?, ?>) current).entrySet().iterator(), open);
    } else if (token == Token.START_ARRAY) {
      open = new Open(false, ((Collection<?>) current).iterator(), open);
    }
    if (!open.rest.hasNext()) {
      token = open.object ? Token.END_OBJECT : Token.END_ARRAY;
      open = open.outer;
    } else if (open.object) {
      current = open.rest.next();
      token = Token.NAME;
    } else {
      enter(open.rest.next());
    }
    return token;
  }

  @Override
  public String name() {
    return (String) ((Map.Entry<?, ?>) current).getKey();
  }

  @Override
  public String text() {
    return (String) current;
  }

  @Override
  public BigDecimal number() {
    return Json.decimal((Number) current);
  }

  /** The value itself, and not a copy. */
  @Override
  public Object value() {
    if (token == Token.START_OBJECT) {
      token = Token.END_OBJECT;
    } else if (token == Token.START_ARRAY) {
      token = Token.END_ARRAY;
    }
    return current;
  }

  /** Does nothing, since nobody is waiting for what comes after the value. */
  @Override
  public void skipRest() {}

  @Override
  public RuntimeException error(String message, Throwable cause) {
    return new JsonException(message, cause);
  }
}
