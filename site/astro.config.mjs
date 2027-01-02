import starlight from '@astrojs/starlight';
import { defineConfig } from 'astro/config';
import { base, origin } from './address.mjs';

export default defineConfig({
  site: origin,
  base,
  trailingSlash: 'always',
  integrations: [
    starlight({
      title: 'Schemason',
      description:
        'JSON Schema binding for Java: classes from schema documents, and the documents back from the classes.',
      favicon: '/favicon.svg',
      logo: { src: './src/assets/logo.svg', alt: '' },
      social: [
        { icon: 'github', label: 'GitHub', href: 'https://github.com/ctrimble/schemason' },
      ],
      credits: false,
      routeMiddleware: './src/titles.ts',
      customCss: [
        '@fontsource/ibm-plex-sans/latin-400.css',
        '@fontsource/ibm-plex-sans/latin-600.css',
        '@fontsource/ibm-plex-mono/latin-400.css',
        '@fontsource/ibm-plex-mono/latin-600.css',
        '@fontsource/zilla-slab/latin-600.css',
        './src/styles/site.css',
      ],
      components: {
        Footer: './src/components/Footer.astro',
        Hero: './src/components/Hero.astro',
        PageTitle: './src/components/PageTitle.astro',
        Sidebar: './src/components/Sidebar.astro',
      },
      expressiveCode: {
        themes: ['github-dark', 'github-light'],
        defaultProps: { wrap: true, preserveIndent: true },
        styleOverrides: {
          borderRadius: '0.25rem',
          codeFontFamily: "'IBM Plex Mono', ui-monospace, Menlo, Consolas, monospace",
          codeFontSize: '0.8125rem',
          codeLineHeight: '1.6',
        },
      },
      sidebar: [
        {
          label: 'Start',
          items: [
            'start/getting-started',
            'start/using-the-classes',
            'start/how-types-are-picked',
            'start/reading-and-checking',
            'start/checking-while-parsing',
            'start/jakarta-validation',
            'start/getting-schemas-back',
            'start/classes-and-records',
          ],
        },
        {
          label: 'Mappings',
          items: [
            'mappings/basic-types',
            'mappings/strings',
            'mappings/objects',
            'mappings/arrays-and-tuples',
            'mappings/enums-and-constants',
            'mappings/all-of',
            'mappings/any-of-and-one-of',
            'mappings/not',
            'mappings/conditions',
            'mappings/references',
            'mappings/descriptions-and-unknown-keywords',
          ],
        },
        {
          label: 'Reference',
          items: [
            'reference/keywords',
            'reference/versions',
            'reference/maven-plugin',
            'reference/several-modules',
            'reference/options',
            'reference/conflicting-rules',
            'reference/limits',
            { label: 'All examples', link: '/examples/' },
            { label: 'Javadoc', link: '/apidocs/' },
          ],
        },
      ],
    }),
  ],
});
