package com.ujcms.common.security;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 动态口令的算法（docs/spec/two-factor-login/plan.md “TOTP”）：与 RFC 6238 的测试向量一致，验证器 App 才算得出同样的口令；
 * 前后只接受一个时间步；用过的时间步不再接受。
 */
class TotpTest {
    /** RFC 6238 附录 B 的密钥（ASCII 的 12345678901234567890），Base32 编码 */
    private static final String RFC_SECRET =
            Totp.encodeBase32("12345678901234567890".getBytes(StandardCharsets.US_ASCII));

    @Test
    void codesMatchTheRfcTestVectors() {
        // RFC 6238 附录 B 给出的是 8 位口令，6 位的是它的后 6 位
        assertEquals("287082", Totp.code(RFC_SECRET, Totp.stepAt(59L)));
        assertEquals("081804", Totp.code(RFC_SECRET, Totp.stepAt(1111111109L)));
        assertEquals("050471", Totp.code(RFC_SECRET, Totp.stepAt(1111111111L)));
        assertEquals("005924", Totp.code(RFC_SECRET, Totp.stepAt(1234567890L)));
        assertEquals("279037", Totp.code(RFC_SECRET, Totp.stepAt(2000000000L)));
        assertEquals("353130", Totp.code(RFC_SECRET, Totp.stepAt(20000000000L)));
    }

    @Test
    void base32RoundTrips() {
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", RFC_SECRET);
        assertArrayEquals("12345678901234567890".getBytes(StandardCharsets.US_ASCII), Totp.decodeBase32(RFC_SECRET));
        // 手工输入时的小写、空格分组、填充符都接受
        assertArrayEquals(Totp.decodeBase32(RFC_SECRET), Totp.decodeBase32("gezd gnbv gy3t qojq gezd gnbv gy3t qojq"));
        assertArrayEquals(new byte[]{'f'}, Totp.decodeBase32("MY======"));
        assertEquals("MZXW6YTBOI", Totp.encodeBase32("foobar".getBytes(StandardCharsets.US_ASCII)));
        assertThrows(IllegalArgumentException.class, () -> Totp.decodeBase32("not-base32!"));
        assertThrows(IllegalArgumentException.class, () -> Totp.decodeBase32(""));
    }

    @Test
    void generatedSecretsAre160BitsAndDiffer() {
        String secret = Totp.generateSecret();
        assertEquals(32, secret.length());
        assertEquals(20, Totp.decodeBase32(secret).length);
        assertNotEquals(secret, Totp.generateSecret());
    }

    @Test
    void acceptsOneStepEitherSideOnly() {
        long now = 1111111111L;
        long step = Totp.stepAt(now);
        assertEquals(step, Totp.match(RFC_SECRET, Totp.code(RFC_SECRET, step), now, 0));
        assertEquals(step - 1, Totp.match(RFC_SECRET, Totp.code(RFC_SECRET, step - 1), now, 0));
        assertEquals(step + 1, Totp.match(RFC_SECRET, Totp.code(RFC_SECRET, step + 1), now, 0));
        assertNull(Totp.match(RFC_SECRET, Totp.code(RFC_SECRET, step - 2), now, 0));
        assertNull(Totp.match(RFC_SECRET, Totp.code(RFC_SECRET, step + 2), now, 0));
    }

    @Test
    void aUsedStepIsNotAcceptedAgain() {
        long now = 1111111111L;
        long step = Totp.stepAt(now);
        String code = Totp.code(RFC_SECRET, step);
        assertNull(Totp.match(RFC_SECRET, code, now, step), "同一个口令不能用第二次");
        // 上一个时间步的口令：当前这一步用过之后，它也作废
        assertNull(Totp.match(RFC_SECRET, Totp.code(RFC_SECRET, step - 1), now, step));
        // 下一个时间步的口令仍然可用
        assertEquals(step + 1, Totp.match(RFC_SECRET, Totp.code(RFC_SECRET, step + 1), now, step));
    }

    @Test
    void malformedInputNeverMatches() {
        long now = 1111111111L;
        assertNull(Totp.match(RFC_SECRET, null, now, 0));
        assertNull(Totp.match(RFC_SECRET, "", now, 0));
        assertNull(Totp.match(RFC_SECRET, "12345", now, 0));
        assertNull(Totp.match(RFC_SECRET, "1234567", now, 0));
        assertNull(Totp.match(RFC_SECRET, "12345a", now, 0));
        // 全角数字不是口令
        assertNull(Totp.match(RFC_SECRET, "０５０４７１", now, 0));
        assertNull(Totp.match("not-base32!", "050471", now, 0), "密钥无法解码时不匹配，不抛异常");
        // App 把口令显示成两组，照着输入带空格的也接受
        assertEquals(Totp.stepAt(now), Totp.match(RFC_SECRET, " 050 471 ", now, 0));
    }

    @Test
    void uriCarriesIssuerAccountAndSecret() {
        assertEquals("otpauth://totp/UJCMS%20%E6%BC%94%E7%A4%BA%E7%AB%99:admin?secret=" + RFC_SECRET
                        + "&issuer=UJCMS%20%E6%BC%94%E7%A4%BA%E7%AB%99",
                Totp.uri("UJCMS 演示站", "admin", RFC_SECRET));
        // 签发者里的冒号是标签的分隔符，去掉
        assertEquals("otpauth://totp/A%20B:u%40x?secret=" + RFC_SECRET + "&issuer=A%20B",
                Totp.uri("A:B", "u@x", RFC_SECRET));
        assertEquals("otpauth://totp/admin?secret=" + RFC_SECRET, Totp.uri(" ", "admin", RFC_SECRET));
    }
}
