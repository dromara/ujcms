package com.ujcms.common.captcha;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 同一 IP 的登录失败次数：登录成功只减去<b>这个账号</b>在这个 IP 上的失败，别人的不动。
 * <p>
 * 以前任何一次登录成功都把整个 IP 的次数清零：有一个自己的账号的人，每猜别人两次就登录一次自己的账号，
 * “失败几次后要人机验证、失败几次后禁止登录”永远达不到。
 */
class IpLoginAttemptServiceTest {
    private static final String IP = "203.0.113.9";
    private static final long VICTIM = 7L;
    private static final long ATTACKER = 99L;

    private final MapIpLoginCache cache = new MapIpLoginCache();
    private final IpLoginAttemptService service = new IpLoginAttemptService(cache);

    @Test
    void anotherAccountsSuccessForgivesNothing() {
        service.failure(IP, VICTIM);
        service.failure(IP, VICTIM);
        // 攻击者登录自己的账号，想把次数清掉
        service.success(IP, ATTACKER);
        service.failure(IP, VICTIM);

        assertTrue(service.isExcessive(IP, 3), "对别人的三次失败都还在");
    }

    @Test
    void oneSuccessForgivesThatAccountsOwnFailures() {
        // 办公室共用一个出口 IP：自己输错两次再输对，自己的那两次不留下
        service.failure(IP, VICTIM);
        service.failure(IP, VICTIM);
        service.failure(IP, ATTACKER);
        service.success(IP, VICTIM);

        assertTrue(service.isExcessive(IP, 1));
        assertFalse(service.isExcessive(IP, 2), "只剩另一个账号的一次");

        service.success(IP, ATTACKER);
        assertFalse(service.isExcessive(IP, 1), "都减完了");
    }

    @Test
    void failuresAgainstUnknownNamesStayUntilTheyExpire() {
        service.failure(IP, null);
        service.failure(IP, null);
        service.failure(IP, null);
        service.success(IP, ATTACKER);

        assertTrue(service.isExcessive(IP, 3), "冲着不存在的用户名的失败，谁登录成功都减不掉");
    }

    @Test
    void accountsBeyondTheCapCountTowardTheTotalOnly() {
        for (long id = 1; id <= IpLoginAttemptService.MAX_ACCOUNTS + 5; id++) {
            service.failure(IP, id);
        }
        assertTrue(service.isExcessive(IP, IpLoginAttemptService.MAX_ACCOUNTS + 5));
        assertEquals(IpLoginAttemptService.MAX_ACCOUNTS,
                IpLoginAttemptService.parse(cache.getAccounts(IP)).size(), "分账号的记录不无限变长");

        // 超出上限的那几个账号登录成功，减不掉任何次数（偏严）
        service.success(IP, IpLoginAttemptService.MAX_ACCOUNTS + 5L);
        assertTrue(service.isExcessive(IP, IpLoginAttemptService.MAX_ACCOUNTS + 5));
    }

    @Test
    void failuresArrivingTogetherAreAllCounted() throws InterruptedException {
        int threads = 16;
        int perThread = 50;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                for (int j = 0; j < perThread; j++) {
                    service.failure(IP, VICTIM);
                }
            });
        }
        tasks.forEach(pool::execute);
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));

        assertEquals(threads * perThread, cache.getAttempts(IP), "读改写要串行，同时到达的失败不能互相覆盖");
        assertEquals(threads * perThread, IpLoginAttemptService.parse(cache.getAccounts(IP)).get(VICTIM));
    }

    @Test
    void theAccountsEntryRoundTrips() {
        Map<Long, Integer> parsed = IpLoginAttemptService.parse("7:2,19:1,bad,:3,x:y");
        assertEquals(Map.of(7L, 2, 19L, 1), parsed);
        assertEquals("7:2,19:1", IpLoginAttemptService.format(parsed));
        assertTrue(IpLoginAttemptService.parse("").isEmpty());
        assertTrue(IpLoginAttemptService.parse(null).isEmpty());
    }

    /**
     * 测试用的缓存：没有 Spring 缓存代理时 {@link IpLoginCache} 的注解不生效，这里用 Map 实现
     */
    private static final class MapIpLoginCache extends IpLoginCache {
        private final Map<String, Integer> attempts = new ConcurrentHashMap<>();
        private final Map<String, String> accounts = new ConcurrentHashMap<>();

        @Override
        public int getAttempts(String ip) {
            return attempts.getOrDefault(ip, 0);
        }

        @Override
        public int updateAttempts(String ip, int count) {
            attempts.put(ip, count);
            return count;
        }

        @Override
        public void removeAttempts(String ip) {
            attempts.remove(ip);
        }

        @Override
        public String getAccounts(String ip) {
            return accounts.getOrDefault(ip, "");
        }

        @Override
        public String updateAccounts(String ip, String value) {
            accounts.put(ip, value);
            return value;
        }

        @Override
        public void removeAccounts(String ip) {
            accounts.remove(ip);
        }
    }
}
