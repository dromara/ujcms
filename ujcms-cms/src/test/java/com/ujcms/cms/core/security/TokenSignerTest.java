package com.ujcms.cms.core.security;

import com.nimbusds.jwt.JWTClaimsSet;
import com.ujcms.common.security.jwt.JwtProperties;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 短期凭据的签发与校验（docs/spec/login-session/plan.md D11）：每种用途一个密钥，一种用途的凭据在另一种用途下验签不过；
 * 过期、被改动、用别的密钥签的都不通过；{@code jwt.secret} 不足 256 位时启动即报错。
 */
class TokenSignerTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private final TokenSigner signer = signer(SECRET);

    private static TokenSigner signer(String secret) {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(secret);
        return new TokenSigner(properties);
    }

    @Test
    void aTokenVerifiesUnderItsOwnPurpose() throws Exception {
        String token = signer.sign("mfa", "7", 600, Map.of("carrier", "console"));

        JWTClaimsSet claims = signer.verify("mfa", token);

        assertNotNull(claims);
        assertEquals("7", claims.getSubject());
        assertEquals("console", claims.getStringClaim("carrier"));
    }

    @Test
    void aTokenOfOnePurposeIsRejectedUnderAnother() {
        String token = signer.sign("mfa", "7", 600, Map.of());

        assertNull(signer.verify("preview", token));
        assertNull(signer.verify("change-password", token));
    }

    @Test
    void anExpiredTokenIsRejected() {
        assertNull(signer.verify("mfa", signer.sign("mfa", "7", -1, Map.of())));
    }

    @Test
    void aTamperedTokenIsRejected() {
        String token = signer.sign("mfa", "7", 600, Map.of());
        String[] parts = token.split("\\.");
        String forged = signer.sign("mfa", "8", 600, Map.of()).split("\\.")[1];

        assertNull(signer.verify("mfa", parts[0] + "." + forged + "." + parts[2]));
        assertNull(signer.verify("mfa", token.substring(0, token.length() - 2) + "AA"));
    }

    @Test
    void aTokenSignedWithAnotherSecretIsRejected() {
        String token = signer("another-secret-another-secret-another-secret").sign("mfa", "7", 600, Map.of());

        assertNull(signer.verify("mfa", token));
    }

    @Test
    void blankAndForeignTokensAreRejected() {
        assertNull(signer.verify("mfa", null));
        assertNull(signer.verify("mfa", " "));
        assertNull(signer.verify("mfa", "not-a-token"));
        // 以 HS256 签名的 JWT（改造之前的令牌）不被接受
        assertNull(signer.verify("mfa", "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiI3IiwiZXhwIjo0MTAyNDQ0ODAwfQ.c2ln"));
    }

    @Test
    void purposeKeysDifferAndAre256Bits() {
        byte[] a = signer.purposeKey("mfa");
        byte[] b = signer.purposeKey("preview");

        assertEquals(32, a.length);
        assertTrue(!java.util.Arrays.equals(a, b));
    }

    @Test
    void aShortSecretIsRefusedAtStartup() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> signer("too-short"));

        assertTrue(e.getMessage().contains("jwt.secret"));
        assertThrows(IllegalStateException.class, () -> TokenSigner.secretBytes(null));
    }
}
