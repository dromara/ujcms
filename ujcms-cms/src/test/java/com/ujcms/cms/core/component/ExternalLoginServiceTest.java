package com.ujcms.cms.core.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;

import com.ujcms.cms.core.domain.LoginLog;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.Role;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.ConsoleCookie;
import com.ujcms.cms.core.security.ConsoleOrigin;
import com.ujcms.cms.core.security.LoginTokens;
import com.ujcms.cms.core.security.TokenSigner;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.support.SecurityProperties;
import com.ujcms.common.security.jwt.JwtProperties;
import com.ujcms.common.web.exception.Http403Exception;

/**
 * 外部登录：前台登录状态存入会话（换了会话编号、记下登录代次）、记登录日志、只转到本站地址；控制台开一个会话、
 * 凭据写入 HttpOnly 的会话 Cookie，没有后台角色或账号不正常时答复 403。
 */
class ExternalLoginServiceTest {
    private final LoginSessionService loginSessionService = mock(LoginSessionService.class);
    private final UserService userService = mock(UserService.class);
    private final LoginLogService loginLogService = mock(LoginLogService.class);
    private final Props props = new Props();
    private final JwtProperties jwtProperties = new JwtProperties();
    private final LoginTokens loginTokens = new LoginTokens(new TokenSigner(jwtProperties), jwtProperties);
    private final ExternalLoginService service = new ExternalLoginService(loginSessionService,
            new ConsoleCookie(new SecurityProperties()), loginTokens, userService, loginLogService, props,
            ConsoleOrigin.parse(null));
    private final User alice = new User();
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sso/callback");
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @BeforeEach
    void setUp() {
        alice.setId(7L);
        alice.setUsername("alice");
        request.setSession(new MockHttpSession());
        request.setRemoteAddr("10.0.0.8");
        request.setServerName("www.example.com");
        LoginSession consoleSession = new LoginSession();
        consoleSession.setId(100L);
        when(loginSessionService.openConsole(eq(alice), anyString(), anyString(), any()))
                .thenReturn(new LoginSessionService.Opened(consoleSession, "secret-1"));
        when(loginSessionService.admits(7L, LoginSession.TYPE_CONSOLE)).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aMemberLoginIsKeptInTheSessionUnderANewSessionId() throws Exception {
        String before = request.getSession().getId();

        service.loginMember(alice, "oidc", request, response, "/article/1");

        assertThat(request.getSession().getId()).isNotEqualTo(before);
        SecurityContext saved = (SecurityContext) request.getSession()
                .getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        assertThat(saved.getAuthentication().getName()).isEqualTo("alice");
        assertThat(saved.getAuthentication().getCredentials()).isEqualTo("oidc");
        assertThat(response.getRedirectedUrl()).isEqualTo("/article/1");
        verify(userService).loginSuccess(7L, "10.0.0.8");
        verify(loginLogService).loginSuccess(7L, "alice", "10.0.0.8");
    }

    @Test
    void aMemberGoesBackToThePageThatAskedForTheLogin() throws Exception {
        MockHttpServletRequest earlier = new MockHttpServletRequest("GET", "/member/profile");
        earlier.setSession(request.getSession());
        earlier.setServerName("www.example.com");
        new HttpSessionRequestCache().saveRequest(earlier, new MockHttpServletResponse());

        service.loginMember(alice, "oidc", request, response, "/article/1");

        // Spring Security 6 的请求缓存在保存的地址后加 continue 参数，凭它取回保存的请求
        assertThat(response.getRedirectedUrl()).startsWith("http://www.example.com/member/profile");
    }

    @Test
    void aSameHostAddressIsKeptAsTheTarget() throws Exception {
        service.loginMember(alice, "oidc", request, response, "http://www.example.com/article/1");

        assertThat(response.getRedirectedUrl()).isEqualTo("http://www.example.com/article/1");
    }

    @Test
    void aForeignTargetFallsBackToTheHomePage() throws Exception {
        service.loginMember(alice, "oidc", request, response, "https://evil.example/");

        assertThat(response.getRedirectedUrl()).isEqualTo("/");
    }

    @Test
    void aLockedMemberGoesToTheLoginPageWithoutASession() throws Exception {
        alice.setStatus(User.STATUS_LOCKED);

        service.loginMember(alice, "oidc", request, response, "/article/1");

        assertThat(request.getSession().getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY))
                .isNull();
        assertThat(response.getRedirectedUrl()).isEqualTo("/login");
        verify(loginLogService).loginFailure(7L, "alice", "10.0.0.8", LoginLog.STATUS_USER_LOCKED);
        verify(loginLogService, never()).loginSuccess(any(), anyString(), anyString());
    }

