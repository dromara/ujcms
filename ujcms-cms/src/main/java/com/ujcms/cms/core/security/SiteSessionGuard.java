package com.ujcms.cms.core.security;

import com.ujcms.cms.core.domain.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 前台网站的会话与账号的登录代次（docs/spec/login-session/plan.md D6）。
 * <p>
 * 前台登录页、第三方登录、单点登录、“记住我”建立的是服务器会话（{@code JSESSIONID}），不在登录会话表里。
 * 每个账号有一个登录代次（{@code ujcms_user.token_version_}）：登录时把当时的代次记在会话里，之后每个请求比对；
 * 修改或重置口令、结束全部登录时代次加一（{@code UserService#endAllLogins}），此前建立的前台会话在下一个请求失效。
 * <p>
 * 会话里还没有记代次的（“记住我”自动登录的那一个请求、升级之前建立的会话），在第一次比对时记上当前的代次：
 * 代次加一的同时“记住我”的令牌已被删除，之后不会再有凭旧令牌自动登录的会话。
 * 凭预览令牌的请求没有登录会话可言，没有服务器会话时不比对。
 * <p>
 * 会话里还记着登录的是哪个账号（用户 ID）。会话里的登录状态只有用户名，每个请求按用户名取用户：用户名改掉、
 * 账号注销之后，原来的用户名可以被别人注册，不记 ID 的话，原账号留下的会话就成了新账号的登录
 * （两个账号的登录代次多半都是 0，光比代次分不出来）。
 * <p>
 * 控制台的“前台预览”带过来的会话还记着是哪一个控制台登录带来的（{@link #bindConsole}）。前台登录页、“记住我”、
 * 第三方登录建立的会话没有这一项：网站会话没有控制台的闲置与最长时限，“记住我”和第三方登录也不做双因子验证，
 * 后台账号凭这样的会话在前台只是一名会员，看不了没有发布的内容（{@link ConsoleVouch}）。
 *
 * @author PONY
 */
public final class SiteSessionGuard {
    /**
     * 会话属性：登录时账号的登录代次
     */
    static final String EPOCH_ATTRIBUTE = "ujcms.loginEpoch";
    /**
     * 会话属性：登录的账号（用户 ID）
     */
    static final String USER_ATTRIBUTE = "ujcms.loginUserId";
    /**
     * 会话属性：把这个会话带到前台来的控制台登录（登录会话 ID）
     */
    static final String CONSOLE_ATTRIBUTE = "ujcms.consoleSessionId";

    /**
     * 把登录的账号和它当前的登录代次记进会话。登录成功、会话已经建立之后调用
     */
    public static void bind(HttpServletRequest request, User user) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.setAttribute(USER_ATTRIBUTE, user.getId());
            session.setAttribute(EPOCH_ATTRIBUTE, user.getTokenVersion());
            // 这是一次新的登录：换会话编号时属性原样保留，上一次登录留下的控制台来历不能跟着过来
            session.removeAttribute(CONSOLE_ATTRIBUTE);
        }
    }

    /**
     * 记下这个会话是哪一个控制台登录带到前台来的。在 {@link #bind} 之后调用
     *
     * @param consoleSessionId 控制台登录会话的 ID
     */
    public static void bindConsole(HttpServletRequest request, Long consoleSessionId) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.setAttribute(CONSOLE_ATTRIBUTE, consoleSessionId);
        }
    }

    /**
     * 把这个会话带到前台来的控制台登录。会话不是控制台带来的、或登录的不是这个账号时返回 {@code null}
     */
    @Nullable
    public static Long consoleSessionId(HttpServletRequest request, User user) {
        HttpSession session = request.getSession(false);
        if (session == null || !user.getId().equals(session.getAttribute(USER_ATTRIBUTE))) {
            return null;
        }
        return session.getAttribute(CONSOLE_ATTRIBUTE) instanceof Long id ? id : null;
    }

    /**
     * 会话里的登录是否仍然有效。失效时销毁会话、清除这个请求的登录状态，调用方按未登录处理
     *
     * @param user 会话里登录的用户（按用户名刚从库里取出的）
     */
    public static boolean isCurrent(HttpServletRequest request, User user) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return true;
        }
        Object userId = session.getAttribute(USER_ATTRIBUTE);
        Object epoch = session.getAttribute(EPOCH_ATTRIBUTE);
        if (userId == null) {
            session.setAttribute(USER_ATTRIBUTE, user.getId());
        }
        if (epoch == null) {
            session.setAttribute(EPOCH_ATTRIBUTE, user.getTokenVersion());
        }
        // 按用户名取到的已经是另一个账号（原账号改了用户名或已注销，用户名被重新注册），或登录代次变了
        boolean sameUser = userId == null || userId.equals(user.getId());
        boolean sameEpoch = epoch == null || epoch.equals(user.getTokenVersion());
        if (sameUser && sameEpoch) {
            return true;
        }
        session.invalidate();
        SecurityContextHolder.clearContext();
        return false;
    }

    private SiteSessionGuard() {
        throw new IllegalStateException("Utility class");
    }
}
