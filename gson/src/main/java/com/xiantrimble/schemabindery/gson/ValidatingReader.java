package com.xiantrimble.schemabindery.gson;

import com.google.gson.JsonParseException;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.MalformedJsonException;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.SchemaViolationException;
import com.xiantrimble.schemabindery.runtime.StreamValidator;
import com.xiantrimble.schemabindery.runtime.Validator;
import com.xiantrimble.schemabindery.runtime.Violation;
import java.io.IOException;
import java.io.Reader;
import java.util.BitSet;
import java.util.List;
import java.util.function.Supplier;

/**
 * A reader that checks the JSON against a schema while something else reads it.
 *
 * <pre>{@code
 * try (var reader = new ValidatingReader(text, Order.class, OnViolation.REPORT)) {
 *   JsonElement order = gson.fromJson(reader, JsonElement.class);
 *   reader.violations().forEach(System.out::println);
 * }
 * }</pre>
 *
 * <p>Everything goes through as it is, and nothing is held back. What reads from it can be a {@code
 * Gson} with any class, or code that goes from token to token. A broken rule makes the reader fail,
 * if {@link OnViolation} says so, with a {@link JsonParseException}. Its cause is a {@link
 * SchemaViolationException} with the list.
 *
 * <p>If more values follow side by side, each is checked. That takes {@link Strictness#LENIENT}, as
 * with any {@code JsonReader}. After {@link OnViolation#FAIL_AT_END} the next one can be read. {@link
 * OnViolation#FAIL_FAST} leaves the reader in the middle of the broken one, whose rest goes through
 * unchecked.
 *
 * <p>Only what is read is checked. If the reading stops before the end of the value, {@link
 * OnViolation#FAIL_AT_END} has no end to fail at.
 *
 * <p>It takes the JSON's text, and not another {@code JsonReader}: Gson reaches into its readers, such
 * as for the keys of a map, and wouldn't find in a wrapper what it needs.
 */
public final class ValidatingReader extends JsonReader {
  private final StreamValidator check;

  /** Which of the open levels are objects. */
  private final BitSet objects = new BitSet();

  private int depth;

  /** The next text is a property's name. Gson reads the keys of a map as if they were values. */
  private boolean atName;

  /** A text or number that was checked, but that nobody could use so far. */
  private String pending;

  private JsonToken pendingToken;

  /**
   * Checks by the schema that a class was generated from.
   *
   * @param in where the JSON comes from
   * @param generated the class with the schema. What is read can become something else.
   */
  public ValidatingReader(Reader in, Class<?> generated, OnViolation onViolation) {
    super(in);
    this.check = new StreamValidator(generated, onViolation);
  }

  /** Checks by any schema of a store. */
  public ValidatingReader(
      Reader in, Validator validator, SchemaStore.Location schema, OnViolation onViolation) {
    super(in);
    this.check = new StreamValidator(validator, schema, onViolation);
  }

  /** The rules that the value read last breaks, or the value being read has broken so far. */
  public List<Violation> violations() {
    return check.violations();
  }

  private void see(Runnable token) {
    try {
      token.run();
    } catch (JsonException e) {
      pending = null;
      throw new JsonParseException(e.getMessage() + "; at path " + getPreviousPath(), e);
    }
  }

  private void value(Supplier<?> value) {
    atName = depth > 0 && objects.get(depth - 1);
    see(() -> check.value(value));
  }

  private void start(boolean object) {
    objects.set(depth++, object);
    atName = object;
  }

  private void end() {
    depth--;
    atName = depth > 0 && objects.get(depth - 1);
  }

  private void expect(JsonToken token) {
    if (pending != null) {
      throw new IllegalStateException(
          "Expected " + token + " but was " + pendingToken + " at path " + getPreviousPath());
    }
  }

  @Override
  public void beginObject() throws IOException {
    expect(JsonToken.BEGIN_OBJECT);
    super.beginObject();
    start(true);
    see(check::startObject);
  }

  @Override
  public void endObject() throws IOException {
    expect(JsonToken.END_OBJECT);
    super.endObject();
    end();
    see(check::endObject);
  }

