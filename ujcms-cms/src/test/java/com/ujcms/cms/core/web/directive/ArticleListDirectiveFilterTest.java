package com.ujcms.cms.core.web.directive;

import com.ujcms.cms.core.service.ChannelService;
import com.ujcms.cms.core.service.args.ArticleArgs;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

/**
 * 文章列表标签的栏目别名与截止日期
 */
class ArticleListDirectiveFilterTest {
    private static Map<String, Object> assemble(Map<String, String> params) {
        ArticleArgs args = ArticleArgs.of();
        // 模拟的栏目服务按别名什么也找不到
        ArticleListDirective.assemble(args, params, 1L, mock(ChannelService.class));
        return args.getQueryMap();
    }

    @Test
    void anUnmatchedChannelSlugListsNothing() {
        Map<String, Object> queryMap = assemble(Map.of("channel", "no-such-channel"));
        assertEquals(List.of(-1L), List.copyOf((java.util.Collection<?>) queryMap.get("In_channelId_Long")));
        // 不能退回到整个站点
        assertFalse(queryMap.containsKey("EQ_siteId_Long"));

        Map<String, Object> noChannel = assemble(Map.of());
        assertEquals(1L, noChannel.get("EQ_siteId_Long"));
        assertNull(noChannel.get("In_channelId_Long"));
    }

    @Test
    void aDateOnlyEndPublishDateIncludesThatDay() {
        Map<String, Object> queryMap = assemble(Map.of("endPublishDate", "2026-06-30"));
        assertNull(queryMap.get("LE_publishDate_DateTime"));
        OffsetDateTime end = (OffsetDateTime) queryMap.get("LT_publishDate_DateTime");
        assertEquals(LocalDate.of(2026, 7, 1), end.toLocalDate());
        assertEquals(LocalTime.MIDNIGHT, end.toLocalTime());

        // 写了时刻的不含这一刻
        OffsetDateTime moment = (OffsetDateTime) assemble(Map.of("endPublishDate", "2026-06-30 08:00:00"))
                .get("LT_publishDate_DateTime");
        assertEquals(LocalDate.of(2026, 6, 30), moment.toLocalDate());
        assertEquals(LocalTime.of(8, 0), moment.toLocalTime());
    }
}
