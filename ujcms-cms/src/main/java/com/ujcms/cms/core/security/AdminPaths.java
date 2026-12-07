package com.ujcms.cms.core.security;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 管理后台受限路径判定，供管理终端访问控制类过滤器（IP 白名单、时段限制）共享，避免前缀定义漂移。
 *
 * <p><strong>可靠边界是 {@link #BACKEND_API_PREFIX}</strong>：后台接口前缀固定且始终经过应用（即便前后端分离、
 * nginx 反代，接口仍代理到应用），所有后台数据/操作都经此。{@link #CP_PREFIX} 为控制台静态目录，路径可被改名、
 * 也常由 nginx 独立托管而不经过应用，故仅作同域默认部署下的补强（详见 docs/guide/ops/level3-compliance.zh.md 的“管理终端 IP 白名单”一节）。
 *
 * <p>判定用的是去掉部署路径之后的路径（{@link #isProtected(HttpServletRequest)}）：部署在子路径（如 {@code /ujcms}）下时
 * {@code getRequestURI()} 带着部署路径；开启 {@code server.forward-headers-strategy: framework} 时，访客自带的
 * {@code X-Forwarded-Prefix} 会同时改写 {@code getRequestURI()} 与 {@code getContextPath()}。两者相减后的路径与容器解析出的
 * Servlet 路径都要判定，任何一种写法落在后台路径下即受限。
 *
 * @author PONY
 */
final class AdminPaths {
    /** 控制台静态资源前缀（同域部署时由应用提供；改名或 nginx 独立托管时需在网关另行限制）。 */
    static final String CP_PREFIX = "/cp/";
    /** 后台接口前缀（始终经由应用，是可靠的管理终端访问控制边界）。 */
    static final String BACKEND_API_PREFIX = "/api/backend/";
    /** 控制台登录接口前缀：不在白名单内、不在访问时段内的终端连口令都不让试（docs/spec/login-session/plan.md D3）。 */
    static final String CONSOLE_AUTH_PREFIX = "/api/auth/console/";

    /**
     * 请求是否为受限后台路径。按部署路径之内的路径判定（原始写法与容器解析后的 Servlet 路径都看）；
     * 无法解析的写法按受限处理（过滤器只挂在后台路径上，宁可多查）。
     */
    static boolean isProtected(HttpServletRequest request) {
        for (String path : ThemeSourceGuardFilter.candidatePaths(request)) {
            if (path == null || isProtected(path) || isProtected(path + "/")) {
                return true;
            }
        }
        return false;
    }

    /** 是否为受限后台路径（{@code /cp/**}、{@code /api/backend/**} 或 {@code /api/auth/console/**}）。 */
    static boolean isProtected(String path) {
        return path != null && (path.startsWith(CP_PREFIX) || path.startsWith(BACKEND_API_PREFIX)
                || path.startsWith(CONSOLE_AUTH_PREFIX));
    }

    private AdminPaths() {
        throw new IllegalStateException("Utility class");
    }
}
