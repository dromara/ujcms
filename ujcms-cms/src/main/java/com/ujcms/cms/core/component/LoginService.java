package com.ujcms.cms.core.component;

import com.ujcms.cms.core.component.LoginOutcome.ChangeRequired;
import com.ujcms.cms.core.component.LoginOutcome.Failure;
import com.ujcms.cms.core.component.LoginOutcome.SecondFactor;
import com.ujcms.cms.core.component.LoginOutcome.Success;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.LoginLog;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.ShortMessage;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.ChangeTokenService;
import com.ujcms.cms.core.security.MfaTokenService;
import com.ujcms.cms.core.security.PiiMasker;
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
import com.ujcms.cms.core.web.api.JwtAuthController.MfaSendResult;
import com.ujcms.cms.core.web.api.JwtAuthController.PasswordChangeChallenge;
import com.ujcms.cms.core.web.api.JwtAuthController.SecondFactorChallenge;
import com.ujcms.cms.core.web.api.JwtAuthController.TotpSetupResult;
import com.ujcms.common.captcha.IpLoginAttemptService;
import com.ujcms.common.security.Secures;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Responses.Body;
import com.ujcms.common.web.Servlets;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 登录流程：所有登录入口共用的一套鉴别步骤（docs/spec/login-session/plan.md D7）。
 * <p>
 * 依次是：IP 失败次数超限拒绝 → 人机验证 → 解密口令 → 查用户 → 账号失败次数锁定 → 核对口令 → 账号状态
 * → 须先改密（首次登录强制改密、口令过期）→ 第二因子（只对能进入后台的账号）。三个入口——控制台登录接口、应用登录接口、
 * 前台登录页——都调用 {@link #authenticate}，执行的规则相同，各自只负责把结果交给客户端。入口之间的差别由
 * {@link Policy} 表达，不各写一遍。
 * <p>
 * 用户名不存在、口令错误、账号处于失败次数锁定期，三种情况的答复完全相同，并且都算一次口令：
 * 答复的内容和耗时都不能用来试探某个用户名是否存在。登录日志里仍然记着确切的原因。
 * 核对口令和验证码、累计失败次数、判断锁定都在 {@link LoginThrottle} 里，这里只管顺序和结果。
 *
 * @author PONY
 */
@Component
public class LoginService {
    private static final Logger logger = LoggerFactory.getLogger(LoginService.class);

    /** 登录响应状态码：需先修改密码（首次登录强制改密）。 */
    public static final int STATUS_PASSWORD_CHANGE_REQUIRED = 1010;
    /** 登录响应状态码：密码已过期，需先修改密码。 */
    public static final int STATUS_PASSWORD_EXPIRED = 1011;
    /** 登录响应状态码：口令已通过，还需完成第二因子（短信验证码或动态口令）验证。 */
    public static final int STATUS_SECOND_FACTOR_REQUIRED = 1020;
    /** 登录响应状态码：双因子挑战令牌无效或已过期。 */
    public static final int STATUS_SECOND_FACTOR_EXPIRED = 1021;

    /** 通道：控制台。 */
    public static final String CARRIER_CONSOLE = "console";
    /** 通道：应用（小程序、App、前后端分离网站）。 */
    public static final String CARRIER_APP = "app";
    /** 通道：前台登录页。 */
    public static final String CARRIER_SITE = "site";

    /**
     * 登录入口的规则
     *
     * @param carrier             通道。第二因子的挑战只能在发起它的通道完成
     * @param backendOnly         只允许有后台角色的账号登录
     * @param enforceChange       执行首次登录强制改密和口令有效期
     * @param enforceSecondFactor 执行第二因子验证（只对能进入后台的账号，见 {@link #authenticate}）
     */
    public record Policy(String carrier, boolean backendOnly, boolean enforceChange, boolean enforceSecondFactor) {
        /** 控制台登录接口。 */
        public static final Policy CONSOLE = new Policy(CARRIER_CONSOLE, true, true, true);
        /** 应用登录接口。 */
        public static final Policy APP = new Policy(CARRIER_APP, false, true, true);
        /**
         * 前台登录页。与登录接口执行同样的规则：须先改密、第二因子各有一个页面（{@code /login/password}、
         * {@code /login/verify}），主题没有提供模板时用系统内置的页面
         */
        public static final Policy SITE = new Policy(CARRIER_SITE, false, true, true);

        /**
         * 通道对应的规则
         */
        public static Policy of(String carrier) {
            if (CARRIER_CONSOLE.equals(carrier)) {
                return CONSOLE;
            }
            return CARRIER_SITE.equals(carrier) ? SITE : APP;
        }
    }

    /**
     * 一次登录请求
     *
     * @param username     用户名
     * @param password     SM2 加密的口令
     * @param captchaToken 人机验证的题目令牌
     * @param captcha      人机验证的答案
     * @param browser      是否浏览器访问（应用登录接口的参数，随挑战令牌带到第二步）
     * @param ip           客户端地址
     */
    public record Attempt(String username, @Nullable String password, @Nullable String captchaToken,
                          @Nullable String captcha, boolean browser, String ip) {
    }

    private final ConfigService configService;
    private final UserService userService;
    private final LoginLogService loginLogService;
    private final PasswordEncoder passwordEncoder;
    private final LoginThrottle loginThrottle;
    private final IpLoginAttemptService ipLoginAttemptService;
    private final TwoFactorGuard twoFactorGuard;
    private final Map<String, SecondFactorProvider> secondFactorProviders;
    private final UserTotpService userTotpService;
    private final SmsCodeSender smsCodeSender;
    private final ShortMessageService shortMessageService;
    private final MfaTokenService mfaTokenService;
    private final ChangeTokenService changeTokenService;
    private final LoginSessionService loginSessionService;
    private final SiteService siteService;
    private final Props props;

    public LoginService(ConfigService configService, UserService userService, LoginLogService loginLogService,
                        PasswordEncoder passwordEncoder, LoginThrottle loginThrottle,
                        IpLoginAttemptService ipLoginAttemptService, TwoFactorGuard twoFactorGuard,
                        List<SecondFactorProvider> secondFactorProviders, UserTotpService userTotpService,
                        SmsCodeSender smsCodeSender,
                        ShortMessageService shortMessageService, MfaTokenService mfaTokenService,
                        ChangeTokenService changeTokenService, LoginSessionService loginSessionService,
                        SiteService siteService, Props props) {
        this.configService = configService;
        this.userService = userService;
        this.loginLogService = loginLogService;
        this.passwordEncoder = passwordEncoder;
        this.loginThrottle = loginThrottle;
        this.ipLoginAttemptService = ipLoginAttemptService;
        this.twoFactorGuard = twoFactorGuard;
        this.secondFactorProviders = secondFactorProviders.stream()
                .collect(Collectors.toMap(SecondFactorProvider::method, Function.identity()));
        this.userTotpService = userTotpService;
        this.smsCodeSender = smsCodeSender;
        this.shortMessageService = shortMessageService;
        this.mfaTokenService = mfaTokenService;
        this.changeTokenService = changeTokenService;
        this.loginSessionService = loginSessionService;
        this.siteService = siteService;
        this.props = props;
    }

    /**
     * 用户名和口令登录
     */
    public LoginOutcome authenticate(Attempt attempt, Policy policy) {
        Config.Security security = configService.getUnique().getSecurity();
        String username = StringUtils.trimToEmpty(attempt.username());
        String ip = attempt.ip();
        // IP 登录失败超过限制次数，或须先通过人机验证。开启双因子认证时同样需要：第二因子在口令之后校验，
        // 口令这一步仍需防暴力破解
        Short rejected = loginThrottle.rejectByIp(ip, attempt.captchaToken(), attempt.captcha(), security);
        if (rejected != null) {
            loginLogService.loginFailure(username, ip, rejected);
            return failure(rejected, rejected == LoginLog.STATUS_IP_EXCESSIVE_ATTEMPTS
                    ? "error.ipExcessiveAttempts" : "error.captchaIncorrect");
        }
        // 前台密码已通过 SM2 加密，此处进行解密。没有提交口令的按空口令处理，必然不对
        String rawPassword = StringUtils.isBlank(attempt.password())
                ? "" : Secures.sm2Decrypt(attempt.password(), props.getClientSm2PrivateKey());
        User user = userService.selectByUsername(username);
        // 核对口令。失败次数的累计、账号的锁定都在 LoginThrottle 里：用户名不存在时也核对一次（对一个假的存储值）
        LoginThrottle.Verdict verdict = loginThrottle.verifyPassword(user, rawPassword, ip, security);
        // 用户名不存在
        if (user == null) {
            loginLogService.loginFailure(username, ip, LoginLog.STATUS_LOGIN_NAME_NOT_FOUND);
            return loginFailed(LoginLog.STATUS_LOGIN_NAME_NOT_FOUND, security);
        }
        // 账号处于失败次数的锁定期：口令对了也不放行，也不再累加次数
        if (verdict == LoginThrottle.Verdict.LOCKED) {
            loginLogService.loginFailure(user.getId(), username, ip, LoginLog.STATUS_USER_EXCESSIVE_ATTEMPTS);
            return loginFailed(LoginLog.STATUS_USER_EXCESSIVE_ATTEMPTS, security);
        }
        // 密码错误
        if (verdict == LoginThrottle.Verdict.WRONG) {
            loginLogService.loginFailure(user.getId(), username, ip, LoginLog.STATUS_PASSWORD_WRONG);
            return loginFailed(LoginLog.STATUS_PASSWORD_WRONG, security);
        }
        // 以下口令已经核对通过，答复确切的原因不构成账号试探
        if (user.isDisabled()) {
            short reason = LoginLog.disabledStatus(user);
            loginLogService.loginFailure(user.getId(), username, ip, reason);
            return failure(reason, disabledMessage(user));
        }
        if (policy.backendOnly() && !user.hasBackendAccess()) {
            loginLogService.loginFailure(user.getId(), username, ip, LoginLog.STATUS_NO_BACKEND_ACCESS);
            return failure(LoginLog.STATUS_NO_BACKEND_ACCESS, "error.noBackendAccess");
        }
        // 存储值不是默认算法的（如迁移来的 {bcrypt}），或迭代次数低于现在的配置（升级之前、调高次数之前存下的）：
        // 趁手里有明文，按默认算法和当前的次数重存。口令没有变，不结束登录
        if (passwordEncoder.upgradeEncoding(user.getPassword())) {
            userService.updateEncodedPassword(user, passwordEncoder.encode(rawPassword));
        }
        if (policy.enforceChange()) {
            // 首次登录强制改密：口令已校验通过，但该用户需先改密
            if (security.isForceChangePasswordOnFirstLogin() && Boolean.TRUE.equals(user.getPwdMustChange())) {
                loginLogService.loginFailure(user.getId(), username, ip, LoginLog.STATUS_PASSWORD_CHANGE_REQUIRED);
                return new ChangeRequired(user, STATUS_PASSWORD_CHANGE_REQUIRED, "error.passwordChangeRequired",
                        changeTokenService.mint(user));
            }
            // 密码已过期
            if (user.isPasswordExpired(security.getPasswordMaxDays())) {
                loginLogService.loginFailure(user.getId(), username, ip, LoginLog.STATUS_PASSWORD_EXPIRED);
                return new ChangeRequired(user, STATUS_PASSWORD_EXPIRED, "error.passwordExpired",
                        changeTokenService.mint(user));
            }
        }
        // 双因子认证：口令是第一因子，通过后才进入第二因子。此处不开始登录会话，也不清零登录失败计数（见 complete）。
        // 只对能进入后台的账号要求：它保护的是后台，会员凭口令登录（各入口相同，包括登录接口和前台登录页）。
        // 强制改密 / 密码过期先于第二因子处理：改密只凭刚才核对过的口令，先处理可避免白白消耗一条验证码。
        if (policy.enforceSecondFactor() && user.hasBackendAccess()) {
            if (twoFactorGuard.isBypassed(security)) {
                logger.warn("Two-factor authentication is bypassed by ujcms.security.disable-two-factor. "
                        + "user: {}, IP: {}", user.getUsername(), ip);
            }
            if (twoFactorGuard.isEnabled(security)) {
                return challenge(user, attempt, policy, security, ip);
            }
        }
        return complete(user, LoginSession.METHOD_PASSWORD, attempt.browser(), ip, security, policy);
    }

    /**
     * 口令已通过，下发第二因子的挑战。账号还不具备这种因子时：
     * <ul>
     *   <li>短信验证码：没有登记手机号码，拒绝并说明原因（口令已通过，不构成账号试探），由管理员在用户管理中补登。
     *       不提供登录时自己登记：持有口令的人可以绑上自己的手机，这个因子就失去了意义。</li>
     *   <li>动态口令：没有登记验证器。密钥只能由用户自己的手机生成和保存，管理员代办不了，所以在登录控制台时登记——
     *       开启双因子之前只凭口令就能登录的账号，开启之后第一次登录时绑定验证器。别的入口（登录接口、前台登录页）
     *       不提供登记，提示先登录控制台。</li>
     * </ul>
     */
    private LoginOutcome challenge(User user, Attempt attempt, Policy policy, Config.Security security, String ip) {
        SecondFactorProvider provider = provider(security);
        boolean enrolled = provider.isEnrolled(user);
        if (security.isTwoFactorTotp()) {
            if (!enrolled && !CARRIER_CONSOLE.equals(policy.carrier())) {
                loginLogService.loginFailure(user.getId(), user.getUsername(), ip, LoginLog.STATUS_TOTP_MISSING);
                return failure(LoginLog.STATUS_TOTP_MISSING, "error.totpNotEnrolled");
            }
            return new SecondFactor(user, mfaTokenService.mint(user, policy.carrier(), attempt.browser()),
                    provider.method(), null, !enrolled);
        }
        if (!enrolled) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip, LoginLog.STATUS_MOBILE_MISSING);
            return failure(LoginLog.STATUS_MOBILE_MISSING, "error.twoFactorMobileMissing");
        }
        return new SecondFactor(user, mfaTokenService.mint(user, policy.carrier(), attempt.browser()),
                provider.method(), PiiMasker.maskMobile(user.getMobile()), false);
    }

    /**
     * 全局设置里选定的第二因子
     */
    private SecondFactorProvider provider(Config.Security security) {
        SecondFactorProvider provider = secondFactorProviders.get(security.getTwoFactorMethod());
        if (provider == null) {
            throw new IllegalStateException("No SecondFactorProvider for method: " + security.getTwoFactorMethod());
        }
        return provider;
    }

    /**
     * 登录入口开的是哪种登录会话。前台登录页不开登录会话，返回 {@code null}
     */
    @Nullable
    private static Short sessionType(Policy policy) {
        if (CARRIER_CONSOLE.equals(policy.carrier())) {
            return LoginSession.TYPE_CONSOLE;
        }
        if (CARRIER_APP.equals(policy.carrier())) {
            return LoginSession.TYPE_APP;
        }
        return null;
    }

    /**
     * 完成登录：清零登录失败计数、记录登录成功。必须在<b>全部</b>认证因子通过之后调用。
     * <p>
     * 双因子登录的第一步（口令已通过、等待第二因子）不得调用：清零失败计数会让持有口令者在两次验证码猜测之间重置锁定计数。
     */
    private LoginOutcome complete(User user, String method, boolean browser, String ip, Config.Security security,
                                  Policy policy) {
        // 同时登录数已达上限、且设置为拒绝新的登录（D10）：口令和第二因子都对了，仍然不能登录，明确说出原因。
        // 前台登录页建立的是服务器会话，不在此列
        Short type = sessionType(policy);
        if (type != null && !loginSessionService.admits(user.getId(), type)) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip, LoginLog.STATUS_SESSION_LIMIT);
            return failure(LoginLog.STATUS_SESSION_LIMIT, "error.sessionLimitReached",
                    String.valueOf(security.getSessionLimit()));
        }
        loginThrottle.succeed(user, ip);
        loginLogService.loginSuccess(user.getId(), user.getUsername(), ip);
        return new Success(user, method, browser, remainingDays(user, security));
    }

    /**
     * 口令还有几天过期。只在开启了口令有效期和到期提醒、且已进入提醒期时有值
     */
    @Nullable
    private static Integer remainingDays(User user, Config.Security security) {
        int warnDays = security.getPasswordWarnDays();
        int maxDays = security.getPasswordMaxDays();
        if (maxDays <= 0 || warnDays <= 0) {
            return null;
        }
        int remaining = user.getPasswordRemainingDays(maxDays);
        return remaining <= warnDays ? remaining : null;
    }

    // region 第二因子

    /**
     * 发送双因子登录验证码。验证码发往账号登记的手机号码。验证方式是动态口令时没有这一步：答复失败（-1）并说明原因，
     * 挑战仍然有效，照常提交验证器 App 上的口令即可——不分验证方式一律先调用发送的页面，不会因此丢掉这一次登录
     *
     * @param carrier 调用的通道，须与取得挑战令牌的通道相同
     */
    public ResponseEntity<Body> sendSecondFactor(String mfaToken, String carrier, HttpServletRequest request) {
        Config config = configService.getUnique();
        Config.Security security = config.getSecurity();
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        Challenged challenged = findChallenged(mfaToken, carrier, security);
        if (challenged == null) {
            return Responses.status(STATUS_SECOND_FACTOR_EXPIRED, request, "error.secondFactorExpired");
        }
        if (security.isTwoFactorTotp()) {
            return Responses.failure(request, "error.totpNothingToSend");
        }
        User user = challenged.user();
        Failure locked = rejectIfLocked(user, ip, security);
        if (locked != null) {
            return respond(locked, request);
        }
        SmsCodeSender.SendResult result = smsCodeSender.sendMfaCode(user.getMobile(), ip, config.getSms());
        if (!result.isSuccess()) {
            return result.toFailure(request);
        }
        return Responses.ok(new MfaSendResult(result.getMessage().getId(), PiiMasker.maskMobile(user.getMobile()),
                result.getCooldownSeconds(), config.getSms().getCodeLength()));
    }

    /**
     * 开始登记动态口令：生成密钥，交给用户用验证器 App 扫码。只在控制台登录时、账号还没有登记的情况下可用；
     * 每次调用都换一个新的密钥，此前给出的二维码作废。随后用 {@link #verifySecondFactor} 提交 App 上的口令，
     * 输对即登记完成并登录
     *
     * @return 密钥和扫码地址；挑战已失效、账号已经登记过时答复 1021
     */
    public ResponseEntity<Body> setupTotp(String mfaToken, HttpServletRequest request) {
        Config config = configService.getUnique();
        Config.Security security = config.getSecurity();
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        Challenged challenged = findChallenged(mfaToken, CARRIER_CONSOLE, security);
        if (challenged == null || !security.isTwoFactorTotp()) {
            return Responses.status(STATUS_SECOND_FACTOR_EXPIRED, request, "error.secondFactorExpired");
        }
        User user = challenged.user();
        Failure locked = rejectIfLocked(user, ip, security);
        if (locked != null) {
            return respond(locked, request);
        }
        UserTotpService.Setup setup = userTotpService.begin(user, totpIssuer(config));
        if (setup == null) {
            // 挑战签发之后，这个账号在别处登记完成了：回到口令一步重新登录，届时直接输入口令
            return Responses.status(STATUS_SECOND_FACTOR_EXPIRED, request, "error.secondFactorExpired");
        }
        return Responses.ok(new TotpSetupResult(setup.secret(), setup.uri()));
    }

    /**
     * 校验第二因子。通过即完成登录
     *
     * @param carrier        调用的通道，须与取得挑战令牌的通道相同
     * @param shortMessageId 短信 ID。只有短信验证码需要
     */
    public LoginOutcome verifySecondFactor(String mfaToken, String carrier, @Nullable Long shortMessageId,
                                           String code, String ip) {
        Config config = configService.getUnique();
        Config.Security security = config.getSecurity();
        Challenged challenged = findChallenged(mfaToken, carrier, security);
        if (challenged == null) {
            return new Failure(STATUS_SECOND_FACTOR_EXPIRED, (short) -1, "error.secondFactorExpired");
        }
        User user = challenged.user();
        Failure locked = rejectIfLocked(user, ip, security);
        if (locked != null) {
            return locked;
        }
        SecondFactorProvider provider = provider(security);
        // 与口令错误一样计入 IP 与用户的登录失败次数：否则攻击者拿到口令后，可以不受锁定约束地反复猜测验证码
        LoginThrottle.Verdict verdict = loginThrottle.verifyCode(user,
                () -> provider.validate(user, shortMessageId, code, config), ip, security);
        // 上面的检查之后、核对之前，别的请求把失败次数用完了
        if (verdict == LoginThrottle.Verdict.LOCKED) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip,
                    LoginLog.STATUS_USER_EXCESSIVE_ATTEMPTS);
            return failure(LoginLog.STATUS_USER_EXCESSIVE_ATTEMPTS, "error.userExcessiveAttempts");
        }
        if (verdict == LoginThrottle.Verdict.WRONG) {
            return wrongCode(user, shortMessageId, security, ip);
        }
        return complete(user, provider.method(), challenged.browser(), ip, security, Policy.of(carrier));
    }

    /**
     * 验证器 App 里显示在账号前面的名称：默认站点的名称。一个人的手机上可能有好几套系统的口令，要认得出是哪一套
     */
    private String totpIssuer(Config config) {
        Site site = siteService.select(config.getDefaultSiteId());
        return site == null ? "" : StringUtils.trimToEmpty(site.getName());
    }

    private Failure wrongCode(User user, @Nullable Long shortMessageId, Config.Security security, String ip) {
        if (security.isTwoFactorTotp()) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip, LoginLog.STATUS_TOTP_WRONG);
            return failure(LoginLog.STATUS_TOTP_WRONG, "error.totpCodeIncorrect");
        }
        loginLogService.loginFailure(user.getId(), user.getUsername(), ip, LoginLog.STATUS_SHORT_MESSAGE_WRONG);
        // 验证码已失效（过期、尝试次数用尽、ID 不存在）：提示重新获取，而不是让用户对着作废的验证码反复重试
        ShortMessage message = shortMessageId == null ? null : shortMessageService.select(shortMessageId);
        if (message == null || message.isUsed()) {
            return failure(LoginLog.STATUS_SHORT_MESSAGE_WRONG, "error.mobileMessageExpired");
        }
        return failure(LoginLog.STATUS_SHORT_MESSAGE_WRONG, "error.mobileMessageIncorrect");
    }

    /**
     * 根据挑战令牌取得已通过口令校验的用户。令牌无效或过期、不是这个通道发起的、用户已不存在或被禁用、
     * 口令在挑战期间改过（令牌证明的是通过了旧口令的校验）、短信验证码的手机号码已被清空，均视为挑战失效。
     * 控制台通道再核对一次后台角色：挑战期间被收回角色的账号不能登录。
     */
    @Nullable
    private Challenged findChallenged(String mfaToken, String carrier, Config.Security security) {
        MfaTokenService.Challenge challenge = mfaTokenService.verify(mfaToken, carrier);
        if (challenge == null) {
            return null;
        }
        User user = userService.selectByUsername(challenge.username());
        if (user == null || user.isDisabled() || !challenge.issuedFor(user)) {
            return null;
        }
        if (!security.isTwoFactorTotp() && !provider(security).isEnrolled(user)) {
            return null;
        }
        if (CARRIER_CONSOLE.equals(carrier) && !user.hasBackendAccess()) {
            return null;
        }
        return new Challenged(user, challenge.browser());
    }

    /**
     * IP 或用户登录失败次数超限时拒绝。第二因子的每一步都检查：口令通过后被锁定的账号，不能继续收发、猜测验证码。
     * 这里口令已经通过，答复确切的原因。
     */
    @Nullable
    private Failure rejectIfLocked(User user, String ip, Config.Security security) {
        if (ipLoginAttemptService.isExcessive(ip, security.getIpMaxAttempts())) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip,
                    LoginLog.STATUS_IP_EXCESSIVE_ATTEMPTS);
            return failure(LoginLog.STATUS_IP_EXCESSIVE_ATTEMPTS, "error.ipExcessiveAttempts");
        }
        if (user.isExcessiveAttempts(security.getUserMaxAttempts(), security.getUserLockMinutes())) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip,
                    LoginLog.STATUS_USER_EXCESSIVE_ATTEMPTS);
            return failure(LoginLog.STATUS_USER_EXCESSIVE_ATTEMPTS, "error.userExcessiveAttempts");
        }
        return null;
    }

    private record Challenged(User user, boolean browser) {
    }

    // endregion

    /**
     * 把登录成功以外的结果写成接口的响应
     */
    public static ResponseEntity<Body> respond(LoginOutcome outcome, HttpServletRequest request) {
        if (outcome instanceof Failure failure) {
            return Responses.status(failure.status(), request, failure.message(), failure.args());
        }
        if (outcome instanceof ChangeRequired change) {
            Body body = new Body(change.status(), Servlets.getMessage(request, change.message()));
            body.setResult(new PasswordChangeChallenge(change.changeToken()));
            return ResponseEntity.ok().body(body);
        }
        if (outcome instanceof SecondFactor factor) {
            Body body = new Body(STATUS_SECOND_FACTOR_REQUIRED,
                    Servlets.getMessage(request, "error.secondFactorRequired"));
            body.setResult(new SecondFactorChallenge(factor.mfaToken(), factor.maskedMobile(), factor.method(),
                    factor.setupRequired() ? Boolean.TRUE : null));
            return ResponseEntity.ok().body(body);
        }
        throw new IllegalArgumentException("A successful login has no failure response");
    }

    /**
     * 用户名不存在、口令错误、账号被暂时锁定共用的答复。开启了账号失败锁定时，同一句话里提醒会被锁定：
     * 被锁住的人需要知道为什么对的口令也进不去，而这句话对三种情况都一样
     */
    private static Failure loginFailed(short reason, Config.Security security) {
        return failure(reason, security.getUserMaxAttempts() > 0 ? "error.loginFailedOrLocked" : "error.loginFailed");
    }

    private static Failure failure(short reason, String message, Object... args) {
        return new Failure(Body.FAILURE, reason, message, args);
    }

    private static String disabledMessage(User user) {
        if (user.isUnactivated()) {
            return "error.userUnactivated";
        }
        if (user.isLocked()) {
            return "error.userLocked";
        }
        if (user.isCancelled()) {
            return "error.userCancelled";
        }
        return "error.userDisabled";
    }
}
