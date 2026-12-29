package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.annotation.Catalog;
import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.annotation.SchemaDocument;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.SchemaCatalog;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.Validator;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Each document follows the rules of its own version, also when references cross between them. */
class MixedVersionsTest {
  private static final String FOUR = "http://json-schema.org/draft-04/schema#";
  private static final String TWENTY = "https://json-schema.org/draft/2020-12/schema";

  private static final Map<String, String> DOCUMENTS =
      Map.of(
          "new.json",
          """
          {"$schema":"%s","type":"object","properties":{
            "above":{"$ref":"old.json#/definitions/above"},
            "whole":{"$ref":"old.json#/definitions/whole"},
            "pair":{"$ref":"old.json#/definitions/pair"},
            "beside":{"$ref":"old.json#/definitions/text","minLength":3}}}"""
              .formatted(TWENTY),
          "old.json",
          """
          {"$schema":"%s","definitions":{
            "above":{"type":"number","minimum":5,"exclusiveMinimum":true},
            "whole":{"type":"integer"},
            "pair":{"type":"array","items":[{"type":"string"},{"type":"number"}],
                    "additionalItems":false},
            "text":{"type":"string"},
            "beside":{"$ref":"#/definitions/text","minLength":3},
            "back":{"type":"object","properties":{"up":{"$ref":"new.json"}}}}}"""
              .formatted(FOUR));

  private static boolean valid(String value) {
    SchemaStore store = new SchemaStore(Draft.DRAFT_7);
    DOCUMENTS.forEach((uri, text) -> store.add(uri, Json.parse(text)));
    return new Validator(store)
        .isValid(store.document("new.json").location(), Json.parse(value));
  }

  @Test
  void anOldDocumentKeepsItsRules() {
    assertTrue(valid("{\"above\":5.1}"));
    assertFalse(valid("{\"above\":5}"), "a boolean exclusiveMinimum, as in draft 4");
    assertTrue(valid("{\"whole\":1}"));
    assertFalse(valid("{\"whole\":1.0}"), "1.0 is no integer in draft 4");
    assertTrue(valid("{\"pair\":[\"a\",1]}"));
    assertFalse(valid("{\"pair\":[\"a\",1,2]}"), "additionalItems, as in draft 4");
    assertFalse(valid("{\"beside\":\"ab\"}"), "keywords beside $ref count in 2020-12");
  }

  @Test
  void aReferenceBackReturnsToTheNewRules() {
    SchemaStore store = new SchemaStore(Draft.DRAFT_7);
    DOCUMENTS.forEach((uri, text) -> store.add(uri, Json.parse(text)));
    Validator validator = new Validator(store);
    SchemaStore.Location back = store.at("old.json", "/definitions/back");
    assertFalse(validator.isValid(back, Json.parse("{\"up\":{\"beside\":\"ab\"}}")));
    SchemaStore.Location beside = store.at("old.json", "/definitions/beside");
    assertTrue(validator.isValid(beside, "ab"), "keywords beside $ref don't count in draft 4");
  }

  @Test
  void theClassesKnowTheirVersion() {
    Generator generator = new Generator(Options.of("mixed").withDefaultDraft(Draft.DRAFT_7));
    DOCUMENTS.forEach(generator::add);
    generator.add("silent.json", "{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"string\"}}}");
    Compiled classes = Compiled.compile(generator.generate());
    SchemaCatalog versions = SchemaCatalog.of(classes.type("mixed.Schemas"));
    assertEquals(
        Draft.DRAFT_2020_12, versions.draft(classes.type("mixed.NewSchema$New")));
    assertEquals(
        Draft.DRAFT_4, versions.draft(classes.type("mixed.OldSchema$Pair")));
    Catalog catalog = classes.type("mixed.Schemas").getAnnotation(Catalog.class);
    for (Class<?> each : catalog.value()) {
      SchemaDocument document = each.getAnnotation(SchemaDocument.class);
      boolean silent = document.uri().equals("silent.json");
      assertEquals(silent, document.assumed());
      if (silent) {
        assertEquals(Draft.DRAFT_7, document.draft());
      }
    }
    Map<?, ?> silent =
        (Map<?, ?>)
            SchemaCatalog.of(classes.type("mixed.Schemas")).documents().get("silent.json");
    assertFalse(silent.containsKey("$schema"), "an assumed version isn't written into the schema");
  }

  @Test
  void anEmbeddedDocumentCanSwitchVersions() {
    SchemaStore store = new SchemaStore(Draft.DRAFT_2020_12);
    store.add(
        "bundle.json",
        Json.parse(
            """
            {"$schema":"%s","$id":"https://example.com/bundle","$ref":"https://example.com/part",
             "$defs":{"part":{"$schema":"%s","id":"https://example.com/part",
                              "type":"number","minimum":5,"exclusiveMinimum":true},
                      "plain":{"$id":"https://example.com/plain","prefixItems":[{"type":"string"}]}}}"""
                .formatted(TWENTY, FOUR)));
    Validator validator = new Validator(store);
    SchemaStore.Location root = store.document("bundle.json").location();
    assertFalse(validator.isValid(root, Json.parse("5")));
    assertTrue(validator.isValid(root, Json.parse("6")));
    // Without a $schema of its own, a part keeps the version around it.
    SchemaStore.Location plain = store.at("bundle.json", "/$defs/plain");
    assertFalse(validator.isValid(plain, Json.parse("[1]")));
  }

  @Test
  void unevaluatedPropertiesSeesThroughAnOldDocument() {
    SchemaStore store = new SchemaStore(Draft.DRAFT_2020_12);
    store.add(
        "outer.json",
        Json.parse("{\"$ref\":\"inner.json\",\"unevaluatedProperties\":false}"));
    store.add(
        "inner.json",
        Json.parse("{\"$schema\":\"" + FOUR + "\",\"properties\":{\"a\":{}}}"));
    Validator validator = new Validator(store);
    SchemaStore.Location outer = store.document("outer.json").location();
    assertTrue(validator.isValid(outer, Json.parse("{\"a\":1}")));
    assertFalse(validator.isValid(outer, Json.parse("{\"b\":1}")));
  }
}
