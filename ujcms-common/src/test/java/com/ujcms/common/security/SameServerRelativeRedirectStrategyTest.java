package com.ujcms.common.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 登录后跳回原页面：同一服务器的绝对地址改用路径，HTTPS 反向代理之后不再跳到 http://（D316）
 */
class SameServerRelativeRedirectStrategyTest {
    private static MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login");
        request.setServerName("www.example.com");
        request.setServerPort(80);
        return request;
    }

    @Test
    void sameServerUrlBecomesPath() {
        assertEquals("/settings/profile?tab=1",
                SameServerRelativeRedirectStrategy.pathIfSameServer(request(), "http://www.example.com/settings/profile?tab=1"));
        assertEquals("/", SameServerRelativeRedirectStrategy.pathIfSameServer(request(), "http://WWW.example.com"));
    }

    @Test
    void otherServersAndRelativeUrlsAreLeftAlone() {
        assertNull(SameServerRelativeRedirectStrategy.pathIfSameServer(request(), "http://evil.example.org/x"));
        assertNull(SameServerRelativeRedirectStrategy.pathIfSameServer(request(), "http://www.example.com:8080/x"));
        assertNull(SameServerRelativeRedirectStrategy.pathIfSameServer(request(), "/settings"));
    }

    @Test
    void contextPathIsNotAddedTwice() throws Exception {
        MockHttpServletRequest request = request();
        request.setContextPath("/cms");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new SameServerRelativeRedirectStrategy().sendRedirect(request, response, "http://www.example.com/cms/settings");
        assertEquals("/cms/settings", response.getRedirectedUrl());
        MockHttpServletResponse relative = new MockHttpServletResponse();
        new SameServerRelativeRedirectStrategy().sendRedirect(request, relative, "/login?error");
        assertEquals("/cms/login?error", relative.getRedirectedUrl());
    }
}
