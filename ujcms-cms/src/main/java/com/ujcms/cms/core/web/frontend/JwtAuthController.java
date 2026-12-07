package com.ujcms.cms.core.web.frontend;

import com.ujcms.cms.core.component.ExternalLoginService;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.SiteSessionGuard;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.web.support.FrontendController;
import com.ujcms.common.web.Servlets;
import com.ujcms.common.web.exception.Http400Exception;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;

/**
 * 把控制台的登录状态带到前台：控制台预览未发布的文章时，凭前台登录码在前台以同一用户建立会话，再转到文章页。
 * <p>
 * 登录码由控制台向 {@code POST /api/backend/core/personal/front-login-code} 取得，是一个只用一次的随机数
 * （{@link LoginSessionService#mintHandoff}）：它出现在地址里，会进访问日志和浏览器历史，控制台的会话凭据不能放在这里。
 * 登录码用过即作废，签发它的控制台会话已经结束时也不算数。地址里的 {@code jwt} 是历史名称。
 * <p>
 * 这样建立的前台会话记着签发登录码的控制台会话（{@link SiteSessionGuard#bindConsole}）：在前台预览没有发布的内容只认
 * 这种会话，不认前台登录页的登录（{@code PreviewTrust}）。
 * <p>
 * 会话编号随之更换（防会话固定）；转去的地址只接受本站路径和主机名与本次请求相同的地址，其它地址转到网站首页
 * （否则这里就是一个借本站域名跳往任意网站的入口）。这一步不是登录，不记登录日志。
 *
 * @author PONY
 */
@FrontendController("frontendJwtAuthController")
@RequestMapping
public class JwtAuthController {
    private final LoginSessionService loginSessionService;
    private final UserService userService;
    private final ExternalLoginService externalLoginService;

    public JwtAuthController(LoginSessionService loginSessionService, UserService userService,
                             ExternalLoginService externalLoginService) {
        this.loginSessionService = loginSessionService;
        this.userService = userService;
        this.externalLoginService = externalLoginService;
    }

    /**
     * @param site 不使用，只为解析站点：子目录站点的文章从 {@code /{子目录}/auth/jwt/login} 进来，
     *             子目录不是一个站点的（404）或站点已关闭时在用掉登录码之前拒绝
     */
    @GetMapping("/auth/jwt/login")
    public void authorize(Site site, @RequestParam("code") String code,
                          @RequestParam(name = "redirectUri", required = false) @Nullable String redirectUri,
                          HttpServletRequest request, HttpServletResponse response) throws IOException {
        LoginSession session = loginSessionService.consumeHandoff(code);
        if (session == null) {
            throw new Http400Exception("login code is invalid, expired or already used");
        }
        User user = userService.select(session.getUserId());
        if (user == null || user.isDisabled()) {
            throw new Http400Exception("user not found or user is disabled");
        }
        externalLoginService.signInMember(user, "console", request, response);
        // 记下这个会话是哪一个控制台登录带来的：预览没有发布的内容只认这样的会话，并且随那个控制台登录一起结束
        SiteSessionGuard.bindConsole(request, session.getId());
        String target = ExternalLoginService.sameHostUrl(request, redirectUri);
        Servlets.sendRedirect(request, response, target != null ? target : ExternalLoginService.MEMBER_SUCCESS_URL);
    }
}
