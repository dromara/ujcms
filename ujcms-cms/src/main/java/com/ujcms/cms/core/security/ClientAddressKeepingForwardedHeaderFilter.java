package com.ujcms.cms.core.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.web.filter.ForwardedHeaderFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 只取协议、域名、端口与路径前缀，不改访客地址的 {@link ForwardedHeaderFilter}。
 *
 * <p>{@code server.forward-headers-strategy: framework} 时 Spring Boot 注册的 {@link ForwardedHeaderFilter} 会把
 * {@code getRemoteAddr()} 换成 {@code X-Forwarded-For} 最左边的地址（或 {@code Forwarded: for=}），并对后续代码隐藏
 * {@code X-Forwarded-For}。最左边的地址由访客填写，按代理层数取地址的 {@code Servlets.getRemoteAddr} 也随之失效：
 * 登录失败限制、验证码与短信额度、投票去重、日志里的 IP 以及管理终端 IP 白名单都可以被伪造。
 *
 * <p>本过滤器沿用父类对协议、域名、端口与路径前缀的处理（{@code isSecure()}、重定向地址），但访客地址与
 * {@code X-Forwarded-For} 保持容器看到的原样，由 {@code ujcms.ip-proxy-depth} 决定取哪一个地址——
 * 设不设 {@code forward-headers-strategy}，访客 IP 的取法都一样。由 {@code SecurityConfig} 注册，替换 Spring Boot 的同名过滤器。
 *
 * @author PONY
 */
public class ClientAddressKeepingForwardedHeaderFilter extends ForwardedHeaderFilter {
    static final String X_FORWARDED_FOR = "X-Forwarded-For";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        super.doFilterInternal(request, response, (wrapped, res) ->
                filterChain.doFilter(new ClientAddressRequest((HttpServletRequest) wrapped, request), res));
    }

    /**
     * 访客地址与 {@code X-Forwarded-For} 取自原始请求，其余取自父类改写后的请求。
     */
    static class ClientAddressRequest extends HttpServletRequestWrapper {
        private final HttpServletRequest original;

        ClientAddressRequest(HttpServletRequest forwarded, HttpServletRequest original) {
            super(forwarded);
            this.original = original;
        }

        @Override
        public String getRemoteAddr() {
            return original.getRemoteAddr();
        }

        @Override
        public String getRemoteHost() {
            return original.getRemoteHost();
        }

        @Override
        public int getRemotePort() {
            return original.getRemotePort();
        }

        @Override
        @Nullable
        public String getHeader(String name) {
            return X_FORWARDED_FOR.equalsIgnoreCase(name) ? original.getHeader(name) : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return X_FORWARDED_FOR.equalsIgnoreCase(name) ? original.getHeaders(name) : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            Set<String> names = new LinkedHashSet<>(Collections.list(super.getHeaderNames()));
            if (original.getHeader(X_FORWARDED_FOR) != null) {
                names.add(X_FORWARDED_FOR);
            }
            return Collections.enumeration(names);
        }
    }
}
