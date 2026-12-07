package com.ujcms.common.db;

import org.apache.ibatis.plugin.Invocation;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * @author PONY
 */
class StatementCacheScopeTest {
    private final StatementCacheScope.ScopeInterceptor interceptor = new StatementCacheScope.ScopeInterceptor();

    private Object inStatement(Invocation body) throws Throwable {
        return interceptor.intercept(body);
    }

    private static Invocation invocation(ThrowingSupplier body) throws Exception {
        Invocation invocation = mock(Invocation.class);
        when(invocation.proceed()).thenAnswer(ignored -> body.get());
        return invocation;
    }

    @FunctionalInterface
    private interface ThrowingSupplier {
        Object get() throws Throwable;
    }

    @Test
    void outsideAStatementEveryReadLoads() {
        AtomicInteger loads = new AtomicInteger();

        Object first = StatementCacheScope.read("k", () -> new Object[]{loads.incrementAndGet()});
        Object second = StatementCacheScope.read("k", () -> new Object[]{loads.incrementAndGet()});

        assertNotSame(first, second);
        assertEquals(2, loads.get());
    }

    @Test
    void insideAStatementTheSameKeyLoadsOnce() throws Throwable {
        AtomicInteger loads = new AtomicInteger();

        inStatement(invocation(() -> {
            Object first = StatementCacheScope.read("k", () -> new Object[]{loads.incrementAndGet()});
            Object second = StatementCacheScope.read("k", () -> new Object[]{loads.incrementAndGet()});
            Object other = StatementCacheScope.read("other", () -> new Object[]{loads.incrementAndGet()});
            assertSame(first, second);
            assertNotSame(first, other);
            return null;
        }));

        assertEquals(2, loads.get());
        // 语句返回后范围关闭，下一条语句重新读取
        assertFalse(StatementCacheScope.isActive());
        inStatement(invocation(() -> StatementCacheScope.read("k", () -> new Object[]{loads.incrementAndGet()})));
        assertEquals(3, loads.get());
    }

    @Test
    void aMissIsNotRemembered() throws Throwable {
        AtomicInteger loads = new AtomicInteger();

        inStatement(invocation(() -> {
            assertNull(StatementCacheScope.read("k", () -> {
                loads.incrementAndGet();
                return null;
            }));
            return StatementCacheScope.read("k", () -> "value-" + loads.incrementAndGet());
        }));

        assertEquals(2, loads.get());
    }

    @Test
    void aWriteOrAClearDropsWhatWasRead() throws Throwable {
        AtomicInteger loads = new AtomicInteger();

        inStatement(invocation(() -> {
            StatementCacheScope.read("a", loads::incrementAndGet);
            StatementCacheScope.read("b", loads::incrementAndGet);
            StatementCacheScope.forget("a");
            StatementCacheScope.read("a", loads::incrementAndGet);
            StatementCacheScope.read("b", loads::incrementAndGet);
            assertEquals(3, loads.get());
            StatementCacheScope.forgetAll();
            StatementCacheScope.read("b", loads::incrementAndGet);
            return null;
        }));

        assertEquals(4, loads.get());
    }

    @Test
    void aNestedQueryStaysInTheOuterScopeAndAFailureClosesIt() throws Throwable {
        AtomicInteger loads = new AtomicInteger();

        assertThrows(IllegalStateException.class, () -> inStatement(invocation(() -> {
            Object outer = StatementCacheScope.read("k", () -> new Object[]{loads.incrementAndGet()});
            // 延迟加载、嵌套查询再次进入拦截器：仍是同一个范围，返回后外层范围还在
            Object inner = inStatement(invocation(
                    () -> StatementCacheScope.read("k", () -> new Object[]{loads.incrementAndGet()})));
            assertSame(outer, inner);
            assertSame(outer, StatementCacheScope.read("k", () -> new Object[]{loads.incrementAndGet()}));
            throw new IllegalStateException("query failed");
        })));

        assertEquals(1, loads.get());
        assertFalse(StatementCacheScope.isActive());
    }
}
