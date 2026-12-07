package com.ujcms.cms.core.security;

import jakarta.servlet.http.HttpServletRequest;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 控制台自己的访问地址（{@code ujcms.security.console-origin}，docs/spec/console-origin/plan.md）。
 * <p>
 * 默认不配置：控制台与前台网站在同一个地址下，跟以前一样。那样部署时，前台页面里的脚本（主题的脚本、没有过滤干净的用户内容）
 * 与控制台同源，能借管理员已经登录的控制台会话调用后台接口——会话 Cookie 脚本读不到，但同源的请求会带上它。
 * 配置之后控制台只在这个地址下提供，浏览器的同源策略把前台的脚本隔在外面：
 * <ul>
 *   <li>别的地址下没有控制台、没有后台接口、没有控制台登录接口，控制台的会话 Cookie 也不算数；</li>
 *   <li>这个地址下只有 {@code /cp/} 里的页面是“活”的，其余页面类的响应在沙箱里打开（来源是一个独立的匿名来源）。</li>
 * </ul>
 * 请求是不是发到控制台地址的，只看请求头 {@code Host}：页面里的脚本改不了它。不看 {@code X-Forwarded-Host}——
 * 同源的请求可以自带这个请求头，反向代理不一定覆盖它。所以反向代理要把访问的域名原样传过来
 * （Nginx：{@code proxy_set_header Host $http_host;}）。
 *
 * @author PONY
 */
public final class ConsoleOrigin {
    private static final int HTTP_PORT = 80;
    private static final int HTTPS_PORT = 443;

    private final List<Entry> entries;

    private ConsoleOrigin(List<Entry> entries) {
        this.entries = List.copyOf(entries);
    }

    /**
     * 解析配置值：逗号分隔的一个或多个来源（协议、主机名，端口不是默认端口时带上），如
     * {@code https://admin.example.com} 或 {@code http://10.1.2.3:8081}。空白表示不配置
     *
     * @throws IllegalArgumentException 写法不对：没有协议、带了路径、不是 http / https。配置错了要在启动时就停下来，
     *                                  不能悄悄当作没有配置
     */
    public static ConsoleOrigin parse(@Nullable String value) {
        List<Entry> entries = new ArrayList<>();
        for (String item : StringUtils.split(StringUtils.defaultString(value), ",")) {
            String text = item.trim();
            if (!text.isEmpty()) {
                entries.add(Entry.parse(text));
            }
        }
        return new ConsoleOrigin(entries);
    }

    /**
     * 是否配置了控制台地址
     */
    public boolean isConfigured() {
        return !entries.isEmpty();
    }

    /**
     * 这个请求是不是发到控制台地址的。没有配置时所有请求都算（控制台在每个地址下都提供）
     */
    public boolean matches(HttpServletRequest request) {
        if (entries.isEmpty()) {
            return true;
        }
        return matchesHost(request.getHeader(HttpHeaders.HOST));
    }

    boolean matchesHost(@Nullable String hostHeader) {
        LoginSessionAuthenticationFilter.HostPort host = LoginSessionAuthenticationFilter.HostPort.ofHost(hostHeader);
        if (host == null) {
            return false;
        }
        for (Entry entry : entries) {
            if (entry.matches(host)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 允许内嵌前台页面的来源，用在 {@code Content-Security-Policy: frame-ancestors} 里：控制台的可视化构建器要把
     * 前台页面放进 iframe，控制台换了地址之后它们不再同源
     */
    public String frameAncestors() {
        List<String> values = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            values.add(entry.origin());
        }
        return String.join(" ", values);
    }

    /**
     * 一个来源
     *
     * @param scheme 协议，小写
     * @param host   主机名，小写
     * @param port   端口；写的是协议的默认端口或没有写时为 -1
     */
    private record Entry(String scheme, String host, int port) {
        static Entry parse(String text) {
            URI uri;
            try {
                uri = new URI(text);
            } catch (URISyntaxException e) {
                throw new IllegalArgumentException("ujcms.security.console-origin: not an origin: " + text, e);
            }
            String scheme = StringUtils.lowerCase(uri.getScheme(), Locale.ROOT);
            boolean http = "http".equals(scheme);
            boolean plain = StringUtils.isEmpty(uri.getRawPath()) || "/".equals(uri.getRawPath());
            if (uri.getHost() == null || !(http || "https".equals(scheme)) || !plain || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || uri.getRawUserInfo() != null) {
                throw new IllegalArgumentException("ujcms.security.console-origin: expected scheme://host[:port], "
                        + "e.g. https://admin.example.com, got: " + text);
            }
            int port = uri.getPort();
            if (port == (http ? HTTP_PORT : HTTPS_PORT)) {
                port = -1;
            }
            return new Entry(scheme, uri.getHost().toLowerCase(Locale.ROOT), port);
        }

        /**
         * 主机名相同，端口也对得上。来源写了端口的，请求的 Host 必须是同一个端口——同一台机器的另一个端口是另一个来源，
         * 而 Cookie 不分端口，只有靠这里分开。来源没有写端口的（默认端口），Host 不带端口或带的是默认端口
         */
        boolean matches(LoginSessionAuthenticationFilter.HostPort request) {
            if (!host.equals(request.host())) {
                return false;
            }
            if (port != -1) {
                return request.port() == port;
            }
            return request.port() == -1 || request.port() == HTTP_PORT || request.port() == HTTPS_PORT;
        }

        String origin() {
            // IPv6 地址的主机名本身带着方括号
            return scheme + "://" + host + (port == -1 ? "" : ":" + port);
        }
    }
}
