package com.ujcms.common.captcha;

import com.ujcms.common.ip.IpAddresses;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * IP登录尝试 Service。
 * <p>
 * 计数键由 {@link IpAddresses#throttleKey(String, int)} 派生：IPv4 按地址，IPv6 按前缀（默认 /64）分组，
 * 避免隐私扩展地址轮换绕过锁定。调用方传入的仍是完整 IP，登录日志等记录不受影响。
 * <p>
 * 除了这个 IP 的失败总数，另记这些失败各是冲着哪个账号的。登录成功时只减去<b>这个账号</b>在这个 IP 上的失败次数：
 * 以前是任何一次登录成功都把整个 IP 的失败次数清零，有一个自己的账号（前台可以自行注册）的人，每猜别人几次就登录一次
 * 自己的账号，“失败几次后要人机验证、失败几次后禁止登录”永远达不到。分账号减，办公室共用一个出口 IP 时各人输错了
 * 再输对仍然各自归零，猜别人口令的那些失败则一直留着，直到过期。
 *
 * @author PONY
 */
public class IpLoginAttemptService {
    /**
     * 一个 IP 上最多分别记多少个账号的失败次数。超出的只计入总数（登录成功时减不掉，偏严）：
     * 对着许多用户名各试一次的做法，不能让这条记录无限变长
     */
    static final int MAX_ACCOUNTS = 16;
    private static final int STRIPES = 64;

    private final IpLoginCache cache;
    private final int ipv6PrefixLength;
    /**
     * 按键分段的锁：缓存只有“读”和“写”，没有“加一”，同一个键的读改写要串行，否则同时到达的失败互相覆盖。
     * 只在本进程内有效；多个节点共用 Redis 时节点之间仍可能少计，账号的失败次数（在数据库里）才是严格的上限
     */
    private final Object[] locks = new Object[STRIPES];

    public IpLoginAttemptService(IpLoginCache cache) {
        this(cache, IpAddresses.DEFAULT_IPV6_THROTTLE_PREFIX_LENGTH);
    }

    /**
     * @param ipv6PrefixLength IPv6 分组前缀长度（位），128 表示按单个地址
     */
    public IpLoginAttemptService(IpLoginCache cache, int ipv6PrefixLength) {
        this.cache = cache;
        this.ipv6PrefixLength = ipv6PrefixLength;
        for (int i = 0; i < STRIPES; i++) {
            locks[i] = new Object();
        }
    }

    /**
     * 记一次失败
     *
     * @param userId 冲着哪个账号的。用户名不存在时为 {@code null}：只计入总数
     */
    public void failure(String ip, @Nullable Long userId) {
        String key = key(ip);
        synchronized (lock(key)) {
            cache.updateAttempts(key, cache.getAttempts(key) + 1);
            if (userId == null) {
                return;
            }
            Map<Long, Integer> accounts = parse(cache.getAccounts(key));
            if (accounts.containsKey(userId) || accounts.size() < MAX_ACCOUNTS) {
                accounts.merge(userId, 1, Integer::sum);
                cache.updateAccounts(key, format(accounts));
            }
        }
    }

    /**
     * 这个账号登录成功：从这个 IP 的失败总数里减去它自己的失败次数。别的账号的失败次数不动
     */
    public void success(String ip, Long userId) {
        String key = key(ip);
        synchronized (lock(key)) {
            Map<Long, Integer> accounts = parse(cache.getAccounts(key));
            Integer own = accounts.remove(userId);
            if (own == null) {
                return;
            }
            int total = cache.getAttempts(key) - own;
            if (total > 0) {
                cache.updateAttempts(key, total);
            } else {
                cache.removeAttempts(key);
            }
            if (accounts.isEmpty()) {
                cache.removeAccounts(key);
            } else {
                cache.updateAccounts(key, format(accounts));
            }
        }
    }

    public boolean isExcessive(String ip, int maxAttempts) {
        return maxAttempts > 0 && cache.getAttempts(key(ip)) >= maxAttempts;
    }

    private String key(String ip) {
        return IpAddresses.throttleKey(ip, ipv6PrefixLength);
    }

    private Object lock(String key) {
        return locks[Math.floorMod(key.hashCode(), STRIPES)];
    }

    /**
     * {@code 7:2,19:1} → {7=2, 19=1}。写不对的项忽略
     */
    static Map<Long, Integer> parse(@Nullable String accounts) {
        Map<Long, Integer> map = new LinkedHashMap<>();
        if (accounts == null || accounts.isEmpty()) {
            return map;
        }
        for (String item : accounts.split(",")) {
            int colon = item.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            try {
                map.put(Long.valueOf(item.substring(0, colon)), Integer.valueOf(item.substring(colon + 1)));
            } catch (NumberFormatException e) {
                // 忽略
            }
        }
        return map;
    }

    static String format(Map<Long, Integer> accounts) {
        StringBuilder sb = new StringBuilder();
        accounts.forEach((id, count) -> {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id).append(':').append(count);
        });
        return sb.toString();
    }
}
