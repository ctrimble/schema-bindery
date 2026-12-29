# Compound rules in real schemas

How `allOf`, `anyOf`, `oneOf`, `not`, `if`/`then`/`else` and dependencies are used in public schemas,
what this project made of them on that day, and what followed from it. "Today" below means before any
of the suggestions was built. Every suggestion changes only the Java types: the annotations, the checks and the recreated schema stay as
they are.

## The suggestions

| | Suggestion | Schemas it touches | Built |
|---|---|---|---|
| 1 | `allOf`: replace `extends` with a shared interface, in both styles | 68, against 23 where `extends` works | yes |
| 2 | Constants that each have a description: a Java enum | 39 | yes |
| 3 | Known strings or any other: one small string type with constants | 79 | yes |
| 4 | Properties that only a `then` names: use the type given there | 55 | yes |
| 5 | Name the options of a union after their tag or required property | 31 | yes |
| 6 | One value or a list of them: keep the union, add `asList()` | 166 | yes |

All six were accepted. Everything else stays as it is.

## What was counted

The schemas are those of SchemaStore (Apache-2.0, commit `d3a5cf3`, read on 2026-12-29). None was copied
into this repository. Of schemas with several versions, only one was counted, which leaves 767. Of
those, 43 refer to documents outside SchemaStore and were left out. Of the other 724, 525 use at
least one compound rule.

"Schemas" below is the number of schemas with the pattern, the fairer figure. "Uses" can be
misleading, since one schema (kestra) has 14,487 of the 16,076 uses of `allOf`. A schema can have
several patterns. The patterns were recognized by a program, so treat the figures as close, not exact.

SchemaStore is mostly configuration files. Schemas for messages and APIs may lean more on tags and
`allOf`, and aren't measured here.

## `anyOf` and `oneOf` (498 schemas)

| Pattern | Schemas | Uses | Today |
|---|---:|---:|---|
| Different JSON types, such as a boolean or a number | 335 | 2,626 | sealed interface |
| One value or a list of them | 166 | 671 | sealed interface |
| Something or null | 110 | 2,357 | the plain type |
| Mixed, with some of the same JSON type | 87 | 269 | sealed interface |
| Objects with nothing to tell them apart | 86 | 160 | sealed interface, or one class |
| Known strings or any other | 79 | 163 | sealed interface, sometimes `String` |
| Which properties go together | 26 | 788 | one class and a check, or a sealed interface |
| The same, with fixed values for some | 51 | 94 | one class and a check, or a sealed interface |
| Objects with a tag | 66 | 161 | sealed interface |
| Objects told apart by a required property | 52 | 90 | sealed interface, or one class |
| Constants, each with a description | 39 | 247 | `String` |
| A branch that allows anything | 39 | 118 | sealed interface or `Object` |
| Strings with different rules | 25 | 67 | `String` and a check |

A further 28 schemas have a list with a single branch, which gets that branch's type.

**Different JSON types.** `Level.of(true)` makes one, and a `switch` takes it apart. The other choice is
`Object`, which gives up the compiler's help. *Keep.*

**One value or a list of them.** Reading one takes a `switch` where most code only wants the list.
Always using `List` is easiest to use, but `"a"` would come back as `["a"]`, so the value changes.
*Keep the union, and add `asList()`, which gives a list either way.*

**Known strings or any other.** This is a string to which the schema adds well-known values, for
completion in editors. It is the weakest result today. When the plain string is the first branch,
`"MIT"` is read as `OfString[MIT]` and isn't equal to the constant `MIT`. A plain `String` avoids that but
loses the constants. *Make it one type that holds a string, with the known values as constants:
`License.MIT`, `License.of("other")`, and equal when the text is equal.*

**Objects with a tag.** The best case for Java, except that the options are called `Option1` and
`Option2` unless they have a title or their own definition. *Keep, and name them after the tag, so
`"kind": "add"` gives `Add`.*

**Objects told apart by a required property.** The same: `Git` and `Path`, not `Option1` and
`Option2`. *Keep, and name them after that property.* Together with tags, 31 schemas have such options.
A new option can then never rename the ones before it, as a number can.

**Objects with nothing to tell them apart.** The runtime checks the branches in order and takes the
first that accepts the value. For `anyOf` a value may fit several. No information is lost, since
extra properties are kept, but the Java type may not be the one expected. Merging everything into
one class avoids that and loses which properties belong together. *Keep.*

