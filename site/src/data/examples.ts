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

export interface Example {
  title: string;
  schemas: { name: string; text: string }[];
  styles: Record<
    Style,
    { files: JavaFile[]; warnings: string[]; use?: string; output?: string }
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
