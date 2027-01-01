# Design

JSON Schema documents in, Java classes out. The classes read and write JSON
through the framework the application already uses, and they carry enough
annotations that the schemas can be recreated from the compiled classes.

The rule-by-rule table is in [KEYWORDS.md](KEYWORDS.md).

## 1. What the project adds

| | jsonschema2pojo 1.3.4 | Micronaut JSON Schema 2.5 | This project |
|---|---|---|---|
| Aim | stable, widely used, many options | part of the Micronaut framework | every rule, and the way back |
| `oneOf` / `anyOf` / `allOf` | not read | `oneOf` at the top level, simple `anyOf` and `allOf`, otherwise `Object` | sealed types or merged classes, checked |
| `not`, `if`/`then`/`else` | not read | not supported | checked, and used to narrow types |
| `patternProperties`, tuples, `dependencies` | not read | not supported | typed where Java can, always checked |
| Versions | not read from `$schema` | 2020-12 | 4, 6, 7, 2019-09, 2020-12, mixed in one set |
| Schema recreated from the classes | no | no | yes |

The jsonschema2pojo column comes from its 1.3.4 source: none of the keywords in "not read" appear in
its core module. Its `javaType` and `javaName` extensions can be added here without a design change.
The Micronaut column comes from its guide. Both were read on 2026-12-29. Tools that go the other
way, such as victools' jsonschema-generator, make a *new* schema from Java types. They can't return
the one you started with.

## 2. Frameworks

| Framework | Current stable | Usages listed on mvnrepository.com | Plan |
|---|---|---|---|
| Jackson 2 | 2.23.1 | 45,545 | first version |
| Jackson 3 | 3.3.1 | 4,513 | first version, same generated classes as Jackson 2 |
| Gson | 2.15.0 | 36,363 | same classes, without Jackson's annotations |
| JSON-B (Yasson, Johnzon) | API 3.0, Yasson 3.0.4, Johnzon 2.2.0 | not in the list I read | same classes, marked with an interface |
| Fastjson2 | 2.0.67 | 1,447 | later, if wanted |
| Moshi | 1.15.2 (Dec 2024) | not in the list I read | later, if wanted |

Jackson 2 and 3 share the `com.fasterxml.jackson.annotation` annotations, so
one set of generated classes serves both.

## 3. Modules

```
annotations   the annotations on the generated classes          no dependencies
runtime       recreate, check and bind                          annotations
jackson2      Jackson 2 module                                  runtime + Jackson 2
jackson3      Jackson 3 module                                  runtime + Jackson 3
gson          Gson adapter factory                              runtime + Gson
jsonb         JSON-B serializer and deserializer                runtime + JSON-B's API
validation    a constraint for Jakarta Validation               runtime + its API
generator     reads schemas, writes Java source, command line   runtime + JavaPoet
maven-plugin  runs the generator in a Maven build               generator + Maven's own
```

An application needs `annotations`, `runtime` and one adapter. The generator is
a build-time tool and never reaches the application's classpath, not even through the plugin. The runtime and
the generated code need Java 17 (sealed interfaces, and what Jackson 3 needs).

The command line and the plugin run the same class, `SchemaFolder`, and take their settings from one
list, `Setting`. A setting added there appears on the command line by itself, and the plugin doesn't
compile until it has it too.

The plugin keeps a record of each execution in `target/schema-bindery`: a hash of the schemas, the
settings and the generator, and the files it wrote with their hashes. The same hashes mean there is
nothing to do. The record also says which files to remove when a schema, or a whole execution, is gone.
Only files that are in a record and start with the generator's comment are ever removed.

The hard binding logic is written once, in `runtime`. To read, it goes by tokens:
an adapter puts a small `TokenReader` around the framework's parser, as the one for
Jackson 3 does. The adapters for Jackson 2, Gson and JSON-B still turn the JSON into
plain Java values first (`Map`, `List`, `String`, `BigDecimal`, `Boolean`, `null`),
and the binder gets the tokens of those. It writes to such values, which each
adapter passes on. That is what keeps four frameworks behaving the same.

