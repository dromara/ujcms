package com.ujcms.cms.core.security;

import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.User;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;

/**
 * 认证过滤器（{@link LoginSessionAuthenticationFilter}）解析出的登录会话和用户，放在请求属性里供拦截器、
 * 控制器取用：同一个请求里不必再按用户名查一次用户。
 *
 * @author PONY
 */
public final class LoginSessions {
    private static final String SESSION_ATTRIBUTE = LoginSessions.class.getName() + ".session";
    private static final String USER_ATTRIBUTE = LoginSessions.class.getName() + ".user";

    /**
     * 这个请求所凭的登录会话。匿名请求、前台会话通道的请求返回 {@code null}
     */
    @Nullable
    public static LoginSession session(HttpServletRequest request) {
        return request.getAttribute(SESSION_ATTRIBUTE) instanceof LoginSession session ? session : null;
    }

    /**
     * 登录会话的用户（可能已被停用，由调用方判断）。没有登录会话时返回 {@code null}
     */
    @Nullable
    public static User user(HttpServletRequest request) {
        return request.getAttribute(USER_ATTRIBUTE) instanceof User user ? user : null;
    }

    /**
     * 这个请求所凭的控制台会话。不是控制台会话时返回 {@code null}
     */
    @Nullable
    public static LoginSession consoleSession(HttpServletRequest request) {
        LoginSession session = session(request);
        return session != null && session.isConsole() ? session : null;
    }

    public static void set(HttpServletRequest request, LoginSession session, User user) {
        request.setAttribute(SESSION_ATTRIBUTE, session);
        request.setAttribute(USER_ATTRIBUTE, user);
    }

    private LoginSessions() {
        throw new IllegalStateException("Utility class");
    }
}
