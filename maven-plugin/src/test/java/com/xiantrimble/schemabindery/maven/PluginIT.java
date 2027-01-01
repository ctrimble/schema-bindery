package com.xiantrimble.schemabindery.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Builds real projects with the plugin. */
class PluginIT {
  private static final String OUT = "target/generated-sources/schema-bindery";
  private static final String ORDER =
      """
      {
        "type": "object",
        "required": ["id"],
        "properties": {
          "id": {"type": "string", "description": "Such as Bücher-7"},
          "customer": {"$ref": "parts/customer.json"},
          "quantity": {"type": "integer", "minimum": 1}
        }
      }
      """;
  private static final String CUSTOMER =
      """
      {"type": "object", "properties": {"name": {"type": "string"}}}
      """;
  private static final String CLASHING =
      """
      {"type": "object", "properties": {"size": {"type": "integer", "minimum": 10, "maximum": 5}}}
      """;
  private static final String GENERATE =
      """
      <executions><execution><goals><goal>generate</goal></goals></execution></executions>
      <configuration><packageName>com.example.shop</packageName>%s</configuration>
      """;

  @TempDir Path folder;
  Project project;

  @BeforeEach
  void create() {
    project = new Project(folder);
  }

  private Project shop(String configuration) throws Exception {
    return project
        .pom(GENERATE.formatted(configuration))
        .write("src/main/json-schema/order.schema.json", ORDER)
        .write("src/main/json-schema/parts/customer.json", CUSTOMER);
  }

  @Test
  void aProjectUsesItsClasses() throws Exception {
    shop("")
        .write(
            "src/main/java/com/example/App.java",
            """
            package com.example;

            import com.example.shop.OrderSchema.Order;
            import com.example.shop.Schemas;
            import com.xiantrimble.schemabindery.jackson3.SchemaModule;
            import com.xiantrimble.schemabindery.runtime.Binder;
            import com.xiantrimble.schemabindery.runtime.Json;
            import com.xiantrimble.schemabindery.runtime.SchemaCatalog;
            import tools.jackson.databind.json.JsonMapper;

            public class App {
              public static void main(String[] args) {
                JsonMapper mapper = JsonMapper.builder().addModule(new SchemaModule()).build();
                Order order =
                    mapper.readValue(
                        "{\\"id\\":\\"a-1\\",\\"customer\\":{\\"name\\":\\"Ada\\"},\\"quantity\\":0}",
                        Order.class);
                System.out.println("Customer: " + order.getCustomer().getName());
                System.out.println("Broken: " + Binder.create().validate(order));
                System.out.println(
                    "Schema: " + Json.write(SchemaCatalog.of(Schemas.class).schema(Order.class)));
              }
            }
            """);
    String said = project.build("compile", "exec:java", "-Dexec.mainClass=com.example.App");
    assertTrue(said.contains("Customer: Ada"), said);
    assertTrue(said.contains("Broken: [/quantity"), said);
    assertTrue(said.contains("\"$ref\":\"parts/customer.json\""), said);
    assertEquals(
        List.of(
            "com/example/shop/OrderSchema.java",
            "com/example/shop/Schemas.java",
            "com/example/shop/parts/CustomerSchema.java"),
        project.files(OUT));
    assertTrue(project.read(OUT + "/com/example/shop/OrderSchema.java").contains("Bücher-7"));
  }

  @Test
  void aProjectWithGsonNeedsNoJackson() throws Exception {
    shop("<jackson>false</jackson>");
    String pom = project.read("pom.xml");
    project
        .write(
            "pom.xml",
            pom.replace("schema-bindery-jackson3", "schema-bindery-gson")
                .replaceFirst(
                    "(?s)<dependency>\\s*<groupId>tools.jackson.core.*?</dependency>", ""))
        .write(
            "src/main/java/com/example/App.java",
            """
            package com.example;

            import com.example.shop.OrderSchema.Order;
            import com.google.gson.Gson;
            import com.google.gson.GsonBuilder;
            import com.xiantrimble.schemabindery.gson.SchemaAdapterFactory;

            public class App {
              public static void main(String[] args) {
                Gson gson =
                    new GsonBuilder()
                        .registerTypeAdapterFactory(new SchemaAdapterFactory())
                        .create();
                Order order = gson.fromJson("{\\"id\\":\\"a-1\\",\\"more\\":1.50}", Order.class);
                System.out.println("Again: " + gson.toJson(order));
              }
            }
            """);
    assertFalse(project.read("pom.xml").contains("tools.jackson"));
    String said = project.build("compile", "exec:java", "-Dexec.mainClass=com.example.App");
    assertTrue(said.contains("Again: {\"id\":\"a-1\",\"more\":1.50}"), said);
  }

