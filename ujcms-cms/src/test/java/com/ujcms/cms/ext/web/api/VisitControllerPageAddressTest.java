package com.ujcms.cms.ext.web.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 访问统计记录的页面地址：去掉锚点和参数，同一页面只记一条
 */
class VisitControllerPageAddressTest {
    @Test
    void fragmentAndQueryAreDropped() {
        assertEquals("https://a.com/article/1", VisitController.pageAddress("https://a.com/article/1#comments"));
        assertEquals("https://a.com/search", VisitController.pageAddress("https://a.com/search?q=x#top"));
        assertEquals("https://a.com/p", VisitController.pageAddress("https://a.com/p#a?b=1"));
        assertEquals("https://a.com/", VisitController.pageAddress("https://a.com/"));
        assertNull(VisitController.pageAddress(null));
    }

    @Test
    void addressIsCutAt255Characters() {
        assertEquals(255, VisitController.pageAddress("https://a.com/" + "x".repeat(300)).length());
    }
}
