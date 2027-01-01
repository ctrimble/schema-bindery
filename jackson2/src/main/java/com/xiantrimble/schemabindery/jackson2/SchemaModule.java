package com.xiantrimble.schemabindery.jackson2;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.Version;
import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.DeserializationConfig;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.Module;
import com.fasterxml.jackson.databind.SerializationConfig;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.deser.Deserializers;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.fasterxml.jackson.databind.jsontype.TypeDeserializer;
import com.fasterxml.jackson.databind.jsontype.TypeSerializer;
import com.fasterxml.jackson.databind.ser.Serializers;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaViolationException;
import com.xiantrimble.schemabindery.runtime.TokenReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Lets Jackson 2 read and write classes generated from JSON Schema.
 *
 * <pre>{@code
 * ObjectMapper mapper = new ObjectMapper().registerModule(new SchemaModule());
 * Order order = mapper.readValue(json, Order.class);
 * }</pre>
 *
 * <p>It reads whatever it can. {@link Binder#validate} lists the rules that an object breaks. What
 * breaks a rule isn't written. Pass a {@link Binder} to refuse it on reading too, or to write it.
 *
 * <p>Pass {@link OnViolation} to refuse it while the JSON is parsed. Each object of a generated class
 * is then checked token by token. {@link ValidatingParser} does that for whatever else reads JSON.
 */
public final class SchemaModule extends Module {
  private final transient Binder binder;
  private final OnViolation onViolation;

  /** A module that reads what it can, and refuses to write what breaks a rule. */
  public SchemaModule() {
    this(Binder.create());
  }

  /** A module with a binder of your own. */
  public SchemaModule(Binder binder) {
    this(binder, OnViolation.REPORT);
  }

  /** A module that checks each object of a generated class while it is parsed. */
  public SchemaModule(OnViolation onViolation) {
    this(Binder.create(), onViolation);
  }

  /**
   * A module with a binder of your own that checks each object while it is parsed.
   *
   * @param onViolation with {@link OnViolation#REPORT} nothing is checked until you ask {@link
   *     Binder#validate} for the list, as without this setting
   */
  public SchemaModule(Binder binder, OnViolation onViolation) {
    this.binder = binder;
    this.onViolation = onViolation;
  }

  @Override
  public String getModuleName() {
    return "schema-bindery";
  }

  @Override
  public Version version() {
    return Version.unknownVersion();
  }

  @Override
  public void setupModule(SetupContext context) {
    context.addDeserializers(
        new Deserializers.Base() {
          @Override
          public JsonDeserializer<?> findBeanDeserializer(
              JavaType type, DeserializationConfig config, BeanDescription description) {
            return Binder.isBound(type.getRawClass()) ? new Reader(type.getRawClass()) : null;
          }

          @Override
          public JsonDeserializer<?> findEnumDeserializer(
              Class<?> type, DeserializationConfig config, BeanDescription description) {
            return Binder.isBound(type) ? new Reader(type) : null;
          }
        });
    context.addSerializers(
        new Serializers.Base() {
          @Override
          public JsonSerializer<?> findSerializer(
              SerializationConfig config, JavaType type, BeanDescription description) {
            return Binder.isBound(type.getRawClass()) ? new Writer() : null;
          }
        });
  }

  private final class Reader extends StdDeserializer<Object> {
    private static final long serialVersionUID = 1L;
    private final Class<?> type;

    Reader(Class<?> type) {
      super(type);
      this.type = type;
    }

    @Override
    public Object deserialize(JsonParser parser, DeserializationContext context) throws IOException {
      try {
        return binder.readTokens(new Tokens(parser, type), type, onViolation);
      } catch (JsonException e) {
        throw misfit(parser, type, e.getMessage(), e);
      } catch (Failure e) {
        throw e.reason;
      }
    }

    @Override
    public Object getNullValue(DeserializationContext context) {
      // Some of the classes can stand for a null. For the others it means what it always does.
      try {
        return (onViolation == OnViolation.REPORT ? binder : binder.checkOnRead(true))
            .read(null, type);
      } catch (JsonException e) {
        return null;
      }
    }

    @Override
    public Object deserializeWithType(
        JsonParser parser, DeserializationContext context, TypeDeserializer typed) throws IOException {
      return deserialize(parser, context);
    }
  }

  /** Carries an exception of Jackson's or of the input through the binder, which doesn't know any. */
  private static final class Failure extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final IOException reason;

    Failure(IOException reason) {
      super(null, reason, false, false);
      this.reason = reason;
    }
  }

  /** Jackson's tokens for the binder. */
  private static final class Tokens implements TokenReader {
    private final JsonParser parser;
    private final Class<?> type;
    private Token token;

    /** How many objects and arrays of the value are open. */
    private int open;

    Tokens(JsonParser parser, Class<?> type) {
      this.parser = parser;
      this.type = type;
      at(parser.currentToken());
    }

    private Token at(JsonToken now) {
      if (now == null) {
        throw error("The JSON ends too early", null);
      }
      token =
          switch (now) {
            case START_OBJECT -> Token.START_OBJECT;
            case FIELD_NAME -> Token.NAME;
            case END_OBJECT -> Token.END_OBJECT;
            case START_ARRAY -> Token.START_ARRAY;
            case END_ARRAY -> Token.END_ARRAY;
            case VALUE_STRING -> Token.STRING;
            case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> Token.NUMBER;
            case VALUE_TRUE -> Token.TRUE;
            case VALUE_FALSE -> Token.FALSE;
            case VALUE_NULL -> Token.NULL;
            default -> throw error("Unexpected " + now, null);
          };
      if (now.isStructStart()) {
        open++;
      } else if (now.isStructEnd()) {
        open--;
      }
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

    @Override
    public Token next() {
      try {
        return at(parser.nextToken());
      } catch (IOException e) {
        throw new Failure(e);
      }
    }

    @Override
    public String name() {
      try {
        return parser.currentName();
      } catch (IOException e) {
        throw new Failure(e);
      }
    }

    @Override
    public String text() {
      try {
        return parser.getText();
      } catch (IOException e) {
        throw new Failure(e);
      }
    }

    @Override
    public BigDecimal number() {
      try {
        if (parser.currentToken() == JsonToken.VALUE_NUMBER_FLOAT) {
          return parser.getDecimalValue();
        }
        return parser.getNumberType() == JsonParser.NumberType.BIG_INTEGER
            ? new BigDecimal(parser.getBigIntegerValue())
            : BigDecimal.valueOf(parser.getLongValue());
      } catch (IOException e) {
        throw new Failure(e);
      }
    }

    @Override
    public RuntimeException error(String message, Throwable cause) {
      JsonProcessingException error =
          cause instanceof SchemaViolationException
              ? misfit(parser, type, message, cause)
              : new JsonParseException(parser, message, cause);
      if (cause != null) {
        // Nobody gets to read the token that it failed at, not even by trying again.
        parser.clearCurrentToken();
      }
      return new Failure(error);
    }
  }

  /** Jackson adds the way to the object to an exception of this kind, and leaves its cause. */
  private static JsonMappingException misfit(
      JsonParser parser, Class<?> type, String message, Throwable cause) {
    return (JsonMappingException)
        MismatchedInputException.from(parser, type, message).initCause(cause);
  }

  private final class Writer extends StdSerializer<Object> {
    private static final long serialVersionUID = 1L;
    Writer() {
      super(Object.class);
    }

    @Override
    public void serialize(Object value, JsonGenerator out, SerializerProvider context) throws IOException {
      Object json;
      try {
        json = binder.write(value);
      } catch (JsonException e) {
        throw JsonMappingException.from(out, e.getMessage(), e);
      }
      write(json, out);
    }

    @Override
    public void serializeWithType(
        Object value, JsonGenerator out, SerializerProvider context, TypeSerializer typed) throws IOException {
      serialize(value, out, context);
    }
  }

  private static void write(Object json, JsonGenerator out) throws IOException {
    if (json == null) {
      out.writeNull();
    } else if (json instanceof Map<?, ?> map) {
      out.writeStartObject();
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        out.writeFieldName((String) entry.getKey());
        write(entry.getValue(), out);
      }
      out.writeEndObject();
    } else if (json instanceof List<?> list) {
      out.writeStartArray();
      for (Object item : list) {
        write(item, out);
      }
      out.writeEndArray();
    } else if (json instanceof String text) {
      out.writeString(text);
    } else if (json instanceof Boolean flag) {
      out.writeBoolean(flag);
    } else {
      BigDecimal number = (BigDecimal) json;
      if (number.scale() == 0) {
        out.writeNumber(number.toBigInteger());
      } else {
        out.writeNumber(number);
      }
    }
  }
}