    @Test
    void aConsoleLoginSetsTheSessionCookieAndOpensTheRoute() throws Exception {
        alice.setRoleList(List.of(new Role()));
        request.setContextPath("/ujcms");
        request.addHeader(HttpHeaders.USER_AGENT, "UA");

        service.loginConsole(alice, "oidc", request, response, "/content/article");

        assertThat(response.getRedirectedUrl()).isEqualTo("/ujcms/cp/#/content/article");
        // 一个 Cookie：凭据页面脚本读不到，只随接口请求发送，别的网站发起的请求不带它
        List<String> cookies = response.getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(cookies).hasSize(1);
        assertThat(cookies.get(0)).startsWith("ujcms-console=100.secret-1;")
                .contains("Path=/ujcms/api").contains("HttpOnly").contains("SameSite=Strict")
                .doesNotContain("Secure").doesNotContain("Max-Age");
        // 登录方式记进会话
        verify(loginSessionService).openConsole(alice, "oidc", "10.0.0.8", "UA");
        verify(loginLogService).loginSuccess(7L, "alice", "10.0.0.8");
    }

    @Test
    void theSessionCookieIsSecureAndPrefixedOverHttps() throws Exception {
        alice.setRoleList(List.of(new Role()));
        request.setSecure(true);

        service.loginConsole(alice, "oidc", request, response, null);

        assertThat(response.getRedirectedUrl()).isEqualTo("/cp/");
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).singleElement().asString()
                .startsWith("__Secure-ujcms-console=100.secret-1;").contains("Secure").contains("HttpOnly");
    }

    @Test
    void theConsoleAddressCanBeTheDevServer() throws Exception {
        alice.setRoleList(List.of(new Role()));
        props.getExternalLogin().setConsoleUrl("http://localhost:5173/");

        service.loginConsole(alice, "oidc", request, response, "//evil.example");

        assertThat(response.getRedirectedUrl()).isEqualTo("http://localhost:5173/");
    }

    @Test
    void aLongMethodNameIsCutToTheColumnWidth() throws Exception {
        alice.setRoleList(List.of(new Role()));

        service.loginConsole(alice, "x".repeat(40), request, response, null);

        verify(loginSessionService).openConsole(eq(alice), eq("x".repeat(30)), anyString(), any());
    }

    @Test
    void aFullAccountCannotEnterTheConsoleWhenNewLoginsAreRefused() throws Exception {
        alice.setRoleList(List.of(new Role()));
        when(loginSessionService.admits(7L, LoginSession.TYPE_CONSOLE)).thenReturn(false);

        service.loginConsole(alice, "oidc", request, response, null);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
        verify(loginSessionService, never()).openConsole(any(), anyString(), anyString(), any());
        verify(loginLogService).loginFailure(7L, "alice", "10.0.0.8", LoginLog.STATUS_SESSION_LIMIT);
        verify(loginLogService, never()).loginSuccess(any(), anyString(), anyString());
    }

    private LoginSession appSession() {
        LoginSession session = new LoginSession();
        session.setId(200L);
        session.setUserId(7L);
        session.setType(LoginSession.TYPE_APP);
        session.setSalt(LoginTokens.newSalt());
        session.setGeneration(0);
        session.setExpires(OffsetDateTime.now().plusDays(365));
        return session;
    }

    @Test
    void anAppLoginOpensAnAppSessionAndReturnsItsTokens() {
        LoginSession session = appSession();
        request.addHeader(HttpHeaders.USER_AGENT, "UA");
        when(loginSessionService.admits(7L, LoginSession.TYPE_APP)).thenReturn(true);
        when(loginSessionService.openApp(alice, "oidc", true, "10.0.0.8", "UA")).thenReturn(session);

        LoginTokens.Pair pair = service.loginApp(alice, "oidc", true, request);

        // 与登录接口签发的相同：能被认出来，指向这个会话
        LoginTokens.AppToken access = LoginTokens.parseApp(pair.accessToken());
        LoginTokens.AppToken refresh = LoginTokens.parseApp(pair.refreshToken());
        assertThat(access.isAccess()).isTrue();
        assertThat(refresh.isRefresh()).isTrue();
        assertThat(access.sessionId()).isEqualTo(200L);
        assertThat(loginTokens.verify(access, session)).isTrue();
        assertThat(pair.expiresIn()).isEqualTo(jwtProperties.getExpiresSeconds());
        verify(userService).loginSuccess(7L, "10.0.0.8");
        verify(loginLogService).loginSuccess(7L, "alice", "10.0.0.8");
        // 不写 Cookie、不跳转：令牌由调用方交给客户端
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
    }

    @Test
    void aDisabledUserGetsNoAppTokens() {
        alice.setStatus(User.STATUS_LOCKED);

        assertThatThrownBy(() -> service.loginApp(alice, "oidc", false, request)).isInstanceOf(Http403Exception.class);
        verify(loginLogService).loginFailure(7L, "alice", "10.0.0.8", LoginLog.STATUS_USER_LOCKED);
        verify(loginSessionService, never()).openApp(any(), anyString(), anyBoolean(), anyString(), any());
    }

    @Test
    void aFullAccountGetsNoAppTokensWhenNewLoginsAreRefused() {
        when(loginSessionService.admits(7L, LoginSession.TYPE_APP)).thenReturn(false);

        assertThatThrownBy(() -> service.loginApp(alice, "oidc", false, request)).isInstanceOf(Http403Exception.class);
        verify(loginLogService).loginFailure(7L, "alice", "10.0.0.8", LoginLog.STATUS_SESSION_LIMIT);
        verify(loginSessionService, never()).openApp(any(), anyString(), anyBoolean(), anyString(), any());
        verify(loginLogService, never()).loginSuccess(any(), anyString(), anyString());
    }

    @Test
    void aMemberSessionRecordsTheLoginEpoch() throws Exception {
        alice.setTokenVersion(4);

        service.loginMember(alice, "oidc", request, response, "/article/1");

        // 口令改过之后这个会话要失效：登录时记下账号此刻的登录代次
        assertThat(request.getSession().getAttribute("ujcms.loginEpoch")).isEqualTo(4);
    }

    @Test
    void aMemberWithoutABackendRoleCannotEnterTheConsole() throws Exception {
        service.loginConsole(alice, "oidc", request, response, null);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
        verify(loginSessionService, never()).openConsole(any(), anyString(), anyString(), any());
        verify(loginLogService, never()).loginSuccess(any(), anyString(), anyString());
    }

    /**
     * 设置了控制台地址（docs/spec/console-origin/plan.md C10）：回调落在别的地址上时不建立会话、不写 Cookie，
     * 落在控制台地址上时照常登录
     */
    @Test
    void withAConsoleOriginTheConsoleLoginWorksOnlyOnThatAddress() throws Exception {
        alice.setRoleList(List.of(new Role()));
        ExternalLoginService isolated = new ExternalLoginService(loginSessionService,
                new ConsoleCookie(new SecurityProperties()), loginTokens, userService, loginLogService, props,
                ConsoleOrigin.parse("https://admin.example.com"));

        request.addHeader(HttpHeaders.HOST, "www.example.com");
        isolated.loginConsole(alice, "oidc", request, response, null);

        assertThat(response.getStatus()).isEqualTo(404);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
        verify(loginSessionService, never()).openConsole(any(), anyString(), anyString(), any());
        verify(loginLogService, never()).loginSuccess(any(), anyString(), anyString());

        MockHttpServletRequest onConsole = new MockHttpServletRequest("GET", "/sso/callback");
        onConsole.setRemoteAddr("10.0.0.8");
        onConsole.addHeader(HttpHeaders.HOST, "admin.example.com");
        MockHttpServletResponse answered = new MockHttpServletResponse();
        isolated.loginConsole(alice, "oidc", onConsole, answered, null);

        assertThat(answered.getStatus()).isEqualTo(302);
        assertThat(answered.getHeaders(HttpHeaders.SET_COOKIE)).isNotEmpty();
    }

    @Test
    void aDisabledUserCannotEnterTheConsole() throws Exception {
        alice.setRoleList(List.of(new Role()));
        alice.setStatus(User.STATUS_CANCELLED);

        service.loginConsole(alice, "oidc", request, response, null);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
        verify(loginLogService).loginFailure(7L, "alice", "10.0.0.8", LoginLog.STATUS_USER_CANCELLED);
    }

    @Test
    void onlyLocalPathsAreKept() {
        assertThat(ExternalLoginService.localPath("/article/1?x=1")).isEqualTo("/article/1?x=1");
        assertThat(ExternalLoginService.localPath("https://evil.example/")).isNull();
        assertThat(ExternalLoginService.localPath("//evil.example/")).isNull();
        assertThat(ExternalLoginService.localPath("/\\evil.example/")).isNull();
        assertThat(ExternalLoginService.localPath("article/1")).isNull();
        assertThat(ExternalLoginService.localPath("/a\r\nLocation: x")).isNull();
        // 浏览器解析地址之前会删掉制表符：/<TAB>/evil.example 到了浏览器那里是 //evil.example
        assertThat(ExternalLoginService.localPath("/\t/evil.example/")).isNull();
        assertThat(ExternalLoginService.localPath("/\t\\evil.example/")).isNull();
        assertThat(ExternalLoginService.localPath("/a\u0000b")).isNull();
        assertThat(ExternalLoginService.localPath("/a\u007Fb")).isNull();
        assertThat(ExternalLoginService.localPath(null)).isNull();
    }

    @Test
    void sameHostUrlsAreKept() {
        assertThat(ExternalLoginService.sameHostUrl(request, "/article/1")).isEqualTo("/article/1");
        assertThat(ExternalLoginService.sameHostUrl(request, "https://www.example.com/article/1?preview=true"))
                .isEqualTo("https://www.example.com/article/1?preview=true");
        assertThat(ExternalLoginService.sameHostUrl(request, "http://WWW.EXAMPLE.COM:8080/a")).isNotNull();
        assertThat(ExternalLoginService.sameHostUrl(request, "https://evil.example/")).isNull();
        assertThat(ExternalLoginService.sameHostUrl(request, "https://www.example.com.evil.example/")).isNull();
        assertThat(ExternalLoginService.sameHostUrl(request, "https://x@evil.example/")).isNull();
        assertThat(ExternalLoginService.sameHostUrl(request, "https://www.example.com@evil.example/")).isNull();
        assertThat(ExternalLoginService.sameHostUrl(request, "javascript:alert(1)")).isNull();
        assertThat(ExternalLoginService.sameHostUrl(request, "/\t/evil.example/")).isNull();
        assertThat(ExternalLoginService.sameHostUrl(request, "https:\\\\evil.example")).isNull();
        assertThat(ExternalLoginService.sameHostUrl(request, null)).isNull();
    }
}
