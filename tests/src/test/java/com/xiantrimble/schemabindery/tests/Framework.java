package com.xiantrimble.schemabindery.tests;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.xiantrimble.schemabindery.gson.SchemaAdapterFactory;
import com.xiantrimble.schemabindery.runtime.Binder;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/** One way to read and write JSON as text. */
interface Framework {
  Object read(String json, Class<?> type) throws Exception;

  String write(Object value) throws Exception;

  /** Each supported framework with the project's adapter for it. */
  static Map<String, Framework> all(Binder binder) {
    ObjectMapper two =
        new ObjectMapper()
            .registerModule(new com.xiantrimble.schemabindery.jackson2.SchemaModule(binder));
    JsonMapper three =
        JsonMapper.builder()
            .addModule(new com.xiantrimble.schemabindery.jackson3.SchemaModule(binder))
            .build();
    Gson gson =
        new GsonBuilder().registerTypeAdapterFactory(new SchemaAdapterFactory(binder)).create();
    return Map.of(
        "Jackson 2", of(two::readValue, two::writeValueAsString),
        "Jackson 3", of(three::readValue, three::writeValueAsString),
        "Gson", of(gson::fromJson, gson::toJson));
  }

  /** How a framework reads. */
  interface Read {
    Object read(String json, Class<?> type) throws Exception;
  }

  /** How a framework writes. */
  interface Write {
    String write(Object value) throws Exception;
  }

  private static Framework of(Read read, Write write) {
    return new Framework() {
      @Override
      public Object read(String json, Class<?> type) throws Exception {
        return read.read(json, type);
      }

      @Override
      public String write(Object value) throws Exception {
        return write.write(value);
      }
    };
  }
}
