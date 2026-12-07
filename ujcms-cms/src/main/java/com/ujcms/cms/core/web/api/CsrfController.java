package com.ujcms.cms.core.web.api;

import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 前台表单提交用的 CSRF 令牌：{@code GET /frontend/env/csrf}，主题脚本在提交前现取（docs/guide/theme/csrf.zh.md）。
 * <p>
 * 只在 {@code /frontend} 下。令牌跟着会话走，{@code /api/**} 用 JWT、不建会话、关闭了 CSRF 防护，在那里永远取不到；
 * 以前它与环境接口一起也挂在 {@code /api/env/csrf}，进了对外接口文档，调用方拿到的却总是空响应。
 *
 * @author PONY
 */
@RestController
@RequestMapping(FRONTEND_API + "/env")
public class CsrfController {
    @Nullable
    @GetMapping("/csrf")
    public CsrfToken csrf(HttpServletRequest request) {
        return (CsrfToken) request.getAttribute(CsrfToken.class.getName());
    }
}
