package com.ujcms.cms.core.service;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.mapper.LoginSessionMapper;
import com.ujcms.cms.core.security.LoginTokens;
import com.ujcms.cms.core.service.LoginSessionService.RefreshOutcome;
import com.ujcms.cms.core.support.SecurityProperties;
import com.ujcms.common.db.identifier.SnowflakeSequence;
import com.ujcms.common.security.jwt.JwtProperties;
import com.ujcms.common.web.exception.LogicException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 登录会话的规则（docs/spec/login-session/plan.md D1、D5、D8、D9）：期限怎样算、访问怎样记、刷新令牌怎样换代、
 * 前台登录码只能用一次。库用模拟的 Mapper 代替，条件更新的返回值由测试给出。
 */
class LoginSessionServiceTest {
    private final LoginSessionMapper mapper = mock(LoginSessionMapper.class);
    private final SnowflakeSequence snowflakeSequence = mock(SnowflakeSequence.class);
    private final SecurityProperties securityProperties = new SecurityProperties();
    private final JwtProperties jwtProperties = new JwtProperties();
    private final ConfigService configService = mock(ConfigService.class);
    private final Config.Security security = new Config.Security();
    private final LoginSessionService service =
            new LoginSessionService(mapper, snowflakeSequence, securityProperties, jwtProperties, configService);
    private final User user = new User();

    @BeforeEach
    void setUp() {
        user.setId(7L);
        when(snowflakeSequence.nextId()).thenReturn(100L);
        Config config = new Config();
        config.setSecurity(security);
        when(configService.getUnique()).thenReturn(config);
    }

    // region 开会话

    @Test
    void consoleSessionStoresOnlyTheHashOfItsSecret() {
        LoginSessionService.Opened opened = service.openConsole(user, LoginSession.METHOD_PASSWORD, "10.0.0.1", "UA");

        LoginSession session = opened.session();
        assertEquals(LoginTokens.hash(opened.secret()), session.getTokenHash());
        assertFalse(session.getTokenHash().contains(opened.secret()));
        assertTrue(session.isConsole());
        assertEquals(100L, session.getId());
        assertEquals(7L, session.getUserId());
        verify(mapper).insert(session);
    }

    @Test
    void consoleDeadlinesFollowTheConfiguration() {
        securityProperties.setConsoleIdleMinutes(20);
        securityProperties.setConsoleMaxHours(8);

        LoginSession session = service.openConsole(user, LoginSession.METHOD_PASSWORD, "10.0.0.1", null).session();

        assertEquals(session.getCreated().plusMinutes(20), session.getIdleExpires());
        assertEquals(session.getCreated().plusHours(8), session.getExpires());
        // 0：闲置时长不存进会话，改配置后对已登录的会话也生效
        assertEquals(0, session.getIdleMinutes());
    }

    @Test
    void appSessionIdleIsTheAccessLifetimeInABrowserAndDaysOtherwise() {
        jwtProperties.setExpires(30);
        jwtProperties.setRefreshAuthExpires(30);
        jwtProperties.setRefreshExpires(365);

        LoginSession browser = service.openApp(user, LoginSession.METHOD_PASSWORD, true, "10.0.0.1", null);
        LoginSession app = service.openApp(user, LoginSession.METHOD_PASSWORD, false, "10.0.0.1", null);

        assertEquals(30, browser.getIdleMinutes());
        assertEquals(30 * 24 * 60, app.getIdleMinutes());
        assertEquals(app.getCreated().plusDays(365), app.getExpires());
        assertTrue(app.isApp());
        assertNotNull(app.getSalt());
        assertEquals(32, app.getSalt().length());
    }

    @Test
    void timesCarryNoFractionOfASecond() {
        LoginSession session = service.openConsole(user, LoginSession.METHOD_PASSWORD, "10.0.0.1", null).session();

        assertEquals(0, session.getCreated().getNano());
        assertEquals(0, session.getIdleExpires().getNano());
        assertEquals(0, session.getExpires().getNano());
    }

    @Test
    void userAgentIsReducedToPrintableAsciiAndCut() {
        assertNull(LoginSessionService.cleanUserAgent(" "));
        assertEquals("Mozilla ??", LoginSessionService.cleanUserAgent("Mozilla 中\n"));
        assertEquals(255, LoginSessionService.cleanUserAgent("x".repeat(400)).length());
    }

