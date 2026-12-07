package com.ujcms.cms.core.support;

import com.ujcms.common.security.Secures;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 工具类
 *
 * @author PONY
 */
public class Utils {
    /**
     * 获取下载KEY，用于校验下载连接是否在有效期内，防止盗链
     *
     * @param id     文章ID
     * @param time   时间
     * @param secret 密钥
     * @return 以 secret 为密钥、对 id.time 计算的 HMAC-SM3（64 个十六进制字符）
     */
    public static String getDownloadKey(Long id, long time, String secret) {
        return Secures.hmacSm3Hex(secret, id + "." + time);
    }

    /**
     * 校验下载KEY是否合法。按常量时间比较，不因比较的耗时透露正确的前缀
     *
     * @param key    下载KEY
     * @param id     文章ID
     * @param time   时间
     * @param secret 密钥
     * @return 是否合法
     */
    public static boolean validateDownloadKey(@Nullable String key, Long id, long time, @Nullable String secret) {
        if (key == null || StringUtils.isBlank(secret)) {
            return false;
        }
        return MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8),
                getDownloadKey(id, time, secret).getBytes(StandardCharsets.UTF_8));
    }

    private Utils() {
    }
}
