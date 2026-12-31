package com.xiantrimble.schemabindery.gson;

import com.google.gson.Gson;
import com.google.gson.JsonIOException;
import com.google.gson.JsonParseException;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.JsonException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
 * <p>Gson can't do without it: by itself it goes by the fields of a class and knows nothing of their
 * names in JSON.
 */
public final class SchemaAdapterFactory implements TypeAdapterFactory {
  private final Binder binder;

  /** A factory whose adapters read what they can, and refuse to write what breaks a rule. */
  public SchemaAdapterFactory() {
    this(Binder.create());
  }

  /** A factory with a binder of your own. */
  public SchemaAdapterFactory(Binder binder) {
    this.binder = binder;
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
      Object json = value(in);
      try {
        return binder.read(json, type);
      } catch (JsonException e) {
        if (json == null) {
          // Some of the classes can stand for a null. For the others it means what it always does.
          return null;
        }
        throw new JsonParseException(e.getMessage() + "; ends at path " + in.getPreviousPath(), e);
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

  private static Object value(JsonReader in) throws IOException {
    switch (in.peek()) {
      case BEGIN_OBJECT -> {
        Map<String, Object> out = new LinkedHashMap<>();
        in.beginObject();
        while (in.hasNext()) {
          String name = in.nextName();
          if (out.containsKey(name)) {
            throw new JsonParseException(
                "The key \"" + name + "\" is there twice at path " + in.getPath());
          }
          out.put(name, value(in));
        }
        in.endObject();
        return out;
      }
      case BEGIN_ARRAY -> {
        List<Object> out = new ArrayList<>();
        in.beginArray();
        while (in.hasNext()) {
          out.add(value(in));
        }
        in.endArray();
        return out;
      }
      case STRING -> {
        return in.nextString();
      }
      case NUMBER -> {
        // Its text, since Gson's own numbers round.
        String text = in.nextString();
        try {
          return Json.parse(text);
        } catch (JsonException e) {
          throw new JsonParseException(
              text + " isn't a number that JSON has, at path " + in.getPreviousPath(), e);
        }
      }
      case BOOLEAN -> {
        return in.nextBoolean();
      }
      case NULL -> {
        in.nextNull();
        return null;
      }
      default -> throw new JsonParseException("Unexpected " + in.peek() + " at path " + in.getPath());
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
