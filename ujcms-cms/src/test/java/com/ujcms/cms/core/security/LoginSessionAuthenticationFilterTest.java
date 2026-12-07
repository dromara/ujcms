package com.ujcms.cms.core.security;

import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.SecurityProperties;
import com.ujcms.common.security.jwt.JwtProperties;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@code /api/**} 的认证过滤器（docs/spec/login-session/plan.md D3、D4）。
 * <p>
 * 跨站请求伪造的防护全在这一个过滤器里，所以每条规则都在这里钉住：控制台的会话 Cookie 只有带着自定义请求头、
 * 且请求同源时才被采信；没带请求头的读请求当匿名，写请求拒绝；控制台登录接口本身要请求头和 JSON。
 * 应用的访问令牌无效时答复 401，匿名可以调用的接口也一样。两种凭据不能换着用。
 */
class LoginSessionAuthenticationFilterTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String COOKIE_SECRET = "c2VjcmV0LXNlY3JldC1zZWNyZXQtc2VjcmV0LXNlY3JldC1zZWM";

    private final LoginSessionService loginSessionService = mock(LoginSessionService.class);
    private final UserService userService = mock(UserService.class);
    private final SecurityProperties securityProperties = new SecurityProperties();
    private final LoginTokens loginTokens = loginTokens();
    private final User alice = new User();
    private final LoginSession console = session(100L, LoginSession.TYPE_CONSOLE);
    private final LoginSession app = session(200L, LoginSession.TYPE_APP);
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final CapturingChain chain = new CapturingChain();

    private static LoginTokens loginTokens() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(SECRET);
        return new LoginTokens(new TokenSigner(properties), properties);
    }

    private static LoginSession session(long id, short type) {
        OffsetDateTime now = OffsetDateTime.now();
        LoginSession session = new LoginSession();
        session.setId(id);
        session.setUserId(7L);
        session.setType(type);
        session.setIdleExpires(now.plusMinutes(30));
        session.setExpires(now.plusHours(12));
        return session;
    }

    private LoginSessionAuthenticationFilter filter() {
        return new LoginSessionAuthenticationFilter(loginSessionService, userService, loginTokens,
                new ConsoleCookie(securityProperties),
                new AdminIpWhitelistFilter(securityProperties.getAdminIpWhitelist(), 0),
                new AdminAccessWindowFilter(securityProperties.getAdminAccessWindow()),
                ConsoleOrigin.parse(securityProperties.getConsoleOrigin()), 0);
    }

    /**
     * 配置了控制台自己的访问地址（docs/spec/console-origin/plan.md）：控制台的会话 Cookie 只在那个地址下算数。
     * 同一个主机名的另一个端口是另一个来源，而浏览器的 Cookie 不分端口，前台地址下的请求照样会带着它
     */
    @Test
    void withAConsoleOriginTheCookieCountsOnlyThere() throws Exception {
        securityProperties.setConsoleOrigin("http://www.example.com:8081");

        // 发到前台地址（同一个主机名，另一个端口）：带着 Cookie 和请求头也按未登录处理
        MockHttpServletRequest front = new MockHttpServletRequest("GET", "/api/env/backend-state");
        front.addHeader(HttpHeaders.HOST, "www.example.com:8080");
        front.setCookies(new Cookie(ConsoleCookie.NAME, "100." + COOKIE_SECRET));
        front.addHeader(ConsoleCookie.HEADER, "1");
        run(front);
        assertNull(chain.authentication);
        assertEquals(200, response.getStatus());

        // 发到控制台地址：照常
        MockHttpServletRequest admin = new MockHttpServletRequest("GET", "/api/env/backend-state");
        admin.addHeader(HttpHeaders.HOST, "www.example.com:8081");
        admin.setCookies(new Cookie(ConsoleCookie.NAME, "100." + COOKIE_SECRET));
        admin.addHeader(ConsoleCookie.HEADER, "1");
        run(admin);
        assertNotNull(chain.authentication);
    }

    @BeforeEach
    void setUp() {
        alice.setId(7L);
        alice.setUsername("alice");
        console.setTokenHash(LoginTokens.hash(COOKIE_SECRET));
        app.setSalt(LoginTokens.newSalt());
        app.setGeneration(3);
        app.setAcknowledged(true);
        when(loginSessionService.selectChecked(100L)).thenReturn(console);
        when(loginSessionService.selectChecked(200L)).thenReturn(app);
        when(userService.select(7L)).thenReturn(alice);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static MockHttpServletRequest request(String method, String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setServerName("www.example.com");
        request.addHeader(HttpHeaders.HOST, "www.example.com");
        request.setRemoteAddr("10.0.0.8");
        return request;
    }

    /** 控制台发出的请求：带会话 Cookie 和自定义请求头 */
    private static MockHttpServletRequest consoleRequest(String method, String uri) {
        MockHttpServletRequest request = request(method, uri);
        request.setCookies(new Cookie(ConsoleCookie.NAME, "100." + COOKIE_SECRET));
        request.addHeader(ConsoleCookie.HEADER, "1");
        return request;
    }

    private void run(MockHttpServletRequest request) throws Exception {
        filter().doFilter(request, response, chain);
    }

    private String accessToken(int generation) {
        return loginTokens.accessToken(app, generation, OffsetDateTime.now().toEpochSecond() + 1800);
    }

    private static MockHttpServletRequest bearer(String token) {
        MockHttpServletRequest request = request("GET", "/api/user/me");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        return request;
    }

    // region 控制台会话 Cookie

    @Test
    void aConsoleRequestIsAuthenticatedByItsCookie() throws Exception {
        MockHttpServletRequest request = consoleRequest("POST", "/api/backend/core/article");

        run(request);

        assertTrue(chain.called);
        LoginPrincipal principal = assertInstanceOf(LoginPrincipal.class, chain.authentication.getPrincipal());
        assertEquals("alice", chain.authentication.getName());
        assertEquals(7L, principal.userId());
        assertEquals(100L, principal.sessionId());
        assertEquals(LoginSession.TYPE_CONSOLE, principal.type());
        assertNull(chain.authentication.getCredentials(), "凭据不留在认证对象里");
        assertSame(console, LoginSessions.consoleSession(request));
        assertSame(alice, LoginSessions.user(request));
    }

    @Test
    void aReadWithoutTheConsoleHeaderIsAnonymous() throws Exception {
        // 别的网站用 <img>、<a> 之类发起的读请求带不上自定义请求头：Cookie 即使被带上也不算数
        MockHttpServletRequest request = request("GET", "/api/backend/core/article");
        request.setCookies(new Cookie(ConsoleCookie.NAME, "100." + COOKIE_SECRET));

        run(request);

        assertTrue(chain.called);
        assertNull(chain.authentication);
        assertNull(LoginSessions.session(request));
        // 会话没有问题，不清除 Cookie
        assertNull(response.getHeader(HttpHeaders.SET_COOKIE));
        verifyNoInteractions(loginSessionService);
    }

    @Test
    void aWriteToAPublicEndpointWithoutTheConsoleHeaderIsAnonymous() throws Exception {
        // 登录着控制台的人在同一个浏览器里用本站的前后端分离页面：匿名的登录、注册、评论请求也带着这个 Cookie。
        // 不认 Cookie 即可，不能拒绝请求
        for (String uri : new String[]{"/api/auth/jwt/login", "/api/comment", "/api/mailbox/rate"}) {
            MockHttpServletRequest request = request("POST", uri);
            request.setCookies(new Cookie(ConsoleCookie.NAME, "100." + COOKIE_SECRET));
            MockHttpServletResponse passed = new MockHttpServletResponse();
            CapturingChain called = new CapturingChain();

            filter().doFilter(request, passed, called);

            assertEquals(200, passed.getStatus(), uri);
            assertTrue(called.called, uri);
            assertNull(called.authentication, uri);
            assertNull(LoginSessions.session(request), uri);
        }
        verifyNoInteractions(loginSessionService);
    }

    @Test
    void aWriteToTheBackendUnderAContextPathWithoutTheConsoleHeaderIsRefused() throws Exception {
        MockHttpServletRequest request = request("POST", "/cms/api/backend/core/article");
        request.setContextPath("/cms");
        request.setCookies(new Cookie(ConsoleCookie.NAME, "100." + COOKIE_SECRET));
        MockHttpServletResponse refused = new MockHttpServletResponse();
        CapturingChain notCalled = new CapturingChain();

        filter().doFilter(request, refused, notCalled);

        assertEquals(403, refused.getStatus());
        assertFalse(notCalled.called);
    }

    @Test
    void aWriteToTheBackendWithoutTheConsoleHeaderIsRefused() throws Exception {
        for (String method : new String[]{"POST", "PUT", "DELETE", "PATCH"}) {
            MockHttpServletRequest request = request(method, "/api/backend/core/article");
            request.setCookies(new Cookie(ConsoleCookie.NAME, "100." + COOKIE_SECRET));
            MockHttpServletResponse refused = new MockHttpServletResponse();
            CapturingChain notCalled = new CapturingChain();

            filter().doFilter(request, refused, notCalled);

            assertEquals(403, refused.getStatus(), method);
            assertFalse(notCalled.called, method);
        }
        verifyNoInteractions(loginSessionService);
    }

    @Test
    void aRequestFromAnotherSiteOrAnotherOriginOfThisSiteIsRefused() throws Exception {
        // 浏览器自己报告的来源关系。同一站点的别的来源（别的端口、兄弟子域名）是 same-site，同样不接受
        for (String fetchSite : new String[]{"cross-site", "same-site", "none"}) {
            MockHttpServletRequest request = consoleRequest("POST", "/api/backend/core/article");
            request.addHeader("Sec-Fetch-Site", fetchSite);
            MockHttpServletResponse refused = new MockHttpServletResponse();
            CapturingChain notCalled = new CapturingChain();

            filter().doFilter(request, refused, notCalled);

            assertEquals(403, refused.getStatus(), fetchSite);
            assertFalse(notCalled.called, fetchSite);
        }
    }

    @Test
    void aSameOriginRequestPasses() throws Exception {
        MockHttpServletRequest request = consoleRequest("POST", "/api/backend/core/article");
        request.addHeader("Sec-Fetch-Site", "same-origin");
        request.addHeader(HttpHeaders.ORIGIN, "https://www.example.com");

        run(request);

        assertNotNull(chain.authentication);
    }

    @Test
    void theBrowsersOwnVerdictOutranksTheOriginComparison() {
        // 反向代理改写了 Host（开发服务器的代理就是这样）：Origin 与 Host 对不上，但浏览器自己说了是同源
        MockHttpServletRequest sameOrigin = new MockHttpServletRequest("POST", "/api/backend/x");
        sameOrigin.addHeader("Sec-Fetch-Site", "same-origin");
        sameOrigin.addHeader(HttpHeaders.ORIGIN, "http://localhost:5174");
        sameOrigin.addHeader(HttpHeaders.HOST, "127.0.0.1:8080");
        assertTrue(LoginSessionAuthenticationFilter.isSameOrigin(sameOrigin));

        // 反过来：Origin 与 Host 对得上，浏览器却说不是同源（伪造不了 Sec-Fetch-Site，这种请求不该出现），不接受
        MockHttpServletRequest sameSite = new MockHttpServletRequest("POST", "/api/backend/x");
        sameSite.addHeader("Sec-Fetch-Site", "same-site");
        sameSite.addHeader(HttpHeaders.ORIGIN, "https://www.example.com");
        sameSite.addHeader(HttpHeaders.HOST, "www.example.com");
        assertFalse(LoginSessionAuthenticationFilter.isSameOrigin(sameSite));
    }

    @Test
    void theOriginHeaderMustNameThisHost() {
        MockHttpServletRequest request = request("POST", "/api/backend/x");

        assertTrue(LoginSessionAuthenticationFilter.isSameOrigin(request), "没有来源信息：不是浏览器，放行");

        assertTrue(sameOrigin("https://www.example.com", "www.example.com", null));
        // TLS 在反向代理上终止而没有转发协议：程序看到的是 HTTP，照样同源
        assertTrue(sameOrigin("https://www.example.com", "www.example.com", null));
        assertTrue(sameOrigin("http://WWW.Example.com", "www.example.com", null));
        // 双方都写了端口：端口要相同
        assertTrue(sameOrigin("http://10.0.0.5:8080", "10.0.0.5:8080", null));
        assertFalse(sameOrigin("http://10.0.0.5:9090", "10.0.0.5:8080", null), "同一主机的另一个端口是另一个来源");
        // 反向代理转发 Host 时去掉了端口：不比较端口
        assertTrue(sameOrigin("http://10.0.0.5:8080", "10.0.0.5", null));
        // 反向代理改写了 Host，原来的主机名在 X-Forwarded-Host 里
        assertTrue(sameOrigin("https://www.example.com", "backend:8080", "www.example.com"));
        assertTrue(sameOrigin("https://www.example.com", "backend:8080", "cdn.example.net, www.example.com"));
        assertTrue(sameOrigin("http://[::1]:8080", "[::1]:8080", null));

        assertFalse(sameOrigin("https://evil.example", "www.example.com", null));
        assertFalse(sameOrigin("https://www.example.com.evil.example", "www.example.com", null));
        assertFalse(sameOrigin("https://admin.example.com", "www.example.com", null), "兄弟子域名是另一个来源");
        assertFalse(sameOrigin("null", "www.example.com", null), "沙箱里的页面、本地文件的来源是 null");
        assertFalse(sameOrigin("not a url", "www.example.com", null));
    }

    private static boolean sameOrigin(String origin, String host, String forwardedHost) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/backend/x");
        request.addHeader(HttpHeaders.ORIGIN, origin);
        request.addHeader(HttpHeaders.HOST, host);
        if (forwardedHost != null) {
            request.addHeader("X-Forwarded-Host", forwardedHost);
        }
        return LoginSessionAuthenticationFilter.isSameOrigin(request);
    }

    @Test
    void anEndedSessionIsAnonymousAndItsCookieIsCleared() throws Exception {
        console.setEnded(OffsetDateTime.now().minusMinutes(1));
        console.setEndReason(LoginSession.END_FORCED);

        run(consoleRequest("GET", "/api/env/backend-state"));

        // 按匿名处理而不是拒绝：登录页自己的请求还要能发出去
        assertTrue(chain.called);
        assertNull(chain.authentication);
        assertTrue(response.getHeader(HttpHeaders.SET_COOKIE).contains("Max-Age=0"));
        assertEquals("ended", response.getHeader(LoginSessionAuthenticationFilter.SESSION_HEADER));
    }

    @Test
    void anIdleSessionIsAnonymous() throws Exception {
        console.setIdleExpires(OffsetDateTime.now().minusSeconds(1));

        run(consoleRequest("GET", "/api/backend/core/article"));

        assertNull(chain.authentication);
    }

    @Test
    void aWrongSecretIsAnonymous() throws Exception {
        MockHttpServletRequest request = request("GET", "/api/backend/core/article");
        request.setCookies(new Cookie(ConsoleCookie.NAME, "100." + LoginTokens.newSecret()));
        request.addHeader(ConsoleCookie.HEADER, "1");

        run(request);

        assertNull(chain.authentication);
        assertTrue(response.getHeader(HttpHeaders.SET_COOKIE).contains("Max-Age=0"));
    }

    @Test
    void twoCookiesOfTheSameNameCountAsNone() throws Exception {
        // 同一主机的别的端口、兄弟子域名可以写入一个同名的 Cookie：两个都发来时分不清哪个是自己的
        MockHttpServletRequest request = request("GET", "/api/backend/core/article");
        request.setCookies(new Cookie(ConsoleCookie.NAME, "100." + COOKIE_SECRET),
                new Cookie(ConsoleCookie.NAME, "100." + COOKIE_SECRET));
        request.addHeader(ConsoleCookie.HEADER, "1");

        run(request);

        assertNull(chain.authentication);
    }

    @Test
    void overHttpsOnlyThePrefixedCookieCounts() throws Exception {
        // 不带前缀的 Cookie 在 HTTP 下能被别人写入，HTTPS 下不算数
        MockHttpServletRequest plain = consoleRequest("GET", "/api/backend/core/article");
        plain.setSecure(true);
        run(plain);
        assertNull(chain.authentication);

        MockHttpServletRequest prefixed = request("GET", "/api/backend/core/article");
        prefixed.setSecure(true);
        prefixed.setCookies(new Cookie(ConsoleCookie.SECURE_NAME, "100." + COOKIE_SECRET));
        prefixed.addHeader(ConsoleCookie.HEADER, "1");
        CapturingChain second = new CapturingChain();
        filter().doFilter(prefixed, new MockHttpServletResponse(), second);
        assertNotNull(second.authentication);
    }

    @Test
    void aTerminalOutsideTheAdminAllowListCannotUseAConsoleSession() throws Exception {
        // 白名单的过滤器只挂在后台路径上；控制台的会话在别的 /api 接口上同样有效，所以采信之前也问一次
        securityProperties.setAdminIpWhitelist("192.168.1.0/24");

        run(consoleRequest("GET", "/api/env/backend-state"));

        assertTrue(chain.called);
        assertNull(chain.authentication);
        verifyNoInteractions(loginSessionService);
    }

    @Test
    void anAppTokenInTheCookieIsNotAConsoleCredential() throws Exception {
        MockHttpServletRequest request = request("GET", "/api/backend/core/article");
        request.setCookies(new Cookie(ConsoleCookie.NAME, accessToken(3)));
        request.addHeader(ConsoleCookie.HEADER, "1");

        run(request);

        assertNull(chain.authentication);
    }

    // endregion

    // region 控制台登录接口

    @Test
    void theConsoleLoginEndpointsRequireTheHeaderAndJson() throws Exception {
        // 登录之前没有 Cookie 可判断：对这一组接口本身提要求，别的网站不能替人登录
        MockHttpServletRequest noHeader = request("POST", "/api/auth/console/login");
        noHeader.setContentType("application/json");
        assertEquals(403, refusal(noHeader));

        MockHttpServletRequest form = request("POST", "/api/auth/console/login");
        form.addHeader(ConsoleCookie.HEADER, "1");
        form.setContentType("application/x-www-form-urlencoded");
        assertEquals(403, refusal(form));

        MockHttpServletRequest crossSite = request("POST", "/api/auth/console/login");
        crossSite.addHeader(ConsoleCookie.HEADER, "1");
        crossSite.setContentType("application/json");
        crossSite.addHeader(HttpHeaders.ORIGIN, "https://evil.example");
        assertEquals(403, refusal(crossSite));

        MockHttpServletRequest ok = request("POST", "/api/auth/console/login");
        ok.addHeader(ConsoleCookie.HEADER, "1");
        ok.setContentType("application/json;charset=UTF-8");
        run(ok);
        assertTrue(chain.called);
    }

    /**
     * 地址里的字符可以写成百分号编码：{@code /api/auth/consol%65/login} 不以 {@code /api/auth/console/} 开头，
     * 路由时却解码成同一个接口。判断要按解码后的路径，否则对这组接口的要求换个写法就绕过去了
     */
    @Test
    void aPercentEncodedSpellingOfTheConsoleLoginPathIsHeldToTheSameRules() throws Exception {
        MockHttpServletRequest noHeader = request("POST", "/api/auth/consol%65/login");
        noHeader.setContentType("application/json");
        assertEquals(403, refusal(noHeader));

        MockHttpServletRequest crossSite = request("POST", "/api/%61uth/console/login");
        crossSite.addHeader(ConsoleCookie.HEADER, "1");
        crossSite.setContentType("application/json");
        crossSite.addHeader(HttpHeaders.ORIGIN, "https://evil.example");
        assertEquals(403, refusal(crossSite));

        // 容器解析出的 Servlet 路径同样看
        MockHttpServletRequest byServletPath = request("POST", "/x");
        byServletPath.setServletPath("/api/auth/console/login");
        byServletPath.setContentType("application/json");
        assertEquals(403, refusal(byServletPath));
    }

    @Test
    void aPercentEncodedBackendWriteWithoutTheHeaderIsRefusedToo() throws Exception {
        MockHttpServletRequest request = request("PUT", "/api/backen%64/core/user");
        request.setCookies(new Cookie(ConsoleCookie.NAME, "100." + COOKIE_SECRET));

        assertEquals(403, refusal(request));
    }

    @Test
    void aLoginThroughAProxyThatHidesTheHostSaysWhatIsWrong() throws Exception {
        // 反向代理没有传访问的域名：浏览器的 Origin 是网站的地址，程序看到的 Host 却是代理到后端的地址。
        // 这不是缺请求头，提示要指向真正的原因，运维才知道该改代理
        MockHttpServletRequest hidden = request("POST", "/api/auth/console/login");
        hidden.addHeader(ConsoleCookie.HEADER, "1");
        hidden.setContentType("application/json");
        hidden.addHeader(HttpHeaders.ORIGIN, "http://cms.intranet.example");
        hidden.addHeader(HttpHeaders.HOST, "127.0.0.1:8080");
        MockHttpServletResponse refused = new MockHttpServletResponse();

        filter().doFilter(hidden, refused, new CapturingChain());

        assertEquals(403, refused.getStatus());
        assertEquals("error.crossOriginRequest", refused.getErrorMessage());

        // 缺请求头的仍是原来的提示
        MockHttpServletRequest noHeader = request("POST", "/api/auth/console/login");
        noHeader.setContentType("application/json");
        MockHttpServletResponse missing = new MockHttpServletResponse();
        filter().doFilter(noHeader, missing, new CapturingChain());
        assertEquals("error.consoleHeaderRequired", missing.getErrorMessage());

        // 代理补上 X-Forwarded-Host 就通过了
        MockHttpServletRequest forwarded = request("POST", "/api/auth/console/login");
        forwarded.addHeader(ConsoleCookie.HEADER, "1");
        forwarded.setContentType("application/json");
        forwarded.addHeader(HttpHeaders.ORIGIN, "http://cms.intranet.example");
        forwarded.addHeader(HttpHeaders.HOST, "127.0.0.1:8080");
        forwarded.addHeader("X-Forwarded-Host", "cms.intranet.example");
        run(forwarded);
        assertTrue(chain.called);
    }

    @Test
    void theConsoleLoginPathIsRecognisedUnderAContextPath() throws Exception {
        MockHttpServletRequest request = request("POST", "/ujcms/api/auth/console/login");
        request.setContextPath("/ujcms");

        assertEquals(403, refusal(request));
    }

    private int refusal(MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse refused = new MockHttpServletResponse();
        CapturingChain notCalled = new CapturingChain();
        filter().doFilter(request, refused, notCalled);
        assertFalse(notCalled.called);
        return refused.getStatus();
    }

    // endregion

    // region 应用访问令牌

    @Test
    void aValidAccessTokenAuthenticatesAndCountsAsUse() throws Exception {
        app.setAcknowledged(false);
        MockHttpServletRequest request = bearer(accessToken(3));

        run(request);

        LoginPrincipal principal = assertInstanceOf(LoginPrincipal.class, chain.authentication.getPrincipal());
        assertEquals(LoginSession.TYPE_APP, principal.type());
        assertSame(app, LoginSessions.session(request));
        assertNull(LoginSessions.consoleSession(request), "应用会话不是控制台会话");
        // 当前这一代的访问令牌被用了：标记已收到；并记一次访问
        verify(loginSessionService).acknowledge(app, 3);
        verify(loginSessionService).touch(app, "10.0.0.8");
    }

    @Test
    void anInvalidBearerIs401EvenOnAnonymousEndpoints() throws Exception {
        String expired = loginTokens.accessToken(app, 3, OffsetDateTime.now().toEpochSecond() - 1);
        String legacyJwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJhbGljZSJ9.c2ln";
        for (String token : new String[]{expired, legacyJwt, "garbage", loginTokens.refreshToken(app, 3),
                "100." + COOKIE_SECRET, accessToken(3) + "x"}) {
            MockHttpServletResponse refused = new MockHttpServletResponse();
            CapturingChain notCalled = new CapturingChain();

            filter().doFilter(bearer(token), refused, notCalled);

            assertEquals(401, refused.getStatus(), token);
            assertFalse(notCalled.called, token);
        }
    }

    @Test
    void thePreviousGenerationWorksOnlyUntilTheNewOneIsUsed() throws Exception {
        // 刷新的那一刻仍在路上的请求带着上一代的访问令牌：新一代还没被用过时放行
        app.setGeneration(4);
        app.setAcknowledged(false);
        run(bearer(accessToken(3)));
        assertNotNull(chain.authentication);
        verify(loginSessionService, never()).acknowledge(any(), anyInt());

        app.setAcknowledged(true);
        MockHttpServletResponse refused = new MockHttpServletResponse();
        filter().doFilter(bearer(accessToken(3)), refused, new CapturingChain());
        assertEquals(401, refused.getStatus());

        // 更早的一代、还没签发的一代都不行
        refused = new MockHttpServletResponse();
        filter().doFilter(bearer(accessToken(2)), refused, new CapturingChain());
        assertEquals(401, refused.getStatus());
        refused = new MockHttpServletResponse();
        filter().doFilter(bearer(accessToken(5)), refused, new CapturingChain());
        assertEquals(401, refused.getStatus());
    }

    @Test
    void aTokenOfAnEndedSessionIs401() throws Exception {
        String token = accessToken(3);
        app.setEnded(OffsetDateTime.now());
        app.setEndReason(LoginSession.END_LOGOUT);

        run(bearer(token));

        assertEquals(401, response.getStatus());
        assertFalse(chain.called);
    }

    @Test
    void aBearerTakesPrecedenceAndTheCookieIsNotConsulted() throws Exception {
        MockHttpServletRequest request = bearer(accessToken(3));
        request.setCookies(new Cookie(ConsoleCookie.NAME, "100." + COOKIE_SECRET));
        request.addHeader(ConsoleCookie.HEADER, "1");

        run(request);

        assertEquals(LoginSession.TYPE_APP, ((LoginPrincipal) chain.authentication.getPrincipal()).type());
        verify(loginSessionService, never()).selectChecked(100L);
    }

    @Test
    void aFailedTouchDoesNotFailTheRequest() throws Exception {
        org.mockito.Mockito.doThrow(new QueryTimeoutException("db busy")).when(loginSessionService).touch(any(), any());

        run(bearer(accessToken(3)));

        assertNotNull(chain.authentication);
    }

    // endregion

    @Test
    void aSessionLookupFailureIs503Not401() throws Exception {
        // 读不到会话是服务端的故障：答复 401 会让客户端丢掉本来有效的令牌
        when(loginSessionService.selectChecked(anyLong())).thenThrow(new QueryTimeoutException("db down"));

        run(bearer(accessToken(3)));

        assertEquals(503, response.getStatus());
        assertFalse(chain.called);
    }

    @Test
    void aRequestWithoutCredentialsIsAnonymous() throws Exception {
        run(request("GET", "/api/article"));

        assertTrue(chain.called);
        assertNull(chain.authentication);
        verifyNoInteractions(loginSessionService);
    }

    /** 记下过滤器放行时的认证状态 */
    private static final class CapturingChain extends MockFilterChain {
        private boolean called;
        private Authentication authentication;

        @Override
        public void doFilter(jakarta.servlet.ServletRequest request, jakarta.servlet.ServletResponse response) {
            called = true;
            authentication = SecurityContextHolder.getContext().getAuthentication();
        }
    }
}
