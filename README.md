# Schema Bindery

JSON Schema binding for Java.

Free to use under the [Apache License 2.0](LICENSE). [The classes you generate are yours](#license).

Turns JSON Schema documents into Java classes. The classes read and write JSON through Jackson, Gson or
JSON-B, report what breaks the schema's rules, and can give the schemas back.

This is a first version. [docs/DESIGN.md](docs/DESIGN.md) explains the choices and
[docs/KEYWORDS.md](docs/KEYWORDS.md) covers every keyword from draft 4 to 2020-12.
[docs/COMPOUND_RULES.md](docs/COMPOUND_RULES.md) counts how public schemas combine rules and suggests what to change.

## Generate

Needs Java 17 and Maven 3.6.3 or newer. Nothing is in a public repository yet, so build this project once
with `mvn install`. Then a project names the plugin in its `pom.xml` and gets its classes on every build:

```xml
<dependencies>
  <dependency>
    <groupId>com.xiantrimble.schemabindery</groupId>
    <artifactId>schema-bindery-jackson3</artifactId>  <!-- or -jackson2, -gson or -jsonb -->
    <version>0.1.0-SNAPSHOT</version>
  </dependency>
</dependencies>

<build>
  <plugins>
    <plugin>
      <groupId>com.xiantrimble.schemabindery</groupId>
      <artifactId>schema-bindery-maven-plugin</artifactId>
      <version>0.1.0-SNAPSHOT</version>
      <configuration>
        <packageName>com.example.shop</packageName>
      </configuration>
      <executions>
        <execution>
          <goals><goal>generate</goal></goals>
        </execution>
      </executions>
    </plugin>
  </plugins>
</build>
```

It reads every `.json` file under `src/main/json-schema`. The source goes to
`target/generated-sources/schema-bindery` and is compiled with the project's own.

With Gson, add `<jackson>false</jackson>` to the configuration. Gson has no use for Jackson's
annotations, and without Jackson in the project the classes don't compile with them.

With JSON-B, add `<jackson>false</jackson>` and `<jsonb>true</jsonb>`. The project also needs an
implementation of JSON-B 3.0, such as `org.eclipse:yasson`, unless its server brings one.

Each document becomes one file: `order.schema.json` gives `OrderSchema`, with `Order` and a class for
every definition inside it. Types written in place, such as an enum on one property, are inside the
class they belong to.

### Settings

Each goes under `<configuration>`, or on Maven's command line, such as `-DschemaBindery.style=records`.
The generator's own command line has the same ones.

| In the `pom.xml` | Command line | What it does |
|---|---|---|
| `packageName` | `--package` | The package of the classes. It has no default. |
| `schemas` | the last argument | The folder with the schemas. |
| `output` | `--output` | The folder for the source. |
| `draft` | `--draft` | The version of documents that don't name one with `$schema`: `4`, `6`, `7`, `2019-09` or `2020-12`, which is the default. |
| `style` | `--style` | `mutable`, the default, for classes with getters and setters, or `records`. |
| `builders` | `--builders` | `plain` or `staged` adds [builders](#builders), `none` leaves them out. Left out, records have plain ones and mutable classes none. |
| `jackson` | `--no-jackson` | `false` leaves Jackson's own annotations out. |
| `jsonb` | `--jsonb` | `true` has the classes implement `SchemaValue`, by which [JSON-B](#with-json-b) finds the adapter for them. |
| `validation` | `--validation` | `true` adds the constraint for [Jakarta Validation](#with-jakarta-validation). |
| `failOnConflict` | `--fail-on-conflict` | `true` makes conflicts an error. |
| `strictTypes` | `--strict-types` | `true` picks only types that fit every value a schema allows. |
| `uses` | `--uses`, `--classpath` | The packages of classes that [another module](#schemas-of-another-module) has. |
| `sharedInterfaces` | `--shared-interfaces` | `true` gives the class of every document and definition an interface, such as `PersonLike`, that classes in other modules can share. |
| `encoding` | always UTF-8 | The encoding of the source. The default is `project.build.sourceEncoding`. |
| `skip` | | `true` does nothing. |

A conflict is rules that can't all hold, such as a minimum of 10 with a maximum of 5. The warning names
both. You still get the class, though nothing can match it.

### When it runs

It generates again only if a schema, a setting or the plugin has changed, or if someone touched the
files. Files that come out the same aren't written again. When a schema is gone, so is its class. The
plugin removes only files that it wrote.

A schema that can't be read fails the build, with its name and the place:

```
Can't generate classes from src/main/json-schema: order.schema.json: Unexpected text (line 2, column 11)
```

### Several packages, tests and modules

Each execution has a package of its own, and any other setting can differ too. The goal `generate-test` is
for the tests. It reads `src/test/json-schema`, and its classes are only on the tests' classpath.

```xml
<executions>
  <execution>
    <id>shop</id>
    <goals><goal>generate</goal></goals>
    <configuration>
      <packageName>com.example.shop</packageName>
    </configuration>
  </execution>
  <execution>
    <id>events</id>
    <goals><goal>generate</goal></goals>
    <configuration>
      <packageName>com.example.events</packageName>
      <schemas>src/main/events</schemas>
    </configuration>
  </execution>
  <execution>
    <id>samples</id>
    <goals><goal>generate-test</goal></goals>
    <configuration>
      <packageName>com.example.samples</packageName>
    </configuration>
  </execution>
</executions>
```

The plugin can stand in a parent `pom.xml`, under `pluginManagement` if each module has a package of its
own. Modules without the folder get no classes, and modules can build in parallel with `-T`.

### Schemas of another module

The schemas of one module can refer to those of another, and get the classes that are there. Say you have
`person.json` in a module `people`, and this `order.json` in a module `orders`:

```json
{
  "type": "object",
  "properties": {
    "customer": {"$ref": "person.json"}
  }
}
```

`orders` needs `people` as a dependency, and the package of its classes:

```xml
<dependency>
  <groupId>com.example</groupId>
  <artifactId>people</artifactId>
  <version>1.0</version>
</dependency>
```

```xml
<configuration>
  <packageName>com.example.orders</packageName>
  <uses>
    <package>com.example.people</package>
  </uses>
</configuration>
```

`Order.getCustomer()` then returns a `com.example.people.PersonSchema.Person`, and there is no second
`Person`. Reading, checking and getting the schemas back work across the two. `people` can be a module of
the same build or a jar from a repository. It needs nothing but its classes.

- **Addresses**: a `$ref` is the path in the other module's schema folder, or the document's `$id`. If both
  modules have a document at the same address, each one's own schemas mean its own.
- **`allOf`**: a class can build on one from the other module. To have them share an interface too, set
  `<sharedInterfaces>true</sharedInterfaces>` in `people`. Then `Employee` is a `PersonLike`.
- **Settings** can differ. Only a shared interface needs the same `style` on both sides.
- **Phase**: in a build of several modules, run `mvn compile` or a later phase, since the classes of
  `people` have to be there.
- **Tests**: `generate-test` can use the classes of its own module the same way.
- **One direction**: two modules can't refer to each other. Neither can two executions of `generate` in one
  module. Put such schemas in one folder.

### Without Maven

```sh
mvn -q -pl generator exec:java -Dexec.args="--package com.example.shop --output out tests/src/test/resources/shop"
```

## Use

```java
JsonMapper mapper = JsonMapper.builder().addModule(new SchemaModule()).build();   // Jackson 3
ObjectMapper mapper = new ObjectMapper().registerModule(new SchemaModule());      // Jackson 2
Gson gson = new GsonBuilder().registerTypeAdapterFactory(new SchemaAdapterFactory()).create();

Order order = mapper.readValue(json, Order.class);                                // OrderSchema.Order
String text = mapper.writeValueAsString(order);
```

Reading takes what it can. A value that breaks a rule still gives you an object, and the check lists
everything that is wrong with it:

```java
Binder.create().validate(order).forEach(System.out::println);
```

```
/lines has 0 items and needs at least 1 (order.schema.json#/properties/lines/minItems)
```

What a field can't hold, such as a text where a number belongs, is in `order.getUnfitValues()`. Only a
document of the wrong kind, such as a list for a class with properties, stops the reading. An object
that breaks a rule isn't written.

`new SchemaModule(Binder.create().checkOnRead(true))` refuses broken values when reading, and
`checkOnWrite(false)` writes them. `SchemaAdapterFactory` takes the same.

Gson does the same with `gson.fromJson(json, Order.class)` and `gson.toJson(order)`. It always needs the
`SchemaAdapterFactory`: by itself it writes the fields of a class under their Java names. An order's
own nulls are written even where Gson leaves out others.

An application needs the `annotations`, `runtime` and `jackson2`, `jackson3`, `gson` or `jsonb` jars. The
last one brings the others along. It never needs the generator.

### Check while parsing

A validator can sit between the parser and whatever reads from it. Every token goes through as it is,
and a broken rule makes the parser fail. For generated classes it is a setting of the module or adapter,
wherever their objects are in the JSON:

```java
JsonMapper mapper = JsonMapper.builder().addModule(new SchemaModule(OnViolation.FAIL_FAST)).build();
Gson gson = new GsonBuilder()
    .registerTypeAdapterFactory(new SchemaAdapterFactory(OnViolation.FAIL_FAST))
    .create();
Jsonb jsonb = JsonbBuilder.create(
    new JsonbConfig()
        .withDeserializers(new SchemaDeserializer(OnViolation.FAIL_FAST))
        .withSerializers(new SchemaSerializer()));
```

| `OnViolation` | What happens when a rule is broken |
|---|---|
| `FAIL_FAST` | Reading stops at the first rule that is certainly broken. |
| `FAIL_AT_END` | Everything is read, and the last token fails with the full list. |
| `REPORT` | Nothing fails. The list is there to ask for. This is the module's default, where the list comes from `Binder.validate`. |

For anything else, such as a class of your own, a `JsonNode` or a loop over the tokens, put the parser in
between yourself:

```java
try (var parser = new ValidatingParser(mapper.createParser(file), Order.class, OnViolation.FAIL_AT_END)) {
  MyOrder order = mapper.readValue(parser, MyOrder.class);
} catch (StreamReadException e) {
  if (e.getCause() instanceof SchemaViolationException broken) {
    broken.violations().forEach(System.out::println);
  }
}
```

That is Jackson 3. In Jackson 2 the parser's exception is a `JsonParseException`. If it comes up inside a
list or an object, the mapper puts a `JsonMappingException` around it, and the list of broken rules is one
cause further down. Around an object of a generated class it is always the cause itself.

Gson has a `ValidatingReader` for this. It is made from the text, a `java.io.Reader`, and not from another
`JsonReader`, because Gson reaches into the fields of its readers. It fails with a `JsonParseException`:

```java
MyOrder order = gson.fromJson(new ValidatingReader(text, Order.class, OnViolation.FAIL_AT_END), MyOrder.class);
```

For JSON-B, `ValidatingParser` goes around a `JsonParser` of JSON-P. The standard `Jsonb` takes no parser,
but both implementations have a method for it, and a loop over the events works too. It fails with a
`JsonParsingException`, and what reads from it may put an exception of its own around that:

```java
var parser = new ValidatingParser(Json.createParser(text), Order.class, OnViolation.FAIL_AT_END);
MyOrder order = ((YassonJsonb) jsonb).fromJson(parser, MyOrder.class);    // or (JohnzonJsonb)
```

`parser.violations()` has the list at any time. That helps if your class refuses a value before the end
is reached. Another constructor takes a `Validator` and any schema of a `SchemaStore`.

In a file with one value on each line, each is checked. With Jackson the reading can go on after a broken
one. With a lenient reader of Gson's it can after `FAIL_AT_END`, while `FAIL_FAST` leaves the reader in the
middle.

What to know:

- The check doesn't keep the document. With most schemas a long one takes no more memory than a short
  one. [The design](docs/DESIGN.md#checking-while-parsing) lists the rules that have to keep something.
- Objects of generated classes are made while the JSON is parsed too. Only a few values are read as a
  whole first: one with a `oneOf` or `anyOf`, to pick its class, and what has no Java type of its own or
  doesn't fit it. `checkOnRead(true)` still puts the whole document in memory.
  `FAIL_AT_END` gives the same list without that.
- Johnzon reads the whole document before it asks for an object of a generated class. There the setting
  refuses the same values, but saves no parsing and no memory. With a `ValidatingParser` Johnzon stops as
  early as the others.
- A rule about a whole object or array, such as `required` or `oneOf`, is only certain at its end.
- A `null` where the object of a generated class belongs stays a `null` in Java, and isn't refused.
  The validating parsers do check it.
- The same key twice in an object is always refused, also with `REPORT`. Only Johnzon hides it from the
  adapter, but not from a `ValidatingParser`.

### With JSON-B

Generate the classes with `<jsonb>true</jsonb>`, and register the adapter's two halves:

```java
Jsonb jsonb = JsonbBuilder.create(
    new JsonbConfig()
        .withDeserializers(new SchemaDeserializer())
        .withSerializers(new SchemaSerializer()));

Order order = jsonb.fromJson(json, Order.class);
String text = jsonb.toJson(order);
```

It needs both, the setting and the adapter. Without one of them there is no error, but JSON-B goes by the
class's own getters, and writes wrong names and members that aren't in the schema. Each half takes a `Binder` too.

It is tested with Yasson 3.0 and Apache Johnzon 2.2. They don't ask an adapter for everything:

- **An enum as the whole document**: `jsonb.fromJson("\"new\"", Status.class)` doesn't work in either. They
  look for a Java constant with that name. `Status.of("new")` does it.
- **Johnzon** only asks for JSON objects. An enum, a tuple or another class that isn't an object in JSON
  works inside generated classes, but not as a member of your own. Johnzon even writes such an enum by
  its Java name without an error. It also keeps the last of two equal keys, where the others refuse both.

### Builders

With `<builders>plain</builders>`, mutable classes and records alike have a `builder()` and a
`toBuilder()`:

```java
Order order = Order.builder().id("ABC-1").lines(List.of(line)).build();
Order next = order.toBuilder().id("ABC-2").build();
```

With `staged`, the same code compiles, but `builder()` asks for the required properties first, in the
order of the schema. Only then can it take the others and build:

```java
Order.builder().id("ABC-1").build();   // doesn't compile: NeedsLines has no build()
```

So a property that becomes required later shows up in every place that has to set it. Moving required
properties around in the schema changes the order of the calls. `toBuilder()` has everything already, so
it takes any property in any order.

A builder starts with the values that a `const` fixes and doesn't ask for those. It doesn't check any
rules: `validate` and writing do.

### With Jakarta Validation

`<validation>true</validation>` puts one constraint, `@MatchesSchema`, on the generated classes. Add
`schema-bindery-validation` to the application's dependencies, and its own validator reports the same problems, each with the path of the Java
property:

```java
for (ConstraintViolation<Order> violation : validator.validate(order)) {
  System.out.println(violation.getPropertyPath() + " " + violation.getMessage());
}
```

```
lines[1].quantity must be more than or equal to 1
customer.name has no "name"
```

It is tested with Hibernate Validator 9.2 and Apache BVal 3.1. With Hibernate Validator, each violation
also carries the place of the rule in the schema:

```java
violation.unwrap(HibernateConstraintViolation.class).getDynamicPayload(Violation.class).rule();
```

## Get the schemas back

```java
SchemaCatalog schemas = SchemaCatalog.of(Schemas.class);     // Schemas is generated too
String text = Json.writePretty(schemas.schema(Order.class));
```

Single keywords are ordinary annotations:

```java
Order.class.getDeclaredField("id").getAnnotation(Pattern.class).value();
```

## Modules

| Module | What it is |
|---|---|
| `annotations` | One annotation per keyword, and those that line members up with JSON. |
| `runtime` | Recreates schemas, checks values, binds them. No dependencies outside this project. |
| `jackson2`, `jackson3` | A `SchemaModule` and a `ValidatingParser` each. |
| `gson` | A `SchemaAdapterFactory` and a `ValidatingReader`. |
| `jsonb` | A `SchemaDeserializer`, a `SchemaSerializer` and a `ValidatingParser`. |
| `validation` | `@MatchesSchema`, a constraint for Jakarta Validation. Only needed with the `validation` setting. |
| `generator` | The generator and its command line. |
| `maven-plugin` | Runs the generator in a Maven build. |
| `tests` | The whole trip, including the official JSON Schema Test Suite. |

## License

Schema Bindery is under the [Apache License 2.0](LICENSE). You can use, change and share it, also in
commercial and closed software, as long as you keep the license and the [notices](NOTICE) with it.

The license doesn't reach the classes you generate. They come from your schemas, and Schema Bindery's
authors claim no rights in them, including the parts that are the same in every class. Use them under
any terms you like, without a notice. The jars they need at run time stay under the Apache License.

### Files from others

| Where | What | License |
|---|---|---|
| `runtime/src/main/resources/`…`/metaschemas` | The meta-schemas of json-schema.org | BSD 3-clause or AFL 3.0 |
| `tests/src/test/resources/suite` | The JSON Schema Test Suite. It isn't in any jar. | MIT |

Each folder has its license beside the files.
