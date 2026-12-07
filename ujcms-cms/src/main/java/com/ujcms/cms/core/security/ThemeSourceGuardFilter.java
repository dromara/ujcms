package com.ujcms.cms.core.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 主题源文件防护：模板存储点与主题包存储点都在程序的静态文件目录里（默认 {@code /themes}、{@code /theme-packages}），
 * 不加限制时静态资源处理器会把其中的任何文件原样发给访客——FreeMarker 模板源码、主题清单、页面清单、演示数据，
 * 乃至整个主题安装包（{@code /theme-packages/<主题>/<版本>.zip}）。付费主题因此可以被任何人从使用它的站点上取走。
 *
 * <p>浏览器真正需要直接读取的只有：
 * <ul>
 *   <li>主题目录下的公开目录（默认 {@code assets/}、{@code thumbnails/}，以及旧主题的 {@code _files/}；
 *       由 {@code ujcms.theme-public-dirs} 决定）——样式、脚本、字体、图片；</li>
 *   <li>主题目录下任意位置的图片文件——清单里的封面（{@code preview}）、截图（{@code screenshots}）
 *       和组件缩略图允许写任意相对路径。</li>
 * </ul>
 * 模板存储路径之下的其余请求、主题包存储路径之下的全部请求一律返回 404（不透露文件是否存在）。
 * 模板、清单等由程序读文件系统使用，后台的模板管理、主题安装走 {@code /api/backend/**} 接口，都不经过这里。
 *
 * <p><strong>白名单而不是黑名单</strong>：在不区分大小写的文件系统（Windows、macOS）上，{@code Templates/index.html}、
 * {@code index.html.} 这样的写法都能命中模板文件，按“禁止哪些目录或后缀”来拦是拦不全的。
 *
 * <p><strong>不依赖过滤器顺序</strong>：路径同时取自原始请求地址（Spring MVC 据此定位静态资源）和容器解析后的
 * Servlet 路径，各自去掉路径参数、解码一次、消去 {@code .} 与 {@code ..}、转小写后再判断；只要有一种写法落在受保护的
 * 路径下，就要求两种写法都通过白名单。因此即便排在 Spring Security 的防火墙之前，编码、大小写、{@code ;}、{@code //}
 * 之类的变形也绕不过去。
 *
 * <p>只对本机存储点有效：模板放在对象存储 / FTP，或用 {@code file:} 前缀放到程序目录之外并由 Nginx 等直接提供访问时，
 * 请求不经过程序，需要在那一侧做同样的限制（见 docs/guide/ops/theme-ops.zh.md）。
 *
 * @author PONY
 */
public class ThemeSourceGuardFilter extends OncePerRequestFilter {
    /** 主题目录下任意位置都可以直接访问的图片后缀（封面、截图、缩略图）。 */
    private static final Set<String> IMAGE_EXTENSIONS =
            Set.of("png", "jpg", "jpeg", "gif", "webp", "avif", "svg", "ico", "bmp");
    /** 主题目录的层数：{@code <站点ID>/<主题名>}。 */
    private static final int THEME_DIR_DEPTH = 2;

    /**
     * 受保护的两个存储路径（程序静态文件目录内的路径，如 {@code /themes}）。为 {@code null}、空或 {@code /}
     * 表示该存储点不在程序目录内（或无法判断），不做限制。
     */
    public record Roots(@Nullable String themes, @Nullable String packages) {
    }

    private final Supplier<Roots> roots;
    private final Set<String> publicDirs;

    /**
     * @param roots      当前的模板存储路径与主题包存储路径；每个请求取一次，须足够轻（配置对象有二级缓存）
     * @param publicDirs 主题目录下可直接访问的目录名，逗号分隔
     */
    public ThemeSourceGuardFilter(Supplier<Roots> roots, String publicDirs) {
        this.roots = roots;
        this.publicDirs = parsePublicDirs(publicDirs);
    }

    static Set<String> parsePublicDirs(String publicDirs) {
        Set<String> set = new HashSet<>();
        for (String token : StringUtils.split(StringUtils.defaultString(publicDirs), ",")) {
            String dir = StringUtils.strip(token.trim(), "/").toLowerCase(Locale.ROOT);
            // 只接受单级目录名：写成路径的条目匹配不到任何请求，忽略即可
            if (!dir.isEmpty() && !dir.contains("/")) {
                set.add(dir);
            }
        }
        return set;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (isBlocked(candidatePaths(request), roots.get())) {
            // 404 而不是 403：与文件不存在时的响应一致，不透露主题里有哪些文件
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        chain.doFilter(request, response);
    }

    /**
     * 同一个请求的两种路径写法（均不含部署路径）：原始请求地址、容器解析后的 Servlet 路径。
     * 无法解码的写法记为 {@code null}。
     */
    static List<String> candidatePaths(HttpServletRequest request) {
        List<String> paths = new ArrayList<>(2);
        String uri = StringUtils.defaultString(request.getRequestURI());
        String contextPath = StringUtils.defaultString(request.getContextPath());
        if (!contextPath.isEmpty() && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        paths.add(normalize(uri, true));
        String servletPath = StringUtils.defaultString(request.getServletPath())
                + StringUtils.defaultString(request.getPathInfo());
        if (!servletPath.isEmpty()) {
            // 容器已经解码过，不能再解码一次
            paths.add(normalize(servletPath, false));
        }
        return paths;
    }

    /**
     * 规范化为以 {@code /} 开头、小写、不含 {@code .} / {@code ..} / 空段的路径。
     *
     * @return 规范化后的路径；写法非法（解码失败、含控制字符、{@code ..} 越过根目录）时返回 {@code null}
     */
    @Nullable
    static String normalize(String path, boolean encoded) {
        Deque<String> segments = new ArrayDeque<>();
        for (String raw : StringUtils.splitPreserveAllTokens(path.replace('\\', '/'), '/')) {
            // 路径参数（;jsessionid=…）不参与静态资源定位
            String segment = StringUtils.substringBefore(raw, ";");
            if (encoded) {
                try {
                    segment = org.springframework.util.StringUtils.uriDecode(segment, StandardCharsets.UTF_8);
                } catch (IllegalArgumentException e) {
                    return null;
                }
            }
            // 解码后才出现的分隔符（%2F、%5C）按分隔符处理：宁可多拦，不可漏拦
            for (String part : StringUtils.splitPreserveAllTokens(segment.replace('\\', '/'), '/')) {
                if (part.chars().anyMatch(Character::isISOControl)) {
                    return null;
                }
                if (part.isEmpty() || ".".equals(part)) {
                    continue;
                }
                if ("..".equals(part)) {
                    if (segments.pollLast() == null) {
                        return null;
                    }
                    continue;
                }
                segments.addLast(part.toLowerCase(Locale.ROOT));
            }
        }
        return "/" + String.join("/", segments);
    }

    /** 是否应当拦截：任何一种写法落在受保护的存储路径下，而又不是每种写法都在白名单内。 */
    boolean isBlocked(Collection<String> paths, @Nullable Roots roots) {
        if (roots == null) {
            return false;
        }
        String themes = normalizeRoot(roots.themes());
        String packages = normalizeRoot(roots.packages());
        boolean guarded = false;
        boolean allowed = true;
        for (String path : paths) {
            if (path == null) {
                // 无法解析的写法：仅当另一种写法落在受保护路径下时才拦截
                allowed = false;
                continue;
            }
            String inTheme = relativeTo(path, themes);
            if (inTheme != null) {
                guarded = true;
                allowed &= isPublicThemeFile(inTheme);
                continue;
            }
            if (relativeTo(path, packages) != null) {
                // 主题安装包只由程序读取，没有任何文件需要对外
                guarded = true;
                allowed = false;
                continue;
            }
            // 这种写法不在受保护路径下：与另一种写法对不上时同样不放行
            allowed = false;
        }
        return guarded && !allowed;
    }

    /** 主题存储路径之下的相对路径（如 {@code 1/default/assets/css/a.css}）是否可以直接访问。 */
    boolean isPublicThemeFile(String relative) {
        String[] segments = StringUtils.split(relative, '/');
        // <站点ID>/<主题名>/ 之下才是主题文件；存储根目录下的其它内容（如 error/ 错误页模板）都不对外
        if (segments.length <= THEME_DIR_DEPTH) {
            return false;
        }
        if (segments.length > THEME_DIR_DEPTH + 1 && publicDirs.contains(segments[THEME_DIR_DEPTH])) {
            return true;
        }
        String name = segments[segments.length - 1];
        int dot = name.lastIndexOf('.');
        return dot > 0 && IMAGE_EXTENSIONS.contains(name.substring(dot + 1));
    }

    /** {@code path} 在 {@code root} 之下时返回相对路径（就是根目录本身时为空串），否则返回 {@code null}。 */
    @Nullable
    private static String relativeTo(String path, @Nullable String root) {
        if (root == null) {
            return null;
        }
        if (path.equals(root)) {
            return "";
        }
        return path.startsWith(root + "/") ? path.substring(root.length() + 1) : null;
    }

    /** 存储路径规范化；不在程序目录内（{@code file:} 前缀等）、为空或为根目录时返回 {@code null}（不限制）。 */
    @Nullable
    static String normalizeRoot(@Nullable String root) {
        if (StringUtils.isBlank(root) || root.contains(":")) {
            return null;
        }
        String normalized = normalize(root.trim(), false);
        return normalized == null || "/".equals(normalized) ? null : normalized;
    }
}
