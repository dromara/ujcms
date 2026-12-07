package com.ujcms.cms.core.web.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ujcms.cms.core.component.LoginOutcome;
import com.ujcms.cms.core.component.LoginService;
import com.ujcms.cms.core.component.LoginThrottle;
import com.ujcms.cms.core.component.PasswordService;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.LoginLog;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.ConsoleCookie;
import com.ujcms.cms.core.security.LoginSessions;
import com.ujcms.cms.core.security.LoginTokens;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.support.SecurityProperties;
import com.ujcms.common.captcha.CaptchaTokenService;
import com.ujcms.common.captcha.IpLoginAttemptService;
import com.ujcms.common.security.Secures;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.exception.Http401Exception;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 控制台的登录接口（docs/spec/login-session/plan.md D2、D9）：登录凭据只出现在 HttpOnly 的会话 Cookie 里，响应体里没有；
 * 每次登录都是新的会话，请求带着的旧会话随之结束；退出只结束这个会话；再次验证口令通过后才记下“刚验证过”。
 * 鉴别步骤在 {@code LoginService}（见 {@code LoginServiceTest}）。
 */
class ConsoleAuthControllerTest {
    private static final String IP = "10.0.0.8";
    private static final String SECRET = "c2VjcmV0LXNlY3JldC1zZWNyZXQtc2VjcmV0LXNlY3JldC1zZWM";

    private final Props props = mock(Props.class);
    private final ConfigService configService = mock(ConfigService.class);
    private final LoginService loginService = mock(LoginService.class);
    private final LoginSessionService loginSessionService = mock(LoginSessionService.class);
    private final PasswordService passwordService = mock(PasswordService.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final UserService userService = mock(UserService.class);
    private final LoginLogService loginLogService = mock(LoginLogService.class);
    private final IpLoginAttemptService ipLoginAttemptService = mock(IpLoginAttemptService.class);
    private final ConsoleAuthController controller = new ConsoleAuthController(props, configService, loginService,
            loginSessionService, new ConsoleCookie(new SecurityProperties()), passwordService, loginLogService,
            new LoginThrottle(userService, ipLoginAttemptService, mock(CaptchaTokenService.class), passwordEncoder));
    private final Secures.Pair keyPair = Secures.generateSm2QdKeyPair();
    private final Config.Security security = new Config.Security();
    private final User alice = new User();
    private final LoginSession session = new LoginSession();
    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/console/login");
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @BeforeEach
    void setUp() {
        Config config = new Config();
        config.setSecurity(security);
        when(configService.getUnique()).thenReturn(config);
        when(props.getClientSm2PrivateKey()).thenReturn(keyPair.getPrivateKey());
        // 账号没有处于锁定期：占用一次尝试总是成功
        when(userService.reserveAttempt(anyLong(), anyInt(), anyInt())).thenReturn(true);
        alice.setId(7L);
        alice.setUsername("alice");
        alice.setPassword("stored-hash");
        session.setId(100L);
        session.setUserId(7L);
        session.setType(LoginSession.TYPE_CONSOLE);
        session.setTokenHash(LoginTokens.hash(SECRET));
        request.setRemoteAddr(IP);
        request.addHeader(HttpHeaders.USER_AGENT, "Browser");
        when(loginSessionService.openConsole(any(), anyString(), anyString(), any()))
                .thenReturn(new LoginSessionService.Opened(session, SECRET));
        when(loginSessionService.select(100L)).thenReturn(session);
    }

    private static ConsoleAuthController.LoginParams loginParams() {
        ConsoleAuthController.LoginParams params = new ConsoleAuthController.LoginParams();
        params.username = "alice";
        params.password = "sm2-ciphertext";
        return params;
    }

    private void presentCookie() {
        request.setCookies(new Cookie(ConsoleCookie.NAME, "100." + SECRET));
    }

    private void success() {
        when(loginService.authenticate(any(), eq(LoginService.Policy.CONSOLE)))
                .thenReturn(new LoginOutcome.Success(alice, LoginSession.METHOD_PASSWORD, true, null));
    }

    // region 登录

    @Test
    void theCredentialGoesIntoTheCookieAndNowhereElse() throws Exception {
        success();

        Responses.Body body = controller.login(loginParams(), request, response).getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.SUCCESS, body.getStatus());
        String cookie = response.getHeader(HttpHeaders.SET_COOKIE);
        assertTrue(cookie.startsWith("ujcms-console=100." + SECRET + ";"), cookie);
        assertTrue(cookie.contains("HttpOnly"), cookie);
        assertTrue(cookie.contains("SameSite=Strict"), cookie);
        // 响应体里没有凭据：页面里的脚本从头到尾拿不到它
        assertFalse(new ObjectMapper().writeValueAsString(body).contains(SECRET));
        verify(loginSessionService).openConsole(alice, LoginSession.METHOD_PASSWORD, IP, "Browser");
    }