The generated classes also carry Jackson's own annotations for everything
it can express (`@JsonProperty`, `@JsonAnySetter`, `@JsonValue`, ...). So simple
classes still work without the adapter. Without it no rules are checked, what doesn't fit isn't kept and an
explicit `null` is left out, and a class that needs it, such as a tuple, fails
with a message that says so.

Gson has no such annotations. It goes by the fields, so without the adapter it writes them under their
Java names, with those that only the binder needs, and says nothing. That is why a project with Gson
always needs `SchemaAdapterFactory`.

JSON-B has nothing like Gson's factory: an adapter is for one type and what implements it. So the setting
`jsonb` has every generated type implement `SchemaValue`, an empty interface in `runtime`, and one
serializer and one deserializer are registered for that. Every type names the interface itself, also where
it has it from a union, because Yasson and Johnzon don't look at the interfaces above those. The setting
is off by default, so the classes for other frameworks don't change.

JSON-B's own way, `@JsonbTypeSerializer` on each class, was tried first and doesn't hold. Yasson 3.0.4
ignores it for a value it only knows as an `Object`, such as an item of a list given to `toJson`, and then
writes that class by its getters for as long as the `Jsonb` lives. Johnzon 2.2.0 ignores it for what isn't
an object. It would also leave no way to pass a `Binder`.

What the two don't ask an adapter for stays out of reach: an enum as the whole document in both, and in
Johnzon everything that isn't an object, and whether a key was there twice.

## 4. Where the metadata lives

Every keyword has a home, chosen by one rule:

1. **A schema that became a class or a property** has its keywords as
   annotations there.
2. **A schema that became a class of its own but sits inside another keyword**
   is a class reference: `@Items(@Sub(LinesItem.class))`.
3. **A schema with no Java counterpart** (a `not`, an `if`, the string inside a
   list) is JSON text in its keyword's annotation:
   `@Items(@Sub(json = "{\"minLength\":1,\"type\":\"string\"}"))`.
4. **Anything else**, such as an unknown keyword or a value the keyword doesn't
   allow, is `@Keyword(name = "x-column", json = "\"customer_id\"")`. This one
   can hold any JSON, so there is always a place.

```java
@SchemaDocument(uri = "order.schema.json", draft = Draft.DRAFT_2020_12, root = Order.class,
    catalog = Schemas.class)
public final class OrderSchema {

  @JsonSchema
  @Type("object")
  @Required({"id", "lines"})
  public static class Order {
    @Property("id") @JsonProperty("id")
    @Type("string") @Pattern("^[A-Z]{3}-[0-9]+$")
    private String id;

    @Property("lines") @JsonProperty("lines")
    @Type("array") @MinItems(1) @Items(@Sub(LinesItem.class))
    private List<LinesItem> lines;
    ...
  }

  @JsonSchema(at = "/$defs/card")
  public static class Card { ... }
}
```

Each document gets one file, with a class around all of its types. That class holds what is true of
the whole document: its address and its version. Inside it:

- **The root and the definitions are side by side.** The root is named after the file, and the class
  around it adds `Schema`: `order.json` and `order-schema.json` both give `OrderSchema.Order`. A
  definition is what stands under `$defs`, `definitions` or any other key that doesn't put its schema
  to use, however deep.
- **A type written in place**, such as an enum on one property or the options of a `oneOf`, is inside
  the class it was written in: `OrderSchema.Order.Status`.
- **Names**: two documents can define the same name, since each has a class of its own. A definition
  named like the root gets `Definition` added. A type written in place can't have the name of a class
  around it, so it gets the name of the class it is in put in front, or else `Type` added: an enum on
  the property `$schema` in `schema.json` gives `SchemaSchema.Schema.SchemaType`.

**Every type leads back to its schema.** The outer class names the document, and `@JsonSchema(at)` on
each type inside gives the place in it. A test follows that for every type of the official suite. Some
share their place with another type, and say so:

