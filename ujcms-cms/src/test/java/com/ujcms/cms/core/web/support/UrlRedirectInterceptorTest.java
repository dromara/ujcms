package com.ujcms.cms.core.web.support;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.service.ConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 全局设置改过栏目、文章、专题访问地址时，新前缀下的地址转发到默认前缀的同一个路由：带页码的、子目录站点的也是
 */
class UrlRedirectInterceptorTest {
    private final Config config = mock(Config.class);
    private UrlRedirectInterceptor interceptor;

    @BeforeEach
    void setUp() {
        when(config.getChannelUrl()).thenReturn("/n");
        when(config.getArticleUrl()).thenReturn("/archives");
        when(config.getTopicUrl()).thenReturn("/zt");
        ConfigService configService = mock(ConfigService.class);
        when(configService.getUnique()).thenReturn(config);
        interceptor = new UrlRedirectInterceptor(configService);
    }

    @Test
    void channelAddressesAreForwardedWithAndWithoutPage() throws Exception {
        assertEquals("/channel/news", forwardedTo("/n/news"));
        assertEquals("/channel/news/2", forwardedTo("/n/news/2"));
    }

    @Test
    void articleAndTopicAddressesAreForwarded() throws Exception {
        assertEquals("/article/12-hello", forwardedTo("/archives/12-hello"));
        assertEquals("/article/12/3", forwardedTo("/archives/12/3"));
        assertEquals("/topic/expo", forwardedTo("/zt/expo"));
        assertEquals("/topic/expo/2", forwardedTo("/zt/expo/2"));
    }

    @Test
    void subDirSiteKeepsItsSubDirEvenWhenItStartsLikeThePrefix() throws Exception {
        // 子目录 news 以栏目前缀 /n 开头：替换的是子目录之后的前缀，不是子目录里的
        assertEquals("/news/channel/sports/2", forwardedTo("/news/n/sports/2"));
        assertEquals("/en/topic/expo", forwardedTo("/en/zt/expo"));
    }

    @Test
    void otherAddressesAreLeftAlone() throws Exception {
        assertNull(forwardedTo("/channel/news"));
        assertNull(forwardedTo("/n"));
        assertNull(forwardedTo("/n/news/page"));
        assertNull(forwardedTo("/nx/news"));
        assertNull(forwardedTo("/a/b/n/news"));
    }

    @Test
    void defaultOrBlankPrefixesForwardNothing() throws Exception {
        when(config.getChannelUrl()).thenReturn("/channel");
        when(config.getTopicUrl()).thenReturn(null);
        assertNull(forwardedTo("/channel/news/2"));
        assertNull(forwardedTo("/topic/expo"));
    }

    /**
     * @return 转发到的地址，没有转发时为 {@code null}
     */
    private String forwardedTo(String servletPath) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", servletPath);
        request.setServletPath(servletPath);
        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean proceed = interceptor.preHandle(request, response, new Object());
        String forwarded = response.getForwardedUrl();
        if (forwarded == null) {
            assertTrue(proceed, servletPath);
        } else {
            assertFalse(proceed, servletPath);
        }
        return forwarded;
    }
}
