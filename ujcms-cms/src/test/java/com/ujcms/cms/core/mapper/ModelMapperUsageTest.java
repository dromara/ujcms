package com.ujcms.cms.core.mapper;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.ResultMap;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.jspecify.annotations.Nullable;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ModelMapper 使用统计语句形状测试（docs/spec/model-management/plan.md M4）：只解析真实 XML 并断言 BoundSql
 * （不连数据库）。引用表不在模型的缓存域内，语句不得走二级缓存；每个指向 ujcms_model 的外键列都要计入——
 * 漏掉一列就是“删除时报原始数据库错误”的那类缺口（站点设置模型此前正是如此）。
 */
class ModelMapperUsageTest {
    private static final String NS = "com.ujcms.cms.core.mapper.ModelMapper.";
    private static final Path CHANGELOG_DIR = Path.of("src/main/resources/db/changelog");

    private static Configuration configuration;

    @BeforeAll
    static void setUp() throws Exception {
        configuration = new Configuration();
        for (String resource : new String[]{"com/ujcms/cms/core/mapper/SeqMapper.xml",
                "com/ujcms/cms/core/mapper/ModelMapper.xml", "com/ujcms/cms/core/mapper/SiteMapper.xml"}) {
            try (InputStream in = Resources.getResourceAsStream(resource)) {
                new XMLMapperBuilder(in, configuration, resource, configuration.getSqlFragments()).parse();
            }
        }
    }

    private static String usagesSql() {
        return configuration.getMappedStatement(NS + "selectUsages").getBoundSql(Map.of("siteId", 1L)).getSql();
    }

    @Test
    void usagesStatementIsUncachedAndMapsToRecord() {
        MappedStatement statement = configuration.getMappedStatement(NS + "selectUsages");
        assertFalse(statement.isUseCache(), "引用表的写入不会刷新模型缓存：统计不得走二级缓存");
        ResultMap resultMap = statement.getResultMaps().get(0);
        assertEquals("com.ujcms.cms.core.domain.ModelUsage", resultMap.getType().getName());
        assertEquals(List.of("model_id_", "usage_count_", "external_count_"),
                resultMap.getConstructorResultMappings().stream().map(m -> m.getColumn()).toList());
        // record 的 int 分量须映射为基本类型（javaType="_int"）：映射成 Integer 时 MyBatis 找不到构造器，只在真实查询时暴露
        assertEquals(List.of(Long.class, int.class, int.class),
                resultMap.getConstructorResultMappings().stream().map(m -> m.getJavaType()).toList());
        String sql = usagesSql();
        assertTrue(sql.contains("group by u.model_id_"), sql);
        assertTrue(sql.contains("u.site_id_ is null or u.site_id_ <> ?"), sql);
    }

    @Test
    void everyForeignKeyToModelIsCounted() throws IOException {
        String sql = usagesSql();
        List<String> columns = foreignKeyColumnsToModel();
        assertTrue(columns.size() >= 6, "变更日志里指向 ujcms_model 的外键: " + columns);
        for (String column : columns) {
            // 表.列：语句里引用表须出现，且该列名须出现（派生表各段用表别名，不逐段断言别名）
            String table = column.substring(0, column.indexOf('.'));
            String name = column.substring(column.indexOf('.') + 1);
            assertTrue(sql.contains(table) && sql.contains(name), "使用统计漏掉了外键列 " + column + "\n" + sql);
        }
    }

    @Test
    void siteMapperHasTheModelDeleteGuardStatement() {
        String sql = configuration.getMappedStatement("com.ujcms.cms.core.mapper.SiteMapper.existsByModelId")
                .getBoundSql(Map.of("modelId", 13L)).getSql();
        assertTrue(sql.contains("from ujcms_site t where t.model_id_ = ?"), sql);
    }

    /**
     * 扫描 Liquibase 变更日志：每个指向 ujcms_model 的外键的 {@code 表.列}。按 YAML 解析，不依赖键的先后：
     * {@code addForeignKeyConstraint} 的 baseTableName / baseColumnNames 两种顺序都有；建表时列上的
     * {@code constraints.referencedTableName} / {@code constraints.references} 也算
     */
    private static List<String> foreignKeyColumnsToModel() throws IOException {
        List<String> columns = new ArrayList<>();
        try (Stream<Path> files = Files.list(CHANGELOG_DIR)) {
            for (Path file : files.filter(f -> f.getFileName().toString().endsWith(".yaml")).sorted().toList()) {
                try (InputStream in = Files.newInputStream(file)) {
                    collectForeignKeysToModel(new Yaml().load(in), null, columns);
                }
            }
        }
        return columns;
    }

    private static void collectForeignKeysToModel(@Nullable Object node, @Nullable String table, List<String> columns) {
        if (node instanceof List<?> list) {
            list.forEach(item -> collectForeignKeysToModel(item, table, columns));
            return;
        }
        if (!(node instanceof Map<?, ?> map)) {
            return;
        }
        if (map.get("addForeignKeyConstraint") instanceof Map<?, ?> fk && isModelTable(fk.get("referencedTableName"))) {
            for (String name : String.valueOf(fk.get("baseColumnNames")).split(",")) {
                addColumn(columns, fk.get("baseTableName") + "." + name.trim());
            }
        }
        String current = table;
        if (map.get("createTable") instanceof Map<?, ?> create) {
            current = String.valueOf(create.get("tableName"));
        }
        if (map.get("addColumn") instanceof Map<?, ?> add) {
            current = String.valueOf(add.get("tableName"));
        }
        if (current != null && map.get("column") instanceof Map<?, ?> column
                && column.get("constraints") instanceof Map<?, ?> constraints
                && (isModelTable(constraints.get("referencedTableName"))
                || String.valueOf(constraints.get("references")).replace(" ", "").startsWith("ujcms_model("))) {
            addColumn(columns, current + "." + column.get("name"));
        }
        for (Object value : map.values()) {
            collectForeignKeysToModel(value, current, columns);
        }
    }

    private static boolean isModelTable(@Nullable Object name) {
        return "ujcms_model".equals(name);
    }

    private static void addColumn(List<String> columns, String column) {
        if (!columns.contains(column)) {
            columns.add(column);
        }
    }
}
