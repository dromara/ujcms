package com.ujcms.cms.core.component;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.LoginLog;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.captcha.CaptchaTokenService;
import com.ujcms.common.captcha.IpLoginAttemptService;
import com.ujcms.common.security.Secures;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.exception.Http400Exception;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 自助改密（{@code PUT /api/update-password}、控制台个人设置）的规则：不填原密码只允许已登录的本人给没有本地密码的账号
 * 设置密码；须先改密才能登录的账号不受最短使用天数限制；新密码按安全设置校验、不能与当前密码相同；成功与失败都记登录日志；
 * 原密码输错计入 IP 的失败次数，同一 IP 失败过多时与登录一样须先通过人机验证或被拒绝。
 */
class PasswordServiceTest {
    private static final String NEW_PASSWORD = "Fresh2026";

    private final LoginLogService loginLogService = mock(LoginLogService.class);
    private final UserService userService = mock(UserService.class);
    private final Props props = mock(Props.class);
    private final Secures.Pair keyPair = Secures.generateSm2QdKeyPair();
    /** 只为测试可读："h:" 加明文 */
    private final PasswordEncoder encoder = new PasswordEncoder() {
        @Override
        public String encode(CharSequence raw) {
            return "h:" + raw;
        }

        @Override
        public boolean matches(CharSequence raw, String encoded) {
            return ("h:" + raw).equals(encoded);
        }
    };
    private final IpLoginAttemptService ipLoginAttemptService = mock(IpLoginAttemptService.class);
    private final CaptchaTokenService captchaTokenService = mock(CaptchaTokenService.class);
    private final PasswordService service = new PasswordService(loginLogService, userService, encoder,
            new LoginThrottle(userService, ipLoginAttemptService, captchaTokenService, encoder), props);
    private final Config.Security security = new Config.Security();

    @BeforeEach
    void setUp() {
        when(props.getClientSm2PrivateKey()).thenReturn(keyPair.getPrivateKey());
        // 账号没有处于锁定期：占用一次尝试总是成功
        when(userService.reserveAttempt(anyLong(), anyInt(), anyInt())).thenReturn(true);
        signedIn(null);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void signedIn(String username) {
        SecurityContextHolder.getContext().setAuthentication(username == null
                ? new AnonymousAuthenticationToken("key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"))
                : UsernamePasswordAuthenticationToken.authenticated(username, null, AuthorityUtils.NO_AUTHORITIES));
    }

    private static User user(String password) {
        User user = new User();
        user.setId(7L);
        user.setUsername("alice");
        user.setPassword(password);
        return user;
    }

    private String encrypt(String raw) {
        return Secures.sm2Encrypt(raw, keyPair.getPublicKey());
    }

    private ResponseEntity<Responses.Body> change(User user, String original) {
        return service.updatePassword(user, original == null ? null : encrypt(original), encrypt(NEW_PASSWORD),
                "127.0.0.1", security, new MockHttpServletRequest());
    }

    private static String failure(ResponseEntity<Responses.Body> response) {
        Responses.Body body = response.getBody();
        assertNotNull(body);
        assertEquals(Responses.Body.FAILURE, body.getStatus());
        return body.getMessage();
    }

    private void assertChanged(ResponseEntity<Responses.Body> response, User user) {
        Responses.Body body = response.getBody();
        assertNotNull(body);
        assertEquals(Responses.Body.SUCCESS, body.getStatus(), body.getMessage());
        verify(userService).updatePassword(user, user.getExt(), NEW_PASSWORD);
        verify(loginLogService).updatePasswordSuccess(7L, "alice", "127.0.0.1");
    }

    @Test
    void anonymousRequestCannotSetAPasswordOnAnAccountWithoutOne() {
        for (String none : new String[]{null, "", User.PASSWORD_NONE}) {
            assertEquals("password cannot be null", failure(change(user(none), null)));
        }
        verify(userService, never()).updatePassword(any(), any(), anyString());
    }

    @Test
    void anotherSignedInUserCannotSetIt() {
        signedIn("mallory");
        assertEquals("password cannot be null", failure(change(user(null), null)));
        verify(userService, never()).updatePassword(any(), any(), anyString());
    }

    @Test
    void theSignedInOwnerSetsTheFirstPasswordWithoutAnOriginalWhateverTheMinimumAge() {
        signedIn("alice");
        security.setPasswordMinDays(3);
        User user = user(User.PASSWORD_NONE);
        user.setPasswordModified(OffsetDateTime.now());
        assertChanged(change(user, null), user);
    }

    @Test
    void anOriginalPasswordAgainstAnAccountWithoutOneIsWrongNotAnError() {
        User user = user(User.PASSWORD_NONE);
        assertEquals("error.passwordIncorrect", failure(change(user, "guess")));
        verify(userService).reserveAttempt(eq(7L), eq(0), anyInt());
        verify(userService, never()).updatePassword(any(), any(), anyString());
    }

    @Test
    void aFreshPasswordMayBeChangedRightAwayWhenTheChangeIsRequired() {
        security.setPasswordMinDays(3);
        User user = user("h:Temp2026");
        user.setPasswordModified(OffsetDateTime.now());
        assertEquals("error.passwordNotReachedMinDays", failure(change(user, "Temp2026")));

        user.setPwdMustChange(true);
        assertChanged(change(user, "Temp2026"), user);
    }

