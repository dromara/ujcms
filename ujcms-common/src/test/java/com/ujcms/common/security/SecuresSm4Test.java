package com.ujcms.common.security;

import org.apache.commons.lang3.ArrayUtils;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SM4-GCM 的初始向量：16 个随机字节；早先以 16 个随机字母和数字作 IV 写成的密文照样解得开。
 */
class SecuresSm4Test {
    private static final byte[] KEY = "0123456789ABCDEF".getBytes(StandardCharsets.US_ASCII);

    @Test
    void ivIsRandomBytes_andRoundTrips() throws Exception {
        Set<Integer> highBytes = new HashSet<>();
        for (int i = 0; i < 64; i++) {
            byte[] cipher = Secures.sm4Encrypt("ujcms".getBytes(StandardCharsets.UTF_8), KEY);
            byte[] iv = ArrayUtils.subarray(cipher, 0, Secures.SM4_LENGTH);
            for (byte b : iv) {
                highBytes.add(b & 0x80);
            }
            assertEquals("ujcms", new String(Secures.sm4Decrypt(cipher, KEY), StandardCharsets.UTF_8));
        }
        // 字母和数字的字节最高位恒为 0；随机字节 64×16 次里必然出现最高位为 1 的
        assertTrue(highBytes.contains(0x80));
    }

    @Test
    void legacyAlphanumericIvStillDecrypts() throws Exception {
        byte[] iv = Secures.randomAlphanumeric(Secures.SM4_LENGTH).getBytes(StandardCharsets.US_ASCII);
        byte[] body = Secures.sm4("旧密文".getBytes(StandardCharsets.UTF_8), KEY, iv, Secures.CipherMode.ENCRYPT);
        byte[] stored = ArrayUtils.addAll(iv, body);
        assertEquals("旧密文", new String(Secures.sm4Decrypt(stored, KEY), StandardCharsets.UTF_8));
    }
}
