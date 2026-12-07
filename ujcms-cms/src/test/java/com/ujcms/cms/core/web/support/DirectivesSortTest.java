package com.ujcms.cms.core.web.support;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 全文检索的排序参数与 QueryParser 同一写法：逗号后可以有空格，方向 asc / desc 区分大小写，类型后缀不算字段名
 */
class DirectivesSortTest {
    private static List<Sort.Order> orders(String orderBy) {
        return Directives.getSort(Map.of(Directives.ORDER_BY, orderBy)).toList();
    }

    @Test
    void spacesAfterCommasAreIgnored() {
        assertEquals(List.of(Sort.Order.desc("publishDate"), Sort.Order.desc("i1")), orders("publishDate_desc, i1_desc"));
    }

    @Test
    void directionIsCaseSensitiveLikeQueryParser() {
        // QueryParser 只认小写的 desc：大写的 DESC 是类型后缀，按升序
        assertEquals(List.of(Sort.Order.asc("publishDate")), orders("publishDate_DESC"));
        assertEquals(List.of(Sort.Order.asc("id")), orders("id"));
    }

    @Test
    void typeSuffixIsNotPartOfTheField() {
        assertEquals(List.of(Sort.Order.desc("price")), orders("price_Int_desc"));
    }
}
