package com.xiantrimble.schemabindery.jackson2;

import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonParser;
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
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
 */
public final class SchemaModule extends Module {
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
          public JsonDeserializer<?> findBeanDeserializer(
              JavaType type, DeserializationConfig config, BeanDescription description) {
            return isOurs(type.getRawClass()) ? new Reader(type.getRawClass()) : null;
          }

          @Override
          public JsonDeserializer<?> findEnumDeserializer(
              Class<?> type, DeserializationConfig config, BeanDescription description) {
            return isOurs(type) ? new Reader(type) : null;
          }
        });
    context.addSerializers(
        new Serializers.Base() {
          @Override
          public JsonSerializer<?> findSerializer(
              SerializationConfig config, JavaType type, BeanDescription description) {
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
    private static final long serialVersionUID = 1L;
    private final Class<?> type;

    Reader(Class<?> type) {
      super(type);
      this.type = type;
    }

    @Override
    public Object deserialize(JsonParser parser, DeserializationContext context) throws IOException {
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
        JsonParser parser, DeserializationContext context, TypeDeserializer typed) throws IOException {
      return deserialize(parser, context);
    }

    private Object bind(Object json, DeserializationContext context) throws JsonMappingException {
      try {
        return binder.read(json, type);
      } catch (JsonException e) {
        throw (JsonMappingException)
            MismatchedInputException.from(context.getParser(), type, e.getMessage()).initCause(e);
      }
    }
  }

  private static Object read(JsonParser parser) throws IOException {
    switch (parser.currentToken()) {
      case START_OBJECT -> {
        Map<String, Object> out = new LinkedHashMap<>();
        while (parser.nextToken() != JsonToken.END_OBJECT) {
          String name = parser.currentName();
          parser.nextToken();
          if (out.containsKey(name)) {
            throw new JsonParseException(parser, "The key \"" + name + "\" is there twice");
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
        return parser.getText();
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
          throw new JsonParseException(parser, "Unexpected " + parser.currentToken());
    }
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
