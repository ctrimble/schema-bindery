package com.xiantrimble.schemabindery.tests;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiantrimble.schemabindery.runtime.OnViolation;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.Validator;
import com.xiantrimble.schemabindery.runtime.Violation;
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
            three::readTree));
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