- **A shared interface**, such as `CardLike`, has the place of its class and `shared = true`.
- **A record around an option of a union**, such as `OfString`, has the option's place and
  `part = true`, since the keywords are on the union. If no option stands for that type alone, as in
  `"type": ["string", "integer"]`, it has the union's place.

- **A class for one kind of a schema's values**, such as `OfObject`, has the schema's place and
  `part = true`.

Only a record's `Builder` and the `Schemas` class have none.

The layout is the same for every document, so a small change to a schema doesn't move its classes. Side by side
is also what lets a class share an interface with a definition of its own document. With the
definitions inside the root's class, Java would see a circle.

All annotations are kept at runtime, so ordinary reflection reads them. The
runtime also returns whole schemas: `SchemaCatalog.of(Schemas.class)`.

A property can be described in several schemas that all apply, as with `allOf`. Its member has the
annotations of the first, and `@Property(from, also)` names all the places. The checks follow every
one.

I looked at two other places. A single annotation holding the whole schema as
text is lossless but useless to read or query. The original file as a resource
can drift apart from the classes. Rule 4 means neither is needed.

## 5. What "recreated" means

`normalize(original)` equals `normalize(recreated)`. Normalizing sorts object
keys, removes whitespace and gives each string and number one spelling.

Kept: every keyword and value, `$comment`, unknown keywords, whether a schema
was inline or a `$ref`, `definitions` against `$defs`, `id` against `$id`,
array order, and `true`/`{}` as different spellings of the same rule.

Not kept: whitespace, order of keys, which escapes a string used (`\u0041` for
`A`), how an exponent was spelled (`1e2` or `1E+2`), and the sign of `-0`. Files with the same key twice in one object are refused,
since JSON readers disagree about what they mean.

## 6. Deterministic output

Same information in, same bytes out:

- No dates, paths or generator version in the generated files.
- Input file order, whitespace and key order make no difference. The exception
  is `properties`: members follow the schema's order. Reordering properties
  moves members and changes no name and no annotation.
- A nested class is named from its own place in the schema, never from a
  counter. When two names in one class collide (`foo-bar` and `fooBar`), the one
  spelled like the Java name keeps it, and the other gets a suffix computed from
  its own name. Adding a schema therefore doesn't rename the others.
  The one exception is a branch of a `oneOf` or `anyOf` that is named after what
  sets it apart: a new branch with the same tag or property takes that name away.

## 7. Which Java type a schema gets

JSON Schema says what a value must not break, not what it is. So the generator
works out what a schema rules out and picks the narrowest Java type that covers
what is left.

For each schema and each kind of JSON value (null, boolean, integer, other
number, string, array, object) it keeps two answers: could the schema accept
some values of this kind, and does it surely accept all of them. `allOf` narrows
both, `anyOf` widens both, `oneOf` also drops kinds that two branches surely
accept, and `not` swaps the two. When it can't tell, a kind stays possible. The
same is done for each property and each array position.

A type therefore promises only what the schema guarantees, and the runtime
checks the rest. All of this is in one class, `Shapes`. The annotations and the
checks don't depend on it, so any rule can be modeled another way later without
losing information.

Three shortcuts go beyond the strict answer, because it would be `Object` almost
everywhere: a schema that lists `properties` without `"type": "object"` is taken
to be about objects, an unbounded `integer` is a `Long`, and a property that
only a `then` describes has the type it gets there, though the schema takes
anything when the condition fails. `--strict-types` turns them off.

- **`oneOf` / `anyOf`**: if the branches are different Java types, a sealed
  interface. Object branches implement it, other branches are small records
  (`OfString`). On reading, the branch is found by checking the value against
  each branch's schema, so no discriminator is needed. If the schema has
  properties of its own, its branches' properties become optional members.
  A branch without a name of its own is named after its `title`, its tag (`"kind": "add"` gives
  `Add`) or a required property that no other branch has. Failing that, it is `Option2`.
