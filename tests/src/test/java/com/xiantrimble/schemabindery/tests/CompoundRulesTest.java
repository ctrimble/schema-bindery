package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.annotation.Property;
import com.xiantrimble.schemabindery.annotation.SchemaDocument;
import com.xiantrimble.schemabindery.generator.GeneratedFile;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.SchemaCatalog;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** What Java makes of the patterns in docs/COMPOUND_RULES.md. */
class CompoundRulesTest {
  /** Generates, compiles, checks that the schema comes back, and returns the class. */
  private static Class<?> type(String schema, Options options) {
    List<GeneratedFile> files = new Generator(options).add("thing.json", schema).generate();
    Compiled classes = Compiled.compile(files);
    assertEquals(
        Json.normalize(Json.parse(schema)),
        Json.normalize(
            SchemaCatalog.of(classes.type("p.Schemas")).documents().get("thing.json")));
    return classes.type("p.ThingSchema$Thing");
  }

  private static Class<?> type(String schema, Style style) {
    return type(schema, Options.of("p").withStyle(style));
  }

  private static Class<?> nested(Class<?> outer, String name) {
    return around(outer)
        .filter(type -> type.getSimpleName().equals(name))
        .findFirst()
        .orElseThrow(() -> new AssertionError(name + " isn't in " + nestedNames(outer)));
  }

  /** What is inside a class, or beside it if it is the document's root. */
  private static Stream<Class<?>> around(Class<?> type) {
    Class<?> document = type.getEnclosingClass();
    boolean root =
        document.isAnnotationPresent(SchemaDocument.class)
            && document.getAnnotation(SchemaDocument.class).root() == type;
    return Stream.concat(
        Arrays.stream(type.getDeclaredClasses()),
        root ? Arrays.stream(document.getDeclaredClasses()).filter(c -> c != type) : Stream.of());
  }

  private static Set<String> nestedNames(Class<?> outer) {
    return around(outer)
        .map(Class::getSimpleName)
        .filter(name -> !name.equals("Builder"))
        .collect(Collectors.toSet());
  }

  private static void survives(Class<?> type, String value) {
    Binder binder = Binder.create();
    Object written = binder.write(binder.read(Json.parse(value), type));
    assertEquals(Json.normalize(Json.parse(value)), Json.normalize(written));
  }

  // The names of alternatives

  @ParameterizedTest
  @EnumSource
  void alternativesAreNamedAfterTheirTag(Style style) {
    Class<?> thing =
        type(
            """
            {"type":"object","properties":{"op":{"oneOf":[
              {"type":"object","required":["kind"],
               "properties":{"api":{"const":"v1"},"kind":{"const":"add"},"value":{}}},
              {"type":"object","required":["kind"],
               "properties":{"api":{"const":"v1"},"kind":{"enum":["remove-all"]}}},
              {"type":"object","title":"By title","properties":{"kind":{"const":"x"}}}]}}}""",
            style);
    assertEquals(Set.of("Add", "RemoveAll", "ByTitle"), nestedNames(nested(thing, "Op")));
    survives(thing, "{\"op\":{\"kind\":\"remove-all\"}}");
  }

  @ParameterizedTest
  @EnumSource
  void alternativesWithoutATagAreNamedAfterWhatOnlyTheyRequire(Style style) {
    Class<?> thing =
        type(
            """
            {"type":"object","properties":{"source":{"anyOf":[
              {"type":"object","required":["rev","git"],
               "properties":{"git":{"type":"string"},"rev":{"type":"string"}}},
              {"type":"object","required":["path"],
               "properties":{"path":{"type":"string"},"rev":{"type":"string"}}},
              {"type":"object","properties":{"rev":{"type":"string"}}}]}}}""",
            style);
    assertEquals(Set.of("Git", "Path", "Option3"), nestedNames(nested(thing, "Source")));
    survives(thing, "{\"source\":{\"path\":\"a\",\"rev\":\"b\"}}");
  }

