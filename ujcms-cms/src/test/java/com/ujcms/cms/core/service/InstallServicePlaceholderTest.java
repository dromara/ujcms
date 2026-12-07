package com.ujcms.cms.core.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 清单里没解析的 {@code ${VAR}} 不能成为管理员密码（D086）：Spring 绑定配置时原样保留这串文字，而它印在公开的文档里
 */
class InstallServicePlaceholderTest {

    @Test
    void anUnresolvedPlaceholderIsRefusedWithoutEchoingTheValue() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> InstallService.rejectPlaceholder("${UJCMS_ADMIN_PASSWORD}", "ujcms.install.admin.password"));
        assertFalse(e.getMessage().contains("UJCMS_ADMIN_PASSWORD"));
        assertThrows(IllegalStateException.class,
                () -> InstallService.rejectPlaceholder("pre${X}post", "ujcms.install.users[a].password"));
    }

    @Test
    void ordinaryPasswordsPass() {
        assertDoesNotThrow(() -> InstallService.rejectPlaceholder("S3cret$word{x}", "p"));
        assertDoesNotThrow(() -> InstallService.rejectPlaceholder("$abc", "p"));
    }
}
