package com.ujcms.cms.core.security;

import com.ujcms.common.web.Servlets;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.ForwardedHeaderFilter;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * forward-headers-strategy: framework 时：协议按代理请求头识别，访客地址与 X-Forwarded-For 保持原样，按代理层数取地址。
 */
class ClientAddressKeepingForwardedHeaderFilterTest {

    private static HttpServletRequest pass(ForwardedHeaderFilter filter, MockHttpServletRequest request)
            throws Exception {
        AtomicReference<HttpServletRequest> seen = new AtomicReference<>();
        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> seen.set((HttpServletRequest) req));
        return seen.get();
    }

    private static MockHttpServletRequest proxied() {
        // Nginx 在本机，追加了访客的真实地址 198.51.100.7；最左边的 203.0.113.66 是访客自己填的
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/backend/core/user");
        req.setRemoteAddr("127.0.0.1");
        req.addHeader("X-Forwarded-Proto", "https");
        req.addHeader("X-Forwarded-For", "203.0.113.66, 198.51.100.7");
        return req;
    }

    @Test
    void protocolFromProxy_clientAddressUnchanged() throws Exception {
        HttpServletRequest req = pass(new ClientAddressKeepingForwardedHeaderFilter(), proxied());
        assertTrue(req.isSecure());
        assertEquals("https", req.getScheme());
        assertEquals("127.0.0.1", req.getRemoteAddr());
        assertEquals("203.0.113.66, 198.51.100.7", req.getHeader("X-Forwarded-For"));
        assertTrue(Collections.list(req.getHeaderNames()).contains("X-Forwarded-For"));
        // 其余转发请求头照旧对后续代码隐藏
        assertEquals(null, req.getHeader("X-Forwarded-Proto"));
    }

    @Test
    void proxyDepthDecidesTheClientAddress() throws Exception {
        HttpServletRequest req = pass(new ClientAddressKeepingForwardedHeaderFilter(), proxied());
        assertEquals("198.51.100.7", Servlets.getRemoteAddr(req, 1));
        assertEquals("127.0.0.1", Servlets.getRemoteAddr(req, 0));
    }

    @Test
    void springFilterAlone_wouldTrustTheForgedLeftmostAddress() throws Exception {
        // 对照：Spring 自带的过滤器取最左边（访客填写）的地址，并隐藏 X-Forwarded-For
        HttpServletRequest req = pass(new ForwardedHeaderFilter(), proxied());
        assertEquals("203.0.113.66", req.getRemoteAddr());
        assertEquals("203.0.113.66", Servlets.getRemoteAddr(req, 1));
    }
}
