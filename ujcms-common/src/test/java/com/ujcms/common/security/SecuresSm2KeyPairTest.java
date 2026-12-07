package com.ujcms.common.security;

import com.ujcms.common.web.exception.Http400Exception;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * SM2 QD 密钥对的形制：公钥 04||X||Y（65 字节）、私钥 D 定长 32 字节，HEX 长度恒为 130 / 64——
 * 不随 BigInteger 符号字节或前导零波动，且每一对都能完成加解密往返。
 */
class SecuresSm2KeyPairTest {

    @Test
    void qdKeyPairHasFixedHexLength_andRoundTrips() {
        // 约一半的 D 值最高位为 1，未定长前会带出 33 字节；抽样 64 次足以覆盖
        for (int i = 0; i < 64; i++) {
            Secures.Pair pair = Secures.generateSm2QdKeyPair();
            assertEquals(130, pair.getPublicKey().length(), pair.getPublicKey());
            assertEquals(64, pair.getPrivateKey().length(), pair.getPrivateKey());
            String cipher = Secures.sm2Encrypt("ujcms", pair.getPublicKey());
            assertEquals("ujcms", Secures.sm2Decrypt(cipher, pair.getPrivateKey()));
        }
    }

    /**
     * 客户端提交的密文解不开——不是 Base64、没有补 04、被截断、用别的公钥加密——是调用方的错误（400），不是服务器错误
     */
    @Test
    void anUndecryptableCiphertextIsABadRequest() {
        Secures.Pair pair = Secures.generateSm2QdKeyPair();
        Secures.Pair other = Secures.generateSm2QdKeyPair();
        String cipher = Secures.sm2Encrypt("ujcms", pair.getPublicKey());
        byte[] raw = Base64.getDecoder().decode(cipher);
        String withoutPointPrefix = Base64.getEncoder().encodeToString(Arrays.copyOfRange(raw, 1, raw.length));
        String truncated = Base64.getEncoder().encodeToString(Arrays.copyOf(raw, raw.length / 2));
        byte[] flipped = raw.clone();
        flipped[flipped.length - 1] ^= 0x01;

        for (String bad : new String[]{"", "plain-text-password", "%%%not-base64%%%", "AAAA", withoutPointPrefix,
                truncated, Base64.getEncoder().encodeToString(flipped),
                Secures.sm2Encrypt("ujcms", other.getPublicKey())}) {
            Http400Exception e = assertThrows(Http400Exception.class,
                    () -> Secures.sm2Decrypt(bad, pair.getPrivateKey()), bad);
            assertEquals("error.passwordCipherInvalid", e.getMessage());
        }
    }
}
