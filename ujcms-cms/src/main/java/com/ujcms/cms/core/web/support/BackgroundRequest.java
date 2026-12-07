package com.ujcms.cms.core.web.support;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 由控制台的定时器自动调用的接口（未读消息数、系统监控的刷新、任务进度等）。这类请求照常校验登录会话，
 * 但不算用户的操作，不把闲置到期时间往后推（docs/spec/login-session/plan.md D8）。
 * <p>
 * 标在服务端而不是由控制台在请求里声明：漏标一个定时请求，闲置超时就永远不会发生，而这正是测评时要验证的。
 * 新增一个由定时器调用的后台接口时加上它。
 *
 * @author PONY
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface BackgroundRequest {
}
