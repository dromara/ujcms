package com.ujcms.common.web;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * 拒绝 JSP。程序不运行 JSP：以 .jsp、.jspx 结尾的地址一律答复 403，文件存在与否都一样。
 * <p>
 * 没有这道过滤器时，内嵌容器不注册 JSP Servlet（{@code server.servlet.jsp.registered: false}），这类地址落到静态资源处理，
 * 网站目录里的 JSP 文件被原样发出（源代码泄露）；部署到外部 Tomcat 时，容器自带的 JSP Servlet 会执行它（被上传的 webshell）。
 * 注册时同时拦截请求、转发和包含，程序内部转到这类地址也一样拒绝。
 *
 * @author PONY
 */
public class JspDispatcherFilter implements Filter {
    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException {
        ((HttpServletResponse) response).sendError(HttpServletResponse.SC_FORBIDDEN, "JSP Access Denied");
    }
}