  @Test
  void aProjectWithJsonbNeedsNoJackson() throws Exception {
    shop("<jackson>false</jackson><jsonb>true</jsonb>");
    String pom = project.read("pom.xml");
    project
        .write(
            "pom.xml",
            pom.replace("schema-bindery-jackson3", "schema-bindery-jsonb")
                .replaceFirst(
                    "(?s)<dependency>\\s*<groupId>tools.jackson.core.*?</dependency>",
                    """
                    <dependency>
                      <groupId>org.eclipse</groupId>
                      <artifactId>yasson</artifactId>
                      <version>%s</version>
                      <scope>runtime</scope>
                    </dependency>"""
                        .formatted(System.getProperty("it.yasson"))))
        .write(
            "src/main/java/com/example/App.java",
            """
            package com.example;

            import com.example.shop.OrderSchema.Order;
            import com.xiantrimble.schemabindery.jsonb.SchemaDeserializer;
            import com.xiantrimble.schemabindery.jsonb.SchemaSerializer;
            import jakarta.json.bind.Jsonb;
            import jakarta.json.bind.JsonbBuilder;
            import jakarta.json.bind.JsonbConfig;

            public class App {
              public static void main(String[] args) {
                Jsonb jsonb =
                    JsonbBuilder.create(
                        new JsonbConfig()
                            .withDeserializers(new SchemaDeserializer())
                            .withSerializers(new SchemaSerializer()));
                Order order = jsonb.fromJson("{\\"id\\":\\"a-1\\",\\"more\\":1.50}", Order.class);
                System.out.println("Again: " + jsonb.toJson(order));
              }
            }
            """);
    assertFalse(project.read("pom.xml").contains("tools.jackson"));
    String said = project.build("compile", "exec:java", "-Dexec.mainClass=com.example.App");
    assertTrue(said.contains("Again: {\"id\":\"a-1\",\"more\":1.50}"), said);
  }

  @Test
  void runsAgainOnlyForChanges() throws Exception {
    String order = OUT + "/com/example/shop/OrderSchema.java";
    String customer = OUT + "/com/example/shop/parts/CustomerSchema.java";
    shop("");
    assertTrue(project.build("compile").contains("Generated 3 files from 2 schemas"));
    var orderTime = project.time(order);
    var customerTime = project.time(customer);
    var compiled = project.time("target/classes/com/example/shop/OrderSchema.class");

    String second = project.build("compile");
    assertTrue(second.contains("Nothing changed, so the 3 files stay as they are"), second);
    assertEquals(orderTime, project.time(order));
    assertEquals(compiled, project.time("target/classes/com/example/shop/OrderSchema.class"));

    project.write(
        "src/main/json-schema/order.schema.json", ORDER.replace("quantity", "amount"));
    String third = project.build("compile");
    assertTrue(third.contains("Generated 3 files from 2 schemas"), third);
    assertTrue(project.read(order).contains("getAmount"));
    assertEquals(customerTime, project.time(customer));

    String fourth = project.build("compile", "-DschemaBindery.style=records");
    assertTrue(fourth.contains("Generated 3 files from 2 schemas"), fourth);
    assertTrue(project.read(order).contains("record Order("));

    project.write(order, "// Generated from JSON Schema. Changes are lost on the next run.\n");
    project.build("compile");
    assertTrue(project.read(order).contains("class Order "));
  }

  @Test
  void removesWhatADeletedSchemaLeft() throws Exception {
    shop("")
        .write("src/main/json-schema/old/gift.json", CUSTOMER)
        .write("src/main/json-schema/old/toy.json", CUSTOMER);
    project.build("compile");
    assertTrue(Files.exists(project.path("target/classes/com/example/shop/old/GiftSchema.class")));
    String mine = OUT + "/com/example/shop/old/Mine.java";
    project.write(mine, "package com.example.shop.old;\n\nclass Mine {}\n");

    project.delete("src/main/json-schema/old/gift.json");
    String said = project.build("compile");
    assertTrue(said.contains("removed 1"), said);
    assertEquals(
        List.of(
            "com/example/shop/OrderSchema.java",
            "com/example/shop/Schemas.java",
            "com/example/shop/old/Mine.java",
            "com/example/shop/old/ToySchema.java",
            "com/example/shop/parts/CustomerSchema.java"),
        project.files(OUT));
    assertFalse(Files.exists(project.path("target/classes/com/example/shop/old/GiftSchema.class")));
    assertTrue(Files.exists(project.path("target/classes/com/example/shop/old/ToySchema.class")));

    project.delete("src/main/json-schema/old/toy.json");
    project.delete(mine);
    project.build("compile");
    assertTrue(Files.exists(project.path(OUT + "/com/example/shop/parts")));
    assertFalse(Files.exists(project.path(OUT + "/com/example/shop/old")));
  }

