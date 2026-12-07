package com.ujcms.cms.core.aop;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ujcms.cms.core.aop.annotations.OperationLogMask;
import com.ujcms.cms.core.security.PiiMasker;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 操作日志的脱敏：请求体写进日志之前，遮盖口令、把加密保存的个人信息只留首尾几位。
 * <ul>
 *   <li>名字以 {@code password} 结尾的字段（{@code password}、{@code newPassword}……）整个遮盖。提交上来的是 SM2 密文，
 *   但持有服务器私钥的人可以解开，不能留在日志里。</li>
 *   <li>请求体类型上 {@link OperationLogMask} 列出的字段（手机号、邮箱等）只留首尾几位：数据库里这些列是加密的，
 *   日志里不能是明文。</li>
 * </ul>
 * 被脱敏的原值还会从响应体和异常信息里换掉：“手机号 138… 已存在”一类的提示会把请求里的值带回来。
 *
 * @author PONY
 */
final class OperationLogMasker {
    static final String PASSWORD_MASK = "******";
    private static final String PASSWORD_SUFFIX = "password";
    /**
     * 短于这个长度的原值不到响应体里去替换：两三个字的值（如姓名）在别的文字里也会出现，替换只会把无关内容弄乱
     */
    private static final int SCRUB_MIN_LENGTH = 5;

    /**
     * 请求体要脱敏的字段名：取自它的类型上的 {@link OperationLogMask}；请求体是集合时取其中元素的类型
     */
    static Set<String> maskedFields(@Nullable Object body) {
        Set<String> fields = new HashSet<>();
        collectFields(body, fields);
        return fields;
    }

    private static void collectFields(@Nullable Object body, Set<String> fields) {
        if (body == null) {
            return;
        }
        OperationLogMask mask = body.getClass().getAnnotation(OperationLogMask.class);
        if (mask != null) {
            fields.addAll(List.of(mask.value()));
        }
        if (body instanceof Iterable<?> items) {
            Set<Class<?>> seen = new HashSet<>();
            for (Object item : items) {
                if (item != null && seen.add(item.getClass())) {
                    collectFields(item, fields);
                }
            }
        }
    }

    /**
     * 就地脱敏
     *
     * @param fields 要脱敏的字段名
     * @return 被脱敏的原值（不含口令），供 {@link #scrub} 从响应体里换掉
     */
    static List<String> mask(JsonNode node, Set<String> fields) {
        List<String> raw = new ArrayList<>();
        mask(node, fields, raw);
        return raw;
    }

    private static void mask(JsonNode node, Set<String> fields, List<String> raw) {
        if (node instanceof ObjectNode object) {
            for (Map.Entry<String, JsonNode> entry : object.properties()) {
                JsonNode value = entry.getValue();
                if (!value.isTextual()) {
                    mask(value, fields, raw);
                    continue;
                }
                String text = value.asText();
                if (StringUtils.isBlank(text)) {
                    continue;
                }
                if (entry.getKey().toLowerCase(Locale.ROOT).endsWith(PASSWORD_SUFFIX)) {
                    entry.setValue(object.textNode(PASSWORD_MASK));
                } else if (fields.contains(entry.getKey())) {
                    raw.add(text);
                    entry.setValue(object.textNode(PiiMasker.mask(text)));
                }
            }
        } else if (node instanceof ArrayNode array) {
            for (JsonNode item : array) {
                mask(item, fields, raw);
            }
        }
    }

    /**
     * 把文字里出现的原值换成脱敏后的样子
     */
    @Nullable
    static String scrub(@Nullable String text, List<String> raw) {
        if (text == null) {
            return null;
        }
        String result = text;
        for (String value : raw) {
            if (value.length() >= SCRUB_MIN_LENGTH) {
                result = result.replace(value, PiiMasker.mask(value));
            }
        }
        return result;
    }

    private OperationLogMasker() {
        throw new IllegalStateException("Utility class");
    }
}
