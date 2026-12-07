package com.ujcms.cms.core.web.support;

import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.LoginSessions;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.service.OrgService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.support.Commercial;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.web.Servlets;
import com.ujcms.common.web.exception.Http401Exception;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http403Exception;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.lang.annotation.Annotation;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.ujcms.cms.core.support.Constants.DEMO_USER_ID;

/**
 * 上下文拦截器
 *
 * @author PONY
 */
public class BackendInterceptor implements HandlerInterceptor {
    private static final Logger logger = LoggerFactory.getLogger(BackendInterceptor.class);

    public BackendInterceptor(LoginSessionService loginSessionService, SiteService siteService,
                              OrgService orgService, Props props) {
        this.loginSessionService = loginSessionService;
        this.siteService = siteService;
        this.orgService = orgService;
        this.props = props;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 1、从 header 里获取站点的信息（放到sessionStorage里面，以免被其它标签页修改）
        // 2、从 域名获取站点信息（客户端无法得到当前站点的信息，不可行）
        // 3、获取默认站点（可考虑允许用户自行设置默认站点？设计稍显复杂，但基本可行）

        // 后台接口只接受控制台会话（docs/spec/login-session/plan.md D4）。应用的令牌——小程序、App、
        // 前后端分离网站登录得到的——到这里按未登录处理，不论账号有没有后台角色：发给会员侧的凭据不是后台的凭据。
        // 会话和用户已由 LoginSessionAuthenticationFilter 取出，放在请求属性里
        LoginSession session = LoginSessions.consoleSession(request);
        User user = LoginSessions.user(request);
        if (session == null || user == null) {
            throw new Http401Exception();
        }
        // 账号已被锁定、注销、禁用：会话还没到期也立即不能用
        if (user.isDisabled()) {
            throw new Http401Exception();
        }
        // 后台接口默认拒绝（backend-authorization §2）：过滤链对 /api/** 整体放行，动作级授权只靠 @PreAuthorize，
        // 漏写注解的处理方法不得落在授权之外。放在登录校验之后（匿名请求一律 401，不因注解与否而异）、
        // 上下文装配之前（抛出不留现场）；处理器身份只进日志，响应体不带内部类名。
        if (!isSecured(handler)) {
            logger.error("Backend handler without @PreAuthorize rejected: {}", handler);
            throw new Http403Exception("Backend handler is not secured by @PreAuthorize");
        }
        // 版本门（commercial-features）：留在 core 的接口只对当前版本未解锁的权限码开放时，对谁都不开放——
        // 用户的权限集合里已经滤掉了未解锁的权限码，但全部功能权限 * 不在其列，凭它仍能直接调用低版本里不包含的功能
        if (isTierLocked(handler)) {
            throw new Http403Exception("This function is not included in the current edition");
        }
        // 敏感操作：要在再次验证的窗口之内验证过口令（D9）。借用已登录会话发请求的脚本过不了这一关
        if (isRecentLoginRequired(handler) && !loginSessionService.isRecentlyAuthenticated(session)) {
            throw new RecentLoginRequiredException();
        }
        // 只有带了某些内容才敏感的接口（修改用户的邮箱、手机号码等）在处理方法里自己问，见 RecentLogins
        RecentLogins.bind(request, () -> loginSessionService.isRecentlyAuthenticated(session));
        // 记一次访问，把闲置到期时间往后推（D8）。定时器自动发出的请求不算操作：专为轮询而设的接口标了
        // @BackgroundRequest；与用户操作共用的接口，由控制台在定时发出的那一次请求上带请求头声明。
        // 这个请求头只会让会话更早超时，不会更晚，所以可以由客户端说了算。
        // 写库失败不影响这个请求：会话是有效的，最多是这一次没有记上
        if (!isBackground(handler) && request.getHeader(BACKGROUND_HEADER) == null) {
            try {
                loginSessionService.touch(session, Servlets.getRemoteAddr(request, props.getIpProxyDepth()));
            } catch (DataAccessException e) {
                logger.warn("Login session touch failed: {}", e.getMessage());
            }
        }
        Contexts.setCurrentUser(user);

        Site site = Optional.ofNullable(request.getHeader(BACKEND_SITE_HEADER)).map(BackendInterceptor::siteId)
                .map(siteService::select).orElse(null);
        // 检测是否有站点权限
        if (site != null && !orgService.canEnterSite(user, site.getOrgId())) {
            throw new SiteForbiddenException("error.siteForbidden", site.getName(), String.valueOf(site.getId()));
        }
        if (site == null) {
            site = siteService.findFirstByUserIdAndOrgId(user.getId(), user.getOrgId());
        }
        if (site == null) {
            throw new Http403Exception("error.noRelationSite", user.getOrg().getName(), String.valueOf(user.getOrgId()));
        }

        Contexts.setCurrentSite(site);
        // 演示站的演示用户只能执行 GET 请求
        if (props.isDemo()) {
            String allowedMethod = "GET";
            if (DEMO_USER_ID == user.getId() && !allowedMethod.equalsIgnoreCase(request.getMethod())) {
                // 每个被拒绝的修改请求记一行，售前从日志里数保存被拦的次数（grep 这行开头的固定文字）。
                // 403 本身不进日志：安全配置的 accessDeniedHandler 只答复状态码，错误属性只给 5xx 记日志
                logger.info("Demo account write refused: {} {}", request.getMethod(), request.getRequestURI());
                throw new DemoUserForbiddenException();
            }
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                @Nullable Exception ex) {
        Contexts.clearCurrentUser();
        Contexts.clearCurrentSite();
        Contexts.clearMobile();
    }

    /**
     * 处理方法或其所在类是否声明了 {@link PreAuthorize}。查找走完整类型层次（父类、接口、元注解），与
     * Spring Security 解析该注解的策略一致，不然接口上声明的注解会被这里误判。非 {@code @Controller}
     * 的处理器（CORS 预检、框架自动应答 OPTIONS 的 HttpOptionsHandler、静态资源等）不承载动作语义，
     * 不在本检查范围内；Spring 也只在 {@code @Controller} 类上发现处理方法。
     */
    static boolean isSecured(Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod)
                || !AnnotatedElementUtils.hasAnnotation(handlerMethod.getBeanType(), Controller.class)) {
            return true;
        }
        return AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getMethod(), PreAuthorize.class) != null
                || AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getBeanType(), PreAuthorize.class) != null;
    }

    /**
     * 处理方法或其所在类是否标了 {@link RecentLogin}
     */
    static boolean isRecentLoginRequired(Object handler) {
        return hasAnnotation(handler, RecentLogin.class);
    }

    /**
     * 处理方法或其所在类是否标了 {@link BackgroundRequest}
     */
    static boolean isBackground(Object handler) {
        return hasAnnotation(handler, BackgroundRequest.class);
    }

    private static boolean hasAnnotation(Object handler, Class<? extends Annotation> annotationType) {
        return handler instanceof HandlerMethod handlerMethod
                && (AnnotatedElementUtils.hasAnnotation(handlerMethod.getMethod(), annotationType)
                || AnnotatedElementUtils.hasAnnotation(handlerMethod.getBeanType(), annotationType));
    }

    /** {@code @PreAuthorize} 表达式里的权限码字面量。 */
    private static final Pattern AUTHORITY_LITERAL = Pattern.compile("'([^']+)'");
    /** 全部功能权限。 */
    private static final String ALL_AUTHORITY = "*";

    /**
     * 处理方法是否被当前版本锁住：它的 {@link PreAuthorize}（方法上的优先，其次类上的）点名了权限码，
     * 且除 {@code *} 以外的每一个都是当前版本未解锁的商业权限码（{@link Commercial#isUnlocked}）。
     * 有任何一个已解锁的权限码（核心权限码、{@code backend}）就不算锁住：那是各版本共用的接口。
     * 商业模块自己的接口随目录裁剪，低版本里根本不存在；这里把守的是留在 core 的那些（{@code features.yaml}
     * 的 {@code corePinned}：全站全文重建、AI 设置块、组织权限、旗舰版的站点设置块等）。
     */
    static boolean isTierLocked(Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return false;
        }
        PreAuthorize preAuthorize = AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getMethod(),
                PreAuthorize.class);
        if (preAuthorize == null) {
            preAuthorize = AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getBeanType(), PreAuthorize.class);
        }
        if (preAuthorize == null) {
            return false;
        }
        boolean named = false;
        Matcher matcher = AUTHORITY_LITERAL.matcher(preAuthorize.value());
        while (matcher.find()) {
            String authority = matcher.group(1);
            if (ALL_AUTHORITY.equals(authority)) {
                continue;
            }
            if (Commercial.isUnlocked(authority)) {
                return false;
            }
            named = true;
        }
        return named;
    }

    private final LoginSessionService loginSessionService;
    private final SiteService siteService;
    private final OrgService orgService;
    private final Props props;
    /**
     * 后台站点 Header 名称
     */
    public static final String BACKEND_SITE_HEADER = "ujcms-site-id";

    /**
     * 请求头里的站点 ID。写的不是数字是调用方的错误（400），不是服务器错误
     */
    private static Long siteId(String header) {
        try {
            return Long.valueOf(header.trim());
        } catch (NumberFormatException e) {
            throw new Http400Exception("Invalid " + BACKEND_SITE_HEADER + " header: not a number");
        }
    }
    /**
     * 定时器自动发出的请求带的请求头：这个请求不算用户的操作
     */
    public static final String BACKGROUND_HEADER = "X-Ujcms-Background";
}
