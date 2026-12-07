package com.ujcms.cms.core.security;

import org.springframework.security.core.AuthenticatedPrincipal;

import java.io.Serial;
import java.io.Serializable;

/**
 * 凭登录会话认证的当前用户（docs/spec/login-session/plan.md D3）。
 * <p>
 * {@link #getName()} 仍是用户名：{@code Contexts.findCurrentUsername()} 及读它的各处不用改。另带用户 ID、
 * 登录会话 ID 和会话类型，后台接口据此只接受控制台会话。
 *
 * @param userId    用户ID
 * @param username  用户名
 * @param sessionId 登录会话ID
 * @param type      会话类型，见 {@code LoginSession#TYPE_CONSOLE}、{@code LoginSession#TYPE_APP}
 * @author PONY
 */
public record LoginPrincipal(Long userId, String username, Long sessionId, short type)
        implements AuthenticatedPrincipal, Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    @Override
    public String getName() {
        return username;
    }
}
