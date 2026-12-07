package com.ujcms.cms.core.security;

import com.ujcms.cms.core.domain.User;
import com.ujcms.common.security.jwt.JwtProperties;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 修改口令凭据（docs/spec/login-session/plan.md D7）：只属于签发时的那个用户；口令一改过（凭它改的也算）即作废，
 * 所以只能用一次；别的短期凭据不能充当它。
 */
class ChangeTokenServiceTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private final TokenSigner signer = signer();
    private final ChangeTokenService service = new ChangeTokenService(signer);

    private static TokenSigner signer() {
        JwtProperties props = new JwtProperties();
        props.setSecret(SECRET);
        return new TokenSigner(props);
    }

    private static User user(String username, String storedPassword) {
        User user = new User();
        user.setUsername(username);
        user.setPassword(storedPassword);
        return user;
    }

    @Test
    void aTokenBelongsToItsUser() {
        User alice = user("alice", "{pbkdf2}hash-1");
        String token = service.mint(alice);

        assertEquals("alice", service.username(token));
        assertTrue(service.matches(token, alice));
        assertFalse(service.matches(token, user("bob", "{pbkdf2}hash-1")));
    }

    @Test
    void aTokenDiesOnceThePasswordChanges() {
        User alice = user("alice", "{pbkdf2}hash-1");
        String token = service.mint(alice);

        alice.setPassword("{pbkdf2}hash-2");

        assertFalse(service.matches(token, alice), "口令改过之后凭据不能再用第二次");
    }

    @Test
    void theTokenCarriesNeitherThePasswordNorItsStoredValue() {
        String token = service.mint(user("alice", "{pbkdf2}hash-1"));
        String payload = new String(java.util.Base64.getUrlDecoder().decode(token.split("\\.")[1]),
                java.nio.charset.StandardCharsets.UTF_8);

        assertFalse(payload.contains("hash-1"));
    }

    @Test
    void invalidTokensAreRejected() {
        User alice = user("alice", "{pbkdf2}hash-1");

        assertNull(service.username(null));
        assertNull(service.username("garbage"));
        assertFalse(service.matches(null, alice));
        assertFalse(service.matches(service.mint(alice) + "x", alice));
        // 别的用途的凭据
        assertNull(service.username(signer.sign(MfaTokenService.PURPOSE, "alice", 600, Map.of())));
        // 过期的
        assertFalse(service.matches(signer.sign(ChangeTokenService.PURPOSE, "alice", -1, Map.of()), alice));
    }
}
