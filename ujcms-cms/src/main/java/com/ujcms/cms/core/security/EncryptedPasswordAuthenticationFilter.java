package com.ujcms.cms.core.security;

import com.ujcms.cms.core.component.LoginOutcome;
import com.ujcms.cms.core.component.LoginService;
import com.ujcms.cms.core.domain.LoginLog;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.security.CaptchaIncorrectException;
import com.ujcms.common.security.IpExcessiveAttemptsException;
import com.ujcms.common.web.Servlets;
import com.ujcms.common.web.exception.Http400Exception;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.io.IOException;

/**
 * 前台表单登录（默认主题 {@code POST /login}）。
 * <p>
 * 鉴别步骤与登录接口是同一套（{@link LoginService}，docs/spec/login-session/plan.md D7），执行的规则也相同
 * （{@link LoginService.Policy#SITE}）：IP 与账号的失败次数累计、IP 超限拒绝、账号暂时锁定、失败到一定次数要求人机验证、
 * 首次登录强制改密、口令有效期、后台账号的第二因子，成功和失败都记入登录日志。
 * <p>
 * 口令通过之后还差一步的，凭据留在会话里（{@link PendingLogin}），转到那一步的页面：
 * <ul>
 *   <li>要第二因子：{@code /login/verify}。页面提交验证码到 {@code POST /login/verify}，仍由本过滤器处理，
 *       通过后与一步登录成功完全一样——换会话编号、记住我、跳回原来要去的页面。</li>
 *   <li>须先改密：{@code /login/password}。改完回到登录页用新口令登录。</li>
 * </ul>
 * 登录成功后建立的是服务器会话。会话里记下账号此刻的登录代次，口令改过之后这个会话随即失效（{@link SiteSessionGuard}）。
 *
 * @author PONY
 */
