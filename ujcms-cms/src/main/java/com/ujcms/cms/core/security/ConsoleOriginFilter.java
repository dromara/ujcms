package com.ujcms.cms.core.security;

import com.ujcms.cms.core.security.UploadSandboxFilter.SandboxResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 把控制台限制在它自己的访问地址之下（{@link ConsoleOrigin}，docs/spec/console-origin/plan.md）。没有配置
 * {@code ujcms.security.console-origin} 时不做任何事。配置之后：
 * <ul>
 *   <li><b>别的地址</b>（前台网站的域名）：{@code /cp/**}、{@code /api/backend/**}、{@code /api/auth/console/**} 答复 404，
 *       与不存在一样。管理员不可能在前台的域名下登录控制台，控制台的会话 Cookie 也就不会出现在那个域名下。</li>
 *   <li><b>控制台地址</b>：{@code /} 转到 {@code /cp/}；{@code /cp/} 之外的页面类响应（HTML、SVG、XML）在沙箱里打开，
 *       文档的来源是一个独立的匿名来源。这个地址同样由本程序应答，前台的页面、上传的文件在这里也打得开——
 *       不加沙箱的话，把管理员引到“控制台地址 + 文章路径”就又与控制台同源了。图片、样式、脚本文件、接口的 JSON 不受影响，
 *       控制台照常用它们。</li>
 * </ul>
 * 这不是网络层的访问控制：谁能连到控制台地址由防火墙、反向代理和管理终端 IP 白名单决定。这里管的是浏览器里的来源。
 *
 * @author PONY
 */
public class ConsoleOriginFilter extends OncePerRequestFilter {
    private static final String CP_PREFIX = AdminPaths.CP_PREFIX;

    private final ConsoleOrigin consoleOrigin;

    public ConsoleOriginFilter(ConsoleOrigin consoleOrigin) {
        this.consoleOrigin = consoleOrigin;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !consoleOrigin.isConfigured();
    }

    /**
     * 错误页同样要处理：容器换错误页时用的是原来的响应对象，不经过这里包的那一层
     */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!consoleOrigin.matches(request)) {
            if (AdminPaths.isProtected(request)) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            chain.doFilter(request, response);
            return;
        }
        if (isRoot(request)) {
            response.sendRedirect(request.getContextPath() + CP_PREFIX);
            return;
        }
        if (isConsolePage(request)) {
            chain.doFilter(request, response);
            return;
        }
        response.setHeader("X-Content-Type-Options", "nosniff");
        chain.doFilter(request, new SandboxResponse(response));
    }

    private static boolean isRoot(HttpServletRequest request) {
        for (String path : ThemeSourceGuardFilter.candidatePaths(request)) {
            if (!"/".equals(path)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 请求的是控制台自己的文件。每一种路径写法都落在 {@code /cp/} 之下才算：有一种写法不是，就按“别的页面”加沙箱——
     * 多加沙箱只是那个页面的脚本用不了登录状态，漏加才是问题
     */
    private static boolean isConsolePage(HttpServletRequest request) {
        for (String path : ThemeSourceGuardFilter.candidatePaths(request)) {
            if (path == null || !(path.startsWith(CP_PREFIX) || (path + "/").equals(CP_PREFIX))) {
                return false;
            }
        }
        return true;
    }
}
