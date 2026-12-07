package com.ujcms.cms.core.security;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 控制台自己的访问地址（docs/spec/console-origin/plan.md）：没有配置时一切照旧；配置之后，别的地址下没有控制台和后台接口，
 * 控制台地址下 {@code /cp/} 之外的页面在沙箱里打开，前台的草稿预览页允许被控制台的来源内嵌。
 * 请求属于哪个地址只看 {@code Host} 请求头。
 */
class ConsoleOriginTest {
    private static final String CSP = "Content-Security-Policy";

    private static MockHttpServletRequest request(String host, String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.addHeader(HttpHeaders.HOST, host);
        return request;
    }

    // region 解析与匹配

    @Test
    void unconfiguredMeansEveryAddressIsTheConsole() {
        ConsoleOrigin origin = ConsoleOrigin.parse(" ");

        assertFalse(origin.isConfigured());
        assertTrue(origin.matches(request("www.example.com", "/cp/")));
        assertTrue(origin.matches(new MockHttpServletRequest("GET", "/cp/")), "没有 Host 也算");
    }

    @Test
    void theHostHeaderDecides() {
        ConsoleOrigin origin = ConsoleOrigin.parse("https://admin.example.com");

        assertTrue(origin.isConfigured());
        assertTrue(origin.matchesHost("admin.example.com"));
        assertTrue(origin.matchesHost("ADMIN.Example.com"), "主机名不分大小写");
        assertTrue(origin.matchesHost("admin.example.com:443"), "写出默认端口的也是它");
        assertFalse(origin.matchesHost("www.example.com"));
        assertFalse(origin.matchesHost("admin.example.com.evil.test"));
        assertFalse(origin.matchesHost("admin.example.com:8443"), "另一个端口是另一个来源");
        assertFalse(origin.matchesHost(null));
        assertFalse(origin.matchesHost(""));
    }

    /**
     * 同一个主机名用端口分开前台和控制台时，端口必须对得上：Cookie 不分端口，前台地址下的请求也带着控制台的 Cookie
     */
    @Test
    void anExplicitPortMustMatch() {
        ConsoleOrigin origin = ConsoleOrigin.parse("http://10.1.2.3:8081");

        assertTrue(origin.matchesHost("10.1.2.3:8081"));
        assertFalse(origin.matchesHost("10.1.2.3:8080"));
        assertFalse(origin.matchesHost("10.1.2.3"), "没有写端口的是默认端口，不是 8081");
    }

    /**
     * 页面里的脚本改不了 Host，却可以给同源的请求自带 X-Forwarded-Host：它不能用来冒充控制台地址
     */
    @Test
    void aForwardedHostHeaderIsNotConsulted() {
        ConsoleOrigin origin = ConsoleOrigin.parse("https://admin.example.com");
        MockHttpServletRequest forged = request("www.example.com", "/api/backend/core/user");
        forged.addHeader("X-Forwarded-Host", "admin.example.com");

        assertFalse(origin.matches(forged));
    }

    @Test
    void severalOriginsAndTheirFrameAncestors() {
        ConsoleOrigin origin = ConsoleOrigin.parse("https://admin.example.com, http://10.1.2.3:8081 ,https://[::1]:8443/");

        assertTrue(origin.matchesHost("admin.example.com"));
        assertTrue(origin.matchesHost("10.1.2.3:8081"));
        assertTrue(origin.matchesHost("[::1]:8443"));
        assertEquals("https://admin.example.com http://10.1.2.3:8081 https://[::1]:8443", origin.frameAncestors());
        // 默认端口不写进来源
        assertEquals("http://a.test", ConsoleOrigin.parse("http://a.test:80").frameAncestors());
    }

    /**
     * 写错的配置在启动时就停下来：悄悄当作没有配置，运维以为隔开了其实没有
     */
    @Test
    void aMalformedValueFailsLoudly() {
        for (String value : List.of("admin.example.com", "//admin.example.com", "ftp://admin.example.com",
                "https://admin.example.com/cp/", "https://admin.example.com?x=1", "https://user@admin.example.com",
                "https://")) {
            assertThrows(IllegalArgumentException.class, () -> ConsoleOrigin.parse(value), value);
        }
    }

    // endregion

    // region 过滤器

