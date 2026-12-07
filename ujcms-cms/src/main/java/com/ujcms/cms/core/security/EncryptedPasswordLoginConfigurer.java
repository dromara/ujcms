package com.ujcms.cms.core.security;

import com.ujcms.cms.core.component.LoginService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.security.AbstractLoginConfigurer;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.HttpSecurityBuilder;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * 前台登录页的登录配置。登录过滤器处理两个地址：提交口令的 {@code POST /login}，和提交第二因子的
 * {@code POST /login/verify}——后者同样以“登录成功”收尾，要走同一套会话建立、记住我、跳回原页面的流程。
 *
 * @author PONY
 */
public class EncryptedPasswordLoginConfigurer<H extends HttpSecurityBuilder<H>>
        extends AbstractLoginConfigurer<H, EncryptedPasswordLoginConfigurer<H>, EncryptedPasswordAuthenticationFilter> {
    public EncryptedPasswordLoginConfigurer(Props props, LoginService loginService) {
        super(new EncryptedPasswordAuthenticationFilter(props, loginService), null);
        failureHandler(new SiteLoginFailureHandler());
    }

    @Override
    public EncryptedPasswordLoginConfigurer<H> loginPage(String loginPage) {
        return super.loginPage(loginPage);
    }

    @Override
    protected RequestMatcher createLoginProcessingUrlMatcher(String loginProcessingUrl) {
        PathPatternRequestMatcher.Builder builder = PathPatternRequestMatcher.withDefaults();
        return new OrRequestMatcher(builder.matcher(HttpMethod.POST, loginProcessingUrl),
                builder.matcher(HttpMethod.POST, EncryptedPasswordAuthenticationFilter.VERIFY_URL));
    }
}
