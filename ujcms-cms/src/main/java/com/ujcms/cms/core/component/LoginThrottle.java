package com.ujcms.cms.core.component;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.LoginLog;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.common.captcha.CaptchaTokenService;
import com.ujcms.common.captcha.IpLoginAttemptService;
import com.ujcms.common.security.Secures;
import org.jspecify.annotations.Nullable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.function.BooleanSupplier;

/**
 * 口令尝试的限制：同一 IP 的失败次数、同一账号的失败次数（锁定）、人机验证。凡是核对口令或登录验证码的地方——登录、
 * 第二因子、凭原口令修改口令、控制台再次验证口令、会员中心修改邮箱 / 手机 / 注销——都从这里走，核对的步骤只写这一遍：
 * 哪一处自己核对口令而漏了计数，哪一处就是不受限制地猜口令的入口。
 * <p>
 * 一次核对的顺序是：开了账号失败锁定的，先在数据库里占用一次尝试（{@code UserService#reserveAttempt}），占不到即账号
 * 处于锁定期；然后核对；通过就把占用的一次还回去，不通过就留着（它就是这次失败），并记一次 IP 的失败。
 * “是否锁定”与“失败次数加一”是同一条语句，同时到达的许多个猜测里，一个锁定时长之内放行的不超过设定的次数。
 * <p>
 * 用户名不存在、口令错误、账号处于锁定期，都恰好核对一次口令（对一个现造的假存储值），耗时不能用来区分这三种情况。
 * <p>
 * 不要在事务里调用这里的方法：计数要在核对之前提交，别的请求才看得到。
 *
 * @author PONY
 */
@Component
public class LoginThrottle {
    /**
     * 一次核对的结论
     */
    public enum Verdict {
        /**
         * 核对通过
         */
        PASSED,
        /**
         * 不对（口令错误、用户名不存在、验证码不对）。已计入 IP 和账号的失败次数
         */
        WRONG,
        /**
         * 账号处于失败次数的锁定期。口令对了也不放行，也不再累加次数
         */
        LOCKED
    }

    private final UserService userService;
    private final IpLoginAttemptService ipLoginAttemptService;
    private final CaptchaTokenService captchaTokenService;
    private final PasswordEncoder passwordEncoder;
    /**
     * 用户名不存在、账号没有口令时拿来比对的存储值：让这两种情况与“口令错误”花同样多的时间
     */
    private final String dummyPassword;

    public LoginThrottle(UserService userService, IpLoginAttemptService ipLoginAttemptService,
                         CaptchaTokenService captchaTokenService, PasswordEncoder passwordEncoder) {
        this.userService = userService;
        this.ipLoginAttemptService = ipLoginAttemptService;
        this.captchaTokenService = captchaTokenService;
        this.passwordEncoder = passwordEncoder;
        this.dummyPassword = passwordEncoder.encode(Secures.randomAlphanumeric(32));
    }

    /**
     * 核对之前按 IP 把关：同一 IP 的失败次数达到“IP 最大尝试次数”时拒绝，达到“IP 验证码次数”时须先通过人机验证
     *
     * @return 拒绝的原因（{@link LoginLog#STATUS_IP_EXCESSIVE_ATTEMPTS}、{@link LoginLog#STATUS_CAPTCHA_WRONG}）；
     * 放行时为 {@code null}
     */
    @Nullable
    public Short rejectByIp(String ip, @Nullable String captchaToken, @Nullable String captcha,
                            Config.Security security) {
        if (ipLoginAttemptService.isExcessive(ip, security.getIpMaxAttempts())) {
            return LoginLog.STATUS_IP_EXCESSIVE_ATTEMPTS;
        }
        // 人机验证只接受可见的题：这里是在挡自动化的口令猜测
        if (ipLoginAttemptService.isExcessive(ip, security.getIpCaptchaAttempts())
                && !captchaTokenService.validateCaptcha(captchaToken, captcha)) {
            return LoginLog.STATUS_CAPTCHA_WRONG;
        }
        return null;
    }

    /**
     * 核对口令
     *
     * @param user        用户。用户名不存在时为 {@code null}：照样核对一次，结论是 {@link Verdict#WRONG}
     * @param rawPassword 明文口令
     */
    public Verdict verifyPassword(@Nullable User user, String rawPassword, String ip, Config.Security security) {
        if (user == null) {
            passwordEncoder.matches(rawPassword, dummyPassword);
            ipLoginAttemptService.failure(ip, null);
            return Verdict.WRONG;
        }
        boolean reserved = reserve(user, security);
        // 没有本地口令的账号（第三方注册、新建时未设口令）同样核对一次，必然不对
        String stored = user.isHasPassword() ? user.getPassword() : dummyPassword;
        boolean matched = passwordEncoder.matches(rawPassword, stored) && user.isHasPassword();
        return conclude(user, reserved, matched, ip, security);
    }

    /**
     * 核对登录验证码等口令以外的凭据：与口令错误一样计入 IP 和账号的失败次数，否则拿到口令的人可以不受锁定约束地反复猜验证码。
     * 账号处于锁定期时不执行 {@code check}：验证码自己的尝试次数不被白白消耗
     *
     * @param check 核对的动作，返回是否通过
     */
    public Verdict verifyCode(User user, BooleanSupplier check, String ip, Config.Security security) {
        boolean reserved = reserve(user, security);
        boolean matched = reserved && check.getAsBoolean();
        return conclude(user, reserved, matched, ip, security);
    }

    /**
     * 开了账号失败锁定的，占用一次尝试。没开的不占用，直接放行（失败了再记）
     *
     * @return 是否可以核对。{@code false}：账号处于锁定期
     */
    private boolean reserve(User user, Config.Security security) {
        int maxAttempts = security.getUserMaxAttempts();
        return maxAttempts <= 0 || userService.reserveAttempt(user.getId(), maxAttempts, security.getUserLockMinutes());
    }

    private Verdict conclude(User user, boolean reserved, boolean matched, String ip, Config.Security security) {
        if (!reserved) {
            return Verdict.LOCKED;
        }
        boolean lockEnabled = security.getUserMaxAttempts() > 0;
        if (matched) {
            if (lockEnabled) {
                userService.releaseAttempt(user.getId());
            }
            return Verdict.PASSED;
        }
        if (!lockEnabled) {
            // 没开锁定：占用时没有记，这里记一次失败（不带上限）
            userService.reserveAttempt(user.getId(), 0, security.getUserLockMinutes());
        }
        ipLoginAttemptService.failure(ip, user.getId());
        return Verdict.WRONG;
    }

    /**
     * 账号是否处于失败次数的锁定期。只读，按用户对象读出时的值判断：用于不核对任何东西的步骤（发送登录验证码）和提前给出提示
     */
    public boolean isLocked(User user, Config.Security security) {
        return user.isExcessiveAttempts(security.getUserMaxAttempts(), security.getUserLockMinutes());
    }

    /**
     * 登录完成：这个账号在这个 IP 上的失败次数从 IP 的总数里减去，账号的失败次数清零，记下最后登录时间和 IP。
     * 必须在<b>全部</b>鉴别步骤通过之后调用：双因子登录的第一步（口令已通过、等待第二因子）不能清零，
     * 否则拿到口令的人可以在两次验证码猜测之间重置锁定计数
     */
    public void succeed(User user, String ip) {
        ipLoginAttemptService.success(ip, user.getId());
        userService.loginSuccess(user.getId(), ip);
    }
}
