# A strategy for every keyword

Drafts 4, 6, 7, 2019-09 and 2020-12. "19" and "20" are short for 2019-09 and
2020-12.

**Kept** is true of every row: each keyword is in the annotations and comes back
in the recreated schema. The columns say what else happens.

- **Type**: shapes the generated Java.
- **Native**: the framework's own annotation carries it.
- **Runtime**: the runtime library checks or binds it.
- **Metadata**: available to the application, no effect on reading or writing.

## Structure and references

| Keyword | Drafts | Strategy | How |
|---|---|---|---|
| `$schema` | all | Metadata | Selects the rules of that draft. A document without one uses the default given to the generator (2020-12). |
| `id` | 4 | Runtime | Base for relative references. |
| `$id` | 6+ | Runtime | Same. In 6 and 7, `"$id": "#name"` also names a target. |
| `$anchor` | 19, 20 | Runtime | A name a `$ref` can point to. |
| `$ref` | all | Type | The target's Java type. **4 to 7:** keywords beside it are kept and have no effect. **19 and 20:** they apply, like an `allOf`. |
| `$recursiveRef`, `$recursiveAnchor` | 19 | Type + Runtime | Type of the starting target. The check uses the outermost matching schema. |
| `$dynamicRef`, `$dynamicAnchor` | 20 | Type + Runtime | Same, by name. |
| `definitions` | 4 to 7 | Type | Each definition that needs a class gets one; the others are used where they are referenced. Later drafts still accept it as a place to point to. |
| `$defs` | 19, 20 | Type | Same. The two spellings are kept apart. The classes stand beside the root's, in the class of the document. |
| `$vocabulary` | 19, 20 | Runtime | Only matters in a meta-schema: a dialect without the validation vocabulary doesn't check validation keywords. |
| `$comment` | 7+ | Metadata | |
| `true` / `false` schemas | 6+ | Type | `true` is `Object`. `false` is an `Object` member that must stay absent. `{}` and `true` are kept apart. |

## Any value

| Keyword | Drafts | Strategy | How |
|---|---|---|---|
| `type` (one) | all | Type | `string` `String`, `integer` `Long` (or what the bounds call for), `number` `BigDecimal`, `boolean` `Boolean`, `array` `List` or a tuple class, `object` a class or `Map`. In draft 4, `1.0` is not an integer; from 6 on it is. |
| `type` (several) | all | Type | `null` plus one other: that type, nullable. Otherwise a sealed interface with one record per type. |
| `enum` | all | Type | A Java `enum`. Each constant holds its JSON value, so mixed types (`1`, `"high"`, `{}`) work. `null` in the list makes the member nullable. |
| `const` | 6+ | Type + Runtime | The type of the value. A `oneOf` or `anyOf` of several constants is an enum. A required `const` is filled in on a new object. |
| `allOf` | all | Type + Runtime | One class with all properties. It shares an interface with each class it builds on. |
| `anyOf`, `oneOf` | all | Type + Runtime | Sealed interface, an enum or a class with constants for a list of strings, or optional members when the schema has its own properties. The first matching branch is bound. `oneOf` also fails if a second one matches. |
| `not` | all | Type + Runtime | Kinds of value that it rules out don't appear in the Java type. |
| `if` / `then` / `else` | 7+ | Type + Runtime | Properties inside them become optional members, with the type that the outcomes agree on. Strict types make them `Object`, since the rule only holds with its condition. The condition is checked. |

## Objects

| Keyword | Drafts | Strategy | How |
|---|---|---|---|
| `properties` | all | Type, Native | A member each, in the schema's order. `@JsonProperty` holds the exact JSON name. |
| `required` | all | Runtime | Checked. `null` doesn't count as present unless the schema allows null. |
| `additionalProperties` (schema or `true`) | all | Type, Native | A map with the schema's value type. |
| `additionalProperties: false` | all | Type + Runtime | No map for others. Unknown names are kept in `unfitValues` and reported. In a class merged from `allOf`, the check still follows the letter of the rule. |
| `patternProperties` | all | Type + Runtime | One typed map per pattern. |
| `propertyNames` | 6+ | Runtime | |
| `minProperties`, `maxProperties` | all | Runtime | |
| `dependencies` | 4 to 7 | Type + Runtime | Properties in schema dependencies become optional members. Still honored in later drafts. |
| `dependentRequired` | 19, 20 | Runtime | |
| `dependentSchemas` | 19, 20 | Type + Runtime | As `dependencies`. |
| `unevaluatedProperties` | 19, 20 | Runtime | Needs to know what every nested rule looked at, so only the validator can decide it. |

## Arrays

| Keyword | Drafts | Strategy | How |
|---|---|---|---|
| `items` (one schema) | all | Type | `List<T>`. |
| `items` (a list of schemas) | 4 to 19 | Type + Runtime | A tuple class: a member per position. |
| `prefixItems` | 20 | Type + Runtime | Same class. |
| `additionalItems` | 4 to 19 | Type + Runtime | Type of the tuple's remaining items. No effect without a list in `items`. |
| `items` beside `prefixItems` | 20 | Type + Runtime | Type of the tuple's remaining items. |
| `unevaluatedItems` | 19, 20 | Runtime | |
| `contains` | 6+ | Runtime | |
| `minContains`, `maxContains` | 19, 20 | Runtime | |
| `minItems`, `maxItems` | all | Runtime | |
| `uniqueItems` | all | Runtime | Stays a `List`: a `Set` would lose the order. |

## Strings and numbers

| Keyword | Drafts | Strategy | How |
|---|---|---|---|
| `minLength`, `maxLength` | all | Runtime | Counted in characters (code points), as the specification says, not in Java `char`s. |
| `pattern` | all | Runtime | Finds a match anywhere in the string. |
| `format` | all | Metadata | `String`. The later drafts call it an annotation, so it isn't checked. `java.time` types could become an option. |
| `contentEncoding`, `contentMediaType` | 7+ | Metadata | |
| `contentSchema` | 19, 20 | Metadata | |
| `minimum`, `maximum` | all | Type + Runtime | Bounds can narrow `Long` to `Integer`. |
| `exclusiveMinimum`, `exclusiveMaximum` | 4: `true`/`false`. 6+: a number | Runtime | Both forms kept as written. |
| `multipleOf` | all | Runtime | Exact decimal arithmetic. |

## Descriptions

| Keyword | Drafts | Strategy | How |
|---|---|---|---|
| `title`, `description` | all | Metadata | Also Javadoc. |
| `default` | all | Metadata | Not filled in by itself: the schema doesn't say that an absent value should become the default. |
| `examples` | 6+ | Metadata | |
| `readOnly`, `writeOnly` | 7+ | Metadata | |
| `deprecated` | 19, 20 | Metadata | Also Java's `@Deprecated` on the accessors. |
| Unknown keywords | all | Metadata | `@Keyword(name, json)`. An application can also define its own typed annotation for a keyword. |
