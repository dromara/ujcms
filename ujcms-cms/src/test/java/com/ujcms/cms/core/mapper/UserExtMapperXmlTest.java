package com.ujcms.cms.core.mapper;

import com.ujcms.cms.core.domain.UserExt;
import com.ujcms.cms.core.domain.generated.GeneratedUserExt;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.mapping.ParameterMapping;
import org.apache.ibatis.mapping.ResultMapping;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.sql.Connection;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * UserExtMapper.xml 的语句：登录和失败计数的五列只由专用语句在库里修改，不在通用的 update 里。
 * <p>
 * 前一半只解析真实的 XML、看语句的形状；后一半在内存数据库里真的执行，守住最要紧的一条——同时到达的许多次口令尝试，
 * 一个锁定时长之内放行的不超过设定的次数。以前的做法是把请求开始时读到的失败次数加一再整行写回：同时到达的请求互相覆盖，
 * 而且都已经通过了“是否锁定”的检查。
 */
class UserExtMapperXmlTest {
    private static final String NS = "com.ujcms.cms.core.mapper.UserExtMapper.";
    /**
     * 只由专用语句修改的字段
     */
    private static final Set<String> COUNTERS = Set.of("loginDate", "loginIp", "loginCount", "errorDate", "errorCount");
    private static final long USER_ID = 7L;

    private static Configuration configuration;
    private static SqlSessionFactory sessionFactory;

    @BeforeAll
    static void setUp() throws Exception {
        UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:user_ext_mapper;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
        // SeqMapper.xml 提供 selectAll 依赖的 Select_All 片段，须先解析
        for (String resource : new String[]{"com/ujcms/cms/core/mapper/SeqMapper.xml",
                "com/ujcms/cms/core/mapper/UserExtMapper.xml"}) {
            try (InputStream in = Resources.getResourceAsStream(resource)) {
                new XMLMapperBuilder(in, configuration, resource, configuration.getSqlFragments()).parse();
            }
        }
        sessionFactory = new SqlSessionFactoryBuilder().build(configuration);
        try (Connection conn = dataSource.getConnection(); Statement statement = conn.createStatement()) {
            statement.execute("create table ujcms_user_ext (id_ bigint primary key, birthday_ timestamp, "
                    + "location_ varchar(255), bio_ varchar(2000), created_ timestamp, history_password_ varchar(2000), "
                    + "login_date_ timestamp, login_ip_ varchar(45), login_count_ int not null, "
                    + "error_date_ timestamp not null, error_count_ int not null, preferences_ clob)");
        }
    }

    @BeforeEach
    void resetRow() {
        try (SqlSession session = sessionFactory.openSession(true)) {
            UserExtMapper mapper = session.getMapper(UserExtMapper.class);
            mapper.delete(USER_ID);
            UserExt ext = new UserExt();
            ext.setId(USER_ID);
            ext.setErrorCount(0);
            ext.setErrorDate(OffsetDateTime.now().minusDays(1));
            mapper.insert(ext);
        }
    }

