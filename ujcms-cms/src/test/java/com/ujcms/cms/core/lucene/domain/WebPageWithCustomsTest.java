package com.ujcms.cms.core.lucene.domain;

import org.apache.lucene.document.Document;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 扩展字段在索引里的字段名与属性名相同：排序、范围条件按属性名（{@code i1}）找字段
 */
class WebPageWithCustomsTest {
    @Test
    void customSlotsAreIndexedUnderTheirOwnNames() {
        WebPageWithCustoms page = new WebPageWithCustoms();
        page.setI1(11L);
        page.setI6(16L);
        page.setN1(new BigDecimal("1.5"));
        page.setK1("k-one");
        page.setK8("k-eight");
        page.setS1("first text");
        page.setB1(true);
        page.setB4(false);
        OffsetDateTime date = OffsetDateTime.of(2026, 11, 20, 8, 0, 0, 0, ZoneOffset.UTC);
        page.setD1(date);

        Document doc = page.toDocument();
        assertEquals(11L, doc.getField("i1").numericValue().longValue());
        assertEquals(16L, doc.getField("i6").numericValue().longValue());
        assertNull(doc.getField("i0"));
        assertNull(doc.getField("i2"));
        assertEquals("k-one", doc.get("k1"));
        assertEquals("k-eight", doc.get("k8"));
        assertNull(doc.get("k0"));
        assertEquals("first text", doc.get("s1"));
        assertEquals("true", doc.get("b1"));
        assertEquals("false", doc.get("b4"));
        assertEquals(date.toInstant().toEpochMilli(), doc.getField("d1").numericValue().longValue());
        assertNull(doc.getField("n0"));

        WebPageWithCustoms read = new WebPageWithCustoms();
        read.fillWithDocument(doc);
        assertEquals(11L, read.getI1());
        assertEquals(16L, read.getI6());
        assertNull(read.getI2());
        assertEquals(0, new BigDecimal("1.5").compareTo(read.getN1()));
        assertEquals("k-one", read.getK1());
        assertEquals("k-eight", read.getK8());
        assertEquals("first text", read.getS1());
        assertEquals(Boolean.TRUE, read.getB1());
        assertEquals(Boolean.FALSE, read.getB4());
        assertEquals(date.toInstant(), read.getD1().toInstant());
    }
}
