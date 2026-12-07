package com.ujcms.cms.core.domain;

import org.junit.jupiter.api.Test;

import com.ujcms.common.web.exception.Http400Exception;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 自定义字段值的拆装（docs/spec/model-management/plan.md）：清空后的桶也要落 {@code null}，旧列值不得残留；
 * 音频上传字段参与附件引用统计。
 */
class ModelCustomsTest {
    private static Model model(String customs) {
        Model model = new Model();
        model.setCustoms(customs);
        return model;
    }

    @Test
    void disassembleWritesNullForEmptiedBuckets() {
        Model model = model("[{\"code\":\"note\",\"name\":\"备注\",\"type\":\"text\"},"
                + "{\"code\":\"body\",\"name\":\"正文\",\"type\":\"richEditor\",\"clob\":true}]");
        AtomicReference<String> mains = new AtomicReference<>("{\"note\":\"old\"}");
        AtomicReference<String> clobs = new AtomicReference<>("{\"body\":\"<p>old</p>\"}");

        Map<String, Object> filled = new HashMap<>();
        filled.put("note", "new");
        model.disassembleMap(filled, mains::set, clobs::set);
        assertEquals("{\"note\":\"new\"}", mains.get());
        // 大字段桶没有值：旧列值被清掉，而不是留在库里等下次读取时复活
        assertNull(clobs.get());

        model.disassembleMap(Map.of(), mains::set, clobs::set);
        assertNull(mains.get());
        assertNull(clobs.get());
    }

    @Test
    void attachmentUrlsIncludeAudioAndMarkdown() {
        Model model = model("[{\"code\":\"audio\",\"name\":\"音频\",\"type\":\"audioUpload\"},"
                + "{\"code\":\"video\",\"name\":\"视频\",\"type\":\"videoUpload\"},"
                + "{\"code\":\"md\",\"name\":\"说明\",\"type\":\"markdownEditor\"},"
                + "{\"code\":\"note\",\"name\":\"备注\",\"type\":\"text\"}]");
        Map<String, Object> values = new HashMap<>();
        values.put("audio", "/uploads/a.mp3");
        values.put("video", "/uploads/v.mp4");
        values.put("md", "<p><img src=\"/uploads/i.png\"></p>");
        values.put("note", "/uploads/not-a-file.txt");
        List<String> urls = model.getUrlsFromMap(values);
        assertTrue(urls.contains("/uploads/a.mp3"), urls.toString());
        assertTrue(urls.contains("/uploads/v.mp4"), urls.toString());
        assertTrue(urls.contains("/uploads/i.png"), urls.toString());
        assertEquals(3, urls.size(), urls.toString());
    }

    @Test
    void fieldTypeVocabularyCoversEveryTypeConstant() {
        assertTrue(Model.FIELD_TYPES.contains(Model.TYPE_AUDIO_UPLOAD));
        assertTrue(Model.FIELD_TYPES.contains(Model.TYPE_MARKDOWN_EDITOR));
        assertTrue(Model.MODEL_TYPES.containsAll(List.of("article", "channel", "topic", "blockItem", "form", "user",
                "site", "global")));
        assertEquals(8, Model.MODEL_TYPES.size());
    }

    @Test
    void numbersFollowThePrecision() {
        Model model = model("[{\"code\":\"price\",\"name\":\"价格\",\"type\":\"number\",\"precision\":2},"
                + "{\"code\":\"count\",\"name\":\"数量\",\"type\":\"number\"},"
                + "{\"code\":\"level\",\"name\":\"等级\",\"type\":\"slider\",\"precision\":0}]");
        Map<String, Object> values = new HashMap<>();
        values.put("price", "3.456");
        values.put("count", 3.0);
        values.put("level", "");
        Map<String, Object> assembled = model.sanitizeMap(values, null);
        assertEquals(new BigDecimal("3.46"), assembled.get("price"));
        assertEquals(3L, assembled.get("count"));
        // 空字符串当作没有值
        assertFalse(assembled.containsKey("level"));
    }

    @Test
    void aDecimalInAnIntegerFieldIsAValidationError() {
        Model model = model("[{\"code\":\"count\",\"name\":\"数量\",\"type\":\"number\"}]");
        Http400Exception e = assertThrows(Http400Exception.class, () -> model.sanitizeMap(Map.of("count", "3.5"), null));
        assertEquals("error.model.fieldIntegerRequired", e.getMessage());
        e = assertThrows(Http400Exception.class, () -> model.sanitizeMap(Map.of("count", "abc"), null));
        assertEquals("error.model.fieldNumberInvalid", e.getMessage());
    }

    @Test
    void storedValuesStayReadableAfterThePrecisionChanges() {
        // 先按两位小数存过，后来清空了精度：读取不报错，原样取出
        Model model = model("[{\"code\":\"count\",\"name\":\"数量\",\"type\":\"number\"}]");
        Map<String, Object> assembled = model.assembleMap("{\"count\":3.5}");
        assertEquals(0, new BigDecimal("3.5").compareTo((BigDecimal) assembled.get("count")));
        assertEquals(4L, model.assembleMap("{\"count\":4}").get("count"));
    }

    @Test
    void storedStringKeysStayReadableAfterRebindingToANumberDictionary() {
        // 字段从字符串键的字典改绑到数字键的字典（D031）：已存的字符串键原样取出，读取不报错；能转的照常转成数字
        Model model = model("[{\"code\":\"color\",\"name\":\"颜色\",\"type\":\"select\",\"dataType\":\"number\"},"
                + "{\"code\":\"tags\",\"name\":\"标签\",\"type\":\"checkbox\",\"dataType\":\"number\"}]");
        Map<String, Object> assembled = model.assembleMap("{\"colorKey\":\"red\",\"tagsKey\":[\"7\",\"blue\"]}");
        assertEquals("red", assembled.get("colorKey"));
        assertEquals(java.util.List.of(7L, "blue"), assembled.get("tagsKey"));
    }
}
