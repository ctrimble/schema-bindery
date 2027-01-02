import { defineRouteMiddleware } from '@astrojs/starlight/route-data';

/** Patterson is a common name, so the title of every page says what it is here. */
export const onRequest = defineRouteMiddleware((context) => {
  const { head, siteTitle } = context.locals.starlightRoute;
  const title = head.find((entry) => entry.tag === 'title');
  if (title?.content?.endsWith(`| ${siteTitle}`)) title.content += ', JSON Schema for Java';
});
