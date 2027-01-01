package com.xiantrimble.schemabindery.jsonb;

import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.SchemaValue;
import jakarta.json.bind.JsonbException;
import jakarta.json.bind.serializer.JsonbSerializer;
import jakarta.json.bind.serializer.SerializationContext;
import jakarta.json.stream.JsonGenerator;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Lets JSON-B write classes generated from JSON Schema. {@link SchemaDeserializer} reads them,
 * and says how to use the two.
 *
 * <p>It refuses to write what breaks a rule, unless it has a {@link Binder} that says otherwise.
 */
public final class SchemaSerializer implements JsonbSerializer<SchemaValue> {
  private final Binder binder;

  /** A serializer that refuses to write what breaks a rule. */
  public SchemaSerializer() {
    this(Binder.create());
  }

  /** A serializer with a binder of your own. */
  public SchemaSerializer(Binder binder) {
    this.binder = binder;
  }

  @Override
  public void serialize(SchemaValue value, JsonGenerator out, SerializationContext context) {
    Object json;
    try {
      json = binder.write(value);
    } catch (JsonException e) {
      throw new JsonbException(e.getMessage(), e);
    }
    write(json, out);
  }

  private static void write(Object json, JsonGenerator out) {
    if (json instanceof Map<?, ?> map) {
      out.writeStartObject();
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        out.writeKey((String) entry.getKey());
        write(entry.getValue(), out);
      }
      out.writeEnd();
    } else if (json instanceof List<?> list) {
      out.writeStartArray();
      for (Object item : list) {
        write(item, out);
      }
      out.writeEnd();
    } else if (json == null) {
      out.writeNull();
    } else if (json instanceof String text) {
      out.write(text);
    } else if (json instanceof Boolean flag) {
      out.write(flag);
    } else {
      out.write(decimal((Number) json));
    }
  }

  private static BigDecimal decimal(Number number) {
    return number instanceof BigDecimal decimal ? decimal : (BigDecimal) Json.parse(number.toString());
  }
}