    @Test
    void theConsolePolicyIsUsed() {
        // 只有有后台角色的账号能在这里登录：由控制台的规则把关
        success();

        controller.login(loginParams(), request, response);

        verify(loginService).authenticate(any(), eq(LoginService.Policy.CONSOLE));
    }

    @Test
    void aFailedLoginSetsNoCookie() {
        when(loginService.authenticate(any(), any()))
                .thenReturn(new LoginOutcome.Failure(-1, LoginLog.STATUS_PASSWORD_WRONG, "error.loginFailed"));

        Responses.Body body = controller.login(loginParams(), request, response).getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.FAILURE, body.getStatus());
        assertNull(response.getHeader(HttpHeaders.SET_COOKIE));
        verify(loginSessionService, never()).openConsole(any(), anyString(), anyString(), any());
    }

    @Test
    void theSecondFactorStepSetsNoCookie() {
        when(loginService.authenticate(any(), any()))
                .thenReturn(new LoginOutcome.SecondFactor(alice, "mfa", "sms", "138****8000", false));

        Responses.Body body = controller.login(loginParams(), request, response).getBody();

        assertNotNull(body);
        assertEquals(LoginService.STATUS_SECOND_FACTOR_REQUIRED, body.getStatus());
        assertNull(response.getHeader(HttpHeaders.SET_COOKIE));
    }

    @Test
    void completingTheSecondFactorOpensTheSession() {
        when(loginService.verifySecondFactor("mfa", LoginService.CARRIER_CONSOLE, 55L, "386521", IP))
                .thenReturn(new LoginOutcome.Success(alice, LoginSession.METHOD_SMS, true, null));
        JwtAuthController.MfaVerifyParams params = new JwtAuthController.MfaVerifyParams();
        params.mfaToken = "mfa";
        params.shortMessageId = 55L;
        params.code = "386521";

        controller.mfaVerify(params, request, response);

        verify(loginSessionService).openConsole(alice, LoginSession.METHOD_SMS, IP, "Browser");
        assertTrue(response.getHeader(HttpHeaders.SET_COOKIE).startsWith("ujcms-console=100."));
    }

    @Test
    void loggingInAgainEndsTheSessionThatWasPresented() {
        // 重新登录框里再次登录、换一个账号登录：不留下一个还能用的旧会话
        success();
        presentCookie();
        when(loginSessionService.end(100L, LoginSession.END_LOGOUT)).thenReturn(true);

        controller.login(loginParams(), request, response);

        verify(loginSessionService).end(100L, LoginSession.END_LOGOUT);
        verify(loginSessionService).openConsole(any(), anyString(), anyString(), any());
    }

    @Test
    void aCookieWithAWrongSecretEndsNothing() {
        success();
        request.setCookies(new Cookie(ConsoleCookie.NAME, "100." + LoginTokens.newSecret()));

        controller.login(loginParams(), request, response);

        verify(loginSessionService, never()).end(anyLong(), anyShort());
    }

    // endregion

    // region 退出

    @Test
    void logoutEndsThisSessionClearsTheCookieAndIsLogged() {
        presentCookie();
        when(loginSessionService.end(100L, LoginSession.END_LOGOUT)).thenReturn(true);

        controller.logout(request, response);

        verify(loginSessionService).end(100L, LoginSession.END_LOGOUT);
        // 别处的登录不受影响
        verify(loginSessionService, never()).endAll(anyLong(), anyShort());
        verify(loginLogService).logout(7L, IP);
        assertTrue(response.getHeader(HttpHeaders.SET_COOKIE).contains("Max-Age=0"));
    }

    @Test
    void logoutWithoutALiveSessionWritesNoLog() {
        controller.logout(request, response);
        verify(loginLogService, never()).logout(anyLong(), anyString());

        // 已经结束的会话
        presentCookie();
        when(loginSessionService.end(100L, LoginSession.END_LOGOUT)).thenReturn(false);
        controller.logout(request, new MockHttpServletResponse());
        verify(loginLogService, never()).logout(anyLong(), anyString());
    }

    // endregion

    // region 再次验证口令

    private ConsoleAuthController.ConfirmParams confirmParams(String raw) {
        ConsoleAuthController.ConfirmParams params = new ConsoleAuthController.ConfirmParams();
        params.password = Secures.sm2Encrypt(raw, keyPair.getPublicKey());
        return params;
    }

    private void signedIn() {
        LoginSessions.set(request, session, alice);
    }

    @Test
    void theRightPasswordConfirmsTheSession() {
        signedIn();
        when(passwordEncoder.matches("Secret2026", "stored-hash")).thenReturn(true);

        Responses.Body body = controller.confirm(confirmParams("Secret2026"), request).getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.SUCCESS, body.getStatus());
        verify(loginSessionService).confirm(session);
    }

    @Test
    void aWrongPasswordCountsLikeAFailedLogin() {
        signedIn();

        Responses.Body body = controller.confirm(confirmParams("guess"), request).getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.FAILURE, body.getStatus());
        verify(loginSessionService, never()).confirm(any());
        verify(ipLoginAttemptService).failure(IP, 7L);
        verify(userService).reserveAttempt(7L, 0, security.getUserLockMinutes());
        verify(loginLogService).loginFailure(7L, "alice", IP, LoginLog.STATUS_PASSWORD_WRONG);
    }

    @Test
    void confirmationNeedsALiveConsoleSession() {
        assertThrows(Http401Exception.class, () -> controller.confirm(confirmParams("Secret2026"), request));

        // 应用会话不行
        LoginSession app = new LoginSession();
        app.setType(LoginSession.TYPE_APP);
        LoginSessions.set(request, app, alice);
        assertThrows(Http401Exception.class, () -> controller.confirm(confirmParams("Secret2026"), request));
        verify(passwordEncoder, never()).matches(anyString(), anyString());
    }

    @Test
    void theIpGateAppliesBeforeThePasswordIsChecked() {
        signedIn();
        when(passwordService.rejectByIp(eq(7L), eq("alice"), any(), any(), eq(IP), any(), any()))
                .thenReturn(Responses.failure("error.captchaIncorrect"));

        Responses.Body body = controller.confirm(confirmParams("Secret2026"), request).getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.FAILURE, body.getStatus());
        verify(passwordEncoder, never()).matches(anyString(), anyString());
    }

    @Test
    void aLockedAccountCannotConfirm() {
        signedIn();
        security.setUserMaxAttempts(5);
        alice.getExt().setErrorCount(5);

        Responses.Body body = controller.confirm(confirmParams("Secret2026"), request).getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.FAILURE, body.getStatus());
        verify(passwordEncoder, never()).matches(anyString(), anyString());
        verify(userService, never()).reserveAttempt(anyLong(), anyInt(), anyInt());
    }

    @Test
    void anAccountLockedWhileConfirmingIsRefusedWithTheRightPassword() {
        signedIn();
        // 读出用户时还没锁定，核对之前失败次数被别的请求用完：库里占用不到
        security.setUserMaxAttempts(5);
        when(userService.reserveAttempt(eq(7L), eq(5), anyInt())).thenReturn(false);

        Responses.Body body = controller.confirm(confirmParams("Secret2026"), request).getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.FAILURE, body.getStatus());
        verify(loginSessionService, never()).confirm(any());
        verify(loginLogService).loginFailure(7L, "alice", IP, LoginLog.STATUS_USER_EXCESSIVE_ATTEMPTS);
    }

    @Test
    void anAccountWithoutALocalPasswordIsSentToSingleSignOn() {
        signedIn();
        alice.setPassword(null);

        Responses.Body body = controller.confirm(confirmParams("anything"), request).getBody();

        assertNotNull(body);
        assertEquals("error.noLocalPassword", body.getMessage());
        verify(loginSessionService, never()).confirm(any());
    }

    // endregion
}
