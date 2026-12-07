package com.ujcms.cms.core.domain;

import com.ujcms.common.web.exception.Http400Exception;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 日期字段的值：前台表单的 date / datetime-local 控件只给本地日期、时间（D605）。
 */
class ModelDateValueTest {
    @Test
    void plainDateIsStartOfDayInServerZone() {
        assertEquals(LocalDate.of(2026, 11, 18).atStartOfDay(ZoneId.systemDefault()).toOffsetDateTime(),
                Model.parseDate("2026-11-18"));
    }

    @Test
    void localDateTimeUsesServerZone() {
        assertEquals(LocalDateTime.of(2026, 11, 18, 9, 30).atZone(ZoneId.systemDefault()).toOffsetDateTime(),
                Model.parseDate("2026-11-18T09:30"));
    }

    @Test
    void offsetDateTimeFromTheConsoleIsKept() {
        assertEquals(OffsetDateTime.parse("2026-11-18T09:30:00+08:00"), Model.parseDate("2026-11-18T09:30:00+08:00"));
    }

    @Test
    void garbageIsA400() {
        assertThrows(Http400Exception.class, () -> Model.parseDate("18/11/2026"));
        assertThrows(Http400Exception.class, () -> Model.parseDate("2026-13-01"));
    }
}
