package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.annotation.Catalog;
import com.xiantrimble.schemabindery.generator.GeneratedFile;
import com.xiantrimble.schemabindery.generator.Generator;
import com.xiantrimble.schemabindery.generator.Options;
import com.xiantrimble.schemabindery.generator.Style;
import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.SchemaCatalog;
import com.xiantrimble.schemabindery.runtime.Violation;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Classes that use classes which were generated and compiled before, as in another module. */
class LinkedModulesTest {
  private static final String PERSON =
      """
      {"type":"object","required":["name"],"properties":{
         "name":{"type":"string","minLength":1},
         "home":{"$ref":"address.json"},
         "role":{"$ref":"#/$defs/role"}},
       "$defs":{
         "role":{"enum":["buyer","seller"]},
         "contact":{"oneOf":[{"type":"string","format":"email"},{"$ref":"address.json"}]}}}""";
  private static final String ADDRESS =
      """
      {"type":"object","properties":{"city":{"type":"string"}}}""";
  private static final String ORDER =
      """
      {"type":"object","properties":{
         "customer":{"$ref":"person.json"},
         "others":{"type":"array","items":{"$ref":"person.json"}},
         "role":{"$ref":"person.json#/$defs/role"},
         "contact":{"$ref":"person.json#/$defs/contact"}}}""";

  /** A set of classes, and those that it may use. */
  private static final class Module {
    final String name;
    final Map<String, String> schemas = new TreeMap<>();
    final List<GeneratedFile> files;
    final Compiled classes;

    Module(Options options, Compiled before, List<Module> uses, String... schemas) {
      name = options.basePackage();
      Generator generator = new Generator(options);
      for (int i = 0; i < schemas.length; i += 2) {
        generator.add(schemas[i], schemas[i + 1]);
        this.schemas.put(schemas[i], schemas[i + 1]);
      }
      uses.forEach(other -> generator.use(before.type(other.name + ".Schemas")));
      files = generator.generate();
      classes = Compiled.compile(files, before);
    }

    Class<?> type(String type) {
      return classes.type(name + "." + type);
    }

    SchemaCatalog catalog() {
      return SchemaCatalog.of(type("Schemas"));
    }

    String source(String file) {
      return files.stream()
          .filter(each -> each.path().endsWith("/" + file + ".java"))
          .findFirst()
          .orElseThrow()
          .content();
    }

    /** Checks that the schemas of this set come back, and only those. */
    Module comesBack() {
      Map<String, Object> originals = new LinkedHashMap<>();
      schemas.forEach((uri, text) -> originals.put(uri, Json.parse(text)));
      assertEquals(
          Json.normalize(originals), Json.normalize(new LinkedHashMap<>(catalog().documents())));
      assertEquals(List.of(), Origins.problems(classes.all(name), originals));
      return this;
    }
  }

  private static Module module(Options options, String... schemas) {
    return new Module(options, null, List.of(), schemas).comesBack();
  }

  private static Module using(Module other, Options options, String... schemas) {
    return new Module(options, other.classes, List.of(other), schemas).comesBack();
  }

  private static Options options(String name, Style style) {
    return Options.of(name).withStyle(style);
  }

  private static Object get(Object bean, String property) throws Exception {
    String getter = "get" + Character.toUpperCase(property.charAt(0)) + property.substring(1);
    try {
      return bean.getClass().getMethod(bean instanceof Record ? property : getter).invoke(bean);
    } catch (InvocationTargetException e) {
      throw new AssertionError(e);
    }
  }

  private static List<String> broken(Object bean) {
    return Binder.create().validate(bean).stream().map(Violation::at).toList();
  }

  private static String message(org.junit.jupiter.api.function.Executable work) {
    return assertThrows(JsonException.class, work).getMessage();
  }

  @ParameterizedTest
  @EnumSource(Style.class)
  void referencesGetTheClassesThatAreThere(Style style) throws Exception {
    Module people =
        module(options("people", style), "person.json", PERSON, "address.json", ADDRESS);
    Module orders = using(people, options("orders", style), "order.json", ORDER);
    assertEquals(
        List.of("orders/OrderSchema.java", "orders/Schemas.java"),
        orders.files.stream().map(GeneratedFile::path).toList());

    String json =
        """
        {"customer":{"name":"Ada","home":{"city":"London"},"role":"buyer","age":1.50},
         "others":[{"name":""}],"role":"seller","contact":"a@b.c"}""";
    Object order = Binder.create().read(Json.parse(json), orders.type("OrderSchema$Order"));
    assertEquals(people.type("PersonSchema$Person"), get(order, "customer").getClass());
    assertEquals(people.type("PersonSchema$Role"), get(order, "role").getClass());
    assertTrue(people.type("PersonSchema$Contact").isInstance(get(order, "contact")));
    assertEquals(List.of("/others/0/name"), broken(order));
    assertEquals(
        Json.normalize(Json.parse(json)),
        Json.normalize(Binder.create().checkOnWrite(false).write(order)));
    assertEquals(List.of(), broken(get(order, "customer")));
  }

