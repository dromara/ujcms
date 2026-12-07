package com.ujcms.cms.core.service;

import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.domain.UserTotp;
import com.ujcms.cms.core.mapper.UserTotpMapper;
import com.ujcms.common.security.Totp;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 动态口令的登记与核对（docs/spec/two-factor-login/plan.md “TOTP”）：每次开始登记都换一个新的密钥；没有确认的密钥
 * 输对第一个口令即登记完成；已经登记的不能凭口令再换；用过的时间步由带条件的更新把关，同一个口令只通过一次。
 */
class UserTotpServiceTest {
    private final UserTotpMapper mapper = mock(UserTotpMapper.class);
    private final UserTotpService service = new UserTotpService(mapper);
    private final User alice = new User();

    @BeforeEach
    void setUp() {
        alice.setId(7L);
        alice.setUsername("alice");
    }

    private static UserTotp row(String secret, boolean enrolled, long lastStep) {
        UserTotp bean = new UserTotp();
        bean.setId(7L);
        bean.setSecret(secret);
        bean.setCreated(OffsetDateTime.now().withNano(0));
        bean.setConfirmed(enrolled ? OffsetDateTime.now() : null);
        bean.setLastStep(lastStep);
        return bean;
    }

    private static String currentCode(String secret) {
        return Totp.code(secret, Totp.stepAt(OffsetDateTime.now().toEpochSecond()));
    }

    @Test
    void beginningCreatesAPendingSecretAndTheUriForTheApp() {
        UserTotpService.Setup setup = service.begin(alice, "演示站");

        assertNotNull(setup);
        ArgumentCaptor<UserTotp> inserted = ArgumentCaptor.forClass(UserTotp.class);
        verify(mapper).insert(inserted.capture());
        assertEquals(7L, inserted.getValue().getId());
        assertEquals(setup.secret(), inserted.getValue().getSecret());
        assertNull(inserted.getValue().getConfirmed(), "扫码之前不算登记");
        assertEquals(0, inserted.getValue().getCreated().getNano(), "生成时间精确到秒：确认时用它指明是哪一个密钥");
        assertEquals(Totp.uri("演示站", "alice", setup.secret()), setup.uri());
    }

    @Test
    void beginningAgainReplacesTheUnconfirmedSecret() {
        when(mapper.select(7L)).thenReturn(row("OLDSECRETOLDSECRETOLDSECRETOLDSE", false, 0));
        when(mapper.replacePending(eq(7L), anyString(), any())).thenReturn(1);

        UserTotpService.Setup setup = service.begin(alice, "演示站");

        assertNotNull(setup);
        // 此前给出去的二维码作废：不会有两个人扫了同一个二维码而互不知情
        verify(mapper).replacePending(eq(7L), eq(setup.secret()), any());
        verify(mapper, never()).insert(any());
    }

    @Test
    void anEnrolledAccountCannotBeginAgain() {
        when(mapper.select(7L)).thenReturn(row(Totp.generateSecret(), true, 0));

        assertNull(service.begin(alice, "演示站"), "已经登记的账号凭口令换不了验证器，要先由管理员重置");
        verify(mapper, never()).replacePending(anyLong(), anyString(), any());
    }

    @Test
    void aRaceWithAnotherBeginFallsBackToReplacing() {
        when(mapper.insert(any())).thenThrow(new DuplicateKeyException("pk"));
        when(mapper.replacePending(eq(7L), anyString(), any())).thenReturn(1);
        assertNotNull(service.begin(alice, "演示站"));

        // 另一个请求不但插入了，而且已经登记完成
        when(mapper.replacePending(eq(7L), anyString(), any())).thenReturn(0);
        assertNull(service.begin(alice, "演示站"));
    }

    @Test
    void theFirstRightCodeConfirmsThePendingSecret() {
        String secret = Totp.generateSecret();
        UserTotp pending = row(secret, false, 0);
        when(mapper.select(7L)).thenReturn(pending);
        when(mapper.confirm(eq(7L), eq(pending.getCreated()), anyLong(), any())).thenReturn(1);

        assertTrue(service.check(7L, currentCode(secret)));

        // 确认的是核对时读到的那个密钥（按生成时间）：核对的那一刻密钥被换过，就确认不上
        verify(mapper).confirm(eq(7L), eq(pending.getCreated()), anyLong(), any());
        verify(mapper, never()).advanceStep(anyLong(), anyLong());
    }

    @Test
    void confirmingASecretThatWasJustReplacedFails() {
        String secret = Totp.generateSecret();
        when(mapper.select(7L)).thenReturn(row(secret, false, 0));
        when(mapper.confirm(anyLong(), any(), anyLong(), any())).thenReturn(0);

        assertFalse(service.check(7L, currentCode(secret)));
    }

    @Test
    void anEnrolledAccountPassesWithACodeItHasNotUsed() {
        String secret = Totp.generateSecret();
        when(mapper.select(7L)).thenReturn(row(secret, true, 0));
        when(mapper.advanceStep(eq(7L), anyLong())).thenReturn(1);

        assertTrue(service.check(7L, currentCode(secret)));

        verify(mapper).advanceStep(7L, Totp.stepAt(OffsetDateTime.now().toEpochSecond()));
    }

    @Test
    void aCodeIsAcceptedOnce() {
        String secret = Totp.generateSecret();
        long step = Totp.stepAt(OffsetDateTime.now().toEpochSecond());
        // 这个时间步已经用过（记在库里）：不再接受，连带条件的更新都不用发
        when(mapper.select(7L)).thenReturn(row(secret, true, step + 1));
        assertFalse(service.check(7L, currentCode(secret)));
        verify(mapper, never()).advanceStep(anyLong(), anyLong());

        // 两个请求同时提交同一个口令：读到的都是“还没用过”，带条件的更新只让一个成功
        when(mapper.select(7L)).thenReturn(row(secret, true, 0));
        when(mapper.advanceStep(eq(7L), anyLong())).thenReturn(0);
        assertFalse(service.check(7L, currentCode(secret)));
    }

    @Test
    void wrongCodesAndUnknownAccountsFail() {
        assertFalse(service.check(7L, "123456"), "没有开始登记");

        String secret = Totp.generateSecret();
        when(mapper.select(7L)).thenReturn(row(secret, true, 0));
        String wrong = currentCode(secret).equals("000000") ? "000001" : "000000";
        assertFalse(service.check(7L, wrong));
        assertFalse(service.check(7L, null));
        assertFalse(service.check(7L, "abcdef"));
        verify(mapper, never()).advanceStep(anyLong(), anyLong());
    }

    @Test
    void enrolmentMeansAConfirmedSecret() {
        assertFalse(service.isEnrolled(7L));
        when(mapper.select(7L)).thenReturn(row(Totp.generateSecret(), false, 0));
        assertFalse(service.isEnrolled(7L), "扫了码没有确认的不算");
        when(mapper.select(7L)).thenReturn(row(Totp.generateSecret(), true, 0));
        assertTrue(service.isEnrolled(7L));
    }

    @Test
    void resetAndUserDeletionRemoveTheSecret() {
        when(mapper.delete(7L)).thenReturn(1);
        assertTrue(service.reset(7L));
        when(mapper.delete(8L)).thenReturn(0);
        assertFalse(service.reset(8L), "本来就没有登记");

        service.preUserDelete(9L);
        verify(mapper).delete(9L);
    }
}
