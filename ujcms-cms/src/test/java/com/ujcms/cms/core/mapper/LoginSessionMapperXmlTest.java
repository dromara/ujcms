package com.ujcms.cms.core.mapper;

import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.generated.GeneratedLoginSession;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.ParameterMapping;
import org.apache.ibatis.mapping.ResultMap;
import org.apache.ibatis.mapping.ResultMapping;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LoginSessionMapper.xml 的语句形状（不连数据库，只解析真实的 XML）。
 * <p>
 * 这里的列映射是手写的（本项目关闭了下划线转驼峰，结果映射里没列出的列读不出来），所以守住三件事：
 * 实体的每个字段都在结果映射、列清单、insert、update 里；修改会话状态的语句都带着条件（未结束、代次相符），
 * 两个请求同时到达时后写的不会盖掉先写的；这个 Mapper 没有二级缓存。
 */
class LoginSessionMapperXmlTest {
    private static final String NS = "com.ujcms.cms.core.mapper.LoginSessionMapper.";

    private static Configuration configuration;

    @BeforeAll
    static void setUp() throws Exception {
        configuration = new Configuration();
        // SeqMapper.xml 提供 selectAll 依赖的 Select_All 片段，须先解析
        for (String resource : new String[]{"com/ujcms/cms/core/mapper/SeqMapper.xml",
                "com/ujcms/cms/core/mapper/LoginSessionMapper.xml"}) {
            try (InputStream in = Resources.getResourceAsStream(resource)) {
                new XMLMapperBuilder(in, configuration, resource, configuration.getSqlFragments()).parse();
            }
        }
    }

    private static List<String> entityFields() {
        return Arrays.stream(GeneratedLoginSession.class.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()))
                .map(Field::getName).toList();
    }

    @Test
    void theResultMapListsEveryFieldOfTheEntity() {
        ResultMap resultMap = configuration.getResultMap(NS + "BaseResultMap");
        Set<String> mapped = resultMap.getResultMappings().stream()
                .map(ResultMapping::getProperty).collect(Collectors.toSet());

        assertEquals(Set.copyOf(entityFields()), mapped);
    }

    @Test
    void theColumnListSelectsEveryMappedColumn() {
        String sql = configuration.getMappedStatement(NS + "select").getBoundSql(1L).getSql();

        for (ResultMapping mapping : configuration.getResultMap(NS + "BaseResultMap").getResultMappings()) {
            assertTrue(sql.contains("t." + mapping.getColumn()), "Column_List 缺少 " + mapping.getColumn());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"insert", "update", "updateBase"})
    void writeStatementsBindEveryField(String statementId) {
        BoundSql boundSql = configuration.getMappedStatement(NS + statementId).getBoundSql(new LoginSession());
        Set<String> bound = boundSql.getParameterMappings().stream()
                .map(ParameterMapping::getProperty).collect(Collectors.toSet());

        assertEquals(Set.copyOf(entityFields()), bound, statementId + " 绑定的字段与实体不一致");
    }

    @Test
    void theSessionRowIsNotInTheSecondLevelCache() {
        // 一个节点结束的会话，别的节点下一个请求就要看到
        assertNull(configuration.getMappedStatement(NS + "select").getCache());
    }

    @Test
    void selectByPrimaryKeyDoesNotLoadTheUser() {
        // 每个请求都按主键取会话：这条路上不带用户的关联查询
        String resultMap = configuration.getMappedStatement(NS + "select").getResultMaps().get(0).getId();

        assertEquals(NS + "ResultMapWithBLOBs", resultMap);
    }

    @ParameterizedTest
    @ValueSource(strings = {"touch", "rotate", "updateAuthTime", "end", "endByUserId", "updateHandoff",
            "consumeHandoff"})
    void stateChangesNeverTouchAnEndedSession(String statementId) {
        assertTrue(sql(statementId).contains("ended_ is null"), statementId + " 没有“未结束”的条件");
    }

    @Test
    void rotationIsACompareAndSetOnTheGeneration() {
        String sql = sql("rotate");

        assertTrue(sql.contains("generation_ = generation_ + 1"));
        assertTrue(sql.contains("and generation_ = ?"));
        assertTrue(sql.contains("acknowledged_ = '0'"));
    }

    @Test
    void acknowledgementAppliesOnlyToTheCurrentUnusedGeneration() {
        String sql = sql("acknowledge");

        assertTrue(sql.contains("and generation_ = ?"));
        assertTrue(sql.contains("and acknowledged_ = '0'"));
    }

    @Test
    void aHandoffCodeIsConsumedByOneConditionalUpdate() {
        String sql = sql("consumeHandoff");

        assertTrue(sql.contains("set handoff_hash_ = null"));
        assertTrue(sql.contains("and handoff_hash_ = ?"));
        assertTrue(sql.contains("and handoff_expires_ > ?"));
    }

    @Test
    void liveSessionsExcludeEndedExpiredAndIdleOnes() {
        Map<String, Object> params = new HashMap<>();
        params.put("userId", 7L);
        params.put("type", null);
        params.put("now", OffsetDateTime.now());
        String sql = normalise(configuration.getMappedStatement(NS + "selectLiveByUserId").getBoundSql(params).getSql());

        assertTrue(sql.contains("t.ended_ is null"));
        assertTrue(sql.contains("t.expires_ > ?"));
        assertTrue(sql.contains("t.idle_expires_ > ?"));
        assertFalse(sql.contains("t.type_ = ?"));

        params.put("type", LoginSession.TYPE_CONSOLE);
        assertTrue(normalise(configuration.getMappedStatement(NS + "selectLiveByUserId").getBoundSql(params).getSql())
                .contains("t.type_ = ?"));
    }

    @Test
    void endingOthersKeepsTheGivenSession() {
        Map<String, Object> params = new HashMap<>();
        params.put("userId", 7L);
        params.put("exceptId", null);
        params.put("ended", OffsetDateTime.now());
        params.put("endReason", LoginSession.END_ALL);
        assertFalse(normalise(configuration.getMappedStatement(NS + "endByUserId").getBoundSql(params).getSql())
                .contains("id_ <> ?"));

        params.put("exceptId", 100L);
        assertTrue(normalise(configuration.getMappedStatement(NS + "endByUserId").getBoundSql(params).getSql())
                .contains("id_ <> ?"));
    }

    private static String sql(String statementId) {
        Map<String, Object> params = new HashMap<>();
        return normalise(configuration.getMappedStatement(NS + statementId).getBoundSql(params).getSql());
    }

    private static String normalise(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }
}
