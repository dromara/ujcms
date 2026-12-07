package com.ujcms.cms.core.security;

import com.ujcms.cms.core.domain.User;
import com.ujcms.common.security.jwt.JwtProperties;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 双因子挑战令牌服务测试：签发-校验往返、过期、被改动的拒绝，以及两个关键的安全属性——
 * 挑战只能在发起它的通道完成（控制台登录接口取得的挑战，拿到应用登录接口不算数，反之亦然）；
 * 挑战令牌只证明“口令已通过”，别的短期凭据和应用令牌都不能充当它。
 */
class MfaTokenServiceTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private final TokenSigner signer = signer();

    private static TokenSigner signer() {
        JwtProperties props = new JwtProperties();
        props.setSecret(SECRET);
        return new TokenSigner(props);
    }

    private MfaTokenService service() {
        return new MfaTokenService(signer, 600);
    }

    private static User admin() {
        User user = new User();
        user.setUsername("admin");
        user.setPassword("stored-password-value");
        return user;
    }

    @Test
    void mintThenVerifyRoundTripsUsernameAndBrowserFlag() {
        MfaTokenService service = service();

        MfaTokenService.Challenge browser = service.verify(service.mint(admin(), "app", true), "app");
        assertNotNull(browser);
        assertEquals("admin", browser.username());
        assertTrue(browser.browser());

        MfaTokenService.Challenge app = service.verify(service.mint(admin(), "app", false), "app");
        assertNotNull(app);
        assertFalse(app.browser());
    }

    @Test
    void aChallengeIsBoundToTheAccountAndItsPasswordAtIssue() {
        MfaTokenService service = service();
        User admin = admin();
        String token = service.mint(admin, "app", true);

        MfaTokenService.Challenge challenge = service.verify(token, "app");
        assertNotNull(challenge);
        assertTrue(challenge.issuedFor(admin));
        // 令牌里是存储值的摘要，不是存储值
        assertFalse(token.contains("stored-password-value"));

        // 口令改过之后
        admin.setPassword("another-stored-value");
        assertFalse(challenge.issuedFor(admin));

        // 别的账号，即使存储值相同
        User other = admin();
        other.setUsername("other");
        assertFalse(challenge.issuedFor(other));

        // 没有这个声明的令牌（别处按同一用途签出来的）不算
        MfaTokenService.Challenge unbound = service.verify(
                signer.sign(MfaTokenService.PURPOSE, "admin", 600, Map.of("carrier", "app", "browser", true)), "app");
        assertNotNull(unbound);
        assertFalse(unbound.issuedFor(admin()));
    }

    @Test
    void aChallengeCompletesOnlyOnTheCarrierThatStartedIt() {
        MfaTokenService service = service();

        // 控制台登录只对后台用户开放：应用登录接口取得的挑战不能拿到控制台完成
        assertNull(service.verify(service.mint(admin(), "app", true), "console"));
        assertNull(service.verify(service.mint(admin(), "console", true), "app"));
        assertNotNull(service.verify(service.mint(admin(), "console", true), "console"));
    }

    @Test
    void verifyRejectsBlankTamperedOrGarbageToken() {
        MfaTokenService service = service();
        assertNull(service.verify(null, "app"));
        assertNull(service.verify("", "app"));
        assertNull(service.verify("not.a.jwt", "app"));
        assertNull(service.verify(service.mint(admin(), "app", true) + "x", "app"), "破坏签名应拒绝");
    }

    @Test
    void verifyRejectsExpiredToken() {
        assertNull(new MfaTokenService(signer, -1).verify(new MfaTokenService(signer, -1).mint(admin(), "app", true),
                "app"));
    }

    @Test
    void otherShortLivedTokensAreRejectedAsMfaTokens() {
        // 同一个 jwt.secret 下别的用途的凭据：密钥不同，验签不过
        Map<String, Object> claims = Map.of("carrier", "app", "browser", true);
        assertNull(service().verify(signer.sign(PreviewTokenService.PURPOSE, "admin", 600, claims), "app"));
        assertNull(service().verify(signer.sign(ChangeTokenService.PURPOSE, "admin", 600, claims), "app"));
    }

    @Test
    void mfaTokenIsNotAnAppToken() {
        // 挑战令牌拿去当访问令牌、刷新令牌：格式就不对
        assertNull(LoginTokens.parseApp(service().mint(admin(), "app", true)));
    }
}
