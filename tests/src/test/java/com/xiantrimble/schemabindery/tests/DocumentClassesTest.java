package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.annotation.JsonSchema;
import com.xiantrimble.schemabindery.annotation.SchemaDocument;
import com.xiantrimble.schemabindery.generator.GeneratedFile;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.SchemaCatalog;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Each document gets one file, with a class around all of its types. */
class DocumentClassesTest {
  private final Map<String, String> documents = new TreeMap<>();
  private List<GeneratedFile> files;
  private Compiled classes;

  private void generate(Style style) {
    Generator generator = new Generator(Options.of("p").withStyle(style));
    documents.forEach(generator::add);
    files = generator.generate();
    classes = Compiled.compile(files);
    SchemaCatalog catalog = SchemaCatalog.of(classes.type("p.Schemas"));
    documents.forEach(
        (uri, text) ->
            assertEquals(
                Json.normalize(Json.parse(text)), Json.normalize(catalog.documents().get(uri))));
    Map<String, Object> originals = new TreeMap<>();
    documents.forEach((uri, text) -> originals.put(uri, Json.parse(text)));
    assertEquals(List.of(), Origins.problems(classes.all("p."), originals));
  }

  /** The names of the types side by side in a document's class. */
  private List<String> members(String document) {
    return Arrays.stream(classes.type(document).getDeclaredClasses())
        .map(Class::getSimpleName)
        .sorted()
        .toList();
  }

  private List<String> paths() {
    return files.stream().map(GeneratedFile::path).toList();
  }

  @ParameterizedTest
  @EnumSource
  void theRootAndTheDefinitionsAreSideBySide(Style style) {
    documents.put(
        "employee.json",
        """
        {"$schema":"http://json-schema.org/draft-07/schema#",
         "allOf":[{"$ref":"#/definitions/person"}],
         "properties":{"level":{"enum":["junior","senior"]},"manager":{"$ref":"#/definitions/person"},
           "shape":{"$ref":"#/shapes/round"}},
         "definitions":{"person":{"type":"object","properties":{"name":{"type":"string"}},
           "definitions":{"address":{"type":"object","properties":{"city":{}}}}}},
         "shapes":{"round":{"type":"object","properties":{"r":{}}}}}""");
    generate(style);
    assertEquals(List.of("p/EmployeeSchema.java", "p/Schemas.java"), paths());
    assertEquals(
        List.of("Address", "Employee", "Person", "PersonLike", "ShapesRound"),
        members("p.EmployeeSchema"));
    classes.type("p.EmployeeSchema$Employee$Level");
    Class<?> like = classes.type("p.EmployeeSchema$PersonLike");
    assertTrue(like.isAssignableFrom(classes.type("p.EmployeeSchema$Employee")));
    assertTrue(like.isAssignableFrom(classes.type("p.EmployeeSchema$Person")));
    SchemaDocument document = classes.type("p.EmployeeSchema").getAnnotation(SchemaDocument.class);
    assertEquals("employee.json", document.uri());
    assertEquals(Draft.DRAFT_7, document.draft());
    assertSame(classes.type("p.EmployeeSchema$Employee"), document.root());
    assertSame(classes.type("p.Schemas"), document.catalog());
  }

  @ParameterizedTest
  @EnumSource
  void namesThatClashAreToldApart(Style style) {
    documents.put(
        "car.json",
        """
        {"$ref":"#/$defs/car","$defs":{
          "car":{"type":"object","properties":{"wheels":{"type":"integer"}},
            "$defs":{"part":{"type":"object","properties":{"a":{}}}}},
          "carSchema":{"type":"object","properties":{"x":{}}},
          "part":{"type":"object","properties":{"b":{}}}}}""");
    generate(style);
    assertEquals(
        List.of("Car", "CarDefinition", "CarLike", "CarPart", "CarSchemaDefinition", "Part"),
        members("p.CarSchema"));
  }

  @ParameterizedTest
  @EnumSource
  void documentsCanUseTheSameNames(Style style) {
    String person =
        "{\"$defs\":{\"person\":{\"type\":\"object\",\"properties\":{\"%s\":{\"type\":\"string\"}}}}%s}";
    // One with definitions alone, one that builds on the other's.
    documents.put("one.json", person.formatted("a", ""));
    documents.put(
        "two.json",
        person.formatted(
            "b",
            ",\"allOf\":[{\"$ref\":\"one.json#/$defs/person\"}],\"properties\":{\"p\":{\"$ref\":\"#/$defs/person\"}}"));
    generate(style);
    assertEquals(List.of("One", "Person", "PersonLike"), members("p.OneSchema"));
    assertEquals(List.of("Person", "Two"), members("p.TwoSchema"));
    assertTrue(
        classes.type("p.OneSchema$PersonLike").isAssignableFrom(classes.type("p.TwoSchema$Two")));
  }

