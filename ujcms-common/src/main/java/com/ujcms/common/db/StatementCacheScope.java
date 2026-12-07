package com.ujcms.common.db;

import org.apache.ibatis.cache.CacheKey;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 二级缓存在“一条语句之内”的读取记忆。
 * <p>
 * 二级缓存里存的是序列化后的字节，每次命中都要反序列化出一份新对象。列表查询的结果映射里有嵌套查询（文章的站点、
 * 栏目、组织……），一页二十篇文章、同一个站点，就要把站点反序列化二十次——文章列表页的 CPU 有一成多花在这里。
 * 本类让同一条语句（含它的嵌套查询）之内，同一个缓存键只反序列化一次，之后的命中直接用这一份对象。
 * <p>
 * 行与行共用嵌套对象并不是新的行为：二级缓存未命中时，MyBatis 的一级缓存本来就让同一条语句里各行共用同一个对象。
 * 范围只到最外层语句返回为止，语句之间、请求之间仍然各自反序列化，互不共用。
 * <p>
 * 用法：{@link ScopeInterceptor} 注册为 MyBatis 插件，划定语句的起止；二级缓存的实现类读取时调用 {@link #read}，
 * 写入、删除、清空时调用 {@link #forget} / {@link #forgetAll}。
 *
 * @author PONY
 */
public final class StatementCacheScope {
    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

    private static final class Scope {
        private int depth;
        private final Map<Object, Object> values = new HashMap<>();
    }

    /**
     * 读取缓存对象：语句范围内已经读过这个键，就用上次的对象；否则用 {@code loader} 读取并记下。
     * 不在任何语句之内（范围未开启）时每次都调用 {@code loader}
     *
     * @param key    缓存键
     * @param loader 真正的读取（取出字节并反序列化）；没有缓存时返回 {@code null}
     */
    @Nullable
    public static Object read(Object key, Supplier<@Nullable Object> loader) {
        Scope scope = CURRENT.get();
        if (scope == null) {
            return loader.get();
        }
        Object value = scope.values.get(key);
        if (value == null) {
            value = loader.get();
            if (value != null) {
                scope.values.put(key, value);
            }
        }
        return value;
    }

    /**
     * 缓存里这个键被写入或删除了：语句范围内不再用旧对象
     */
    public static void forget(Object key) {
        Scope scope = CURRENT.get();
        if (scope != null) {
            scope.values.remove(key);
        }
    }

    /**
     * 缓存被清空了：语句范围内不再用任何旧对象
     */
    public static void forgetAll() {
        Scope scope = CURRENT.get();
        if (scope != null) {
            scope.values.clear();
        }
    }

    static void enter() {
        Scope scope = CURRENT.get();
        if (scope == null) {
            scope = new Scope();
            CURRENT.set(scope);
        }
        scope.depth += 1;
    }

    static void exit() {
        Scope scope = CURRENT.get();
        if (scope != null && --scope.depth <= 0) {
            CURRENT.remove();
        }
    }

    static boolean isActive() {
        return CURRENT.get() != null;
    }

    /**
     * MyBatis 插件：最外层查询开始时开启范围，返回（或抛出异常）时关闭。嵌套查询、延迟加载触发的查询再次进入时只计层数
     */
    @Intercepts({
            @Signature(type = Executor.class, method = "query",
                    args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
            @Signature(type = Executor.class, method = "query",
                    args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class,
                            CacheKey.class, BoundSql.class})})
    public static class ScopeInterceptor implements Interceptor {
        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            enter();
            try {
                return invocation.proceed();
            } finally {
                exit();
            }
        }
    }

    private StatementCacheScope() {
    }
}
