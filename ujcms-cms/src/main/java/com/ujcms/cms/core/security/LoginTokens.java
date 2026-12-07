package com.ujcms.cms.core.security;

import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.common.security.Secures;
import com.ujcms.common.security.jwt.JwtProperties;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;

/**
 * 登录凭据的编码与校验（docs/spec/login-session/plan.md D2、D5）。凭据都带着登录会话的 ID，校验时按主键取出会话再比对。
 * <ul>
 *   <li>控制台会话凭据（放在 HttpOnly Cookie 里）：{@code <会话ID>.<随机数>}，会话里只存随机数的 SM3 摘要。</li>
 *   <li>应用访问令牌：{@code a.<会话ID>.<代次>.<到期秒数>.<校验码>}；应用刷新令牌：{@code r.<会话ID>.<代次>.<校验码>}。
 *       校验码是对前面各段和会话的盐算出的 HMAC-SM3，密钥由 {@code jwt.secret} 派生：只拿到数据库或只拿到配置都造不出令牌。
 *       同一个会话、同一代次的刷新令牌每次算出来都是同一个字符串，所以刷新可以重复提交（应对响应丢失和并发刷新）。</li>
 * </ul>
 * 对客户端来说它们都是不透明的字符串，不要解析。
 *
 * @author PONY
 */
@Component
public class LoginTokens {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final String APP_PURPOSE = "app-session";
    /**
     * 访问令牌的类别标记
     */
    public static final char KIND_ACCESS = 'a';
    /**
     * 刷新令牌的类别标记
     */
    public static final char KIND_REFRESH = 'r';

    private final byte[] appKey;
    private final JwtProperties properties;

    public LoginTokens(TokenSigner tokenSigner, JwtProperties properties) {
        this.appKey = tokenSigner.purposeKey(APP_PURPOSE);
        this.properties = properties;
    }

    /**
     * 新的随机凭据：32 个随机字节，Base64URL 编码（43 个字符）
     */
    public static String newSecret() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return URL_ENCODER.encodeToString(bytes);
    }

    /**
     * 应用会话的盐：16 个随机字节的十六进制（32 个字符）
     */
    public static String newSalt() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        StringBuilder sb = new StringBuilder(32);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    /**
     * 随机凭据的摘要（SM3，十六进制）。库里只存它
     */
    public static String hash(String secret) {
        return Secures.sm3Hex(secret);
    }

    // region 控制台会话凭据

    /**
     * Cookie 的值
     */
    public static String consoleValue(long sessionId, String secret) {
        return sessionId + "." + secret;
    }

    /**
     * 解析 Cookie 的值。格式不对时返回 {@code null}
     */
    @Nullable
    public static ConsoleCredential parseConsole(@Nullable String value) {
        if (value == null) {
            return null;
        }
        int dot = value.indexOf('.');
        if (dot <= 0 || dot == value.length() - 1) {
            return null;
        }
        Long sessionId = parseId(value.substring(0, dot));
        return sessionId == null ? null : new ConsoleCredential(sessionId, value.substring(dot + 1));
    }

    /**
     * 凭据是否属于这个会话
     */
    public static boolean matches(ConsoleCredential credential, LoginSession session) {
        String expected = session.getTokenHash();
        return session.isConsole() && expected != null && constantEquals(hash(credential.secret()), expected);
    }

    /**
     * 控制台会话凭据
     *
     * @param sessionId 登录会话ID
     * @param secret    随机凭据
     */
    public record ConsoleCredential(long sessionId, String secret) {
    }

    // endregion

    // region 应用令牌

    /**
     * 应用会话当前这一代的一对令牌。登录、刷新、外部登录（单点登录）交给客户端的都是它；同一代的刷新令牌每次都是同一个字符串
     */
    public Pair pair(LoginSession session) {
        OffsetDateTime now = OffsetDateTime.now();
        long expiresIn = properties.getExpiresSeconds();
        int generation = session.getGeneration();
        return new Pair(accessToken(session, generation, now.toEpochSecond() + expiresIn), expiresIn,
                refreshToken(session, generation),
                Math.max(0, Duration.between(now, session.getExpires()).getSeconds()));
    }

    /**
     * 一对应用令牌
     *
     * @param accessToken      访问令牌
     * @param expiresIn        访问令牌的有效期，秒
     * @param refreshToken     刷新令牌。每个只能用一次
     * @param refreshExpiresIn 这次登录最长还能保持的时间，秒
     */
    public record Pair(String accessToken, long expiresIn, String refreshToken, long refreshExpiresIn) {
    }

    /**
     * 访问令牌
     *
     * @param generation 代次
     * @param expiresAt  到期时间，秒（Unix 时间）
     */
    public String accessToken(LoginSession session, int generation, long expiresAt) {
        String head = KIND_ACCESS + "." + session.getId() + "." + generation + "." + expiresAt;
        return head + "." + mac(head, session);
    }

    /**
     * 刷新令牌。同一个会话、同一代次总是同一个字符串
     */
    public String refreshToken(LoginSession session, int generation) {
        String head = KIND_REFRESH + "." + session.getId() + "." + generation;
        return head + "." + mac(head, session);
    }

    /**
     * 解析应用令牌。格式不对时返回 {@code null}；这里不校验校验码，见 {@link #verify}
     */
    @Nullable
    public static AppToken parseApp(@Nullable String token) {
        if (token == null) {
            return null;
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length < 4 || parts[0].length() != 1) {
            return null;
        }
        char kind = parts[0].charAt(0);
        boolean access = kind == KIND_ACCESS && parts.length == 5;
        boolean refresh = kind == KIND_REFRESH && parts.length == 4;
        if (!access && !refresh) {
            return null;
        }
        Long sessionId = parseId(parts[1]);
        Long generation = parseId(parts[2]);
        Long expiresAt = access ? parseId(parts[3]) : Long.valueOf(0);
        if (sessionId == null || generation == null || generation > Integer.MAX_VALUE || expiresAt == null) {
            return null;
        }
        String mac = parts[parts.length - 1];
        String head = token.substring(0, token.length() - mac.length() - 1);
        return new AppToken(kind, sessionId, generation.intValue(), expiresAt, head, mac);
    }

    /**
     * 校验码是否与会话相符
     */
    public boolean verify(AppToken token, LoginSession session) {
        return session.isApp() && session.getSalt() != null && constantEquals(mac(token.head(), session), token.mac());
    }

    /**
     * 应用令牌
     *
     * @param kind       类别：{@link #KIND_ACCESS} 或 {@link #KIND_REFRESH}
     * @param sessionId  登录会话ID
     * @param generation 代次
     * @param expiresAt  访问令牌的到期时间，秒；刷新令牌为 0
     * @param head       校验码之前的部分
     * @param mac        校验码
     */
    public record AppToken(char kind, long sessionId, int generation, long expiresAt, String head, String mac) {
        public boolean isAccess() {
            return kind == KIND_ACCESS;
        }

        public boolean isRefresh() {
            return kind == KIND_REFRESH;
        }
    }

    private String mac(String head, LoginSession session) {
        byte[] data = (head + "." + session.getSalt()).getBytes(StandardCharsets.UTF_8);
        return URL_ENCODER.encodeToString(Secures.hmacSm3(appKey, data));
    }

    // endregion

    /**
     * 十进制的非负整数。不是的返回 {@code null}
     */
    @Nullable
    private static Long parseId(String s) {
        if (s.isEmpty() || s.length() > 19) {
            return null;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return null;
            }
        }
        try {
            return Long.valueOf(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 比较两个字符串，所用时间与内容无关
     */
    private static boolean constantEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
