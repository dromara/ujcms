package com.ujcms.cms.core.mapper;

import com.ujcms.common.query.QueryInfo;
import com.ujcms.common.query.QueryParser;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 按自定义字段（JSON 字段）筛选、排序的语句在 MariaDB 与 MySQL 上的写法：解析 mapper XML，不连数据库。
 * <p>
 * MariaDB 没有 {@code ->}、{@code ->>} 运算符，曾经落进 MySQL 的片段，普通条件和排序在所有 MariaDB 版本上都是语法错误。
 * MariaDB 的片段用函数取值，各类型的写法与 MySQL 的结果一致（在 MySQL 8.0 与 MariaDB 10.3–11.4 上逐条比对过）。
 */
class SeqMapperJsonDialectTest {
    private static final String STATEMENT = "com.ujcms.cms.core.mapper.ArticleMapper.selectAll";
    private static final String COLUMN = "articleExt_.mains_json_";

    @Test
    void mariadbScalarConditionsUseFunctionsNotArrowOperators() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("EQ_@articleExt-mainsJson$typeKey", "2");
        params.put("Contains_@articleExt-mainsJson$name", "a");
        params.put("GT_@articleExt-mainsJson$price_Int", "8000");
        params.put("In_@articleExt-mainsJson$level_Long", "1,2");
        params.put("EQ_@articleExt-mainsJson$on_Boolean", "true");
        params.put("GE_@articleExt-mainsJson$day_Date", "2026-01-01");
        String sql = sql("mariadb", params);

        assertFalse(sql.contains("->"), "MariaDB has no -> / ->> operators: " + sql);
        // 文字：区分大小写，与 MySQL 的 ->> 一致
        assertTrue(sql.contains(text("typeKey") + " = ?"), sql);
        assertTrue(sql.contains(text("name") + " LIKE ?"), sql);
        // 数字：转成 DECIMAL 再比较
        assertTrue(sql.contains(number("price") + " > ?"), sql);
        assertTrue(sql.contains(number("level") + " IN (?, ?)"), sql);
        // 布尔：JSON_VALUE 把 true / false 取成 1 / 0
        assertTrue(sql.contains("JSON_VALUE(" + COLUMN + ",'$.on') = ?"), sql);
        assertTrue(sql.contains("FROM_UNIXTIME(JSON_VALUE(" + COLUMN + ",'$.day')) >= ?"), sql);
    }

    @Test
    void mariadbIsNullTakesNoValue() {
        String sql = sql("mariadb", Map.of("IsNull_@articleExt-mainsJson$memo", "true"));
        assertTrue(sql.contains(text("memo") + " IS NULL"), sql);
        assertFalse(sql.contains("?"), "IS NULL binds nothing: " + sql);
    }

    @Test
    void mariadbArrayConditionsShareTheMysqlFragment() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("ArrayEQ_@articleExt-mainsJson$colorKey", "red");
        params.put("ArrayIn_@articleExt-mainsJson$sizeKey_Int", "1,2");
        String mariadb = sql("mariadb", params);
        assertTrue(mariadb.contains("JSON_CONTAINS(" + COLUMN + ", JSON_EXTRACT(JSON_ARRAY(?),'$[0]'), '$.colorKey')"),
                mariadb);
        assertTrue(mariadb.contains("'$.sizeKey') or JSON_CONTAINS("), mariadb);
        assertFalse(mariadb.contains("->"), mariadb);
    }

    @Test
    void mariadbOrderByFollowsMysqlJsonOrdering() {
        String sql = sql("mariadb", Map.of("OrderBy", "@articleExt-mainsJson$price_desc,id_desc"));
        String orderBy = sql.substring(sql.indexOf("ORDER BY"));
        assertFalse(orderBy.contains("->"), orderBy);
        // 三个排序项都带方向：类型的次序、数字的值、文本的值
        assertTrue(orderBy.contains("WHEN 'BOOLEAN' THEN 5 END desc, CASE WHEN JSON_TYPE(JSON_EXTRACT(" + COLUMN
                + ",'$.price')) IN ('INTEGER','DOUBLE') THEN " + number("price") + " END desc, " + text("price")
                + " desc, t.id_ desc"), orderBy);
    }

    @Test
    void mariadbOrderByWithoutDirection() {
        String sql = sql("mariadb", Map.of("OrderBy", "@articleExt-mainsJson$price"));
        String orderBy = sql.substring(sql.indexOf("ORDER BY"));
        assertTrue(orderBy.contains("THEN 5 END, CASE WHEN"), orderBy);
        assertTrue(orderBy.trim().endsWith("COLLATE utf8mb4_bin"), orderBy);
    }

    @Test
    void mysqlKeepsTheArrowOperators() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("EQ_@articleExt-mainsJson$typeKey", "2");
        params.put("GT_@articleExt-mainsJson$price_Int", "8000");
        params.put("OrderBy", "@articleExt-mainsJson$price_desc");
        String sql = sql("mysql", params);
        assertTrue(sql.contains(COLUMN + " ->> '$.typeKey' = ?"), sql);
        assertTrue(sql.contains(COLUMN + " -> '$.price' > ?"), sql);
        assertTrue(sql.contains("ORDER BY " + COLUMN + " -> '$.price' desc"), sql);
        assertFalse(sql.contains("JSON_VALUE"), sql);
    }

    private static String text(String field) {
        return "CONVERT(JSON_UNQUOTE(JSON_EXTRACT(" + COLUMN + ",'$." + field + "')) USING utf8mb4) COLLATE utf8mb4_bin";
    }

    private static String number(String field) {
        return "CAST(JSON_VALUE(" + COLUMN + ",'$." + field + "') AS DECIMAL(65,30))";
    }

    private static String sql(String databaseId, Map<String, Object> queryMap) {
        Configuration configuration = new Configuration();
        configuration.setDatabaseId(databaseId);
        // 嵌套 resultMap 与 Seq 片段须先解析
        for (String resource : new String[]{"com/ujcms/cms/core/mapper/SeqMapper.xml",
                "com/ujcms/cms/core/mapper/ArticleExtMapper.xml",
                "com/ujcms/cms/core/mapper/ChannelMapper.xml",
                "com/ujcms/cms/core/mapper/ArticleMapper.xml"}) {
            try (InputStream in = Resources.getResourceAsStream(resource)) {
                new XMLMapperBuilder(in, configuration, resource, configuration.getSqlFragments()).parse();
            } catch (Exception e) {
                throw new IllegalStateException(resource, e);
            }
        }
        QueryInfo queryInfo = QueryParser.parse(new HashMap<>(queryMap), "article");
        Map<String, Object> parameter = new HashMap<>(4);
        parameter.put("queryInfo", queryInfo);
        // 归一化空白：foreach 生成 "IN ( ? , ? )"，断言按 "IN (?, ?)" 书写
        return configuration.getMappedStatement(STATEMENT).getBoundSql(parameter).getSql()
                .replaceAll("\\s+", " ").replace("( ", "(").replace(" )", ")").replace(" ,", ",");
    }
}
