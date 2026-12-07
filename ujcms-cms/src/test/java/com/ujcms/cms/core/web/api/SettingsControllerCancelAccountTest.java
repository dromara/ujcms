package com.ujcms.cms.core.web.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.ujcms.cms.core.component.LoginThrottle;
import com.ujcms.cms.core.component.PasswordService;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.LoginLog;
import com.ujcms.cms.core.domain.Role;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.domain.UserExt;
import com.ujcms.cms.core.security.TwoFactorGuard;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.ShortMessageService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Constants;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.captcha.CaptchaTokenService;
import com.ujcms.common.captcha.IpLoginAttemptService;
import com.ujcms.common.security.Secures;
import com.ujcms.common.web.PathResolver;
import com.ujcms.common.web.Responses.Body;

/**
 * Self-service account deregistration (docs/spec/membership/member-center.md §13): only a
 * member may cancel, the login password is checked with the same failure accounting as the
 * email / mobile changes, and a success ends the session and drops the remember-me tokens.
 *
 * <p>Without a web application context {@code Servlets.getMessage} falls back to the message
 * key, so the refusal message asserted here is the key itself.
 */
class SettingsControllerCancelAccountTest {
    private static final long USER_ID = 7L;
    private static final String USERNAME = "member";
    private static final String RAW_PASSWORD = "pw";
    private static final String ENCODED_PASSWORD = "encoded";
    private static final int LOCK_MINUTES = 30;

    private Secures.Pair sm2;
    private User user;
    private UserService userService;
    private Props props;
    private IpLoginAttemptService ipLoginAttemptService;
    private LoginLogService loginLogService;
    private SettingsController controller;
    private MockHttpServletRequest request;
    private MockHttpSession session;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        Config.Security security = new Config.Security();
        security.setUserMaxAttempts(5);
        security.setUserLockMinutes(LOCK_MINUTES);
        Config config = mock(Config.class);
        when(config.getSecurity()).thenReturn(security);
        ConfigService configService = mock(ConfigService.class);
        when(configService.getUnique()).thenReturn(config);

        sm2 = Secures.generateSm2QdKeyPair();
        props = mock(Props.class);
        when(props.getClientSm2PrivateKey()).thenReturn(sm2.getPrivateKey());

        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        when(passwordEncoder.matches(RAW_PASSWORD, ENCODED_PASSWORD)).thenReturn(true);
        userService = mock(UserService.class);
        // 账号没有处于锁定期：占用一次尝试总是成功
        when(userService.reserveAttempt(anyLong(), anyInt(), anyInt())).thenReturn(true);
        ipLoginAttemptService = mock(IpLoginAttemptService.class);
        loginLogService = mock(LoginLogService.class);
        LoginThrottle loginThrottle = new LoginThrottle(userService, ipLoginAttemptService,
                mock(CaptchaTokenService.class), passwordEncoder);
        PasswordService passwordService = new PasswordService(loginLogService, userService, passwordEncoder,
                loginThrottle, props);
        controller = new SettingsController(mock(ShortMessageService.class), configService, userService,
                passwordService, loginThrottle, loginLogService, mock(PathResolver.class), props,
                mock(TwoFactorGuard.class));

        user = new User();
        user.setId(USER_ID);
        user.setUsername(USERNAME);
        user.setPassword(ENCODED_PASSWORD);
        user.setType(User.TYPE_MEMBER);
        user.setExt(new UserExt());
        Contexts.setCurrentUser(user);

