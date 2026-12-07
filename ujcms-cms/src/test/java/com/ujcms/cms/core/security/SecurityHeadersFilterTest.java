package com.ujcms.cms.core.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.security.Principal;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Unit tests for {@link SecurityHeadersFilter}.
 *
 * <p>Covers the route → policy classification table documented on the filter, plus the
 * per-request CSP nonce contract (random per request, base64 16 bytes, exposed under the
 * documented request attribute, embedded in the CSP header value).
 *
 * <p>Phase 6 follow-up: closes Open items C-1 ({@code Cache-Control}) + C-2 ({@code
 * Content-Security-Policy}).
 */
class SecurityHeadersFilterTest {

    private static final String CACHE_CONTROL = "Cache-Control";
    private static final String CSP = "Content-Security-Policy";

    private MockHttpServletResponse runFilter(MockHttpServletRequest req) throws Exception {
        MockHttpServletResponse resp = new MockHttpServletResponse();
        new SecurityHeadersFilter().doFilter(req, resp, new MockFilterChain());
        return resp;
    }

    // ------------------------------------------------------ page bucket (browser-private)

    @Test
    void anonymousHomeGet_setsPrivateFiveMinuteCache_andVaryCookie_andNoCsp() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/");
        MockHttpServletResponse resp = runFilter(req);

