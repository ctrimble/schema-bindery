import { defineRouteMiddleware } from '@astrojs/starlight/route-data';

/** The name alone doesn't say what it is, so the title of every page does. */
export const onRequest = defineRouteMiddleware((context) => {
  const { head, siteTitle } = context.locals.starlightRoute;
  const title = head.find((entry) => entry.tag === 'title');
  if (title?.content?.endsWith(`| ${siteTitle}`)) title.content += ', JSON Schema for Java';
});
