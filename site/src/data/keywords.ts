/**
 * Every keyword of draft 4 and later. The versions come from the official meta-schemas in the
 * runtime, and the build stops if one of their keywords is missing here or names an annotation that
 * doesn't exist.
 */
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { join, resolve } from 'node:path';

export const drafts = ['4', '6', '7', '2019-09', '2020-12'] as const;
export type Draft = (typeof drafts)[number];

export interface Keyword {
  name: string;
  /** Its annotation's simple name. */
  annotation: string;
  /** The page and section that covers it. */
  link: string;
  /** What it does to the Java code or to a value. */
  effect: string;
  drafts: Draft[];
  /** Drafts that replaced the keyword, but where it still works. */
  replaced: Draft[];
}

const m = '/mappings/';
const rows: [group: string, entries: [string, string, string, string][]][] = [
  [
    'Any value',
    [
      ['type', 'Type', `${m}basic-types/#one-type`, 'Picks the Java type.'],
      ['enum', 'EnumValues', `${m}enums-and-constants/#a-list-of-values`, 'A Java enum.'],
      ['const', 'Const', `${m}enums-and-constants/#a-single-value`, "The value's type. Filled in on a new object if it's required."],
      ['allOf', 'AllOf', `${m}all-of/`, 'One class with all the properties, and an interface for each schema it builds on.'],
      ['anyOf', 'AnyOf', `${m}any-of-and-one-of/`, 'A sealed interface, an enum, or one class and a check.'],
      ['oneOf', 'OneOf', `${m}any-of-and-one-of/`, 'As anyOf. A value that fits two options breaks the rule.'],
      ['not', 'Not', `${m}not/`, 'Narrows the type where it rules out a kind of value. Always checked.'],
      ['if', 'If', `${m}conditions/#if-then-and-else`, 'Checked.'],
      ['then', 'Then', `${m}conditions/#if-then-and-else`, 'Its properties become members. Checked.'],
      ['else', 'Else', `${m}conditions/#if-then-and-else`, 'Its properties become members. Checked.'],
    ],
  ],
  [
    'Numbers',
    [
      ['minimum', 'Minimum', `${m}basic-types/#bounds-on-numbers`, 'Checked. Can narrow or widen the integer type.'],
      ['maximum', 'Maximum', `${m}basic-types/#bounds-on-numbers`, 'Checked. Can narrow or widen the integer type.'],
      ['exclusiveMinimum', 'ExclusiveMinimum', `${m}basic-types/#bounds-on-numbers`, 'Checked. A boolean in draft 4, a number later.'],
      ['exclusiveMaximum', 'ExclusiveMaximum', `${m}basic-types/#bounds-on-numbers`, 'Checked. A boolean in draft 4, a number later.'],
      ['multipleOf', 'MultipleOf', `${m}basic-types/#bounds-on-numbers`, 'Checked, in exact decimals.'],
    ],
  ],
  [
    'Strings',
    [
      ['minLength', 'MinLength', `${m}strings/#length-and-pattern`, 'Checked.'],
      ['maxLength', 'MaxLength', `${m}strings/#length-and-pattern`, 'Checked.'],
      ['pattern', 'Pattern', `${m}strings/#length-and-pattern`, 'Checked.'],
      ['format', 'Format', `${m}strings/#format-and-content`, 'Kept, not checked. The type stays String.'],
      ['contentEncoding', 'ContentEncoding', `${m}strings/#format-and-content`, 'Kept, not decoded.'],
      ['contentMediaType', 'ContentMediaType', `${m}strings/#format-and-content`, 'Kept.'],
      ['contentSchema', 'ContentSchema', `${m}strings/#format-and-content`, 'Kept.'],
    ],
  ],
  [
    'Objects',
    [
      ['properties', 'Property', `${m}objects/#properties`, "A member each, in the schema's order."],
      ['required', 'Required', `${m}objects/#properties`, 'Checked.'],
      ['additionalProperties', 'AdditionalProperties', `${m}objects/#other-properties`, 'A typed map. If it is false, no map, and other names break the rule.'],
      ['patternProperties', 'PatternProperties', `${m}objects/#other-properties`, 'A typed map for each pattern.'],
      ['propertyNames', 'PropertyNames', `${m}objects/#other-properties`, 'Checked.'],
      ['minProperties', 'MinProperties', `${m}objects/#other-properties`, 'Checked.'],
      ['maxProperties', 'MaxProperties', `${m}objects/#other-properties`, 'Checked.'],
      ['dependencies', 'Dependencies', `${m}conditions/#dependencies`, 'Properties in it become members. Checked.'],
      ['dependentRequired', 'DependentRequired', `${m}conditions/#dependencies`, 'Checked.'],
      ['dependentSchemas', 'DependentSchemas', `${m}conditions/#dependencies`, 'Properties in it become members. Checked.'],
      ['unevaluatedProperties', 'UnevaluatedProperties', `${m}all-of/#closing-the-result`, 'Checked.'],
    ],
  ],
  [
    'Arrays',
    [
      ['items', 'Items', `${m}arrays-and-tuples/#lists`, 'The type of the list. Before 2020-12, a list of schemas makes a tuple.'],
      ['prefixItems', 'PrefixItems', `${m}arrays-and-tuples/#tuples`, 'A tuple class with a member for each position.'],
      ['additionalItems', 'AdditionalItems', `${m}arrays-and-tuples/#tuples`, "The type of a tuple's remaining items."],
      ['minItems', 'MinItems', `${m}arrays-and-tuples/#lists`, 'Checked.'],
      ['maxItems', 'MaxItems', `${m}arrays-and-tuples/#lists`, 'Checked.'],
      ['uniqueItems', 'UniqueItems', `${m}arrays-and-tuples/#lists`, 'Checked. The type stays List.'],
      ['contains', 'Contains', `${m}arrays-and-tuples/#lists`, 'Checked.'],
      ['minContains', 'MinContains', `${m}arrays-and-tuples/#lists`, 'Checked.'],
      ['maxContains', 'MaxContains', `${m}arrays-and-tuples/#lists`, 'Checked.'],
      ['unevaluatedItems', 'UnevaluatedItems', `${m}arrays-and-tuples/#tuples`, 'Checked.'],
    ],
  ],
  [
    'References and documents',
    [
      ['$ref', 'Ref', `${m}references/#within-and-between-files`, "The target's Java type."],
      ['$defs', 'Defs', `${m}references/#within-and-between-files`, 'A class for each definition that needs one.'],
      ['definitions', 'Definitions', `${m}references/#within-and-between-files`, 'A class for each definition that needs one.'],
      ['$id', 'Id', `${m}references/#addresses`, 'The address that references are relative to.'],
      ['id', 'LegacyId', `${m}references/#addresses`, 'The address that references are relative to.'],
      ['$anchor', 'Anchor', `${m}references/#addresses`, 'A name that a reference can lead to.'],
      ['$dynamicRef', 'DynamicRef', `${m}references/#references-that-can-be-replaced`, 'Object where it can lead to several places. The check follows the real path.'],
      ['$dynamicAnchor', 'DynamicAnchor', `${m}references/#references-that-can-be-replaced`, 'A name that a dynamic reference can lead to.'],
      ['$recursiveRef', 'RecursiveRef', `${m}references/#references-that-can-be-replaced`, 'As $dynamicRef.'],
      ['$recursiveAnchor', 'RecursiveAnchor', `${m}references/#references-that-can-be-replaced`, 'As $dynamicAnchor.'],
      ['$schema', 'Dialect', '/reference/versions/', 'Picks the version whose rules apply.'],
      ['$vocabulary', 'Keyword', '/reference/versions/#custom-meta-schemas', 'Only matters in a meta-schema: which sets of rules are checked.'],
    ],
  ],
  [
    'Descriptions',
    [
      ['title', 'Title', `${m}descriptions-and-unknown-keywords/#descriptions`, 'Javadoc. Can name a class or a constant.'],
      ['description', 'Description', `${m}descriptions-and-unknown-keywords/#descriptions`, 'Javadoc.'],
      ['default', 'Default', `${m}descriptions-and-unknown-keywords/#descriptions`, 'Kept, not filled in.'],
      ['examples', 'Examples', `${m}descriptions-and-unknown-keywords/#descriptions`, 'Kept.'],
      ['readOnly', 'ReadOnly', `${m}descriptions-and-unknown-keywords/#descriptions`, 'Kept.'],
      ['writeOnly', 'WriteOnly', `${m}descriptions-and-unknown-keywords/#descriptions`, 'Kept.'],
      ['deprecated', 'DeprecatedSchema', `${m}descriptions-and-unknown-keywords/#descriptions`, "Also Java's @Deprecated on the accessors."],
      ['$comment', 'Comment', `${m}descriptions-and-unknown-keywords/#descriptions`, 'Kept.'],
    ],
  ],
];

