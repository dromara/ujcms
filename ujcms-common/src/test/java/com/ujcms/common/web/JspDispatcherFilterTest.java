package com.ujcms.common.web;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 程序不运行 JSP：以 .jsp、.jspx 结尾的地址一律 403，请求不再往下传（不会落到静态资源处理而发出源文件）。
 */
class JspDispatcherFilterTest {
    @Test
    void refusesEveryJspRequest() throws Exception {
        for (String uri : new String[]{"/index.jsp", "/jsp/example.jsp", "/a/b.jspx", "/uploads/shell.jsp"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();
            new JspDispatcherFilter().doFilter(request, response, chain);
            assertEquals(403, response.getStatus(), uri);
            assertEquals("JSP Access Denied", response.getErrorMessage(), uri);
            assertNull(chain.getRequest(), uri + " must not reach the rest of the chain");
        }
    }
}
