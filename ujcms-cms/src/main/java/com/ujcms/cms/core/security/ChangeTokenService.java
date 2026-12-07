package com.ujcms.cms.core.security;

import com.nimbusds.jwt.JWTClaimsSet;
import com.ujcms.cms.core.domain.User;
import com.ujcms.common.security.Secures;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Objects;

/**
 * 修改口令凭据（docs/spec/login-session/plan.md D7）。
 * <p>
 * 登录时口令核对通过、但要先修改口令（首次登录强制改密、口令已过期）的，登录接口不签发登录凭据，而是给出这枚凭据；
 * 客户端凭它和新口令调用修改口令接口，不必再提交一次原口令。它只能用来改这个账号的口令，10 分钟内有效。
 * <p>
 * 凭据绑定着签发时的口令：口令一旦改过（凭这枚凭据改的也算），它随即作废，不能再用第二次。
 * 绑定用的是存储值的摘要，凭据里没有口令和它的存储值。
 *
 * @author PONY
 */
@Service
public class ChangeTokenService {
    /** 用途：修改口令。 */
    static final String PURPOSE = "change-password";
    /** 有效期，秒。 */
    static final long TTL_SECONDS = 600;
    /** 签发时口令存储值的摘要声明名。 */
    private static final String CLAIM_PASSWORD = "pwd";

    private final TokenSigner tokenSigner;

    public ChangeTokenService(TokenSigner tokenSigner) {
        this.tokenSigner = tokenSigner;
    }

    /**
     * 为已通过口令校验的用户签发修改口令凭据
     */
    public String mint(User user) {
        return tokenSigner.sign(PURPOSE, user.getUsername(), TTL_SECONDS, Map.of(CLAIM_PASSWORD, fingerprint(user)));
    }

    /**
     * 凭据所属的用户名（签名 + 过期）。还要用 {@link #matches} 确认口令在签发之后没有改过
     *
     * @return 用户名；凭据无效时返回 {@code null}
     */
    @Nullable
    public String username(@Nullable String token) {
        JWTClaimsSet claims = tokenSigner.verify(PURPOSE, token);
        return claims == null ? null : claims.getSubject();
    }

    /**
     * 凭据是否属于这个用户、且签发之后口令没有改过
     */
    public boolean matches(@Nullable String token, User user) {
        JWTClaimsSet claims = tokenSigner.verify(PURPOSE, token);
        return claims != null && user.getUsername().equals(claims.getSubject())
                && Objects.equals(fingerprint(user), claims.getClaim(CLAIM_PASSWORD));
    }

    /**
     * 口令存储值的摘要：凭据与“签发时的那个口令”的绑定。双因子登录的挑战令牌（{@link MfaTokenService}）用的是同一个
     */
    static String fingerprint(User user) {
        return Secures.sm3Hex(String.valueOf(user.getPassword())).substring(0, 32);
    }
}
