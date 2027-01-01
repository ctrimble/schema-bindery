package com.xiantrimble.schemabindery.jsonb;

import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaValue;
import com.xiantrimble.schemabindery.runtime.TokenReader.Token;
import com.xiantrimble.schemabindery.runtime.TokenReader;
import jakarta.json.JsonNumber;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import jakarta.json.bind.JsonbException;
import jakarta.json.bind.serializer.DeserializationContext;
import jakarta.json.bind.serializer.JsonbDeserializer;
import jakarta.json.stream.JsonParser.Event;
import jakarta.json.stream.JsonParser;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.Queue;

/**
 * Lets JSON-B read classes generated from JSON Schema. {@link SchemaSerializer} writes them.
 *
 * <pre>{@code
 * Jsonb jsonb = JsonbBuilder.create(
 *     new JsonbConfig()
 *         .withDeserializers(new SchemaDeserializer())
 *         .withSerializers(new SchemaSerializer()));
 * Order order = jsonb.fromJson(json, Order.class);
 * }</pre>
 *
 * <p>JSON-B finds them by the interface {@link SchemaValue}, which the classes have if they are
 * generated with the {@code jsonb} setting. By itself JSON-B goes by the getters of a class and
 * knows nothing of their names in JSON.
 *
 * <p>It reads whatever it can. {@link Binder#validate} lists the rules that an object breaks. What
 * breaks a rule isn't written. Pass a {@link Binder} to refuse it on reading too, or to write it.
 *
 * <p>Pass {@link OnViolation} to refuse it while the JSON is parsed. Each object of a generated class
 * is then checked token by token. {@link ValidatingParser} does that for whatever else reads JSON.
 *
 * <p>Johnzon has read the whole document by the time it asks for an object. So there a broken rule
 * doesn't save it any parsing.
 */
public final class SchemaDeserializer implements JsonbDeserializer<SchemaValue> {
  private final Binder binder;
  private final OnViolation onViolation;

  /** A deserializer that reads what it can. */
  public SchemaDeserializer() {
    this(Binder.create());
  }

  /** A deserializer with a binder of your own. */
  public SchemaDeserializer(Binder binder) {
    this(binder, OnViolation.REPORT);
  }

  /** A deserializer that checks each object of a generated class while it is parsed. */
  public SchemaDeserializer(OnViolation onViolation) {
    this(Binder.create(), onViolation);
  }

  /**
   * A deserializer with a binder of your own that checks each object while it is parsed.
   *
   * @param onViolation with {@link OnViolation#REPORT} nothing is checked until you ask {@link
   *     Binder#validate} for the list, as without this setting
   */
  public SchemaDeserializer(Binder binder, OnViolation onViolation) {
    this.binder = binder;
    this.onViolation = onViolation;
  }

  @Override
  public SchemaValue deserialize(JsonParser in, DeserializationContext context, Type type) {
    if (!(type instanceof Class<?> raw) || !Binder.isBound(raw)) {
      throw new JsonbException(type.getTypeName() + " isn't a class generated from a schema");
    }
    try {
      Tokens tokens = new Tokens(in);
      return (SchemaValue)
          (tokens.token() == Token.NULL
              ? ofNull(raw)
              : binder.readTokens(tokens, raw, onViolation));
    } catch (JsonException e) {
      throw new JsonbException(e.getMessage(), e);
    }
  }

  /** Some of the classes can stand for a null. For the others it means what it always does. */
  private Object ofNull(Class<?> type) {
    try {
      return (onViolation == OnViolation.REPORT ? binder : binder.checkOnRead(true))
          .read(null, type);
    } catch (JsonException e) {
      return null;
    }
  }

  /**
   * The tokens of the value that the parser is for.
   *
   * <p>Yasson has taken the first one already, Johnzon hasn't, and neither parser can say where it is.
   * What follows tells it: a key or the end of an object can only be inside one, and after a whole
   * value there is nothing more. So if the parser goes on with a value, that is read ahead. It is the
   * first item of a list if something follows it.
   */
  private static final class Tokens implements TokenReader {
    private final JsonParser in;
    private final Queue<Ahead> ahead = new ArrayDeque<>();
    private Token token;

    /** What the token holds, if someone has asked for it: a name, a text or a number. */
    private Object content;

    /** How many objects and arrays of the value are open. */
    private int open;

    /** A token that was read before its turn. */
    private record Ahead(Token token, Object content) {}

    Tokens(JsonParser in) {
      this.in = in;
      if (!in.hasNext()) {
        simple(in.getValue());
        return;
      }
      Token first = token(in.next());
      switch (first) {
        case NAME, END_OBJECT -> enter(Token.START_OBJECT, first);
        case END_ARRAY -> enter(Token.START_ARRAY, first);
        default -> {
          int inside = 0;
          for (Token now = first; ; now = token(in.next())) {
            ahead.add(new Ahead(now, content(now)));
            inside += change(now);
            if (inside == 0) {
              break;
            }
          }
          if (in.hasNext()) {
            at(Token.START_ARRAY);
          } else {
            next();
          }
        }
      }
    }

    private void enter(Token start, Token first) {
      ahead.add(new Ahead(first, content(first)));
      at(start);
    }

    private void simple(JsonValue value) {
      switch (value.getValueType()) {
        case STRING -> {
          at(Token.STRING);
          content = ((JsonString) value).getString();
        }
        case NUMBER -> {
          at(Token.NUMBER);
          content = Numbers.check(((JsonNumber) value).bigDecimalValue());
        }
        case TRUE -> at(Token.TRUE);
        case FALSE -> at(Token.FALSE);
        case NULL -> at(Token.NULL);
        default -> throw new JsonbException("Unexpected " + value.getValueType());
      }
    }

    private static Token token(Event event) {
      return switch (event) {
        case START_OBJECT -> Token.START_OBJECT;
        case KEY_NAME -> Token.NAME;
        case END_OBJECT -> Token.END_OBJECT;
        case START_ARRAY -> Token.START_ARRAY;
        case END_ARRAY -> Token.END_ARRAY;
        case VALUE_STRING -> Token.STRING;
        case VALUE_NUMBER -> Token.NUMBER;
        case VALUE_TRUE -> Token.TRUE;
        case VALUE_FALSE -> Token.FALSE;
        case VALUE_NULL -> Token.NULL;
      };
    }

    private static int change(Token token) {
      return switch (token) {
        case START_OBJECT, START_ARRAY -> 1;
        case END_OBJECT, END_ARRAY -> -1;
        default -> 0;
      };
    }

    /** What the parser has for the token that it is at. */
    private Object content(Token of) {
      return switch (of) {
        case NAME, STRING -> in.getString();
        case NUMBER -> Numbers.check(in.getBigDecimal());
        default -> null;
      };
    }

    private Token at(Token now) {
      open += change(now);
      token = now;
      content = null;
      return now;
    }

    @Override
    public Token next() {
      Ahead first = ahead.poll();
      if (first == null) {
        return at(token(in.next()));
      }
      at(first.token);
      content = first.content;
      return token;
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

    private Object content() {
      if (content == null) {
        content = content(token);
      }
      return content;
    }

    @Override
    public String name() {
      return (String) content();
    }

    @Override
    public String text() {
      return (String) content();
    }

    @Override
    public BigDecimal number() {
      return (BigDecimal) content();
    }

    @Override
    public RuntimeException error(String message, Throwable cause) {
      return new JsonbException(message, cause);
    }
  }
}
