package com.xiantrimble.schemabindery.jackson3;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.TokenReader;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.Version;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.SerializationConfig;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.deser.Deserializers;
import tools.jackson.databind.deser.std.StdDeserializer;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.jsontype.TypeDeserializer;
import tools.jackson.databind.jsontype.TypeSerializer;
import tools.jackson.databind.ser.Serializers;
import tools.jackson.databind.ser.std.StdSerializer;

/**
 * Lets Jackson 3 read and write classes generated from JSON Schema.
 *
 * <pre>{@code
 * JsonMapper mapper = JsonMapper.builder().addModule(new SchemaModule()).build();
 * Order order = mapper.readValue(json, Order.class);
 * }</pre>
 *
 * <p>It reads whatever it can. {@link Binder#validate} lists the rules that an object breaks. What
 * breaks a rule isn't written. Pass a {@link Binder} to refuse it on reading too, or to write it.
 *
 * <p>Pass {@link OnViolation} to refuse it while the JSON is parsed. A {@link ValidatingParser}
 * then sits between the parser and what reads each object of a generated class.
 */
public final class SchemaModule extends JacksonModule {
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
          public ValueDeserializer<?> findBeanDeserializer(
              JavaType type, DeserializationConfig config, BeanDescription.Supplier description) {
            return Binder.isBound(type.getRawClass()) ? new Reader(type.getRawClass()) : null;
          }

          @Override
          public ValueDeserializer<?> findEnumDeserializer(
              JavaType type, DeserializationConfig config, BeanDescription.Supplier description) {
            return Binder.isBound(type.getRawClass()) ? new Reader(type.getRawClass()) : null;
          }

          @Override
          public boolean hasDeserializerFor(DeserializationConfig config, Class<?> type) {
            return Binder.isBound(type);
          }
        });
    context.addSerializers(
        new Serializers.Base() {
          @Override
          public ValueSerializer<?> findSerializer(
              SerializationConfig config,
              JavaType type,
              BeanDescription.Supplier description,
              JsonFormat.Value format) {
            return Binder.isBound(type.getRawClass()) ? new Writer() : null;
          }
        });
  }

  private final class Reader extends StdDeserializer<Object> {
    private final Class<?> type;

    Reader(Class<?> type) {
      super(type);
      this.type = type;
    }

    @Override
    public Object deserialize(JsonParser parser, DeserializationContext context) {
      Tokens tokens =
          new Tokens(
              onViolation == OnViolation.REPORT
                  ? parser
                  : new ValidatingParser(parser, type, onViolation));
      try {
        return binder.readTokens(tokens, type);
      } catch (JsonException e) {
        // What is wrong with the rest counts too, above all for who checks it.
        tokens.skipRest();
        throw (DatabindException)
            MismatchedInputException.from(parser, type, e.getMessage()).initCause(e);
      } catch (JacksonException e) {
        throw e;
      } catch (RuntimeException e) {
        // From a converter.
        tokens.skipRest();
        throw e;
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
        JsonParser parser, DeserializationContext context, TypeDeserializer typed) {
      return deserialize(parser, context);
    }
  }

  /** Jackson's tokens for the binder. */
  private static final class Tokens implements TokenReader {
    private final JsonParser parser;
    private Token token;

    /** How many objects and arrays of the value are open. */
    private int open;

    Tokens(JsonParser parser) {
      this.parser = parser;
      at(parser.currentToken());
    }

    private Token at(JsonToken now) {
      token =
          switch (now) {
            case START_OBJECT -> Token.START_OBJECT;
            case PROPERTY_NAME -> Token.NAME;
            case END_OBJECT -> Token.END_OBJECT;
            case START_ARRAY -> Token.START_ARRAY;
            case END_ARRAY -> Token.END_ARRAY;
            case VALUE_STRING -> Token.STRING;
            case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> Token.NUMBER;
            case VALUE_TRUE -> Token.TRUE;
            case VALUE_FALSE -> Token.FALSE;
            case VALUE_NULL -> Token.NULL;
            default -> throw error("Unexpected " + now);
          };
      if (now.isStructStart()) {
        open++;
      } else if (now.isStructEnd()) {
        open--;
      }
      return token;
    }

    void skipRest() {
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
      return at(parser.nextToken());
    }

    @Override
    public String name() {
      return parser.currentName();
    }

    @Override
    public String text() {
      return parser.getString();
    }

    @Override
    public BigDecimal number() {
      if (parser.currentToken() == JsonToken.VALUE_NUMBER_FLOAT) {
        return parser.getDecimalValue();
      }
      return parser.getNumberType() == JsonParser.NumberType.BIG_INTEGER
          ? new BigDecimal(parser.getBigIntegerValue())
          : BigDecimal.valueOf(parser.getLongValue());
    }

    @Override
    public RuntimeException error(String message) {
      return new StreamReadException(parser, message);
    }
  }

  private final class Writer extends StdSerializer<Object> {
    Writer() {
      super(Object.class);
    }

    @Override
    public void serialize(Object value, JsonGenerator out, SerializationContext context) {
      Object json;
      try {
        json = binder.write(value);
      } catch (JsonException e) {
        throw DatabindException.from(out, e.getMessage(), e);
      }
      write(json, out);
    }

    @Override
    public void serializeWithType(
        Object value, JsonGenerator out, SerializationContext context, TypeSerializer typed) {
      serialize(value, out, context);
    }
  }

  private static void write(Object json, JsonGenerator out) {
    if (json == null) {
      out.writeNull();
    } else if (json instanceof Map<?, ?> map) {
      out.writeStartObject();
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        out.writeName((String) entry.getKey());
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
