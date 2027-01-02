/**
 * Checks the built site. Everything that a page links to or loads from the site itself has to be in
 * the site's folder and has to be there, and every #name has to lead to a place.
 */
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import { base, origin } from '../address.mjs';

const dist = new URL('../dist/', import.meta.url).pathname;
const files = readdirSync(dist, { recursive: true });
const pages = files.filter((file) => file.endsWith('.html'));
/** As in `<init>`, the name that Javadoc gives the place of a constructor. */
const plain = (text) => text.replaceAll('&lt;', '<').replaceAll('&gt;', '>').replaceAll('&amp;', '&');
const ids = new Map();
const text = new Map();

for (const page of pages) {
  const html = readFileSync(join(dist, page), 'utf8');
  text.set(page, html);
  ids.set(page, new Set([...html.matchAll(/\sid="([^"]*)"/g)].map((match) => plain(match[1]))));
}

const problems = new Set();
function check(from, link) {
  const url = new URL(plain(link), origin + base + from.replace(/(?<=^|\/)index\.html$/, ''));
  if (url.origin !== new URL(origin).origin) return;
  if (!url.pathname.startsWith(base)) {
    problems.add(`${from} leads to ${link}, which is outside ${base}`);
    return;
  }
  const path = decodeURIComponent(url.pathname.slice(base.length));
  const target = path === '' || path.endsWith('/') ? `${path}index.html` : path;
  if (!existsSync(join(dist, target))) {
    problems.add(`${from} leads to ${link}, which isn't there`);
  } else if (url.hash && !ids.get(target)?.has(decodeURIComponent(url.hash.slice(1)))) {
    problems.add(`${from} links to ${link}, but that page has no such place`);
  }
}

for (const page of pages) {
  for (const [tag, link] of text.get(page).matchAll(/<[a-z][^>]*?\s(?:href|src)="([^"]*)"/g)) {
    // It names an address of its own, though it is shown at every one that isn't there.
    if (page === '404.html' && tag.includes('rel="canonical"')) continue;
    check(page, link);
  }
}
// Javadoc's own styles name a font that not every JDK has.
for (const file of files.filter((name) => name.endsWith('.css') && !name.startsWith('apidocs/'))) {
  for (const [, link] of readFileSync(join(dist, file), 'utf8').matchAll(/url\("?((?!data:)[^)"]+)/g)) check(file, link);
}

if (problems.size > 0) {
  console.error([...problems].join('\n'));
  process.exit(1);
}
console.log(`Checked the links of ${pages.length} pages under ${origin}${base}`);
