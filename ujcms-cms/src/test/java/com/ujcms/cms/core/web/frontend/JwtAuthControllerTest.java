package com.ujcms.cms.core.web.frontend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import com.ujcms.cms.core.component.ExternalLoginService;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.ConsoleCookie;
import com.ujcms.cms.core.security.ConsoleOrigin;
import com.ujcms.cms.core.security.LoginTokens;
import com.ujcms.cms.core.security.PreviewTrust;
import com.ujcms.cms.core.security.SiteSessionGuard;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.support.SecurityProperties;
import com.ujcms.common.web.exception.Http400Exception;

/**
 * 控制台预览把登录状态带到前台：凭只能用一次的前台登录码（不是控制台的会话凭据）；换会话编号；
 * 只转到本站地址，别的网站一律转到首页；不记登录日志；签发登录码的用户已停用时不算数。
 */
class JwtAuthControllerTest {
    private final LoginSessionService loginSessionService = mock(LoginSessionService.class);
    private final UserService userService = mock(UserService.class);
    private final LoginLogService loginLogService = mock(LoginLogService.class);
    private final ExternalLoginService externalLoginService = new ExternalLoginService(loginSessionService,
            new ConsoleCookie(new SecurityProperties()), mock(LoginTokens.class), userService, loginLogService,
            new Props(), ConsoleOrigin.parse(null));
    private final JwtAuthController controller =
            new JwtAuthController(loginSessionService, userService, externalLoginService);
    private final Site site = new Site();
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/auth/jwt/login");
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final User alice = new User();

    @BeforeEach
    void setUp() {
        alice.setId(7L);
        alice.setUsername("alice");
        when(userService.select(7L)).thenReturn(alice);
        LoginSession consoleSession = new LoginSession();
        consoleSession.setId(100L);
        consoleSession.setUserId(7L);
        // 登录码只能用一次：第二次得不到会话
        when(loginSessionService.consumeHandoff("100.code-1")).thenReturn(consoleSession, (LoginSession) null);
        request.setSession(new MockHttpSession());
        request.setServerName("www.example.com");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void thePreviewSessionGetsANewSessionIdAndOpensTheArticle() throws Exception {
        String before = request.getSession().getId();

        controller.authorize(site, "100.code-1", "https://www.example.com/article/9?preview=true", request, response);

        assertThat(request.getSession().getId()).isNotEqualTo(before);
        SecurityContext saved = (SecurityContext) request.getSession()
                .getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        assertThat(saved.getAuthentication().getName()).isEqualTo("alice");
        assertThat(response.getRedirectedUrl()).isEqualTo("https://www.example.com/article/9?preview=true");
        verifyNoInteractions(loginLogService);
    }

    /**
     * 这样建立的会话记着签发登录码的控制台会话：在前台预览没有发布的内容只认它（PreviewTrust），
     * 前台登录页的登录不算
     */
    @Test
    void thePreviewSessionRemembersTheConsoleLoginThatOpenedIt() throws Exception {
        controller.authorize(site, "100.code-1", "/article/9?preview=true", request, response);

        assertThat(SiteSessionGuard.consoleSessionId(request, alice)).isEqualTo(100L);
        when(loginSessionService.isLiveConsole(100L, 7L)).thenReturn(true);
        assertThat(new PreviewTrust(loginSessionService).covers(request, alice)).isTrue();
    }

    @Test
    void aCodeWorksOnlyOnce() throws Exception {
        controller.authorize(site, "100.code-1", "/", request, response);

        assertThatThrownBy(() -> controller.authorize(site, "100.code-1", "/", new MockHttpServletRequest(),
                new MockHttpServletResponse())).isInstanceOf(Http400Exception.class);
    }

    @Test
    void anotherWebsiteIsNeverTheTarget() throws Exception {
        controller.authorize(site, "100.code-1", "https://evil.example/", request, response);

        assertThat(response.getRedirectedUrl()).isEqualTo("/");
    }

    @Test
    void anInvalidCodeIsRefused() {
        assertThatThrownBy(() -> controller.authorize(site, "bad", "/", request, response))
                .isInstanceOf(Http400Exception.class);
        assertThat(request.getSession().getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY))
                .isNull();
    }

    @Test
    void aDisabledUserIsRefused() {
        alice.setStatus(User.STATUS_LOCKED);

        assertThatThrownBy(() -> controller.authorize(site, "100.code-1", "/", request, response))
                .isInstanceOf(Http400Exception.class);
        assertThat(request.getSession().getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY))
                .isNull();
    }
}
