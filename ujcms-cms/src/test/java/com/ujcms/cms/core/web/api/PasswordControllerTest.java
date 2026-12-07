package com.ujcms.cms.core.web.api;

import com.ujcms.cms.core.component.LoginThrottle;
import com.ujcms.cms.core.component.PasswordService;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.LoginLog;
import com.ujcms.cms.core.domain.ShortMessage;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.ChangeTokenService;
import com.ujcms.cms.core.security.TokenSigner;
import com.ujcms.cms.core.security.TwoFactorGuard;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.ShortMessageService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.captcha.CaptchaTokenService;
import com.ujcms.common.captcha.IpLoginAttemptService;
import com.ujcms.common.security.Secures;
import com.ujcms.common.security.jwt.JwtProperties;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http401Exception;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 改密、重置密码接口。
 * <p>
 * 修改密码只有两种用法（docs/spec/login-session/plan.md D7）：已登录的本人凭原密码改；登录时被要求先改密的，
 * 凭登录接口给的修改口令凭据改。不登录、凭用户名和原密码改密的用法已经取消，那是一个可以匿名试口令的入口。
 * 凭原密码改时，同一 IP 失败过多先要人机验证，输错计入 IP 的失败次数。
 * <p>
 * 重置密码：验证码通过后才报手机号 / 邮箱未注册（400，不是 500）；新密码先按安全设置校验，不合规时不耗用验证码；
 * 凭验证码重置成功记入登录日志。
 */
class PasswordControllerTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private final UserService userService = mock(UserService.class);
    private final ConfigService configService = mock(ConfigService.class);
    private final LoginLogService loginLogService = mock(LoginLogService.class);
    private final ShortMessageService shortMessageService = mock(ShortMessageService.class);
    private final IpLoginAttemptService ipLoginAttemptService = mock(IpLoginAttemptService.class);
    private final TwoFactorGuard twoFactorGuard = mock(TwoFactorGuard.class);
    private final Props props = mock(Props.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final Secures.Pair keyPair = Secures.generateSm2QdKeyPair();
    private final Config config = new Config();
    private final Config.Security security = new Config.Security();
    private final CaptchaTokenService captchaTokenService = mock(CaptchaTokenService.class);
    private final ChangeTokenService changeTokenService = new ChangeTokenService(signer());
    private final PasswordController controller = new PasswordController(userService, configService,
            new PasswordService(loginLogService, userService, encoder,
                    new LoginThrottle(userService, ipLoginAttemptService, captchaTokenService, encoder), props),
            loginLogService, shortMessageService, twoFactorGuard, changeTokenService, props);
    private final User alice = new User();

    private static TokenSigner signer() {
        JwtProperties jwtProperties = new JwtProperties();
        jwtProperties.setSecret(SECRET);
        return new TokenSigner(jwtProperties);
    }

    @BeforeEach
    void setUp() {
        config.setSecurity(security);
        when(configService.getUnique()).thenReturn(config);
        when(props.getClientSm2PrivateKey()).thenReturn(keyPair.getPrivateKey());
        alice.setId(9L);
        alice.setUsername("alice");
        alice.setPassword("stored-hash");
        when(userService.selectByUsername("alice")).thenReturn(alice);
        // 账号没有处于锁定期：占用一次尝试总是成功
        when(userService.reserveAttempt(anyLong(), anyInt(), anyInt())).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        Contexts.clearCurrentUser();
    }

    private String encrypt(String raw) {
        return Secures.sm2Encrypt(raw, keyPair.getPublicKey());
    }

    private static PasswordController.UpdatePasswordParams params() {
        return new PasswordController.UpdatePasswordParams();
    }

    // ---- 不登录、不带凭据：不能调用 ----

    @Test
    void anAnonymousCallerWithoutAChangeTokenGets401() {
        PasswordController.UpdatePasswordParams params = params();
        params.password = encrypt("guess");
        params.newPassword = encrypt("Taken2026");

        assertThrows(Http401Exception.class, () -> controller.updatePassword(params, new MockHttpServletRequest()));

        // 匿名的人在这里试不了任何账号的口令
        verify(userService, never()).selectByUsername(any());
        verifyNoInteractions(ipLoginAttemptService);
        // 口令没有被核对过（编码器只在启动时造过一个假的存储值）
        verify(encoder, never()).matches(any(), any());
    }

    // ---- 已登录的本人凭原密码改 ----

    @Test
    void theSignedInOwnerChangesThePasswordWithTheOriginal() {
        Contexts.setCurrentUser(alice);
        when(encoder.matches("Old2026", "stored-hash")).thenReturn(true);
        PasswordController.UpdatePasswordParams params = params();
        params.password = encrypt("Old2026");
        params.newPassword = encrypt("Fresh2026");

        Responses.Body body = controller.updatePassword(params, new MockHttpServletRequest()).getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.SUCCESS, body.getStatus());
        verify(userService).updatePassword(alice, alice.getExt(), "Fresh2026");
    }

    @Test
    void aWrongOriginalCountsAgainstTheIp() {
        Contexts.setCurrentUser(alice);
        PasswordController.UpdatePasswordParams params = params();
        params.password = encrypt("guess");
        params.newPassword = encrypt("Taken2026");

        controller.updatePassword(params, new MockHttpServletRequest());

        verify(ipLoginAttemptService).failure(any(), eq(9L));
        verify(userService, never()).updatePassword(any(), any(), anyString());
    }

    @Test
    void anIpPastTheCaptchaThresholdIsStoppedBeforeThePasswordIsChecked() {
        Contexts.setCurrentUser(alice);
        when(ipLoginAttemptService.isExcessive(any(), eq(security.getIpCaptchaAttempts()))).thenReturn(true);
        PasswordController.UpdatePasswordParams params = params();
        params.password = encrypt("guess");
        params.newPassword = encrypt("Taken2026");

        Responses.Body body = controller.updatePassword(params, new MockHttpServletRequest()).getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.FAILURE, body.getStatus());
        assertEquals("error.captchaIncorrect", body.getMessage());
        verify(encoder, never()).matches(any(), any());
        verify(loginLogService).updatePasswordFailure(eq(9L), eq("alice"), any(), eq(LoginLog.STATUS_CAPTCHA_WRONG));
    }

    @Test
    void theSiteSessionThatChangedThePasswordStaysSignedIn() {
        // 改密结束这个账号在各处的登录（登录代次加一）。提交修改的前台会话记上新的代次，不用重新登录
        Contexts.setCurrentUser(alice);
        when(encoder.matches("Old2026", "stored-hash")).thenReturn(true);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.getSession(true).setAttribute("ujcms.loginEpoch", 4);
        alice.setTokenVersion(5);
        PasswordController.UpdatePasswordParams params = params();
        params.password = encrypt("Old2026");
        params.newPassword = encrypt("Fresh2026");

        controller.updatePassword(params, request);

        assertEquals(5, request.getSession().getAttribute("ujcms.loginEpoch"));
    }

    // ---- 登录时被要求先改密：凭修改口令凭据 ----

    @Test
    void aChangeTokenReplacesTheOriginalPassword() {
        PasswordController.UpdatePasswordParams params = params();
        params.changeToken = changeTokenService.mint(alice);
        params.newPassword = encrypt("Fresh2026");

        Responses.Body body = controller.updatePassword(params, new MockHttpServletRequest()).getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.SUCCESS, body.getStatus());
        // 口令在登录时刚核对过：请求里没有原口令，照样改成
        verify(userService).updatePassword(alice, alice.getExt(), "Fresh2026");
    }

    @Test
    void aChangeTokenWorksOnlyUntilThePasswordChanges() {
        PasswordController.UpdatePasswordParams params = params();
        params.changeToken = changeTokenService.mint(alice);
        params.newPassword = encrypt("Fresh2026");
        // 口令已经改过（凭这枚凭据改的也算）
        alice.setPassword("another-hash");

        Responses.Body body = controller.updatePassword(params, new MockHttpServletRequest()).getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.FAILURE, body.getStatus());
        assertEquals("error.changeTokenInvalid", body.getMessage());
        verify(userService, never()).updatePassword(any(), any(), anyString());
    }

    @Test
    void aForgedOrForeignChangeTokenIsRefused() {
        User bob = new User();
        bob.setUsername("bob");
        bob.setPassword("stored-hash");
        for (String token : new String[]{"garbage", changeTokenService.mint(bob)}) {
            PasswordController.UpdatePasswordParams params = params();
            params.changeToken = token;
            params.newPassword = encrypt("Fresh2026");

            Responses.Body body = controller.updatePassword(params, new MockHttpServletRequest()).getBody();

            assertNotNull(body);
            assertEquals("error.changeTokenInvalid", body.getMessage());
        }
        verify(userService, never()).updatePassword(any(), any(), anyString());
    }

    @Test
    void aChangeTokenOfADisabledAccountIsRefused() {
        PasswordController.UpdatePasswordParams params = params();
        params.changeToken = changeTokenService.mint(alice);
        params.newPassword = encrypt("Fresh2026");
        alice.setStatus(User.STATUS_LOCKED);

        Responses.Body body = controller.updatePassword(params, new MockHttpServletRequest()).getBody();

        assertNotNull(body);
        assertEquals("error.changeTokenInvalid", body.getMessage());
    }

    @Test
    void theNewPasswordIsStillCheckedAgainstThePolicy() {
        security.setPasswordMinLength(12);
        PasswordController.UpdatePasswordParams params = params();
        params.changeToken = changeTokenService.mint(alice);
        params.newPassword = encrypt("short1");

        Responses.Body body = controller.updatePassword(params, new MockHttpServletRequest()).getBody();

        assertNotNull(body);
        assertEquals(Responses.Body.FAILURE, body.getStatus());
        verify(userService, never()).updatePassword(any(), any(), anyString());
    }

    // ---- 凭验证码重置 ----

    @Test
    void aResetByCodeLeavesALoginLogRow() {
        User member = new User();
        member.setId(9L);
        member.setUsername("alice");
        when(shortMessageService.validateCode(any(), eq("nobody@example.com"), any(), anyInt(),
                eq(ShortMessage.USAGE_RESET_PASSWORD))).thenReturn(true);
        when(userService.selectByEmail("nobody@example.com")).thenReturn(member);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("203.0.113.9");

        controller.resetPassword(reset("Fresh2026"), request);

        verify(userService).updatePassword(member, member.getExt(), "Fresh2026");
        verify(loginLogService).updatePasswordSuccess(9L, "alice", "203.0.113.9");
    }

    private PasswordController.ResetPasswordParams reset(String password) {
        PasswordController.ResetPasswordParams params = new PasswordController.ResetPasswordParams();
        params.password = encrypt(password);
        params.email = "nobody@example.com";
        params.emailMessageId = 1L;
        params.emailMessageValue = "123456";
        return params;
    }

    @Test
    void resetForAnUnregisteredEmailAnswers400AfterTheCode() {
        when(shortMessageService.validateCode(any(), eq("nobody@example.com"), any(), anyInt(),
                eq(ShortMessage.USAGE_RESET_PASSWORD))).thenReturn(true);

        Http400Exception e = assertThrows(Http400Exception.class,
                () -> controller.resetPassword(reset("Fresh2026"), new MockHttpServletRequest()));

        assertEquals("error.emailNotExist", e.getMessage());
    }

    /**
     * 凭验证码重置与凭原密码改密同一套规则：不能与当前口令、最近用过的口令相同，被锁定的账号不能换口令。
     * 以前这里只检查长度和强度，“历史密码”的限制走一遍找回密码就绕过去了
     */
    @Test
    void aResetCannotReuseTheCurrentOrARecentPassword() {
        User member = new User();
        member.setId(9L);
        member.setUsername("alice");
        member.setPassword("stored-hash");
        member.setHistoryPassword("old-hash-1,old-hash-2");
        security.setPasswordMaxHistory(3);
        when(shortMessageService.validateCode(any(), eq("nobody@example.com"), any(), anyInt(),
                eq(ShortMessage.USAGE_RESET_PASSWORD))).thenReturn(true);
        when(userService.selectByEmail("nobody@example.com")).thenReturn(member);

        when(encoder.matches("Fresh2026", "stored-hash")).thenReturn(true);
        assertEquals("error.passwordSameAsCurrent", assertThrows(Http400Exception.class,
                () -> controller.resetPassword(reset("Fresh2026"), new MockHttpServletRequest())).getMessage());

        when(encoder.matches("Older2026", "old-hash-2")).thenReturn(true);
        assertEquals("error.passwordMatchesHistory", assertThrows(Http400Exception.class,
                () -> controller.resetPassword(reset("Older2026"), new MockHttpServletRequest())).getMessage());

        verify(userService, never()).updatePassword(any(), any(), anyString());
    }

    @Test
    void aLockedAccountCannotResetItsPassword() {
        User member = new User();
        member.setId(9L);
        member.setUsername("alice");
        member.setStatus(User.STATUS_LOCKED);
        when(shortMessageService.validateCode(any(), eq("nobody@example.com"), any(), anyInt(),
                eq(ShortMessage.USAGE_RESET_PASSWORD))).thenReturn(true);
        when(userService.selectByEmail("nobody@example.com")).thenReturn(member);

        assertEquals("error.userDisabled", assertThrows(Http400Exception.class,
                () -> controller.resetPassword(reset("Fresh2026"), new MockHttpServletRequest())).getMessage());
        verify(userService, never()).updatePassword(any(), any(), anyString());
    }

    @Test
    void resetChecksThePasswordBeforeSpendingTheCode() {
        security.setPasswordMinLength(12);

        Http400Exception e = assertThrows(Http400Exception.class,
                () -> controller.resetPassword(reset("short1"), new MockHttpServletRequest()));

        assertEquals("error.passwordLength", e.getMessage());
        verifyNoInteractions(shortMessageService);
    }
}
