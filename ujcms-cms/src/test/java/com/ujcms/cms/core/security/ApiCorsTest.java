package com.ujcms.cms.core.security;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.CorsFilter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 公开接口跨域：列入的来源得到跨域响应头并通过预检；未列入的来源照常处理、只是没有响应头（不能因为开启了跨域就拒绝
 * 反向代理后被误判为跨域的同源请求）；后台接口不在范围内。
 */
class ApiCorsTest {
    private static final String DOCS = "https://docs.example.com";
    private static final String ALLOW_ORIGIN = "Access-Control-Allow-Origin";

    private final CorsFilter filter = ApiCors.filter(List.of(DOCS, " ", "https://*.app.example.com",
            "http://localhost:[*]"));

    /** 一次请求的结果：响应，以及请求是否到达了过滤器之后（即被程序处理） */
    private record Result(MockHttpServletResponse response, boolean handled) {
        String allowOrigin() {
            return response.getHeader(ALLOW_ORIGIN);
        }
    }

    private Result run(MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        return new Result(response, chain.getRequest() != null);
    }

    private static MockHttpServletRequest request(String method, String uri, String origin) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setScheme("http");
        request.setServerName("cms.example.com");
        request.setServerPort(80);
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        return request;
    }

    private static MockHttpServletRequest preflight(String uri, String origin, String method) {
        MockHttpServletRequest request = request("OPTIONS", uri, origin);
        request.addHeader("Access-Control-Request-Method", method);
        request.addHeader("Access-Control-Request-Headers", "authorization, content-type");
        return request;
    }

    @Test
    void allowedOrigin_getsHeaderAndIsHandled() throws Exception {
        Result result = run(request("GET", "/api/site", DOCS));
        assertTrue(result.handled());
        assertEquals(DOCS, result.allowOrigin());
        // 不允许携带凭据
        assertNull(result.response().getHeader("Access-Control-Allow-Credentials"));
        assertTrue(result.response().getHeaders("Vary").contains("Origin"));
    }

    @Test
    void originPatterns_matchSubdomainAndAnyPort() throws Exception {
        assertEquals("https://a.app.example.com", run(request("GET", "/api/site", "https://a.app.example.com")).allowOrigin());
        assertEquals("http://localhost:4173", run(request("GET", "/api/site", "http://localhost:4173")).allowOrigin());
        assertNull(run(request("GET", "/api/site", "https://app.example.com.evil.test")).allowOrigin());
    }

    @Test
    void allowedOrigin_preflightAnsweredWithoutReachingTheHandler() throws Exception {
        Result result = run(preflight("/api/comment", DOCS, "POST"));
        assertEquals(200, result.response().getStatus());
        assertEquals(DOCS, result.allowOrigin());
        assertNotNull(result.response().getHeader("Access-Control-Allow-Methods"));
        assertEquals("authorization, content-type", result.response().getHeader("Access-Control-Allow-Headers"));
        assertEquals("3600", result.response().getHeader("Access-Control-Max-Age"));
        assertFalse(result.handled());
    }

    /**
     * 控制台的登录接口在 /api/auth 之下，但不是公开接口：列入跨域的来源也拿不到它的预检放行、读不到它的响应
     */
    @Test
    void consoleLogin_isNeverOpenedToOtherOrigins() throws Exception {
        Result preflight = run(preflight("/api/auth/console/login", DOCS, "POST"));
        assertEquals(403, preflight.response().getStatus());
        assertNull(preflight.allowOrigin());
        assertFalse(preflight.handled());

        // 实际请求照常交给后面的过滤器（由登录会话过滤器按来源拒绝），只是不带跨域响应头
        Result actual = run(request("POST", "/api/auth/console/login", DOCS));
        assertTrue(actual.handled());
        assertNull(actual.allowOrigin());

        // 换一种写法的同一个地址也一样
        assertNull(run(preflight("/api/auth/consol%65/login", DOCS, "POST")).allowOrigin());
        assertNull(run(request("POST", "/api/auth/consol%65/confirm", DOCS)).allowOrigin());

        // 应用的登录接口仍然是公开接口
        assertEquals(DOCS, run(preflight("/api/auth/jwt/login", DOCS, "POST")).allowOrigin());
    }

    @Test
    void otherOrigin_isHandledAsBeforeWithoutHeader() throws Exception {
        Result result = run(request("POST", "/api/comment", "https://other.example.net"));
        assertTrue(result.handled());
        assertEquals(200, result.response().getStatus());
        assertNull(result.allowOrigin());
    }

    @Test
    void sameOriginBehindTlsProxy_isNotRejected() throws Exception {
        // 浏览器地址是 https://cms.example.com，程序收到的是代理转发来的 http 请求：Spring 判为跨域
        Result result = run(request("POST", "/api/comment", "https://cms.example.com"));
        assertTrue(result.handled());
        assertEquals(200, result.response().getStatus());
    }

    @Test
    void otherOrigin_preflightRejected() throws Exception {
        Result result = run(preflight("/api/comment", "https://other.example.net", "POST"));
        assertEquals(403, result.response().getStatus());
        assertNull(result.allowOrigin());
    }

    @Test
    void noOrigin_untouched() throws Exception {
        Result result = run(request("GET", "/api/site", null));
        assertTrue(result.handled());
        assertNull(result.allowOrigin());
    }

    @Test
    void backendApi_isOutOfScope() throws Exception {
        for (String uri : List.of("/api/backend", "/api/backend/core/user", "/api/backend/core/user/1")) {
            Result actual = run(request("GET", uri, DOCS));
            assertTrue(actual.handled(), uri);
            assertNull(actual.allowOrigin(), uri);
            Result preflight = run(preflight(uri, DOCS, "GET"));
            assertEquals(403, preflight.response().getStatus(), uri);
            assertNull(preflight.allowOrigin(), uri);
        }
    }

    @Test
    void backendApi_encodedPathIsStillOutOfScope() throws Exception {
        // 路径按解码后的值匹配：/api/%62ackend 就是 /api/backend
        MockHttpServletRequest request = request("GET", "/api/%62ackend/core/user", DOCS);
        assertNull(run(request).allowOrigin());
    }

    @Test
    void publicApiWhoseNameStartsWithBackend_isInScope() throws Exception {
        assertEquals(DOCS, run(request("GET", "/api/backends", DOCS)).allowOrigin());
        assertEquals(DOCS, run(request("GET", "/api/env/config", DOCS)).allowOrigin());
    }

    @Test
    void wildcard_allowsAnyOrigin() throws Exception {
        CorsFilter any = ApiCors.filter(List.of("*"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        any.doFilter(request("GET", "/api/site", "https://anywhere.example.org"), response, new MockFilterChain());
        // 回显请求的来源（响应带 Vary: Origin），不是字面的 *
        assertEquals("https://anywhere.example.org", response.getHeader(ALLOW_ORIGIN));
    }

    @Test
    void blankEntriesAreDropped_andAnEmptyListIsOff() {
        assertEquals(List.of(DOCS), ApiCors.origins(List.of("", " " + DOCS + " ", "  ")));
        assertTrue(ApiCors.origins(List.of("", " ")).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> ApiCors.filter(List.of(" ")));
    }
}
