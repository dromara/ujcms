package com.ujcms.cms.core.web.support;

import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.support.Contexts;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 请求结束时线程变量全部清掉：带点的前台路由（站点地图等）不经过前台拦截器，解析站点时置的当前站点靠它清掉
 */
class ContextsCleanupInterceptorTest {
    @Test
    void everyThreadLocalIsClearedWhenTheRequestCompletes() {
        Contexts.setCurrentSite(new Site());
        Contexts.setCurrentUser(new User());
        Contexts.setMobile(true);
        Contexts.setPreviewTrusted(true);
        Contexts.setSlotPreview(true);
        Contexts.setThemePreview("candidate");

        new ContextsCleanupInterceptor().afterCompletion(new MockHttpServletRequest("GET", "/sitemap.xml"),
                new MockHttpServletResponse(), new Object(), null);

        assertNull(Contexts.findCurrentSite());
        assertNull(Contexts.findCurrentUser());
        assertFalse(Contexts.isMobile());
        assertFalse(Contexts.isPreviewTrusted());
        assertFalse(Contexts.isSlotPreview());
        assertNull(Contexts.findThemePreview());
    }
}