    // endregion

    // region 同时登录数

    private List<LoginSession> liveSessions(long... ids) {
        return Arrays.stream(ids).mapToObj(id -> {
            LoginSession session = new LoginSession();
            session.setId(id);
            session.setUserId(7L);
            return session;
        }).toList();
    }

    @Test
    void withoutALimitNoSessionIsCountedOrEnded() {
        assertTrue(service.admits(7L, LoginSession.TYPE_CONSOLE));
        service.openConsole(user, LoginSession.METHOD_PASSWORD, "10.0.0.1", null);

        verify(mapper, never()).selectLiveByUserId(anyLong(), any(), any());
        verify(mapper, never()).end(anyLong(), any(), anyShort());
    }

    @Test
    void belowTheLimitALoginIsAdmittedAndNothingEnds() {
        security.setSessionLimit(2);
        when(mapper.selectLiveByUserId(eq(7L), eq(LoginSession.TYPE_CONSOLE), any())).thenReturn(liveSessions(1));

        assertTrue(service.admits(7L, LoginSession.TYPE_CONSOLE));
        service.openConsole(user, LoginSession.METHOD_PASSWORD, "10.0.0.1", null);

        verify(mapper, never()).end(anyLong(), any(), anyShort());
        verify(mapper).insert(any());
    }

    @Test
    void atTheLimitTheNewLoginIsRefusedWhenSoConfigured() {
        security.setSessionLimit(2);
        security.setSessionLimitReplace(false);
        when(mapper.selectLiveByUserId(eq(7L), eq(LoginSession.TYPE_CONSOLE), any())).thenReturn(liveSessions(1, 2));

        assertFalse(service.admits(7L, LoginSession.TYPE_CONSOLE));
        // 登录流程先问 admits；并发时漏过去的，开会话这一步再拦一次
        assertThrows(LogicException.class,
                () -> service.openConsole(user, LoginSession.METHOD_PASSWORD, "10.0.0.1", null));
        verify(mapper, never()).insert(any());
        verify(mapper, never()).end(anyLong(), any(), anyShort());
    }

    @Test
    void atTheLimitTheOldestSessionsGiveWayWhenSoConfigured() {
        security.setSessionLimit(2);
        security.setSessionLimitReplace(true);
        // 上限由 3 调到 2 之后还留着 3 个：结束最早的 2 个，连新会话一共 2 个
        when(mapper.selectLiveByUserId(eq(7L), eq(LoginSession.TYPE_APP), any())).thenReturn(liveSessions(1, 2, 3));

        assertTrue(service.admits(7L, LoginSession.TYPE_APP));
        service.openApp(user, LoginSession.METHOD_PASSWORD, false, "10.0.0.1", null);

        verify(mapper).end(eq(1L), any(), eq(LoginSession.END_REPLACED));
        verify(mapper).end(eq(2L), any(), eq(LoginSession.END_REPLACED));
        verify(mapper, never()).end(eq(3L), any(), anyShort());
        verify(mapper).insert(any());
    }

    @Test
    void consoleAndAppLoginsAreCountedSeparately() {
        security.setSessionLimit(1);
        when(mapper.selectLiveByUserId(eq(7L), eq(LoginSession.TYPE_APP), any())).thenReturn(liveSessions(1));

        // 手机上的小程序已经登录着，不妨碍在电脑上登录控制台
        assertTrue(service.admits(7L, LoginSession.TYPE_CONSOLE));
        assertFalse(service.admits(7L, LoginSession.TYPE_APP));
    }

    // endregion

    // region 期限

    @Test
    void aSessionPastItsIdleDeadlineIsEndedAsIdle() {
        LoginSession session = live();
        session.setIdleExpires(OffsetDateTime.now().minusSeconds(1));
        when(mapper.select(100L)).thenReturn(session);

        LoginSession checked = service.selectChecked(100L);

        assertNotNull(checked);
        assertEquals(LoginSession.END_IDLE, checked.getEndReason());
        verify(mapper).end(eq(100L), any(), eq(LoginSession.END_IDLE));
    }

