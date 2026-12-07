package com.ujcms.cms.core.component;

import com.ujcms.cms.core.component.LoginOutcome.ChangeRequired;
import com.ujcms.cms.core.component.LoginOutcome.Failure;
import com.ujcms.cms.core.component.LoginOutcome.SecondFactor;
import com.ujcms.cms.core.component.LoginOutcome.Success;
import com.ujcms.cms.core.component.LoginService.Attempt;
import com.ujcms.cms.core.component.LoginService.Policy;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.LoginLog;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.Role;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.ChangeTokenService;
import com.ujcms.cms.core.security.MfaTokenService;
import com.ujcms.cms.core.security.TokenSigner;
import com.ujcms.cms.core.security.TwoFactorGuard;
import com.ujcms.cms.core.security.spi.SecondFactorProvider;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.service.ShortMessageService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.service.UserTotpService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.support.StaticProps;
import com.ujcms.cms.core.web.api.JwtAuthController.TotpSetupResult;
import com.ujcms.common.captcha.CaptchaTokenService;
import com.ujcms.common.captcha.IpLoginAttemptService;
import com.ujcms.common.security.Secures;
import com.ujcms.common.security.jwt.JwtProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import com.ujcms.common.web.Responses.Body;

import java.time.OffsetDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 登录流程（docs/spec/login-session/plan.md D7）：三个登录入口共用的鉴别步骤，和各入口的规则差别。
 * <p>
 * 重点守住的几条：用户名不存在、口令错误、账号被暂时锁定的答复完全相同，并且都比对了一次口令；
 * 控制台只让有后台角色的账号登录；须先改密在三个入口都执行；第二因子只要求能进入后台的账号，三个入口相同
 * （短信验证码或动态口令，docs/spec/two-factor-login/plan.md）；第二因子通过之前不清零失败次数；
 * 挑战只能在发起它的通道完成；动态口令只能在控制台登录时登记。
 */
