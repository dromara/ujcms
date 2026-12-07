package com.ujcms.cms.core.web.api;

import com.fasterxml.jackson.annotation.JsonInclude;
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
import com.ujcms.cms.core.security.LoginTokens.ConsoleCredential;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.support.UrlConstants;
import com.ujcms.cms.core.web.api.JwtAuthController.MfaSendParams;
import com.ujcms.cms.core.web.api.JwtAuthController.MfaVerifyParams;
import com.ujcms.common.security.Secures;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Responses.Body;
import com.ujcms.common.web.Servlets;
import com.ujcms.common.web.exception.Http401Exception;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制台的登录接口（docs/spec/login-session/plan.md D2）。
 * <p>
 * 登录成功后登录凭据写在 HttpOnly 的会话 Cookie 里（{@link ConsoleCookie}），响应体里没有凭据：页面里的脚本从头到尾拿不到它。
 * 只有有后台角色的账号能在这里登录。这一组接口要求请求头 {@value ConsoleCookie#HEADER} 和 JSON 请求体
 * （{@code LoginSessionAuthenticationFilter}），并受管理终端 IP 白名单和访问时段的限制。
 * <p>
 * 这是控制台内部使用的接口，不出现在公开的接口文档里。脚本要调用后台接口的，也在这里登录并保留返回的 Cookie。
 *
 * @author PONY
 */
@Hidden
@RestController
@RequestMapping(UrlConstants.API + "/auth/console")
public class ConsoleAuthController {
    private final Props props;
    private final ConfigService configService;
    private final LoginService loginService;
    private final LoginSessionService loginSessionService;
    private final ConsoleCookie consoleCookie;
    private final PasswordService passwordService;
    private final LoginLogService loginLogService;
    private final LoginThrottle loginThrottle;

    public ConsoleAuthController(Props props, ConfigService configService, LoginService loginService,
                                 LoginSessionService loginSessionService, ConsoleCookie consoleCookie,
                                 PasswordService passwordService, LoginLogService loginLogService,
                                 LoginThrottle loginThrottle) {
        this.props = props;
        this.configService = configService;
        this.loginService = loginService;
        this.loginSessionService = loginSessionService;
        this.consoleCookie = consoleCookie;
        this.passwordService = passwordService;
        this.loginLogService = loginLogService;
        this.loginThrottle = loginThrottle;
    }

    /**
     * 登录。成败看响应对象的 {@code status}，与应用的登录接口相同：0 成功，-1 失败，1010 / 1011 须先修改密码
     * （{@code result} 为 {@code {changeToken}}），1020 还要双因子验证（{@code result} 为
     * {@code {mfaToken, method, maskedMobile, setupRequired}}：短信验证码或动态口令）。
     */
    @PostMapping("/login")
    public ResponseEntity<Body> login(@RequestBody @Valid LoginParams params, HttpServletRequest request,
                                      HttpServletResponse response) {
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        LoginOutcome outcome = loginService.authenticate(new LoginService.Attempt(params.username, params.password,
                params.captchaToken, params.captcha, true, ip), LoginService.Policy.CONSOLE);
        return deliver(outcome, ip, request, response);
    }

    @PostMapping("/mfa/send")
    public ResponseEntity<Body> mfaSend(@RequestBody @Valid MfaSendParams params, HttpServletRequest request) {
        return loginService.sendSecondFactor(params.mfaToken, LoginService.CARRIER_CONSOLE, request);
    }

    /**
     * 开始登记动态口令。登录答复 1020 且 {@code setupRequired} 为真时调用：返回密钥和扫码地址，
     * 用户用验证器 App 扫码后，把 App 上的口令提交给 {@code /mfa/verify}，输对即登记完成并登录
     */
    @PostMapping("/totp/setup")
    public ResponseEntity<Body> totpSetup(@RequestBody @Valid MfaSendParams params, HttpServletRequest request) {
        return loginService.setupTotp(params.mfaToken, request);
    }

    @PostMapping("/mfa/verify")
    public ResponseEntity<Body> mfaVerify(@RequestBody @Valid MfaVerifyParams params, HttpServletRequest request,
                                          HttpServletResponse response) {
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        LoginOutcome outcome = loginService.verifySecondFactor(params.mfaToken, LoginService.CARRIER_CONSOLE,
                params.shortMessageId, params.code, ip);
        return deliver(outcome, ip, request, response);
    }

    /**
     * 登录成功时开一个控制台会话并写入 Cookie；其它结果原样答复。
     * <p>
     * 每次登录都是新的会话、新的凭据。请求带着的旧会话随之结束：重新登录框里再次登录、换一个账号登录，
     * 都不留下一个还能用的旧会话。
     */
    private ResponseEntity<Body> deliver(LoginOutcome outcome, String ip, HttpServletRequest request,
                                         HttpServletResponse response) {
        if (!(outcome instanceof LoginOutcome.Success success)) {
            return LoginService.respond(outcome, request);
        }
        endPresented(request);
        LoginSessionService.Opened opened = loginSessionService.openConsole(success.user(), success.method(), ip,
                request.getHeader(HttpHeaders.USER_AGENT));
        consoleCookie.write(request, response, LoginTokens.consoleValue(opened.session().getId(), opened.secret()));
        return Responses.ok(new LoginResult(success.remainingDays()));
    }

    /**
     * 退出登录：结束这个会话，清除 Cookie，记一条退出日志。同一个账号在别处的登录不受影响。
     */
    @PostMapping("/logout")
    public ResponseEntity<Body> logout(HttpServletRequest request, HttpServletResponse response) {
        LoginSession session = endPresented(request);
        if (session != null) {
            loginLogService.logout(session.getUserId(), Servlets.getRemoteAddr(request, props.getIpProxyDepth()));
        }
        consoleCookie.clear(request, response);
        return Responses.ok();
    }

    /**
     * 结束请求的 Cookie 所指的会话
     *
     * @return 由这一次调用结束的会话；没有 Cookie、凭据不对或会话早已结束时返回 {@code null}
     */
    @Nullable
    private LoginSession endPresented(HttpServletRequest request) {
        ConsoleCredential credential = LoginTokens.parseConsole(consoleCookie.read(request));
        if (credential == null) {
            return null;
        }
        LoginSession session = loginSessionService.select(credential.sessionId());
        if (session == null || !LoginTokens.matches(credential, session)
                || !loginSessionService.end(session.getId(), LoginSession.END_LOGOUT)) {
            return null;
        }
        return session;
    }

    /**
     * 再次验证口令（D9）。敏感操作被 {@code RecentLoginRequiredException} 挡回时，控制台弹出口令框，
     * 在这里验证通过后重试原来的请求。与登录共用 IP 和账号的失败次数：口令输错同样计数，达到次数后要人机验证或被锁定。
     */
    @PostMapping("/confirm")
    public ResponseEntity<Body> confirm(@RequestBody @Valid ConfirmParams params, HttpServletRequest request) {
        LoginSession session = LoginSessions.consoleSession(request);
        User user = LoginSessions.user(request);
        if (session == null || user == null || user.isDisabled()) {
            throw new Http401Exception();
        }
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        Config.Security security = configService.getUnique().getSecurity();
        ResponseEntity<Body> rejected = passwordService.rejectByIp(user.getId(), user.getUsername(),
                params.captchaToken, params.captcha, ip, security, request);
        if (rejected != null) {
            return rejected;
        }
        if (user.isExcessiveAttempts(security.getUserMaxAttempts(), security.getUserLockMinutes())) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip,
                    LoginLog.STATUS_USER_EXCESSIVE_ATTEMPTS);
            return Responses.failure(request, "error.userExcessiveAttempts");
        }
        // 没有本地口令的账号（单点登录建立的）在这里验证不了：用外部登录重新登录一次，新会话即在窗口之内
        if (!user.isHasPassword()) {
            return Responses.failure(request, "error.noLocalPassword");
        }
        String rawPassword = Secures.sm2Decrypt(params.password, props.getClientSm2PrivateKey());
        LoginThrottle.Verdict verdict = loginThrottle.verifyPassword(user, rawPassword, ip, security);
        if (verdict == LoginThrottle.Verdict.LOCKED) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip,
                    LoginLog.STATUS_USER_EXCESSIVE_ATTEMPTS);
            return Responses.failure(request, "error.userExcessiveAttempts");
        }
        if (verdict == LoginThrottle.Verdict.WRONG) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip, LoginLog.STATUS_PASSWORD_WRONG);
            return Responses.failure(request, "error.passwordWrong");
        }
        loginSessionService.confirm(session);
        return Responses.ok();
    }

    public static class LoginParams {
        @NotNull
        public String username;
        /**
         * SM2 加密后的密码（Base64）
         */
        @NotNull
        public String password;
        @Nullable
        public String captchaToken;
        @Nullable
        public String captcha;
    }

    public static class ConfirmParams {
        /**
         * SM2 加密后的密码（Base64）
         */
        @NotBlank
        public String password;
        @Nullable
        public String captchaToken;
        @Nullable
        public String captcha;
    }

    /**
     * 登录成功的响应。没有登录凭据：它在 Cookie 里
     *
     * @param remainingDays 密码剩余有效天数（即将过期时下发）
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LoginResult(@Nullable Integer remainingDays) {
    }
}
