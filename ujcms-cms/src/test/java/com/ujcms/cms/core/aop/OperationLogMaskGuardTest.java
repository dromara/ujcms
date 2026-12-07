package com.ujcms.cms.core.aop;

import com.ujcms.cms.core.aop.annotations.OperationLogMask;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 官方 Mapper（core、ext）里登记加密（{@code Sm4StringTypeHandler}）的实体属性，必须都列在实体类的
 * {@link OperationLogMask} 里：否则数据库里是密文，新增、修改这个实体的操作日志里却留着明文。
 * 全局设置（{@code Config}）除外：它加密的是整段设置，含密钥的设置不记请求体（{@code @OperationLog(body = false)}）。
 * 新增加密列时，把属性名加进实体类的注解。商业模块一侧由 {@code CommercialOperationLogMaskGuardTest} 把守。
 */
class OperationLogMaskGuardTest {
    private static final String HANDLER = "com.ujcms.cms.core.security.Sm4StringTypeHandler";
    private static final Pattern RESULT_MAP =
            Pattern.compile("<resultMap [^>]*type=\"([\\w.]+)\"[^>]*>(.*?)</resultMap>", Pattern.DOTALL);
    private static final Pattern ENCRYPTED_PROPERTY =
            Pattern.compile("<result [^>]*property=\"(\\w+)\"[^>]*typeHandler=\"" + Pattern.quote(HANDLER));
    private static final List<String> OFFICIAL_MAPPERS = List.of(
            "classpath*:com/ujcms/cms/core/**/mapper/*.xml", "classpath*:com/ujcms/cms/ext/**/mapper/*.xml");
    private static final String CONFIG = "com.ujcms.cms.core.domain.Config";

    /**
     * 实体类名 → 加密保存的属性
     */
    static Map<String, Set<String>> encryptedProperties(List<String> patterns) throws IOException {
        Map<String, Set<String>> properties = new TreeMap<>();
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        for (String pattern : patterns) {
            for (Resource resource : resolver.getResources(pattern)) {
                String xml = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                Matcher resultMap = RESULT_MAP.matcher(xml);
                while (resultMap.find()) {
                    Matcher property = ENCRYPTED_PROPERTY.matcher(resultMap.group(2));
                    while (property.find()) {
                        properties.computeIfAbsent(resultMap.group(1), k -> new TreeSet<>()).add(property.group(1));
                    }
                }
            }
        }
        return properties;
    }

    static void assertMasked(Map<String, Set<String>> properties) throws ClassNotFoundException {
        for (Map.Entry<String, Set<String>> entry : properties.entrySet()) {
            OperationLogMask mask = Class.forName(entry.getKey()).getAnnotation(OperationLogMask.class);
            assertNotNull(mask, entry.getKey() + " has encrypted columns but no @OperationLogMask");
            assertTrue(Set.of(mask.value()).containsAll(entry.getValue()),
                    entry.getKey() + " @OperationLogMask must list " + entry.getValue());
        }
    }

    @Test
    void everyEncryptedPropertyIsMaskedInTheOperationLog() throws IOException, ClassNotFoundException {
        Map<String, Set<String>> properties = encryptedProperties(OFFICIAL_MAPPERS);
        properties.remove(CONFIG);
        assertTrue(properties.containsKey("com.ujcms.cms.core.domain.User")
                && properties.containsKey("com.ujcms.cms.ext.domain.MessageBoard"), "encrypted columns not found");
        assertMasked(properties);
    }
}