- **A `oneOf` or `anyOf` of constants**: an enum, as if it were one `enum`. The `title` and
  `description` of each branch become its constant's Javadoc. A constant that isn't a text is named
  after its `title`. A branch that refers to an enum defined elsewhere keeps the sealed interface.
- **Known strings or any other**, such as `{"anyOf": [{"enum": ["MIT"]}, {"type": "string"}]}`: a
  small class around a string, the same in both styles. `License.MIT` is a constant,
  `License.of("other")` takes any string, and two with the same text are equal. A known string that
  another rule forbids gets no constant.
- **One value or a list of them**: a sealed interface too, so that `"a"` doesn't come back as `["a"]`.
  Its `asList()` gives a list either way.
- **`allOf`**: one class with all the properties, however deep the `allOf`s are nested. Nothing is
  inherited. Instead, a class that others build on gets an interface with its getters, such as
  `PaymentLike`, and every class that builds on it implements that. A class can build on several, and
  can describe an inherited property again. The interface is left out where a property gets a type
  that can't stand in for the inherited one, and where Java would see a circle, as with two
  definitions that build on each other. This replaced `extends` ([the figures](COMPOUND_RULES.md)).
- **`not`, `if`/`then`/`else`, dependencies, `unevaluated*`**: they narrow types
  where they rule something out, and are always checked. A property that only a
  `then`, an `else` or a dependency names becomes a member, with the type it gets there
  if they agree on one. If one of them leaves its type open, it is `Object`.
- **Recursive and dynamic references**: a class can simply mention itself. A
  dynamic reference that can lead to several places is `Object`, and the check
  follows the real path.
- **Absent or null**: a getter returns `null` for both. Where the schema allows
  null on an optional property the class also has `hasX()` and `unsetX()`, and
  `setX(null)` writes an explicit `null`.
- **Extra properties**: kept in a map, typed when the schema gives a type, so
  JSON read and written again loses nothing.
- **Tuples**: a class with one member per position plus a list for the rest,
  written as a JSON array.

### Records

`--style records` gives records instead of mutable classes. Both styles carry the same annotations
and give back the same schemas. What differs:

- **Absent or null**: a record's component is `null` for both. A last component, `explicitNulls`,
  names the properties that are `null` in the JSON. It is only there if the schema allows null on an
  optional property.
- **Lists and maps** are copied and can't be changed.
- An object with more than 240 properties stays a mutable class, since Java limits a record's size.

### Builders

`--builders` says which ones the classes get. Left out, records get plain ones, since there is no other
handy way to make one, and mutable classes none, since they have setters. Without the setting the output
is what it was before there was one.

- **Plain**: `builder()` and `toBuilder()`, the same on classes, records and tuples. The builder is a
  class of its own with one method per property, in any order.
- **Staged**: the same builder behind one interface per required property, such as
  `Order.Stages.NeedsId`. Each has one method that leads to the next, and the last leads to the builder
  itself. `toBuilder()` gives the builder at once. In 965 public schemas about three quarters of the
  staged builders ask for one or two properties, and the longest asks for 39. The source grows by 2%.
- **What is asked for**: the required properties that have a member, those from an `allOf` included, in
  the order of the members, and the items of a tuple up to `minItems`. What only a condition or one option
  of a union requires is not. A required name that nothing describes can't be asked for, since it has no
  method. The comment on `builder()` names it then. That happened once in those schemas.
- **Fixed values**: the builder starts with the values that a `const` fixes on required properties. A
  `default` stays an annotation, because writing it would add to the JSON what nobody put there.
- **Null**: passing `null` for an optional property that may be null writes a `null`. A required one that
  may be null is written as `null` when left out.
- **No checks**: `build()` never fails. The rules are checked by `validate` and on writing.
- **Lists and maps** are copied when the object is made, so two objects from one builder share none.
- A union has no builder. Each of its options has its own.

### Classes from another module

With `uses`, a set of schemas can refer to the schemas behind classes that were generated and compiled
before. Those get no second class.

