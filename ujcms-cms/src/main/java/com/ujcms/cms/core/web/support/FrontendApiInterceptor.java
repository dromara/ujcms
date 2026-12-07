package com.ujcms.cms.core.web.support;

import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.LoginSessions;
import com.ujcms.cms.core.security.PreviewTrust;
import com.ujcms.cms.core.security.SiteSessionGuard;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import org.jspecify.annotations.Nullable;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Optional;

/**
 * 前台 API 拦截器
 *
 * @author PONY
 */
public class FrontendApiInterceptor implements HandlerInterceptor {
    private final UserService userService;
    private final PreviewTrust previewTrust;

    public FrontendApiInterceptor(UserService userService, PreviewTrust previewTrust) {
        this.userService = userService;
        this.previewTrust = previewTrust;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 当前用户。账号已被锁定、注销、禁用时按未登录处理，不等会话到期
        User user = LoginSessions.user(request);
        if (user == null) {
            // /frontend/** 走会话通道：用户取自服务器会话，并核对登录代次（改密、结束全部登录后失效）
            user = Optional.ofNullable(Contexts.findCurrentUsername()).map(userService::selectByUsername)
                    .filter(found -> SiteSessionGuard.isCurrent(request, found)).orElse(null);
        }
        if (user != null && user.isEnabled()) {
            Contexts.setCurrentUser(user);
            // 能不能以预览方式读没有发布的文章：登录会话可以；前台会话须是控制台带过来的（PreviewTrust）
            Contexts.setPreviewTrusted(previewTrust.covers(request, user));
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                @Nullable Exception ex) {
        Contexts.clearCurrentUser();
        Contexts.clearPreviewTrusted();
        Contexts.clearCurrentSite();
        Contexts.clearMobile();
    }
}