  @Test
  void aReferenceByAddressWorksToo() throws Exception {
    Module people =
        module(
            Options.of("people"),
            "a/person.json",
            "{\"$id\":\"https://example.com/person\",\"type\":\"object\",\"properties\":{\"n\":{}}}");
    Module orders =
        using(
            people,
            Options.of("orders"),
            "order.json",
            """
            {"$id":"https://example.com/order","properties":{"customer":{"$ref":"person"}}}""");
    assertEquals(
        people.type("a.PersonSchema$Person"),
        orders.type("OrderSchema$Order").getMethod("getCustomer").getReturnType());
  }

  @Test
  void theSameAddressMeansTheNearestDocument() throws Exception {
    Module people =
        module(Options.of("people"), "person.json", PERSON, "address.json", ADDRESS);
    String own = "{\"type\":\"object\",\"required\":[\"zip\"],\"properties\":{\"zip\":{}}}";
    Module orders =
        using(
            people,
            Options.of("orders"),
            "address.json",
            own,
            "order.json",
            """
            {"properties":{"customer":{"$ref":"person.json"},"to":{"$ref":"address.json"}}}""");
    Object order =
        Binder.create()
            .read(
                Json.parse("{\"customer\":{\"name\":\"A\",\"home\":{\"city\":\"B\"}},\"to\":{}}"),
                orders.type("OrderSchema$Order"));
    assertEquals(orders.type("AddressSchema$Address"), get(order, "to").getClass());
    assertEquals(
        people.type("AddressSchema$Address"), get(get(order, "customer"), "home").getClass());
    assertEquals(List.of("/to"), broken(order));
    // Asking the wrong catalog gives the right schema all the same.
    assertEquals(
        Json.normalize(Json.parse(ADDRESS)),
        Json.normalize(orders.catalog().schema(people.type("AddressSchema$Address"))));
  }

  @Test
  void twoSetsWithTheSameAddressAreOnlyATroubleIfAReferenceLeadsThere() {
    Module people =
        module(Options.of("people"), "person.json", PERSON, "address.json", ADDRESS);
    Module places =
        new Module(
            Options.of("places"),
            people.classes,
            List.of(),
            "address.json",
            "{\"type\":\"object\"}",
            "shop.json",
            "{\"properties\":{\"at\":{\"$ref\":\"address.json\"}}}");
    String order =
        "{\"properties\":{\"who\":{\"$ref\":\"person.json\"},\"where\":{\"$ref\":\"shop.json\"}}}";
    new Module(
            Options.of("orders"), places.classes, List.of(people, places), "order.json", order)
        .comesBack();
    String said =
        message(
            () ->
                new Module(
                    Options.of("orders"),
                    places.classes,
                    List.of(people, places),
                    "order.json",
                    "{\"properties\":{\"to\":{\"$ref\":\"address.json\"}}}"));
    assertEquals(
        "The reference address.json at order.json#/properties/to leads to address.json, and both"
            + " people and places have that",
        said);
  }

  @Test
  void whatAUsedSetUsesComesAlong() throws Exception {
    Module people =
        module(Options.of("people"), "person.json", PERSON, "address.json", ADDRESS);
    Module orders = using(people, Options.of("orders"), "order.json", ORDER);
    Module bills =
        new Module(
            Options.of("bills"),
            orders.classes,
            List.of(people),
            "bill.json",
            "{\"properties\":{\"to\":{\"$ref\":\"person.json\"}}}");
    Module year =
        new Module(
                Options.of("year"),
                bills.classes,
                List.of(orders, bills),
                "year.json",
                """
                {"properties":{"first":{"$ref":"order.json"},"last":{"$ref":"bill.json"},
                  "best":{"$ref":"person.json"}}}""")
            .comesBack();
    Object value =
        Binder.create()
            .read(
                Json.parse(
                    """
                    {"first":{"customer":{"name":""}},"last":{"to":{"name":""}},"best":{}}"""),
                year.type("YearSchema$Year"));
    assertEquals(people.type("PersonSchema$Person"), get(value, "best").getClass());
    assertEquals(List.of("/first/customer/name", "/last/to/name", "/best"), broken(value));
  }

