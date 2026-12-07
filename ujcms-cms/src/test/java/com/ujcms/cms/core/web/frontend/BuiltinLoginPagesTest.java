package com.ujcms.cms.core.web.frontend;

import freemarker.cache.ClassTemplateLoader;
import freemarker.template.Configuration;
import freemarker.template.Template;
import org.junit.jupiter.api.Test;
import org.springframework.security.web.csrf.DefaultCsrfToken;

import java.io.StringWriter;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 前台登录后续步骤的内置页面（类路径 {@code builtin-templates/_builtin/}）：主题没有提供
 * {@code mem_login_verify}、{@code mem_login_password} 模板时由 {@link LoginStepController} 改用它们。
 * 它们不在主题目录里，{@code ThemeTemplateParseTest} 走不到：这里按运行时的设置（方括号语法）渲染一遍，
 * 确认语法无误、该有的内容都在、模型里的文字经过转义。
 */
class BuiltinLoginPagesTest {
    private final Configuration configuration = configuration();

    private static Configuration configuration() {
        Configuration cfg = new Configuration(Configuration.VERSION_2_3_31);
        cfg.setTagSyntax(Configuration.SQUARE_BRACKET_TAG_SYNTAX);
        cfg.setTemplateLoader(new ClassTemplateLoader(BuiltinLoginPagesTest.class.getClassLoader(),
                "builtin-templates"));
        cfg.setDefaultEncoding("UTF-8");
        return cfg;
    }

    private String render(String name, Map<String, Object> loginStep) throws Exception {
        Map<String, Object> model = new HashMap<>();
        // 前台页面都有的变量（Frontends#setData）和 Spring Security 放在请求属性里的 CSRF 令牌
        model.put("ctx", "/ujcms");
        model.put("api", "/ujcms/frontend");
        model.put("assets", "/ujcms/themes/1/default/assets");
        model.put("v", "13.2.3");
        model.put("_csrf", new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "csrf-token-value"));
        model.put(LoginStepController.MODEL_NAME, loginStep);
        Template template = configuration.getTemplate(LoginStepController.BUILTIN_PREFIX + name + ".html");
        StringWriter out = new StringWriter();
        template.process(model, out);
        return out.toString();
    }

    @Test
    void theVerifyPageAsksForAnSmsCode() throws Exception {
        String html = render("login_verify", Map.of("method", "sms", "maskedMobile", "138****8000"));

        assertTrue(html.contains("138****8000"));
        assertTrue(html.contains("action=\"/ujcms/login/verify\""));
        assertTrue(html.contains("name=\"_csrf\" value=\"csrf-token-value\""));
        assertTrue(html.contains("/ujcms/login/verify/send"), "短信验证码要有发送的请求");
        assertTrue(html.contains("href=\"/ujcms/login\""), "返回登录页");
        assertFalse(html.contains("role=\"alert\" >"), html);
    }

    @Test
    void theVerifyPageAsksForAnAuthenticatorCode() throws Exception {
        String html = render("login_verify", Map.of("method", "totp", "message", "动态口令不正确 <b>&"));

        assertTrue(html.contains("验证器 App"));
        assertFalse(html.contains("/login/verify/send"), "动态口令没有发送这一步");
        assertTrue(html.contains("动态口令不正确 &lt;b&gt;&amp;"), "模型里的文字要转义");
    }

    @Test
    void thePasswordPageEncryptsWithTheThemeScriptAndPostsJson() throws Exception {
        String html = render("login_password", Map.of("status", 1011, "message", "密码已过期，请先修改密码"));

        assertTrue(html.contains("密码已过期，请先修改密码"));
        assertTrue(html.contains("/ujcms/themes/1/default/assets/vendor/sm-crypto/dist/sm2.js"));
        assertTrue(html.contains("/ujcms/frontend/env/client-public-key"));
        // js_string 把开头的斜线写成 \/（防止与前面的 < 拼成结束标签），是同一个字符串
        assertTrue(html.contains("/ujcms/login/password'"), html);
        assertTrue(html.contains("'X-CSRF-TOKEN': 'csrf-token-value'"));
        assertFalse(html.contains("name=\"newPassword\""), "新密码不作为表单字段明文提交");
    }
}
