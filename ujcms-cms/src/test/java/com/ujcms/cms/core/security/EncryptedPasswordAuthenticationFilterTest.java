package com.ujcms.cms.core.security;

import com.ujcms.cms.core.component.LoginOutcome;
import com.ujcms.cms.core.component.LoginService;
import com.ujcms.cms.core.domain.LoginLog;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.security.CaptchaIncorrectException;
import com.ujcms.common.security.IpExcessiveAttemptsException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.ujcms.common.web.exception.Http400Exception;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 前台表单登录（{@code POST /login}）是登录流程的一个入口：鉴别步骤全在 {@code LoginService}（见 {@code LoginServiceTest}），
 * 这里只验证它怎样把请求交进去、怎样把结果变成 Spring Security 的认证对象或异常——用的是前台登录页的规则，
 * 主体是用户对象，会话里记下登录代次，失败时抛出能区分原因的异常；口令之后还差一步（第二因子、须先改密）时，
 * 凭据留在会话里、转到那一步的页面，第二因子由同一个过滤器在 {@code POST /login/verify} 完成。
 */
class EncryptedPasswordAuthenticationFilterTest {
    private static final String IP = "127.0.0.1";

    private final Props props = mock(Props.class);
    private final LoginService loginService = mock(LoginService.class);
    private final AuthenticationManager authenticationManager = mock(AuthenticationManager.class);
    private final EncryptedPasswordAuthenticationFilter filter =
            new EncryptedPasswordAuthenticationFilter(props, loginService);
    private final User alice = new User();

    @BeforeEach
    void setUp() {
        filter.setAuthenticationManager(authenticationManager);
        alice.setId(7L);
        alice.setUsername("alice");
        alice.setTokenVersion(4);
    }