    @Test
    void aSessionPastItsAbsoluteDeadlineIsEndedAsExpired() {
        LoginSession session = live();
        session.setExpires(OffsetDateTime.now().minusSeconds(1));
        when(mapper.select(100L)).thenReturn(session);

        assertEquals(LoginSession.END_EXPIRED, service.selectChecked(100L).getEndReason());
    }

    @Test
    void anEndedSessionKeepsItsReason() {
        LoginSession session = live();
        session.setEnded(OffsetDateTime.now().minusMinutes(5));
        session.setEndReason(LoginSession.END_FORCED);
        when(mapper.select(100L)).thenReturn(session);

        LoginSession checked = service.selectChecked(100L);

        assertEquals(LoginSession.END_FORCED, checked.getEndReason());
        assertTrue(checked.isDead(OffsetDateTime.now()));
        verify(mapper, never()).end(anyLong(), any(), anyShort());
    }

    @Test
    void aLiveSessionIsLeftAlone() {
        LoginSession session = live();
        when(mapper.select(100L)).thenReturn(session);

        assertFalse(service.selectChecked(100L).isDead(OffsetDateTime.now()));
        verify(mapper, never()).end(anyLong(), any(), anyShort());
    }

    // endregion

    // region 记访问

    @Test
    void touchWithinTheIntervalWritesNothing() {
        LoginSession session = live();
        // 闲置 30 分钟：到期时间往后推不到 60 秒的不写库
        session.setIdleExpires(LoginSessionService.now().plusMinutes(30).minusSeconds(20));

        service.touch(session, "10.0.0.1");

        verify(mapper, never()).touch(anyLong(), any(), any(), anyString());
    }

    @Test
    void touchAfterTheIntervalSlidesTheIdleDeadline() {
        LoginSession session = live();
        session.setIdleExpires(LoginSessionService.now().plusMinutes(25));

        service.touch(session, "10.0.0.1");

        ArgumentCaptor<OffsetDateTime> idleExpires = ArgumentCaptor.forClass(OffsetDateTime.class);
        verify(mapper).touch(eq(100L), any(), idleExpires.capture(), eq("10.0.0.1"));
        assertEquals(session.getLastAccess().plusMinutes(30), idleExpires.getValue());
        assertEquals(idleExpires.getValue(), session.getIdleExpires());
    }

    @Test
    void touchFromAnotherAddressIsAlwaysRecorded() {
        LoginSession session = live();
        session.setIdleExpires(LoginSessionService.now().plusMinutes(30));

        service.touch(session, "10.0.0.2");

        verify(mapper).touch(eq(100L), any(), any(), eq("10.0.0.2"));
        assertEquals("10.0.0.2", session.getLastIp());
    }

    @Test
    void touchNeverSlidesPastTheAbsoluteDeadline() {
        LoginSession session = live();
        OffsetDateTime expires = LoginSessionService.now().plusMinutes(10);
        session.setExpires(expires);
        session.setIdleExpires(LoginSessionService.now().plusMinutes(2));

        service.touch(session, "10.0.0.1");

        assertEquals(expires, session.getIdleExpires());
    }

    @Test
    void aShortIdleTimeoutShortensTheWriteInterval() {
        securityProperties.setConsoleIdleMinutes(1);
        LoginSession session = live();
        // 闲置 1 分钟：间隔是 6 秒，推后 10 秒就要写
        session.setIdleExpires(LoginSessionService.now().plusSeconds(50));

        service.touch(session, "10.0.0.1");

        verify(mapper).touch(eq(100L), any(), any(), eq("10.0.0.1"));
    }

    // endregion

    // region 再次验证

    @Test
    void recentAuthenticationFollowsTheConfirmWindow() {
        LoginSession session = live();
        securityProperties.setConfirmWindowMinutes(30);

        session.setAuthTime(OffsetDateTime.now().minusMinutes(29));
        assertTrue(service.isRecentlyAuthenticated(session));

        session.setAuthTime(OffsetDateTime.now().minusMinutes(31));
        assertFalse(service.isRecentlyAuthenticated(session));

        securityProperties.setConfirmWindowMinutes(0);
        assertTrue(service.isRecentlyAuthenticated(session));
    }

    @Test
    void confirmMovesTheAuthTime() {
        LoginSession session = live();
        session.setAuthTime(OffsetDateTime.now().minusHours(2));

        service.confirm(session);

        verify(mapper).updateAuthTime(eq(100L), any());
        assertTrue(service.isRecentlyAuthenticated(session));
    }