  @ParameterizedTest
  @EnumSource
  void aTagThatMakesNoNameLeavesTheNumber(Style style) {
    Class<?> thing =
        type(
            """
            {"type":"object","properties":{"source":{"oneOf":[
              {"type":"object","properties":{"v":{"const":"2.0"}}},
              {"type":"object","properties":{"v":{"const":"-"}}}]}}}""",
            style);
    assertEquals(Set.of("Option1", "Option2"), nestedNames(nested(thing, "Source")));
  }

  // Constants

  private static List<String> constants(Class<?> type) {
    return Arrays.stream(type.getEnumConstants()).map(Object::toString).toList();
  }

  @ParameterizedTest
  @EnumSource
  void constantsThatAreEachDescribedBecomeAnEnum(Style style) {
    String schema =
        """
        {"type":"object","properties":{
          "mode":{"oneOf":[{"const":"auto","description":"Picks one"},
                           {"enum":["by-hand"],"title":"Asks"},{"type":"null"}]},
          "level":{"type":"integer",
                   "anyOf":[{"const":1,"title":"Low"},{"const":2,"title":"High"},{"const":3}]},
          "some":{"anyOf":[{"enum":["a","b"],"description":"Two"},{"const":"c"}]}}}""";
    Class<?> thing = type(schema, style);
    assertEquals(List.of("AUTO", "BY_HAND"), constants(nested(thing, "Mode")));
    assertEquals(List.of("LOW", "HIGH", "VALUE_3"), constants(nested(thing, "Level")));
    assertEquals(List.of("A", "B", "C"), constants(nested(thing, "Some")));
    survives(thing, "{\"mode\":\"by-hand\",\"level\":2,\"some\":\"c\"}");
    survives(thing, "{\"mode\":null}");
    String source =
        new Generator(Options.of("p").withStyle(style))
            .add("thing.json", schema).generate().stream()
                .map(GeneratedFile::content)
                .collect(Collectors.joining());
    assertTrue(source.contains("* Picks one"));
  }

  @ParameterizedTest
  @EnumSource
  void aListWithSomethingElseInItIsNoEnum(Style style) {
    Class<?> thing =
        type(
            """
            {"type":"object","$defs":{"known":{"enum":["a","b"]}},"properties":{
              "defined":{"anyOf":[{"$ref":"#/$defs/known"},{"const":"c"}]},
              "one":{"oneOf":[{"const":"only"}]},
              "limit":{"oneOf":[{"const":"none"},{"type":"integer"}]}}}""",
            style);
    assertEquals(Set.of("Known", "Defined", "Limit"), nestedNames(thing));
    assertTrue(nested(thing, "Defined").isInterface());
    assertTrue(nested(thing, "Limit").isInterface());
    survives(thing, "{\"defined\":\"c\",\"one\":\"only\",\"limit\":4}");
  }

  // Strings of which some are known

