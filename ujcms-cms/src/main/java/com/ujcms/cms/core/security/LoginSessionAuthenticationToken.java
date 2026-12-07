package com.ujcms.cms.core.security;

import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;

import java.io.Serial;
import java.util.Collection;

/**
 * 凭登录会话认证的结果。凭据（Cookie 里的随机数、应用令牌）校验完就丢弃，不留在认证对象里。
 *
 * @author PONY
 */
public class LoginSessionAuthenticationToken extends AbstractAuthenticationToken {
    @Serial
    private static final long serialVersionUID = 1L;

    private final LoginPrincipal principal;

    public LoginSessionAuthenticationToken(LoginPrincipal principal,
                                           Collection<? extends GrantedAuthority> authorities) {
        super(authorities);
        this.principal = principal;
        setAuthenticated(true);
    }

    @Nullable
    @Override
    public Object getCredentials() {
        return null;
    }

    @Override
    public LoginPrincipal getPrincipal() {
        return principal;
    }
}
