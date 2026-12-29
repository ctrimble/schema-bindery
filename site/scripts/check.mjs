/** Checks the built site: every link within it has to lead to a page, and every #name to a place. */
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';

const dist = new URL('../dist/', import.meta.url).pathname;
const pages = readdirSync(dist, { recursive: true }).filter((file) => file.endsWith('.html'));
const ids = new Map();
const text = new Map();

for (const page of pages) {
  const html = readFileSync(join(dist, page), 'utf8');
  text.set(page, html);
  ids.set(page, new Set([...html.matchAll(/\sid="([^"]*)"/g)].map((match) => match[1])));
}

const problems = [];
for (const page of pages) {
  const base = new URL(page.replace(/index\.html$/, ''), 'http://site/');
  for (const [, link] of text.get(page).matchAll(/<a\s[^>]*?href="([^"]*)"/g)) {
    const url = new URL(link.replaceAll('&amp;', '&'), base);
    if (url.host !== 'site') continue;
    const path = decodeURIComponent(url.pathname).slice(1);
    const target = path === '' || path.endsWith('/') ? `${path}index.html` : path;
    if (!existsSync(join(dist, target))) {
      problems.push(`${page} links to ${link}, which isn't there`);
    } else if (url.hash && !ids.get(target)?.has(decodeURIComponent(url.hash.slice(1)))) {
      problems.push(`${page} links to ${link}, but that page has no such place`);
    }
  }
}

if (problems.length > 0) {
  console.error([...new Set(problems)].join('\n'));
  process.exit(1);
}
console.log(`Checked the links of ${pages.length} pages`);