  @ParameterizedTest
  @EnumSource
  void knownStringsAndOthersShareOneType(Style style) throws Exception {
    Class<?> thing =
        type(
            """
            {"type":"object","$defs":{"known":{"enum":["none"]}},"properties":{
              "license":{"anyOf":[{"type":"string"},{"enum":["MIT","Apache-2.0"]},
                                  {"const":"of","description":"A trap"},{"type":"null"}]},
              "size":{"type":"string","maxLength":4,
                      "oneOf":[{"$ref":"#/$defs/known"},{"const":"too long"},{"pattern":"^[0-9]+$"}]},
              "both":{"oneOf":[{"type":"string"},{"const":"never"}]},
              "mixed":{"anyOf":[{"$ref":"#/properties/size"},{"type":"integer"}]}}}""",
            style);
    Class<?> license = nested(thing, "License");
    Binder binder = Binder.create();
    Object read = binder.read(Json.parse("{\"license\":\"MIT\"}"), thing);
    Object value =
        thing.getMethod(style == Style.RECORDS ? "license" : "getLicense").invoke(read);
    assertEquals(license.getField("MIT").get(null), value);
    assertEquals(license.getMethod("of", String.class).invoke(null, "MIT"), value);
    assertEquals("MIT", value.toString());
    assertEquals("of", license.getField("OF").get(null).toString());
    assertEquals(
        Set.of("NONE"),
        Arrays.stream(nested(thing, "Size").getFields())
            .map(java.lang.reflect.Field::getName)
            .collect(Collectors.toSet()));
    assertEquals(Set.of("Known", "License", "Size", "Mixed"), nestedNames(thing));
    survives(thing, "{\"license\":\"other\",\"size\":\"12\",\"both\":\"x\",\"mixed\":\"none\"}");
    survives(thing, "{\"license\":null,\"mixed\":3}");
    survives(type("{\"anyOf\":[{\"enum\":[\"a\"]},{\"type\":\"string\"}]}", style), "\"b\"");
  }

  // Building on other schemas

  private static Set<String> interfaces(Class<?> type) {
    return Arrays.stream(type.getInterfaces()).map(Class::getSimpleName).collect(Collectors.toSet());
  }

  private static Set<String> getters(Class<?> type) {
    return Arrays.stream(type.getMethods())
        .map(method -> method.getName().replaceFirst("^get(?=[A-Z])", "").toLowerCase())
        .collect(Collectors.toSet());
  }

  @ParameterizedTest
  @EnumSource
  void allOfSharesAnInterfaceWithEachSchemaItBuildsOn(Style style) {
    Class<?> thing =
        type(
            """
            {"type":"object","$defs":{
               "named":{"type":"object","properties":{"foo-bar":{"type":"string"},"any":{}}},
               "dated":{"type":"object","properties":{"date":{"type":"string"}}},
               "both":{"allOf":[{"$ref":"#/$defs/named"},{"allOf":[{"$ref":"#/$defs/dated"}]}],
                       "properties":{"date":{"type":"string","maxLength":3},"any":{"type":"integer"},
                                     "foo_bar":{"type":"string"}}},
               "more":{"allOf":[{"$ref":"#/$defs/both"}],"properties":{"x":{"type":"string"}}},
               "other":{"allOf":[{"$ref":"#/$defs/dated"}],"properties":{"date":{"const":4}}}},
             "properties":{"more":{"$ref":"#/$defs/more"}}}""",
            style);
    assertEquals(Set.of("NamedLike"), interfaces(nested(thing, "Named")));
    assertEquals(Set.of("DatedLike"), interfaces(nested(thing, "Dated")));
    assertEquals(Set.of("BothLike"), interfaces(nested(thing, "Both")));
    assertEquals(Set.of("BothLike"), interfaces(nested(thing, "More")));
    assertEquals(Set.of("NamedLike", "DatedLike"), interfaces(nested(thing, "BothLike")));
    assertTrue(getters(nested(thing, "NamedLike")).contains("foobar"));
    // A date that is a number can't be read as a string, so this one stands alone.
    assertEquals(Set.of(), interfaces(nested(thing, "Other")));
    survives(
        thing,
        "{\"more\":{\"foo-bar\":\"a\",\"foo_bar\":\"b\",\"any\":1,\"date\":\"c\",\"x\":\"d\",\"y\":[]}}");
  }

