package com.ujcms.common.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.security.web.DefaultRedirectStrategy;
import org.springframework.security.web.util.UrlUtils;

import java.io.IOException;
import java.net.URI;

/**
 * 指向本服务器的绝对地址改用路径跳转（由浏览器按当前协议补全）。
 *
 * <p>登录成功后跳回原页面时，Spring Security 按程序收到的请求拼出完整地址；放在 HTTPS 反向代理之后，程序收到的是 http，
 * 跳转就成了 http://。同一主机、同一端口的地址只保留路径和参数，与 {@code server.tomcat.use-relative-redirects} 配合，
 * 不需要信任 X-Forwarded-Proto 等请求头。指向其它主机的地址原样跳转。
 */
public class SameServerRelativeRedirectStrategy extends DefaultRedirectStrategy {
    @Override
    public void sendRedirect(HttpServletRequest request, HttpServletResponse response, String url)
            throws IOException {
        String path = pathIfSameServer(request, url);
        if (path == null) {
            super.sendRedirect(request, response, url);
            return;
        }
        // 绝对地址里已含上下文路径，不再经 calculateRedirectUrl 拼接
        response.sendRedirect(response.encodeRedirectURL(path));
    }

    @Nullable
    static String pathIfSameServer(HttpServletRequest request, String url) {
        if (!UrlUtils.isAbsoluteUrl(url)) {
            return null;
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            return null;
        }
        String scheme = uri.getScheme();
        if (uri.getHost() == null || !uri.getHost().equalsIgnoreCase(request.getServerName())
                || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
            return null;
        }
        int port = uri.getPort() != -1 ? uri.getPort() : ("https".equalsIgnoreCase(scheme) ? 443 : 80);
        if (port != request.getServerPort()) {
            return null;
        }
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null) {
            path += "?" + uri.getRawQuery();
        }
        if (uri.getRawFragment() != null) {
            path += "#" + uri.getRawFragment();
        }
        return path;
    }
}
