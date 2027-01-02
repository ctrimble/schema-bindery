/** The licenses of what is in the pages beside this project's own work, from the installed packages. */
import { readFileSync, readdirSync } from 'node:fs';

const read = (path: string) => readFileSync(path, 'utf8').trim();

// Which ones there are depends on the JDK. Each starts with a heading like "## jQuery v3.7.1".
const legal = 'public/apidocs/legal';
const javadoc = readdirSync(legal)
  .filter((file) => file.endsWith('.md'))
  .sort()
  .map((file) => read(`${legal}/${file}`))
  .map((text) => ({
    name: text.match(/^## (.*?)(?: v[\d.]+)?$/m)?.[1] ?? 'A part of the Javadoc',
    what: 'the Javadoc',
    text: text.replace(/^#+ .*\n/gm, '').replace(/^ *(```|<pre>|<\/pre>) *$/gm, '').trim(),
  }));

export const notices = [
  { name: 'Starlight', what: 'the layout, its styles and its scripts', text: read('node_modules/@astrojs/starlight/LICENSE') },
  { name: 'Astro', what: 'the script that loads pages ahead', text: read('node_modules/astro/LICENSE') },
  {
    name: 'Vite',
    what: 'the script that loads other scripts',
    // The rest of the file is about packages that only the build uses.
    text: read('node_modules/vite/LICENSE.md').split('\n# Licenses of bundled dependencies')[0].replace(/^# .*\n/, '').trim(),
  },
  { name: 'Expressive Code', what: 'the code blocks', text: read('node_modules/@expressive-code/core/LICENSE') },
  { name: 'Pagefind', what: 'the search', text: read('node_modules/pagefind/LICENSE/LICENSE').split('\nIncludes other software')[0].trim() },
  { name: 'Svelte', what: "a part of Pagefind's search box", text: read('notices/svelte.txt') },
  { name: 'IBM Plex Sans', what: 'the font of the text', text: read('node_modules/@fontsource/ibm-plex-sans/LICENSE') },
  { name: 'IBM Plex Mono', what: 'the font of the code', text: read('node_modules/@fontsource/ibm-plex-mono/LICENSE') },
  { name: 'Zilla Slab', what: 'the font of the headings', text: read('node_modules/@fontsource/zilla-slab/LICENSE') },
  ...javadoc,
];
