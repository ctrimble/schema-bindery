package com.xiantrimble.schemabindery.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PatternsTest {
  /** The answers in patterns.json are those of Node.js 22, with the u flag where it takes it. */
  @Test
  void patternsMeanWhatTheyMeanInJavaScript() throws IOException {
    List<String> wrong = new ArrayList<>();
    try (InputStream in = PatternsTest.class.getResourceAsStream("/patterns.json")) {
      for (Object item :
          (List<?>) Json.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8))) {
        Map<?, ?> row = (Map<?, ?>) item;
        String pattern = (String) row.get("pattern");
        for (boolean expected : new boolean[] {true, false}) {
          for (Object text : (List<?>) row.get(expected ? "matches" : "misses")) {
            if (Patterns.compile(pattern).matcher((String) text).find() != expected) {
              wrong.add(pattern + " and " + Json.write(text) + " should be " + expected);
            }
          }
        }
      }
    }
    assertEquals(List.of(), wrong);
  }

  @Test
  void whatIsNoPatternIsRefused() {
    assertThrows(JsonException.class, () -> Patterns.compile("**/*"));
  }
}