  @Override
  public void beginArray() throws IOException {
    expect(JsonToken.BEGIN_ARRAY);
    super.beginArray();
    start(false);
    see(check::startArray);
  }

  @Override
  public void endArray() throws IOException {
    expect(JsonToken.END_ARRAY);
    super.endArray();
    end();
    see(check::endArray);
  }

  @Override
  public boolean hasNext() throws IOException {
    return pending != null || super.hasNext();
  }

  @Override
  public JsonToken peek() throws IOException {
    return pending != null ? pendingToken : super.peek();
  }

  @Override
  public String nextName() throws IOException {
    expect(JsonToken.NAME);
    String name = super.nextName();
    atName = false;
    see(() -> check.name(name));
    return name;
  }

  @Override
  public boolean nextBoolean() throws IOException {
    expect(JsonToken.BOOLEAN);
    boolean value = super.nextBoolean();
    value(() -> value);
    return value;
  }

  @Override
  public void nextNull() throws IOException {
    expect(JsonToken.NULL);
    super.nextNull();
    value(() -> null);
  }

  /**
   * Reads a text or a number as it is written, and checks it. It stays pending until someone could
   * use it, since a number that isn't an {@code int} can still be read as a {@code double}.
   */
  private String text() throws IOException {
    if (pending == null) {
      JsonToken token = super.peek();
      String text = super.nextString();
      pending = text;
      pendingToken = token;
      if (atName) {
        atName = false;
        see(() -> check.name(text));
      } else if (token == JsonToken.NUMBER) {
        value(() -> Numbers.parse(text));
      } else {
        value(() -> text);
      }
    }
    return pending;
  }

  /** Whether {@link #text} can read what comes next. If not, Gson has the words for that. */
  private boolean isText() throws IOException {
    JsonToken next = peek();
    return next == JsonToken.STRING || next == JsonToken.NUMBER;
  }

  @Override
  public String nextString() throws IOException {
    String text = text();
    pending = null;
    return text;
  }

  // Numbers, by the rules that Gson has for them

  @Override
  public double nextDouble() throws IOException {
    if (!isText()) {
      return super.nextDouble();
    }
    double value = Double.parseDouble(text());
    if (getStrictness() != Strictness.LENIENT && (Double.isNaN(value) || Double.isInfinite(value))) {
      throw new MalformedJsonException(
          "JSON forbids NaN and infinities: " + value + " at path " + getPreviousPath());
    }
    pending = null;
    return value;
  }

  @Override
  public long nextLong() throws IOException {
    if (!isText()) {
      return super.nextLong();
    }
    String text = text();
    long value;
    try {
      value = Long.parseLong(text);
    } catch (NumberFormatException e) {
      double number = Double.parseDouble(text);
      value = (long) number;
      if (value != number) {
        throw new NumberFormatException(
            "Expected a long but was " + text + " at path " + getPreviousPath());
      }
    }
    pending = null;
    return value;
  }

  @Override
  public int nextInt() throws IOException {
    if (!isText()) {
      return super.nextInt();
    }
    String text = text();
    int value;
    try {
      value = Integer.parseInt(text);
    } catch (NumberFormatException e) {
      double number = Double.parseDouble(text);
      value = (int) number;
      if (value != number) {
        throw new NumberFormatException(
            "Expected an int but was " + text + " at path " + getPreviousPath());
      }
    }
    pending = null;
    return value;
  }

  /** What is skipped is checked too. */
  @Override
  public void skipValue() throws IOException {
    int outside = depth;
    do {
      switch (peek()) {
        case BEGIN_OBJECT -> beginObject();
        case END_OBJECT -> endObject();
        case BEGIN_ARRAY -> beginArray();
        case END_ARRAY -> endArray();
        case NAME -> nextName();
        case STRING, NUMBER -> nextString();
        case BOOLEAN -> nextBoolean();
        case NULL -> nextNull();
        case END_DOCUMENT -> {
          return;
        }
      }
    } while (depth > outside);
  }
}
