import { defineEventHandler, proxyRequest } from 'h3';

/**
 * Proxies the article sitemaps (`/sitemap-article.xml`, then
 * `/sitemap-article-2.xml`, `/sitemap-article-3.xml`, …, as the backend's
 * `/sitemap.xml` index lists them) to Spring. The other passthrough endpoints
 * are declared as nitro routeRules in nuxt.config.ts, but the radix router
 * can't express a partial-segment wildcard like `sitemap-article-*.xml`, so
 * these live in middleware.
 */
const SITEMAP_ARTICLE = /^\/sitemap-article(-\d+)?\.xml$/;

export default defineEventHandler((event) => {
  if (!SITEMAP_ARTICLE.test(event.path)) return;
  const backendOrigin = process.env.UJCMS_API_BASE ?? 'http://localhost:8080';
  return proxyRequest(event, `${backendOrigin}${event.path}`);
});