  private static final String EMPLOYEE =
      """
      {"allOf":[{"$ref":"person.json"}],"required":["id"],
       "properties":{"id":{"type":"integer"}}}""";

  @ParameterizedTest
  @EnumSource(Style.class)
  void aClassSharesTheInterfaceOfOneElsewhere(Style style) throws Exception {
    Module people =
        module(
            options("people", style).withSharedInterfaces(true),
            "person.json",
            PERSON,
            "address.json",
            ADDRESS);
    assertTrue(people.type("AddressSchema$AddressLike").isInterface());
    Module staff =
        using(
            people,
            options("staff", style),
            "employee.json",
            EMPLOYEE,
            "boss.json",
            "{\"allOf\":[{\"$ref\":\"employee.json\"}],\"properties\":{\"car\":{}}}");
    Class<?> personLike = people.type("PersonSchema$PersonLike");
    Object boss =
        Binder.create()
            .read(
                Json.parse("{\"id\":7,\"name\":\"Ada\",\"home\":{\"city\":\"London\"}}"),
                staff.type("BossSchema$Boss"));
    assertTrue(personLike.isInstance(boss));
    assertTrue(staff.type("EmployeeSchema$EmployeeLike").isInstance(boss));
    assertEquals(
        List.of(personLike),
        List.of(staff.type("EmployeeSchema$EmployeeLike").getInterfaces()));
    assertEquals(
        "Ada",
        personLike.getMethod(style == Style.RECORDS ? "name" : "getName").invoke(boss));
    assertEquals(people.type("AddressSchema$Address"), get(boss, "home").getClass());
    assertEquals(List.of(), broken(boss));
    // The methods of the interface above aren't there twice.
    assertFalse(staff.source("EmployeeSchema").contains("String getName();"));
  }

  @Test
  void aClassWithoutThatInterfaceIsStillBuiltOn() {
    Module base =
        module(
            Options.of("base"),
            "named.json",
            "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}}}",
            "person.json",
            "{\"allOf\":[{\"$ref\":\"named.json\"}],\"properties\":{\"age\":{\"type\":\"integer\"}}}");
    Module staff = using(base, Options.of("staff"), "employee.json", EMPLOYEE);
    Class<?> employee = staff.type("EmployeeSchema$Employee");
    assertEquals(
        List.of(base.type("NamedSchema$NamedLike")), List.of(employee.getInterfaces()));
    assertEquals(
        List.of("getAge", "getId", "getName", "getOtherProperties"),
        Arrays.stream(employee.getMethods())
            .map(java.lang.reflect.Method::getName)
            .filter(name -> name.startsWith("get") && !name.equals("getClass"))
            .filter(name -> !name.equals("getUnfitValues"))
            .sorted()
            .toList());
  }

  @Test
  void stylesCanDiffer() throws Exception {
    Module people =
        module(
            options("people", Style.RECORDS).withSharedInterfaces(true),
            "person.json",
            PERSON,
            "address.json",
            ADDRESS);
    Module staff =
        using(people, Options.of("staff"), "employee.json", EMPLOYEE, "order.json", ORDER);
    assertEquals(0, staff.type("EmployeeSchema$Employee").getInterfaces().length);
    Object order =
        Binder.create()
            .read(
                Json.parse("{\"customer\":{\"name\":\"Ada\"}}"),
                staff.type("OrderSchema$Order"));
    assertTrue(get(order, "customer") instanceof Record);
  }

  @Test
  void interfacesForAllLeaveTheRestAsItIs() {
    String nested =
        """
        {"type":"object","properties":{"in":{"type":"object","properties":{"a":{}}},
           "kind":{"enum":["x","y"]}},
         "$defs":{"part":{"type":"object","properties":{"b":{}},
           "$defs":{"deep":{"type":"object","properties":{"c":{}}}}},"text":{"type":"string"}}}""";
    for (Style style : Style.values()) {
      Module plain = module(options("p", style), "thing.json", nested);
      Module open = module(options("p", style).withSharedInterfaces(true), "thing.json", nested);
      List<String> added = new ArrayList<>();
      open.classes.all("p").forEach(type -> added.add(type.getName()));
      plain.classes.all("p").forEach(type -> added.remove(type.getName()));
      assertEquals(
          List.of(
              "p.ThingSchema$DeepLike", "p.ThingSchema$PartLike", "p.ThingSchema$ThingLike"),
          added);
    }
  }

