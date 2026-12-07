package com.ujcms.cms.core.web.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.ujcms.cms.core.domain.User;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * 用户公开信息匿名可调，任何账号（含后台用户）都能按 ID 查到：只输出个人主页显示的资料，
 * 不输出真实姓名、性别、出生日期和联系方式（个人信息最小必要，A15 10.3）
 */
class UserControllerPublicUserTest {
    @Test
    void publicUserCarriesOnlyHomepageFields() {
        User user = new User();
        user.setId(9L);
        user.setUsername("alice");
        user.setNickname("Alice");
        user.setRealName("张三");
        user.setGender(User.GENDER_SECRET);
        user.setBirthday(OffsetDateTime.parse("2000-01-02T00:00:00+08:00"));
        user.setLocation("南昌");
        user.setBio("hi");
        user.setCreated(OffsetDateTime.parse("2026-01-01T00:00:00+08:00"));

        JsonNode json = new ObjectMapper().registerModule(new JavaTimeModule())
                .valueToTree(UserController.PublicUser.from(user));

        assertEquals("alice", json.get("username").asText());
        assertEquals("南昌", json.get("location").asText());
        for (String hidden : new String[]{"gender", "birthday", "realName", "email", "mobile"}) {
            assertFalse(json.has(hidden), hidden);
        }
    }
}
