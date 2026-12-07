package com.ujcms.cms.core.security;

import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.LoginTokens.AppToken;
import com.ujcms.cms.core.security.LoginTokens.ConsoleCredential;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.common.web.Servlets;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Set;

/**
 * {@code /api/**} 的认证过滤器：把请求带来的凭据解析成登录会话（docs/spec/login-session/plan.md D3、D4）。
 * <ol>
 *   <li>带了 {@code Authorization: Bearer}：按应用访问令牌校验。无效、过期、会话已结束时答复 401，
 *       匿名可以调用的接口也一样（客户端据此刷新令牌）。</li>
 *   <li>否则带了控制台会话 Cookie：只有同时带着请求头 {@value ConsoleCookie#HEADER}、且请求是同源的，才采信 Cookie。
 *       没带请求头的读请求按匿名处理，写请求答复 403；来自别的来源的答复 403；会话已结束的按匿名处理并清除 Cookie。
 *       配置了控制台自己的访问地址（{@link ConsoleOrigin}）时，发到别的地址的请求带来的 Cookie 不算数。</li>
 *   <li>都没有：匿名。</li>
 * </ol>
 * 跨站请求伪造的防护全在这里，没有逐个接口的开关：别的网站的页面不经跨域预检发不出自定义请求头，
 * 后台接口和控制台登录接口从不答复预检（{@code ApiCors}）；来源检查则挡住被网关加了宽松跨域头的情况，
 * 以及同一站点下的别的来源（别的端口、兄弟子域名）。控制台登录接口另外要求请求头和 JSON 请求体，防止替人登录。
 * <p>
 * 会话的类型不在这里把关：后台接口只接受控制台会话，由 {@code BackendInterceptor} 判断。
 *
 * @author PONY
 */
public class LoginSessionAuthenticationFilter extends OncePerRequestFilter {
    private static final String BEARER = "Bearer ";
    private static final String CONSOLE_AUTH_PREFIX = "/api/auth/console/";
    private static final String BACKEND_PREFIX = "/api/backend/";
    private static final String SEC_FETCH_SITE = "Sec-Fetch-Site";
    private static final String SAME_ORIGIN = "same-origin";
    private static final String X_FORWARDED_HOST = "X-Forwarded-Host";
    /**
     * 会话已结束时的响应头。控制台据此区分“会话结束了”与“从未登录”
     */
    public static final String SESSION_HEADER = "X-Ujcms-Session";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private final LoginSessionService loginSessionService;
    private final UserService userService;
    private final LoginTokens loginTokens;
    private final ConsoleCookie consoleCookie;
    private final AdminIpWhitelistFilter ipWhitelist;
    private final AdminAccessWindowFilter accessWindow;
    private final ConsoleOrigin consoleOrigin;
    private final int ipProxyDepth;
    /**
     * 认证结果另存一份到请求属性：异步分派（如 SSE）时安全上下文从这里恢复
     */
    private final SecurityContextRepository contextRepository = new RequestAttributeSecurityContextRepository();

