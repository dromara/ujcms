package com.ujcms.common.captcha;

import org.springframework.cache.annotation.CacheConfig;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Cacheable;

/**
 * IP登录缓存
 *
 * @author PONY
 */
@CacheConfig(cacheNames = IpLoginCache.CACHE_NAME)
public class IpLoginCache {
    /**
     * 缓存名称
     */
    public static final String CACHE_NAME = "ipLogin";
    /**
     * 缓存过期时间。默认120分钟。
     */
    public static final int EXPIRES = 120;
    /**
     * 最大缓存数量。默认 100,000
     */
    public static final int MAXIMUM_SIZE = 100_000;

    @Cacheable
    public int getAttempts(String ip) {
        return 0;
    }

    @CachePut(key = "#ip")
    public int updateAttempts(String ip, int count) {
        return count;
    }

    @CacheEvict
    public void removeAttempts(String ip) {
    }

    /**
     * 这个 IP 上各账号的失败次数，形如 {@code 7:2,19:1}（用户ID:次数）。没有时为空串。
     * 与总次数存在同一个缓存里，键另加后缀：登录成功时只减去这个账号自己的失败次数（见 {@link IpLoginAttemptService#success}）
     */
    @Cacheable(key = "#ip + '" + ACCOUNTS_SUFFIX + "'")
    public String getAccounts(String ip) {
        return "";
    }

    @CachePut(key = "#ip + '" + ACCOUNTS_SUFFIX + "'")
    public String updateAccounts(String ip, String accounts) {
        return accounts;
    }

    @CacheEvict(key = "#ip + '" + ACCOUNTS_SUFFIX + "'")
    public void removeAccounts(String ip) {
    }

    /**
     * 分账号记录的缓存键后缀。IP 地址里不会出现竖线
     */
    static final String ACCOUNTS_SUFFIX = "|accounts";
}
