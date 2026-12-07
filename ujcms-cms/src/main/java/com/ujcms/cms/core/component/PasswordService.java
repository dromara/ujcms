package com.ujcms.cms.core.component;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.LoginLog;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.security.Secures;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.exception.Http400Exception;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.ResponseEntity;
import org.jspecify.annotations.Nullable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.regex.Pattern;

/**
 * 密码 Service
 *
 * @author PONY
 */
@Component
public class PasswordService {
    private final LoginLogService loginLogService;
    private final UserService userService;
    private final PasswordEncoder passwordEncoder;
    private final LoginThrottle loginThrottle;
    private final Props props;

    public PasswordService(LoginLogService loginLogService, UserService userService,
                           PasswordEncoder passwordEncoder, LoginThrottle loginThrottle, Props props) {
        this.loginLogService = loginLogService;
        this.userService = userService;
        this.passwordEncoder = passwordEncoder;
        this.loginThrottle = loginThrottle;
        this.props = props;
    }

    /**
     * 凭原密码改密之前按 IP 把关，规则与登录相同：同一 IP 的失败次数达到“IP 最大尝试次数”时拒绝，达到“IP 验证码次数”时
     * 须先通过人机验证。改密接口与登录接口一样是在核对口令，没有这一步，就可以绕开登录的限制，在这里不受约束地猜测原密码
     * （匿名可以调用，猜中即改掉密码）。在查找用户之前调用：用户名是否存在同样不能不受约束地试探。
     *
     * @param userId   已知是哪个用户时传入（控制台个人设置），记入登录日志
     * @param username 请求里的用户名，记入登录日志
     * @return 拒绝时的响应；放行时为 {@code null}
     */
    @Nullable
    public ResponseEntity<Responses.Body> rejectByIp(
            @Nullable Long userId, String username, @Nullable String captchaToken, @Nullable String captcha,
            String ip, Config.Security security, HttpServletRequest request) {
        Short rejected = loginThrottle.rejectByIp(ip, captchaToken, captcha, security);
        if (rejected == null) {
            return null;
        }
        loginLogService.updatePasswordFailure(userId, username, ip, rejected);
        return Responses.failure(request, rejected == LoginLog.STATUS_IP_EXCESSIVE_ATTEMPTS
                ? "error.ipExcessiveAttempts" : "error.captchaIncorrect");
    }

    /**
     * 用户自助修改密码（前台、控制台个人设置、首次登录强制改密）。
     * <p>
     * 不填原密码只适用于<b>已登录的本人</b>给没有本地密码的账号（如第三方登录注册的会员）设置第一个密码。
     * 匿名请求、或替他人改密，一律要求原密码：否则只要知道用户名，就能给没有密码的账号设置密码并登录。
     * <p>
     * 调用之前先经 {@link #rejectByIp} 按 IP 把关；原密码不对时与登录失败一样，计入 IP 和账号的失败次数。
     */
    public ResponseEntity<Responses.Body> updatePassword(
            User user, @Nullable String encryptedPassword, String newEncryptedPassword,
            String ip, Config.Security security, HttpServletRequest request) {
        // 用户登录是否超过尝试次数
        if (loginThrottle.isLocked(user, security)) {
            return locked(user, ip, request);
        }
        String rawPassword = StringUtils.isNotBlank(encryptedPassword) ?
                Secures.sm2Decrypt(encryptedPassword, props.getClientSm2PrivateKey()) : null;
        if (rawPassword == null) {
            // 有密码的账号、没有密码但不是本人登录：答复相同，不暴露账号有没有密码
            if (user.isHasPassword() || !isSignedInOwner(user)) {
                return Responses.failure("password cannot be null");
            }
        } else {
            // 核对原密码。与登录共用 IP 和账号的失败次数：达到次数后登录、改密都要人机验证或被拒绝
            LoginThrottle.Verdict verdict = loginThrottle.verifyPassword(user, rawPassword, ip, security);
            if (verdict == LoginThrottle.Verdict.LOCKED) {
                return locked(user, ip, request);
            }
            if (verdict == LoginThrottle.Verdict.WRONG) {
                loginLogService.updatePasswordFailure(user.getId(), user.getUsername(), ip,
                        LoginLog.STATUS_PASSWORD_WRONG);
                return wrongPassword(user, security, request);
            }
        }
        return applyNewPassword(user, newEncryptedPassword, ip, security, request);
    }

    private ResponseEntity<Responses.Body> locked(User user, String ip, HttpServletRequest request) {
        loginLogService.updatePasswordFailure(user.getId(), user.getUsername(), ip,
                LoginLog.STATUS_USER_EXCESSIVE_ATTEMPTS);
        return Responses.failure(request, "error.userExcessiveAttempts");
    }