    private MockHttpServletRequest login(String username) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login");
        request.setRemoteAddr(IP);
        request.addParameter("username", username);
        request.addParameter("password", "sm2-ciphertext");
        request.addParameter("captcha", "answer");
        request.addParameter("captchaToken", "token");
        return request;
    }

    private void outcome(LoginOutcome outcome) {
        when(loginService.authenticate(any(), any())).thenReturn(outcome);
    }

    private static LoginOutcome.Failure failure(short reason) {
        return new LoginOutcome.Failure(-1, reason, "error.x");
    }

    @Test
    void theFormIsHandedToThePipelineUnderTheSitePolicy() {
        outcome(new LoginOutcome.Success(alice, LoginSession.METHOD_PASSWORD, true, null));
        ArgumentCaptor<LoginService.Attempt> attempt = ArgumentCaptor.forClass(LoginService.Attempt.class);

        filter.attemptAuthentication(login(" alice "), new MockHttpServletResponse());

        verify(loginService).authenticate(attempt.capture(), eq(LoginService.Policy.SITE));
        assertEquals("alice", attempt.getValue().username());
        // 口令原样（SM2 密文）交给登录流程，由它解密
        assertEquals("sm2-ciphertext", attempt.getValue().password());
        assertEquals("token", attempt.getValue().captchaToken());
        assertEquals("answer", attempt.getValue().captcha());
        assertEquals(IP, attempt.getValue().ip());
        // 口令的核对不经过 Spring Security 的认证管理器
        verifyNoInteractions(authenticationManager);
    }

    @Test
    void aSuccessBecomesAnAuthenticationWhosePrincipalIsTheUser() {
        outcome(new LoginOutcome.Success(alice, LoginSession.METHOD_PASSWORD, true, null));

        Authentication result = filter.attemptAuthentication(login("alice"), new MockHttpServletResponse());

        assertTrue(result.isAuthenticated());
        assertSame(alice, result.getPrincipal());
        assertEquals("alice", result.getName());
        assertNull(result.getCredentials(), "凭据不留在认证对象里");
    }

    @Test
    void failuresBecomeExceptionsThatKeepTheReason() {
        outcome(failure(LoginLog.STATUS_PASSWORD_WRONG));
        assertThrows(BadCredentialsException.class,
                () -> filter.attemptAuthentication(login("alice"), new MockHttpServletResponse()));

        outcome(failure(LoginLog.STATUS_LOGIN_NAME_NOT_FOUND));
        assertThrows(BadCredentialsException.class,
                () -> filter.attemptAuthentication(login("ghost"), new MockHttpServletResponse()));

        outcome(failure(LoginLog.STATUS_USER_EXCESSIVE_ATTEMPTS));
        assertThrows(LockedException.class,
                () -> filter.attemptAuthentication(login("alice"), new MockHttpServletResponse()));

        outcome(failure(LoginLog.STATUS_CAPTCHA_WRONG));
        assertThrows(CaptchaIncorrectException.class,
                () -> filter.attemptAuthentication(login("alice"), new MockHttpServletResponse()));

        outcome(failure(LoginLog.STATUS_IP_EXCESSIVE_ATTEMPTS));
        assertThrows(IpExcessiveAttemptsException.class,
                () -> filter.attemptAuthentication(login("alice"), new MockHttpServletResponse()));

        outcome(failure(LoginLog.STATUS_USER_LOCKED));
        assertThrows(DisabledException.class,
                () -> filter.attemptAuthentication(login("alice"), new MockHttpServletResponse()));
    }

    // region 口令之后还差一步

    private MockHttpServletRequest verifyRequest(MockHttpServletRequest first, String code) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login/verify");
        request.setRemoteAddr(IP);
        request.setSession(first.getSession());
        request.addParameter("code", code);
        return request;
    }

    @Test
    void aSecondFactorKeepsTheChallengeInTheSessionAndMovesOn() {
        outcome(new LoginOutcome.SecondFactor(alice, "mfa-token", "sms", "138****8000", false));
        MockHttpServletRequest request = login("alice");
        request.addParameter("remember-me", "on");

        LoginStepException e = assertThrows(LoginStepException.class,
                () -> filter.attemptAuthentication(request, new MockHttpServletResponse()));

        assertEquals("/login/verify", e.getTarget());
        assertFalse(e.isError(), "口令对了，不是失败");
        PendingLogin pending = PendingLogin.get(request, PendingLogin.STEP_VERIFY);
        assertNotNull(pending);
        assertEquals("mfa-token", pending.token());
        assertEquals("sms", pending.getMethod());
        assertEquals("138****8000", pending.getMaskedMobile());
        assertTrue(pending.rememberMe());
    }

    @Test
    void aRequiredChangeKeepsTheChangeTokenInTheSession() {
        outcome(new LoginOutcome.ChangeRequired(alice, 1011, "error.passwordExpired", "change-token"));
        MockHttpServletRequest request = login("alice");

        LoginStepException e = assertThrows(LoginStepException.class,
                () -> filter.attemptAuthentication(request, new MockHttpServletResponse()));

        assertEquals("/login/password", e.getTarget());
        PendingLogin pending = PendingLogin.get(request, PendingLogin.STEP_PASSWORD);
        assertNotNull(pending);
        assertEquals("change-token", pending.token());
        assertEquals(1011, pending.getStatus());
        assertNull(PendingLogin.get(request, PendingLogin.STEP_VERIFY));
    }

    /**
     * 凭据只留在服务端：会话里的对象没有公开的读取方法，模板拿到它也读不出挑战令牌、修改口令凭据
     */
    @Test
    void thePendingStateExposesNoCredentialToTemplates() {
        for (java.lang.reflect.Method method : PendingLogin.class.getMethods()) {
            if (method.getDeclaringClass() == PendingLogin.class && method.getParameterCount() == 0) {
                assertTrue(java.util.Set.of("getStep", "getStatus", "getMethod", "getMaskedMobile")
                        .contains(method.getName()), "public accessor not reviewed: " + method.getName());
            }
        }
    }

    @Test
    void theCodeIsCheckedAgainstTheChallengeKeptInTheSession() {
        outcome(new LoginOutcome.SecondFactor(alice, "mfa-token", "totp", null, false));
        MockHttpServletRequest first = login("alice");
        assertThrows(LoginStepException.class, () -> filter.attemptAuthentication(first, new MockHttpServletResponse()));
        when(loginService.verifySecondFactor("mfa-token", LoginService.CARRIER_SITE, null, "123456", IP))
                .thenReturn(new LoginOutcome.Success(alice, LoginSession.METHOD_TOTP, true, null));

        Authentication result = filter.attemptAuthentication(verifyRequest(first, " 123456 "),
                new MockHttpServletResponse());

        assertTrue(result.isAuthenticated());
        assertSame(alice, result.getPrincipal());
    }

    @Test
    void aWrongCodeStaysOnTheVerifyPage() {
        outcome(new LoginOutcome.SecondFactor(alice, "mfa-token", "totp", null, false));
        MockHttpServletRequest first = login("alice");
        assertThrows(LoginStepException.class, () -> filter.attemptAuthentication(first, new MockHttpServletResponse()));
        when(loginService.verifySecondFactor(any(), any(), any(), any(), any()))
                .thenReturn(new LoginOutcome.Failure(-1, LoginLog.STATUS_TOTP_WRONG, "error.totpCodeIncorrect"));

        LoginStepException e = assertThrows(LoginStepException.class, () -> filter.attemptAuthentication(
                verifyRequest(first, "000000"), new MockHttpServletResponse()));

        assertEquals("/login/verify", e.getTarget());
        assertTrue(e.isError());
        assertEquals("error.totpCodeIncorrect", e.getMessage());
        assertNotNull(PendingLogin.get(first, PendingLogin.STEP_VERIFY), "还可以再输一次");
    }

    @Test
    void anExpiredChallengeGoesBackToTheLoginPage() {
        outcome(new LoginOutcome.SecondFactor(alice, "mfa-token", "totp", null, false));
        MockHttpServletRequest first = login("alice");
        assertThrows(LoginStepException.class, () -> filter.attemptAuthentication(first, new MockHttpServletResponse()));
        when(loginService.verifySecondFactor(any(), any(), any(), any(), any())).thenReturn(new LoginOutcome.Failure(
                LoginService.STATUS_SECOND_FACTOR_EXPIRED, (short) -1, "error.secondFactorExpired"));

        LoginStepException e = assertThrows(LoginStepException.class, () -> filter.attemptAuthentication(
                verifyRequest(first, "123456"), new MockHttpServletResponse()));

        assertEquals("/login?error", e.getTarget());
        assertNull(PendingLogin.get(first), "超时的挑战不留在会话里");
    }

    @Test
    void theVerifyAddressWithoutAChallengeIsNotALogin() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login/verify");
        request.addParameter("code", "123456");

        LoginStepException e = assertThrows(LoginStepException.class,
                () -> filter.attemptAuthentication(request, new MockHttpServletResponse()));

        assertEquals("/login?error", e.getTarget());
        verifyNoInteractions(loginService);
    }

    @Test
    void submittingThePasswordAgainStartsOver() {
        outcome(new LoginOutcome.SecondFactor(alice, "mfa-token", "totp", null, false));
        MockHttpServletRequest first = login("alice");
        assertThrows(LoginStepException.class, () -> filter.attemptAuthentication(first, new MockHttpServletResponse()));

        outcome(failure(LoginLog.STATUS_PASSWORD_WRONG));
        MockHttpServletRequest second = login("alice");
        second.setSession(first.getSession());
        assertThrows(BadCredentialsException.class,
                () -> filter.attemptAuthentication(second, new MockHttpServletResponse()));

        assertNull(PendingLogin.get(second), "上一次走到一半的登录作废");
    }

    /**
     * 口令对了，但这个入口完成不了登录（没有登记手机号码、没有登记动态口令）：回登录页，把原因留给页面显示
     */
    @Test
    void aMissingFactorIsExplainedOnTheLoginPage() {
        outcome(new LoginOutcome.Failure(-1, LoginLog.STATUS_TOTP_MISSING, "error.totpNotEnrolled"));

        LoginStepException e = assertThrows(LoginStepException.class,
                () -> filter.attemptAuthentication(login("alice"), new MockHttpServletResponse()));

        assertEquals("/login?error", e.getTarget());
        assertTrue(e.isError());
        assertEquals("error.totpNotEnrolled", e.getMessage());
    }

    @Test
    void theFailureHandlerLeavesTheMessageForTheNextPage() throws Exception {
        SiteLoginFailureHandler handler = new SiteLoginFailureHandler();
        MockHttpServletRequest request = login("alice");
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationFailure(request, response,
                new LoginStepException("error.totpCodeIncorrect", "/login/verify", true));
        assertEquals("/login/verify", response.getRedirectedUrl());
        assertEquals("error.totpCodeIncorrect", SiteLoginFailureHandler.takeMessage(request));
        assertNull(SiteLoginFailureHandler.takeMessage(request), "取走即删");

        // 口令对了、转去下一步：不是错误，不留消息
        response = new MockHttpServletResponse();
        handler.onAuthenticationFailure(request, response,
                new LoginStepException("error.secondFactorRequired", "/login/verify", false));
        assertEquals("/login/verify", response.getRedirectedUrl());
        assertNull(SiteLoginFailureHandler.takeMessage(request));

        // 口令不对：与原来一样回登录页
        response = new MockHttpServletResponse();
        handler.onAuthenticationFailure(request, response, new BadCredentialsException("error.loginFailed"));
        assertEquals("/login?error", response.getRedirectedUrl());
    }

    @Test
    void rememberMeChosenAtThePasswordStepAppliesWhenTheCodePasses() throws Exception {
        outcome(new LoginOutcome.SecondFactor(alice, "mfa-token", "totp", null, false));
        MockHttpServletRequest first = login("alice");
        first.addParameter("remember-me", "on");
        assertThrows(LoginStepException.class, () -> filter.attemptAuthentication(first, new MockHttpServletResponse()));
        when(loginService.verifySecondFactor(any(), any(), any(), any(), any()))
                .thenReturn(new LoginOutcome.Success(alice, LoginSession.METHOD_TOTP, true, null));
        MockHttpServletRequest second = verifyRequest(first, "123456");
        Authentication result = filter.attemptAuthentication(second, new MockHttpServletResponse());
        org.springframework.security.web.authentication.RememberMeServices rememberMe =
                mock(org.springframework.security.web.authentication.RememberMeServices.class);
        filter.setRememberMeServices(rememberMe);
        ArgumentCaptor<jakarta.servlet.http.HttpServletRequest> seen =
                ArgumentCaptor.forClass(jakarta.servlet.http.HttpServletRequest.class);

        filter.successfulAuthentication(second, new MockHttpServletResponse(), new MockFilterChain(), result);

        verify(rememberMe).loginSuccess(seen.capture(), any(), eq(result));
        assertEquals("on", seen.getValue().getParameter("remember-me"), "第二步的表单里没有这个参数，按第一步的选择");
        assertNull(PendingLogin.get(second), "登录完成，挑战清除");
        assertEquals(4, second.getSession().getAttribute(SiteSessionGuard.EPOCH_ATTRIBUTE));
    }

    // endregion

    /**
     * 密文解不开（登录页开着的时候程序重启、换了密钥）：回登录页重新登录。过滤器里抛出别的异常走的是容器的错误页
     */
    @Test
    void anUndecryptablePasswordGoesBackToTheLoginPage() {
        when(loginService.authenticate(any(), any())).thenThrow(new Http400Exception("error.passwordCipherInvalid"));

        BadCredentialsException e = assertThrows(BadCredentialsException.class,
                () -> filter.attemptAuthentication(login("alice"), new MockHttpServletResponse()));

        assertEquals("error.passwordCipherInvalid", e.getMessage());
    }

    @Test
    void onlyPostIsAccepted() {
        MockHttpServletRequest request = login("alice");
        request.setMethod("GET");

        assertThrows(AuthenticationException.class,
                () -> filter.attemptAuthentication(request, new MockHttpServletResponse()));
        verifyNoInteractions(loginService);
    }

    @Test
    void aSuccessfulLoginRecordsTheLoginEpochInTheSession() throws Exception {
        outcome(new LoginOutcome.Success(alice, LoginSession.METHOD_PASSWORD, true, null));
        MockHttpServletRequest request = login("alice");
        Authentication result = filter.attemptAuthentication(request, new MockHttpServletResponse());

        filter.successfulAuthentication(request, new MockHttpServletResponse(), new MockFilterChain(), result);

        // 口令改过之后这个会话要失效：登录时记下账号此刻的登录代次
        assertEquals(4, request.getSession().getAttribute(SiteSessionGuard.EPOCH_ATTRIBUTE));
    }
}