    public LoginSessionAuthenticationFilter(LoginSessionService loginSessionService, UserService userService,
                                            LoginTokens loginTokens, ConsoleCookie consoleCookie,
                                            AdminIpWhitelistFilter ipWhitelist, AdminAccessWindowFilter accessWindow,
                                            ConsoleOrigin consoleOrigin, int ipProxyDepth) {
        this.loginSessionService = loginSessionService;
        this.userService = userService;
        this.loginTokens = loginTokens;
        this.consoleCookie = consoleCookie;
        this.ipWhitelist = ipWhitelist;
        this.accessWindow = accessWindow;
        this.consoleOrigin = consoleOrigin;
        this.ipProxyDepth = ipProxyDepth;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean header = request.getHeader(ConsoleCookie.HEADER) != null;
        // 控制台登录接口：登录之前没有 Cookie 可判断，所以对这一组接口本身提要求
        if (isConsoleAuthPath(request)) {
            if (!(header && isJson(request))) {
                response.sendError(HttpServletResponse.SC_FORBIDDEN,
                        Servlets.getMessage(request, "error.consoleHeaderRequired"));
                return;
            }
            if (!isSameOrigin(request)) {
                refuseCrossOrigin(request, response);
                return;
            }
        }
        Authentication authentication = null;
        try {
            String bearer = bearerToken(request);
            if (bearer != null) {
                authentication = authenticateApp(bearer, request);
                if (authentication == null) {
                    response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\"");
                    response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
                    return;
                }
            } else if (consoleCookie.isPresent(request) && consoleOrigin.matches(request)) {
                // 配置了控制台地址（ujcms.security.console-origin）时，Cookie 只在那个地址下算数：别的地址下带来了也按未登录
                // 处理。同一个主机名的另一个端口是另一个来源，而浏览器的 Cookie 不分端口，照样会带过来
                if (!header) {
                    // 没有请求头就不认这个 Cookie，请求按未登录处理。只有后台接口的写请求直接拒绝并说明原因：
                    // 那一定是调用方漏了请求头，答复“未登录”反而让人去查登录。公开接口不能拒绝：同一个浏览器里登录着
                    // 控制台的人，在本站的前后端分离页面上匿名提交（登录、注册、评论、留言）也会带上这个 Cookie
                    if (isBackendPath(request) && !SAFE_METHODS.contains(request.getMethod())) {
                        response.sendError(HttpServletResponse.SC_FORBIDDEN,
                                Servlets.getMessage(request, "error.consoleHeaderRequired"));
                        return;
                    }
                } else if (!isSameOrigin(request)) {
                    refuseCrossOrigin(request, response);
                    return;
                } else if (ipWhitelist.permits(request) && accessWindow.permitsNow()) {
                    authentication = authenticateConsole(request, response);
                }
            }
        } catch (DataAccessException e) {
            // 读不到会话是服务端的故障，不是凭据无效：答复 401 会让客户端丢掉本来有效的令牌
            logger.error("Login session lookup failed", e);
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            return;
        }
        if (authentication != null) {
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(authentication);
            SecurityContextHolder.setContext(context);
            contextRepository.saveContext(context, request, response);
        }
        chain.doFilter(request, response);
    }

    /**
     * 按应用访问令牌认证。令牌有效的条件：校验码相符、未过期、会话仍然有效，并且是当前这一代——
     * 或者是上一代，而当前这一代还没有被客户端用过（刷新的那一刻仍在路上的请求）
     */
    @Nullable
    private Authentication authenticateApp(String value, HttpServletRequest request) {
        AppToken token = LoginTokens.parseApp(value);
        OffsetDateTime now = OffsetDateTime.now();
        if (token == null || !token.isAccess() || token.expiresAt() <= now.toEpochSecond()) {
            return null;
        }
        LoginSession session = loginSessionService.selectChecked(token.sessionId());
        if (session == null || !loginTokens.verify(token, session) || session.isDead(now)) {
            return null;
        }
        int current = session.getGeneration();
        boolean isCurrent = token.generation() == current;
        boolean isPrevious = token.generation() == current - 1 && !Boolean.TRUE.equals(session.getAcknowledged());
        if (!isCurrent && !isPrevious) {
            return null;
        }
        User user = userService.select(session.getUserId());
        if (user == null) {
            return null;
        }
        try {
            if (isCurrent) {
                loginSessionService.acknowledge(session, current);
            }
            loginSessionService.touch(session, Servlets.getRemoteAddr(request, ipProxyDepth));
        } catch (DataAccessException e) {
            // 记访问失败不影响这个请求：会话是有效的
            logger.warn("Login session touch failed: " + e.getMessage());
        }
        return authenticated(request, session, user);
    }

    /**
     * 按控制台会话 Cookie 认证。凭据不对或会话已结束时清除 Cookie，按匿名处理：登录页自己的请求还要能发出去
     */
    @Nullable
    private Authentication authenticateConsole(HttpServletRequest request, HttpServletResponse response) {
        ConsoleCredential credential = LoginTokens.parseConsole(consoleCookie.read(request));
        if (credential != null) {
            LoginSession session = loginSessionService.selectChecked(credential.sessionId());
            if (session != null && LoginTokens.matches(credential, session) && !session.isDead(OffsetDateTime.now())) {
                User user = userService.select(session.getUserId());
                if (user != null) {
                    return authenticated(request, session, user);
                }
            }
        }
        consoleCookie.clear(request, response);
        response.setHeader(SESSION_HEADER, "ended");
        return null;
    }

    private static Authentication authenticated(HttpServletRequest request, LoginSession session, User user) {
        LoginSessions.set(request, session, user);
        return new LoginSessionAuthenticationToken(
                new LoginPrincipal(user.getId(), user.getUsername(), session.getId(), session.getType()),
                user.getAuthorities());
    }

    @Nullable
    private static String bearerToken(HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            return null;
        }
        return authorization.substring(BEARER.length()).trim();
    }

    private static boolean isConsoleAuthPath(HttpServletRequest request) {
        return isUnder(request, CONSOLE_AUTH_PREFIX);
    }

    private static boolean isBackendPath(HttpServletRequest request) {
        return isUnder(request, BACKEND_PREFIX);
    }

    /**
     * 请求是否落在这个前缀之下。原始请求地址（解码、规范化之后）和容器解析出的 Servlet 路径都看，任何一种写法落在其下即算；
     * 无法解析的写法也算（宁可多要求一次请求头）。只看原始地址的话，{@code /api/auth/consol%65/login} 不以
     * {@code /api/auth/console/} 开头，却照样路由到控制台登录接口——对这组接口的要求就被绕过去了。
     * 与管理终端 IP 白名单（{@code AdminPaths}）是同一种判断
     */
    private static boolean isUnder(HttpServletRequest request, String prefix) {
        for (String path : ThemeSourceGuardFilter.candidatePaths(request)) {
            if (path == null || path.startsWith(prefix) || (path + "/").equals(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isJson(HttpServletRequest request) {
        String contentType = request.getContentType();
        if (contentType == null) {
            return false;
        }
        try {
            return MediaType.APPLICATION_JSON.isCompatibleWith(MediaType.parseMediaType(contentType));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * 请求是否来自同一个来源。
     * <ul>
     *   <li>{@code Sec-Fetch-Site}：浏览器自己报告的来源关系，页面里的脚本改不了它。有它就以它为准，
     *       必须是 {@code same-origin}——同一站点的别的来源（别的端口、兄弟子域名）是 {@code same-site}，不接受。
     *       浏览器只对 HTTPS 和 localhost 的地址发送它。</li>
     *   <li>没有它时（HTTP 的非本机地址、很旧的浏览器）看 {@code Origin}（写请求和跨源请求都带）：主机名必须与请求的
     *       {@code Host} 或 {@code X-Forwarded-Host} 相同；双方都写了端口时端口也要相同。不比较协议：TLS 在反向代理上
     *       终止而没有转发协议时，程序看到的是 HTTP，照样是同源的请求。</li>
     *   <li>两个都没有：不是浏览器，或是同源的读请求，放行。</li>
     * </ul>
     */
    /**
     * 拒绝不是同源的控制台请求，并把两边的地址记进日志。除了真的跨站请求，最常见的原因是反向代理没有把访问的域名传过来
     * （程序看到的 Host 是代理到后端的地址，与浏览器的 Origin 对不上），日志和提示文字都要让运维看得出该改哪里
     */
    private void refuseCrossOrigin(HttpServletRequest request, HttpServletResponse response) throws IOException {
        // 过滤器基类的 logger 是 commons-logging，没有占位符的写法
        logger.warn("Console request refused as cross-origin. URI: " + request.getRequestURI()
                + ", Origin: " + request.getHeader(HttpHeaders.ORIGIN)
                + ", Host: " + request.getHeader(HttpHeaders.HOST)
                + ", X-Forwarded-Host: " + request.getHeader(X_FORWARDED_HOST)
                + ", Sec-Fetch-Site: " + request.getHeader(SEC_FETCH_SITE)
                + ". Behind a reverse proxy, pass the visited host on (Nginx: proxy_set_header Host $http_host;)");
        response.sendError(HttpServletResponse.SC_FORBIDDEN, Servlets.getMessage(request, "error.crossOriginRequest"));
    }

    static boolean isSameOrigin(HttpServletRequest request) {
        String fetchSite = request.getHeader(SEC_FETCH_SITE);
        if (fetchSite != null) {
            return SAME_ORIGIN.equals(fetchSite);
        }
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin == null) {
            return true;
        }
        HostPort source = HostPort.ofOrigin(origin);
        if (source == null) {
            return false;
        }
        if (source.matches(HostPort.ofHost(request.getHeader(HttpHeaders.HOST)))) {
            return true;
        }
        String forwarded = request.getHeader(X_FORWARDED_HOST);
        if (forwarded != null) {
            for (String host : forwarded.split(",")) {
                if (source.matches(HostPort.ofHost(host.trim()))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 主机名和端口。端口为 -1 表示没有写
     */
    record HostPort(String host, int port) {
        @Nullable
        static HostPort ofOrigin(String origin) {
            try {
                URI uri = new URI(origin);
                if (uri.getHost() == null || uri.getScheme() == null) {
                    return null;
                }
                return new HostPort(normalise(uri.getHost()), uri.getPort());
            } catch (URISyntaxException e) {
                return null;
            }
        }

        @Nullable
        static HostPort ofHost(@Nullable String host) {
            if (host == null || host.isBlank()) {
                return null;
            }
            try {
                // 借 URI 解析 host[:port]，IPv6 的方括号写法也由它处理
                URI uri = new URI("http://" + host.trim());
                return uri.getHost() == null ? null : new HostPort(normalise(uri.getHost()), uri.getPort());
            } catch (URISyntaxException e) {
                return null;
            }
        }

        boolean matches(@Nullable HostPort other) {
            if (other == null || !host.equals(other.host)) {
                return false;
            }
            // 有一方没有写端口（默认端口，或反向代理转发 Host 时去掉了端口）时不比较端口
            return port == -1 || other.port == -1 || port == other.port;
        }

        private static String normalise(String host) {
            return host.toLowerCase(Locale.ROOT);
        }
    }
}
