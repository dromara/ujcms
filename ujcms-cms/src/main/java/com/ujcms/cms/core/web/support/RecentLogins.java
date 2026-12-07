package com.ujcms.cms.core.web.support;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.function.BooleanSupplier;

/**
 * 按参数才需要再次验证口令的操作，在处理方法里问一句（docs/spec/login-session/plan.md D9）。
 * <p>
 * 整个接口都算敏感操作的标 {@link RecentLogin}，由 {@code BackendInterceptor} 在进入之前把关。有的接口只有带了某些内容才敏感——
 * 修改用户资料平常不算，改的是邮箱或手机号码时就是在换这个账号找回口令的通道；给没有口令的账号设置第一个口令也是。
 * 这类接口在确认了是哪种情况之后调用 {@link #require()}：结论和提示与 {@link RecentLogin} 完全相同，
 * 控制台照样弹出口令框、验证后重试。
 *
 * @author PONY
 */
public final class RecentLogins {
    private static final String ATTRIBUTE = RecentLogins.class.getName() + ".recent";

    /**
     * 登记这个请求“是否在再次验证的窗口之内”的判断。由 {@code BackendInterceptor} 在每个后台请求上调用；
     * 判断留到 {@link #require()} 时才做，平常的请求不为它多花一次
     */
    public static void bind(HttpServletRequest request, BooleanSupplier recent) {
        request.setAttribute(ATTRIBUTE, recent);
    }

    /**
     * 当前请求所凭的控制台会话须在再次验证的窗口之内。不在请求里、或没有登记过判断（不是后台接口）的，一律按“不在”处理
     *
     * @throws RecentLoginRequiredException 须先再次验证口令
     */
    public static void require() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        Object recent = attributes == null ? null : attributes.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        if (!(recent instanceof BooleanSupplier supplier) || !supplier.getAsBoolean()) {
            throw new RecentLoginRequiredException();
        }
    }

    private RecentLogins() {
        throw new IllegalStateException("Utility class");
    }
}
