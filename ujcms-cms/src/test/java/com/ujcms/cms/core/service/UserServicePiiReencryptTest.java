package com.ujcms.cms.core.service;

import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.mapper.UserMapper;
import com.ujcms.cms.core.security.PiiBlindIndex;
import com.ujcms.cms.core.support.StaticProps;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 更换 {@code ujcms.data-secret-key} 之后重新加密用户的手机号 / 邮箱（也是盲索引回填的逐行处理）：
 * 密文和索引用当前密钥重写，查重带上旧密钥下的索引，遇到重复即中止、不写入
 */
class UserServicePiiReencryptTest {
    private UserMapper mapper;
    private UserService service;

    @BeforeEach
    void setUp() {
        StaticProps.setDataSecretKey("fedcba9876543210");
        StaticProps.setPreviousDataSecretKeys(List.of("0123456789abcdef"));
        mapper = mock(UserMapper.class);
        service = new UserService(null, null, null, null, mapper, null, null, null, null, null, null, null);
    }

    @AfterEach
    void tearDown() {
        StaticProps.setDataSecretKey(StaticProps.DEFAULT_DATA_SECRET_KEY);
        StaticProps.setPreviousDataSecretKeys(List.of());
    }

    private static User user(long id, String mobile, String email) {
        User user = new User();
        user.setId(id);
        user.setMobile(mobile);
        user.setEmail(email);
        return user;
    }

    @Test
    void rewritesWithTheCurrentKeyAndChecksDuplicatesUnderEveryKey() {
        UserService.PiiBackfillResult result = service.rewritePii(List.of(user(7L, "13800001111", null)), 0L);

        assertEquals(new UserService.PiiBackfillResult(1, 1, 7L), result);
        // 查重带上旧密钥下的索引：另一个用户的同一个手机号可能还没改写
        assertEquals(2, PiiBlindIndex.mobileIndexes("13800001111").size());
        verify(mapper).existsByMobileIndex(PiiBlindIndex.mobileIndexes("13800001111"), 7L);
        verify(mapper).updatePiiIndex(7L, "13800001111", PiiBlindIndex.mobileIndex("13800001111"), null, null);
    }

    @Test
    void stopsOnADuplicateInsteadOfWritingIt() {
        when(mapper.existsByEmailIndex(any(), anyLong())).thenReturn(1);

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> service.rewritePii(List.of(user(7L, null, "dup@example.com")), 0L));
        assertTrue(e.getMessage().contains("ID=7"), e.getMessage());
        verify(mapper, never()).updatePiiIndex(any(), any(), any(), any(), any());
    }

    @Test
    void aValueOfSeparatorsOnlyIsClearedAndNotCounted() {
        UserService.PiiBackfillResult result = service.rewritePii(List.of(user(9L, "--", null)), 3L);

        assertEquals(new UserService.PiiBackfillResult(0, 1, 9L), result);
        verify(mapper).updatePiiIndex(9L, null, null, null, null);
    }
}
