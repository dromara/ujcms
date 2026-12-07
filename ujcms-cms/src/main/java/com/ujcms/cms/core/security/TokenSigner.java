package com.ujcms.cms.core.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.ujcms.common.security.Secures;
import com.ujcms.common.security.jwt.HmacSm3JwsSigner;
import com.ujcms.common.security.jwt.HmacSm3JwsVerifier;
import com.ujcms.common.security.jwt.JwtProperties;
import com.ujcms.common.security.jwt.JwtUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Instant;
import java.util.Date;
import java.util.Map;

/**
 * 短期凭据的签发与校验：双因子登录的挑战令牌、预览令牌、前台登录码、修改口令凭据
 * （docs/spec/login-session/plan.md D11）。
 * <p>
 * 都是以 HMAC-SM3 签名的 JWS。每种用途用各自的密钥——由 {@code jwt.secret} 和用途名派生
 * （{@code HMAC-SM3(jwt.secret, 用途)}），一种用途的凭据拿到另一种用途下验签不过，不靠签发人字段区分。
 * 应用令牌的校验码（{@link LoginTokens}）用的也是这样派生出来的一个密钥。
 * <p>
 * 控制台的会话凭据是随机数，库里只存摘要，不经过这里，也不依赖 {@code jwt.secret}。
 *
 * @author PONY
 */
@Component
public class TokenSigner {
    /**
     * {@code jwt.secret} 的下限：256 位
     */
    static final int SECRET_MIN_BYTES = 32;

    private final byte[] secret;

    public TokenSigner(JwtProperties properties) {
        this.secret = secretBytes(properties.getSecret());
    }

    /**
     * 取 {@code jwt.secret} 的字节。不足 256 位的在启动时就拒绝，不等到签发第一个凭据：那时程序已经启动、
     * 健康检查正常，却没有人能登录
     */
    static byte[] secretBytes(@Nullable String secret) {
        byte[] bytes = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < SECRET_MIN_BYTES) {
            // 长度按 UTF-8 字节算：英文字母、数字每个 1 个字节，一个汉字 3 个字节
            throw new IllegalStateException("jwt.secret 不能少于 " + SECRET_MIN_BYTES
                    + " 个字节（签名需要 256 位密钥；英文字母、数字每个占 1 个字节），当前 " + bytes.length
                    + " 个字节。建议设为 64 个英文字母、数字组成的随机值；单机部署也可以不设置这一项，由程序在启动时随机生成");
        }
        return bytes;
    }

    /**
     * 某种用途的密钥（32 个字节）
     */
    public byte[] purposeKey(String purpose) {
        return Secures.hmacSm3(secret, purpose.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 签发凭据
     *
     * @param purpose    用途。校验时要用同一个用途
     * @param subject    主体，一般是用户 ID
     * @param ttlSeconds 有效期，秒
     * @param claims     其它声明
     * @return 凭据
     */
    public String sign(String purpose, String subject, long ttlSeconds, Map<String, Object> claims) {
        Instant now = Instant.now();
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder().subject(subject)
                .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(ttlSeconds)));
        claims.forEach(builder::claim);
        SignedJWT jwt = new SignedJWT(new JWSHeader(JwtUtils.HMAC_SM3), builder.build());
        try {
            jwt.sign(new HmacSm3JwsSigner(purposeKey(purpose)));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        return jwt.serialize();
    }

    /**
     * 校验凭据：签名（按用途的密钥）和有效期
     *
     * @return 通过时返回声明；凭据为空、格式不对、签名不符、已过期时返回 {@code null}
     */
    @Nullable
    public JWTClaimsSet verify(String purpose, @Nullable String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!JwtUtils.HMAC_SM3.equals(jwt.getHeader().getAlgorithm())
                    || !jwt.verify(new HmacSm3JwsVerifier(purposeKey(purpose)))) {
                return null;
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            Date expiresAt = claims.getExpirationTime();
            if (expiresAt == null || !expiresAt.after(new Date()) || claims.getSubject() == null) {
                return null;
            }
            return claims;
        } catch (ParseException | JOSEException e) {
            return null;
        }
    }
}
