package com.ujcms.common.security.jwt;

import java.security.Provider;
import java.text.ParseException;

import org.bouncycastle.jce.provider.BouncyCastleProvider;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.Requirement;
import com.nimbusds.jose.proc.BadJWSException;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jwt.proc.BadJWTException;
import com.nimbusds.jwt.proc.JWTClaimsSetVerifier;

/**
 * JWT 工具类。本系统的签名令牌（验证码、双因子验证、修改密码、预览）都用 HMAC-SM3 签名
 *
 * @author PONY
 */
public final class JwtUtils {
    public static final JWSAlgorithm HMAC_SM3 = new JWSAlgorithm("HmacSM3", Requirement.REQUIRED);
    protected static final Provider PROVIDER = new BouncyCastleProvider();

    public static JWTClaimsSet verify(JWSVerifier jwsVerifier, JWTClaimsSetVerifier<SecurityContext> claimsSetVerifier,
            SignedJWT jwt) throws BadJWTException, JOSEException, ParseException, BadJWSException {
        if (!jwt.verify(jwsVerifier)) {
            throw new BadJWSException("Signed JWT rejected: Invalid signature");
        }
        JWTClaimsSet claimsSet = jwt.getJWTClaimsSet();
        claimsSetVerifier.verify(claimsSet, null);
        return claimsSet;
    }

    private JwtUtils() {
        throw new IllegalStateException("Utility class");
    }

}
