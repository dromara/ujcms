package com.ujcms.common.freemarker;

import freemarker.core.Environment;
import freemarker.template.TemplateMethodModelEx;
import freemarker.template.TemplateModel;
import freemarker.template.TemplateModelException;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.temporal.Temporal;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * FreeMarker java8 日期格式化。解决 freemarker-java-8 不支持 Instant 的问题，
 * 以及 PostgreSQL 的 OffsetDateTime 不含正确时区的问题。
 * <ul>
 * <li>支持 Instant。使用 JVM 默认 TimeZone。
 * <li>支持 OffsetDateTime。使用 JVM 默认 TimeZone。不使用 OffsetDateTime 自带的 TimeZone，因为PostgreSQL返回的
 * OffsetDateTime 不带 TimeZone 信息，使用标准 UTC。
 * <li>支持 ZonedDateTime。使用 ZonedDateTime 自带的 TimeZone 信息。
 * </ul>
 * 语言（{@code SHORT}…{@code FULL} 及月份、星期的名称）取模板环境的 locale：动态页面由 Spring 按请求的语言载入模板，
 * 即访问者的语言；静态化生成没有请求，为 FreeMarker 配置的 locale（{@code spring.freemarker.settings.locale}）。
 * 模板里的 {@code [#setting locale="en_US"]} 同样生效。不从数据模型的 {@code Request} 取：前台渲染为防模板注入已将其置空。
 *
 * @author PONY
 */
public class FormatMethod implements TemplateMethodModelEx {
    private DateTimeFormatter defaultOrPatternFormatted(final String pattern, final Locale locale) {
        switch (pattern) {
            case "SHORT":
                return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withLocale(locale);
            case "MEDIUM":
                return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(locale);
            case "LONG":
                return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.LONG).withLocale(locale);
            case "FULL":
                return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.FULL).withLocale(locale);
            default:
                return DateTimeFormatter.ofPattern(pattern, locale);
        }
    }

    @Override
    @SuppressWarnings("rawtypes")
    public Object exec(List args) throws TemplateModelException {
        int minArgsSize = 2;
        if (args.size() < minArgsSize) {
            throw new TemplateModelException("Arguments size must greater or equal to " + minArgsSize);
        }
        Temporal date = Freemarkers.getTemporalRequired((TemplateModel) args.get(0), "arg0");
        String pattern = Freemarkers.getStringRequired((TemplateModel) args.get(1), "arg1");

        Locale locale = Environment.getCurrentEnvironment().getLocale();

        DateTimeFormatter formatter = defaultOrPatternFormatted(pattern, locale);
        return formatter.format(zonedTime(date, ZoneId.systemDefault()));
    }

    /**
     * Creates a Temporal object filling the missing fields of the provided time with default values.
     * <p>
     * Derived from Thymeleaf (thymeleaf-extras-java8time, TemporalObjects#zonedTime), Copyright (c) 2011-2014,
     * The THYMELEAF team (http://www.thymeleaf.org), Apache License 2.0 (licenses/Apache-2.0.txt).
     * Modified for UJCMS: OffsetDateTime is converted with atZoneSameInstant.
     *
     * @param target        the temporal object to be converted
     * @param defaultZoneId the default value for ZoneId
     * @return a Temporal object
     */
    private static ZonedDateTime zonedTime(final Object target, final ZoneId defaultZoneId) {
        Objects.requireNonNull(target, "Target cannot be null");
        Objects.requireNonNull(defaultZoneId, "ZoneId cannot be null");
        if (target instanceof Instant instant) {
            return ZonedDateTime.ofInstant(instant, defaultZoneId);
        } else if (target instanceof LocalDate localDate) {
            return ZonedDateTime.of(localDate, LocalTime.MIDNIGHT, defaultZoneId);
        } else if (target instanceof LocalDateTime localDateTime) {
            return ZonedDateTime.of(localDateTime, defaultZoneId);
        } else if (target instanceof LocalTime localTime) {
            return ZonedDateTime.of(LocalDate.now(), localTime, defaultZoneId);
        } else if (target instanceof OffsetDateTime offsetDateTime) {
            return offsetDateTime.atZoneSameInstant(defaultZoneId);
        } else if (target instanceof OffsetTime offsetTime) {
            LocalTime localTime = offsetTime.toLocalTime();
            return ZonedDateTime.of(LocalDate.now(), localTime, defaultZoneId);
        } else if (target instanceof Year year) {
            LocalDate localDate = year.atDay(1);
            return ZonedDateTime.of(localDate, LocalTime.MIDNIGHT, defaultZoneId);
        } else if (target instanceof YearMonth yearMonth) {
            LocalDate localDate = yearMonth.atDay(1);
            return ZonedDateTime.of(localDate, LocalTime.MIDNIGHT, defaultZoneId);
        } else if (target instanceof ZonedDateTime zonedDateTime) {
            return zonedDateTime;
        } else {
            throw new IllegalArgumentException(
                    "Cannot format object of class \"" + target.getClass().getName() + "\" as a date");
        }
    }
}
