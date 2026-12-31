/** The address of a page of this site, from its path, such as `/start/getting-started/`. */
export const to = (path: string) => import.meta.env.BASE_URL.replace(/\/$/, '') + path;
