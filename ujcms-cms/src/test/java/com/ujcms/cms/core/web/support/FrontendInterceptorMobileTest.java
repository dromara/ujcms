package com.ujcms.cms.core.web.support;

import org.junit.jupiter.api.Test;
import ua_parser.Parser;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 手机与平板的区分（D162）：手机用手机端主题和“仅移动”的面板；平板按电脑显示，与“手机端模板主题”的说明、构建器的“平板”预览一致
 */
class FrontendInterceptorMobileTest {
    private final Parser parser = new Parser();

    @Test
    void phonesAreMobile() {
        assertTrue(FrontendInterceptor.isMobile(parser, "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) "
                + "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1"));
        assertTrue(FrontendInterceptor.isMobile(parser, "Mozilla/5.0 (Linux; Android 14; Pixel 8) "
                + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"));
        assertTrue(FrontendInterceptor.isMobile(parser, "Mozilla/5.0 (Android 14; Mobile; rv:127.0) Gecko/127.0 Firefox/127.0"));
    }

    @Test
    void tabletsAreDesktop() {
        assertFalse(FrontendInterceptor.isMobile(parser, "Mozilla/5.0 (iPad; CPU OS 16_6 like Mac OS X) "
                + "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1"));
        assertFalse(FrontendInterceptor.isMobile(parser, "Mozilla/5.0 (Linux; Android 13; SM-X710) "
                + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"));
        assertFalse(FrontendInterceptor.isMobile(parser, "Mozilla/5.0 (Android 13; Tablet; rv:127.0) Gecko/127.0 Firefox/127.0"));
    }

    @Test
    void desktopsAreDesktop() {
        assertFalse(FrontendInterceptor.isMobile(parser, "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"));
        assertFalse(FrontendInterceptor.isMobile(parser, null));
    }

    @Test
    void theSameAnswerTwiceAndForUserAgentsTooLongToRemember() {
        // 结果按 User-Agent 记住；超过长度上限的不记，照常解析
        String phone = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 "
                + "(KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1";
        assertTrue(FrontendInterceptor.isMobile(parser, phone));
        assertTrue(FrontendInterceptor.isMobile(parser, phone));
        String padded = phone + " x".repeat(FrontendInterceptor.CACHED_USER_AGENT_MAX_LENGTH);
        assertTrue(padded.length() > FrontendInterceptor.CACHED_USER_AGENT_MAX_LENGTH);
        assertTrue(FrontendInterceptor.isMobile(parser, padded));
        assertFalse(FrontendInterceptor.isMobile(parser, "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                + "x".repeat(FrontendInterceptor.CACHED_USER_AGENT_MAX_LENGTH)));
    }
}