        session = new MockHttpSession();
        request = new MockHttpServletRequest();
        request.setSession(session);
        response = new MockHttpServletResponse();
    }

    @AfterEach
    void tearDown() {
        Contexts.clearCurrentUser();
        SecurityContextHolder.clearContext();
    }

    private SettingsController.CancelAccountParams params(@Nullable String rawPassword) {
        SettingsController.CancelAccountParams params = new SettingsController.CancelAccountParams();
        if (rawPassword != null) {
            params.password = Secures.sm2Encrypt(rawPassword, sm2.getPublicKey());
        }
        return params;
    }

    private static Body body(ResponseEntity<Body> result) {
        Body body = result.getBody();
        assertNotNull(body);
        return body;
    }

    @Test
    void correctPasswordCancelsAccountEndsSessionAndDropsRememberMe() {
        ResponseEntity<Body> result = controller.cancelAccount(params(RAW_PASSWORD), request, response);

        assertEquals(Body.SUCCESS, body(result).getStatus());
        // 注销同时结束这个账号在各处的登录、删除“记住我”的令牌（UserService#cancel，见 UserServiceEndAllLoginsTest）
        verify(userService).cancel(user);
        // 密码对了：占用的那一次尝试还回去，不记失败
        verify(userService).releaseAttempt(USER_ID);
        verify(ipLoginAttemptService, never()).failure(anyString(), any());
        assertTrue(session.isInvalid());
    }

    @Test
    void wrongPasswordCountsAsLoginFailureAndKeepsAccount() {
        ResponseEntity<Body> result = controller.cancelAccount(params("wrong"), request, response);

        assertEquals(Body.FAILURE, body(result).getStatus());
        // 与登录失败一样：记在账号名下（占用的那一次留着）、记在这个 IP 上，并记入登录日志
        verify(userService).reserveAttempt(USER_ID, 5, LOCK_MINUTES);
        verify(userService, never()).releaseAttempt(anyLong());
        verify(ipLoginAttemptService).failure(anyString(), eq(USER_ID));
        verify(loginLogService).loginFailure(eq(USER_ID), eq(USERNAME), anyString(), eq(LoginLog.STATUS_PASSWORD_WRONG));
        verify(userService, never()).cancel(any());
        assertFalse(session.isInvalid());
    }

    /**
     * 核对当前密码与登录共用同一 IP 的失败次数：失败太多的 IP 在这里同样被拒绝（或须先通过人机验证），口令不核对。
     * 以前这三个接口（修改邮箱、修改手机、注销）自己核对密码、不看 IP 的次数，拿着一个登录状态就能不受限制地猜密码
     */
    @Test
    void anIpWithTooManyFailuresIsRefusedBeforeThePasswordIsChecked() {
        when(ipLoginAttemptService.isExcessive(anyString(), anyInt())).thenReturn(true);

        ResponseEntity<Body> result = controller.cancelAccount(params(RAW_PASSWORD), request, response);

        assertEquals("error.ipExcessiveAttempts", body(result).getMessage());
        verify(userService, never()).reserveAttempt(anyLong(), anyInt(), anyInt());
        verify(userService, never()).cancel(any());
        assertFalse(session.isInvalid());
    }

    @Test
    void anAccountLockedInTheMeantimeIsRefusedWithTheRightPassword() {
        when(userService.reserveAttempt(USER_ID, 5, LOCK_MINUTES)).thenReturn(false);

        ResponseEntity<Body> result = controller.cancelAccount(params(RAW_PASSWORD), request, response);

        assertEquals("error.userExcessiveAttempts", body(result).getMessage());
        verify(loginLogService).loginFailure(eq(USER_ID), eq(USERNAME), anyString(),
                eq(LoginLog.STATUS_USER_EXCESSIVE_ATTEMPTS));
        verify(userService, never()).cancel(any());
    }

    @Test
    void missingPasswordIsRefusedWhenAccountHasOne() {
        ResponseEntity<Body> result = controller.cancelAccount(params(null), request, response);

        assertEquals(Body.FAILURE, body(result).getStatus());
        verify(userService, never()).cancel(any());
        assertFalse(session.isInvalid());
    }

    @Test
    void accountWithoutPasswordCancelsWithoutOne() {
        user.setPassword(null);

        ResponseEntity<Body> result = controller.cancelAccount(params(null), request, response);

        assertEquals(Body.SUCCESS, body(result).getStatus());
        verify(userService).cancel(user);
        assertTrue(session.isInvalid());
    }

    @Test
    void roleHolderIsRefusedBeforeAnyPasswordCheck() {
        user.setRoleList(List.of(new Role()));

        ResponseEntity<Body> result = controller.cancelAccount(params("wrong"), request, response);

        assertEquals("error.cancelAccountBackendUser", body(result).getMessage());
        verify(userService, never()).cancel(any());
        verify(userService, never()).reserveAttempt(anyLong(), anyInt(), anyInt());
        assertFalse(session.isInvalid());
    }

    @Test
    void adminTypeIsRefused() {
        user.setType(User.TYPE_NORMAL);

        ResponseEntity<Body> result = controller.cancelAccount(params(RAW_PASSWORD), request, response);

        assertEquals("error.cancelAccountBackendUser", body(result).getMessage());
        verify(userService, never()).cancel(any());
    }

    @Test
    void demoUserIsRefused() {
        when(props.isDemo()).thenReturn(true);
        user.setId((long) Constants.DEMO_USER_ID);

        ResponseEntity<Body> result = controller.cancelAccount(params(RAW_PASSWORD), request, response);

        assertEquals(Body.FAILURE, body(result).getStatus());
        verify(userService, never()).cancel(any());
    }
}
