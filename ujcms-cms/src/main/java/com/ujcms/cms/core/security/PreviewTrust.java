package com.ujcms.cms.core.security;

import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.LoginSessionService;
import jakarta.servlet.http.HttpServletRequest;

/**
 * 前台请求的身份能不能行使后台账号的预览权（docs/spec/security-review-2026-11/plan.md D10）。
 * <p>
 * 在前台看没有发布的内容——文章的“前台预览”、页面构成的草稿、还没有启用的主题——是后台的权限。控制台和登录接口的登录
 * 执行双因子验证、首次登录强制改密、口令有效期、闲置与最长时限、同时登录数。前台的网站会话没有闲置与最长时限，不计入
 * 同时登录数；它还可以由“记住我”、第三方登录、单点登录建立，这几种都不做双因子验证（前台登录页的表单登录自
 * 2026-11-25 起执行双因子验证、强制改密和口令有效期，但会话建立之后与另外几种没有分别）。所以后台账号凭网站会话在前台
 * 只是一名会员：否则开启双因子验证之后，凭一个“记住我”的 Cookie 或者绑定的第三方账号，就能读到这个账号权限之内
 * 所有没有发布的文章。
 * <p>
 * 预览权只认三种身份：
 * <ul>
 * <li>{@code /api} 通道的登录会话（控制台会话、应用会话）；</li>
 * <li>控制台签发的预览令牌（{@link PreviewAuthFilter} 验过），且令牌的主人就是当前用户；</li>
 * <li>控制台的“前台预览”凭前台登录码带到前台的会话（{@link SiteSessionGuard#bindConsole}），且那个控制台登录还在：
 * 控制台退出、超时、被强制下线之后，它带到前台的预览权随之结束。</li>
 * </ul>
 * 模板出错时的错误详情不在此列：它按“是不是后台用户”显示（{@code ErrorDisclosure}），后台账号在前台登录页登录后调试模板
 * 是手册里写明的用法。
 *
 * <p>
 * 不是 Spring Bean：由声明前台拦截器的配置类用延迟解析的 {@code LoginSessionService} 创建（直接注入会成环）。
 *
 * @author PONY
 */
public class PreviewTrust {
    private final LoginSessionService loginSessionService;

    public PreviewTrust(LoginSessionService loginSessionService) {
        this.loginSessionService = loginSessionService;
    }

    /**
     * @param user 这个请求的当前用户
     */
    public boolean covers(HttpServletRequest request, User user) {
        if (LoginSessions.session(request) != null) {
            return true;
        }
        if (user.getUsername().equals(PreviewAuthFilter.subject(request))) {
            return true;
        }
        Long consoleSessionId = SiteSessionGuard.consoleSessionId(request, user);
        return consoleSessionId != null && loginSessionService.isLiveConsole(consoleSessionId, user.getId());
    }
}
