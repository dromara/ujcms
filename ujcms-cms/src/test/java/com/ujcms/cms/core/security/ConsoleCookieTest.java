package com.ujcms.cms.core.security;

import com.ujcms.cms.core.support.SecurityProperties;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 控制台的会话 Cookie（docs/spec/login-session/plan.md D2）：页面脚本读不到，别的网站发起的请求不带它，
 * 只随接口请求发送；HTTPS 下加 Secure 并改用带前缀的名称，且只认这个名称。
 */
class ConsoleCookieTest {
    private final SecurityProperties securityProperties = new SecurityProperties();
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    private ConsoleCookie cookie() {
        return new ConsoleCookie(securityProperties);
    }

    @Test
    void theCookieIsHttpOnlyStrictAndScopedToTheApi() {
        cookie().write(request, response, "100.secret");

        String header = response.getHeader(HttpHeaders.SET_COOKIE);
        assertTrue(header.startsWith("ujcms-console=100.secret;"), header);
        assertTrue(header.contains("Path=/api"), header);
        assertTrue(header.contains("HttpOnly"), header);
        assertTrue(header.contains("SameSite=Strict"), header);
        // 不设有效期：关闭浏览器即丢弃；会话什么时候结束由服务端判断
        assertFalse(header.contains("Max-Age"), header);
        assertFalse(header.contains("Expires"), header);
        assertFalse(header.contains("Secure"), header);
        assertFalse(header.contains("Domain"), header);
    }

    @Test
    void underAContextPathTheCookieDoesNotReachSiblingApplications() {
        request.setContextPath("/ujcms");

        cookie().write(request, response, "100.secret");

        assertTrue(response.getHeader(HttpHeaders.SET_COOKIE).contains("Path=/ujcms/api"));
    }

    @Test
    void overHttpsTheCookieIsSecureAndPrefixed() {
        request.setSecure(true);

        cookie().write(request, response, "100.secret");

        String header = response.getHeader(HttpHeaders.SET_COOKIE);
        assertTrue(header.startsWith("__Secure-ujcms-console=100.secret;"), header);
        assertTrue(header.contains("Secure"), header);
    }

    @Test
    void theHttpsSwitchCountsWhenTlsEndsAtTheProxy() {
        // TLS 在反向代理上终止、没有转发协议：请求看起来是 HTTP，由 ujcms.security.https-enabled 说明站点是 HTTPS 的
        securityProperties.setHttpsEnabled(true);

        cookie().write(request, response, "100.secret");

        assertTrue(response.getHeader(HttpHeaders.SET_COOKIE).startsWith("__Secure-ujcms-console="));
    }

    @Test
    void onlyTheNameMatchingTheRequestIsRead() {
        request.setCookies(new Cookie(ConsoleCookie.NAME, "plain"), new Cookie(ConsoleCookie.SECURE_NAME, "secure"));

        assertEquals("plain", cookie().read(request));

        request.setSecure(true);
        assertEquals("secure", cookie().read(request));
    }

    @Test
    void twoCookiesOfTheSameNameAreNotRead() {
        request.setCookies(new Cookie(ConsoleCookie.NAME, "one"), new Cookie(ConsoleCookie.NAME, "two"));

        assertNull(cookie().read(request));
        assertTrue(cookie().isPresent(request));
    }

    @Test
    void aRequestWithoutTheCookie() {
        assertNull(cookie().read(request));
        assertFalse(cookie().isPresent(request));

        request.setCookies(new Cookie("other", "x"));
        assertNull(cookie().read(request));
        assertFalse(cookie().isPresent(request));
    }

    @Test
    void clearingUsesTheSameNameAndPath() {
        request.setContextPath("/ujcms");

        cookie().clear(request, response);

        String header = response.getHeader(HttpHeaders.SET_COOKIE);
        assertTrue(header.startsWith("ujcms-console=;"), header);
        assertTrue(header.contains("Path=/ujcms/api"), header);
        assertTrue(header.contains("Max-Age=0"), header);
    }
}
