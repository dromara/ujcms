package com.ujcms.cms.core.security;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 官方 Mapper（core、ext）里登记加密（{@link Sm4StringTypeHandler}）的列，必须都在“重新加密”操作的处理范围内
 * （{@code DataReencryptController}：全局设置、用户、留言，以及作为 {@link SecretReencryptor} 接入的动态口令密钥）。漏掉一列，更换 {@code ujcms.data-secret-key} 并删除旧密钥后
 * 那一列就再也读不出来。新增加密列时：把它加进对应的重新加密语句，再更新这里的清单。
 * <p>
 * 二次开发自己包里的 Mapper 不在检查之内：它们的加密列由自己实现的 {@link SecretReencryptor} 纳入重新加密，
 * 不需要改动官方文件。
 */
class SecretColumnGuardTest {
    private static final String HANDLER = "com.ujcms.cms.core.security.Sm4StringTypeHandler";
    private static final Pattern RESULT_COLUMN = Pattern.compile("<result column=\"(\\w+)\"[^>]*typeHandler=\"" + HANDLER);
    private static final List<String> OFFICIAL_MAPPERS = List.of(
            "classpath*:com/ujcms/cms/core/**/mapper/*.xml", "classpath*:com/ujcms/cms/ext/**/mapper/*.xml");
    private static final Pattern STATEMENT =
            Pattern.compile("<(select|update) id=\"(\\w+)\"[^>]*>(.*?)</(?:select|update)>", Pattern.DOTALL);

    private static String read(String mapper) throws IOException {
        Resource resource = new PathMatchingResourcePatternResolver().getResource("classpath:com/ujcms/cms/" + mapper);
        return new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static Set<String> encryptedColumns(String xml) {
        Set<String> columns = new TreeSet<>();
        Matcher matcher = RESULT_COLUMN.matcher(xml);
        while (matcher.find()) {
            columns.add(matcher.group(1));
        }
        return columns;
    }

    private static String statement(String xml, String id) {
        Matcher matcher = STATEMENT.matcher(xml);
        while (matcher.find()) {
            if (matcher.group(2).equals(id)) {
                return matcher.group(3);
            }
        }
        throw new AssertionError("statement not found: " + id);
    }

    @Test
    void onlyTheKnownMappersEncryptColumns() throws IOException {
        Set<String> mappers = new TreeSet<>();
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        for (String pattern : OFFICIAL_MAPPERS) {
            for (Resource resource : resolver.getResources(pattern)) {
                String xml = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                if (xml.contains(HANDLER)) {
                    mappers.add(resource.getFilename());
                }
            }
        }
        assertTrue(resolver.getResources(OFFICIAL_MAPPERS.get(0)).length > 10, "core mappers not found");
        assertEquals(Set.of("ConfigMapper.xml", "MessageBoardMapper.xml", "UserMapper.xml", "UserTotpMapper.xml"), mappers,
                "a mapper with encrypted columns must be covered by the re-encrypt action (DataReencryptController)");
    }

    @Test
    void theReencryptStatementsCoverEveryEncryptedColumn() throws IOException {
        assertCovered(read("core/mapper/ConfigMapper.xml"), "selectEncryptedSettingsForUpdate", "updateEncryptedSettings");
        assertCovered(read("core/mapper/UserMapper.xml"), "listForPiiReencrypt", "updatePiiIndex");
        assertCovered(read("ext/mapper/MessageBoardMapper.xml"), "listForReencrypt", "updateEncrypted");
        // 动态口令的密钥：由 UserTotpService 作为 SecretReencryptor 接入重新加密
        assertCovered(read("core/mapper/UserTotpMapper.xml"), "listForReencrypt", "updateEncrypted", 1);
    }

    private static void assertCovered(String xml, String select, String update) {
        assertCovered(xml, select, update, 2);
    }

    private static void assertCovered(String xml, String select, String update, int atLeast) {
        Set<String> columns = encryptedColumns(xml);
        assertTrue(columns.size() >= atLeast, "no encrypted columns found");
        String selectSql = statement(xml, select);
        String updateSql = statement(xml, update);
        for (String column : columns) {
            assertTrue(selectSql.contains(column), select + " does not read " + column);
            assertTrue(Pattern.compile(column + " = #\\{[^}]*typeHandler=" + Pattern.quote(HANDLER)).matcher(updateSql).find(),
                    update + " does not re-encrypt " + column);
        }
    }
}