    private static MockHttpServletResponse run(String configured, MockHttpServletRequest request, String contentType)
            throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new ConsoleOriginFilter(ConsoleOrigin.parse(configured)).doFilter(request, response,
                new MockFilterChain(new jakarta.servlet.http.HttpServlet() {
                    @Override
                    protected void service(jakarta.servlet.http.HttpServletRequest req, HttpServletResponse resp) {
                        if (contentType != null) {
                            resp.setContentType(contentType);
                        }
                    }
                }));
        return response;
    }

    @Test
    void withoutTheSettingNothingChanges() throws Exception {
        MockHttpServletResponse response = run("", request("www.example.com", "/api/backend/core/user"), null);
        assertEquals(200, response.getStatus());

        response = run("", request("www.example.com", "/article/1"), "text/html;charset=UTF-8");
        assertNull(response.getHeader(CSP));
    }

    @Test
    void otherAddressesHaveNoConsoleAndNoBackendApi() throws Exception {
        String configured = "https://admin.example.com";
        for (String uri : List.of("/cp/", "/cp/index.html", "/cp", "/api/backend/core/user", "/api/auth/console/login",
                "/c%70/index.html", "/api/backend%2fcore/user", "/api/auth/consol%65/login")) {
            assertEquals(404, run(configured, request("www.example.com", uri), null).getStatus(), uri);
        }
        // 公开接口、前台页面照常，也不加沙箱
        MockHttpServletResponse page = run(configured, request("www.example.com", "/article/1"), "text/html");
        assertEquals(200, page.getStatus());
        assertNull(page.getHeader(CSP));
        assertEquals(200, run(configured, request("www.example.com", "/api/env/config"), null).getStatus());
    }

    @Test
    void onTheConsoleAddressOnlyConsolePagesAreLive() throws Exception {
        String configured = "https://admin.example.com";
        // 控制台自己的页面：不加沙箱（它的策略由 SecurityHeadersFilter 给）
        MockHttpServletResponse console = run(configured, request("admin.example.com", "/cp/index.html"), "text/html");
        assertNull(console.getHeader(CSP));

        // 其余页面类的响应：前台页面、上传或主题目录里的 HTML / SVG / XML、接口返回的 HTML 错误页
        for (String uri : List.of("/article/1", "/uploads/1/a.html", "/themes/1/default/assets/a.svg", "/api/x",
                "/cp/../article/1", "/c%70/../article/1")) {
            for (String type : List.of("text/html;charset=UTF-8", "image/svg+xml", "application/xml")) {
                MockHttpServletResponse response = run(configured, request("admin.example.com", uri), type);
                String csp = response.getHeader(CSP);
                assertNotNull(csp, uri + " " + type);
                assertTrue(csp.startsWith("sandbox"), csp);
                assertFalse(csp.contains("allow-same-origin"), "沙箱里的文档不能与控制台同源");
                assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
            }
        }
        // 图片、脚本、样式、接口的 JSON 不是页面：控制台照常使用
        for (String type : List.of("image/png", "text/javascript", "text/css", "application/json")) {
            assertNull(run(configured, request("admin.example.com", "/uploads/1/a"), type).getHeader(CSP), type);
        }
        // 后台接口在这个地址下可用
        assertEquals(200, run(configured, request("admin.example.com", "/api/backend/core/user"),
                "application/json").getStatus());
    }

    @Test
    void theRootOfTheConsoleAddressLeadsToTheConsole() throws Exception {
        MockHttpServletRequest request = request("admin.example.com", "/ujcms/");
        request.setContextPath("/ujcms");

        MockHttpServletResponse response = run("https://admin.example.com", request, null);

        assertEquals("/ujcms/cp/", response.getRedirectedUrl());
        // 前台地址的首页照常
        assertNull(run("https://admin.example.com", request("www.example.com", "/"), "text/html").getRedirectedUrl());
    }

    // endregion

    // region 草稿预览页的内嵌

    /**
     * 控制台自己的内容安全策略默认只允许内嵌同源的页面。控制台换了地址之后，构建器的预览来自站点的地址：
     * 要在 frame-src 里点名这些来源，否则浏览器不加载预览
     */
    @Test
    void theConsolePolicyMayFrameTheSiteOrigins() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new SecurityHeadersFilter(false, false, Map::of, List::of, ConsoleOrigin.parse("https://admin.example.com"),
                () -> List.of("https://www.example.com", "http://10.1.2.3:8080", "javascript:alert(1)", "https://x.test/path"))
                .doFilter(request("admin.example.com", "/cp/index.html"), response, new MockFilterChain());

        String csp = response.getHeader(CSP);
        assertTrue(csp.contains("frame-src 'self' https://www.example.com http://10.1.2.3:8080"), csp);
        assertFalse(csp.contains("javascript:"), "不是来源的写法不进策略");
        assertFalse(csp.contains("x.test"), "带路径的不是来源");
        assertTrue(csp.contains("frame-ancestors 'none'"), "控制台自己仍然不允许被内嵌");

        // 没有配置控制台地址：策略里没有 frame-src，沿用 default-src 'self'
        response = new MockHttpServletResponse();
        new SecurityHeadersFilter(false, false, Map::of, List::of, ConsoleOrigin.parse(""),
                () -> List.of("https://www.example.com"))
                .doFilter(request("www.example.com", "/cp/index.html"), response, new MockFilterChain());
        assertFalse(response.getHeader(CSP).contains("frame-src"), response.getHeader(CSP));
    }

    private static MockHttpServletResponse headers(String configured, MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new SecurityHeadersFilter(false, false, Map::of, List::of, ConsoleOrigin.parse(configured), List::of)
                .doFilter(request, response, new MockFilterChain());
        return response;
    }

    @Test
    void theDraftPreviewMayBeFramedByTheConsoleOrigin() throws Exception {
        MockHttpServletRequest preview = request("www.example.com", "/");
        preview.addParameter("_preview", "draft");

        MockHttpServletResponse response = headers("https://admin.example.com", preview);

        assertEquals("frame-ancestors https://admin.example.com", response.getHeader(CSP));
        assertNull(response.getHeader("X-Frame-Options"), "有了 frame-ancestors，SAMEORIGIN 只会把控制台挡在外面");

        // 不是预览的页面仍然不允许任何内嵌
        assertEquals("DENY", headers("https://admin.example.com", request("www.example.com", "/"))
                .getHeader("X-Frame-Options"));
    }

    @Test
    void withoutTheSettingThePreviewIsFramedSameOriginAsBefore() throws Exception {
        MockHttpServletRequest preview = request("www.example.com", "/");
        preview.addParameter("_preview", "draft");

        MockHttpServletResponse response = headers("", preview);

        assertEquals("SAMEORIGIN", response.getHeader("X-Frame-Options"));
        assertNull(response.getHeader(CSP));
    }

    // endregion
}
