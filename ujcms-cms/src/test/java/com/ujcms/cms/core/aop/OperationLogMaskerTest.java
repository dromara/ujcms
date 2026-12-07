package com.ujcms.cms.core.aop;

import com.fasterxml.jackson.databind.JsonNode;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.support.Constants;
import com.ujcms.cms.core.web.backendapi.PersonalController;
import com.ujcms.cms.core.web.backendapi.UserController;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 操作日志的脱敏：口令（修改密码、重置密码、批量录入的初始密码，提交的是 SM2 密文）不进日志；加密保存的个人信息只留首尾几位，
 * 响应体、异常信息里带回来的原值同样换掉；其它字段原样记录。
 */
class OperationLogMaskerTest {
    private static JsonNode masked(Object body) {
        JsonNode tree = Constants.MAPPER.valueToTree(body);
        OperationLogMasker.mask(tree, OperationLogMasker.maskedFields(body));
        return tree;
    }

    @Test
    void ownPasswordChangeKeepsNeitherCiphertext() {
        PersonalController.UpdatePasswordParams params = new PersonalController.UpdatePasswordParams();
        params.password = "BKx0-old-ciphertext";
        params.newPassword = "BKx0-new-ciphertext";

        JsonNode tree = masked(params);

        assertEquals(OperationLogMasker.PASSWORD_MASK, tree.get("password").asText());
        assertEquals(OperationLogMasker.PASSWORD_MASK, tree.get("newPassword").asText());
        assertFalse(tree.toString().contains("ciphertext"));
    }

    @Test
    void adminResetKeepsTheUserIdButNotThePassword() {
        UserController.UpdatePasswordParams params = new UserController.UpdatePasswordParams();
        params.id = 42L;
        params.password = "BKx0-ciphertext";

        JsonNode tree = masked(params);

        assertEquals("42", tree.get("id").asText());
        assertEquals(OperationLogMasker.PASSWORD_MASK, tree.get("password").asText());
    }

    @Test
    void batchEntryMasksPasswordsAndContactDataInEveryRow() {
        UserController.BatchCreateParams params = new UserController.BatchCreateParams(1L, 2L, "BKx0-shared", null,
                false, List.of(
                new UserController.BatchCreateRow("zhangsan", "张三", "13800138000", "zhangsan@example.com", "BKx0-own"),
                new UserController.BatchCreateRow("lisi", "李四", null, null, null)));

        JsonNode tree = masked(params);

        assertEquals(OperationLogMasker.PASSWORD_MASK, tree.get("password").asText());
        JsonNode first = tree.get("users").get(0);
        assertEquals("zhangsan", first.get("username").asText());
        assertEquals("138****8000", first.get("mobile").asText());
        assertEquals("zha*************.com", first.get("email").asText());
        assertEquals(OperationLogMasker.PASSWORD_MASK, first.get("password").asText());
        // 没有填的不动
        assertTrue(tree.get("users").get(1).get("mobile").isNull());
        assertFalse(tree.toString().contains("BKx0"));
    }

    @Test
    void aUserBodyMasksMobileAndEmailAndNeverCarriesThePassword() {
        UserController.UserParams params = new UserController.UserParams();
        params.setUsername("zhangsan");
        params.setMobile("13800138000");
        params.setEmail("zhangsan@example.com");
        params.setPassword("secret-hash");

        JsonNode tree = masked(params);

        assertEquals("zhangsan", tree.get("username").asText());
        assertEquals("138****8000", tree.get("mobile").asText());
        assertEquals("zha*************.com", tree.get("email").asText());
        assertNull(tree.get("password"));
    }

    @Test
    void aListBodyTakesTheFieldsOfItsElements() {
        User user = new User();
        user.setMobile("13800138000");

        JsonNode tree = masked(List.of(user));

        assertEquals("138****8000", tree.get(0).get("mobile").asText());
    }

    @Test
    void fieldsThatOnlyMentionPasswordsAreKept() {
        JsonNode tree = Constants.MAPPER.createObjectNode().put("passwordMinLength", 8).put("passwordPattern", ".*");
        OperationLogMasker.mask(tree, Set.of());
        assertEquals("{\"passwordMinLength\":8,\"passwordPattern\":\".*\"}", tree.toString());
    }

    @Test
    void maskedValuesAreAlsoRemovedFromTheResponseAndTheStackTrace() {
        JsonNode tree = Constants.MAPPER.createObjectNode().put("mobile", "13800138000").put("contact", "张三");
        List<String> raw = OperationLogMasker.mask(tree, Set.of("mobile", "contact"));

        assertEquals("**", tree.get("contact").asText());
        assertEquals("Http400Exception: mobile exist: 138****8000",
                OperationLogMasker.scrub("Http400Exception: mobile exist: 13800138000", raw));
        // 两三个字的值不到别的文字里去替换
        assertEquals("张三丰的留言", OperationLogMasker.scrub("张三丰的留言", raw));
        assertNull(OperationLogMasker.scrub(null, raw));
    }
}