  @Test
  void aBrokenSchemaFailsTheBuildByName() throws Exception {
    shop("").write("src/main/json-schema/parts/customer.json", "{\n  \"type\": object\n}\n");
    String said = project.fail("compile");
    assertTrue(
        said.contains("from src/main/json-schema: parts/customer.json: ")
            && said.contains("(line 2, column 11)"),
        said);

    project.write("src/main/json-schema/parts/customer.json", CUSTOMER);
    project.write(
        "src/main/json-schema/order.schema.json", ORDER.replace("customer.json", "x.json"));
    said = project.fail("compile");
    assertTrue(
        said.contains("order.schema.json#/properties/customer")
            && said.contains("parts/x.json"),
        said);
  }

  @Test
  void conflictsAreWarningsOrErrors() throws Exception {
    shop("").write("src/main/json-schema/box.json", CLASHING);
    String warning = "[WARNING] box.json#/properties/size: this property can never be there";
    assertTrue(project.build("compile").contains(warning));
    assertTrue(project.build("compile").contains(warning), "still there when nothing changed");

    shop("<failOnConflict>true</failOnConflict>");
    String said = project.fail("compile");
    assertTrue(said.contains(warning.replace("WARNING", "ERROR")), said);
    assertTrue(said.contains("src/main/json-schema have rules that can't all hold"), said);
  }

  @Test
  void offersEverySetting() throws Exception {
    shop(
        """
        <schemas>src/schemas</schemas>
        <output>src/generated</output>
        <draft>7</draft>
        <jackson>false</jackson>
        <validation>true</validation>
        <style>records</style>
        <strictTypes>true</strictTypes>
        """);
    project.write(
        "src/schemas/thing.json",
        "{\"type\":\"object\",\"properties\":{\"a\":{\"properties\":{\"b\":{}}}}}");
    project.build("generate-sources");
    assertEquals(
        List.of("com/example/shop/Schemas.java", "com/example/shop/ThingSchema.java"),
        project.files("src/generated"));
    String thing = project.read("src/generated/com/example/shop/ThingSchema.java");
    assertTrue(thing.contains("DRAFT_7"), thing);
    assertTrue(thing.contains("record Thing("), thing);
    assertTrue(thing.contains("@MatchesSchema"), thing);
    assertTrue(thing.contains("Object a"), thing);
    assertFalse(thing.contains("fasterxml"), thing);
  }

  @Test
  void settingsThatMakeNoSenseFail() throws Exception {
    shop("<draft>5</draft>");
    assertTrue(
        project
            .fail("generate-sources")
            .contains("There is no version 5. Use 4, 6, 7, 2019-09 or 2020-12"));
    assertTrue(project.build("generate-sources", "-DschemaBindery.skip").contains("Skipped"));

    shop("<packageName>com.example.new</packageName>");
    assertTrue(
        project
            .fail("generate-sources")
            .contains("\"com.example.new\" can't be the name of a package"));

    shop("<schemas>src/main/schmeas</schemas>");
    assertTrue(
        project
            .build("generate-sources")
            .contains("[WARNING] There is no folder src/main/schmeas"));
  }

