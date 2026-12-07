package com.ujcms.cms.core.component;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.ujcms.cms.core.service.args.ArticleArgs;
import com.ujcms.common.query.QueryInfo;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Array;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 排行列表的候选缓存：按浏览量、下载量、评论数等计数排序的文章列表（“本周最热”“下载排行”），把上一次查出的
 * 文章ID记 {@link #TTL_SECONDS} 秒。
 * <p>
 * 计数列在扩展表上，这类列表数据库只能把符合条件的文章全部关联出来再排序：十万篇文章时一次三百到八百毫秒，
 * 而且每个访问者看到的都一样。缓存命中时不直接用旧结果，而是只在这几篇候选文章里按原条件、原排序再查一次
 * （按主键取十来行，不到一毫秒）：已经下线、删除、移出该栏目、失去浏览权限的文章当即不再出现，次序和计数也是当前的；
 * 过期之前唯一不够新的是“刚挤进前几名的文章”，最多晚 {@link #TTL_SECONDS} 秒出现——浏览量本来就是每分钟才写回数据库一次。
 * <p>
 * 缓存在各节点的内存里，不经 Redis；事务之内不使用（见 {@code ArticleService#selectList(ArticleArgs, int, int)}）。
 *
 * @author PONY
 */
public class ArticleRankCache {
    /**
     * 候选的保留时间（秒）。与浏览量写回数据库的间隔（一分钟）相同
     */
    public static final int TTL_SECONDS = 60;
    /**
     * 最多缓存多少个列表
     */
    public static final int MAXIMUM_SIZE = 2000;
    /**
     * 只缓存取数范围（offset + limit）不超过这个值的列表
     */
    public static final int MAX_WINDOW = 200;

    /**
     * 计数列：这些列每次浏览、下载、评论、顶踩都在变，没有哪个索引能按它们给某个站点、某个栏目的文章排序
     */
    private static final Set<String> RANK_COLUMNS = Set.of(
            "articleExt_.views_", "articleExt_.day_views_", "articleExt_.week_views_", "articleExt_.month_views_",
            "articleExt_.quarter_views_", "articleExt_.year_views_", "articleExt_.downloads_",
            "articleExt_.comments_", "articleExt_.favorites_", "articleExt_.ups_", "articleExt_.downs_");

    private final Cache<String, long[]> cache = Caffeine.newBuilder()
            .maximumSize(MAXIMUM_SIZE)
            .expireAfterWrite(TTL_SECONDS, TimeUnit.SECONDS)
            .build();

    /**
     * 是不是排行列表：第一个排序项是计数列
     */
    public static boolean isRankOrder(QueryInfo queryInfo) {
        List<QueryInfo.OrderByCondition> orders = queryInfo.getOrderByConditions();
        if (orders == null || orders.isEmpty()) {
            return false;
        }
        QueryInfo.OrderByCondition first = orders.get(0);
        return first.getJsonColumn() == null && RANK_COLUMNS.contains(first.getColumn());
    }

    /**
     * 上次查出的文章ID；没有缓存或已过期时调用 {@code loader} 完整查询一次并记下。空数组表示没有查到文章。
     * 同一个列表同时来了多个请求，只有一个执行 {@code loader}，其余的等它的结果：过期的那一刻不会并发执行多条慢查询
     */
    public long[] get(String key, Supplier<long[]> loader) {
        return cache.get(key, ignored -> loader.get());
    }

    /**
     * 缓存键：全部查询条件（含排序）、栏目范围、数据权限与取数范围。条件按键名排序，写法不同而内容相同的查询共用一份
     */
    public static String key(ArticleArgs args, int offset, int limit) {
        StringBuilder buff = new StringBuilder(256);
        for (Map.Entry<String, Object> entry : new TreeMap<>(args.getQueryMap()).entrySet()) {
            buff.append(entry.getKey()).append('=');
            appendValue(buff, entry.getValue());
            buff.append('&');
        }
        buff.append("|c=");
        appendValue(buff, args.getChannelAncestorIds());
        buff.append("|o=");
        appendValue(buff, args.getOrgIds());
        buff.append("|or=");
        appendValue(buff, args.getOrgRoleIds());
        buff.append("|op=");
        appendValue(buff, args.getOrgPermIds());
        buff.append("|ar=");
        appendValue(buff, args.getArticleRoleIds());
        buff.append("|ao=");
        appendValue(buff, args.getArticleOrgIds());
        buff.append('|').append(offset).append(',').append(limit);
        return buff.toString();
    }

    private static void appendValue(StringBuilder buff, @Nullable Object value) {
        if (value == null) {
            buff.append('~');
        } else if (value instanceof Collection<?> collection) {
            buff.append('[');
            for (Object item : collection) {
                appendValue(buff, item);
                buff.append(',');
            }
            buff.append(']');
        } else if (value.getClass().isArray()) {
            buff.append('[');
            for (int i = 0, len = Array.getLength(value); i < len; i++) {
                appendValue(buff, Array.get(value, i));
                buff.append(',');
            }
            buff.append(']');
        } else {
            buff.append(value);
        }
    }
}
