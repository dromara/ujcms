import { defineEventHandler, proxyRequest } from 'h3';

/**
 * Relays the browser's calls to the public REST API (`/api/**`) to Spring, with the visitor's address appended to
 * `X-Forwarded-For` (see server/utils/backend.ts) — a plain routeRules proxy would not add it.
 *
 * Two parts of `/api` are not relayed: `/api/backend/**` (the admin API) and `/api/auth/console/**` (the admin
 * console's login). This site is a public front end; the console is served by Spring itself, on its own address.
 * Relaying them would publish the admin API on the public site's origin for no reason, outside the allow-list and
 * access window an operator may have put in front of the real one.
 */
const NOT_RELAYED = /^\/api\/(backend|auth\/console)(\/|$)/;

export default defineEventHandler((event) => {
  if (NOT_RELAYED.test(event.path)) throw createError({ statusCode: 404 });
  return proxyRequest(event, `${backendOrigin()}${event.path}`, { headers: clientHeaders(event) });
});
