# Schema Bindery

JSON Schema binding for Java.

Schema Bindery isn't licensed yet. All rights are reserved until a license is added.

Turns JSON Schema documents into Java classes. The classes read and write JSON through Jackson, report what
breaks the schema's rules, and can give the schemas back.

This is a first version. [docs/DESIGN.md](docs/DESIGN.md) explains the choices and
[docs/KEYWORDS.md](docs/KEYWORDS.md) covers every keyword from draft 4 to 2020-12.
[docs/COMPOUND_RULES.md](docs/COMPOUND_RULES.md) counts how public schemas combine rules and suggests what to change.

## Generate

Needs Java 17 and Maven.

```sh
mvn install
mvn -q -pl generator exec:java -Dexec.args="--package com.example.shop --output out tests/src/test/resources/shop"
```

Each document becomes one file: `order.schema.json` gives `OrderSchema`, with `Order` and a class for
every definition inside it. Types written in place, such as an enum on one property, are inside the
class they belong to.

`--draft 7` sets the version of documents that don't name one with `$schema`. `--strict-types` picks
only types that fit every value a schema allows. `--style records` gives records with builders instead
of mutable classes. `--no-jackson` leaves Jackson's annotations out.

The generator warns about rules that can't all hold, such as a minimum of 10 with a maximum of 5, and
names both. You still get the class, though nothing can match it. `--fail-on-conflict` makes that an
error.

## Use

```java
JsonMapper mapper = JsonMapper.builder().addModule(new SchemaModule()).build();   // Jackson 3
ObjectMapper mapper = new ObjectMapper().registerModule(new SchemaModule());      // Jackson 2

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
`checkOnWrite(false)` writes them.

An application needs the `annotations`, `runtime` and `jackson2` or `jackson3` jars. It never needs
the generator.

### With Jakarta Validation

`--validation` puts one constraint, `@MatchesSchema`, on the generated classes. Add the `validation`
jar to the application, and its own validator reports the same problems, each with the path of the Java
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
| `jackson2`, `jackson3` | A `SchemaModule` each. |
| `validation` | `@MatchesSchema`, a constraint for Jakarta Validation. Only needed with `--validation`. |
| `generator` | The generator and its command line. |
| `tests` | The whole trip, including the official JSON Schema Test Suite. |

## Third-party files

`tests/src/test/resources/suite` is from the JSON Schema Test Suite (MIT). The meta-schemas in
`runtime` are from json-schema.org (BSD 3-clause or AFL 3.0). Each folder has its notice.
