package com.ujcms.cms.core.component;

import com.ujcms.cms.core.domain.generated.GeneratedArticle;
import com.ujcms.cms.core.service.args.ArticleArgs;
import com.ujcms.common.query.QueryInfo;
import com.ujcms.common.query.QueryParser;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @author PONY
 */
class ArticleRankCacheTest {
    private static QueryInfo parse(String orderBy) {
        Map<String, Object> queryMap = new HashMap<>();
        queryMap.put(QueryParser.ORDER_BY, orderBy);
        return QueryParser.parse(queryMap, GeneratedArticle.TABLE_NAME, "order_desc,id_desc");
    }

    @Test
    void aListOrderedByACounterIsARankList() {
        assertTrue(ArticleRankCache.isRankOrder(parse("@articleExt-weekViews_desc")));
        assertTrue(ArticleRankCache.isRankOrder(parse("@articleExt-downloads_desc,id_desc")));
        assertTrue(ArticleRankCache.isRankOrder(parse("@articleExt-views")));
    }

    @Test
    void otherOrdersAreNot() {
        assertFalse(ArticleRankCache.isRankOrder(parse("publishDate_desc")));
        assertFalse(ArticleRankCache.isRankOrder(parse("sticky_desc,order_desc")));
        // 计数列不在第一位：结果由前面的排序项决定，索引用得上
        assertFalse(ArticleRankCache.isRankOrder(parse("publishDate_desc,@articleExt-views_desc")));
        // 扩展表的其它列、自定义字段不是计数：编辑改了它们，列表应当立即跟着变
        assertFalse(ArticleRankCache.isRankOrder(parse("@articleExt-title")));
        assertFalse(ArticleRankCache.isRankOrder(parse("@articleExt-mainsJson$price_desc")));
        assertFalse(ArticleRankCache.isRankOrder(parse("")));
    }

    @Test
    void aListIsLoadedOnceAndThenServedFromTheCache() {
        ArticleRankCache cache = new ArticleRankCache();
        AtomicInteger loads = new AtomicInteger();

        long[] first = cache.get("a", () -> new long[]{loads.incrementAndGet()});
        long[] second = cache.get("a", () -> new long[]{loads.incrementAndGet()});
        cache.get("b", () -> new long[0]);

        assertSame(first, second);
        assertEquals(1, loads.get());
        // 没查到文章也记下：空列表不必每次都完整查询
        assertEquals(0, cache.get("b", () -> new long[]{9L}).length);
    }

    @Test
    void theKeyCoversEveryConditionAndIgnoresTheirOrder() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("EQ_siteId_Long", 1L);
        first.put("In_status_Short", List.of((short) 0));
        first.put(QueryParser.ORDER_BY, "@articleExt-weekViews_desc");
        Map<String, Object> second = new LinkedHashMap<>();
        second.put(QueryParser.ORDER_BY, "@articleExt-weekViews_desc");
        second.put("In_status_Short", List.of((short) 0));
        second.put("EQ_siteId_Long", 1L);
        String key = ArticleRankCache.key(ArticleArgs.of(first), 0, 9);

        assertEquals(key, ArticleRankCache.key(ArticleArgs.of(second), 0, 9));
        assertNotEquals(key, ArticleRankCache.key(ArticleArgs.of(first), 0, 10));
        assertNotEquals(key, ArticleRankCache.key(ArticleArgs.of(first), 9, 9));
        assertNotEquals(key, ArticleRankCache.key(ArticleArgs.of(new LinkedHashMap<>(first)).siteId(2L), 0, 9));
        assertNotEquals(key,
                ArticleRankCache.key(ArticleArgs.of(new LinkedHashMap<>(first)).channelAncestorId(5L), 0, 9));
        // 浏览权限（用户组）是查询条件的一部分，不同用户组不共用
        assertNotEquals(key, ArticleRankCache.key(ArticleArgs.of(new LinkedHashMap<>(first)).browsableBy(3L), 0, 9));
        // 数据权限
        assertNotEquals(key,
                ArticleRankCache.key(ArticleArgs.of(new LinkedHashMap<>(first)).orgIds(List.of(8L)), 0, 9));
    }
}
