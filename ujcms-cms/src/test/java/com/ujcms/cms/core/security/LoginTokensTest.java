package com.ujcms.cms.core.security;

import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.security.LoginTokens.AppToken;
import com.ujcms.cms.core.security.LoginTokens.ConsoleCredential;
import com.ujcms.common.security.jwt.JwtProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 登录凭据的格式与校验（docs/spec/login-session/plan.md D2、D5）：控制台凭据只凭摘要比对；应用令牌的校验码绑定会话的盐
 * 和 {@code jwt.secret}，改动任何一段、换一个会话、换一个密钥都不通过；同一代的刷新令牌总是同一个字符串。
 */
class LoginTokensTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private final LoginTokens tokens = tokens(SECRET);

    private static LoginTokens tokens(String secret) {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(secret);
        return new LoginTokens(new TokenSigner(properties), properties);
    }

    // region 控制台

    @Test
    void consoleCredentialRoundTrips() {
        String secret = LoginTokens.newSecret();
        LoginSession session = console(42L, secret);

        ConsoleCredential credential = LoginTokens.parseConsole(LoginTokens.consoleValue(42L, secret));

        assertNotNull(credential);
        assertEquals(42L, credential.sessionId());
        assertTrue(LoginTokens.matches(credential, session));
    }

    @Test
    void aWrongSecretOrAnAppSessionDoesNotMatch() {
        LoginSession session = console(42L, LoginTokens.newSecret());

        assertFalse(LoginTokens.matches(new ConsoleCredential(42L, LoginTokens.newSecret()), session));

        // 控制台凭据拿到应用会话上不算数
        String secret = LoginTokens.newSecret();
        LoginSession app = console(42L, secret);
        app.setType(LoginSession.TYPE_APP);
        assertFalse(LoginTokens.matches(new ConsoleCredential(42L, secret), app));
    }

    @Test
    void malformedConsoleValuesAreRejected() {
        assertNull(LoginTokens.parseConsole(null));
        assertNull(LoginTokens.parseConsole(""));
        assertNull(LoginTokens.parseConsole("42"));
        assertNull(LoginTokens.parseConsole("42."));
        assertNull(LoginTokens.parseConsole(".secret"));
        assertNull(LoginTokens.parseConsole("abc.secret"));
        assertNull(LoginTokens.parseConsole("-1.secret"));
        assertNull(LoginTokens.parseConsole("99999999999999999999.secret"));
    }

    @Test
    void secretsAreRandomAndUrlSafe() {
        String a = LoginTokens.newSecret();
        assertNotEquals(a, LoginTokens.newSecret());
        assertEquals(43, a.length());
        assertTrue(a.matches("[A-Za-z0-9_-]+"));
        assertTrue(LoginTokens.newSalt().matches("[0-9a-f]{32}"));
        assertTrue(LoginTokens.hash(a).matches("[0-9a-f]{64}"));
    }

    // endregion

    // region 应用

    @Test
    void accessTokenRoundTrips() {
        LoginSession session = app(42L);

        AppToken token = LoginTokens.parseApp(tokens.accessToken(session, 3, 1_800_000_000L));

        assertNotNull(token);
        assertTrue(token.isAccess());
        assertEquals(42L, token.sessionId());
        assertEquals(3, token.generation());
        assertEquals(1_800_000_000L, token.expiresAt());
        assertTrue(tokens.verify(token, session));
    }

    @Test
    void refreshTokenOfOneGenerationIsAlwaysTheSameString() {
        LoginSession session = app(42L);

        String first = tokens.refreshToken(session, 5);

        assertEquals(first, tokens.refreshToken(session, 5));
        assertNotEquals(first, tokens.refreshToken(session, 6));
        AppToken token = LoginTokens.parseApp(first);
        assertNotNull(token);
        assertTrue(token.isRefresh());
        assertEquals(5, token.generation());
        assertTrue(tokens.verify(token, session));
    }

    @Test
    void changingAnyFieldBreaksTheMac() {
        LoginSession session = app(42L);
        String access = tokens.accessToken(session, 3, 1_800_000_000L);
        String mac = access.substring(access.lastIndexOf('.') + 1);

        // 改代次、改到期时间、把访问令牌的校验码安到刷新令牌上
        assertFalse(tokens.verify(LoginTokens.parseApp("a.42.4.1800000000." + mac), session));
        assertFalse(tokens.verify(LoginTokens.parseApp("a.42.3.1900000000." + mac), session));
        assertFalse(tokens.verify(LoginTokens.parseApp("r.42.3." + mac), session));
    }

    @Test
    void aTokenIsBoundToItsSessionAndToTheSecret() {
        LoginSession session = app(42L);
        AppToken token = LoginTokens.parseApp(tokens.accessToken(session, 0, 1_800_000_000L));

        // 同一个会话 ID、另一个盐（库被人改过，或者是别的环境）
        assertFalse(tokens.verify(token, app(42L)));
        // 另一个 jwt.secret
        assertFalse(tokens("another-secret-another-secret-another-secret").verify(token, session));
        // 应用令牌拿到控制台会话上不算数
        LoginSession console = app(42L);
        console.setSalt(session.getSalt());
        console.setType(LoginSession.TYPE_CONSOLE);
        assertFalse(tokens.verify(token, console));
    }

    @Test
    void malformedAppTokensAreRejected() {
        assertNull(LoginTokens.parseApp(null));
        assertNull(LoginTokens.parseApp(""));
        assertNull(LoginTokens.parseApp("eyJhbGciOiJIUzI1NiJ9.e30.sig"));
        assertNull(LoginTokens.parseApp("a.42.3.mac"));
        assertNull(LoginTokens.parseApp("r.42.3.1800000000.mac"));
        assertNull(LoginTokens.parseApp("x.42.3.mac"));
        assertNull(LoginTokens.parseApp("a.42.-1.1800000000.mac"));
        assertNull(LoginTokens.parseApp("a.42.99999999999.1800000000.mac"));
        assertNull(LoginTokens.parseApp("a.four.3.1800000000.mac"));
    }

    // endregion

    private static LoginSession console(long id, String secret) {
        LoginSession session = new LoginSession();
        session.setId(id);
        session.setType(LoginSession.TYPE_CONSOLE);
        session.setTokenHash(LoginTokens.hash(secret));
        return session;
    }

    private static LoginSession app(long id) {
        LoginSession session = new LoginSession();
        session.setId(id);
        session.setType(LoginSession.TYPE_APP);
        session.setSalt(LoginTokens.newSalt());
        return session;
    }
}