public class EncryptedPasswordAuthenticationFilter extends UsernamePasswordAuthenticationFilter {
    /** 登录页，也是提交口令的地址。 */
    public static final String LOGIN_URL = "/login";
    /** 第二因子验证页，也是提交验证码的地址。 */
    public static final String VERIFY_URL = "/login/verify";
    /** 修改口令页。 */
    public static final String PASSWORD_URL = "/login/password";
    /** 出了错回登录页的地址：没有更新过的主题只认得这个参数，显示“用户名或密码错误”；新的模板显示会话里留下的确切原因。 */
    private static final String LOGIN_ERROR_URL = LOGIN_URL + "?error";
    /** “记住我”的表单参数名（Spring Security 的默认值）。 */
    private static final String REMEMBER_ME_PARAMETER = "remember-me";
    /** 与登录配置里的匹配规则相同（{@link EncryptedPasswordLoginConfigurer}）：按解码后的路径判断。 */
    private static final RequestMatcher VERIFY_MATCHER =
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, VERIFY_URL);

    private final Props props;
    private final LoginService loginService;

    public EncryptedPasswordAuthenticationFilter(Props props, LoginService loginService) {
        this.props = props;
        this.loginService = loginService;
    }

    @Override
    public Authentication attemptAuthentication(HttpServletRequest request, HttpServletResponse response)
            throws AuthenticationException {
        if (!"POST".equals(request.getMethod())) {
            throw new AuthenticationServiceException("Authentication method not supported: " + request.getMethod());
        }
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        LoginOutcome outcome = isVerifyStep(request) ? verify(request, ip) : password(request, ip);
        if (outcome instanceof LoginOutcome.Success success) {
            User user = success.user();
            // 主体是用户对象，与“记住我”自动登录得到的相同；凭据不留在认证对象里
            UsernamePasswordAuthenticationToken result =
                    UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities());
            setDetails(request, result);
            return result;
        }
        if (outcome instanceof LoginOutcome.ChangeRequired change) {
            PendingLogin.set(request, PendingLogin.password(change.changeToken(), change.status()));
            throw new LoginStepException(change.message(), PASSWORD_URL, false);
        }
        if (outcome instanceof LoginOutcome.SecondFactor factor) {
            PendingLogin.set(request, PendingLogin.verify(factor.mfaToken(), factor.method(), factor.maskedMobile(),
                    isRememberMe(request)));
            throw new LoginStepException("error.secondFactorRequired", VERIFY_URL, false);
        }
        throw toException((LoginOutcome.Failure) outcome);
    }

    /**
     * 第一步：用户名和口令
     */
    private LoginOutcome password(HttpServletRequest request, String ip) {
        // 重新提交口令即重新开始：上一次走到一半的登录作废
        PendingLogin.clear(request);
        String username = StringUtils.trimToEmpty(obtainUsername(request));
        try {
            return loginService.authenticate(new LoginService.Attempt(username,
                    request.getParameter(getPasswordParameter()), request.getParameter(FORM_CAPTCHA_TOKEN_KEY),
                    request.getParameter(FORM_CAPTCHA_KEY), true, ip), LoginService.Policy.SITE);
        } catch (Http400Exception e) {
            // 密文解不开（登录页开着的时候程序重启、换了密钥）：回登录页，不是错误页。过滤器里抛出的不是鉴别异常的话，
            // 走的是容器的错误页
            throw new BadCredentialsException(e.getMessage(), e);
        }
    }

    /**
     * 第二步：第二因子。挑战令牌在会话里，表单只提交验证码
     */
    private LoginOutcome verify(HttpServletRequest request, String ip) {
        PendingLogin pending = PendingLogin.get(request, PendingLogin.STEP_VERIFY);
        if (pending == null) {
            // 会话过期了，或者直接提交到这个地址
            throw new LoginStepException("error.secondFactorExpired", LOGIN_ERROR_URL, true);
        }
        LoginOutcome outcome = loginService.verifySecondFactor(pending.token(), LoginService.CARRIER_SITE,
                pending.shortMessageId(), StringUtils.trimToEmpty(request.getParameter(FORM_CODE_KEY)), ip);
        if (outcome instanceof LoginOutcome.Failure failure) {
            if (failure.status() == LoginService.STATUS_SECOND_FACTOR_EXPIRED) {
                PendingLogin.clear(request);
                throw new LoginStepException(failure.message(), LOGIN_ERROR_URL, true);
            }
            // 验证码不对、账号被暂时锁定：留在验证页，把原因显示出来
            throw new LoginStepException(failure.message(), VERIFY_URL, true);
        }
        return outcome;
    }

    private static boolean isVerifyStep(HttpServletRequest request) {
        return VERIFY_MATCHER.matches(request);
    }

    private static boolean isRememberMe(HttpServletRequest request) {
        String value = request.getParameter(REMEMBER_ME_PARAMETER);
        return value != null && (value.equalsIgnoreCase("true") || value.equalsIgnoreCase("on")
                || value.equalsIgnoreCase("yes") || value.equals("1"));
    }

    /**
     * 登录页只显示一句“用户名或密码错误”；异常的类型留给主题和二次开发区分原因
     */
    private static AuthenticationException toException(LoginOutcome.Failure failure) {
        return switch (failure.reason()) {
            case LoginLog.STATUS_IP_EXCESSIVE_ATTEMPTS -> new IpExcessiveAttemptsException(failure.message());
            case LoginLog.STATUS_CAPTCHA_WRONG -> new CaptchaIncorrectException(failure.message());
            case LoginLog.STATUS_USER_EXCESSIVE_ATTEMPTS -> new LockedException(failure.message());
            case LoginLog.STATUS_USER_INACTIVATED, LoginLog.STATUS_USER_LOCKED, LoginLog.STATUS_USER_CANCELLED,
                 LoginLog.STATUS_USER_DISABLED -> new DisabledException(failure.message());
            // 口令对了，但这个入口完成不了登录：没有登记手机号码或动态口令。照实说明，登录页显示这句话
            case LoginLog.STATUS_MOBILE_MISSING, LoginLog.STATUS_TOTP_MISSING ->
                    new LoginStepException(failure.message(), LOGIN_ERROR_URL, true);
            default -> new BadCredentialsException(failure.message());
        };
    }

    @Override
    protected void successfulAuthentication(HttpServletRequest request, HttpServletResponse response,
                                            FilterChain chain, Authentication authResult)
            throws IOException, ServletException {
        PendingLogin pending = PendingLogin.get(request, PendingLogin.STEP_VERIFY);
        PendingLogin.clear(request);
        // 此时会话已经建立并换过编号（防会话固定）。先记登录代次，再保存登录状态、跳转
        if (authResult.getPrincipal() instanceof User user) {
            request.getSession(true);
            SiteSessionGuard.bind(request, user);
        }
        // “记住我”是在口令那一步勾选的，第二因子的表单里没有：按当时的选择处理
        HttpServletRequest effective = pending != null && pending.rememberMe() ? new RememberMeRequest(request) : request;
        super.successfulAuthentication(effective, response, chain, authResult);
    }

    /**
     * 让“记住我”的参数读起来是勾选的
     */
    private static final class RememberMeRequest extends HttpServletRequestWrapper {
        RememberMeRequest(HttpServletRequest request) {
            super(request);
        }

        @Override
        @Nullable
        public String getParameter(String name) {
            return REMEMBER_ME_PARAMETER.equals(name) ? "on" : super.getParameter(name);
        }
    }

    public static final String FORM_CAPTCHA_KEY = "captcha";
    public static final String FORM_CAPTCHA_TOKEN_KEY = "captchaToken";
    /** 第二因子验证页提交的验证码。 */
    public static final String FORM_CODE_KEY = "code";
}
