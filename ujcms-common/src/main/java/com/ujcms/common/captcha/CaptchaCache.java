package com.ujcms.common.captcha;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheConfig;
import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Cacheable;

import java.util.function.Supplier;

/**
 * 验证码缓存
 *
 * @author PONY
 */
@CacheConfig(cacheNames = CaptchaCache.CACHE_NAME)
public class CaptchaCache {
    private static final Logger logger = LoggerFactory.getLogger(CaptchaCache.class);

    /**
     * 缓存名称
     */
    public static final String CACHE_NAME = "captcha";

    @Cacheable
    public int getAttempts(String sign) {
        logger.debug("getAttempts({})", sign);
        return 0;
    }

    @CachePut(key = "#sign")
    public int updateAttempts(String sign, int count) {
        return count;
    }

    /**
     * 占用这道题：同时提交同一道题的几个请求里，只有一个得到 {@code true}。
     * <p>
     * “读出次数、再写成已使用”是两次缓存调用，同时到达的请求读到的都是“未使用”：一道答对的题可以同时用好几次。
     * 这里用缓存的 {@code putIfAbsent}（Caffeine、Redis 上都是一步完成）在“已使用”的键上抢占
     *
     * @param sign 题目令牌的签名
     * @return 是否由这次调用占用到
     */
    public boolean claim(String sign) {
        CacheManager manager = cacheManager == null ? null : cacheManager.get();
        Cache cache = manager == null ? null : manager.getCache(CACHE_NAME);
        if (cache == null) {
            // 没有缓存可用（不应出现）：退回到按次数判断，不因此拒绝所有人
            logger.warn("Cache '{}' not available, captcha claim is not atomic", CACHE_NAME);
            return true;
        }
        return cache.putIfAbsent(USED_PREFIX + sign, Boolean.TRUE) == null;
    }

    /**
     * “已使用”标记的键前缀。签名是 Base64URL，不含冒号
     */
    static final String USED_PREFIX = "used:";

    @Nullable
    private final Supplier<CacheManager> cacheManager;

    public CaptchaCache() {
        this.cacheManager = null;
    }

    /**
     * @param cacheManager 缓存管理器。延迟获取：缓存配置在这个 Bean 之后才就绪
     */
    public CaptchaCache(Supplier<CacheManager> cacheManager) {
        this.cacheManager = cacheManager;
    }
}
