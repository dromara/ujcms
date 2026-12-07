package com.ujcms.cms.core.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * 上传目录里的页面类文件在沙箱里打开：上传存储路径（默认 {@code /uploads}）下的文件由程序以静态资源发出，与控制台同源。
 * 其中的 HTML、SVG、XML 被浏览器当作页面打开时，里面的脚本能以打开者的身份调用接口：控制台的会话 Cookie 脚本读不到（HttpOnly），
 * 但同源的请求会带上它，控制台的请求头脚本也加得上。
 * 上传接口不接受这些类型，但文件管理（<b>文件 → 上传文件</b>）可以放进来，运维人员也可能从上传黑名单里去掉 svg。
 *
 * <p>这里不拒绝任何文件，只在响应上加 {@code Content-Security-Policy: sandbox …}（不含 {@code allow-same-origin}）：
 * 页面照常显示，脚本、表单、链接照常可用，但文档的来源变成一个独立的匿名来源——读不到本站的 Cookie 和本地存储，
 * 向本站发出的请求按跨源处理。需要以本站身份运行的页面应放在 HTML 文件或模板里，不放在上传目录里。
 *
 * <p><b>按响应的内容类型判断，不按扩展名</b>：浏览器按 {@code Content-Type} 决定是否当作页面，文件名的各种写法
 * （大小写、结尾的点和空格）不影响判断；同时加 {@code X-Content-Type-Options: nosniff}，没有内容类型或类型不是页面的文件，
 * 浏览器不会自行猜成页面。图片、音视频、PDF、Office 文档等不带沙箱（Chrome 不在沙箱里显示 PDF）。
 *
 * <p>只对由程序发出的文件有效：上传目录由 Nginx 直接提供访问，或上传存储点是对象存储并挂在本站域名下时，需要在那一侧加
 * 同样的响应头（《运维手册》“Nginx 反向代理”）；对象存储用自己的域名访问时本来就不同源。
 *
 * @author PONY
 */
public class UploadSandboxFilter extends OncePerRequestFilter {
    /**
     * 沙箱策略。不含 {@code allow-same-origin}（这是全部目的）；也不含 {@code allow-top-navigation}、
     * {@code allow-modals}。{@code allow-popups-to-escape-sandbox}：页面里在新窗口打开的本站链接不带着沙箱，否则打开的
     * 是没有登录状态的页面
     */
    static final String SANDBOX = "sandbox allow-scripts allow-forms allow-popups allow-popups-to-escape-sandbox";
    static final String CSP = "Content-Security-Policy";
    private static final String CONTENT_TYPE = "Content-Type";

    private final Supplier<List<String>> roots;

    /**
     * @param roots 上传文件所在的路径（程序静态文件目录内的路径，如 {@code /uploads}）；每个请求取一次，须足够轻。
     *              不在程序目录内的（{@code file:} 前缀等）、空的和根目录忽略
     */
    public UploadSandboxFilter(Supplier<List<String>> roots) {
        this.roots = roots;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (!isUpload(ThemeSourceGuardFilter.candidatePaths(request), roots.get())) {
            chain.doFilter(request, response);
            return;
        }
        response.setHeader("X-Content-Type-Options", "nosniff");
        chain.doFilter(request, new SandboxResponse(response));
    }

    /** 任何一种路径写法落在上传路径下，就按上传文件处理：多加一个响应头没有坏处，漏加才有 */
    static boolean isUpload(Collection<String> paths, @Nullable List<String> roots) {
        if (roots == null) {
            return false;
        }
        for (String root : roots) {
            String normalized = ThemeSourceGuardFilter.normalizeRoot(root);
            if (normalized == null) {
                continue;
            }
            for (String path : paths) {
                if (path != null && (path.equals(normalized) || path.startsWith(normalized + "/"))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 浏览器会把这种内容类型当作页面打开并执行其中的脚本：HTML、XHTML、SVG 和各种 XML（XML 可以带 XSLT，也可以是 XHTML）。
     * 按子类型精确判断：Office 文档的类型名里也有 xml 字样（{@code …openxmlformats…}），它们是下载的文件，不是页面
     */
    static boolean isDocument(@Nullable String contentType) {
        if (contentType == null) {
            return false;
        }
        String type = StringUtils.substringBefore(contentType, ";").trim().toLowerCase(Locale.ROOT);
        String subtype = StringUtils.substringAfter(type, "/");
        return "html".equals(subtype) || "xml".equals(subtype) || subtype.endsWith("+xml");
    }

    /** 置内容类型时，是页面类型就加上沙箱响应头 */
    static final class SandboxResponse extends HttpServletResponseWrapper {
        SandboxResponse(HttpServletResponse response) {
            super(response);
        }

        private void sandboxIfDocument(@Nullable String contentType) {
            if (isDocument(contentType)) {
                super.setHeader(CSP, SANDBOX);
            }
        }

        @Override
        public void setContentType(String type) {
            sandboxIfDocument(type);
            super.setContentType(type);
        }

        @Override
        public void setHeader(String name, String value) {
            if (CONTENT_TYPE.equalsIgnoreCase(name)) {
                sandboxIfDocument(value);
            }
            super.setHeader(name, value);
        }

        @Override
        public void addHeader(String name, String value) {
            if (CONTENT_TYPE.equalsIgnoreCase(name)) {
                sandboxIfDocument(value);
            }
            super.addHeader(name, value);
        }
    }
}