- **Everything comes from the compiled classes**: the schemas, which are put back together from the
  annotations, and the names, from `@JsonSchema(at)`. So a jar needs no index or copy of its schemas, and
  the two can't drift apart. It also means that the other module must be compiled first.
- **Addresses belong to a set**: a `SchemaStore` can use other stores. A reference is looked up in the
  store it is in, and then in those that one uses. So a document means the same whoever uses it. If two
  used sets have different documents at the address of a reference, that is an error.
- **At run time** `@Catalog(uses)` leads to the other sets. `SchemaCatalog.documents()` has a set's own.
- **Types**: the rules of section 7 give a schema the same type from outside as they gave it at home. The
  one setting that matters for that, `strictTypes`, is in the other set's `@Catalog`.
- **Which places have a class**: documents, what is under `$defs` or `definitions`, and what something in
  the other set refers to. A reference to anything else that would need one is an error, which says so.
- **Shared interfaces**: a class from elsewhere can't get one later. `sharedInterfaces` gives one to every
  document and definition. Without it, a class that builds on such a class has the members and not the
  interface. The same goes if the interface asks for other getters, since one side has records or a
  dynamic reference leads to more places.
- **Unions**: a class from elsewhere can't implement a sealed interface here, so it gets a record around
  it, as one from another package does.

### Conflicts

`Generator.conflicts()` lists schemas that nothing can match and optional properties that can never be
there, with the places of the rules in each other's way. The command line prints them as warnings, or
as errors with `--fail-on-conflict`. The classes and the recreated schemas are the same either way.

- **What it finds**: types, ranges, lengths and counts that exclude each other, listed values that all
  break another rule, and a property that is required or described in one place and shut out by
  `additionalProperties: false` in another. It follows `$ref`, nested `allOf`, keywords beside each
  other, and `anyOf` or `oneOf` when every branch fails.
- **What it leaves out**: anything that isn't certain, such as two patterns that exclude each other.
  Also what looks deliberate: a schema that is just `false`, and whatever is under a `not` or an `if`.

On SchemaStore (see [the study](COMPOUND_RULES.md)) it finds conflicts in 8 of 1,038 schemas. I checked
one or more from each by hand, and all were real. The most common is a closed schema: a branch says
`additionalProperties: false` and doesn't list what the schema around it describes.

### Values that break the rules

Reading takes what it can get. Whether an object follows its schema is a separate question, which
`Binder.validate` answers with the full list of broken rules, for objects that were read and for those
made in Java.

- **A broken rule**, such as a pattern, a range or a missing property, changes nothing about reading.
- **What a member can't hold**, such as a text for an `Integer`, an unknown enum value or a property
  that a closed class forbids, leaves the member empty. The nearest object keeps the original in
  `unfitValues`, by its JSON Pointer from there (`{"/status": "lost"}`). It counts when the object is
  checked, compared and written. A new value in the member replaces it.
- **In a list or a map**: a list keeps its length, with a `null` where the item was. A map leaves the
  entry out.
- **No option of a `oneOf` or `anyOf` matches**: the closest one is taken. That is one whose tag (a
  `const` or `enum` property) agrees with the value, then the one with the fewest broken rules, then
  the first in the schema.
- **Absent, though required and nullable**: `null` in Java stands for the JSON null there. If the
  property was absent, `unfitValues` says `missing` for it. Remove that entry to mean null.
- **1.0 in draft 4** isn't an integer. The member gets the 1, and `unfitValues` keeps the 1.0.
- **What stops the reading**: only a value whose kind is wrong as a whole, such as a list for a class
  with properties. That includes an unknown value where the whole document is an enum.

`Binder.create().checkOnRead(true)` refuses broken values instead. Writing refuses them unless
`checkOnWrite(false)` says otherwise, and then writes what was read as it was.

### Checking while parsing

`Validator.validate` needs the whole value. `Validator.tokens` gives a `TokenValidator`, which takes one
token at a time and finds the same problems. It knows no JSON library. An adapter puts it between the
library's parser and what reads from it, as `ValidatingParser` does for Jackson and JSON-B and
`ValidatingReader` for Gson.