  @ParameterizedTest
  @EnumSource
  void definitionsOfOneDocumentShareInterfacesToo(Style style) {
    Class<?> thing =
        type(
            """
            {"type":"object","allOf":[{"$ref":"#/$defs/base"}],"properties":{"top":{"type":"string"}},
             "$defs":{
               "base":{"type":"object","properties":{"id":{"type":"string"},
                 "child":{"allOf":[{"$ref":"#/$defs/base"}],"properties":{"n":{"type":"integer"}}}}},
               "a":{"allOf":[{"$ref":"#/$defs/b"}],"properties":{"a":{"type":"string"}}},
               "b":{"allOf":[{"$ref":"#/$defs/a"}],"properties":{"b":{"type":"string"}}}}}""",
            style);
    assertEquals(Set.of("BaseLike"), interfaces(thing));
    // These two build on each other. Java allows only one of them to extend the other.
    assertEquals(Set.of("ALike"), interfaces(nested(thing, "A")));
    assertEquals(Set.of("ALike"), interfaces(nested(thing, "B")));
    assertEquals(Set.of("BaseLike"), interfaces(nested(nested(thing, "Base"), "Child")));
    survives(thing, "{\"id\":\"1\",\"top\":\"t\",\"child\":{\"id\":\"2\",\"n\":3,\"child\":{\"id\":\"4\"}}}");
  }

  // One value or a list of them

  private static Object get(Object from, String property) throws ReflectiveOperationException {
    return from.getClass().isRecord()
        ? from.getClass().getMethod(property).invoke(from)
        : from.getClass()
            .getMethod("get" + property.substring(0, 1).toUpperCase() + property.substring(1))
            .invoke(from);
  }

  private static Object asList(Class<?> thing, String property, String value) throws Exception {
    Object read = Binder.create().read(Json.parse("{\"" + property + "\":" + value + "}"), thing);
    Object union = get(read, property);
    java.lang.reflect.Method method =
        Arrays.stream(thing.getDeclaredClasses())
            .filter(type -> type.isInterface() && type.isInstance(union))
            .findFirst()
            .orElseThrow()
            .getMethod("asList");
    return method.invoke(union);
  }

  @ParameterizedTest
  @EnumSource
  void oneValueOrAListReadsAsAListEitherWay(Style style) throws Exception {
    Class<?> thing =
        type(
            """
            {"type":"object","$defs":{
               "rule":{"type":"object","properties":{"as_list":{"type":"string"}}},
               "color":{"enum":["red"]}},
             "properties":{
              "files":{"oneOf":[{"type":"string"},{"type":"array","items":{"type":"string"}}]},
              "rules":{"anyOf":[{"$ref":"#/$defs/rule"},{"type":"array","items":{"$ref":"#/$defs/rule"}}]},
              "more":{"anyOf":[{"$ref":"#/$defs/rule"},{"type":"array","items":{"$ref":"#/$defs/rule"}},
                               {"type":"null"}]},
              "colors":{"anyOf":[{"$ref":"#/$defs/color"},{"type":"array","items":{"$ref":"#/$defs/color"}}]},
              "sizes":{"type":["integer","array"],"items":{"type":"integer"}},
              "odd":{"anyOf":[{"type":"string"},{"type":"array","items":{"type":"integer"}}]}}}""",
            style);
    assertEquals(List.of("a"), asList(thing, "files", "\"a\""));
    assertEquals(List.of("a", "b"), asList(thing, "files", "[\"a\",\"b\"]"));
    assertEquals(List.of(2L), asList(thing, "sizes", "2"));
    assertEquals("[RED]", asList(thing, "colors", "\"red\"").toString());
    assertEquals(1, ((List<?>) asList(thing, "rules", "{\"as_list\":\"x\"}")).size());
    assertEquals(asList(thing, "more", "{}"), asList(thing, "more", "[{}]"));
    assertTrue(Arrays.stream(nested(thing, "Odd").getMethods()).noneMatch(m -> m.getName().equals("asList")));
    survives(thing, "{\"files\":\"a\",\"rules\":[{\"as_list\":\"x\"}],\"more\":{},\"sizes\":[1]}");
  }

  // Properties that only a condition brings with it

