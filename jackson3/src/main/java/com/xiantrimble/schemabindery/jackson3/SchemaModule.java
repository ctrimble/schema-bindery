package com.xiantrimble.schemabindery.jackson3;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.JsonException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 */
public final class SchemaModule extends JacksonModule {
  private final transient Binder binder;

  /** A module that reads what it can, and refuses to write what breaks a rule. */
  public SchemaModule() {
    this(Binder.create());
  }

  /** A module with a binder of your own. */
  public SchemaModule(Binder binder) {
    this.binder = binder;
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
            return isOurs(type.getRawClass()) ? new Reader(type.getRawClass()) : null;
          }

          @Override
          public ValueDeserializer<?> findEnumDeserializer(
              JavaType type, DeserializationConfig config, BeanDescription.Supplier description) {
            return isOurs(type.getRawClass()) ? new Reader(type.getRawClass()) : null;
          }

          @Override
          public boolean hasDeserializerFor(DeserializationConfig config, Class<?> type) {
            return isOurs(type);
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
            return isOurs(type.getRawClass()) ? new Writer() : null;
          }
        });
  }

  /** Records inside a union have no schema of their own, but belong to it all the same. */
  private static boolean isOurs(Class<?> type) {
    if (Binder.isGenerated(type)) {
      return true;
    }
    for (Class<?> parent : type.getInterfaces()) {
      if (type.isRecord() && Binder.isGenerated(parent)) {
        return true;
      }
    }
    return type.isAnonymousClass() && type.getSuperclass().isEnum() && isOurs(type.getSuperclass());
  }

  private final class Reader extends StdDeserializer<Object> {
    private final Class<?> type;

    Reader(Class<?> type) {
      super(type);
      this.type = type;
    }

    @Override
    public Object deserialize(JsonParser parser, DeserializationContext context) {
      return bind(read(parser), context);
    }

    @Override
    public Object getNullValue(DeserializationContext context) {
      // Some of the classes can stand for a null. For the others it means what it always does.
      try {
        return binder.read(null, type);
      } catch (JsonException e) {
        return null;
      }
    }

    @Override
    public Object deserializeWithType(
        JsonParser parser, DeserializationContext context, TypeDeserializer typed) {
      return deserialize(parser, context);
    }

    private Object bind(Object json, DeserializationContext context) {
      try {
        return binder.read(json, type);
      } catch (JsonException e) {
        throw (DatabindException)
            MismatchedInputException.from(context.getParser(), type, e.getMessage()).initCause(e);
      }
    }
  }

  private static Object read(JsonParser parser) {
    switch (parser.currentToken()) {
      case START_OBJECT -> {
        Map<String, Object> out = new LinkedHashMap<>();
        while (parser.nextToken() != JsonToken.END_OBJECT) {
          String name = parser.currentName();
          parser.nextToken();
          if (out.containsKey(name)) {
            throw new StreamReadException(parser, "The key \"" + name + "\" is there twice");
          }
          out.put(name, read(parser));
        }
        return out;
      }
      case START_ARRAY -> {
        List<Object> out = new ArrayList<>();
        while (parser.nextToken() != JsonToken.END_ARRAY) {
          out.add(read(parser));
        }
        return out;
      }
      case VALUE_STRING -> {
        return parser.getString();
      }
      case VALUE_NUMBER_INT -> {
        return new BigDecimal(parser.getBigIntegerValue());
      }
      case VALUE_NUMBER_FLOAT -> {
        return parser.getDecimalValue();
      }
      case VALUE_TRUE -> {
        return Boolean.TRUE;
      }
      case VALUE_FALSE -> {
        return Boolean.FALSE;
      }
      case VALUE_NULL -> {
        return null;
      }
      default ->
          throw new StreamReadException(parser, "Unexpected " + parser.currentToken());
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
