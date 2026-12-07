package com.ujcms.cms.ext.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 来源主机名归类为搜索引擎：搜索引擎的域名及其子域名、Google 各地区域名
 */
class VisitStatSearchEngineTest {
    @Test
    void searchEngineDomainsAndSubdomains() {
        for (String host : new String[]{"baidu.com", "www.baidu.com", "m.baidu.com", "cn.bing.com", "www.bing.com",
                "wap.sogou.com", "www.so.com", "m.so.com", "sm.cn", "m.sm.cn", "duckduckgo.com"}) {
            assertTrue(VisitStat.isSearchEngine(host), host);
        }
    }

    @Test
    void googleRegionalDomains() {
        for (String host : new String[]{"google.com", "www.google.com", "www.google.com.hk", "www.google.co.jp",
                "google.de", "m.google.com"}) {
            assertTrue(VisitStat.isSearchEngine(host), host);
        }
    }

    @Test
    void otherHostsAreNotSearchEngines() {
        for (String host : new String[]{"www.360.cn", "notbaidu.com", "baidu.com.evil.net", "google.evil.com",
                "mygoogle.com", "example.com", ""}) {
            assertFalse(VisitStat.isSearchEngine(host), host);
        }
        assertFalse(VisitStat.isSearchEngine(null));
    }
}