- **Nothing is held back.** Each token goes on as soon as it is checked. So a reader can have seen values
  of an object that turns out to be broken, and it is the failing parser that keeps it from being used.
- **Two places to check at.** For generated classes, `Binder.readTokens` takes the setting, and checks
  each token before it binds it. So any adapter that gives the binder tokens can do it, and each text
  and number is read from the parser once. For whatever else reads JSON there is an adapter's own
  validating parser. `StreamValidator` holds what those have in common.
- **Validator and binder know nothing of each other.** For a `oneOf`, each finds the option by itself.
- **How**: each open object or array has one evaluation for each schema that applies to it: the schema
  itself, what it refers to, and each option. All of them see each token. An option that has failed
  stops looking. At the end the evaluations are put together, from the inside out.
- **Shared**: a schema that is reached in several ways isn't evaluated again for the same object or array,
  unless its problems count in one way and not in another. So a `oneOf` inside a `oneOf` doesn't multiply. `Validator.validate` does multiply there: with five options
  that refer back to the whole, each level of nesting takes it about five times as long.
- **What is only known at the end** is checked along, and counts if its turn comes: a `then` or `else`,
  a dependent schema, and what `unevaluatedProperties` and `unevaluatedItems` say about a part.
- **What is kept**: counts, and the names in the open objects. Four things can grow with the document:
  the items of an array with `uniqueItems`, in their normal form; a value that an `enum` or `const` with
  objects or arrays is compared to; the problems of a branch, such as a `then`, until its turn comes or
  not; and the parts that an `unevaluated*` schema other than `false` would refuse. And the list of
  problems, unless it fails fast.
- **Failing**: `FAIL_FAST` stops at the first rule that is certainly broken. What an option breaks isn't
  certain before the end of the value that the options are for. After a failure the rest of that value
  goes through unchecked, so that a reader of several values can go on with the next.
- **The same key twice** is refused whatever the setting is. Jackson would keep the last one, and the
  rules could have been met by the first.
- **Numbers** are read from their text. Asking Jackson for a `BigDecimal` would change what it says about
  the number to those who ask after that, and a `JsonNode` would hold another type.

Single values go through the checks of `Validator`. The rules for objects and arrays are there twice, in
`Validator` and in `TokenValidator`, with the words for the messages shared. The tests compare the two.

### Options

An option written inside a `oneOf` is checked as that `oneOf`. One that the `oneOf` only refers to can
be used on its own as well, so it is checked by its own schema. `validate(value, type)` says which.

### Jakarta Validation

One constraint, `@MatchesSchema`, hands an object to the runtime's own checks and reports each broken
rule on the path of the Java property it is about. The keywords aren't turned into the standard
constraints, because those mean something else: `@Pattern` must match the whole text where `pattern`
may match a part of it, `@Size` counts UTF-16 units where `maxLength` counts characters, and nothing
there corresponds to `oneOf`, `if` or `unevaluatedProperties`.

- **On the classes**: `--validation` adds it. Without the option the generated code doesn't mention
  Jakarta Validation, and the constraint can go on a property of the application's own class.
- **Each problem once**: the constraint checks the whole object, and the generated classes have no
  `@Valid` inside. A sealed interface doesn't get the constraint, since every class that implements it
  has it.
- **Paths**: `lines[1].quantity`, `by[a].n`, `lines[2].<list element>`. What didn't fit counts at the
  property it was meant for. If there is none, the path leads to `unfitValues`. A missing property is
  reported at its own path. If the class has no such property, it is the object's path.
- **A `oneOf` or `anyOf` without a match** is one problem at its own path, not a list of what is wrong
  with each option.
- **`null`** passes, as with the standard constraints.
- **Unions that only refer to their options**: `@MatchesSchema(Shape.class)` on a property checks the
  value as a `Shape`. An option by itself is only checked by its own schema.

