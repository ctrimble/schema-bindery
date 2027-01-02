# The website

Shows how JSON Schema maps to Java. It is built with [Astro Starlight](https://starlight.astro.build).

```sh
npm ci
npm run build     # into dist/
npm run dev       # while writing
```

Needs Node 22, Java 17 and Maven.

## Going online

`.github/workflows/site.yml` builds the site for every change on `develop` and puts it on GitHub Pages. It
waits until the repository is public and Settings > Pages > Source is "GitHub Actions". For a pull request
it only builds the site, which shows whether the examples, the Javadoc and the links are all right.

The site is made for one address, `https://xiantrimble.com/schemason/`. The workflow passes the one that
the repository's settings give, as `SITE_ORIGIN` and `SITE_BASE` ([address.mjs](address.mjs)). So links
between pages are relative in `.mdx` files, and use `to()` in components. The build stops at one that leads
out of the site's folder.

`/third-party/` has the licenses of what the pages are made with. Add to `src/data/notices.ts` when the site
gets another font, script or package that ends up in the pages.

## The Javadoc

`npm run build` and `npm run dev` also make one Javadoc for all the modules that people's code calls, in
`public/apidocs/`, which isn't checked in. It is at `/apidocs/` on the site. To make it alone, and see it in
`public/apidocs/index.html`:

```sh
npm run examples
```

Its settings are in [pom.xml](pom.xml), and its first page is [javadoc/overview.html](javadoc/overview.html).
A new library module belongs in `<modules>` there, and its package in one of the `<groups>`. The build stops
at a comment that Javadoc complains about, such as a link to a class that isn't there, and at a link out of
the Javadoc that leads nowhere on the site.

## The projects

`projects/` has small Maven projects that the pages show with `<ProjectFile path="shop/pom.xml" />`.
`npm run build` builds them with the plugin of this checkout, and runs the programs in `shop`, `gson`,
`jsonb` and `orders`, which uses the classes of `people`. Those in `checking` do one thing with each
framework, and the build stops if they don't all print the same. `<ProjectOutput of="shop" />` shows what one printed, and
`<ProjectClass of="order" />` a class that the plugin made there. The plugin's settings are listed from
its own descriptor.

## The examples

Every Java file on the site comes from running the generator of this checkout. `npm run build` does
that first: `tool/` goes through the folders in `examples/` and writes `src/generated/`, which isn't
checked in. The build stops if

- a schema gives no classes, or the classes don't compile, in either style,
- a schema doesn't come back equal from the classes,
- a type's annotations don't lead to the schema that it was made from,
- a value doesn't do what the example says, or the generator warns about rules the example doesn't
  expect it to,
- the code that uses the classes doesn't compile or fails,
- a link on the site leads nowhere, or a keyword of a meta-schema is missing from the table.

An example is a folder:

| File | What it holds |
|---|---|
| `*.json` | The schemas. |
| `example.txt` | `title`, and optionally `order` (of the files), `hide` (nested types), `keep` (annotations that are usually left out), `draft`, `strict`, `validation`, `builders`, and `conflicts` if the generator should warn. |
| `values.txt` | One JSON value to a line. `+` means that it follows the first schema, `-` that it breaks a rule, `!` that it can't be read. |
| `use.java`, or `use.mutable.java` and `use.records.java` | Code that uses the classes. The imports of generated classes are added. What it prints is shown. A line `//// name` starts a step. |
| `fails.java` | Code that the compiler has to refuse, for `<Fails name="folder" />`, which shows what the compiler says. |

A page shows one with `<Example name="folder" />`, short and with the whole files, and its code with `<Use name="folder" />`, or one step of it with `step="name"`.
