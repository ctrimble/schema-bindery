package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.generator.GeneratedFile;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Output that changes means that information changed. */
class DeterminismTest {
  private static final int SEEDS = 3;

  @Test
  void orderOfKeysAndFilesDoesNotMatter() {
    for (Input set : sets()) {
      List<GeneratedFile> expected = generate(set.style, set.draft, set.documents);
      for (int seed = 0; seed < SEEDS; seed++) {
        Random random = new Random(seed);
        Map<String, Object> shuffled = new LinkedHashMap<>();
        for (String uri : shuffle(set.documents.keySet(), random)) {
          shuffled.put(uri, shuffle(set.documents.get(uri), "", false, random));
        }
        assertEquals(expected, generate(set.style, set.draft, shuffled), set.name);
      }
    }
  }

  @Test
  void conflictsComeInTheSameOrder() {
    Random random = new Random(1);
    for (Input set : sets()) {
      Map<String, Object> shuffled = new LinkedHashMap<>();
      set.documents.forEach((uri, s) -> shuffled.put(uri, shuffle(s, "", true, random)));
      assertEquals(
          generator(set.style, set.draft, set.documents).conflicts(),
          generator(set.style, set.draft, shuffled).conflicts(),
          set.name);
    }
  }

  /** Moving a property moves its members. Every line stays, so no name and no annotation changes. */
  @Test
  void orderOfPropertiesOnlyMovesMembers() {
    for (Input set : sets()) {
      Map<String, List<String>> expected = lines(generate(set.style, set.draft, set.documents));
      for (int seed = 0; seed < SEEDS; seed++) {
        Random random = new Random(seed);
        Map<String, Object> shuffled = new LinkedHashMap<>();
        set.documents.forEach((uri, s) -> shuffled.put(uri, shuffle(s, "", true, random)));
        assertEquals(expected, lines(generate(set.style, set.draft, shuffled)), set.name);
      }
    }
  }

  @Test
  void addingADocumentLeavesTheOthersAlone() {
    Map<String, Object> documents = new TreeMap<>(Samples.shop());
    List<GeneratedFile> before = generate(Style.RECORDS, Draft.DRAFT_2020_12, documents);
    documents.put("another.json", Map.of("type", "object", "properties", Map.of("id", true)));
    Map<String, String> after = new TreeMap<>();
    generate(Style.RECORDS, Draft.DRAFT_2020_12, documents).forEach(file -> after.put(file.path(), file.content()));
    for (GeneratedFile file : before) {
      if (!file.path().endsWith("/Schemas.java")) {
        assertEquals(file.content(), after.get(file.path()));
      }
    }
  }

  private record Input(String name, Style style, Draft draft, Map<String, Object> documents) {}

  private static List<Input> sets() {
    List<Input> out = new ArrayList<>();
    for (Style style : Style.values()) {
      out.add(new Input("shop", style, Draft.DRAFT_2020_12, Samples.shop()));
    }
    for (Suite.Case c : Suite.cases()) {
      if (c.draft() == Draft.DRAFT_7 || c.draft() == Draft.DRAFT_2020_12) {
        Map<String, Object> set = new TreeMap<>(c.others());
        set.put("schema.json", c.schema());
        Style style = out.size() % 2 == 0 ? Style.MUTABLE : Style.RECORDS;
        out.add(new Input(c.toString(), style, c.draft(), set));
      }
    }
    return out;
  }

  private static List<GeneratedFile> generate(
      Style style, Draft draft, Map<String, Object> documents) {
    return generator(style, draft, documents).generate();
  }

  private static Generator generator(Style style, Draft draft, Map<String, Object> documents) {
    Generator generator = new Generator(Options.of("com.example").withDefaultDraft(draft).withStyle(style));
    documents.forEach(generator::add);
    return generator;
  }

  /** The lines of each file, sorted, without the punctuation that ties a line to its neighbors. */
  private static Map<String, List<String>> lines(List<GeneratedFile> files) {
    Map<String, List<String>> out = new TreeMap<>();
    for (GeneratedFile file : files) {
      List<String> lines = new ArrayList<>();
      if (file.content().contains(" record ")) {
        // A record has its members on lines they share, so the words are compared instead.
        lines.addAll(List.of(file.content().split("[\\s,;(){}\"]+")));
        Collections.sort(lines);
        out.put(file.path(), lines);
        continue;
      }
      for (String line : file.content().split("\n")) {
        String text = line.strip();
        if (text.contains("Objects.hash(")) {
          List<String> names = new ArrayList<>(List.of(text.split("[(), ;]+")));
          Collections.sort(names);
          text = String.join(" ", names);
        }
        lines.add(
            text.replaceFirst("^(&& |return (?=Objects\\.equals))", "")
                .replaceFirst("^\\+ \"(, )?", "+ \"")
                .replaceFirst(";$", ""));
      }
      Collections.sort(lines);
      out.put(file.path(), lines);
    }
    return out;
  }

  private static List<String> shuffle(java.util.Collection<String> names, Random random) {
    List<String> out = new ArrayList<>(names);
    Collections.shuffle(out, random);
    return out;
  }

  private static Object shuffle(Object value, String keyword, boolean members, Random random) {
    if (value instanceof Map<?, ?> map) {
      Map<String, Object> out = new LinkedHashMap<>();
      List<String> names = new ArrayList<>();
      map.keySet().forEach(name -> names.add((String) name));
      if (members || !keyword.equals("properties")) {
        Collections.shuffle(names, random);
      }
      for (String name : names) {
        // Below "properties" the names are the schema's own, so they aren't keywords.
        String inner = keyword.equals("properties") ? "" : name;
        out.put(name, shuffle(map.get(name), inner, members, random));
      }
      return out;
    }
    if (value instanceof List<?> list) {
      List<Object> out = new ArrayList<>();
      list.forEach(item -> out.add(shuffle(item, "", members, random)));
      return out;
    }
    return value;
  }
}