## 8. Versions

Each document follows the version in its `$schema`. A `$ref` that leads into
another document leads into that document's rules, for the types and for the
checks. The version is in the `@SchemaDocument` around the classes, and in `@JsonSchema` where a part
of the document has another. A document without
`$schema` gets the default given to the generator. `@SchemaDocument` marks it as
assumed, and the recreated schema doesn't gain a `$schema`.

Where the specifications leave room, this project does the following:

- A part with an address and a `$schema` of its own switches version, in every
  draft. Without a `$schema` it keeps the version around it.
- `unevaluatedProperties` also counts what a referenced older document looked at.
- `dependencies` keeps its meaning after 2019-09 replaced it.
- A custom `$schema` whose meta-schema is among the documents takes that one's
  version and vocabularies. An unknown one falls back to the default version.

## 9. Picks, open to change

| Choice | Pick | Alternative |
|---|---|---|
| Class style | mutable classes with getters and setters | records, with `--style records` |
| Checking rules | on writing and when asked; reading takes what it can | on reading too, or never |
| `format` | `String`, so no text changes on a round trip | `java.time`, `UUID`, `URI` as an option (not built) |
| `integer` | `Long`; `Integer` or `BigInteger` if the bounds say so | `BigInteger` with strict types |
| `number` | `BigDecimal`, exact | `Double` |

## 10. How it is tested

- Every schema of the official JSON Schema Test Suite, in every version it
  applies to: classes are generated and compiled, the schema comes back equal,
  the recreated schema gives the suite's answer for every value, and so does the
  object made from the value, which gives the value back unchanged.
- Both class styles, with the usual and the strict types.
- Every value in the suite against every schema, valid or not. Whatever can be read must come out as
  it went in, and the object must get the answer that the JSON gets. Valid values must all fit the
  strict types, and an object is never refused by a class with properties.
- Every value of the suite that a class can hold, checked by Hibernate Validator and by Apache BVal
  through the generated constraint. Both must give the suite's answer.
- Shuffled keys, files and properties, compared byte for byte.
- Small projects built by Maven in a process of its own: one that compiles and uses its classes, builds
  with no change, a changed and a deleted schema, broken schemas, conflicts, several executions, test
  sources, four modules side by side, and modules that use the classes of
  others. `-Dit.maven.home=<folder>` runs them with another Maven. They passed with 3.6.3, 3.9.11 and
  4.0.0-rc-7.
- Every schema of the suite in one set of classes, and two schemas that refer to it and build on it in
  another. Each value must get the suite's answer from those too.
- The same checks token by token: every value of the suite through a real parser with each setting, every
  value with every schema, and 20,000 made-up schemas that mix many keywords and refer to each other, with
  40 values each. The problems must be those that `Validator.validate` finds.
  `-Drandom.schemas=<number>` tries more.
- Left out of the suite: the optional tests that treat `format` and
  `contentEncoding` as rules. They are descriptions here.

## 11. Costs to know about

- A value with a `oneOf` or `anyOf` is read into memory before it is bound, because the option can't be
  told from the first token. So is what has no Java type, and what doesn't fit its type and is kept.
  Johnzon has the whole document in memory before it asks an adapter for anything. Yasson doesn't, but its
  parser can't say whether it is at a list or at the first item of one. So that item is read ahead.
- Checking while parsing takes a little longer than checking a value that is in memory anyway. It makes
  up for that in long documents.
- The rules are checked by a validator of our own in `runtime`, with no
  dependencies.
- `pattern` runs on Java's regular expressions, translated from the ECMAScript ones that the
  specification asks for. All 1,500 patterns in the SchemaStore files and the official suite gave
  Node.js's answer on about a hundred texts each, except the four that aren't regular expressions
  there. Two differences are known: a look-behind without a maximum length is refused, and
  a reference to a group that took no part in the match fails instead of matching nothing. So is a
  `\p{...}` name that Java doesn't know, such as `ID_Start`.
- Draft 3 isn't supported.
