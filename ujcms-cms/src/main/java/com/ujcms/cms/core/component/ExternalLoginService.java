package com.ujcms.cms.core.component;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;

import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.savedrequest.RequestCache;
import org.springframework.security.web.savedrequest.SavedRequest;
import org.springframework.stereotype.Component;

import com.ujcms.cms.core.domain.LoginLog;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.ConsoleCookie;
import com.ujcms.cms.core.security.ConsoleOrigin;
import com.ujcms.cms.core.security.LoginTokens;
import com.ujcms.cms.core.security.SiteSessionGuard;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.web.Servlets;
import com.ujcms.common.web.exception.Http403Exception;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 外部登录：把已经由外部系统（单点登录的认证中心、LDAP、认证网关、第三方开放平台等）认证过的本站用户登录到网站前台或控制台。
 * <p>
 * 调用方负责认证（校验票据、令牌或密码）并找到对应的本站用户；这里只做登录这一步：检查账号状态、建立登录状态、
 * 记录登录日志、跳转。不经过本地密码登录的失败次数、人机验证、双因子验证、强制改密和密码过期检查——这些由认证方负责。
 * <ul>
 *     <li>{@link #loginMember}：网站前台，登录状态存入会话（与前台登录页 {@code POST /login} 相同的会话）。</li>
 *     <li>{@link #loginConsole}：控制台，开一个与控制台登录接口 {@code POST /api/auth/console/login} 相同的控制台会话，
 *     把会话凭据写进 HttpOnly 的控制台 Cookie（{@code ConsoleCookie}）后跳转到控制台。页面脚本拿不到任何凭据。</li>
 *     <li>{@link #loginApp}：应用（前后端分离的网站、App、小程序），开一个应用会话，返回与登录接口
 *     {@code POST /api/auth/jwt/login} 相同的一对令牌，由调用方交给客户端。</li>
 * </ul>
 *
 * @author PONY
 */
@Component
public class ExternalLoginService {
    /**
     * 前台登录页。不能登录的账号回到这里（与第三方登录相同）
     */
    public static final String MEMBER_LOGIN_URL = "/login";
    /**
     * 前台登录后没有其它去向时转到的地址
     */
    public static final String MEMBER_SUCCESS_URL = "/";

    private static final Logger logger = LoggerFactory.getLogger(ExternalLoginService.class);

    private final LoginSessionService loginSessionService;
    private final ConsoleOrigin consoleOrigin;
    private final ConsoleCookie consoleCookie;
    private final LoginTokens loginTokens;
    private final UserService userService;
    private final LoginLogService loginLogService;
    private final Props props;
    private final RequestCache requestCache = new HttpSessionRequestCache();
    /**
     * 前台安全链不会自动保存登录状态（Spring Security 6 默认 requireExplicitSave），须显式存入会话
     */
    private final SecurityContextRepository securityContextRepository = new HttpSessionSecurityContextRepository();

    public ExternalLoginService(LoginSessionService loginSessionService, ConsoleCookie consoleCookie,
                                LoginTokens loginTokens, UserService userService, LoginLogService loginLogService,
                                Props props, ConsoleOrigin consoleOrigin) {
        this.loginSessionService = loginSessionService;
        this.consoleOrigin = consoleOrigin;
        this.consoleCookie = consoleCookie;
        this.loginTokens = loginTokens;
        this.userService = userService;
        this.loginLogService = loginLogService;
        this.props = props;
    }

    /**
     * 把用户登录到网站前台并跳转。
     * <p>
     * 账号不是正常状态（未激活、已锁定、已注销）时记一条登录失败日志，回到前台登录页。正常时换会话编号（防会话固定）、
     * 存入登录状态、更新最后登录时间和 IP、记一条登录成功日志，然后依次转到：因为要登录而被带到登录页之前要打开的页面；
     * {@code targetUrl}（只接受本站路径和主机名与本次请求相同的完整地址，见 {@link #sameHostUrl}）；网站首页。
     *
     * @param user      已经认证的本站用户
     * @param method    登录方式，如 {@code oidc}、{@code cas}，作为登录凭据的说明保存在登录状态里
     * @param targetUrl 登录后的去向，可为空
     */
    public void loginMember(User user, String method, HttpServletRequest request, HttpServletResponse response,
                            @Nullable String targetUrl) throws IOException {
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        // 不抛认证异常：那样安全过滤器会把这次回调存为登录后的去向，同一会话随后登录时又跳回这个已经用过的回调
        if (user.isDisabled()) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip, LoginLog.disabledStatus(user));
            requestCache.removeRequest(request, response);
            Servlets.sendRedirect(request, response, MEMBER_LOGIN_URL);
            return;
        }
        signInMember(user, method, request, response);
        userService.loginSuccess(user.getId(), ip);
        loginLogService.loginSuccess(user.getId(), user.getUsername(), ip);

        SavedRequest savedRequest = requestCache.getRequest(request, response);
        requestCache.removeRequest(request, response);
        if (savedRequest != null) {
            Servlets.sendRedirect(request, response, savedRequest.getRedirectUrl());
            return;
        }
        String target = sameHostUrl(request, targetUrl);
        Servlets.sendRedirect(request, response, target != null ? target : MEMBER_SUCCESS_URL);
    }

    /**
     * 只把登录状态存入会话：换会话编号，存入 {@link PreAuthenticatedAuthenticationToken}，并记下账号此刻的登录代次
     * （口令改过之后这个会话随即失效，见 {@link SiteSessionGuard}）。不检查账号状态，不记日志，不跳转。
     * 自己处理状态检查和跳转时使用；一般用 {@link #loginMember}。
     */
    public void signInMember(User user, String method, HttpServletRequest request, HttpServletResponse response) {
        // 先换会话编号（防会话固定），再把登录状态存入会话
        if (request.getSession(false) != null) {
            request.changeSessionId();
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new PreAuthenticatedAuthenticationToken(
                user.getUsername(), method, user.getAuthorities()));
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
        request.getSession(true);
        SiteSessionGuard.bind(request, user);
    }

    /**
     * 把用户登录到控制台并跳转。
     * <p>
     * 账号不是正常状态时记一条登录失败日志、答复 403；账号没有后台角色时答复 403。正常时开一个控制台会话，
     * 更新最后登录时间和 IP、记一条登录成功日志，把会话凭据写入 HttpOnly 的会话 Cookie（与控制台登录接口写的相同，
     * 页面里的脚本读不到），转到 {@code ujcms.external-login.console-url}
     * （默认 {@code /cp/}）；{@code redirect} 是本站路径时，转到控制台的这个路由。
     * <p>
     * 设置了控制台地址（{@code ujcms.security.console-origin}）时，这个方法只在控制台地址上有效：会话 Cookie 写在哪个主机名下，
     * 浏览器就只把它发回哪个主机名，而别的地址上控制台和后台接口并不存在。请求不是访问控制台地址的，答复 404、不建立会话，
     * 并在日志里写明原因——认证中心登记的回调地址要用控制台地址（docs/spec/console-origin/plan.md C10）。
     *
     * @param user     已经认证的本站用户
     * @param method   登录方式，如 {@code oidc}、{@code cas}
     * @param redirect 登录后要打开的控制台路由，如 {@code /content/article}，可为空
     */
    public void loginConsole(User user, String method, HttpServletRequest request, HttpServletResponse response,
                             @Nullable String redirect) throws IOException {
        if (consoleOrigin.isConfigured() && !consoleOrigin.matches(request)) {
            logger.warn("External console login refused: the request did not arrive on the console address "
                    + "(ujcms.security.console-origin). Register the callback URL on the console address. Host: {}",
                    StringUtils.left(request.getHeader(HttpHeaders.HOST), 200));
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        if (user.isDisabled()) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip, LoginLog.disabledStatus(user));
            response.sendError(HttpServletResponse.SC_FORBIDDEN,
                    Servlets.getMessage(request, disabledMessage(user)));
            return;
        }
        if (!user.hasBackendAccess()) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN,
                    Servlets.getMessage(request, "error.noBackendAccess"));
            return;
        }
        // 同时登录数已达上限、且设置为拒绝新的登录
        if (!loginSessionService.admits(user.getId(), LoginSession.TYPE_CONSOLE)) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip, LoginLog.STATUS_SESSION_LIMIT);
            response.sendError(HttpServletResponse.SC_FORBIDDEN,
                    Servlets.getMessage(request, "error.sessionLimitReached",
                            String.valueOf(loginSessionService.sessionLimit())));
            return;
        }
        userService.loginSuccess(user.getId(), ip);
        loginLogService.loginSuccess(user.getId(), user.getUsername(), ip);
        LoginSessionService.Opened opened = loginSessionService.openConsole(user, sessionMethod(method), ip,
                request.getHeader(HttpHeaders.USER_AGENT));
        consoleCookie.write(request, response, LoginTokens.consoleValue(opened.session().getId(), opened.secret()));
        response.sendRedirect(consoleTarget(request, redirect));
    }

    /**
     * 让用户登录到应用（前后端分离的网站、App、小程序）：开一个应用会话，返回与登录接口相同的一对令牌，由调用方交给客户端。
     * <p>
     * 账号不是正常状态、或同时登录数已达上限而安全设置为拒绝新的登录时，记一条登录失败日志并抛出 403（提示文字即原因）。
     * 正常时更新最后登录时间和 IP、记一条登录成功日志。不检查后台角色：应用的令牌本来就调用不了后台接口。
     * 与另外两个方法不同，它不写 Cookie、不跳转，可以在任何地址上调用。
     *
     * @param user    已经认证的本站用户
     * @param method  登录方式，如 {@code oidc}、{@code cas}
     * @param browser 客户端是不是浏览器里的网站。是：闲置超过访问令牌的有效期（默认 30 分钟）即须重新登录；
     *                不是（App、小程序）：闲置期限按天计（{@code jwt.refresh-auth-expires}，默认 30 天）
     * @return 访问令牌和刷新令牌
     */
    public LoginTokens.Pair loginApp(User user, String method, boolean browser, HttpServletRequest request) {
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        if (user.isDisabled()) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip, LoginLog.disabledStatus(user));
            throw new Http403Exception(disabledMessage(user));
        }
        if (!loginSessionService.admits(user.getId(), LoginSession.TYPE_APP)) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip, LoginLog.STATUS_SESSION_LIMIT);
            throw new Http403Exception("error.sessionLimitReached",
                    String.valueOf(loginSessionService.sessionLimit()));
        }
        userService.loginSuccess(user.getId(), ip);
        loginLogService.loginSuccess(user.getId(), user.getUsername(), ip);
        LoginSession session = loginSessionService.openApp(user, sessionMethod(method), browser, ip,
                request.getHeader(HttpHeaders.USER_AGENT));
        return loginTokens.pair(session);
    }

    /**
     * 记入登录会话的登录方式：外部登录的名称，截到列宽
     */
    private static String sessionMethod(String method) {
        return method.length() > METHOD_MAX ? method.substring(0, METHOD_MAX) : method;
    }

    private static final int METHOD_MAX = 30;

    /**
     * 控制台的地址：{@code ujcms.external-login.console-url}，{@code /} 开头时加上下文路径；{@code redirect} 是本站路径时接在
     * {@code #} 后面（控制台使用 hash 路由）。
     */
    String consoleTarget(HttpServletRequest request, @Nullable String redirect) {
        String base = props.getExternalLogin().getConsoleUrl();
        if (base.startsWith("/") && !base.startsWith("//")) {
            base = request.getContextPath() + base;
        }
        String route = localPath(redirect);
        return route != null ? base + "#" + route : base;
    }

    private static String disabledMessage(User user) {
        if (user.isUnactivated()) {
            return "error.userUnactivated";
        }
        if (user.isLocked()) {
            return "error.userLocked";
        }
        if (user.isCancelled()) {
            return "error.userCancelled";
        }
        return "error.userDisabled";
    }

    /**
     * 只接受本站路径：{@code /} 开头，且不是 {@code //}、{@code /\} 开头（浏览器把它们当作另一个站点），不含控制字符。
     * 否则返回 {@code null}。登录后的去向一律先经过它，否则这个参数就是一个借本站域名跳往任意网站的入口。
     * <p>
     * 控制字符一律不收，不只是换行：浏览器解析地址之前会把制表符和换行<b>删掉</b>，{@code /<制表符>/evil.example}
     * 到了浏览器那里就是 {@code //evil.example}。程序发出的跳转是相对地址（{@code use-relative-redirects}），
     * 写进 {@code Location} 的就是这个值本身。
     */
    @Nullable
    public static String localPath(@Nullable String url) {
        if (StringUtils.isBlank(url) || !url.startsWith("/") || url.startsWith("//")
                || url.startsWith("/\\") || url.chars().anyMatch(c -> c < 0x20 || c == 0x7F)) {
            return null;
        }
        return url;
    }

    /**
     * 本站地址：本站路径（见 {@link #localPath}），或主机名与当前请求相同的 {@code http}、{@code https} 完整地址。
     * 其它地址返回 {@code null}。
     */
    @Nullable
    public static String sameHostUrl(HttpServletRequest request, @Nullable String url) {
        String local = localPath(url);
        if (local != null) {
            return local;
        }
        if (StringUtils.isBlank(url) || StringUtils.containsAny(url, '\r', '\n', '\\')) {
            return null;
        }
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                return null;
            }
            if (uri.getRawUserInfo() != null || !request.getServerName().equalsIgnoreCase(uri.getHost())) {
                return null;
            }
            return url;
        } catch (URISyntaxException e) {
            return null;
        }
    }
}