        // 前台页按会话渲染：仅访客自己的浏览器可缓存（private），CDN / 反向代理不得存储；Vary: Cookie 让浏览器在
        // 登录 / 登出（会话 Cookie 变化）后重新取页，而不是回放登录前缓存的匿名页。
        assertEquals("private, max-age=300, must-revalidate", resp.getHeader(CACHE_CONTROL));
        assertEquals(List.of("Cookie"), resp.getHeaders("Vary"));
        // CSP is intentionally NOT emitted on public buckets — see SecurityHeadersFilter Javadoc.
        // The nonce request attribute is still published so templates with nonce="{{csp_nonce}}"
        // continue to render correctly; the browser ignores a nonce attribute when no CSP is set.
        assertNull(resp.getHeader(CSP), "public routes no longer ship CSP");
        assertNotNull(req.getAttribute(SecurityHeadersFilter.CSP_NONCE_ATTRIBUTE),
                "nonce attribute still published for template compatibility");
    }

    @Test
    void anonymousChannelGet_setsPrivateFiveMinuteCache() throws Exception {
        MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", "/channel/news"));
        assertEquals("private, max-age=300, must-revalidate", resp.getHeader(CACHE_CONTROL));
    }

    @Test
    void anonymousArticleGet_setsPrivateFiveMinuteCache() throws Exception {
        MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", "/article/3"));
        assertEquals("private, max-age=300, must-revalidate", resp.getHeader(CACHE_CONTROL));
    }

    @Test
    void searchRoot_isBrowserCacheable() throws Exception {
        MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", "/search"));
        assertEquals("private, max-age=300, must-revalidate", resp.getHeader(CACHE_CONTROL));
    }

    @Test
    void anonymousTagGet_setsPrivateFiveMinuteCache() throws Exception {
        MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", "/tag/9"));
        assertEquals("private, max-age=300, must-revalidate", resp.getHeader(CACHE_CONTROL));
    }

    // ------------------------------------------------------- long-cache (sitemap / RSS)

    @Test
    void sitemapGet_setsOneHourSharedCache_andNoCsp() throws Exception {
        MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", "/sitemap.xml"));
        // 订阅源与访客身份无关，是唯一允许共享缓存（public）的桶，也不带 Vary: Cookie
        assertEquals("public, max-age=3600, must-revalidate", resp.getHeader(CACHE_CONTROL));
        assertTrue(resp.getHeaders("Vary").isEmpty(), "feeds do not depend on the viewer");
        assertNull(resp.getHeader(CSP), "public buckets no longer ship CSP");
    }

    @Test
    void sitemapArticlePagedGet_setsOneHourCache() throws Exception {
        MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", "/sitemap-article-2.xml"));
        assertEquals("public, max-age=3600, must-revalidate", resp.getHeader(CACHE_CONTROL));
    }

    @Test
    void rssGet_setsOneHourCache() throws Exception {
        MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", "/rss"));
        assertEquals("public, max-age=3600, must-revalidate", resp.getHeader(CACHE_CONTROL));
    }

    // -------------------------------------------------------- backoffice (looser CSP)

    @Test
    void subDirSiteSitemapAndRss_setOneHourCache() throws Exception {
        // 子目录站点（/en/...）：公共桶前缀按去掉首段后的路径匹配（plan.md D14）
        for (String path : new String[]{"/en/sitemap.xml", "/en/sitemap-article-2.xml", "/zh-cn/rss",
                "/robots.txt", "/en/robots.txt", "/llms.txt", "/en/llms.txt"}) {
            MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", path));
            assertEquals("public, max-age=3600, must-revalidate", resp.getHeader(CACHE_CONTROL), path);
        }
    }

    @Test
    void subDirSitePages_setPrivateFiveMinuteCache() throws Exception {
        for (String path : new String[]{"/en/channel/news", "/en/article/100", "/en/tag/1", "/en/search"}) {
            MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", path));
            assertEquals("private, max-age=300, must-revalidate", resp.getHeader(CACHE_CONTROL), path);
        }
    }

    @Test
    void subDirStripping_neverReachesPrivatePrefixes() throws Exception {
        // 私有桶先判定：/cp/、/api/ 下的同名路径不因首段剥离而进入公共桶；裸首段不是子目录首页
        assertEquals("no-store", runFilter(new MockHttpServletRequest("GET", "/api/sitemap.xml")).getHeader(CACHE_CONTROL));
        assertEquals("no-store", runFilter(new MockHttpServletRequest("GET", "/login/sitemap.xml")).getHeader(CACHE_CONTROL));
        assertEquals("no-store", runFilter(new MockHttpServletRequest("GET", "/en")).getHeader(CACHE_CONTROL));
        assertEquals("no-store", runFilter(new MockHttpServletRequest("GET", "/en/")).getHeader(CACHE_CONTROL));
        assertEquals("/sitemap.xml", SecurityHeadersFilter.stripSubDir("/en/sitemap.xml"));
        assertEquals("/sitemap.xml", SecurityHeadersFilter.stripSubDir("/sitemap.xml"));
        assertEquals("/", SecurityHeadersFilter.stripSubDir("/"));
    }

    @Test
    void errorOnACacheablePath_isNoStore() throws Exception {
        // 可缓存地址答了错误：错误页不沿用页面、站点地图的缓存时间（D052）
        for (String path : new String[]{"/article/3", "/sitemap.xml"}) {
            MockHttpServletResponse resp = new MockHttpServletResponse();
            new SecurityHeadersFilter().doFilter(new MockHttpServletRequest("GET", path), resp,
                    (req, res) -> ((jakarta.servlet.http.HttpServletResponse) res).sendError(404));
            assertEquals("no-store", resp.getHeader(CACHE_CONTROL), path);
        }
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertThrows(IllegalStateException.class, () -> new SecurityHeadersFilter().doFilter(
                new MockHttpServletRequest("GET", "/"), resp, (req, res) -> {
                    throw new IllegalStateException("boom");
                }));
        assertEquals("no-store", resp.getHeader(CACHE_CONTROL));
        MockHttpServletResponse ok = runFilter(new MockHttpServletRequest("GET", "/article/3"));
        assertEquals("private, max-age=300, must-revalidate", ok.getHeader(CACHE_CONTROL));
    }

    @Test
    void frontendApi_isNeverCached() throws Exception {
        // 浏览计数、顶踩数这些前台接口不能被浏览器缓存（D061）；frontend 不能被当作子目录站点剥掉
        assertEquals("no-store", runFilter(new MockHttpServletRequest("GET", "/frontend/article/view/1")).getHeader(CACHE_CONTROL));
        assertEquals("no-store", runFilter(new MockHttpServletRequest("GET", "/frontend/article/buffer/1")).getHeader(CACHE_CONTROL));
    }

    @Test
    void staticPagesAndCustomPrefixes_areBrowserCacheable() throws Exception {
        // 程序直接发送的静态页（D060）与改过的栏目、文章访问地址（D062）同前台页
        String page = "private, max-age=300, must-revalidate";
        assertEquals(page, runFilter(new MockHttpServletRequest("GET", "/channels/news/index.html")).getHeader(CACHE_CONTROL));
        assertEquals(page, runFilter(new MockHttpServletRequest("GET", "/articles/42.html")).getHeader(CACHE_CONTROL));
        MockHttpServletResponse resp = new MockHttpServletResponse();
        new SecurityHeadersFilter(false, java.util.Map::of, () -> List.of("/categories/"))
                .doFilter(new MockHttpServletRequest("GET", "/categories/news"), resp, new MockFilterChain());
        assertEquals(page, resp.getHeader(CACHE_CONTROL));
        assertEquals("no-store", runFilter(new MockHttpServletRequest("GET", "/categories/news")).getHeader(CACHE_CONTROL));
    }

    @Test
    void cpRoute_setsNoStore_andLooserCsp() throws Exception {
        MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", "/cp/index.html"));

        assertEquals("no-store", resp.getHeader(CACHE_CONTROL));
        String csp = resp.getHeader(CSP);
        assertNotNull(csp, "backoffice gets a CSP, just looser than the public one");
        assertTrue(csp.contains("'unsafe-inline'"), "ElementPlus needs unsafe-inline");
        assertTrue(csp.contains("'unsafe-eval'"), "ElementPlus runtime template compile needs unsafe-eval");
        assertTrue(csp.contains("font-src 'self' data:"),
                "bpmn-js palette icon font is base64 data: URIs; without font-src data: the flow designer shows tofu");
        assertTrue(csp.contains("media-src 'self' blob:"),
                "audio/video uploads read duration and the cover frame from a blob: URL; without media-src blob: they stay empty");
    }

    // -------------------------------------------------------------- private (no CSP)

    @Test
    void apiRoute_setsNoStore_noCsp() throws Exception {
        MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", "/api/article/3"));

        assertEquals("no-store", resp.getHeader(CACHE_CONTROL));
        assertNull(resp.getHeader(CSP), "/api responses do not set CSP — JSON, not HTML");
    }

    @Test
    void loginRoute_setsNoStore() throws Exception {
        MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", "/login"));
        assertEquals("no-store", resp.getHeader(CACHE_CONTROL));
    }

    @Test
    void settingsRoute_setsNoStore() throws Exception {
        MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", "/settings/profile"));
        assertEquals("no-store", resp.getHeader(CACHE_CONTROL));
    }

    @Test
    void postRequest_neverCaches_evenOnPublicRoute() throws Exception {
        // POST /article/3/something would never be cacheable per HTTP semantics.
        MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("POST", "/article/3"));
        assertEquals("no-store", resp.getHeader(CACHE_CONTROL));
    }

    @Test
    void previewDraftRequest_setsNoStore_evenOnPublicRoute() throws Exception {
        // 草稿预览（Phase 7 / §7.0）：带 _preview=draft 的首页 GET 绝不能落入可缓存桶——草稿内容
        // 含未发布卡片，公共缓存命中会泄漏给匿名用户。本过滤器先于安全链运行，故按查询参数判定，
        // 不依赖此时尚未置上的认证。
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/");
        req.setParameter("_preview", "draft");
        MockHttpServletResponse resp = runFilter(req);
        assertEquals("no-store", resp.getHeader(CACHE_CONTROL));
    }

    @Test
    void themePreviewRequest_setsNoStore_evenOnPublicRoute() throws Exception {
        // 主题预览覆盖（P2-1）：带 _theme 的首页 GET 绝不能落入可缓存桶——候选主题渲染被公共缓存
        // 命中会把未激活主题回放给匿名访客。同 _preview=draft，按查询参数判定。
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/");
        req.setParameter("_theme", "candidate");
        MockHttpServletResponse resp = runFilter(req);
        assertEquals("no-store", resp.getHeader(CACHE_CONTROL));
    }

    @Test
    void noStoreBuckets_carryNoVaryCookie() throws Exception {
        for (String path : new String[]{"/login", "/settings/profile", "/api/article/3", "/cp/index.html"}) {
            MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", path));
            assertEquals("no-store", resp.getHeader(CACHE_CONTROL), path);
            assertTrue(resp.getHeaders("Vary").isEmpty(), path);
        }
    }

    @Test
    void containerPrincipal_doesNotChangeThePagePolicy() throws Exception {
        // 本过滤器先于安全链运行，容器层的 getUserPrincipal() 在生产中恒为 null，不能据此判定登录态：
        // 已认证响应的 no-store 由前台安全链内的 AuthenticatedCacheControlFilter 在认证之后改写
        // （AuthenticatedCacheControlFilterTest）。这里固定的是"不依赖容器 principal"这一事实。
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/");
        Principal user = mock(Principal.class);
        when(user.getName()).thenReturn("admin");
        req.setUserPrincipal(user);

        MockHttpServletResponse resp = runFilter(req);
        assertEquals("private, max-age=300, must-revalidate", resp.getHeader(CACHE_CONTROL));
    }

    // ----------------------------------------------------------- X-Frame-Options

    private static final String XFO = "X-Frame-Options";

    @Test
    void pageRoute_setsFrameOptionsDeny() throws Exception {
        // 默认对所有响应 DENY，禁止任何内嵌（点击劫持防护）。
        MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", "/"));
        assertEquals("DENY", resp.getHeader(XFO));
    }

    @Test
    void apiRoute_setsFrameOptionsDeny() throws Exception {
        MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", "/api/article/3"));
        assertEquals("DENY", resp.getHeader(XFO));
    }

    @Test
    void backofficeRouteUnderContextPath_stillGetsCsp() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/ujcms/cp/index.html");
        req.setContextPath("/ujcms");
        MockHttpServletResponse resp = runFilter(req);
        assertNotNull(resp.getHeader(CSP), "console pages under a context path keep the backoffice CSP");
        assertEquals("no-store", resp.getHeader(CACHE_CONTROL));
    }

    @Test
    void backofficeRoute_setsFrameOptionsDeny() throws Exception {
        MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", "/cp/index.html"));
        assertEquals("DENY", resp.getHeader(XFO));
    }

    @Test
    void draftPreview_setsFrameOptionsSameOrigin() throws Exception {
        // 草稿预览页（?_preview=draft）降为 SAMEORIGIN，令控制台「实时预览」可同源内嵌前台页面；
        // 仍只允许同源，跨源点击劫持依旧被拦截。
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/");
        req.setParameter("_preview", "draft");
        MockHttpServletResponse resp = runFilter(req);
        assertEquals("SAMEORIGIN", resp.getHeader(XFO));
    }

    // --------------------------------------------------------------- nonce contract

    @Test
    void nonceIsBase64NoPadding_andSixteenBytes() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/");
        runFilter(req);

        String nonce = (String) req.getAttribute(SecurityHeadersFilter.CSP_NONCE_ATTRIBUTE);
        assertNotNull(nonce, "filter must publish nonce as request attribute");
        // Base64-no-padding of 16 bytes is exactly 22 characters (ceil(16*4/3) without trailing =).
        assertEquals(22, nonce.length(),
                "16-byte base64-no-padding nonce should be 22 chars; got: " + nonce);
        // Must round-trip through standard base64 (with padding restored).
        byte[] decoded = Base64.getDecoder().decode(nonce + "==");
        assertEquals(16, decoded.length);
    }

    @Test
    void successiveRequestsGetDifferentNonces() throws Exception {
        MockHttpServletRequest req1 = new MockHttpServletRequest("GET", "/");
        MockHttpServletRequest req2 = new MockHttpServletRequest("GET", "/");
        SecurityHeadersFilter filter = new SecurityHeadersFilter();
        filter.doFilter(req1, new MockHttpServletResponse(), new MockFilterChain());
        filter.doFilter(req2, new MockHttpServletResponse(), new MockFilterChain());

        String n1 = (String) req1.getAttribute(SecurityHeadersFilter.CSP_NONCE_ATTRIBUTE);
        String n2 = (String) req2.getAttribute(SecurityHeadersFilter.CSP_NONCE_ATTRIBUTE);
        assertNotNull(n1);
        assertNotNull(n2);
        assertNotEquals(n1, n2, "each request must get a fresh nonce");
    }

    @Test
    void privateRoute_stillSetsNonceAttribute_butNoCspHeader() throws Exception {
        // The nonce attribute is set unconditionally so a private route that happens to render a
        // template page (rare but possible — e.g. a member page rendered via FreeMarker) still has
        // a nonce available even though the filter doesn't ship a CSP header for that bucket.
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/env/csrf");
        MockHttpServletResponse resp = runFilter(req);

        assertNotNull(req.getAttribute(SecurityHeadersFilter.CSP_NONCE_ATTRIBUTE),
                "nonce attribute is published on every request");
        assertNull(resp.getHeader(CSP), "/api routes never get a CSP header");
    }

    // ----------------------------------------------------------------- HSTS (Phase 4 / G6)

    private static final String HSTS = "Strict-Transport-Security";

    @Test
    void hstsDisabledByDefault() throws Exception {
        MockHttpServletResponse resp = new MockHttpServletResponse();
        new SecurityHeadersFilter().doFilter(new MockHttpServletRequest("GET", "/"), resp, new MockFilterChain());
        assertNull(resp.getHeader(HSTS), "HSTS must be off unless https-enabled");
    }

    @Test
    void hstsEmittedWhenEnabled_onEveryBucket() throws Exception {
        for (String uri : new String[] {"/", "/cp/index", "/api/backend/core/user", "/article/1"}) {
            MockHttpServletResponse resp = new MockHttpServletResponse();
            new SecurityHeadersFilter(true).doFilter(
                    new MockHttpServletRequest("GET", uri), resp, new MockFilterChain());
            assertEquals("max-age=31536000; includeSubDomains", resp.getHeader(HSTS), "HSTS on " + uri);
        }
    }

    // ------------------------------------------- Referrer-Policy, frame-ancestors, Service Worker

    @Test
    void everyResponseStatesTheReferrerPolicy() throws Exception {
        // 预览地址里带着短期的预览令牌、前台登录码：跨站只给出来源，不带路径和参数
        for (String uri : new String[]{"/", "/cp/index.html", "/api/article/3", "/login"}) {
            MockHttpServletResponse resp = runFilter(new MockHttpServletRequest("GET", uri));
            assertEquals("strict-origin-when-cross-origin", resp.getHeader("Referrer-Policy"), uri);
        }
    }

    @Test
    void theConsoleCannotBeFramed() throws Exception {
        String csp = runFilter(new MockHttpServletRequest("GET", "/cp/index.html")).getHeader(CSP);

        assertTrue(csp.contains("frame-ancestors 'none'"), csp);
    }

    @Test
    void serviceWorkerScriptsAreNotServed() throws Exception {
        // 浏览器取 Service Worker 的脚本时带着这个请求头。Service Worker 注册后长期驻留，退出登录、改密都清除不了它
        for (String uri : new String[]{"/sw.js", "/themes/1/default/assets/js/sw.js", "/uploads/sw.js"}) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", uri);
            req.addHeader("Service-Worker", "script");
            MockHttpServletResponse resp = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();

            new SecurityHeadersFilter().doFilter(req, resp, chain);

            assertEquals(404, resp.getStatus(), uri);
            assertNull(chain.getRequest(), "the request must not reach the application: " + uri);
        }
        // 同一个文件当普通脚本取，照常提供
        MockFilterChain chain = new MockFilterChain();
        new SecurityHeadersFilter().doFilter(new MockHttpServletRequest("GET", "/sw.js"), new MockHttpServletResponse(),
                chain);
        assertNotNull(chain.getRequest());
    }

    @Test
    void serviceWorkersCanBeAllowedByConfiguration() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/sw.js");
        req.addHeader("Service-Worker", "script");
        MockFilterChain chain = new MockFilterChain();

        new SecurityHeadersFilter(false, true, java.util.Map::of, java.util.List::of)
                .doFilter(req, new MockHttpServletResponse(), chain);

        assertNotNull(chain.getRequest());
    }

    private static void assertNull(Object o, String message) {
        assertTrue(o == null, message);
    }
}
