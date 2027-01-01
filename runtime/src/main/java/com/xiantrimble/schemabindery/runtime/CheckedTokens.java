package com.xiantrimble.schemabindery.runtime;

import java.math.BigDecimal;
import java.util.function.Supplier;

/**
 * Sits between a library's tokens and the binder, and checks each token before the binder gets it.
 *
 * <p>A text or number is only taken from the parser once, for both.
 */
final class CheckedTokens implements TokenReader {
  private final TokenReader tokens;
  private final TokenValidator check;
  private final Supplier<Object> value = this::value;
  private Token token;

  /** How many objects and arrays of the value are open. */
  private int open;

  /** What the token holds, if someone has asked for it: a name, a text or a number. */
  private Object content;

  CheckedTokens(TokenReader tokens, TokenValidator check) {
    this.tokens = tokens;
    this.check = check;
    token = tokens.token();
    see();
  }

  private void see() {
    try {
      switch (token) {
        case START_OBJECT -> {
          open++;
          check.startObject();
        }
        case NAME -> check.name(name());
        case END_OBJECT -> {
          open--;
          check.endObject();
        }
        case START_ARRAY -> {
          open++;
          check.startArray();
        }
        case END_ARRAY -> {
          open--;
          check.endArray();
        }
        default -> check.value(value);
      }
    } catch (JsonException e) {
      throw tokens.error(e.getMessage(), e);
    }
  }

  @Override
  public Token token() {
    return token;
  }

  @Override
  public Token next() {
    token = tokens.next();
    content = null;
    see();
    return token;
  }

  @Override
  public String name() {
    if (content == null) {
      content = tokens.name();
    }
    return (String) content;
  }

  @Override
  public String text() {
    if (content == null) {
      content = tokens.text();
    }
    return (String) content;
  }

  @Override
  public BigDecimal number() {
    if (content == null) {
      content = tokens.number();
    }
    return (BigDecimal) content;
  }

  /** What is skipped is checked too. */
  @Override
  public void skipRest() {
    while (open > 0) {
      next();
    }
  }

  @Override
  public RuntimeException error(String message, Throwable cause) {
    return tokens.error(message, cause);
  }
}
