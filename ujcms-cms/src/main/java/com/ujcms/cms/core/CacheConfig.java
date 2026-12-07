package com.ujcms.cms.core;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.ujcms.cms.core.component.ContentStatCache;
import com.ujcms.cms.core.component.IpInteractionCache;
import com.ujcms.cms.core.domain.cache.GlobalSpringCache;
import com.ujcms.cms.core.domain.cache.GroupSpringCache;
import com.ujcms.cms.core.domain.cache.SiteSpringCache;
import com.ujcms.common.captcha.CaptchaCache;
import com.ujcms.common.captcha.CaptchaProperties;
import com.ujcms.common.captcha.IpLoginCache;
import com.ujcms.common.captcha.IpSubmitCache;
import com.ujcms.common.sms.IpSmsCache;
import com.ujcms.common.sms.SmsCooldownCache;
import com.ujcms.common.social.FriendRequestCache;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.autoconfigure.cache.CacheManagerCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;

import java.util.concurrent.TimeUnit;

/**
 * 缓存 配置
 *
 * @author PONY
 */
@Configuration
@EnableCaching
public class CacheConfig {
    /**
     * 高级版（T3）的配置类：Redis 缓存的各项过期设置与 Elasticsearch 的全文检索实现都在它所在的包里
     */
    static final String T3_CONFIG_CLASS = "com.ujcms.cms.commercial.t3.CommercialT3Config";

    /**
     * Redis 缓存、Elasticsearch 只在高级版及以上可用。低版本里开启它们时启动即报出原因：否则 Redis 缓存没有过期设置，
     * 登录失败、验证码、发送频率等计数器永不过期（被封的 IP 一直被封）；开启 Elasticsearch 则以“找不到 ArticleLucene”启动失败
     */
    @Bean
    public static BeanFactoryPostProcessor editionFeatureGuard(Environment environment) {
        return beanFactory -> checkEditionFeatures(environment,
                ClassUtils.isPresent(T3_CONFIG_CLASS, CacheConfig.class.getClassLoader()));
    }

    static void checkEditionFeatures(Environment environment, boolean tier3) {
        if (tier3) {
            return;
        }
        if ("redis".equalsIgnoreCase(environment.getProperty("spring.cache.type"))) {
            throw new IllegalStateException("spring.cache.type=redis requires UJCMS 高级版 (T3) or above; "
                    + "this edition has no expiry settings for the Redis caches. Use spring.cache.type=caffeine.");
        }
        if (environment.getProperty("spring.data.elasticsearch.repositories.enabled", Boolean.class, false)) {
            throw new IllegalStateException("spring.data.elasticsearch.repositories.enabled=true requires UJCMS 高级版 (T3) "
                    + "or above; this edition searches with the built-in Lucene index. Set it to false.");
        }
    }

    @Bean
    @ConditionalOnProperty(prefix = "spring.cache", name = "type", havingValue = "caffeine", matchIfMissing = true)
    public CacheManagerCustomizer<CaffeineCacheManager> caffeineCacheManagerCustomizer(
            CaptchaProperties captchaProps) {
        return cacheManager -> {
            // 内容统计缓存
            cacheManager.registerCustomCache(ContentStatCache.CACHE_NAME, Caffeine.newBuilder()
                    .expireAfterWrite(ContentStatCache.EXPIRES_MINUTE, TimeUnit.MINUTES)
                    .maximumSize(ContentStatCache.MAXIMUM_SIZE).recordStats().build());
            // 验证码尝试次数缓存
            cacheManager.registerCustomCache(CaptchaCache.CACHE_NAME, Caffeine.newBuilder()
                    .expireAfterWrite(captchaProps.getExpires(), TimeUnit.MINUTES)
                    .maximumSize(captchaProps.getMaximumSize()).recordStats().build());
            // IP登录尝试次数缓存
            cacheManager.registerCustomCache(IpLoginCache.CACHE_NAME, Caffeine.newBuilder()
                    .expireAfterWrite(IpLoginCache.EXPIRES, TimeUnit.MINUTES)
                    .maximumSize(IpLoginCache.MAXIMUM_SIZE).recordStats().build());
            // IP互动提交次数缓存（评论、留言等的免验证额度）
            cacheManager.registerCustomCache(IpSubmitCache.CACHE_NAME, Caffeine.newBuilder()
                    .expireAfterWrite(IpSubmitCache.EXPIRES, TimeUnit.MINUTES)
                    .maximumSize(IpSubmitCache.MAXIMUM_SIZE).recordStats().build());
            // IP短信发送次数缓存
            cacheManager.registerCustomCache(IpSmsCache.CACHE_NAME, Caffeine.newBuilder()
                    .expireAfterWrite(IpSmsCache.EXPIRES, TimeUnit.MINUTES)
                    .maximumSize(IpSmsCache.MAXIMUM_SIZE).recordStats().build());
            // 验证码发送冷却缓存
            cacheManager.registerCustomCache(SmsCooldownCache.CACHE_NAME, Caffeine.newBuilder()
                    .expireAfterWrite(SmsCooldownCache.EXPIRES_SECONDS, TimeUnit.SECONDS)
                    .maximumSize(SmsCooldownCache.MAXIMUM_SIZE).recordStats().build());
            // IP匿名互动（投票/调查/顶踩）限流次数缓存
            cacheManager.registerCustomCache(IpInteractionCache.CACHE_NAME, Caffeine.newBuilder()
                    .expireAfterWrite(IpInteractionCache.EXPIRES_MINUTE, TimeUnit.MINUTES)
                    .maximumSize(IpInteractionCache.MAXIMUM_SIZE).recordStats().build());
            // 好友申请次数缓存
            cacheManager.registerCustomCache(FriendRequestCache.CACHE_NAME, Caffeine.newBuilder()
                    .expireAfterWrite(FriendRequestCache.EXPIRES, TimeUnit.MINUTES)
                    .maximumSize(FriendRequestCache.MAXIMUM_SIZE).recordStats().build());
            // MyBatis二级缓存：GlobalSpringCache
            cacheManager.registerCustomCache(GlobalSpringCache.CACHE_NAME, Caffeine.newBuilder()
                    .expireAfterWrite(GlobalSpringCache.EXPIRES, TimeUnit.MINUTES)
                    .maximumSize(GlobalSpringCache.MAXIMUM_SIZE).recordStats().build());
            // MyBatis二级缓存：ConfigSpringCache
            cacheManager.registerCustomCache(SiteSpringCache.CACHE_NAME, Caffeine.newBuilder()
                    .expireAfterWrite(SiteSpringCache.EXPIRES, TimeUnit.MINUTES)
                    .maximumSize(SiteSpringCache.MAXIMUM_SIZE).recordStats().build());
            // MyBatis二级缓存：GroupSpringCache
            cacheManager.registerCustomCache(GroupSpringCache.CACHE_NAME, Caffeine.newBuilder()
                    .expireAfterWrite(GroupSpringCache.EXPIRES, TimeUnit.MINUTES)
                    .maximumSize(GroupSpringCache.MAXIMUM_SIZE).recordStats().build());
        };
    }

    @Bean
    public FriendRequestCache friendRequestCache() {
        return new FriendRequestCache();
    }

    @Bean
    public GlobalSpringCache globalSpringCache() {
        return new GlobalSpringCache();
    }

    @Bean
    public SiteSpringCache siteSpringCache() {
        return new SiteSpringCache();
    }

    @Bean
    public GroupSpringCache groupSpringCache() {
        return new GroupSpringCache();
    }
}
