package com.xiantrimble.schemabindery.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class JsonTest {
  @Test
  void textThatIsNotJsonIsRefused() {
    for (String text :
        new String[] {
          "", " ", "{", "[1,]", "{\"a\":1,}", "01", "1.", ".5", "+1", "-", "1e", "nul", "'a'",
          "\"a", "\"\\x\"", "\"\\u12G4\"", "\"\t\"", "[1] 2", "{a:1}", "1e999999999"
        }) {
      assertThrows(JsonException.class, () -> Json.parse(text), text);
    }
    assertThrows(JsonException.class, () -> Json.parse("[".repeat(100_000)));
    JsonException twice =
        assertThrows(JsonException.class, () -> Json.parse("{\"a\":1,\n \"a\":2}"));
    assertTrue(twice.getMessage().contains("line 2"), twice.getMessage());
  }

  @Test
  void writingAndReadingChangeNothing() {
    for (String text :
        new String[] {
          "null", "true", "0.0", "-1.50", "1.0", "1E+2", "[]", "{}", "[1,\"a\",{\"b\":[null]}]",
          "\"\\\"\\\\\\n\\u0000\\ud800 é 😀\""
        }) {
      assertEquals(text, Json.write(Json.parse(text)));
    }
  }

  @Test
  void theNormalFormIsTheSameForTheSameInformation() {
    assertEquals(
        Json.normalize(Json.parse("{\"b\":1.0,\"a\":[1e2,\"\\u0041\"]}")),
        Json.normalize(Json.parse("{ \"a\" : [100, \"A\"], \"b\" : 1 }")));
    assertFalse(
        Json.normalize(Json.parse("[1,2]")).equals(Json.normalize(Json.parse("[2,1]"))));
  }

  @Test
  void patternsFollowEcmaScript() {
    assertTrue(Patterns.compile("a$").matcher("a").find());
    assertFalse(Patterns.compile("a$").matcher("a\n").find());
    assertTrue(Patterns.compile("^[[&&]+$").matcher("[&&").find());
    assertTrue(Patterns.compile("^\\s$").matcher("\u00a0").find());
    assertTrue(Patterns.compile("^[^]$").matcher("\n").find());
    assertFalse(Patterns.compile("[]").matcher("a").find());
    assertTrue(Patterns.compile("^\\p{Letter}+$").matcher("é").find());
    assertTrue(Patterns.compile("^[^/]+$").matcher("a-b").find());
  }

  @Test
  void referencesResolveAsTheStandardSays() {
    String base = "http://a/b/c/d;p?q";
    assertEquals("http://a/b/c/g", Uris.resolve(base, "g"));
    assertEquals("http://a/b/g", Uris.resolve(base, "../g"));
    assertEquals("http://a/g", Uris.resolve(base, "../../../g"));
    assertEquals("http://a/b/c/d;p?q#s", Uris.resolve(base, "#s"));
    assertEquals("http://a/b/c/d;p?y", Uris.resolve(base, "?y"));
    assertEquals("http://g", Uris.resolve(base, "//g"));
    assertEquals("http://a/b/c/", Uris.resolve(base, "."));
    assertEquals("http://a/b/c/d;p?q", Uris.resolve(base, ""));
    assertEquals("urn:x:y", Uris.resolve(base, "urn:x:y"));
  }
}
