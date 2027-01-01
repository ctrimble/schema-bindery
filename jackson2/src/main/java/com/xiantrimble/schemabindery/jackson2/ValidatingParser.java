package com.xiantrimble.schemabindery.jackson2;

import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.util.JsonParserDelegate;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.SchemaViolationException;
import com.xiantrimble.schemabindery.runtime.StreamValidator;
import com.xiantrimble.schemabindery.runtime.Validator;
import com.xiantrimble.schemabindery.runtime.Violation;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.function.Supplier;

/**
 * A parser that checks the JSON against a schema while something else reads it.
 *
 * <pre>{@code
 * try (var parser =
 *     new ValidatingParser(mapper.createParser(file), Order.class, OnViolation.REPORT)) {
 *   JsonNode order = mapper.readTree(parser);
 *   parser.violations().forEach(System.out::println);
 * }
 * }</pre>
 *
 * <p>Every token goes through as it is, and nothing is held back. What reads from it can be a
 * mapper with any class, or code that goes from token to token. A broken rule makes the parser
 * fail, if {@link OnViolation} says so, with a {@link JsonParseException}. Its cause is a {@link
 * SchemaViolationException} with the list. After that the rest of the value goes through unchecked,
 * so that a reader of several values can go on with the next one.
 *
 * <p>If the other parser is at the start of a value already, that one is checked. Otherwise it is
 * the next one. If more values follow side by side, as in a file with one on each line, each is
 * checked.
 *
 * <p>Inside an object or list, a mapper puts its own exception around that of the parser, to say where
 * it was. Then the list is with the cause of the cause.
 *
 * <p>Only what is read is checked. If the reading stops before the end of the value, {@link
 * OnViolation#FAIL_AT_END} has no end to fail at.
 */
public final class ValidatingParser extends JsonParserDelegate {
  private final StreamValidator check;
  private final Supplier<Object> value = this::value;

  /** The value failed with its first token, so nobody knows that they are inside of it. */
  private boolean skips;

  /**
   * Checks by the schema that a class was generated from.
   *
   * @param parser where the JSON comes from
   * @param generated the class with the schema. What is read can become something else.
   */
  public ValidatingParser(JsonParser parser, Class<?> generated, OnViolation onViolation)
      throws IOException {
    this(parser, new StreamValidator(generated, onViolation));
  }

  /** Checks by any schema of a store. */
  public ValidatingParser(
      JsonParser parser,
      Validator validator,
      SchemaStore.Location schema,
      OnViolation onViolation)
      throws IOException {
    this(parser, new StreamValidator(validator, schema, onViolation));
  }

  private ValidatingParser(JsonParser parser, StreamValidator check) throws IOException {
    super(parser);
    this.check = check;
    JsonToken current = parser.currentToken();
    if (current != null && !current.isStructEnd()) {
      see(current);
    }
  }

  /** The rules that the value read last breaks, or the value being read has broken so far. */
  public List<Violation> violations() {
    return check.violations();
  }

  private JsonToken see(JsonToken token) throws IOException {
    if (token == null || token == JsonToken.NOT_AVAILABLE) {
      return token;
    }
    try {
      switch (token) {
        case START_OBJECT -> check.startObject();
        case END_OBJECT -> check.endObject();
        case START_ARRAY -> check.startArray();
        case END_ARRAY -> check.endArray();
        case FIELD_NAME -> check.name(delegate.currentName());
        default -> check.value(value);
      }
    } catch (JsonException e) {
      skips = check.depth() == 1 && token.isStructStart();
      JsonParseException failure = new JsonParseException(this, e.getMessage(), e);
      // Nobody gets to read the token that it failed at, not even by trying again.
      delegate.clearCurrentToken();
      throw failure;
    } catch (UncheckedIOException e) {
      throw e.getCause();
    }
    return token;
  }

  private Object value() {
    try {
      return read();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private Object read() throws IOException {
    JsonToken token = delegate.currentToken();
    return switch (token) {
      case VALUE_STRING -> delegate.getText();
      case VALUE_TRUE -> Boolean.TRUE;
      case VALUE_FALSE -> Boolean.FALSE;
      case VALUE_NULL -> null;
      case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> number();
      default -> throw new JsonException("Only JSON can be checked, and this is " + token);
    };
  }

  /**
   * Goes by the number's text. To ask for a {@code BigDecimal} would have the parser say from then
   * on that the number is one, and whoever reads it would get another type than without the check.
   */
  private BigDecimal number() throws IOException {
    try {
      return new BigDecimal(
          delegate.getTextCharacters(),
          delegate.getTextOffset(),
          delegate.getTextLength());
    } catch (NumberFormatException e) {
      throw new JsonException(
          delegate.isNaN()
              ? delegate.getText() + " isn't a number in JSON"
              : "The number " + delegate.getText() + " is out of range",
          e);
    }
  }

  // Every way to get to another token, by way of nextToken()

  @Override
  public JsonToken nextToken() throws IOException {
    JsonToken token = delegate.nextToken();
    while (skips && token != null && token != JsonToken.NOT_AVAILABLE) {
      see(token);
      skips = check.depth() > 0;
      token = delegate.nextToken();
    }
    return see(token);
  }

  @Override
  public JsonToken nextValue() throws IOException {
    JsonToken token = nextToken();
    return token == JsonToken.FIELD_NAME ? nextToken() : token;
  }

  @Override
  public JsonParser skipChildren() throws IOException {
    JsonToken token = delegate.currentToken();
    if (token == null || !token.isStructStart()) {
      return this;
    }
    for (int inside = 1; inside > 0; ) {
      token = nextToken();
      if (token == null || token == JsonToken.NOT_AVAILABLE) {
        throw new JsonParseException(this, "The JSON ends too early");
      }
      inside += token.isStructStart() ? 1 : token.isStructEnd() ? -1 : 0;
    }
    return this;
  }
}