    private static List<String> entityFields() {
        return Arrays.stream(GeneratedUserExt.class.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()))
                .map(Field::getName).toList();
    }

    private static String sql(String statementId, Object parameter) {
        return configuration.getMappedStatement(NS + statementId).getBoundSql(parameter).getSql()
                .replaceAll("\\s+", " ");
    }

    private static Map<String, Object> reserveParams(int maxAttempts) {
        Map<String, Object> params = new HashMap<>();
        params.put("id", USER_ID);
        params.put("maxAttempts", maxAttempts);
        params.put("windowStart", OffsetDateTime.now().minusMinutes(30));
        params.put("now", OffsetDateTime.now());
        return params;
    }

    // region 语句的形状

    @Test
    void theResultMapAndInsertCoverEveryField() {
        Set<String> mapped = configuration.getResultMap(NS + "ResultMapWithBLOBs").getResultMappings().stream()
                .map(ResultMapping::getProperty).collect(Collectors.toSet());
        Set<String> inserted = configuration.getMappedStatement(NS + "insert").getBoundSql(new UserExt())
                .getParameterMappings().stream().map(ParameterMapping::getProperty).collect(Collectors.toSet());
        // 生成类的字段，另加子类里的控制台偏好（映射的是它的 JSON）
        Set<String> expected = new HashSet<>(entityFields());
        expected.add("preferencesJson");

        assertEquals(expected, mapped);
        assertEquals(expected, inserted);
    }

    @ParameterizedTest
    @ValueSource(strings = {"update", "updateBase"})
    void theGenericUpdatesLeaveTheCountersAlone(String statementId) {
        Set<String> bound = configuration.getMappedStatement(NS + statementId).getBoundSql(new UserExt())
                .getParameterMappings().stream().map(ParameterMapping::getProperty).collect(Collectors.toSet());
        String sql = sql(statementId, new UserExt());

        // 保存一次资料不能把同时发生的登录失败次数改回请求开始时读到的值
        for (String counter : COUNTERS) {
            assertFalse(bound.contains(counter), statementId + " 不应写 " + counter);
        }
        assertFalse(sql.contains("error_count_") || sql.contains("login_count_"), sql);
        Set<String> expected = new HashSet<>(entityFields());
        expected.removeAll(COUNTERS);
        expected.add("preferencesJson");
        assertEquals(expected, bound, statementId + " 应写其余的每一个字段");
    }

    @Test
    void reservingIsOneConditionalUpdateWhenLockoutIsOn() {
        String sql = sql("reserveAttempt", reserveParams(5));

        assertTrue(sql.contains("and (error_count_ < ? or error_date_ < ?)"), sql);
        // MySQL / MariaDB 按书写顺序赋值：error_count_ 的 CASE 要读到原来的 error_date_，必须写在前面
        assertTrue(sql.indexOf("error_count_ = case") < sql.indexOf("error_date_ = ?"), sql);
    }

    @Test
    void reservingIsUnconditionalWhenLockoutIsOff() {
        // 0 为不锁定：不能写成 error_count_ < 0，那样每个账号都读作“已锁定”
        String sql = sql("reserveAttempt", reserveParams(0));

        assertFalse(sql.contains("error_count_ < ?"), sql);
        assertTrue(sql.endsWith("where id_ = ?"), sql);
    }

    @Test
    void theRowIsNotInTheSecondLevelCache() {
        assertNull(configuration.getMappedStatement(NS + "select").getCache());
    }

    // endregion

    // region 在数据库里执行

    @Test
    void attemptsArrivingTogetherAreAdmittedUpToTheLimit() throws InterruptedException {
        int threads = 50;
        int maxAttempts = 5;
        AtomicInteger admitted = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        for (int i = 0; i < threads; i++) {
            pool.execute(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                try (SqlSession session = sessionFactory.openSession(true)) {
                    OffsetDateTime now = OffsetDateTime.now();
                    admitted.addAndGet(session.getMapper(UserExtMapper.class)
                            .reserveAttempt(USER_ID, maxAttempts, now.minusMinutes(30), now));
                }
            });
        }
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS));

        assertEquals(maxAttempts, admitted.get(), "五十个同时到达的尝试只放行五个");
        assertEquals(maxAttempts, stored().getErrorCount());
    }

    @Test
    void aLockedAccountAdmitsNothingUntilTheLockRunsOut() {
        try (SqlSession session = sessionFactory.openSession(true)) {
            UserExtMapper mapper = session.getMapper(UserExtMapper.class);
            OffsetDateTime now = OffsetDateTime.now();
            for (int i = 0; i < 3; i++) {
                assertEquals(1, mapper.reserveAttempt(USER_ID, 3, now.minusMinutes(30), now));
            }
            assertEquals(0, mapper.reserveAttempt(USER_ID, 3, now.minusMinutes(30), now), "已满三次：锁定");
            assertEquals(3, mapper.select(USER_ID).getErrorCount(), "锁定期内不再累加");

            // 锁定时长过去了：上一次失败早于窗口的起点，放行，次数从一重新计
            OffsetDateTime later = now.plusMinutes(31);
            assertEquals(1, mapper.reserveAttempt(USER_ID, 3, later.minusMinutes(30), later));
            assertEquals(1, mapper.select(USER_ID).getErrorCount());
        }
    }

    @Test
    void withLockoutOffEveryAttemptIsCounted() {
        try (SqlSession session = sessionFactory.openSession(true)) {
            UserExtMapper mapper = session.getMapper(UserExtMapper.class);
            OffsetDateTime now = OffsetDateTime.now();
            for (int i = 0; i < 12; i++) {
                assertEquals(1, mapper.reserveAttempt(USER_ID, 0, now.minusMinutes(30), now));
            }
            assertEquals(12, mapper.select(USER_ID).getErrorCount());
        }
    }

    @Test
    void aPassedCheckGivesItsAttemptBackAndNeverGoesBelowZero() {
        try (SqlSession session = sessionFactory.openSession(true)) {
            UserExtMapper mapper = session.getMapper(UserExtMapper.class);
            OffsetDateTime now = OffsetDateTime.now();
            mapper.reserveAttempt(USER_ID, 5, now.minusMinutes(30), now);
            assertEquals(1, mapper.releaseAttempt(USER_ID));
            assertEquals(0, mapper.select(USER_ID).getErrorCount());
            assertEquals(0, mapper.releaseAttempt(USER_ID));
            assertEquals(0, mapper.select(USER_ID).getErrorCount());
        }
    }

    @Test
    void aSuccessfulLoginCountsAndClearsTheFailures() {
        try (SqlSession session = sessionFactory.openSession(true)) {
            UserExtMapper mapper = session.getMapper(UserExtMapper.class);
            OffsetDateTime now = OffsetDateTime.now();
            mapper.reserveAttempt(USER_ID, 0, now.minusMinutes(30), now);
            mapper.reserveAttempt(USER_ID, 0, now.minusMinutes(30), now);

            mapper.updateLoginSuccess(USER_ID, now, "203.0.113.9");
            mapper.updateLoginSuccess(USER_ID, now, "203.0.113.10");

            UserExt ext = mapper.select(USER_ID);
            assertEquals(0, ext.getErrorCount());
            assertEquals(2, ext.getLoginCount());
            assertEquals("203.0.113.10", ext.getLoginIp());
            assertNotNull(ext.getLoginDate());
        }
    }

    @Test
    void savingTheProfileDoesNotRestoreAStaleFailureCount() {
        try (SqlSession session = sessionFactory.openSession(true)) {
            UserExtMapper mapper = session.getMapper(UserExtMapper.class);
            // 请求开始时读到的：0 次失败
            UserExt snapshot = mapper.select(USER_ID);
            OffsetDateTime now = OffsetDateTime.now();
            mapper.reserveAttempt(USER_ID, 5, now.minusMinutes(30), now);
            mapper.reserveAttempt(USER_ID, 5, now.minusMinutes(30), now);

            snapshot.setBio("新的简介");
            mapper.update(snapshot);

            UserExt ext = mapper.select(USER_ID);
            assertEquals("新的简介", ext.getBio());
            assertEquals(2, ext.getErrorCount(), "期间记下的两次失败还在");
        }
    }

    private static UserExt stored() {
        try (SqlSession session = sessionFactory.openSession(true)) {
            return session.getMapper(UserExtMapper.class).select(USER_ID);
        }
    }

    // endregion
}
