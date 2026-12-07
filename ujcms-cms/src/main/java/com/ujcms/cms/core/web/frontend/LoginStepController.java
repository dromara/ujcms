package com.ujcms.cms.core.web.frontend;

import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.security.EncryptedPasswordAuthenticationFilter;
import com.ujcms.cms.core.security.PendingLogin;
import com.ujcms.cms.core.security.SiteLoginFailureHandler;
import com.ujcms.cms.core.security.SiteLoginSteps;
import com.ujcms.cms.core.web.support.FrontendController;
import com.ujcms.common.web.Responses.Body;
import com.ujcms.common.web.Servlets;
import freemarker.template.Configuration;
import freemarker.template.TemplateNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * 前台登录页口令之后的两步：第二因子验证、须先修改密码（docs/spec/login-session/plan.md D7）。
 * <p>
 * 口令在 {@code POST /login} 核对通过后，登录过滤器把访客转到这里的页面（{@link EncryptedPasswordAuthenticationFilter}）。
 * 页面用主题的模板 {@code mem_login_verify}、{@code mem_login_password}；主题没有这两个模板时用系统内置的页面——
 * 升级程序不会改动已经安装的主题，开启了强制改密、密码有效期或双因子验证的站点，不能因为主题还没有更新就登录不了。
 * <p>
 * 这是不带站点子目录的全局流程：登录表单提交到 {@code /login}，过滤器转来的地址同样不带子目录。
 *
 * @author PONY
 */
@FrontendController(value = "frontendLoginStepController", subDir = false)
public class LoginStepController {
    /** 主题模板：第二因子验证页。 */
    static final String VERIFY_TEMPLATE = "mem_login_verify";
    /** 主题模板：修改密码页。 */
    static final String PASSWORD_TEMPLATE = "mem_login_password";
    /** 内置页面的模板路径前缀（类路径 {@code builtin-templates/_builtin/}）。 */
    static final String BUILTIN_PREFIX = "/_builtin/";
    /** 模板里读取这一步信息的变量名。 */
    static final String MODEL_NAME = "loginStep";
    private static final String REDIRECT_LOGIN = "redirect:" + EncryptedPasswordAuthenticationFilter.LOGIN_URL;

    private final SiteLoginSteps steps;
    private final Configuration configuration;
    private final String suffix;

    public LoginStepController(SiteLoginSteps steps, Configuration configuration,
                               @Value("${spring.freemarker.suffix:.html}") String suffix) {
        this.steps = steps;
        this.configuration = configuration;
        this.suffix = suffix;
    }

    /**
     * 第二因子验证页。模板变量 {@code loginStep}：{@code method}（{@code sms} 短信验证码、{@code totp} 动态口令）、
     * {@code maskedMobile}（脱敏的手机号码，只有短信验证码有）、{@code message}（上一次提交的错误提示，没有时不存在）
     */
    @GetMapping(EncryptedPasswordAuthenticationFilter.VERIFY_URL)
    public String verify(Site site, HttpServletRequest request, Map<String, Object> modelMap) {
        PendingLogin pending = PendingLogin.get(request, PendingLogin.STEP_VERIFY);
        if (pending == null) {
            return REDIRECT_LOGIN;
        }
        Map<String, Object> step = new HashMap<>(8);
        step.put("method", pending.getMethod());
        if (pending.getMaskedMobile() != null) {
            step.put("maskedMobile", pending.getMaskedMobile());
        }
        putMessage(step, SiteLoginFailureHandler.takeMessage(request), request);
        modelMap.put(MODEL_NAME, step);
        return view(site, VERIFY_TEMPLATE, "login_verify");
    }

    /**
     * 修改密码页。模板变量 {@code loginStep}：{@code status}（1010 首次登录或密码被重置过，1011 密码已过期）、
     * {@code message}（为什么要修改）
     */
    @GetMapping(EncryptedPasswordAuthenticationFilter.PASSWORD_URL)
    public String password(Site site, HttpServletRequest request, Map<String, Object> modelMap) {
        PendingLogin pending = PendingLogin.get(request, PendingLogin.STEP_PASSWORD);
        if (pending == null) {
            return REDIRECT_LOGIN;
        }
        Map<String, Object> step = new HashMap<>(8);
        step.put("status", pending.getStatus());
        putMessage(step, pending.getStatus() == 1011 ? "error.passwordExpired" : "error.passwordChangeRequired",
                request);
        modelMap.put(MODEL_NAME, step);
        return view(site, PASSWORD_TEMPLATE, "login_password");
    }

    /**
     * 发送登录验证码（短信验证码这种方式）。答复 {@code {status, message, result}}：{@code status} 为 0 时 {@code result}
     * 里有脱敏的号码 {@code maskedMobile}、距下次可以重发的秒数 {@code cooldownSeconds}、验证码位数 {@code codeLength}；
     * 1021 表示这一次登录已经超时，要回登录页重新登录；其它值是没有发出，{@code message} 为原因，这一次登录仍然有效
     * （验证方式是动态口令时就是这样：没有验证码可发，照常提交验证器 App 上的口令）
     */
    @PostMapping(EncryptedPasswordAuthenticationFilter.VERIFY_URL + "/send")
    public ResponseEntity<Body> send(HttpServletRequest request) {
        return steps.sendCode(request);
    }

    /**
     * 提交新密码（SM2 加密）。成功后回登录页用新密码登录
     */
    @PostMapping(EncryptedPasswordAuthenticationFilter.PASSWORD_URL)
    public ResponseEntity<Body> changePassword(@RequestBody @Valid ChangeParams params, HttpServletRequest request) {
        return steps.changePassword(request, params.newPassword);
    }

    public static class ChangeParams {
        /**
         * SM2 加密后的新密码（Base64）
         */
        @NotBlank
        public String newPassword;
    }

    private static void putMessage(Map<String, Object> step, @Nullable String code, HttpServletRequest request) {
        if (code != null) {
            step.put("message", Servlets.getMessage(request, code));
        }
    }

    /**
     * 主题有这个模板就用主题的，没有就用内置的页面。模板存在但写错了的，照常交给主题渲染：错误按模板错误的方式显示出来，
     * 而不是悄悄换成内置页面
     */
    private String view(Site site, String template, String builtin) {
        String themed = site.assembleTemplate(template);
        try {
            configuration.getTemplate(themed + suffix);
            return themed;
        } catch (TemplateNotFoundException e) {
            return BUILTIN_PREFIX + builtin;
        } catch (IOException e) {
            return themed;
        }
    }
}
