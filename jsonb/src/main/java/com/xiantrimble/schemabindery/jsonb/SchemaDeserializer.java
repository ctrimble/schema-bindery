package com.xiantrimble.schemabindery.jsonb;

import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.SchemaValue;
import jakarta.json.JsonNumber;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import jakarta.json.bind.JsonbException;
import jakarta.json.bind.serializer.DeserializationContext;
import jakarta.json.bind.serializer.JsonbDeserializer;
import jakarta.json.stream.JsonParser;
import jakarta.json.stream.JsonParser.Event;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
 */
public final class SchemaDeserializer implements JsonbDeserializer<SchemaValue> {
  private final Binder binder;

  /** A deserializer that reads what it can. */
  public SchemaDeserializer() {
    this(Binder.create());
  }

  /** A deserializer with a binder of your own. */
  public SchemaDeserializer(Binder binder) {
    this.binder = binder;
  }

  @Override
  public SchemaValue deserialize(JsonParser in, DeserializationContext context, Type type) {
    if (!(type instanceof Class<?> raw) || !Binder.isBound(raw)) {
      throw new JsonbException(type.getTypeName() + " isn't a class generated from a schema");
    }
    Object json = whole(in);
    try {
      return (SchemaValue) binder.read(json, raw);
    } catch (JsonException e) {
      if (json == null) {
        // Some of the classes can stand for a null. For the others it means what it always does.
        return null;
      }
      throw new JsonbException(e.getMessage(), e);
    }
  }

  /**
   * Reads the value that the parser is for. Yasson has taken the start of it already, Johnzon
   * hasn't, and neither parser can say where it is. What follows tells it: a key or the end of an
   * object can only be inside one, and after a whole value there is nothing more.
   */
  private static Object whole(JsonParser in) {
    if (!in.hasNext()) {
      return simple(in.getValue());
    }
    Event first = in.next();
    if (first == Event.KEY_NAME || first == Event.END_OBJECT) {
      return object(in, first);
    }
    if (first == Event.END_ARRAY) {
      return new ArrayList<>();
    }
    Object value = value(in, first);
    return in.hasNext() ? array(in, value) : value;
  }

  private static Object value(JsonParser in, Event event) {
    return switch (event) {
      case START_OBJECT -> object(in, in.next());
      case START_ARRAY -> {
        Event first = in.next();
        yield first == Event.END_ARRAY ? new ArrayList<>() : array(in, value(in, first));
      }
      case VALUE_STRING -> in.getString();
      case VALUE_NUMBER -> number(in.getBigDecimal());
      case VALUE_TRUE -> true;
      case VALUE_FALSE -> false;
      case VALUE_NULL -> null;
      default -> throw new JsonbException("Unexpected " + event);
    };
  }

  private static Map<String, Object> object(JsonParser in, Event first) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (Event event = first; event != Event.END_OBJECT; event = in.next()) {
      String name = in.getString();
      if (out.containsKey(name)) {
        throw new JsonbException("The key \"" + name + "\" is there twice");
      }
      out.put(name, value(in, in.next()));
    }
    return out;
  }

  private static List<Object> array(JsonParser in, Object first) {
    List<Object> out = new ArrayList<>();
    out.add(first);
    for (Event event = in.next(); event != Event.END_ARRAY; event = in.next()) {
      out.add(value(in, event));
    }
    return out;
  }

  private static Object simple(JsonValue value) {
    return switch (value.getValueType()) {
      case STRING -> ((JsonString) value).getString();
      case NUMBER -> number(((JsonNumber) value).bigDecimalValue());
      case TRUE -> true;
      case FALSE -> false;
      case NULL -> null;
      default -> throw new JsonbException("Unexpected " + value.getValueType());
    };
  }

  /** Holds a number to the limits that it has in text. */
  private static Object number(BigDecimal number) {
    try {
      return Json.parse(number.toString());
    } catch (JsonException e) {
      throw new JsonbException(number + " isn't a number that can be read", e);
    }
  }
}
