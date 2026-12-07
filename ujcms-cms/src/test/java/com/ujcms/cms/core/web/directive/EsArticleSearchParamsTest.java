package com.ujcms.cms.core.web.directive;

import com.ujcms.cms.core.lucene.domain.EsArticle;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.common.query.QueryException;
import freemarker.template.SimpleScalar;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 全文检索的参数：只写日期的截止日期含这一天（D044）；只能按建了排序值的字段排序，其它字段是调用方的错误（D045）
 */
class EsArticleSearchParamsTest {

    @Test
    void aDateOnlyEndIncludesThatDay() {
        var dateOnly = Directives.getEndOffsetDateTime(Map.of("end", "2026-11-19"), "end");
        var start = Directives.getOffsetDateTime(Map.of("end", "2026-11-19"), "end");
        assertEquals(Duration.ofDays(1), Duration.between(start, dateOnly));
        // 模板里传进来的是 FreeMarker 的字符串
        assertEquals(dateOnly, Directives.getEndOffsetDateTime(Map.of("end", new SimpleScalar("2026-11-19")), "end"));
    }

    @Test
    void anEndWithATimeIsKeptAndABlankEndIsNone() {
        var withTime = Directives.getEndOffsetDateTime(Map.of("end", "2026-11-19 08:30:00"), "end");
        assertEquals(Directives.getOffsetDateTime(Map.of("end", "2026-11-19 08:30:00"), "end"), withTime);
        assertNull(Directives.getEndOffsetDateTime(Map.of("end", ""), "end"));
        assertNull(Directives.getEndOffsetDateTime(Map.of(), "end"));
    }

    @Test
    void onlyFieldsWithSortValuesCanBeSortedBy() {
        assertDoesNotThrow(() -> EsArticle.requireSortable(Sort.by(Sort.Order.desc("publishDate"), Sort.Order.asc("i3"))));
        assertDoesNotThrow(() -> EsArticle.requireSortable(Sort.unsorted()));
        assertThrows(QueryException.class, () -> EsArticle.requireSortable(Sort.by("id")));
        assertThrows(QueryException.class, () -> EsArticle.requireSortable(Sort.by("title")));
    }
}
