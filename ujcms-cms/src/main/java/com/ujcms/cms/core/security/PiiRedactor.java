package com.ujcms.cms.core.security;

import org.jspecify.annotations.Nullable;

import java.util.regex.Pattern;

/**
 * 把一段文字中的手机号、电子邮箱和居民身份证号码替换为占位文字，用于把访客提交的内容发给外部服务（AI 审核、留言回复拟稿）之前：
 * 这些服务判断内容用不到具体的号码，占位文字保留了“这里有一个手机号”的信息（如广告引流）。
 * <p>
 * 只认格式明确的三种：中国大陆 11 位手机号（前后不是数字）、电子邮箱、18 位身份证号码（含出生日期的格式）。
 * 姓名、地址等没有固定格式，不处理。
 *
 * @author PONY
 */
public final class PiiRedactor {
    public static final String MOBILE = "[手机号]";
    public static final String EMAIL = "[邮箱]";
    public static final String ID_NUMBER = "[证件号]";

    private static final Pattern ID_PATTERN = Pattern.compile(
            "(?<![0-9A-Za-z])[1-9]\\d{5}(?:18|19|20)\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])\\d{3}[\\dXx](?![0-9A-Za-z])");
    private static final Pattern MOBILE_PATTERN = Pattern.compile("(?<!\\d)(?:\\+?86[- ]?)?1[3-9]\\d{9}(?!\\d)");
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}");

    private PiiRedactor() {
    }

    /**
     * @return 替换后的文字；{@code null} 原样返回
     */
    @Nullable
    public static String redact(@Nullable String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        // 身份证号码先于手机号：18 位号码中间可能含有像手机号的 11 位
        String result = ID_PATTERN.matcher(text).replaceAll(ID_NUMBER);
        result = EMAIL_PATTERN.matcher(result).replaceAll(EMAIL);
        return MOBILE_PATTERN.matcher(result).replaceAll(MOBILE);
    }
}