    /**
     * 口令不对的答复。开启了账号失败锁定时提示还可以尝试几次：次数直接读库，内存里的用户对象是这次失败之前读出的
     */
    public ResponseEntity<Responses.Body> wrongPassword(User user, Config.Security security,
                                                        HttpServletRequest request) {
        int maxAttempts = security.getUserMaxAttempts();
        if (maxAttempts > 0) {
            return Responses.failure(request, "error.passwordIncorrectAndWarning",
                    Math.max(0, maxAttempts - userService.errorCount(user.getId())));
        }
        return Responses.failure(request, "error.passwordIncorrect");
    }

    /**
     * 凭修改口令凭据改密（docs/spec/login-session/plan.md D7）：登录时口令核对通过、但要先修改口令的，
     * 登录接口给出一枚凭据，客户端凭它提交新口令，不再要原口令。凭据的校验在调用方（{@code ChangeTokenService}）。
     */
    public ResponseEntity<Responses.Body> changeWithToken(
            User user, String newEncryptedPassword, String ip, Config.Security security, HttpServletRequest request) {
        return applyNewPassword(user, newEncryptedPassword, ip, security, request);
    }

    /**
     * 按安全设置检查新口令并保存。原口令（或修改口令凭据）已由调用方核对
     */
    private ResponseEntity<Responses.Body> applyNewPassword(
            User user, String newEncryptedPassword, String ip, Config.Security security, HttpServletRequest request) {
        // 是否达到最小使用天数。须先改密才能登录的账号（首次登录强制改密、管理员重置后、密码已过期）不受此限，
        // 否则既不能改密，也不能登录；给没有密码的账号设置第一个密码也不受此限，没有密码可言“使用天数”
        boolean exempt = !user.isHasPassword() || Boolean.TRUE.equals(user.getPwdMustChange())
                || user.isPasswordExpired(security.getPasswordMaxDays());
        if (!exempt && user.getPasswordDays() < security.getPasswordMinDays()) {
            return Responses.failure(request, "error.passwordNotReachedMinDays");
        }
        // 前台密码已通过SM2加密，此处进行解密
        String newPassword = Secures.sm2Decrypt(newEncryptedPassword, props.getClientSm2PrivateKey());
        PolicyViolation violation = checkPolicy(newPassword, security);
        if (violation != null) {
            return Responses.failure(request, violation.code(), violation.args());
        }
        PolicyViolation reuse = checkReuse(user, newPassword, security);
        if (reuse != null) {
            return Responses.failure(request, reuse.code(), reuse.args());
        }
        userService.updatePassword(user, user.getExt(), newPassword);
        loginLogService.updatePasswordSuccess(user.getId(), user.getUsername(), ip);
        return Responses.ok();
    }

    /**
     * 新口令是否与当前口令、或最近用过的口令相同（安全设置的“历史密码”个数）。自助改密和凭验证码重置密码都要过这一条：
     * 只在改密时检查的话，想继续用旧口令的人走一遍“找回密码”就绕过去了
     *
     * @param newPassword 明文新口令
     * @return 相同时返回原因，否则 {@code null}
     */
    @Nullable
    public PolicyViolation checkReuse(User user, String newPassword, Config.Security security) {
        // 当前密码不在历史密码中，须单独比较
        if (user.isHasPassword() && passwordEncoder.matches(newPassword, user.getPassword())) {
            return new PolicyViolation("error.passwordSameAsCurrent");
        }
        for (String historyPassword : user.getHistoryPasswordList(security.getPasswordMaxHistory())) {
            if (passwordEncoder.matches(newPassword, historyPassword)) {
                return new PolicyViolation("error.passwordMatchesHistory");
            }
        }
        return null;
    }

    private static boolean isSignedInOwner(User user) {
        return user.getUsername().equals(Contexts.findCurrentUsername());
    }

    /**
     * 口令违反安全设置时的消息代码与参数
     */
    public record PolicyViolation(String code, Object... args) {
        public Http400Exception toException() {
            return new Http400Exception(code, Arrays.stream(args).map(String::valueOf).toArray(String[]::new));
        }
    }

    /**
     * 按安全设置检查口令的长度与强度。所有设置口令的路径（注册、自助改密、验证码重置密码、管理员重置密码、
     * 安装向导、批量录入与导入）都经此校验；控制台与主题页面上的校验只是提示，接口客户端可以绕过。
     *
     * @param password 明文口令
     * @return 不符合时返回原因，符合时返回 {@code null}
     */
    @Nullable
    public static PolicyViolation checkPolicy(String password, Config.Security security) {
        int minLength = security.getPasswordMinLength();
        int maxLength = security.getPasswordMaxLength();
        if (password.length() < minLength || password.length() > maxLength) {
            return new PolicyViolation("error.passwordLength", minLength, maxLength);
        }
        if (!Pattern.matches(security.getPasswordPattern(), password)) {
            return new PolicyViolation("error.passwordStrength." + security.getPasswordStrength());
        }
        return null;
    }

    /**
     * 同 {@link #checkPolicy(String, Config.Security)}，不符合时抛出 400 异常
     */
    public static void validatePolicy(String password, Config.Security security) {
        PolicyViolation violation = checkPolicy(password, security);
        if (violation != null) {
            throw violation.toException();
        }
    }
}