  @Test
  void executionsAndTestsHavePackagesOfTheirOwn() throws Exception {
    String two =
        """
        <executions>
          <execution>
            <id>shop</id>
            <goals><goal>generate</goal></goals>
            <configuration><packageName>com.example.shop</packageName></configuration>
          </execution>
          <execution>
            <id>events</id>
            <goals><goal>generate</goal></goals>
            <configuration>
              <packageName>com.example.events</packageName>
              <schemas>src/main/events</schemas>
              <style>records</style>
            </configuration>
          </execution>
          <execution>
            <id>tests</id>
            <goals><goal>generate-test</goal></goals>
            <configuration><packageName>com.example.samples</packageName></configuration>
          </execution>
        </executions>
        """;
    shop("");
    project
        .pom(two)
        .write("src/main/events/paid.json", CUSTOMER)
        .write("src/test/json-schema/sample.json", CUSTOMER)
        .write(
            "src/test/java/com/example/UseTest.java",
            """
            package com.example;

            class UseTest {
              com.example.shop.OrderSchema.Order order;
              com.example.events.PaidSchema.Paid paid;
              com.example.samples.SampleSchema.Sample sample;
            }
            """);
    project.build("test-compile");
    assertTrue(Files.exists(project.path("target/classes/com/example/events/PaidSchema.class")));
    assertEquals(
        List.of("com/example/samples/SampleSchema.java", "com/example/samples/Schemas.java"),
        project.files("target/generated-test-sources/schema-bindery"));
    assertFalse(Files.exists(project.path("target/classes/com/example/samples")));
    String again = project.build("test-compile");
    assertEquals(3, again.split("Nothing changed, so").length - 1, again);

    project.pom(two.replace("com.example.events", "com.example.shop"));
    String said = project.fail("compile");
    assertTrue(said.contains("com/example/shop/Schemas.java also comes from generate@shop"), said);

    project
        .pom(two.replaceAll("(?s)<execution>\\s*<id>events.*?</execution>", ""))
        .write("src/test/java/com/example/UseTest.java", "class UseTest {}");
    project.build("test-compile");
    assertEquals(
        List.of(
            "com/example/shop/OrderSchema.java",
            "com/example/shop/Schemas.java",
            "com/example/shop/parts/CustomerSchema.java"),
        project.files(OUT));
    assertEquals(List.of(), project.files("target/classes/com/example/events"));
  }

  @Test
  void modulesBuildSideBySide() throws Exception {
    project.write(
        "pom.xml",
        """
        <project xmlns="http://maven.apache.org/POM/4.0.0">
          <modelVersion>4.0.0</modelVersion>
          <groupId>com.example</groupId>
          <artifactId>all</artifactId>
          <version>1</version>
          <packaging>pom</packaging>
          <modules>
            <module>a</module><module>b</module><module>c</module><module>d</module>
          </modules>
        </project>
        """);
    for (String module : List.of("a", "b", "c", "d")) {
      project.pom(module + "/", module, "", GENERATE.formatted("").replace("shop", module));
      for (int i = 0; i < 20; i++) {
        project.write(module + "/src/main/json-schema/s" + i + "/order.json", CUSTOMER);
      }
    }
    String said = project.build("compile", "-T4");
    assertFalse(said.contains("not marked as thread-safe"), said);
    for (String module : List.of("a", "b", "c", "d")) {
      assertEquals(21, project.files(module + "/" + OUT).size());
      assertTrue(
          Files.exists(
              project.path(module + "/target/classes/com/example/" + module + "/Schemas.class")));
    }
  }

  /** Two modules: the schemas of the second refer to those of the first. */
  private void linked(String people, String orders) throws Exception {
    project.write(
        "pom.xml",
        """
        <project xmlns="http://maven.apache.org/POM/4.0.0">
          <modelVersion>4.0.0</modelVersion>
          <groupId>com.example.linked</groupId>
          <artifactId>all</artifactId>
          <version>1</version>
          <packaging>pom</packaging>
          <modules><module>orders</module><module>people</module></modules>
        </project>
        """);
    project.pom("people/", "people", "", GENERATE.formatted(people).replace("shop", "people"));
    project.pom("orders/", "orders", "", GENERATE.formatted(orders).replace("shop", "orders"));
    project.write(
        "orders/pom.xml",
        project
            .read("orders/pom.xml")
            .replaceFirst(
                "<dependencies>",
                """
                <dependencies>
                  <dependency>
                    <groupId>com.example.linked</groupId>
                    <artifactId>people</artifactId>
                    <version>1</version>
                  </dependency>
                """));
    for (String pom : List.of("people/pom.xml", "orders/pom.xml")) {
      project.write(
          pom,
          project
              .read(pom)
              .replace("<groupId>com.example</groupId>", "<groupId>com.example.linked</groupId>"));
    }
    project
        .write("people/src/main/json-schema/person.json", CUSTOMER)
        .write(
            "orders/src/main/json-schema/order.json",
            """
            {"type": "object", "properties": {"customer": {"$ref": "person.json"}}}
            """)
        .write(
            "orders/src/main/json-schema/vip.json",
            """
            {"allOf": [{"$ref": "person.json"}], "properties": {"since": {"type": "integer"}}}
            """);
  }

