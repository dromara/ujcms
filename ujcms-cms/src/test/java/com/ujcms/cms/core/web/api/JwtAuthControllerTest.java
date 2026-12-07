package com.ujcms.cms.core.web.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ujcms.cms.core.component.LoginOutcome;
import com.ujcms.cms.core.component.LoginService;
import com.ujcms.cms.core.domain.LoginLog;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.LoginTokens;
import com.ujcms.cms.core.security.LoginTokens.AppToken;
import com.ujcms.cms.core.security.TokenSigner;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.service.LoginSessionService.RefreshOutcome;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.web.api.JwtAuthController.JwtTokenResult;
import com.ujcms.common.security.jwt.JwtProperties;
import com.ujcms.common.web.Responses;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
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
 * 应用的登录接口（docs/spec/login-session/plan.md D5）：登录成功开一个应用会话并返回它的令牌；刷新令牌每个只能用一次，
 * 响应丢失时重复提交得到同一对令牌，作废之后再提交则结束会话并记入登录日志；退出只结束这一次登录。
 * 鉴别步骤在 {@code LoginService}（见 {@code LoginServiceTest}），这里只看结果怎样交给客户端。
 */
class JwtAuthControllerTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String IP = "10.0.0.8";

    private final JwtProperties properties = new JwtProperties();
    private final LoginService loginService = mock(LoginService.class);
    private final LoginSessionService loginSessionService = mock(LoginSessionService.class);
    private final UserService userService = mock(UserService.class);
    private final LoginLogService loginLogService = mock(LoginLogService.class);
    private final User alice = new User();
    private final LoginSession session = new LoginSession();
    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/jwt/login");
    private LoginTokens loginTokens;
    private JwtAuthController controller;

    @BeforeEach
    void setUp() {
        properties.setSecret(SECRET);
        loginTokens = new LoginTokens(new TokenSigner(properties), properties);
        controller = new JwtAuthController(new Props(), loginService, loginSessionService, loginTokens,
                userService, loginLogService);
        alice.setId(7L);
        alice.setUsername("alice");
        OffsetDateTime now = OffsetDateTime.now();
        session.setId(200L);
        session.setUserId(7L);
        session.setType(LoginSession.TYPE_APP);
        session.setSalt(LoginTokens.newSalt());
        session.setGeneration(0);
        session.setIdleExpires(now.plusDays(30));
        session.setExpires(now.plusDays(365));
        request.setRemoteAddr(IP);
        request.addHeader(HttpHeaders.USER_AGENT, "wx-miniprogram");
        when(userService.select(7L)).thenReturn(alice);
        when(loginSessionService.selectChecked(200L)).thenReturn(session);
        when(loginSessionService.openApp(any(), anyString(), anyBoolean(), anyString(), any())).thenReturn(session);
    }

    private static JwtAuthController.LoginParams loginParams(boolean browser) {
        JwtAuthController.LoginParams params = new JwtAuthController.LoginParams();
        params.username = "alice";
        params.password = "sm2-ciphertext";
        params.browser = browser;
        return params;
    }

    private static JwtAuthController.RefreshTokenParams refreshParams(String refreshToken) {
        JwtAuthController.RefreshTokenParams params = new JwtAuthController.RefreshTokenParams();
        params.refreshToken = refreshToken;
        return params;
    }

    private static JwtTokenResult tokens(Responses.Body body) {
        assertNotNull(body);
        assertEquals(Responses.Body.SUCCESS, body.getStatus());
        return assertInstanceOf(JwtTokenResult.class, body.getResult());
    }

    // region 登录

    @Test
    void aLoginOpensAnAppSessionAndReturnsItsTokens() throws Exception {
        when(loginService.authenticate(any(), eq(LoginService.Policy.APP)))
                .thenReturn(new LoginOutcome.Success(alice, LoginSession.METHOD_PASSWORD, false, 3));

        JwtTokenResult result = tokens(controller.login(loginParams(false), request).getBody());

        verify(loginSessionService).openApp(alice, LoginSession.METHOD_PASSWORD, false, IP, "wx-miniprogram");
        AppToken access = LoginTokens.parseApp(result.accessToken());
        AppToken refresh = LoginTokens.parseApp(result.refreshToken());
        assertNotNull(access);
        assertNotNull(refresh);
        assertTrue(access.isAccess() && loginTokens.verify(access, session));
        assertTrue(refresh.isRefresh() && loginTokens.verify(refresh, session));
        assertEquals(properties.getExpiresSeconds(), result.expiresIn());
        assertEquals(3, result.remainingDays());
        // 这次登录最长还能保持的时间：会话的到期时间
        assertTrue(result.refreshExpiresIn() > 364L * 24 * 3600 && result.refreshExpiresIn() <= 365L * 24 * 3600);
        // 已经取消的字段不再出现
        String json = new ObjectMapper().writeValueAsString(result);
        assertFalse(json.contains("remembered"));
        assertFalse(json.contains("refreshAuthExpiresIn"));
        assertFalse(json.contains("sessionTimeout"));
    }

    @Test
    void theBrowserFlagAndTheClientAddressReachThePipeline() {
        when(loginService.authenticate(any(), any()))
                .thenReturn(new LoginOutcome.Success(alice, LoginSession.METHOD_PASSWORD, true, null));
        org.mockito.ArgumentCaptor<LoginService.Attempt> attempt =
                org.mockito.ArgumentCaptor.forClass(LoginService.Attempt.class);

        controller.login(loginParams(true), request);

        verify(loginService).authenticate(attempt.capture(), eq(LoginService.Policy.APP));
        assertTrue(attempt.getValue().browser());
        assertEquals(IP, attempt.getValue().ip());
        verify(loginSessionService).openApp(eq(alice), anyString(), eq(true), eq(IP), any());
    }

    @Test
    void aFailedLoginOpensNoSession() {
        when(loginService.authenticate(any(), any()))
                .thenReturn(new LoginOutcome.Failure(-1, LoginLog.STATUS_PASSWORD_WRONG, "error.loginFailed"));

        Responses.Body body = controller.login(loginParams(false), request).getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.FAILURE, body.getStatus());
        assertNull(body.getResult());
        verify(loginSessionService, never()).openApp(any(), anyString(), anyBoolean(), anyString(), any());
    }

    @Test
    void aRequiredPasswordChangeHandsOutTheChangeTokenOnly() {
        when(loginService.authenticate(any(), any())).thenReturn(new LoginOutcome.ChangeRequired(alice,
                LoginService.STATUS_PASSWORD_CHANGE_REQUIRED, "error.passwordChangeRequired", "change-token"));

        Responses.Body body = controller.login(loginParams(false), request).getBody();

        assertNotNull(body);
        assertEquals(1010, body.getStatus());
        assertEquals("change-token",
                assertInstanceOf(JwtAuthController.PasswordChangeChallenge.class, body.getResult()).changeToken());
        verify(loginSessionService, never()).openApp(any(), anyString(), anyBoolean(), anyString(), any());
    }

    @Test
    void theSecondFactorStepKeepsTheAppCarrier() {
        when(loginService.verifySecondFactor("mfa", LoginService.CARRIER_APP, 55L, "386521", IP))
                .thenReturn(new LoginOutcome.Success(alice, LoginSession.METHOD_SMS, false, null));
        JwtAuthController.MfaVerifyParams params = new JwtAuthController.MfaVerifyParams();
        params.mfaToken = "mfa";
        params.shortMessageId = 55L;
        params.code = "386521";

        tokens(controller.mfaVerify(params, request).getBody());

        verify(loginSessionService).openApp(alice, LoginSession.METHOD_SMS, false, IP, "wx-miniprogram");
    }

    // endregion

    // region 刷新

    @Test
    void aRefreshRotatesToTheNextGeneration() {
        String presented = loginTokens.refreshToken(session, 0);
        when(loginSessionService.refresh(session, 0, IP)).thenAnswer(invocation -> {
            session.setGeneration(1);
            session.setAcknowledged(false);
            return RefreshOutcome.ROTATED;
        });

        JwtTokenResult result = tokens(controller.refreshToken(refreshParams(presented), request).getBody());

        assertNotEquals(presented, result.refreshToken());
        assertEquals(1, LoginTokens.parseApp(result.refreshToken()).generation());
        assertEquals(1, LoginTokens.parseApp(result.accessToken()).generation());
        assertNull(result.remainingDays());
    }

    @Test
    void aRepeatedRefreshReturnsTheSameRefreshToken() {
        // 上一次刷新的响应没有到达客户端：客户端拿着上一代再来，得到与上一次完全相同的刷新令牌
        session.setGeneration(1);
        session.setAcknowledged(false);
        String issuedLastTime = loginTokens.refreshToken(session, 1);
        when(loginSessionService.refresh(session, 0, IP)).thenReturn(RefreshOutcome.REPEATED);

        JwtTokenResult result = tokens(controller.refreshToken(refreshParams(loginTokens.refreshToken(session, 0)),
                request).getBody());

        assertEquals(issuedLastTime, result.refreshToken());
    }

    @Test
    void aReusedRefreshTokenEndsTheLoginAndIsLogged() {
        when(loginSessionService.refresh(session, 0, IP)).thenReturn(RefreshOutcome.REUSED);

        Responses.Body body = controller.refreshToken(refreshParams(loginTokens.refreshToken(session, 0)), request)
                .getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.FAILURE, body.getStatus());
        assertNull(body.getResult());
        verify(loginLogService).loginFailure(7L, "alice", IP, LoginLog.STATUS_REFRESH_TOKEN_REUSED);
    }

    @Test
    void aLoginEndedMeanwhileIsRefusedWithoutAnAlarm() {
        when(loginSessionService.refresh(session, 0, IP)).thenReturn(RefreshOutcome.ENDED);

        Responses.Body body = controller.refreshToken(refreshParams(loginTokens.refreshToken(session, 0)), request)
                .getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.FAILURE, body.getStatus());
        verify(loginLogService, never()).loginFailure(anyLong(), anyString(), anyString(), anyShort());
    }

    @Test
    void onlyAGenuineRefreshTokenOfALiveLoginRefreshes() {
        String access = loginTokens.accessToken(session, 0, OffsetDateTime.now().toEpochSecond() + 1800);
        String forged = loginTokens.refreshToken(session, 0) + "x";
        for (String token : new String[]{null, "garbage", "eyJhbGciOiJIUzI1NiJ9.e30.c2ln", access, forged}) {
            Responses.Body body = controller.refreshToken(refreshParams(token), request).getBody();
            assertNotNull(body);
            assertEquals(Responses.Body.FAILURE, body.getStatus(), String.valueOf(token));
        }
        verify(loginSessionService, never()).refresh(any(), anyInt(), anyString());

        // 已经结束的登录
        session.setEnded(OffsetDateTime.now());
        assertEquals(Responses.Body.FAILURE,
                controller.refreshToken(refreshParams(loginTokens.refreshToken(session, 0)), request).getBody()
                        .getStatus());
        verify(loginSessionService, never()).refresh(any(), anyInt(), anyString());
    }

    @Test
    void aDisabledAccountCannotRefresh() {
        alice.setStatus(User.STATUS_LOCKED);

        Responses.Body body = controller.refreshToken(refreshParams(loginTokens.refreshToken(session, 0)), request)
                .getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.FAILURE, body.getStatus());
        verify(loginSessionService, never()).refresh(any(), anyInt(), anyString());
    }

    // endregion

    // region 退出

    @Test
    void logoutEndsThisLoginOnly() {
        when(loginSessionService.end(200L, LoginSession.END_LOGOUT)).thenReturn(true);

        Responses.Body body = controller.logout(refreshParams(loginTokens.refreshToken(session, 0)), request)
                .getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.SUCCESS, body.getStatus());
        verify(loginSessionService).end(200L, LoginSession.END_LOGOUT);
        // 别处的登录不受影响：不结束这个账号的全部会话
        verify(loginSessionService, never()).endAll(anyLong(), anyShort());
        verify(loginLogService).logout(7L, IP);
    }

    @Test
    void loggingOutAnAlreadyEndedLoginWritesNoLog() {
        // 拿着旧令牌的人不能反复往登录日志里写
        when(loginSessionService.end(200L, LoginSession.END_LOGOUT)).thenReturn(false);

        Responses.Body body = controller.logout(refreshParams(loginTokens.refreshToken(session, 0)), request)
                .getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.SUCCESS, body.getStatus());
        verify(loginLogService, never()).logout(anyLong(), anyString());
    }

    @Test
    void logoutWithAnInvalidTokenDoesNothing() {
        assertEquals(Responses.Body.SUCCESS,
                controller.logout(refreshParams("garbage"), request).getBody().getStatus());

        verify(loginSessionService, never()).end(anyLong(), anyShort());
        verify(loginLogService, never()).logout(anyLong(), anyString());
    }

    // endregion
}