    // endregion

    // region 刷新令牌换代

    @Test
    void theCurrentRefreshTokenRotates() {
        LoginSession session = app(3, true);
        when(mapper.rotate(eq(100L), eq(3), any(), any(), anyString())).thenReturn(1);

        assertEquals(RefreshOutcome.ROTATED, service.refresh(session, 3, "10.0.0.1"));
        assertEquals(4, session.getGeneration());
        assertFalse(session.getAcknowledged());
        assertNotNull(session.getRotated(), "换代的时间记在会话上");
    }

    @Test
    void thePreviousTokenRepeatsWhileTheNewOneIsUnused() {
        // 上一次刷新的响应没有到达客户端：客户端拿着上一代再来，原样得到当前这一代
        LoginSession session = app(4, false);

        assertEquals(RefreshOutcome.REPEATED, service.refresh(session, 3, "10.0.0.1"));
        assertEquals(4, session.getGeneration());
        verify(mapper, never()).rotate(anyLong(), anyInt(), any(), any(), anyString());
        verify(mapper, never()).end(anyLong(), any(), anyShort());
    }

    @Test
    void thePreviousTokenAfterTheNewOneWasUsedIsReuse() {
        LoginSession session = app(4, true);

        assertEquals(RefreshOutcome.REUSED, service.refresh(session, 3, "10.0.0.1"));
        verify(mapper).end(eq(100L), any(), eq(LoginSession.END_REUSE));
        assertEquals(LoginSession.END_REUSE, session.getEndReason());
    }

    @Test
    void aSlowParallelRequestGetsTheSamePairJustAfterTheRotation() {
        // 同一个客户端的两个请求带着旧令牌先后到达：快的那个换了代、已经用上新令牌，慢的这时才拿上一代来刷新。
        // 换代才过去几秒，仍原样返回当前这一代，不当作盗用
        LoginSession session = app(4, true);
        session.setRotated(LoginSessionService.now().minusSeconds(3));

        assertEquals(RefreshOutcome.REPEATED, service.refresh(session, 3, "10.0.0.1"));
        assertEquals(4, session.getGeneration());
        verify(mapper, never()).end(anyLong(), any(), anyShort());
    }

    @Test
    void onceTheGraceHasPassedThePreviousTokenIsReuse() {
        LoginSession session = app(4, true);
        session.setRotated(LoginSessionService.now().minusSeconds(LoginSessionService.REFRESH_GRACE_SECONDS + 1));

        assertEquals(RefreshOutcome.REUSED, service.refresh(session, 3, "10.0.0.1"));
        verify(mapper).end(eq(100L), any(), eq(LoginSession.END_REUSE));
    }

    @Test
    void theGraceCoversThePreviousGenerationOnly() {
        LoginSession session = app(4, true);
        session.setRotated(LoginSessionService.now().minusSeconds(1));

        assertEquals(RefreshOutcome.REUSED, service.refresh(session, 2, "10.0.0.1"));
        verify(mapper).end(eq(100L), any(), eq(LoginSession.END_REUSE));
    }

    @Test
    void anOlderTokenIsAlwaysReuse() {
        LoginSession session = app(4, false);

        assertEquals(RefreshOutcome.REUSED, service.refresh(session, 2, "10.0.0.1"));
        verify(mapper).end(eq(100L), any(), eq(LoginSession.END_REUSE));
    }

    @Test
    void theLoserOfTwoParallelRefreshesGetsTheSamePair() {
        // 两个请求同时拿着第 3 代来刷新：先到的换成第 4 代，后到的换代失败，重读后原样得到第 4 代
        LoginSession session = app(3, true);
        when(mapper.rotate(eq(100L), eq(3), any(), any(), anyString())).thenReturn(0);
        when(mapper.select(100L)).thenReturn(app(4, false));

        assertEquals(RefreshOutcome.REPEATED, service.refresh(session, 3, "10.0.0.1"));
        assertEquals(4, session.getGeneration());
        verify(mapper, never()).end(anyLong(), any(), anyShort());
    }

