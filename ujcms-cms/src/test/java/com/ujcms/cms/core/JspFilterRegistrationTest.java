package com.ujcms.cms.core;

import com.ujcms.common.web.JspDispatcherFilter;
import jakarta.servlet.DispatcherType;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Conditional;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * 拒绝 JSP 的过滤器总是注册，覆盖 .jsp、.jspx 的请求、转发和包含。它曾以“H2 控制台未开启”为条件，开发环境里的 devtools 默认开启
 * H2 控制台，于是只有正式环境有这道过滤器；这里钉住它不带任何条件。
 */
class JspFilterRegistrationTest {
    @Test
    void registeredForEveryJspDispatch() {
        FilterRegistrationBean<JspDispatcherFilter> reg = new SecurityConfig().jspDispatcherFilterRegistrationBean();
        assertEquals(Set.of("*.jsp", "*.jspx"), Set.copyOf(reg.getUrlPatterns()));
        assertEquals(EnumSet.of(DispatcherType.REQUEST, DispatcherType.FORWARD, DispatcherType.INCLUDE),
                reg.determineDispatcherTypes());
        assertEquals(JspDispatcherFilter.class, reg.getFilter().getClass());
    }

    @Test
    void notConditional() throws NoSuchMethodException {
        Method bean = SecurityConfig.class.getMethod("jspDispatcherFilterRegistrationBean");
        for (Annotation a : bean.getAnnotations()) {
            boolean conditional = a.annotationType().isAnnotationPresent(Conditional.class) || a instanceof Conditional;
            assertFalse(conditional, "the JSP filter must not depend on configuration: " + a);
        }
    }
}