**Which properties go together.** These are rules, such as "a name or an email address", not types.
One class with a check on reading and writing is right. A type per combination would make changing
one property a change of class. *Keep.*

**Constants, each with a description.** This is how authors document an enum, since `enum` has no room
for descriptions. Today it gives a `String`. *Make it an enum, with each description as that
constant's Javadoc.* I see no drawback.

**Null, anything, and strings with different rules.** *Keep.* The type is already the simplest one.

## `allOf` (165 schemas)

| Pattern | Schemas | Uses | Today |
|---|---:|---:|---|
| One reference and more properties | 55 | 680 | extends, or repeats the members |
| A list of `if`/`then` | 49 | 75 | one class, see below |
| One reference, to add a description or a rule | 36 | 473 | the referenced type |
| Several references | 21 | 91 | one class that repeats the members |
| Rules only | 8 | 16 | one class and a check |
| Everything else | 38 | 14,741 | one class with all the members |

**Extending is the part to abandon.** It was on trial, and the figures point that way. `extends` works in 23 schemas. Elsewhere the class repeats the members and has no Java
relation to the schema it builds on:

- in 26 schemas because it describes an inherited property again,
- in 21 because it builds on several schemas, and Java has one superclass,
- in 5 because it builds on a union,
- in 4 because it builds on its own definition, and a class can't extend one nested in it (the
  definitions have since moved beside the root).

It is also fragile. Adding a second reference, or describing one inherited property, turns
`extends` into copies and breaks code that relied on it.

*Use an interface instead.* Each schema that others build on gets an interface with its getters, and
every class that builds on it implements it. Records already work this way (`PaymentLike`), so both
styles become the same. It allows several parents and properties that are described again with the
same type, which covers 68 schemas. In 8 schemas at least one property gets a different type. There
the class would keep its members and leave the interface out, as today. The same goes for a class
that builds on its own definition.

The cost: members are repeated in the generated classes, setters aren't shared, and one more type
is generated for each schema that others build on.

## `if`/`then`/`else` (71 schemas)

| What decides | Schemas | Uses |
|---|---:|---:|
| The value of a property (a tag) | 63 | 771 |
| Whether a property is there | 11 | 34 |
| The JSON type | 4 | 31 |
| Something else | 11 | 29 |

Mostly this is a tagged union written another way: "when `type` is `disk`, `path` is required". In 805
of the 865 uses, the condition is one of a list in `allOf`.

Today it is one class with all the properties, and the condition is checked. The awkward part is a
property that only a `then` or `else` names. Its Java type is `Object`, because the schema accepts
anything there when the condition fails: `{"type": "net", "path": 5}` is valid.

1. **Leave it.** Always right, and a poor type for 64 schemas.
2. **Use the type from the `then`.** Of 2,277 such properties, 2,073 (91%) get one type wherever they
   are described. 157 have no type there, and 47 have several. Those stay `Object`. The cost: a valid
   value like the one above no longer fits the class, and reading it fails with a message that says so.
3. **A class for each value of the tag.** Nice to use for one tag. It breaks down with conditions on two
   properties, on ranges or on what's missing, and changing the tag means changing the class.

*Take 2,* as a third shortcut that `--strict-types` turns off, like the two there are. Authors who
write `path` in one `then` rarely mean that it can be anything elsewhere.

## `not` (94 schemas)

| Pattern | Schemas | Uses |
|---|---:|---:|
| Properties that can't be combined | 48 | 128 |
| Not these values | 26 | 47 |
| Not this JSON type | 20 | 20 |
| Not this pattern | 12 | 36 |
| Not with these property values | 10 | 23 |
| Nothing allowed | 9 | 29 |

Java can't say "anything but". Tracking what a schema rules out covers the case that
matters for types, "not this JSON type". When the rest is one JSON type, Java gets that type, and
otherwise a wider one. The others are rules about values. *Keep: they narrow the type where they can, and are always checked.*

## Dependencies (28 schemas)

14 schemas only say "with `a`, `b` is required", and 15 attach a schema. None uses the newer
`dependentSchemas`. *Keep as a check,* with suggestion 4 also for the properties that only the attached
schema names.

## Demand

Titles in jsonschema2pojo's public issue list ask for `oneOf`, `anyOf` and `allOf` again and again. I
read the titles, not the discussions, so patterns described only there are missing here.
