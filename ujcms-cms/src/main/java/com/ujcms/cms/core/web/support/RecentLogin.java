package com.ujcms.cms.core.web.support;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 敏感操作：要求在再次验证的窗口之内（{@code ujcms.security.confirm-window-minutes}，默认 30 分钟）验证过口令，
 * 否则 {@link BackendInterceptor} 抛出 {@link RecentLoginRequiredException}，控制台弹出口令框，验证后重试
 * （docs/spec/login-session/plan.md D9）。
 * <p>
 * 标在能把“借用一次已登录的会话”变成长期控制的操作上：给别人重置口令、分配角色和权限、修改安全设置、
 * 在模板和文件管理中写文件、恢复备份、生成密钥。注入到页面里的脚本可以借已登录的会话发请求，却拿不到口令。
 * 标了哪些操作由 {@code RecentLoginGuardTest} 固定。
 *
 * @author PONY
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RecentLogin {
}