  @ParameterizedTest
  @EnumSource(Style.class)
  void unionsTakeClassesFromElsewhere(Style style) throws Exception {
    Module shapes =
        module(
            options("shapes", style),
            "circle.json",
            "{\"type\":\"object\",\"required\":[\"r\"],\"properties\":{\"r\":{\"type\":\"number\"}}}");
    // Even if the package is the same.
    Module drawing =
        using(
            shapes,
            options("drawing", style),
            "shape.json",
            """
            {"oneOf":[{"$ref":"circle.json"},{"type":"object","title":"Square","required":["a"],
              "properties":{"a":{"type":"number"}}}]}""");
    Class<?> shape = drawing.type("ShapeSchema$Shape");
    Object round = Binder.create().read(Json.parse("{\"r\":1.50}"), shape);
    assertEquals(shapes.type("CircleSchema$Circle"), get(round, "value").getClass());
    assertEquals("{\"r\":1.50}", Json.write(Binder.create().write(round)));
    assertEquals(
        drawing.type("ShapeSchema$Shape$Square"),
        Binder.create().read(Json.parse("{\"a\":1}"), shape).getClass());
  }

  @Test
  void eachSetKeepsItsOwnSettings() throws Exception {
    String loose = "{\"properties\":{\"in\":{\"properties\":{\"a\":{\"type\":\"integer\"}}}}}";
    Module strict =
        module(Options.of("strict").withStrictTypes(true).withSharedInterfaces(true),
            "loose.json", "{\"type\":\"object\"," + loose.substring(1));
    assertTrue(strict.type("Schemas").getAnnotation(Catalog.class).strictTypes());
    Module usual =
        using(
            strict,
            Options.of("usual"),
            "more.json",
            "{\"type\":\"object\",\"properties\":{\"b\":{\"$ref\":\"loose.json\"},\"c\":"
                + loose
                + ",\"d\":{\"$ref\":\"loose.json#/properties/in\"}}}");
    Class<?> more = usual.type("MoreSchema$More");
    assertEquals(strict.type("LooseSchema$Loose"), more.getMethod("getB").getReturnType());
    assertEquals(usual.type("MoreSchema$More$C"), more.getMethod("getC").getReturnType());
    assertEquals(Object.class, more.getMethod("getD").getReturnType());
    assertFalse(usual.type("Schemas").getAnnotation(Catalog.class).strictTypes());
  }

  @Test
  void versionsCanDiffer() throws Exception {
    Module old =
        module(
            Options.of("old").withDefaultDraft(com.xiantrimble.schemabindery.annotation.Draft.DRAFT_4),
            "limit.json",
            """
            {"type":"object","properties":{"n":{"type":"integer","maximum":5,
              "exclusiveMaximum":true}}}""");
    Module now =
        using(
            old,
            Options.of("now"),
            "use.json",
            """
            {"properties":{"limit":{"$ref":"limit.json"},"m":{"exclusiveMaximum":5}}}""");
    Object value =
        Binder.create()
            .read(Json.parse("{\"limit\":{\"n\":5},\"m\":5}"), now.type("UseSchema$Use"));
    assertEquals(List.of("/limit/n", "/m"), broken(value));
    Object fraction =
        Binder.create().read(Json.parse("{\"limit\":{\"n\":1.0}}"), now.type("UseSchema$Use"));
    assertEquals(List.of("/limit/n"), broken(fraction));
  }

  @Test
  void aMetaSchemaCanBeElsewhere() {
    Module meta =
        module(
            Options.of("meta"),
            "meta.json",
            """
            {"$schema":"https://json-schema.org/draft/2020-12/schema","$id":"https://e.com/meta",
             "$vocabulary":{"https://json-schema.org/draft/2020-12/vocab/core":true,
               "https://json-schema.org/draft/2020-12/vocab/applicator":true}}""");
    Module use =
        using(
            meta,
            Options.of("use"),
            "thing.json",
            """
            {"$schema":"https://e.com/meta","properties":{"a":{"minimum":5}}}""");
    Object thing = Binder.create().read(Json.parse("{\"a\":1}"), use.type("ThingSchema$Thing"));
    assertEquals(List.of(), broken(thing));
  }