    @Test
    void anExpiredPasswordMayBeChangedWhateverTheMinimumAge() {
        security.setPasswordMinDays(10);
        security.setPasswordMaxDays(5);
        User user = user("h:Temp2026");
        user.setPasswordModified(OffsetDateTime.now().minusDays(7));
        assertChanged(change(user, "Temp2026"), user);
    }

    @Test
    void theNewPasswordMustDifferFromTheCurrentOne() {
        User user = user("h:" + NEW_PASSWORD);
        assertEquals("error.passwordSameAsCurrent", failure(change(user, NEW_PASSWORD)));
        verify(userService, never()).updatePassword(any(), any(), anyString());
    }

    @Test
    void theNewPasswordFollowsTheSecuritySettings() {
        security.setPasswordMinLength(12);
        assertEquals("error.passwordLength", failure(change(user("h:Temp2026"), "Temp2026")));
        security.setPasswordMinLength(0);
        security.setPasswordStrength(3);
        assertEquals("error.passwordStrength.3", failure(change(user("h:Temp2026"), "Temp2026")));
        verify(userService, never()).updatePassword(any(), any(), anyString());
        verify(loginLogService, never()).updatePasswordSuccess(any(), any(), any());
    }

    @Test
    void aWrongOriginalIsLoggedAsAPasswordChangeWithTheUsername() {
        failure(change(user("h:Temp2026"), "nope"));
        verify(loginLogService).updatePasswordFailure(eq(7L), eq("alice"), eq("127.0.0.1"), anyShort());
    }

    @Test
    void aWrongOriginalCountsAgainstTheIpLikeAFailedLogin() {
        failure(change(user("h:Temp2026"), "nope"));
        verify(ipLoginAttemptService).failure("127.0.0.1", 7L);
    }

    @Test
    void theRemainingAttemptsAreReadFromTheDatabase() {
        security.setUserMaxAttempts(5);
        // 内存里的用户对象是这次失败之前读出的（0 次），提示里的次数要以库里的为准
        when(userService.errorCount(7L)).thenReturn(2);

        ResponseEntity<Responses.Body> response = change(user("h:Temp2026"), "nope");

        assertEquals("error.passwordIncorrectAndWarning", failure(response));
        verify(userService).reserveAttempt(eq(7L), eq(5), anyInt());
        verify(userService, never()).releaseAttempt(anyLong());
    }

    @Test
    void aLockedAccountIsRefusedEvenWithTheRightOriginal() {
        security.setUserMaxAttempts(5);
        when(userService.reserveAttempt(eq(7L), eq(5), anyInt())).thenReturn(false);
        User user = user("h:Temp2026");

        assertEquals("error.userExcessiveAttempts", failure(change(user, "Temp2026")));
        verify(userService, never()).updatePassword(any(), any(), anyString());
        verify(ipLoginAttemptService, never()).failure(anyString(), any());
    }

    @Test
    void aCorrectOriginalDoesNotCountAgainstTheIp() {
        User user = user("h:Temp2026");
        assertChanged(change(user, "Temp2026"), user);
        verify(ipLoginAttemptService, never()).failure(anyString(), any());
    }

    private ResponseEntity<Responses.Body> gate(String captchaToken, String captcha) {
        return service.rejectByIp(7L, "alice", captchaToken, captcha, "127.0.0.1", security,
                new MockHttpServletRequest());
    }

    @Test
    void anIpBelowTheThresholdsPassesWithoutACaptcha() {
        assertNull(gate(null, null));
        verifyNoInteractions(captchaTokenService);
    }

    @Test
    void anIpPastTheCaptchaThresholdNeedsACaptcha() {
        when(ipLoginAttemptService.isExcessive("127.0.0.1", security.getIpCaptchaAttempts())).thenReturn(true);
        assertEquals("error.captchaIncorrect", failure(gate(null, null)));
        verify(loginLogService).updatePasswordFailure(7L, "alice", "127.0.0.1", LoginLog.STATUS_CAPTCHA_WRONG);

        when(captchaTokenService.validateCaptcha("token", "answer")).thenReturn(true);
        assertNull(gate("token", "answer"));
    }

    @Test
    void anIpPastTheMaximumIsRefusedEvenWithACaptcha() {
        security.setIpMaxAttempts(10);
        when(ipLoginAttemptService.isExcessive("127.0.0.1", 10)).thenReturn(true);
        when(captchaTokenService.validateCaptcha("token", "answer")).thenReturn(true);
        assertEquals("error.ipExcessiveAttempts", failure(gate("token", "answer")));
        verify(loginLogService).updatePasswordFailure(7L, "alice", "127.0.0.1",
                LoginLog.STATUS_IP_EXCESSIVE_ATTEMPTS);
    }

    @Test
    void policyCheckCoversLengthAndStrength() {
        security.setPasswordMinLength(8);
        security.setPasswordMaxLength(16);
        security.setPasswordStrength(1);
        assertEquals("error.passwordLength", PasswordService.checkPolicy("ab1", security).code());
        assertEquals("error.passwordLength", PasswordService.checkPolicy("abcdefgh12345678x", security).code());
        assertEquals("error.passwordStrength.1", PasswordService.checkPolicy("lettersonly", security).code());
        assertNull(PasswordService.checkPolicy("letters123", security));
        Http400Exception e = assertThrows(Http400Exception.class,
                () -> PasswordService.validatePolicy("ab1", security));
        assertEquals("error.passwordLength", e.getMessage());
    }
}
