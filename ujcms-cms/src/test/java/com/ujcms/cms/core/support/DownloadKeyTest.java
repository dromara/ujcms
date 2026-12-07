package com.ujcms.cms.core.support;

import com.ujcms.common.security.Secures;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 附件下载地址的签名：以下载密钥为密钥的 HMAC-SM3，只对本文章、本时间有效。
 */
class DownloadKeyTest {
    private static final String SECRET = "abcdefghijklmnopqrstuvwxyz012345";

    @Test
    void keyIsHmacSm3OfIdAndTime() {
        assertEquals(Secures.hmacSm3Hex(SECRET, "42.1700000000000"), Utils.getDownloadKey(42L, 1700000000000L, SECRET));
    }

    @Test
    void validatesOnlyMatchingIdTimeAndSecret() {
        String key = Utils.getDownloadKey(42L, 1700000000000L, SECRET);
        assertTrue(Utils.validateDownloadKey(key, 42L, 1700000000000L, SECRET));
        assertFalse(Utils.validateDownloadKey(key, 43L, 1700000000000L, SECRET));
        assertFalse(Utils.validateDownloadKey(key, 42L, 1700000000001L, SECRET));
        assertFalse(Utils.validateDownloadKey(key, 42L, 1700000000000L, SECRET + "x"));
        assertFalse(Utils.validateDownloadKey(null, 42L, 1700000000000L, SECRET));
        assertFalse(Utils.validateDownloadKey(key, 42L, 1700000000000L, " "));
        // 早先的格式（SM3 杂凑 secret.id.time）不再被接受
        assertFalse(Utils.validateDownloadKey(Secures.sm3Hex(SECRET + ".42.1700000000000"), 42L, 1700000000000L, SECRET));
    }
}