  private static final String USES = "<uses><package>com.example.people</package></uses>";

  @Test
  void aModuleUsesTheClassesOfAnother() throws Exception {
    linked("<sharedInterfaces>true</sharedInterfaces>", USES);
    project.write(
        "orders/src/main/java/com/example/App.java",
        """
        package com.example;

        import com.example.orders.OrderSchema.Order;
        import com.example.orders.VipSchema.Vip;
        import com.example.people.PersonSchema.Person;
        import com.example.people.PersonSchema.PersonLike;
        import com.xiantrimble.schemabindery.jackson3.SchemaModule;
        import tools.jackson.databind.json.JsonMapper;

        public class App {
          public static void main(String[] args) {
            JsonMapper mapper = JsonMapper.builder().addModule(new SchemaModule()).build();
            Order order =
                mapper.readValue("{\\"customer\\":{\\"name\\":\\"Ada\\"}}", Order.class);
            Person customer = order.getCustomer();
            PersonLike vip = mapper.readValue("{\\"name\\":\\"Bo\\",\\"since\\":7}", Vip.class);
            System.out.println("Names: " + customer.getName() + " and " + vip.getName());
            System.out.println("Again: " + mapper.writeValueAsString(order));
          }
        }
        """);
    String said = project.build("compile", "-T2");
    assertTrue(said.contains("Generated 3 files from 2 schemas"), said);
    assertEquals(
        List.of(
            "com/example/orders/OrderSchema.java",
            "com/example/orders/Schemas.java",
            "com/example/orders/VipSchema.java"),
        project.files("orders/" + OUT));

    said = project.build("compile");
    assertEquals(2, said.split("Nothing changed, so").length - 1, said);

    // A change over there reaches what is built on it here.
    project.write(
        "people/src/main/json-schema/person.json",
        CUSTOMER.replace("{\"name\"", "{\"title\": {\"type\": \"string\"}, \"name\""));
    project.build("compile");
    assertTrue(
        project.read("orders/" + OUT + "/com/example/orders/VipSchema.java").contains("getTitle"));

    // Without the other module in the build its jar has to do.
    project.build("install", "-DskipTests", "-pl", "people");
    try {
      said =
          project.build(
              "compile", "exec:java", "-Dexec.mainClass=com.example.App", "-f", "orders/pom.xml");
      assertTrue(said.contains("Names: Ada and Bo"), said);
      assertTrue(said.contains("Again: {\"customer\":{\"name\":\"Ada\"}}"), said);
    } finally {
      project.forget("com/example/linked");
    }
  }

  @Test
  void saysWhatALinkLacks() throws Exception {
    linked("", "");
    String said = project.fail("compile");
    assertTrue(said.contains("leads to person.json, which isn't one of the documents"), said);

    linked("", USES.replace("people", "persons"));
    said = project.fail("compile");
    assertTrue(
        said.contains(
            "There are no generated classes of the package com.example.persons to use. There is no"
                + " class com.example.persons.Schemas"),
        said);

    linked("", USES);
    said = project.fail("generate-sources");
    assertTrue(
        said.contains("run at least the compile phase")
            || said.contains("There is no class com.example.people.Schemas"),
        said);
  }

  @Test
  void schemasOfTestsUseTheProjectsOwnClasses() throws Exception {
    shop("");
    project
        .pom(
            """
            <executions>
              <execution>
                <id>shop</id>
                <goals><goal>generate</goal></goals>
                <configuration><packageName>com.example.shop</packageName></configuration>
              </execution>
              <execution>
                <id>tests</id>
                <goals><goal>generate-test</goal></goals>
                <configuration>
                  <packageName>com.example.samples</packageName>
                  <uses><package>com.example.shop</package></uses>
                </configuration>
              </execution>
            </executions>
            """)
        .write(
            "src/test/json-schema/sample.json",
            """
            {"type": "object", "properties": {"order": {"$ref": "order.schema.json"}}}
            """)
        .write(
            "src/test/java/com/example/Use.java",
            """
            package com.example;

            class Use {
              com.example.shop.OrderSchema.Order order =
                  new com.example.samples.SampleSchema.Sample().getOrder();
            }
            """);
    project.build("test-compile");
  }
}
