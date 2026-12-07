package com.ujcms.cms.core;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Redis 缓存与 Elasticsearch 只在高级版及以上可用（N043）：低版本开启时启动即报出原因，高级版照常
 */
class CacheConfigEditionGuardTest {
    @Test
    void redisCacheBelowTier3FailsWithAReason() {
        MockEnvironment env = new MockEnvironment().withProperty("spring.cache.type", "redis");
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> CacheConfig.checkEditionFeatures(env, false));
        assertTrue(e.getMessage().contains("spring.cache.type=redis"));
        assertDoesNotThrow(() -> CacheConfig.checkEditionFeatures(env, true));
    }

    @Test
    void elasticsearchBelowTier3FailsWithAReason() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.data.elasticsearch.repositories.enabled", "true");
        assertThrows(IllegalStateException.class, () -> CacheConfig.checkEditionFeatures(env, false));
        assertDoesNotThrow(() -> CacheConfig.checkEditionFeatures(env, true));
    }

    @Test
    void defaultsPassOnEveryEdition() {
        MockEnvironment env = new MockEnvironment().withProperty("spring.cache.type", "caffeine");
        assertDoesNotThrow(() -> CacheConfig.checkEditionFeatures(env, false));
        assertDoesNotThrow(() -> CacheConfig.checkEditionFeatures(new MockEnvironment(), false));
    }
}
