package com.ujcms.common.security;

import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 口令的存储值写明自己的迭代次数（docs/spec/security-review-2026-11/plan.md D11）：次数可以随配置调高，已有的值照
 * 自己写明的次数核对，并在下一次登录成功时换成新的；早先版本的值（固定 8192 次、8 字节的盐、没有分隔符）同样如此。
 * <p>
 * 没有本地口令的账号口令列为空或哨兵值 {@code "0"}：核对口令时答复“不匹配”，不能抛异常（否则登录、改密答复 500）。
 */
class Pbkdf2WithHmacSm3PasswordEncoderTest {
    /** 测试用的次数：下限，跑得快 */
    private static final int LOW = Pbkdf2WithHmacSm3PasswordEncoder.MIN_ITERATIONS;
    /**
     * 13.2.3 的程序用胡椒值 pepper 给口令 Secret2026 算出的存储值（8 字节的盐，8192 次）
     */
    private static final String LEGACY = legacy("pepper", "Secret2026");

    private final Pbkdf2WithHmacSm3PasswordEncoder encoder = new Pbkdf2WithHmacSm3PasswordEncoder("pepper", LOW);

    /**
     * 按早先版本的算法算一个存储值：盐与散列值拼在一起做 Base64。不经过被测的类
     */
    private static String legacy(String pepper, String password) {
        try {
            byte[] salt = {1, 2, 3, 4, 5, 6, 7, 8};
            byte[] secret = pepper.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] salted = new byte[salt.length + secret.length];
            System.arraycopy(salt, 0, salted, 0, salt.length);
            System.arraycopy(secret, 0, salted, salt.length, secret.length);
            byte[] hash = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSM3", Secures.PROVIDER)
                    .generateSecret(new javax.crypto.spec.PBEKeySpec(password.toCharArray(), salted, 8192, 256))
                    .getEncoded();
            byte[] stored = new byte[salt.length + hash.length];
            System.arraycopy(salt, 0, stored, 0, salt.length);
            System.arraycopy(hash, 0, stored, salt.length, hash.length);
            return Base64.getEncoder().encodeToString(stored);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void roundTrip() {
        String encoded = encoder.encode("Secret2026");
        assertTrue(encoder.matches("Secret2026", encoded));
        assertFalse(encoder.matches("Secret2027", encoded));
        // 胡椒值不同的系统上核对不过
        assertFalse(new Pbkdf2WithHmacSm3PasswordEncoder("other", LOW).matches("Secret2026", encoded));
    }

    @Test
    void theStoredValueStatesItsIterationsAndCarriesASixteenByteSalt() {
        String encoded = encoder.encode("Secret2026");

        String[] parts = encoded.split("\\$");
        assertEquals(3, parts.length, encoded);
        assertEquals(String.valueOf(LOW), parts[0]);
        assertEquals(16, Base64.getDecoder().decode(parts[1]).length);
        assertEquals(32, Base64.getDecoder().decode(parts[2]).length);
        // 同一个口令每次的盐不同
        assertNotEquals(encoded, encoder.encode("Secret2026"));
        // 盐 22 个字符、散列值 43 个字符（Base64 不补 =）。次数写到上限、再加上 {pbkdf2} 标识，也要放得进 100 个字符的口令列
        assertEquals(String.valueOf(LOW).length() + 1 + 22 + 1 + 43, encoded.length(), encoded);
        int longest = "{pbkdf2}".length()
                + String.valueOf(Pbkdf2WithHmacSm3PasswordEncoder.MAX_ITERATIONS).length() + 1 + 22 + 1 + 43;
        assertTrue(longest <= 100, "longest stored value: " + longest);
        // 逗号是历史密码的分隔符，不能出现
        assertFalse(encoded.contains(","), encoded);
    }

    @Test
    void theDefaultCostIsOneHundredThousandIterations() {
        assertTrue(new Pbkdf2WithHmacSm3PasswordEncoder("pepper").encode("Secret2026").startsWith("100000$"));
    }

    /**
     * 升级之前存下的值：照旧能登录，并答复“该换了”
     */
    @Test
    void aValueStoredByAnEarlierVersionStillMatchesAndAsksToBeUpgraded() {
        assertTrue(encoder.matches("Secret2026", LEGACY));
        assertFalse(encoder.matches("Secret2027", LEGACY));
        assertTrue(encoder.upgradeEncoding(LEGACY), "8-byte salt");

        Pbkdf2WithHmacSm3PasswordEncoder current = new Pbkdf2WithHmacSm3PasswordEncoder("pepper");
        assertTrue(current.matches("Secret2026", LEGACY));
        assertFalse(current.matches("Secret2027", LEGACY));
        assertTrue(current.upgradeEncoding(LEGACY));
    }

    /**
     * 配置的次数调高之后：已有的值照它自己写明的次数核对，答复“该换了”；换过之后不再换。调低不让已经保存的值降下来
     */
    @Test
    void raisingTheConfiguredCostUpgradesStoredValuesAndLoweringItDoesNot() {
        String low = encoder.encode("Secret2026");
        Pbkdf2WithHmacSm3PasswordEncoder raised = new Pbkdf2WithHmacSm3PasswordEncoder("pepper", LOW * 2);

        assertFalse(encoder.upgradeEncoding(low));
        assertTrue(raised.matches("Secret2026", low));
        assertFalse(raised.matches("Secret2027", low));
        assertTrue(raised.upgradeEncoding(low));

        String high = raised.encode("Secret2026");
        assertFalse(raised.upgradeEncoding(high));
        assertTrue(encoder.matches("Secret2026", high));
        assertFalse(encoder.upgradeEncoding(high), "a stronger stored value is kept");
    }

    @Test
    void missingOrMalformedStoredValuesNeverMatchAndAreNeverUpgraded() {
        for (String stored : new String[]{null, "", "0", "not base64 or hex!", "AAAA",
                // 新格式里参数不对的
                "100000$", "100000$$", "$AAAA$AAAA", "abc$AAAA$AAAA", "0$AAAA$AAAA", "-5$AAAA$AAAA",
                "100000$AAAA", "100000$AAAA$AAAA$AAAA", "100000$!!$AAAA",
                // 写明的次数大得离谱：不去算
                "2000000000$AAAAAAAAAAAAAAAAAAAAAA$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"}) {
            assertFalse(encoder.matches("anything", stored), String.valueOf(stored));
            assertFalse(encoder.upgradeEncoding(stored), String.valueOf(stored));
        }
    }

    @Test
    void theConfiguredCostHasAFloorAndACeiling() {
        assertThrows(IllegalArgumentException.class, () -> new Pbkdf2WithHmacSm3PasswordEncoder("pepper", 1000));
        assertThrows(IllegalArgumentException.class,
                () -> new Pbkdf2WithHmacSm3PasswordEncoder("pepper", Pbkdf2WithHmacSm3PasswordEncoder.MAX_ITERATIONS + 1));
    }

    /**
     * 核对一个次数低于当前配置的存储值时，把差的次数补算一遍：登录接口对不存在的用户名是拿一个按当前配置算出的假值核对的，
     * 不补的话，“旧值的账号答得快、不存在的用户名答得慢”，耗时就透露了用户名存不存在。
     * 这里比的是相差几十倍的两种情况，不是精确计时
     */
    @Test
    void checkingAWeakerStoredValueCostsAsMuchAsCheckingACurrentOne() {
        Pbkdf2WithHmacSm3PasswordEncoder current = new Pbkdf2WithHmacSm3PasswordEncoder("pepper", 400_000);
        String fresh = current.encode("Secret2026");
        // 预热
        current.matches("x", fresh);
        current.matches("x", LEGACY);
        encoder.matches("x", LEGACY);

        long started = System.nanoTime();
        current.matches("wrong", fresh);
        long freshNanos = System.nanoTime() - started;
        started = System.nanoTime();
        current.matches("wrong", LEGACY);
        long legacyNanos = System.nanoTime() - started;
        started = System.nanoTime();
        encoder.matches("wrong", LEGACY);
        long bareNanos = System.nanoTime() - started;

        // 不补的话 legacy 只要 bare 那么久（约为 fresh 的五十分之一）
        assertTrue(legacyNanos > freshNanos / 3, "legacy " + legacyNanos + " ns, fresh " + freshNanos + " ns");
        assertTrue(legacyNanos > bareNanos * 5, "legacy " + legacyNanos + " ns, bare " + bareNanos + " ns");
    }
}
