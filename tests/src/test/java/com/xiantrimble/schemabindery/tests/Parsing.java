package com.xiantrimble.schemabindery.tests;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.xiantrimble.schemabindery.gson.ValidatingReader;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.Validator;
import com.xiantrimble.schemabindery.runtime.Violation;
import jakarta.json.spi.JsonProvider;
import jakarta.json.stream.JsonParser;
import java.io.StringReader;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/** One library's parser with the check in it, and the library's own tree read from that. */
interface Parsing {
  /** What was read, and the list that the parser has then. */
  record Result(Object tree, List<Violation> violations) {}

  Result read(String json, Validator validator, SchemaStore.Location schema, OnViolation onViolation)
      throws Exception;

  /** The same without the check. */
  Object readPlain(String json) throws Exception;

  /** Each library that has such a parser. */
  static Map<String, Parsing> all() {
    ObjectMapper two = new ObjectMapper();
    JsonMapper three = JsonMapper.builder().build();
    Gson gson = new Gson();
    return Map.of(
        "Jackson 2",
        of(
            (json, validator, schema, onViolation) -> {
              try (var parser =
                  new com.xiantrimble.schemabindery.jackson2.ValidatingParser(
                      two.createParser(json), validator, schema, onViolation)) {
                return new Result(two.readTree(parser), parser.violations());
              }
            },
            two::readTree),
        "Jackson 3",
        of(
            (json, validator, schema, onViolation) -> {
              try (var parser =
                  new com.xiantrimble.schemabindery.jackson3.ValidatingParser(
                      three.createParser(json), validator, schema, onViolation)) {
                return new Result(three.readTree(parser), parser.violations());
              }
            },
            three::readTree),
        "Gson",
        of(
            (json, validator, schema, onViolation) -> {
              try (var reader =
                  new ValidatingReader(new StringReader(json), validator, schema, onViolation)) {
                JsonElement read = gson.fromJson(reader, JsonElement.class);
                return new Result(read, reader.violations());
              }
            },
            json -> gson.fromJson(json, JsonElement.class)),
        "Parsson",
        jsonp(new org.eclipse.parsson.JsonProviderImpl()),
        "Johnzon",
        jsonp(new org.apache.johnzon.core.JsonProviderImpl()));
  }

  private static Parsing jsonp(JsonProvider provider) {
    return of(
        (json, validator, schema, onViolation) -> {
          try (var parser =
              new com.xiantrimble.schemabindery.jsonb.ValidatingParser(
                  provider.createParser(new StringReader(json)), validator, schema, onViolation)) {
            parser.next();
            return new Result(parser.getValue(), parser.violations());
          }
        },
        json -> {
          try (JsonParser parser = provider.createParser(new StringReader(json))) {
            parser.next();
            return parser.getValue();
          }
        });
  }

  /** How a library reads with the check. */
  interface Checked {
    Result read(
        String json, Validator validator, SchemaStore.Location schema, OnViolation onViolation)
        throws Exception;
  }

  /** How it reads without. */
  interface Plain {
    Object read(String json) throws Exception;
  }

  private static Parsing of(Checked checked, Plain plain) {
    return new Parsing() {
      @Override
      public Result read(
          String json, Validator validator, SchemaStore.Location schema, OnViolation onViolation)
          throws Exception {
        return checked.read(json, validator, schema, onViolation);
      }

      @Override
      public Object readPlain(String json) throws Exception {
        return plain.read(json);
      }
    };
  }
}
