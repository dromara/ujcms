package com.ujcms.cms.core.security;

import com.ujcms.cms.core.support.SecurityProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * 控制台的会话 Cookie（docs/spec/login-session/plan.md D2）。
 * <ul>
 *   <li>{@code HttpOnly}：页面里的脚本读不到它。</li>
 *   <li>{@code SameSite=Strict}：别的网站发起的请求不带它。</li>
 *   <li>{@code Path=<部署路径>/api}：只随接口请求发送，不随前台页面、上传文件的请求发送，
 *       部署在子路径时也不发给同一主机上的其它应用。</li>
 *   <li>经 HTTPS 访问时（请求本身是安全的，或开启了 {@code ujcms.security.https-enabled}）加 {@code Secure}，
 *       名称为 {@code __Secure-ujcms-console}；否则为 {@code ujcms-console}。读取时只认与这次请求相符的那个名称：
 *       HTTP 下能被别人写入的不带前缀的 Cookie，在 HTTPS 下不算数。</li>
 *   <li>不设有效期：关闭浏览器即丢弃。会话什么时候结束由服务端判断，不靠 Cookie 的有效期。</li>
 * </ul>
 * 同名的 Cookie 出现两个时一律当作没有：同一主机的其它端口、兄弟子域名可以写入一个路径更具体的同名 Cookie，
 * 两个都发过来时分不清哪个是自己的。
 *
 * @author PONY
 */
@Component
public class ConsoleCookie {
    /**
     * HTTP 下的名称
     */
    public static final String NAME = "ujcms-console";
    /**
     * HTTPS 下的名称
     */
    public static final String SECURE_NAME = "__Secure-ujcms-console";
    /**
     * 控制台的请求必须带的请求头。别的网站的页面不经跨域预检发不出自定义请求头，后台接口又从不答复预检：
     * 带着它，就说明请求是同源的页面发出的（D3）
     */
    public static final String HEADER = "X-Ujcms-Console";

    private final boolean httpsEnabled;

    public ConsoleCookie(SecurityProperties securityProperties) {
        this.httpsEnabled = securityProperties.isHttpsEnabled();
    }

    public boolean isSecure(HttpServletRequest request) {
        return request.isSecure() || httpsEnabled;
    }

    public String name(HttpServletRequest request) {
        return isSecure(request) ? SECURE_NAME : NAME;
    }

    /**
     * 请求是否带着会话 Cookie（不论有效与否、有几个）
     */
    public boolean isPresent(HttpServletRequest request) {
        return count(request) > 0;
    }

    /**
     * 读取 Cookie 的值。没有、或同名的不止一个时返回 {@code null}
     */
    @Nullable
    public String read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        String name = name(request);
        String value = null;
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                if (value != null) {
                    return null;
                }
                value = cookie.getValue();
            }
        }
        return value;
    }

    private int count(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return 0;
        }
        String name = name(request);
        int count = 0;
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                count++;
            }
        }
        return count;
    }

    public void write(HttpServletRequest request, HttpServletResponse response, String value) {
        response.addHeader(HttpHeaders.SET_COOKIE, builder(request, value).build().toString());
    }

    public void clear(HttpServletRequest request, HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, builder(request, "").maxAge(0).build().toString());
    }

    private ResponseCookie.ResponseCookieBuilder builder(HttpServletRequest request, String value) {
        return ResponseCookie.from(name(request), value).path(request.getContextPath() + "/api")
                .httpOnly(true).secure(isSecure(request)).sameSite("Strict");
    }
}
