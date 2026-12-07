package com.ujcms.cms.core.security;

import com.ujcms.cms.core.domain.OperationLog;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.mapper.UserMapper;
import com.ujcms.cms.core.security.spi.LocalCryptoKeyProvider;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.support.StaticProps;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 更换 {@code ujcms.data-secret-key}：原密钥留在 {@code ujcms.data-secret-key-previous} 里时，旧数据照常读取、
 * 按手机号 / 邮箱照样找得到人并拒绝重复、旧的审计签名照样通过；写入一律用当前密钥。
 * （曾经：换了密钥，全局设置和有手机号 / 邮箱的用户全部读不出来，网站和后台都打不开，也没有任何重新加密的途径）
 */
class DataKeyRotationTest {
    private static final String OLD_KEY = "0123456789abcdef";
    private static final String NEW_KEY = "fedcba9876543210";

    @BeforeEach
    void rotate() {
        StaticProps.setDataSecretKey(NEW_KEY);
        StaticProps.setPreviousDataSecretKeys(List.of(OLD_KEY));
    }

    @AfterEach
    void restore() {
        StaticProps.setDataSecretKey(StaticProps.DEFAULT_DATA_SECRET_KEY);
        StaticProps.setPreviousDataSecretKeys(List.of());
    }

    private static <T> T underOldKey(java.util.function.Supplier<T> action) {
        StaticProps.setDataSecretKey(OLD_KEY);
        StaticProps.setPreviousDataSecretKeys(List.of());
        try {
            return action.get();
        } finally {
            StaticProps.setDataSecretKey(NEW_KEY);
            StaticProps.setPreviousDataSecretKeys(List.of(OLD_KEY));
        }
    }

    @Test
    void keysAreTriedCurrentFirstWithoutRepeatingTheCurrentOne() {
        assertEquals(List.of(NEW_KEY, OLD_KEY), StaticProps.getDataSecretKeys());
        StaticProps.setPreviousDataSecretKeys(List.of(NEW_KEY, OLD_KEY));
        assertEquals(List.of(NEW_KEY, OLD_KEY), StaticProps.getDataSecretKeys());
    }

    @Test
    void lookupIndexesCoverEveryKeyAndTheStoredIndexUsesTheCurrentKey() {
        String oldIndex = underOldKey(() -> PiiBlindIndex.mobileIndex("138 0000 1111"));
        String newIndex = PiiBlindIndex.mobileIndex("13800001111");
        assertEquals(List.of(newIndex, oldIndex), PiiBlindIndex.mobileIndexes("138-0000-1111"));
        assertEquals(2, PiiBlindIndex.emailIndexes("User@Example.com").size());
        assertEquals(List.of(), PiiBlindIndex.mobileIndexes(" "));
        assertEquals(List.of(), PiiBlindIndex.emailIndexes(null));
    }

    @Test
    void aUserWhoseIndexWasWrittenUnderTheOldKeyIsStillFound() {
        UserMapper mapper = mock(UserMapper.class);
        UserService service = new UserService(null, null, null, null, mapper, null, null, null, null, null, null, null);
        String oldIndex = underOldKey(() -> PiiBlindIndex.emailIndex("user@example.com"));
        User stub = new User();
        when(mapper.selectByEmail(List.of(PiiBlindIndex.emailIndex("user@example.com"), oldIndex))).thenReturn(stub);

        assertSame(stub, service.selectByEmail("USER@example.com"));
    }

    @Test
    void theUserListSearchMatchesTheIndexUnderAnyKey() {
        Map<String, Object> queryMap = new HashMap<>();
        queryMap.put("Contains_1_mobile", "138 0013 8000");
        UserService.rewritePiiQuery(queryMap);
        assertEquals(Map.of("In_1_mobileIndex", String.join(",", PiiBlindIndex.mobileIndexes("13800138000"))),
                queryMap);
    }

    @Test
    void auditRowsSignedUnderTheOldKeyStillVerifyAndAreNotAcceptedWithoutIt() {
        AuditSignature auditSignature = new AuditSignature(new LocalCryptoKeyProvider());
        OperationLog log = new OperationLog();
        log.setId(1001L);
        log.setName("user.create");
        log.setCreated(OffsetDateTime.parse("2026-06-03T19:00:00+08:00"));
        log.setSign(underOldKey(() -> auditSignature.sign(log)));

        assertTrue(auditSignature.verify(log), "旧密钥在 previous 里，旧签名照样通过");
        // 新写的行用当前密钥签名
        assertFalse(auditSignature.sign(log).equals(log.getSign()));
        // 被改过的行不因为多了一个密钥就通过
        log.setName("user.delete");
        assertFalse(auditSignature.verify(log));
        log.setName("user.create");
        StaticProps.setPreviousDataSecretKeys(List.of());
        assertFalse(auditSignature.verify(log), "旧密钥不在了，旧签名校验不过");
    }

    @Test
    void previousKeysAreValidatedLikeTheCurrentKey() {
        Props props = new Props();
        props.setDataSecretKeyPrevious(List.of(OLD_KEY, ""));
        assertEquals(List.of(OLD_KEY), StaticProps.getPreviousDataSecretKeys());
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> props.setDataSecretKeyPrevious(List.of("REPLACE_WITH_THE_KEY_IN_USE_NOW")));
        assertTrue(e.getMessage().contains("ujcms.data-secret-key-previous"), e.getMessage());
    }
}
