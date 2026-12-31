/** What the generator made of the examples. `npm run examples` writes the file. */
import generated from '../generated/examples.json';

export type Style = 'mutable' | 'records';

export interface JavaFile {
  path: string;
  /** The whole file. */
  full: string;
  /** The file without imports, Jackson annotations and method bodies. */
  short?: string;
}

export interface Problem {
  at: string;
  /** Where the rule is. A value that can't be read breaks none. */
  rule?: string;
  message: string;
}

export interface Value {
  json: string;
  /** Whether it follows the schema, breaks a rule or can't be read at all. */
  result: 'fits' | 'broken' | 'unreadable';
  problems: Problem[];
}

/** A part of the code that uses an example's classes, and what it prints. */
export interface Step {
  name?: string;
  code: string;
  output: string;
}

export interface Example {
  title: string;
  schemas: { name: string; text: string }[];
  styles: Record<
    Style,
    { files: JavaFile[]; warnings: string[]; use?: Step[]; fails?: Step }
  >;
  values: Value[];
}

export const styles: { style: Style; label: string }[] = [
  { style: 'mutable', label: 'Mutable class' },
  { style: 'records', label: 'Record' },
];

export const examples = generated as Record<string, Example>;

/** An example by its folder's name. An unknown name stops the build. */
export function example(name: string): Example {
  const found = examples[name];
  if (!found) {
    throw new Error(`There is no example ${name}`);
  }
  return found;
}

/** The last part of a path. */
export function fileName(path: string): string {
  return path.slice(path.lastIndexOf('/') + 1);
}

/** The annotations that say where a type comes from, then the others by name. */
const first = ['SchemaDocument', 'JsonSchema'];

/** What the short version of some files leaves out: Jackson's annotations, and which of ours. */
export function leftOut(files: JavaFile[]): { jackson: boolean; annotations: string[] } {
  const imported = files.flatMap((file) =>
    [...file.full.matchAll(/^import com\.xiantrimble\.schemabindery\.(?:annotation|validation)\.(\w+);/gm)]
      .map((match) => match[1])
      .filter((name) => name !== 'Draft' && !new RegExp(`@${name}\\b`).test(file.short ?? '')),
  );
  return {
    jackson: files.some((file) => /^import com\.fasterxml\.jackson\.annotation\./m.test(file.full)),
    annotations: [
      ...first.filter((name) => imported.includes(name)),
      ...[...new Set(imported)].filter((name) => !first.includes(name)).sort(),
    ],
  };
}

/** The lines of a file, counted from 1, that say which schema a type was made from. */
export function traces(code: string): { range: string }[] {
  const lines = code.split('\n');
  const found: { range: string }[] = [];
  lines.forEach((line, i) => {
    if (!/^\s*@(SchemaDocument|JsonSchema)\b/.test(line)) return;
    let end = i;
    if (line.trimEnd().endsWith('(')) while (lines[end].trim() !== ')') end++;
    found.push({ range: `${i + 1}-${end + 1}` });
  });
  return found;
}