  @ParameterizedTest
  @EnumSource
  void aFileNameNeedsNoSecondSchema(Style style) {
    String text = "{\"type\":\"object\",\"properties\":{\"a\":{}}}";
    documents.put("order.schema.json", text);
    documents.put("line-schema.json", text);
    documents.put("schema.json", text);
    documents.put("string.json", text);
    // These two want the same class.
    documents.put("a-b.json", text);
    documents.put("a_b.json", text);
    generate(style);
    assertEquals(
        List.of(
            "p/ABSchema_a687e27d.java",
            "p/ABSchema_dd70237f.java",
            "p/LineSchema.java",
            "p/OrderSchema.java",
            "p/SchemaSchema.java",
            "p/Schemas.java",
            "p/StringSchema.java"),
        paths());
    assertEquals(List.of("Line"), members("p.LineSchema"));
    assertEquals(List.of("StringType"), members("p.StringSchema"));
  }

  /** Inside Lint, Rules and Builder are other types than beside it. */
  @ParameterizedTest
  @EnumSource
  void aTypeInsideAnotherCanHaveTheNameOfADefinition(Style style) throws Exception {
    documents.put(
        "lint.json",
        """
        {"type":"object",
         "properties":{
           "rules":{"type":"object","properties":{"a":{"type":"string"}}},
           "others":{"type":"array","items":{"$ref":"#/definitions/rules"}},
           "maker":{"$ref":"#/definitions/builder"},
           "either":{"oneOf":[{"$ref":"#/definitions/one"},
             {"title":"Two","type":"object","required":["t"],"properties":{"t":{"type":"string"}}}]}},
         "definitions":{
           "rules":{"type":"object","properties":{"b":{"type":"string"}}},
           "builder":{"type":"object","properties":{"c":{"type":"string"}}},
           "two":{"type":"object","properties":{"d":{"type":"string"}}},
           "one":{"type":"object","required":["two"],"properties":{"two":{"$ref":"#/definitions/two"}}}}}""");
    generate(style);
    Class<?> lint = classes.type("p.LintSchema$Lint");
    assertSame(
        classes.type("p.LintSchema$Lint$Rules"), lint.getDeclaredField("rules").getType());
    assertEquals(
        "java.util.List<p.LintSchema$Rules>",
        lint.getDeclaredField("others").getGenericType().getTypeName());
    assertSame(classes.type("p.LintSchema$Builder"), lint.getDeclaredField("maker").getType());
    assertSame(
        classes.type("p.LintSchema$Two"),
        classes.type("p.LintSchema$One").getDeclaredField("two").getType());
  }

  private JsonSchema origin(String type) {
    return classes.type(type).getAnnotation(JsonSchema.class);
  }

  @ParameterizedTest
  @EnumSource
  void everyTypeSaysWhichSchemaItComesFrom(Style style) {
    documents.put(
        "job.json",
        """
        {"type":"object","allOf":[{"$ref":"#/$defs/timed"}],
         "properties":{
           "timeout":{"oneOf":[{"type":"integer"},{"type":"string"},{"$ref":"#/$defs/timed"}]},
           "id":{"type":["string","integer"]},
           "tag":{"anyOf":[{"type":"string","minLength":2},{"type":"string","pattern":"^a"},{"type":"integer"}]}},
         "$defs":{"timed":{"type":"object","properties":{"start":{"type":"string"}}}}}""");
    generate(style);
    JsonSchema like = origin("p.JobSchema$TimedLike");
    assertEquals("/$defs/timed", like.at());
    assertTrue(like.shared());
    // An option of its own.
    JsonSchema option = origin("p.JobSchema$Job$Timeout$OfString");
    assertEquals("/properties/timeout/oneOf/1", option.at());
    assertTrue(option.part());
    assertFalse(origin("p.JobSchema$Job$Timeout").part());
    // One type of several in one schema.
    JsonSchema part = origin("p.JobSchema$Job$Id$OfString");
    assertEquals("/properties/id", part.at());
    assertTrue(part.part());
    // One type for two options.
    JsonSchema both = origin("p.JobSchema$Job$Tag$OfString");
    assertEquals("/properties/tag", both.at());
    assertTrue(both.part());
    assertEquals("/properties/tag/anyOf/2", origin("p.JobSchema$Job$Tag$OfInteger").at());
  }
}
