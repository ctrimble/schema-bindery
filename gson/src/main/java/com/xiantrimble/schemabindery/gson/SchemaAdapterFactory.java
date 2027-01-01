package com.xiantrimble.schemabindery.gson;

import com.google.gson.Gson;
import com.google.gson.JsonIOException;
import com.google.gson.JsonParseException;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.TokenReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Lets Gson read and write classes generated from JSON Schema.
 *
 * <pre>{@code
 * Gson gson = new GsonBuilder().registerTypeAdapterFactory(new SchemaAdapterFactory()).create();
 * Order order = gson.fromJson(json, Order.class);
 * }</pre>
 *
 * <p>It reads whatever it can. {@link Binder#validate} lists the rules that an object breaks. What
 * breaks a rule isn't written. Pass a {@link Binder} to refuse it on reading too, or to write it.
 *
 * <p>Pass {@link OnViolation} to refuse it while the JSON is parsed. Each object of a generated class
 * is then checked token by token. {@link ValidatingReader} does that for whatever else reads JSON.
 *
 * <p>Gson can't do without it: by itself it goes by the fields of a class and knows nothing of their
 * names in JSON.
 */
public final class SchemaAdapterFactory implements TypeAdapterFactory {
  private final Binder binder;
  private final OnViolation onViolation;

  /** A factory whose adapters read what they can, and refuse to write what breaks a rule. */
  public SchemaAdapterFactory() {
    this(Binder.create());
  }

  /** A factory with a binder of your own. */
  public SchemaAdapterFactory(Binder binder) {
    this(binder, OnViolation.REPORT);
  }

  /** A factory whose adapters check each object of a generated class while it is parsed. */
  public SchemaAdapterFactory(OnViolation onViolation) {
    this(Binder.create(), onViolation);
  }

  /**
   * A factory with a binder of your own, whose adapters check each object while it is parsed.
   *
   * @param onViolation with {@link OnViolation#REPORT} nothing is checked until you ask {@link
   *     Binder#validate} for the list, as without this setting. After {@link OnViolation#FAIL_FAST}
   *     a {@link JsonReader} of yours is still in the middle of the broken value.
   */
  public SchemaAdapterFactory(Binder binder, OnViolation onViolation) {
    this.binder = binder;
    this.onViolation = onViolation;
  }

  @Override
  @SuppressWarnings("unchecked")
  public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> type) {
    Class<? super T> raw = type.getRawType();
    return Binder.isBound(raw) ? (TypeAdapter<T>) new Adapter<>(raw) : null;
  }

  private final class Adapter<T> extends TypeAdapter<T> {
    private final Class<T> type;

    Adapter(Class<T> type) {
      this.type = type;
    }

    @Override
    public T read(JsonReader in) throws IOException {
      try {
        Tokens tokens = new Tokens(in);
        if (tokens.token() == TokenReader.Token.NULL) {
          return ofNull();
        }
        return binder.readTokens(tokens, type, onViolation);
      } catch (JsonException e) {
        throw new JsonParseException(e.getMessage() + "; at path " + in.getPreviousPath(), e);
      } catch (Failure e) {
        throw e.reason;
      }
    }

    /** Some of the classes can stand for a null. For the others it means what it always does. */
    private T ofNull() {
      try {
        return (onViolation == OnViolation.REPORT ? binder : binder.checkOnRead(true))
            .read(null, type);
      } catch (JsonException e) {
        return null;
      }
    }

    @Override
    public void write(JsonWriter out, T value) throws IOException {
      if (value == null) {
        out.nullValue();
        return;
      }
      Object json;
      try {
        json = binder.write(value);
      } catch (JsonException e) {
        throw new JsonIOException(e.getMessage(), e);
      }
      // A null in here is one that the JSON is to have, also where Gson leaves out others.
      boolean nulls = out.getSerializeNulls();
      out.setSerializeNulls(true);
      try {
        SchemaAdapterFactory.write(json, out);
      } finally {
        out.setSerializeNulls(nulls);
      }
    }
  }

  /** Carries an exception of the input through the binder, which doesn't know any. */
  private static final class Failure extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final IOException reason;

    Failure(IOException reason) {
      super(null, reason, false, false);
      this.reason = reason;
    }
  }

  /** Gson's tokens for the binder. Each is taken from the reader as soon as it is looked at. */
  private static final class Tokens implements TokenReader {
    private final JsonReader in;
    private Token token;

    /** A name, a text, or the text of a number. */
    private String text;

    /** How many objects and arrays of the value are open. */
    private int open;

    Tokens(JsonReader in) {
      this.in = in;
      next();
    }

    @Override
    public Token next() {
      try {
        JsonToken now = in.peek();
        switch (now) {
          case BEGIN_OBJECT -> {
            in.beginObject();
            open++;
            token = Token.START_OBJECT;
          }
          case NAME -> {
            text = in.nextName();
            token = Token.NAME;
          }
          case END_OBJECT -> {
            in.endObject();
            open--;
            token = Token.END_OBJECT;
          }
          case BEGIN_ARRAY -> {
            in.beginArray();
            open++;
            token = Token.START_ARRAY;
          }
          case END_ARRAY -> {
            in.endArray();
            open--;
            token = Token.END_ARRAY;
          }
          case STRING -> {
            text = in.nextString();
            token = Token.STRING;
          }
          case NUMBER -> {
            text = in.nextString();
            token = Token.NUMBER;
          }
          case BOOLEAN -> token = in.nextBoolean() ? Token.TRUE : Token.FALSE;
          case NULL -> {
            in.nextNull();
            token = Token.NULL;
          }
          default -> throw error("Unexpected " + now, null);
        }
        return token;
      } catch (IOException e) {
        throw new Failure(e);
      }
    }

    @Override
    public void skipRest() {
      while (open > 0) {
        next();
      }
    }

    @Override
    public Token token() {
      return token;
    }

    @Override
    public String name() {
      return text;
    }

    @Override
    public String text() {
      return text;
    }

    @Override
    public BigDecimal number() {
      try {
        return Numbers.parse(text);
      } catch (JsonException e) {
        throw error(e.getMessage(), e);
      }
    }

    @Override
    public RuntimeException error(String message, Throwable cause) {
      return new JsonParseException(message + "; at path " + in.getPreviousPath(), cause);
    }
  }

  private static void write(Object json, JsonWriter out) throws IOException {
    if (json == null) {
      out.nullValue();
    } else if (json instanceof Map<?, ?> map) {
      out.beginObject();
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        out.name((String) entry.getKey());
        write(entry.getValue(), out);
      }
      out.endObject();
    } else if (json instanceof List<?> list) {
      out.beginArray();
      for (Object item : list) {
        write(item, out);
      }
      out.endArray();
    } else if (json instanceof String text) {
      out.value(text);
    } else if (json instanceof Boolean flag) {
      out.value(flag);
    } else {
      out.value((Number) json);
    }
  }
}