class LoginServiceTest {
    private static final String IP = "10.0.0.8";
    private static final String STORED = "{pbkdf2}stored";
    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private final ConfigService configService = mock(ConfigService.class);
    private final UserService userService = mock(UserService.class);
    private final LoginLogService loginLogService = mock(LoginLogService.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final CaptchaTokenService captchaTokenService = mock(CaptchaTokenService.class);
    private final IpLoginAttemptService ipLoginAttemptService = mock(IpLoginAttemptService.class);
    private final TwoFactorGuard twoFactorGuard = mock(TwoFactorGuard.class);
    private final SecondFactorProvider secondFactorProvider = mock(SecondFactorProvider.class);
    private final SecondFactorProvider totpProvider = mock(SecondFactorProvider.class);
    private final UserTotpService userTotpService = mock(UserTotpService.class);
    private final SiteService siteService = mock(SiteService.class);
    private final SmsCodeSender smsCodeSender = mock(SmsCodeSender.class);
    private final ShortMessageService shortMessageService = mock(ShortMessageService.class);
    private final LoginSessionService loginSessionService = mock(LoginSessionService.class);
    private final Props props = mock(Props.class);
    private final Secures.Pair keyPair = Secures.generateSm2QdKeyPair();
    private final Config.Security security = new Config.Security();
    private final User alice = new User();
    private MfaTokenService mfaTokenService;
    private ChangeTokenService changeTokenService;
    private LoginService service;

    @BeforeEach
    void setUp() {
        StaticProps.setDataSecretKey("0123456789abcdef");
        JwtProperties jwtProperties = new JwtProperties();
        jwtProperties.setSecret(SECRET);
        TokenSigner signer = new TokenSigner(jwtProperties);
        mfaTokenService = new MfaTokenService(signer, 600);
        changeTokenService = new ChangeTokenService(signer);

        Config config = new Config();
        security.setIpMaxAttempts(10);
        security.setIpCaptchaAttempts(3);
        config.setSecurity(security);
        when(configService.getUnique()).thenReturn(config);
        when(props.getClientSm2PrivateKey()).thenReturn(keyPair.getPrivateKey());
        when(passwordEncoder.encode(anyString())).thenReturn("{pbkdf2}dummy");
        when(passwordEncoder.matches("Secret2026", STORED)).thenReturn(true);

        alice.setId(7L);
        alice.setUsername("alice");
        alice.setPassword(STORED);
        alice.setMobile("13800138000");
        alice.setPasswordModified(OffsetDateTime.now());
        when(userService.selectByUsername("alice")).thenReturn(alice);

        // 口令尝试的限制用真的（LoginThrottle），它后面的计数是模拟的：账号没有处于锁定期时，占用一次尝试总是成功
        when(userService.reserveAttempt(anyLong(), anyInt(), anyInt())).thenReturn(true);
        LoginThrottle loginThrottle = new LoginThrottle(userService, ipLoginAttemptService, captchaTokenService,
                passwordEncoder);
        // 两种第二因子：短信验证码（账号登记了手机号码即可用）和动态口令（默认还没有登记）
        when(secondFactorProvider.method()).thenReturn(Config.Security.TWO_FACTOR_SMS);
        when(secondFactorProvider.isEnrolled(any())).thenAnswer(call ->
                ((User) call.getArgument(0)).getMobile() != null);
        when(totpProvider.method()).thenReturn(Config.Security.TWO_FACTOR_TOTP);
        service = new LoginService(configService, userService, loginLogService, passwordEncoder, loginThrottle,
                ipLoginAttemptService, twoFactorGuard, List.of(secondFactorProvider, totpProvider), userTotpService,
                smsCodeSender, shortMessageService, mfaTokenService, changeTokenService, loginSessionService,
                siteService, props);
        when(loginSessionService.admits(anyLong(), anyShort())).thenReturn(true);
    }

    /**
     * 把 alice 变成后台用户：第二因子只要求这样的账号
     */
    private void makeStaff() {
        alice.setRoleList(List.of(new Role()));
    }

    private void useTotp() {
        security.setTwoFactorMethod(Config.Security.TWO_FACTOR_TOTP);
    }

    @AfterEach
    void tearDown() {
        StaticProps.setDataSecretKey(StaticProps.DEFAULT_DATA_SECRET_KEY);
    }

    /**
     * 账号处于失败次数的锁定期：数据库里占用不到尝试
     */
    private void lockAlice() {
        security.setUserMaxAttempts(5);
        when(userService.reserveAttempt(eq(7L), eq(5), anyInt())).thenReturn(false);
    }

    private Attempt attempt(String username, String password) {
        return new Attempt(username, Secures.sm2Encrypt(password, keyPair.getPublicKey()), null, null, false, IP);
    }

    // region 成功

    @Test
    void theRightPasswordLogsInAndResetsTheCounters() {
        LoginOutcome outcome = service.authenticate(attempt("alice", "Secret2026"), Policy.APP);

        Success success = assertInstanceOf(Success.class, outcome);
        assertEquals(alice, success.user());
        assertEquals(LoginSession.METHOD_PASSWORD, success.method());
        assertNull(success.remainingDays());
        verify(ipLoginAttemptService).success(IP, 7L);
        verify(userService).loginSuccess(7L, IP);
        verify(loginLogService).loginSuccess(7L, "alice", IP);
        verify(ipLoginAttemptService, never()).failure(anyString(), any());
    }

    @Test
    void theBrowserFlagTravelsWithTheOutcome() {
        Attempt browser = new Attempt("alice", Secures.sm2Encrypt("Secret2026", keyPair.getPublicKey()), null, null,
                true, IP);

        assertTrue(assertInstanceOf(Success.class, service.authenticate(browser, Policy.APP)).browser());
    }

    @Test
    void anExpiringPasswordIsAnnounced() {
        security.setPasswordMaxDays(90);
        security.setPasswordWarnDays(7);
        alice.setPasswordModified(OffsetDateTime.now().minusDays(85));

        Success success = assertInstanceOf(Success.class,
                service.authenticate(attempt("alice", "Secret2026"), Policy.APP));

        assertNotNull(success.remainingDays());
        assertTrue(success.remainingDays() <= 7);
    }

    @Test
    void aLegacyHashIsUpgradedOnLogin() {
        when(passwordEncoder.upgradeEncoding(STORED)).thenReturn(true);
        when(passwordEncoder.encode("Secret2026")).thenReturn("{pbkdf2}upgraded");

        service.authenticate(attempt("alice", "Secret2026"), Policy.APP);

        verify(userService).updateEncodedPassword(alice, "{pbkdf2}upgraded");
    }

    // endregion

    // region 同时登录数

    @Test
    void aFullAccountIsRefusedWithItsOwnMessageAndLogStatus() {
        security.setSessionLimit(2);
        when(loginSessionService.admits(7L, LoginSession.TYPE_APP)).thenReturn(false);

        Failure failure = assertInstanceOf(Failure.class,
                service.authenticate(attempt("alice", "Secret2026"), Policy.APP));

        // 口令是对的：这里可以说出确切的原因，不必装作“用户名或密码错误”
        assertEquals("error.sessionLimitReached", failure.message());
        assertEquals("2", failure.args()[0]);
        verify(loginLogService).loginFailure(7L, "alice", IP, LoginLog.STATUS_SESSION_LIMIT);
        verify(loginLogService, never()).loginSuccess(anyLong(), anyString(), anyString());
        verify(userService, never()).loginSuccess(any(), anyString());
    }

    @Test
    void theLimitIsAskedForTheKindOfSessionTheEntranceOpens() {
        alice.setRoleList(List.of(new Role()));
        service.authenticate(attempt("alice", "Secret2026"), Policy.CONSOLE);
        verify(loginSessionService).admits(7L, LoginSession.TYPE_CONSOLE);

        service.authenticate(attempt("alice", "Secret2026"), Policy.APP);
        verify(loginSessionService).admits(7L, LoginSession.TYPE_APP);
    }

    @Test
    void theSiteLoginPageOpensNoLoginSessionAndIsNotCounted() {
        when(loginSessionService.admits(anyLong(), anyShort())).thenReturn(false);

        assertInstanceOf(Success.class, service.authenticate(attempt("alice", "Secret2026"), Policy.SITE));
    }

    // endregion

    // region 不暴露用户名是否存在

    @Test
    void unknownUserWrongPasswordAndLockedAccountAnswerAlike() {
        security.setUserMaxAttempts(5);
        Failure unknown = assertInstanceOf(Failure.class, service.authenticate(attempt("ghost", "x"), Policy.APP));
        Failure wrong = assertInstanceOf(Failure.class, service.authenticate(attempt("alice", "x"), Policy.APP));
        lockAlice();
        Failure locked = assertInstanceOf(Failure.class,
                service.authenticate(attempt("alice", "Secret2026"), Policy.APP));

        assertEquals(unknown.message(), wrong.message());
        assertEquals(unknown.message(), locked.message());
        assertEquals(unknown.status(), wrong.status());
        assertEquals(unknown.status(), locked.status());
        assertEquals(0, unknown.args().length + wrong.args().length + locked.args().length, "答复里没有剩余次数之类的参数");
        // 登录日志里仍然是确切的原因
        verify(loginLogService).loginFailure("ghost", IP, LoginLog.STATUS_LOGIN_NAME_NOT_FOUND);
        verify(loginLogService).loginFailure(7L, "alice", IP, LoginLog.STATUS_PASSWORD_WRONG);
        verify(loginLogService).loginFailure(7L, "alice", IP, LoginLog.STATUS_USER_EXCESSIVE_ATTEMPTS);
    }

    @Test
    void everyFailingPathComparesAPasswordOnce() {
        // 用户名不存在：拿一个假的存储值比对，耗时与口令错误相同
        service.authenticate(attempt("ghost", "x"), Policy.APP);
        verify(passwordEncoder).matches("x", "{pbkdf2}dummy");

        // 账号被暂时锁定：照样比对
        lockAlice();
        service.authenticate(attempt("alice", "Secret2026"), Policy.APP);
        verify(passwordEncoder).matches("Secret2026", STORED);
    }

    @Test
    void anAccountWithoutAPasswordFailsLikeAWrongPassword() {
        alice.setPassword(null);

        Failure failure = assertInstanceOf(Failure.class,
                service.authenticate(attempt("alice", "anything"), Policy.APP));

        assertEquals("error.loginFailed", failure.message());
        verify(passwordEncoder).matches("anything", "{pbkdf2}dummy");
        verify(loginLogService).loginFailure(7L, "alice", IP, LoginLog.STATUS_PASSWORD_WRONG);
    }

    @Test
    void theLockoutHintAppearsOnlyWhenLockoutIsOn() {
        assertEquals("error.loginFailed",
                assertInstanceOf(Failure.class, service.authenticate(attempt("ghost", "x"), Policy.APP)).message());

        security.setUserMaxAttempts(5);
        assertEquals("error.loginFailedOrLocked",
                assertInstanceOf(Failure.class, service.authenticate(attempt("ghost", "x"), Policy.APP)).message());
    }

    @Test
    void aWrongPasswordCountsForTheIpAndTheAccount() {
        service.authenticate(attempt("alice", "x"), Policy.APP);

        // 这次失败记在这个 IP 上、记在这个账号名下；没开账号锁定时不带上限地记一次
        verify(ipLoginAttemptService).failure(IP, 7L);
        verify(userService).reserveAttempt(7L, 0, security.getUserLockMinutes());
        verify(userService, never()).releaseAttempt(anyLong());
    }

    @Test
    void withLockoutOnAnAttemptIsReservedBeforeThePasswordIsCompared() {
        security.setUserMaxAttempts(5);

        service.authenticate(attempt("alice", "x"), Policy.APP);

        // 先在库里占用一次尝试，再核对口令：同时到达的猜测由数据库逐个放行，不会都看到“还没锁定”
        InOrder inOrder = inOrder(userService, passwordEncoder);
        inOrder.verify(userService).reserveAttempt(7L, 5, security.getUserLockMinutes());
        inOrder.verify(passwordEncoder).matches("x", STORED);
        // 口令不对：占用的那一次留着，它就是这次失败；不再另记一次
        verify(userService, never()).releaseAttempt(anyLong());
        verify(userService, never()).reserveAttempt(anyLong(), eq(0), anyInt());
        verify(ipLoginAttemptService).failure(IP, 7L);
    }

    @Test
    void withLockoutOnTheRightPasswordGivesItsReservationBack() {
        security.setUserMaxAttempts(5);

        assertInstanceOf(Success.class, service.authenticate(attempt("alice", "Secret2026"), Policy.APP));

        verify(userService).reserveAttempt(7L, 5, security.getUserLockMinutes());
        verify(userService).releaseAttempt(7L);
    }

    @Test
    void aFailureAgainstAnUnknownNameCountsForTheIpOnly() {
        service.authenticate(attempt("ghost", "x"), Policy.APP);

        verify(ipLoginAttemptService).failure(IP, null);
        verify(userService, never()).reserveAttempt(anyLong(), anyInt(), anyInt());
    }

    @Test
    void aLockedAccountIsNotCountedAgain() {
        lockAlice();

        service.authenticate(attempt("alice", "x"), Policy.APP);

        verify(ipLoginAttemptService, never()).failure(anyString(), any());
        verify(userService, never()).releaseAttempt(anyLong());
        verify(userService, never()).reserveAttempt(anyLong(), eq(0), anyInt());
    }

    @Test
    void aMissingPasswordIsAFailureNotAnError() {
        Failure failure = assertInstanceOf(Failure.class,
                service.authenticate(new Attempt("alice", null, null, null, false, IP), Policy.SITE));

        assertEquals("error.loginFailed", failure.message());
    }

    // endregion

    // region IP 限制与人机验证

    @Test
    void anIpOverTheLimitIsRefusedBeforeAnythingElse() {
        when(ipLoginAttemptService.isExcessive(IP, 10)).thenReturn(true);

        Failure failure = assertInstanceOf(Failure.class,
                service.authenticate(attempt("alice", "Secret2026"), Policy.APP));

        assertEquals("error.ipExcessiveAttempts", failure.message());
        assertEquals(LoginLog.STATUS_IP_EXCESSIVE_ATTEMPTS, failure.reason());
        verify(userService, never()).selectByUsername(anyString());
        verify(loginLogService).loginFailure("alice", IP, LoginLog.STATUS_IP_EXCESSIVE_ATTEMPTS);
    }

    @Test
    void theCaptchaIsRequiredAfterRepeatedFailuresWithTwoFactorOnToo() {
        makeStaff();
        when(ipLoginAttemptService.isExcessive(IP, 3)).thenReturn(true);
        when(twoFactorGuard.isEnabled(security)).thenReturn(true);

        Failure failure = assertInstanceOf(Failure.class,
                service.authenticate(attempt("alice", "Secret2026"), Policy.APP));

        assertEquals("error.captchaIncorrect", failure.message());
        verify(loginLogService).loginFailure("alice", IP, LoginLog.STATUS_CAPTCHA_WRONG);
    }

    @Test
    void aCorrectCaptchaLetsTheLoginProceed() {
        when(ipLoginAttemptService.isExcessive(IP, 3)).thenReturn(true);
        when(captchaTokenService.validateCaptcha("token", "answer")).thenReturn(true);
        Attempt attempt = new Attempt("alice", Secures.sm2Encrypt("Secret2026", keyPair.getPublicKey()), "token",
                "answer", false, IP);

        assertInstanceOf(Success.class, service.authenticate(attempt, Policy.APP));
    }

    // endregion

    // region 账号状态与后台角色

    @Test
    void aDisabledAccountLearnsWhyOnlyAfterTheRightPassword() {
        alice.setStatus(User.STATUS_LOCKED);

        Failure right = assertInstanceOf(Failure.class,
                service.authenticate(attempt("alice", "Secret2026"), Policy.APP));
        Failure wrong = assertInstanceOf(Failure.class, service.authenticate(attempt("alice", "x"), Policy.APP));

        assertEquals("error.userLocked", right.message());
        assertEquals("error.loginFailed", wrong.message());
        verify(loginLogService).loginFailure(7L, "alice", IP, LoginLog.STATUS_USER_LOCKED);
    }

    @Test
    void theConsoleAdmitsOnlyAccountsWithABackendRole() {
        Failure member = assertInstanceOf(Failure.class,
                service.authenticate(attempt("alice", "Secret2026"), Policy.CONSOLE));

        assertEquals("error.noBackendAccess", member.message());
        assertEquals(LoginLog.STATUS_NO_BACKEND_ACCESS, member.reason());
        verify(loginLogService).loginFailure(7L, "alice", IP, LoginLog.STATUS_NO_BACKEND_ACCESS);
        verify(loginLogService, never()).loginSuccess(anyLong(), anyString(), anyString());

        alice.setRoleList(List.of(new Role()));
        assertInstanceOf(Success.class, service.authenticate(attempt("alice", "Secret2026"), Policy.CONSOLE));
    }

    @Test
    void aMemberWithoutARoleStillLogsInOnTheOtherCarriers() {
        assertInstanceOf(Success.class, service.authenticate(attempt("alice", "Secret2026"), Policy.APP));
        assertInstanceOf(Success.class, service.authenticate(attempt("alice", "Secret2026"), Policy.SITE));
    }

    // endregion

    // region 须先改密

    @Test
    void aForcedChangeHandsOutAChangeTokenInsteadOfALogin() {
        security.setForceChangePasswordOnFirstLogin(true);
        alice.setPwdMustChange(true);

        ChangeRequired change = assertInstanceOf(ChangeRequired.class,
                service.authenticate(attempt("alice", "Secret2026"), Policy.APP));

        assertEquals(LoginService.STATUS_PASSWORD_CHANGE_REQUIRED, change.status());
        assertTrue(changeTokenService.matches(change.changeToken(), alice));
        verify(loginLogService).loginFailure(7L, "alice", IP, LoginLog.STATUS_PASSWORD_CHANGE_REQUIRED);
        verify(loginLogService, never()).loginSuccess(anyLong(), anyString(), anyString());
    }

    @Test
    void anExpiredPasswordHandsOutAChangeToken() {
        security.setPasswordMaxDays(90);
        alice.setPasswordModified(OffsetDateTime.now().minusDays(100));

        ChangeRequired change = assertInstanceOf(ChangeRequired.class,
                service.authenticate(attempt("alice", "Secret2026"), Policy.APP));

        assertEquals(LoginService.STATUS_PASSWORD_EXPIRED, change.status());
        assertTrue(changeTokenService.matches(change.changeToken(), alice));
        verify(loginLogService).loginFailure(7L, "alice", IP, LoginLog.STATUS_PASSWORD_EXPIRED);
    }

    @Test
    void theSiteLoginPageEnforcesTheChangeLikeTheOtherEntrances() {
        // 前台登录页与登录接口执行同样的规则：开了强制改密，这里同样要先改密
        security.setForceChangePasswordOnFirstLogin(true);
        alice.setPwdMustChange(true);

        ChangeRequired change = assertInstanceOf(ChangeRequired.class,
                service.authenticate(attempt("alice", "Secret2026"), Policy.SITE));

        assertEquals(LoginService.STATUS_PASSWORD_CHANGE_REQUIRED, change.status());
        assertTrue(changeTokenService.matches(change.changeToken(), alice));
    }

    @Test
    void theSiteLoginPageEnforcesPasswordExpiry() {
        security.setPasswordMaxDays(90);
        alice.setPasswordModified(OffsetDateTime.now().minusDays(100));

        ChangeRequired change = assertInstanceOf(ChangeRequired.class,
                service.authenticate(attempt("alice", "Secret2026"), Policy.SITE));

        assertEquals(LoginService.STATUS_PASSWORD_EXPIRED, change.status());
    }

    // endregion

    // region 第二因子

    @Test
    void theSecondFactorIsAskedForWithoutResettingTheCounters() {
        makeStaff();
        when(twoFactorGuard.isEnabled(security)).thenReturn(true);

        SecondFactor factor = assertInstanceOf(SecondFactor.class,
                service.authenticate(attempt("alice", "Secret2026"), Policy.APP));

        assertEquals(Config.Security.TWO_FACTOR_SMS, factor.method());
        assertTrue(factor.maskedMobile().contains("*"), "号码要脱敏");
        assertNotNull(mfaTokenService.verify(factor.mfaToken(), LoginService.CARRIER_APP));
        // 口令通过还不是登录成功：这时清零失败次数，持有口令的人就能在两次验证码之间重置锁定计数
        verify(ipLoginAttemptService, never()).success(anyString(), anyLong());
        verify(userService, never()).loginSuccess(anyLong(), anyString());
        verify(loginLogService, never()).loginSuccess(anyLong(), anyString(), anyString());
    }

    @Test
    void theFirstFactorGivesItsReservationBackAndResetsNothing() {
        makeStaff();
        security.setUserMaxAttempts(5);
        when(twoFactorGuard.isEnabled(security)).thenReturn(true);

        assertInstanceOf(SecondFactor.class, service.authenticate(attempt("alice", "Secret2026"), Policy.APP));

        // 口令对了，占用的那一次还回去；此前的失败次数原样留着，等第二因子也通过才清零
        verify(userService).releaseAttempt(7L);
        verify(userService, never()).loginSuccess(anyLong(), anyString());
    }

    /**
     * 第二因子保护的是后台：只要求能进入后台的账号。会员凭口令登录，登录接口和前台登录页都一样——
     * 否则开启双因子之后，没有登记手机号码的会员全都登录不了
     */
    @Test
    void membersAreNotAskedForASecondFactorOnAnyEntrance() {
        when(twoFactorGuard.isEnabled(security)).thenReturn(true);
        alice.setMobile(null);

        assertInstanceOf(Success.class, service.authenticate(attempt("alice", "Secret2026"), Policy.APP));
        assertInstanceOf(Success.class, service.authenticate(attempt("alice", "Secret2026"), Policy.SITE));
        useTotp();
        assertInstanceOf(Success.class, service.authenticate(attempt("alice", "Secret2026"), Policy.APP));
        assertInstanceOf(Success.class, service.authenticate(attempt("alice", "Secret2026"), Policy.SITE));
    }

    /**
     * 后台账号在哪个入口登录都要过第二因子：前台登录页也不例外。此前只凭口令就能在前台登录页登录
     */
    @Test
    void aBackendAccountIsAskedOnEveryEntrance() {
        makeStaff();
        when(twoFactorGuard.isEnabled(security)).thenReturn(true);

        for (Policy policy : List.of(Policy.CONSOLE, Policy.APP, Policy.SITE)) {
            SecondFactor factor = assertInstanceOf(SecondFactor.class,
                    service.authenticate(attempt("alice", "Secret2026"), policy));
            assertNotNull(mfaTokenService.verify(factor.mfaToken(), policy.carrier()), policy.carrier());
        }
    }

    @Test
    void anAccountWithoutAMobileCannotCompleteTheSecondFactor() {
        makeStaff();
        when(twoFactorGuard.isEnabled(security)).thenReturn(true);
        alice.setMobile(null);

        Failure failure = assertInstanceOf(Failure.class,
                service.authenticate(attempt("alice", "Secret2026"), Policy.APP));

        assertEquals("error.twoFactorMobileMissing", failure.message());
        verify(loginLogService).loginFailure(7L, "alice", IP, LoginLog.STATUS_MOBILE_MISSING);
    }

    @Test
    void theRightCodeCompletesTheLogin() {
        String mfaToken = mfaTokenService.mint(alice, LoginService.CARRIER_APP, false);
        when(secondFactorProvider.validate(eq(alice), eq(55L), eq("386521"), any())).thenReturn(true);

        Success success = assertInstanceOf(Success.class,
                service.verifySecondFactor(mfaToken, LoginService.CARRIER_APP, 55L, "386521", IP));

        assertEquals(LoginSession.METHOD_SMS, success.method());
        verify(ipLoginAttemptService).success(IP, 7L);
        verify(loginLogService).loginSuccess(7L, "alice", IP);
    }

    @Test
    void aWrongCodeCountsLikeAWrongPassword() {
        String mfaToken = mfaTokenService.mint(alice, LoginService.CARRIER_APP, false);

        Failure failure = assertInstanceOf(Failure.class,
                service.verifySecondFactor(mfaToken, LoginService.CARRIER_APP, 55L, "000000", IP));

        assertEquals(LoginLog.STATUS_SHORT_MESSAGE_WRONG, failure.reason());
        verify(ipLoginAttemptService).failure(IP, 7L);
        verify(userService).reserveAttempt(7L, 0, security.getUserLockMinutes());
        verify(loginLogService, atLeastOnce()).loginFailure(7L, "alice", IP, LoginLog.STATUS_SHORT_MESSAGE_WRONG);
    }

    @Test
    void aChallengeFromTheAppCarrierCannotOpenTheConsole() {
        // 控制台登录只对后台用户开放：不能拿应用登录接口取得的挑战到控制台来完成
        makeStaff();
        String appToken = mfaTokenService.mint(alice, LoginService.CARRIER_APP, false);
        when(secondFactorProvider.validate(any(), anyLong(), anyString(), any())).thenReturn(true);

        Failure failure = assertInstanceOf(Failure.class,
                service.verifySecondFactor(appToken, LoginService.CARRIER_CONSOLE, 55L, "386521", IP));

        assertEquals(LoginService.STATUS_SECOND_FACTOR_EXPIRED, failure.status());
    }

    @Test
    void aChallengeFromTheSiteLoginPageCompletesOnlyThere() {
        makeStaff();
        String siteToken = mfaTokenService.mint(alice, LoginService.CARRIER_SITE, true);
        when(secondFactorProvider.validate(any(), anyLong(), anyString(), any())).thenReturn(true);

        assertEquals(LoginService.STATUS_SECOND_FACTOR_EXPIRED, assertInstanceOf(Failure.class,
                service.verifySecondFactor(siteToken, LoginService.CARRIER_APP, 55L, "386521", IP)).status());
        assertEquals(LoginService.STATUS_SECOND_FACTOR_EXPIRED, assertInstanceOf(Failure.class,
                service.verifySecondFactor(siteToken, LoginService.CARRIER_CONSOLE, 55L, "386521", IP)).status());

        // 前台登录页建立的是服务器会话，不是登录会话：同时登录数不管它
        when(loginSessionService.admits(anyLong(), anyShort())).thenReturn(false);
        assertInstanceOf(Success.class,
                service.verifySecondFactor(siteToken, LoginService.CARRIER_SITE, 55L, "386521", IP));
    }

    @Test
    void theConsoleChallengeFailsOnceTheBackendRoleIsGone() {
        String consoleToken = mfaTokenService.mint(alice, LoginService.CARRIER_CONSOLE, true);
        when(secondFactorProvider.validate(any(), anyLong(), anyString(), any())).thenReturn(true);

        // 挑战期间被收回了后台角色
        Failure failure = assertInstanceOf(Failure.class,
                service.verifySecondFactor(consoleToken, LoginService.CARRIER_CONSOLE, 55L, "386521", IP));
        assertEquals(LoginService.STATUS_SECOND_FACTOR_EXPIRED, failure.status());

        makeStaff();
        assertInstanceOf(Success.class,
                service.verifySecondFactor(consoleToken, LoginService.CARRIER_CONSOLE, 55L, "386521", IP));
    }

    /**
     * 挑战令牌证明的是“通过了签发时那个口令的校验”：口令在挑战期间被修改或重置的，令牌随即作废，
     * 知道旧口令的人不能凭先前取得的挑战继续完成登录
     */
    @Test
    void aChallengeDiesWithThePasswordItWasIssuedFor() {
        String mfaToken = mfaTokenService.mint(alice, LoginService.CARRIER_APP, false);
        when(secondFactorProvider.validate(any(), anyLong(), anyString(), any())).thenReturn(true);
        alice.setPassword(alice.getPassword() + "-changed");

        Failure failure = assertInstanceOf(Failure.class,
                service.verifySecondFactor(mfaToken, LoginService.CARRIER_APP, 55L, "386521", IP));

        assertEquals(LoginService.STATUS_SECOND_FACTOR_EXPIRED, failure.status());
        verify(secondFactorProvider, never()).validate(any(), any(), any(), any());
        verify(ipLoginAttemptService, never()).success(anyString(), anyLong());
    }

    @Test
    void aLockedAccountCannotKeepGuessingCodes() {
        security.setUserMaxAttempts(5);
        alice.getExt().setErrorCount(5);
        String mfaToken = mfaTokenService.mint(alice, LoginService.CARRIER_APP, false);

        Failure failure = assertInstanceOf(Failure.class,
                service.verifySecondFactor(mfaToken, LoginService.CARRIER_APP, 55L, "386521", IP));

        assertEquals("error.userExcessiveAttempts", failure.message());
        verify(secondFactorProvider, never()).validate(any(), any(), any(), any());
    }

    @Test
    void aCodeIsNotCheckedOnceTheAttemptsAreUsedUp() {
        // 读出用户时还没锁定，核对之前别的请求把次数用完了：库里占用不到，验证码不核对（它自己的尝试次数不白白消耗）
        lockAlice();
        String mfaToken = mfaTokenService.mint(alice, LoginService.CARRIER_APP, false);

        Failure failure = assertInstanceOf(Failure.class,
                service.verifySecondFactor(mfaToken, LoginService.CARRIER_APP, 55L, "386521", IP));

        assertEquals("error.userExcessiveAttempts", failure.message());
        verify(secondFactorProvider, never()).validate(any(), any(), any(), any());
        verify(ipLoginAttemptService, never()).failure(anyString(), any());
    }

    @Test
    void anExpiredOrForeignChallengeSendsTheUserBackToThePasswordStep() {
        Failure failure = assertInstanceOf(Failure.class,
                service.verifySecondFactor("garbage", LoginService.CARRIER_APP, 55L, "386521", IP));

        assertEquals(LoginService.STATUS_SECOND_FACTOR_EXPIRED, failure.status());
        assertEquals("error.secondFactorExpired", failure.message());
    }

    // endregion

    // region 动态口令

    @Test
    void anEnrolledAccountIsAskedForItsAuthenticatorCode() {
        makeStaff();
        useTotp();
        when(twoFactorGuard.isEnabled(security)).thenReturn(true);
        when(totpProvider.isEnrolled(alice)).thenReturn(true);
        // 动态口令不依赖手机号码
        alice.setMobile(null);

        for (Policy policy : List.of(Policy.CONSOLE, Policy.APP, Policy.SITE)) {
            SecondFactor factor = assertInstanceOf(SecondFactor.class,
                    service.authenticate(attempt("alice", "Secret2026"), policy));
            assertEquals(Config.Security.TWO_FACTOR_TOTP, factor.method());
            assertNull(factor.maskedMobile());
            assertEquals(false, factor.setupRequired());
        }
    }

    /**
     * 还没有登记的账号在登录控制台时登记。别的入口不提供登记：登录接口的客户端、前台登录页没有扫码这一步，
     * 明确告知先去控制台
     */
    @Test
    void enrolmentIsOfferedOnTheConsoleOnly() {
        makeStaff();
        useTotp();
        when(twoFactorGuard.isEnabled(security)).thenReturn(true);

        SecondFactor factor = assertInstanceOf(SecondFactor.class,
                service.authenticate(attempt("alice", "Secret2026"), Policy.CONSOLE));
        assertTrue(factor.setupRequired());

        for (Policy policy : List.of(Policy.APP, Policy.SITE)) {
            Failure failure = assertInstanceOf(Failure.class,
                    service.authenticate(attempt("alice", "Secret2026"), policy));
            assertEquals("error.totpNotEnrolled", failure.message());
            assertEquals(LoginLog.STATUS_TOTP_MISSING, failure.reason());
        }
        verify(loginLogService, atLeastOnce()).loginFailure(7L, "alice", IP, LoginLog.STATUS_TOTP_MISSING);
    }

    @Test
    void setupHandsOutASecretForAConsoleChallengeOnly() {
        makeStaff();
        useTotp();
        MockHttpServletRequest request = new MockHttpServletRequest();
        when(userTotpService.begin(eq(alice), anyString()))
                .thenReturn(new UserTotpService.Setup("SECRET", "otpauth://totp/x"));

        ResponseEntity<Body> ok = service.setupTotp(
                mfaTokenService.mint(alice, LoginService.CARRIER_CONSOLE, true), request);
        assertEquals(0, ok.getBody().getStatus());
        assertEquals(new TotpSetupResult("SECRET", "otpauth://totp/x"), ok.getBody().getResult());

        // 应用、前台登录页的挑战不能用来登记
        ResponseEntity<Body> foreign = service.setupTotp(
                mfaTokenService.mint(alice, LoginService.CARRIER_APP, true), request);
        assertEquals(LoginService.STATUS_SECOND_FACTOR_EXPIRED, foreign.getBody().getStatus());
    }

    @Test
    void setupIsRefusedOnceTheAccountIsEnrolledOrTheMethodIsSms() {
        makeStaff();
        MockHttpServletRequest request = new MockHttpServletRequest();
        String token = mfaTokenService.mint(alice, LoginService.CARRIER_CONSOLE, true);

        // 验证方式是短信验证码：没有登记这回事
        assertEquals(LoginService.STATUS_SECOND_FACTOR_EXPIRED, service.setupTotp(token, request).getBody().getStatus());
        verify(userTotpService, never()).begin(any(), anyString());

        // 已经登记完成的账号不能凭口令再换一个验证器（begin 返回 null）
        useTotp();
        assertEquals(LoginService.STATUS_SECOND_FACTOR_EXPIRED, service.setupTotp(token, request).getBody().getStatus());
    }

    @Test
    void theRightAuthenticatorCodeCompletesTheLogin() {
        makeStaff();
        useTotp();
        alice.setMobile(null);
        String mfaToken = mfaTokenService.mint(alice, LoginService.CARRIER_CONSOLE, true);
        when(totpProvider.validate(eq(alice), any(), eq("123456"), any())).thenReturn(true);

        Success success = assertInstanceOf(Success.class,
                service.verifySecondFactor(mfaToken, LoginService.CARRIER_CONSOLE, null, "123456", IP));

        assertEquals(LoginSession.METHOD_TOTP, success.method());
        verify(secondFactorProvider, never()).validate(any(), any(), any(), any());
        verify(loginLogService).loginSuccess(7L, "alice", IP);
    }

    @Test
    void aWrongAuthenticatorCodeCountsLikeAWrongPassword() {
        makeStaff();
        useTotp();
        String mfaToken = mfaTokenService.mint(alice, LoginService.CARRIER_CONSOLE, true);

        Failure failure = assertInstanceOf(Failure.class,
                service.verifySecondFactor(mfaToken, LoginService.CARRIER_CONSOLE, null, "000000", IP));

        assertEquals("error.totpCodeIncorrect", failure.message());
        assertEquals(LoginLog.STATUS_TOTP_WRONG, failure.reason());
        verify(ipLoginAttemptService).failure(IP, 7L);
        verify(loginLogService).loginFailure(7L, "alice", IP, LoginLog.STATUS_TOTP_WRONG);
    }

    @Test
    void thereIsNothingToSendForAnAuthenticatorCode() {
        makeStaff();
        useTotp();
        String mfaToken = mfaTokenService.mint(alice, LoginService.CARRIER_CONSOLE, true);

        ResponseEntity<Body> response = service.sendSecondFactor(mfaToken, LoginService.CARRIER_CONSOLE,
                new MockHttpServletRequest());

        // 答复的是普通失败，不是“挑战已失效”：调用方不会因此把用户送回密码一步
        assertEquals(Body.FAILURE, response.getBody().getStatus());
        verify(smsCodeSender, never()).sendMfaCode(any(), anyString(), any());
        // 一个无效的挑战令牌仍然答复已失效，与验证方式无关
        assertEquals(LoginService.STATUS_SECOND_FACTOR_EXPIRED, service.sendSecondFactor("bogus",
                LoginService.CARRIER_CONSOLE, new MockHttpServletRequest()).getBody().getStatus());
    }

    // endregion
}
