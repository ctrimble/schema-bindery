package com.xiantrimble.schemabindery.jsonb;

import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.SchemaViolationException;
import com.xiantrimble.schemabindery.runtime.StreamValidator;
import com.xiantrimble.schemabindery.runtime.Validator;
import com.xiantrimble.schemabindery.runtime.Violation;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonValue;
import jakarta.json.spi.JsonProvider;
import jakarta.json.stream.JsonLocation;
import jakarta.json.stream.JsonParser;
import jakarta.json.stream.JsonParsingException;
import java.math.BigDecimal;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * A parser that checks the JSON against a schema while something else reads it.
 *
 * <pre>{@code
 * try (var parser =
 *     new ValidatingParser(Json.createParser(file), Order.class, OnViolation.REPORT)) {
 *   MyOrder order = ((YassonJsonb) jsonb).fromJson(parser, MyOrder.class);
 *   parser.violations().forEach(System.out::println);
 * }
 * }</pre>
 *
 * <p>JSON-B itself has no method that takes a parser. Yasson has one in {@code YassonJsonb}, and
 * Johnzon in {@code JohnzonJsonb}. Code that goes from event to event needs neither.
 *
 * <p>Every event goes through as it is, and nothing is held back. A broken rule makes the parser
 * fail, if {@link OnViolation} says so, with a {@link JsonParsingException}. Its cause is a {@link
 * SchemaViolationException} with the list. After that the rest of the value goes through unchecked.
 *
 * <p>If the other parser says that it is at the start of a value already, that one is checked.
 * Otherwise it is the next one, and each that follows side by side.
 *
 * <p>Only what is read is checked. If the reading stops before the end of the value, {@link
 * OnViolation#FAIL_AT_END} has no end to fail at.
 */
public final class ValidatingParser implements JsonParser {
  private final JsonParser parser;
  private final StreamValidator check;
  private final Supplier<Object> value = this::value;
  private Event current;

  /** Which of the levels that were opened here are objects. */
  private final BitSet objects = new BitSet();

  private int depth;

  /**
   * Checks by the schema that a class was generated from.
   *
   * @param parser where the JSON comes from
   * @param generated the class with the schema. What is read can become something else.
   */
  public ValidatingParser(JsonParser parser, Class<?> generated, OnViolation onViolation) {
    this(parser, new StreamValidator(generated, onViolation));
  }

  /** Checks by any schema of a store. */
  public ValidatingParser(
      JsonParser parser,
      Validator validator,
      SchemaStore.Location schema,
      OnViolation onViolation) {
    this(parser, new StreamValidator(validator, schema, onViolation));
  }

  private ValidatingParser(JsonParser parser, StreamValidator check) {
    this.parser = parser;
    this.check = check;
    Event start;
    try {
      start = parser.currentEvent();
    } catch (UnsupportedOperationException e) {
      // From before JSON-P 2.1.
      start = null;
    }
    if (start != null && start != Event.END_OBJECT && start != Event.END_ARRAY) {
      see(start);
    }
  }

  /** The rules that the value read last breaks, or the value being read has broken so far. */
  public List<Violation> violations() {
    return check.violations();
  }

  private Event see(Event event) {
    current = event;
    try {
      switch (event) {
        case START_OBJECT -> {
          objects.set(depth++);
          check.startObject();
        }
        case START_ARRAY -> {
          objects.clear(depth++);
          check.startArray();
        }
        case END_OBJECT -> {
          depth = Math.max(0, depth - 1);
          check.endObject();
        }
        case END_ARRAY -> {
          depth = Math.max(0, depth - 1);
          check.endArray();
        }
        case KEY_NAME -> check.name(parser.getString());
        default -> check.value(value);
      }
    } catch (JsonException e) {
      throw new JsonParsingException(e.getMessage(), e, parser.getLocation());
    }
    return event;
  }

  private Object value() {
    return switch (current) {
      case VALUE_STRING -> parser.getString();
      case VALUE_NUMBER -> Numbers.check(parser.getBigDecimal());
      case VALUE_TRUE -> Boolean.TRUE;
      case VALUE_FALSE -> Boolean.FALSE;
      default -> null;
    };
  }

  @Override
  public boolean hasNext() {
    return parser.hasNext();
  }

  @Override
  public Event next() {
    return see(parser.next());
  }

  @Override
  public Event currentEvent() {
    return current;
  }

  @Override
  public String getString() {
    return parser.getString();
  }

  @Override
  public boolean isIntegralNumber() {
    return parser.isIntegralNumber();
  }

  @Override
  public int getInt() {
    return parser.getInt();
  }

  @Override
  public long getLong() {
    return parser.getLong();
  }

  @Override
  public BigDecimal getBigDecimal() {
    return parser.getBigDecimal();
  }

  @Override
  public JsonLocation getLocation() {
    return parser.getLocation();
  }

  @Override
  public void close() {
    parser.close();
  }

  // What reads on, by way of next()

  @Override
  public JsonValue getValue() {
    if (current == Event.START_OBJECT) {
      return getObject();
    }
    return current == Event.START_ARRAY ? getArray() : parser.getValue();
  }

  @Override
  public JsonObject getObject() {
    expect(Event.START_OBJECT);
    JsonObjectBuilder out = Builders.JSON.createObjectBuilder();
    while (next() != Event.END_OBJECT) {
      String name = getString();
      next();
      out.add(name, getValue());
    }
    return out.build();
  }

  @Override
  public JsonArray getArray() {
    expect(Event.START_ARRAY);
    JsonArrayBuilder out = Builders.JSON.createArrayBuilder();
    while (next() != Event.END_ARRAY) {
      out.add(getValue());
    }
    return out.build();
  }

  @Override
  public Stream<JsonValue> getArrayStream() {
    expect(Event.START_ARRAY);
    return stream(() -> next() == Event.END_ARRAY ? null : getValue());
  }

  @Override
  public Stream<Map.Entry<String, JsonValue>> getObjectStream() {
    expect(Event.START_OBJECT);
    return stream(
        () -> {
          if (next() == Event.END_OBJECT) {
            return null;
          }
          String name = getString();
          next();
          return Map.entry(name, getValue());
        });
  }

  @Override
  public Stream<JsonValue> getValueStream() {
    if (depth > 0) {
      throw new IllegalStateException("The parser is inside a value");
    }
    return stream(
        () -> {
          if (!hasNext()) {
            return null;
          }
          next();
          return getValue();
        });
  }

  @Override
  public void skipObject() {
    if (depth > 0 && objects.get(depth - 1)) {
      skip();
    }
  }

  @Override
  public void skipArray() {
    if (depth > 0 && !objects.get(depth - 1)) {
      skip();
    }
  }

  private void skip() {
    for (int outside = depth - 1; depth > outside; ) {
      next();
    }
  }

  private void expect(Event event) {
    if (current != event) {
      throw new IllegalStateException("Expected " + event + " but was " + current);
    }
  }

  /** A stream of what a supplier gives until that is null. */
  private static <T> Stream<T> stream(Supplier<T> next) {
    return StreamSupport.stream(
        new Spliterators.AbstractSpliterator<T>(Long.MAX_VALUE, Spliterator.ORDERED) {
          @Override
          public boolean tryAdvance(Consumer<? super T> action) {
            T value = next.get();
            if (value == null) {
              return false;
            }
            action.accept(value);
            return true;
          }
        },
        false);
  }

  /** Looked up when the first object or array is put together, as most readers never ask for one. */
  private static final class Builders {
    static final JsonProvider JSON = JsonProvider.provider();
  }
}
