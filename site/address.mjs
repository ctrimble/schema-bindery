/** Where the site is online. The workflow that publishes it gives both, from the repository's settings. */
export const origin = process.env.SITE_ORIGIN || 'https://xiantrimble.com';
/** The folder it is in there, with a slash at both ends. */
export const base = `/${process.env.SITE_BASE ?? 'schema-bindery'}/`.replace(/\/+/g, '/');
