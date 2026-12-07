package com.ujcms.cms.core.security;

import com.ujcms.common.security.jwt.JwtProperties;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 插槽预览令牌服务测试：签发-校验往返、过期、被改动的拒绝，以及关键安全属性——预览令牌只用于前台只读渲染的草稿可见性，
 * 别的短期凭据不能充当它，它也不是应用的访问令牌。
 */
class PreviewTokenServiceTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private final TokenSigner signer = signer();

    private static TokenSigner signer() {
        JwtProperties props = new JwtProperties();
        props.setSecret(SECRET);
        return new TokenSigner(props);
    }

    private PreviewTokenService service(long ttlSeconds) {
        return new PreviewTokenService(signer, ttlSeconds);
    }

    @Test
    void mintThenVerifyRoundTrips() {
        PreviewTokenService service = service(300);
        PreviewTokenService.Token token = service.mint("admin");
        assertEquals(300, token.expiresIn());
        assertEquals("admin", service.verify(token.token()));
    }

    @Test
    void verifyRejectsBlankTamperedOrGarbageToken() {
        PreviewTokenService service = service(300);
        assertNull(service.verify(null));
        assertNull(service.verify(""));
        assertNull(service.verify("not.a.jwt"));
        assertNull(service.verify(service.mint("admin").token() + "x"), "破坏签名应拒绝");
    }

    @Test
    void verifyRejectsExpiredToken() {
        assertNull(service(300).verify(service(-1).mint("admin").token()));
    }

    @Test
    void otherShortLivedTokensAreRejectedAsPreviewTokens() {
        // 同一个 jwt.secret 下别的用途的凭据：密钥不同，验签不过（防同密钥的任意凭据冒充）
        assertNull(service(300).verify(signer.sign(MfaTokenService.PURPOSE, "admin", 300, Map.of())));
        assertNull(service(300).verify(signer.sign(ChangeTokenService.PURPOSE, "admin", 300, Map.of())));
    }

    @Test
    void previewTokenIsNotAnAppToken() {
        // 安全保证：预览令牌不能当 /api 的访问令牌用——格式就不对
        assertNull(LoginTokens.parseApp(service(300).mint("admin").token()));
    }
}
