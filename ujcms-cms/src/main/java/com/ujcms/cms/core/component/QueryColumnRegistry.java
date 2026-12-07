package com.ujcms.cms.core.component;

import com.ujcms.common.query.QueryParser;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 数据库里各表有哪些列，供查询解析器判断查询条件、排序里的字段是否存在（{@link QueryParser#setColumnChecker}）。
 * <p>
 * 请求可以带查询条件（{@code Q_}）与排序（{@code orderBy}），字段名原样拼进语句。以前写了不存在的字段，数据库报语法错误，
 * 接口回答 500；现在解析时就回答 400。列取自数据库元数据：表里真有的列一定放行，不会误拒。元数据里没有的 {@code ujcms_} 表
 * （表名写错了）拒绝；读不到元数据、或者其它前缀的表，放行，交给数据库判断。
 * <p>
 * 第一次用到时一次读出全部 {@code ujcms_} 表的列；读到的是空的（表还没建好），一分钟后再读。表结构由 Liquibase
 * 在启动时变更，运行期间不变，读到后不再刷新。
 *
 * @author PONY
 */
@Component
public class QueryColumnRegistry {
    private static final Logger logger = LoggerFactory.getLogger(QueryColumnRegistry.class);
    private static final long RETRY_MILLIS = 60_000;

    private final DataSource dataSource;
    @Nullable
    private volatile Map<String, Set<String>> columns;
    private volatile long lastAttempt;

    public QueryColumnRegistry(DataSource dataSource) {
        this.dataSource = dataSource;
        QueryParser.setColumnChecker(this::exists);
    }

    /**
     * 表里是否有这一列。元数据读到了、却没有的 {@code ujcms_} 表返回 {@code false}（表名写错了：{@code ujcms_} 表都在元数据里，
     * 放行的话数据库报语法错误、接口回答 500）；读不到元数据、或其它前缀的表返回 {@code true}，交给数据库判断
     *
     * @param table  表名，如 {@code ujcms_article}
     * @param column 列名，如 {@code title_}
     */
    public boolean exists(String table, String column) {
        Map<String, Set<String>> all = load();
        String name = table.toLowerCase(Locale.ROOT);
        Set<String> tableColumns = all.get(name);
        if (tableColumns == null) {
            return all.isEmpty() || !name.startsWith(QueryParser.TABLE_PREFIX);
        }
        return tableColumns.contains(column.toLowerCase(Locale.ROOT));
    }

    private Map<String, Set<String>> load() {
        Map<String, Set<String>> loaded = columns;
        if (loaded != null) {
            return loaded;
        }
        synchronized (this) {
            loaded = columns;
            if (loaded != null) {
                return loaded;
            }
            long now = System.currentTimeMillis();
            if (now - lastAttempt < RETRY_MILLIS) {
                return Map.of();
            }
            lastAttempt = now;
            loaded = read();
            if (!loaded.isEmpty()) {
                columns = loaded;
            }
            return loaded;
        }
    }

    private Map<String, Set<String>> read() {
        Map<String, Set<String>> result = new HashMap<>(256);
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData meta = connection.getMetaData();
            String escape = meta.getSearchStringEscape();
            // 前缀里的下划线在元数据的匹配模式里是通配符，转义后精确匹配
            String pattern = (escape != null && !escape.isEmpty()
                    ? QueryParser.TABLE_PREFIX.replace("_", escape + "_") : QueryParser.TABLE_PREFIX) + "%";
            if (meta.storesUpperCaseIdentifiers()) {
                pattern = pattern.toUpperCase(Locale.ROOT);
            }
            try (ResultSet rs = meta.getColumns(connection.getCatalog(), schemaOf(connection), pattern, "%")) {
                while (rs.next()) {
                    result.computeIfAbsent(rs.getString("TABLE_NAME").toLowerCase(Locale.ROOT),
                            key -> new HashSet<>()).add(rs.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
                }
            }
        } catch (SQLException | RuntimeException e) {
            logger.warn("Cannot read table columns from database metadata; query fields are not checked", e);
            return Map.of();
        }
        return result;
    }

    /**
     * 当前模式：PostgreSQL、达梦等按模式区分同名表；MySQL 没有模式（{@code null}，按库即 catalog 区分）
     */
    @Nullable
    private static String schemaOf(Connection connection) {
        try {
            return connection.getSchema();
        } catch (SQLException | AbstractMethodError e) {
            return null;
        }
    }
}