  private static final String CONDITIONS =
      """
      {"type":"object","properties":{"type":{"enum":["disk","net"]},"open":{}},
       "allOf":[
         {"if":{"properties":{"type":{"const":"disk"}}},
          "then":{"properties":{"path":{"type":"string"},"size":{"type":"integer"},"open":{"type":"string"},
                                "with":{"type":"object","properties":{"a":{"type":"string"}}},
                                "clash":{"type":"string"},"loose":{"type":"string"}}}},
         {"if":{"properties":{"type":{"const":"net"}}},
          "then":{"properties":{"path":{"type":"string","minLength":1},"size":{"type":"number"},
                                "clash":{"type":"boolean"},"loose":{}}},
          "else":{"properties":{"path":true}}}],
       "dependentSchemas":{"open":{"properties":{"how":{"enum":["wide","half"]}}}}}""";

  private static String member(Class<?> thing, String name) throws ReflectiveOperationException {
    return thing.getDeclaredField(name).getType().getSimpleName();
  }

  @ParameterizedTest
  @EnumSource
  void aPropertyThatOnlyConditionsDescribeHasTheTypeTheyGiveIt(Style style) throws Exception {
    Class<?> thing =
        type(CONDITIONS.replace(",\n    \"else\":{\"properties\":{\"path\":true}}", ""), style);
    assertEquals("String", member(thing, "path"));
    assertEquals("BigDecimal", member(thing, "size"));
    assertEquals("How", member(thing, "how"));
    assertEquals("With", member(thing, "with"));
    assertEquals("Object", member(thing, "open"));
    assertEquals("Object", member(thing, "clash"));
    assertEquals("Object", member(thing, "loose"));
    survives(thing, "{\"type\":\"disk\",\"path\":\"a\",\"size\":1,\"with\":{\"a\":\"b\"},\"how\":\"wide\"}");
    survives(thing, "{\"type\":\"net\",\"with\":null,\"clash\":true,\"loose\":[]}");
    // Nothing describes "with" here, so the schema takes any value. The member can't hold it, so
    // the object keeps it apart.
    Object net = Binder.create().read(Json.parse("{\"type\":\"net\",\"with\":5}"), thing);
    assertNull(FrameworkTests.get(net, "with"));
    assertEquals(Map.of("/with", new BigDecimal(5)), FrameworkTests.get(net, "unfitValues"));
    assertEquals(List.of(), Binder.create().validate(net));
    survives(thing, "{\"type\":\"net\",\"with\":5}");
  }

  @ParameterizedTest
  @EnumSource
  void strictTypesTakeAnythingWhereNoConditionHolds(Style style) throws Exception {
    Class<?> thing = type(CONDITIONS, Options.of("p").withStyle(style).withStrictTypes(true));
    assertEquals("Object", member(thing, "path"));
    assertEquals("Object", member(thing, "with"));
    survives(thing, "{\"type\":\"net\",\"with\":5}");
  }

  // A property described in several places

  @ParameterizedTest
  @EnumSource
  void aMemberNamesEveryPlaceThatDescribesIt(Style style) throws Exception {
    Class<?> thing =
        type(
            """
            {"type":"object","properties":{"own":{"type":"integer"}},
             "allOf":[{"properties":{"n":{"type":"integer","minimum":1}}},
                      {"allOf":[{"properties":{"n":{"maximum":50},"own":{"minimum":2}}}]},
                      {"$ref":"#/$defs/base"}],
             "if":{"properties":{"own":{"const":3}}},"then":{"properties":{"n":{"const":4}}},
             "$defs":{"base":{"properties":{"n":{"multipleOf":2}}}}}""",
            style);
    Property n = thing.getDeclaredField("n").getAnnotation(Property.class);
    assertEquals("/allOf/0/properties/n", n.from());
    assertEquals(
        List.of("/allOf/1/allOf/0/properties/n", "/$defs/base/properties/n"), List.of(n.also()));
    Property own = thing.getDeclaredField("own").getAnnotation(Property.class);
    assertEquals("", own.from());
    assertEquals(List.of("/allOf/1/allOf/0/properties/own"), List.of(own.also()));
  }
}
