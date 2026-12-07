package com.ujcms.cms.core.web.support;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 电脑端静态页地址到手机端静态页地址的换算（与 Site#getStaticPath 生成的路径一致）
 */
class MobileStaticPageInterceptorTest {
    @Test
    void rootSite() {
        assertEquals("/m/index.html", MobileStaticPageInterceptor.mobilePath(null, "/"));
        assertEquals("/m/news/index.html", MobileStaticPageInterceptor.mobilePath(null, "/news/"));
        assertEquals("/m/articles/1.html", MobileStaticPageInterceptor.mobilePath(null, "/articles/1.html"));
        assertEquals("/m/news/index_2.html", MobileStaticPageInterceptor.mobilePath(null, "/news/index_2.html"));
    }

    @Test
    void subDirSite() {
        assertEquals("/en/m/index.html", MobileStaticPageInterceptor.mobilePath("en", "/en/"));
        assertEquals("/en/m/articles/1.html", MobileStaticPageInterceptor.mobilePath("en", "/en/articles/1.html"));
        assertNull(MobileStaticPageInterceptor.mobilePath("en", "/articles/1.html"));
    }

    @Test
    void alreadyMobile() {
        assertNull(MobileStaticPageInterceptor.mobilePath(null, "/m/index.html"));
        assertNull(MobileStaticPageInterceptor.mobilePath(null, "/m/"));
        assertNull(MobileStaticPageInterceptor.mobilePath("en", "/en/m/articles/1.html"));
        assertEquals("/m/media/index.html", MobileStaticPageInterceptor.mobilePath(null, "/media/"));
    }
}
