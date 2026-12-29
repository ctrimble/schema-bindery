# Design

JSON Schema documents in, Java classes out. The classes read and write JSON
through the framework the application already uses, and they carry enough
annotations that the schemas can be recreated from the compiled classes.

The rule-by-rule table is in [KEYWORDS.md](KEYWORDS.md).

## 1. What the project adds

| | jsonschema2pojo 1.3.4 | Micronaut JSON Schema 2.5 | This project |
|---|---|---|---|
| `oneOf` / `anyOf` / `allOf` | ignored | `oneOf` at the top level only, otherwise `Object` | sealed types, merged classes, checked |
| `not`, `if`/`then`/`else` | ignored | ignored | checked by the runtime library |
| `patternProperties`, tuples, `dependencies` | ignored | ignored | typed where Java can, always checked |
| Drafts | not stated, mostly draft 3/4 words | 2020-12 | 4, 6, 7, 2019-09, 2020-12 |
| Schema recreated from the classes | no | no | yes |

Sources: the jsonschema2pojo reference wiki, issue 392 and its 1.3.4 source,
and the Micronaut JSON Schema guide (all read 2026-12-29). Tools that go the
other way, such as victools' jsonschema-generator, make a *new* schema from Java
types. They can't return the one you started with.

## 2. Frameworks

| Framework | Current stable | Usages listed on mvnrepository.com | Plan |
|---|---|---|---|
| Jackson 2 | 2.23.1 | 45,545 | first version |
| Jackson 3 | 3.3.1 | 4,513 | first version, same generated classes as Jackson 2 |
| Gson | 2.15.0 | 36,363 | next |
| JSON-B (Yasson, Johnzon) | API 3.0, Yasson 3.0.5 | not in the list I read | next |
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
(gson, jsonb) one small adapter each                            runtime + framework
generator     reads schemas, writes Java source, command line   runtime + JavaPoet
```

An application needs `annotations`, `runtime` and one adapter. The generator is
a build-time tool and never reaches the application's classpath. The runtime and
the generated code need Java 17 (sealed interfaces, and what Jackson 3 needs).

The hard binding logic is written once, in `runtime`, and works on plain Java
values (`Map`, `List`, `String`, `BigDecimal`, `Boolean`, `null`). An adapter
only turns the framework's stream into those values and back. That is what keeps
four frameworks behaving the same.

The generated classes also carry the framework's own annotations for everything
it can express (`@JsonProperty`, `@JsonAnySetter`, `@JsonValue`, ...). So simple
classes still work without the adapter. Without it, no rules are checked, and a
type that needs it fails instead of losing data.

## 4. Where the metadata lives

Every keyword has a home, chosen by one rule:

1. **A schema that became a class or a property** has its keywords as
   annotations there.
2. **A schema that became a class of its own but sits inside another keyword**
   is a class reference: `@Items(@Sub(OrderLine.class))`.
3. **A schema with no Java counterpart** (a `not`, an `if`, the string inside a
   list) is JSON text in its keyword's annotation:
   `@Items(@Sub(json = "{\"minLength\":1,\"type\":\"string\"}"))`.
4. **Anything else**, such as an unknown keyword or a value the keyword doesn't
   allow, is `@Keyword(name = "x-column", json = "\"customer_id\"")`. This one
   can hold any JSON, so there is always a place.

```java
@JsonSchema(catalog = Schemas.class, document = "order.json", at = "")
@Type("object")
@Required({"id", "lines"})
public class Order {
  @Property("id") @JsonProperty("id")
  @Type("string") @Pattern("^[A-Z]{3}-[0-9]+$")
  private String id;

  @Property("lines") @JsonProperty("lines")
  @Type("array") @MinItems(1) @Items(@Sub(OrderLine.class))
  private List<OrderLine> lines;
  ...
```

All annotations are kept at runtime, so ordinary reflection reads them. The
runtime also returns whole schemas: `SchemaCatalog.of(Schemas.class)`.

I looked at two other places. A single annotation holding the whole schema as
text is lossless but useless to read or query. The original file as a resource
can drift apart from the classes. Rule 4 means neither is needed.

## 5. What "recreated" means

`normalize(original)` equals `normalize(recreated)`. Normalizing sorts object
keys, removes whitespace and gives each string and number one spelling.

Kept: every keyword and value, `$comment`, unknown keywords, whether a schema
was inline or a `$ref`, `definitions` against `$defs`, `id` against `$id`,
array order, and `true`/`{}` as different spellings of the same rule.

Not kept: whitespace, order of keys, and which escapes a string used
(`\u0041` for `A`). Files with the same key twice in one object are refused,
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

## 7. The hard rules in short

- **`oneOf` / `anyOf`**: if the branches are different Java types, a sealed
  interface. Object branches implement it, other branches are small records
  (`OfString`). On reading, the branch is found by checking the value against
  each branch's schema, so no discriminator is needed. If the schema has
  properties of its own, its branches' properties are merged into one class as
  optional members, and the runtime checks which combinations are allowed.
- **`allOf`**: one class with all the properties. When it is one `$ref` plus
  additions, the class extends the referenced class.
- **`not`, `if`/`then`/`else`, `contains`, `propertyNames`, dependencies,
  `unevaluated*`**: no Java shape of their own, always checked. Properties
  named only in `then` or `else` still become members.
- **`$ref`**: the referenced schema's Java type. In drafts 4 to 7 the keywords
  beside `$ref` have no effect. They are kept but not applied. From 2019-09 they
  apply, as if in an `allOf`.
- **Recursive and dynamic references**: a class can simply mention itself.
  `$dynamicRef` and `$recursiveRef` get the type of their starting target, and
  the check follows the real dynamic scope.
- **Absent or null**: a getter returns `null` for both. Where the schema allows
  null on an optional property the class also has `hasX()` and `unsetX()`, and
  `setX(null)` writes an explicit `null`.
- **Extra properties**: kept in a map, typed when the schema gives a type, so
  JSON read and written again loses nothing.
- **Tuples**: a class with one member per position plus a list for the rest,
  written as a JSON array.

## 8. My picks, open to change

| Choice | Pick | Alternative |
|---|---|---|
| Class style | plain mutable classes with getters and setters | immutable records |
| Checking rules | on reading and on writing, each can be turned off | only when asked |
| `format` | `String`, so no text changes on a round trip | `java.time`, `UUID`, `URI` as an option |
| `integer` | `Long`; `Integer` if the bounds fit, `BigInteger` if they don't fit `Long` | always `BigInteger` |
| `number` | `BigDecimal`, exact | `Double` |
| `properties` without `type` | treated as an object | `Object`, since strictly any value is allowed |

## 9. Costs to know about

- Adapters read a value into memory before binding it, because `oneOf` and
  `if` can't be decided from the first token. Very large documents pay for that.
- The rules are checked by a validator of our own in `runtime`, with no
  dependencies. It is tested against the official JSON Schema Test Suite (MIT
  licence, so its files can be included with its notice).
- `pattern` uses Java's regular expressions, which differ slightly from the
  ECMAScript ones the specification asks for.
- Draft 3 keywords are kept and recreated, but not checked.
