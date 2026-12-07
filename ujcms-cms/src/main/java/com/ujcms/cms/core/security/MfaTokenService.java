package com.ujcms.cms.core.security;

import com.nimbusds.jwt.JWTClaimsSet;
import com.ujcms.cms.core.domain.User;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Objects;

/**
 * 双因子登录挑战令牌服务。
 * <p>
 * 双因子登录分两步：先校验口令，通过后签发一枚<b>短时</b>的挑战令牌；客户端凭它请求发送验证码、
 * 提交验证码完成登录。令牌只证明“持有者刚刚通过了口令校验”，不授予任何访问权限。
 * <p>
 * 以 HMAC-SM3 签名，用途密钥与其它短期凭据不同（{@link TokenSigner}），不能充当别的凭据。令牌里记着发起登录的通道
 * （控制台或应用）：在控制台登录接口取得的挑战只能在控制台的校验接口完成，反之亦然——否则只对后台用户开放的控制台登录，
 * 可以拿应用登录接口的挑战来绕过。
 * 令牌无状态、无需服务端撤销：即使登录成功后被重放，仍需一枚新的、一次性的验证码才能再次登录。
 * <p>
 * 令牌绑定着签发时的口令（存储值的摘要，与 {@link ChangeTokenService} 相同）：口令在挑战期间被修改或重置的，
 * 这枚令牌随即作废——它证明的是“通过了那个口令的校验”，那个口令已经不是这个账号的口令了。
 *
 * @author PONY
 */
@Service
public class MfaTokenService {
    /** 用途：双因子登录挑战。 */
    static final String PURPOSE = "mfa-login";
    /** 发起登录的通道声明名。 */
    private static final String CLAIM_CARRIER = "carrier";
    /** 是否浏览器访问声明名。沿用第一步登录请求的取值，决定最终开出的应用会话的闲置时长。 */
    private static final String CLAIM_BROWSER = "browser";
    /** 签发时口令存储值的摘要声明名。 */
    private static final String CLAIM_PASSWORD = "pwd";

    private final TokenSigner tokenSigner;
    private final long ttlSeconds;

    public MfaTokenService(TokenSigner tokenSigner,
                           @Value("${ujcms.security.mfa-token-ttl-seconds:600}") long ttlSeconds) {
        this.tokenSigner = tokenSigner;
        this.ttlSeconds = ttlSeconds;
    }

    /**
     * 为已通过口令校验的用户签发挑战令牌。
     *
     * @param user    已通过口令校验的用户（用户名是令牌的 subject）
     * @param carrier 发起登录的通道
     * @param browser 是否浏览器访问
     * @return 令牌值
     */
    public String mint(User user, String carrier, boolean browser) {
        return tokenSigner.sign(PURPOSE, user.getUsername(), ttlSeconds, Map.of(CLAIM_CARRIER, carrier,
                CLAIM_BROWSER, browser, CLAIM_PASSWORD, ChangeTokenService.fingerprint(user)));
    }

    /**
     * 校验挑战令牌（签名 + 过期 + 通道）。取出用户之后还要用 {@link Challenge#issuedFor} 确认口令在签发之后没有改过
     *
     * @param token   令牌值
     * @param carrier 完成登录的通道，必须与发起时相同
     * @return 通过则返回挑战信息；否则 {@code null}
     */
    @Nullable
    public Challenge verify(@Nullable String token, String carrier) {
        JWTClaimsSet claims = tokenSigner.verify(PURPOSE, token);
        if (claims == null || !carrier.equals(claims.getClaim(CLAIM_CARRIER))) {
            return null;
        }
        return new Challenge(claims.getSubject(), Boolean.TRUE.equals(claims.getClaim(CLAIM_BROWSER)),
                claims.getClaim(CLAIM_PASSWORD));
    }

    /**
     * 挑战信息
     *
     * @param username 已通过口令校验的用户名
     * @param browser  是否浏览器访问
     * @param password 签发时口令存储值的摘要
     */
    public record Challenge(String username, boolean browser, @Nullable Object password) {
        /**
         * 挑战是否属于这个用户、且签发之后口令没有改过
         */
        public boolean issuedFor(User user) {
            return username.equals(user.getUsername())
                    && Objects.equals(ChangeTokenService.fingerprint(user), password);
        }
    }
}
