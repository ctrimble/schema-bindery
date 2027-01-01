package com.xiantrimble.schemabindery.tests;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.xiantrimble.schemabindery.gson.SchemaAdapterFactory;
import com.xiantrimble.schemabindery.jsonb.SchemaDeserializer;
import com.xiantrimble.schemabindery.jsonb.SchemaSerializer;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaViolationException;
import com.xiantrimble.schemabindery.runtime.Violation;
import jakarta.json.bind.Jsonb;
import jakarta.json.bind.JsonbBuilder;
import jakarta.json.bind.JsonbConfig;
import jakarta.json.spi.JsonProvider;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/** One way to read and write JSON as text. */
interface Framework {
  Object read(String json, Class<?> type) throws Exception;

  String write(Object value) throws Exception;

  /** Whether it has the adapter read and write this value as a whole document of this class. */
  default boolean asksFor(Object json, Class<?> type, Object value) {
    return true;
  }

  /** Whether it has the adapter read this value as a member of another class. */
  default boolean asksInside(Object json, Class<?> type, Object value) {
    return asksFor(json, type, value);
  }

  /** Each supported framework with the project's adapter for it. */
  static Map<String, Framework> all(Binder binder) {
    return all(binder, OnViolation.REPORT);
  }

  /** The same, with what to do about broken rules while the JSON is parsed. */
  static Map<String, Framework> all(Binder binder, OnViolation onViolation) {
    ObjectMapper two =
        new ObjectMapper()
            .registerModule(
                new com.xiantrimble.schemabindery.jackson2.SchemaModule(binder, onViolation));
    JsonMapper three =
        JsonMapper.builder()
            .addModule(new com.xiantrimble.schemabindery.jackson3.SchemaModule(binder, onViolation))
            .build();
    Gson gson =
        new GsonBuilder()
            .registerTypeAdapterFactory(new SchemaAdapterFactory(binder, onViolation))
            .create();
    Jsonb yasson = yasson(binder, onViolation);
    Jsonb johnzon = johnzon(binder, onViolation);
    return Map.of(
        "Jackson 2", of(two::readValue, two::writeValueAsString),
        "Jackson 3", of(three::readValue, three::writeValueAsString),
        "Gson", of(gson::fromJson, gson::toJson),
        // Yasson reads an enum that is the whole document by its Java names.
        "Yasson", of(yasson::fromJson, yasson::toJson, (json, type, value) -> !type.isEnum()),
        // Johnzon only asks for objects, and never for an enum.
        "Johnzon",
            of(
                johnzon::fromJson,
                johnzon::toJson,
                (json, type, value) ->
                    json instanceof Map && !type.isEnum() && !(value instanceof Enum)));
  }

  /** JSON-B's reference implementation. */
  static Jsonb yasson(Binder binder) {
    return yasson(binder, OnViolation.REPORT);
  }

  static Jsonb yasson(Binder binder, OnViolation onViolation) {
    return jsonb(
        "org.eclipse.yasson.JsonBindingProvider",
        new org.eclipse.parsson.JsonProviderImpl(),
        binder,
        onViolation);
  }

  /** Apache's implementation of JSON-B. */
  static Jsonb johnzon(Binder binder) {
    return johnzon(binder, OnViolation.REPORT);
  }

  static Jsonb johnzon(Binder binder, OnViolation onViolation) {
    return jsonb(
        "org.apache.johnzon.jsonb.JohnzonProvider",
        new org.apache.johnzon.core.JsonProviderImpl(),
        binder,
        onViolation);
  }

  private static Jsonb jsonb(
      String implementation, JsonProvider json, Binder binder, OnViolation onViolation) {
    return JsonbBuilder.newBuilder(implementation)
        .withProvider(json)
        .withConfig(
            new JsonbConfig()
                .withDeserializers(new SchemaDeserializer(binder, onViolation))
                .withSerializers(new SchemaSerializer(binder)))
        .build();
  }

  /** The broken rules that an exception is about, or null if it is about something else. */
  static List<Violation> violations(Throwable e) {
    for (Throwable cause = e; cause != null; cause = cause.getCause()) {
      if (cause instanceof SchemaViolationException broken) {
        return broken.violations();
      }
    }
    return null;
  }

  /** How a framework reads. */
  interface Read {
    Object read(String json, Class<?> type) throws Exception;
  }

  /** How a framework writes. */
  interface Write {
    String write(Object value) throws Exception;
  }

  /** What a framework has the adapter for. */
  interface Asks {
    boolean asksFor(Object json, Class<?> type, Object value);
  }

  private static Framework of(Read read, Write write) {
    return of(read, write, (json, type, value) -> true);
  }

  private static Framework of(Read read, Write write, Asks asks) {
    return new Framework() {
      @Override
      public Object read(String json, Class<?> type) throws Exception {
        return read.read(json, type);
      }

      @Override
      public String write(Object value) throws Exception {
        return write.write(value);
      }

      @Override
      public boolean asksFor(Object json, Class<?> type, Object value) {
        return asks.asksFor(json, type, value);
      }
    };
  }
}