const project = resolve(process.cwd(), '..');
const metaSchemas = join(
  project,
  'runtime/src/main/resources/com/xiantrimble/schemabindery/runtime/metaschemas',
);
const annotations = join(
  project,
  'annotations/src/main/java/com/xiantrimble/schemabindery/annotation',
);

const own = new Map<string, Set<Draft>>();
const old = new Map<string, Set<Draft>>();

function read(file: string, draft: Draft, into: Map<string, Set<Draft>>) {
  const { properties } = JSON.parse(readFileSync(file, 'utf8'));
  for (const keyword of Object.keys(properties ?? {})) {
    if (!into.has(keyword)) into.set(keyword, new Set());
    into.get(keyword)!.add(draft);
  }
}

read(join(metaSchemas, 'draft-04.json'), '4', own);
read(join(metaSchemas, 'draft-06.json'), '6', own);
read(join(metaSchemas, 'draft-07.json'), '7', own);
for (const draft of ['2019-09', '2020-12'] as const) {
  // The meta-schema itself lists what earlier drafts had, and its parts list the draft's keywords.
  read(join(metaSchemas, draft, 'schema.json'), draft, old);
  for (const part of readdirSync(join(metaSchemas, draft, 'meta'))) {
    read(join(metaSchemas, draft, 'meta', part), draft, own);
  }
}
// Draft 4 takes $ref from another specification, so its meta-schema doesn't list it.
own.get('$ref')!.add('4');

const listed = new Set(rows.flatMap(([, entries]) => entries.map(([name]) => name)));
for (const keyword of [...own.keys(), ...old.keys()]) {
  if (!listed.has(keyword)) throw new Error(`The keyword table has no ${keyword}`);
}

const order = (set?: Set<Draft>) => drafts.filter((draft) => set?.has(draft));

export const groups = rows.map(([group, entries]) => ({
  group,
  keywords: entries.map(([name, annotation, link, effect]): Keyword => {
    const file = join(annotations, `${annotation}.java`);
    if (!existsSync(file)) throw new Error(`There is no annotation ${annotation} for ${name}`);
    const source = readFileSync(file, 'utf8');
    if (!['Property', 'Keyword'].includes(annotation) && !source.includes(`value = "${name}"`)) {
      throw new Error(`${annotation} isn't the annotation for ${name}`);
    }
    if (!own.has(name)) throw new Error(`No draft has the keyword ${name}`);
    return { name, annotation, link, effect, drafts: order(own.get(name)), replaced: order(old.get(name)) };
  }),
}));