  @Test
  void dynamicReferencesFollowTheRealPath() throws Exception {
    String tree =
        """
        {"$id":"https://e.com/tree","$dynamicAnchor":"node","type":"object","properties":{
          "data":{"type":"string"},
          "children":{"type":"array","items":{"$dynamicRef":"#node"}}}}""";
    String strictTree =
        """
        {"$id":"https://e.com/strict","$dynamicAnchor":"node","$ref":"tree",
         "unevaluatedProperties":false}""";
    Module trees =
        module(Options.of("trees").withSharedInterfaces(true), "tree.json", tree);
    Module strict = using(trees, Options.of("strict"), "strict-tree.json", strictTree);
    Module together =
        module(Options.of("all"), "tree.json", tree, "strict-tree.json", strictTree);
    String json = "{\"children\":[{\"data\":\"a\",\"more\":1}]}";
    Object closed =
        Binder.create().read(Json.parse(json), strict.type("StrictTreeSchema$StrictTree"));
    assertTrue(broken(closed).contains("/children/0/more"));
    assertEquals(
        broken(
            Binder.create()
                .read(Json.parse(json), together.type("StrictTreeSchema$StrictTree"))),
        broken(closed));
    Object open = Binder.create().read(Json.parse(json), trees.type("TreeSchema$Tree"));
    assertEquals(List.of(), broken(open));
    // Its children can be of either kind, so it has another getter than the interface asks for.
    assertEquals(0, strict.type("StrictTreeSchema$StrictTree").getInterfaces().length);
  }

  @Test
  void theOrderOfWhatIsUsedOnlyShowsInTheCatalog() {
    Module people =
        module(Options.of("people"), "person.json", PERSON, "address.json", ADDRESS);
    Module shops =
        new Module(Options.of("shops"), people.classes, List.of(), "shop.json", "{\"type\":\"object\"}");
    String order =
        "{\"properties\":{\"a\":{\"$ref\":\"person.json\"},\"b\":{\"$ref\":\"shop.json\"}}}";
    Module one =
        new Module(
            Options.of("o"), shops.classes, List.of(people, shops), "order.json", order);
    Module two =
        new Module(
            Options.of("o"), shops.classes, List.of(shops, people, shops), "order.json", order);
    assertEquals(one.source("OrderSchema"), two.source("OrderSchema"));
    assertTrue(two.source("Schemas").contains("people.Schemas.class"), two.source("Schemas"));
  }

  @Test
  void saysWhatIsWrong() {
    Module people =
        module(
            Options.of("people.all"),
            "person.json",
            "{\"type\":\"object\",\"x\":{\"lost\":{\"type\":\"object\",\"properties\":{\"a\":{}}}}}",
            "sub/order.json",
            "{}");
    assertEquals(
        "person.json#/x/lost has no class of the kind it needs in people.all. A schema gets one"
            + " there if it is a whole document, if it is under $defs or definitions, or if another"
            + " schema there refers to it",
        message(
            () ->
                using(
                    people,
                    Options.of("orders"),
                    "order.json",
                    "{\"properties\":{\"a\":{\"$ref\":\"person.json#/x/lost\"}}}")));
    assertEquals(
        "The classes to use are in the package people.all too. Each set needs a package of its own",
        message(() -> using(people, Options.of("people.all"), "order.json", "{}")));
    assertEquals(
        "all/sub/order.json gives a class people.all.sub.OrderSchema, and the classes to use have one"
            + " of the same name",
        message(() -> using(people, Options.of("people"), "all/sub/order.json", "{}")));
    assertTrue(
        message(
                () ->
                    using(
                        people,
                        Options.of("orders"),
                        "order.json",
                        "{\"properties\":{\"a\":{\"$ref\":\"nobody.json\"}}}"))
            .contains("leads to nobody.json, which isn't one of the documents"));
  }

  @Test
  void conflictsAreAboutTheSetsOwnSchemas() {
    Module odd =
        module(
            Options.of("odd"),
            "odd.json",
            "{\"type\":\"object\",\"properties\":{\"n\":{\"minimum\":5,\"maximum\":1,\"type\":\"integer\"}}}");
    Generator generator =
        new Generator(Options.of("more"))
            .use(odd.type("Schemas"))
            .add("more.json", "{\"properties\":{\"a\":{\"$ref\":\"odd.json\"}}}");
    assertEquals(List.of(), generator.conflicts());
    assertNotNull(generator.drafts().get("more.json"));
    assertEquals(1, generator.drafts().size());
  }
}
