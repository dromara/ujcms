package com.ujcms.cms.core.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ujcms.cms.core.domain.Site;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 百度推送接口地址带推送令牌：经接口只收不回，存库照常；控制台据 baiduPushUrlSet 知道已经设置过。
 */
class HttpJsonMixinsTest {
    private static final String URL = "http://data.zz.baidu.com/urls?site=https://www.example.com&token=SECRET";

    private static ObjectMapper httpMapper() {
        ObjectMapper mapper = new ObjectMapper();
        HttpJsonMixins.register(mapper);
        return mapper;
    }

    @Test
    void theUrlIsNotWrittenToHttpResponses() throws Exception {
        Site.Geo geo = new Site.Geo();
        geo.setBaiduPushUrl(URL);
        String json = httpMapper().writeValueAsString(geo);
        assertFalse(json.contains("SECRET"), json);
        assertTrue(json.contains("\"baiduPushUrlSet\":true"), json);
    }

    @Test
    void theUrlIsStillReadFromRequestsAndStored() throws Exception {
        Site.Geo posted = httpMapper().readValue("{\"baiduPushUrl\":\"" + URL + "\",\"baiduPushUrlSet\":false}",
                Site.Geo.class);
        assertEquals(URL, posted.getBaiduPushUrl());
        String stored = Constants.MAPPER.writeValueAsString(posted);
        assertTrue(stored.contains("SECRET"), stored);
        assertFalse(stored.contains("baiduPushUrlSet"), stored);
    }
}