    @Test
    void refreshingASessionEndedMeanwhileIsNotReportedAsReuse() {
        LoginSession session = app(3, true);
        LoginSession ended = app(3, true);
        ended.setEnded(OffsetDateTime.now());
        ended.setEndReason(LoginSession.END_LOGOUT);
        when(mapper.rotate(eq(100L), eq(3), any(), any(), anyString())).thenReturn(0);
        when(mapper.select(100L)).thenReturn(ended);

        assertEquals(RefreshOutcome.ENDED, service.refresh(session, 3, "10.0.0.1"));
        verify(mapper, never()).end(anyLong(), any(), anyShort());
    }

    @Test
    void usingTheCurrentAccessTokenAcknowledgesIt() {
        LoginSession session = app(4, false);

        service.acknowledge(session, 3);
        verify(mapper, never()).acknowledge(anyLong(), anyInt());

        service.acknowledge(session, 4);
        verify(mapper).acknowledge(100L, 4);
        assertTrue(session.getAcknowledged());
    }

    // endregion

    // region 前台登录码

    @Test
    void aHandoffCodeIsStoredAsAHashAndWorksOnce() {
        LoginSession session = live();
        ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);

        String code = service.mintHandoff(session, 60);

        verify(mapper).updateHandoff(eq(100L), hash.capture(), any());
        assertFalse(code.contains(hash.getValue()));
        when(mapper.consumeHandoff(eq(100L), eq(hash.getValue()), any())).thenReturn(1, 0);
        when(mapper.select(100L)).thenReturn(session);

        assertEquals(session, service.consumeHandoff(code));
        assertNull(service.consumeHandoff(code));
    }

    @Test
    void aHandoffCodeOfAnEndedSessionIsRefused() {
        LoginSession session = live();
        session.setEnded(OffsetDateTime.now());
        when(mapper.consumeHandoff(eq(100L), anyString(), any())).thenReturn(1);
        when(mapper.select(100L)).thenReturn(session);

        assertNull(service.consumeHandoff("100.anything"));
    }

    @Test
    void malformedHandoffCodesNeverReachTheDatabase() {
        assertNull(service.consumeHandoff(null));
        assertNull(service.consumeHandoff("nonsense"));
        assertNull(service.consumeHandoff("abc.def"));
        verify(mapper, never()).consumeHandoff(anyLong(), anyString(), any());
    }

    /**
     * 控制台带到前台的会话凭这一条判断预览权还在不在：控制台会话结束（退出、强制下线）或过了期限即不在；
     * 应用会话、别人的会话不算
     */
    @Test
    void aConsoleSessionVouchesForItsPreviewSessionOnlyWhileItLives() {
        LoginSession session = live();
        when(mapper.select(100L)).thenReturn(session);

        assertTrue(service.isLiveConsole(100L, 7L));
        assertFalse(service.isLiveConsole(100L, 8L), "another account's console session");
        assertFalse(service.isLiveConsole(101L, 7L), "no such session");

        session.setIdleExpires(LoginSessionService.now().minusMinutes(1));
        assertFalse(service.isLiveConsole(100L, 7L), "idle timeout");

        LoginSession ended = live();
        ended.setEnded(OffsetDateTime.now());
        when(mapper.select(100L)).thenReturn(ended);
        assertFalse(service.isLiveConsole(100L, 7L), "signed out or forced off");

        when(mapper.select(100L)).thenReturn(app(1, true));
        assertFalse(service.isLiveConsole(100L, 7L), "an app session is not a console session");
    }

    // endregion

    private LoginSession live() {
        OffsetDateTime now = LoginSessionService.now();
        LoginSession session = new LoginSession();
        session.setId(100L);
        session.setUserId(7L);
        session.setType(LoginSession.TYPE_CONSOLE);
        session.setCreated(now);
        session.setAuthTime(now);
        session.setLastAccess(now);
        session.setIdleExpires(now.plusMinutes(30));
        session.setExpires(now.plusHours(12));
        session.setIp("10.0.0.1");
        session.setLastIp("10.0.0.1");
        return session;
    }

    private LoginSession app(int generation, boolean acknowledged) {
        LoginSession session = live();
        session.setType(LoginSession.TYPE_APP);
        session.setSalt(LoginTokens.newSalt());
        session.setIdleMinutes(30);
        session.setGeneration(generation);
        session.setAcknowledged(acknowledged);
        return session;
    }
}
