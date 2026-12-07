package com.ujcms.cms.core.web.backendapi;

import com.github.pagehelper.Page;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.Org;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.service.OrgService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.service.args.LoginSessionArgs;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.common.web.exception.Http403Exception;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 在线会话（docs/spec/login-session/plan.md D10）：列表的组织范围由服务端决定；强制下线守用户管理的那条线——
 * 组织范围以外的、等级比自己高的人踢不下线，一批里有一个不允许就一个也不结束。
 */
class LoginSessionControllerTest {
    private static final long SITE_ORG = 10L;
    private final LoginSessionService service = mock(LoginSessionService.class);
    private final UserService userService = mock(UserService.class);
    private final OrgService orgService = mock(OrgService.class);
    private final LoginSessionController controller = new LoginSessionController(service, userService, orgService);

    @BeforeEach
    void setUp() {
        Org org = new Org();
        org.setId(SITE_ORG);
        User operator = new User();
        operator.setId(5L);
        operator.setOrgId(SITE_ORG);
        operator.setOrg(org);
        operator.setRank((short) 3);
        Contexts.setCurrentUser(operator);
        Site site = new Site();
        site.setId(1L);
        site.setOrgId(SITE_ORG);
        Contexts.setCurrentSite(site);
        when(orgService.isDescendant(SITE_ORG, SITE_ORG)).thenReturn(true);
        when(orgService.isDescendant(SITE_ORG, 11L)).thenReturn(true);
        when(service.selectLivePage(any(), anyInt(), anyInt())).thenReturn(new Page<>(1, 20));
    }

    @AfterEach
    void tearDown() {
        Contexts.clearCurrentUser();
        Contexts.clearCurrentSite();
    }

    private void session(long id, long userId, long orgId, int rank) {
        LoginSession session = new LoginSession();
        session.setId(id);
        session.setUserId(userId);
        when(service.select(id)).thenReturn(session);
        User user = new User();
        user.setId(userId);
        user.setOrgId(orgId);
        user.setRank((short) rank);
        when(userService.select(userId)).thenReturn(user);
    }

    @Test
    void theListIsLimitedToTheSitesOrgForAnOperatorWithoutGlobalData() {
        controller.list(1, 20, new MockHttpServletRequest());

        ArgumentCaptor<LoginSessionArgs> args = ArgumentCaptor.forClass(LoginSessionArgs.class);
        verify(service).selectLivePage(args.capture(), anyInt(), anyInt());
        assertEquals(SITE_ORG, args.getValue().getOrgId());
    }

    @Test
    void aSessionWithinScopeAndRankIsEndedAsForced() {
        session(100L, 7L, 11L, 5);

        controller.delete(List.of(100L));

        verify(service).end(100L, LoginSession.END_FORCED);
    }

    @Test
    void aUserOutsideTheOperatorsOrgCannotBeForcedOut() {
        session(100L, 7L, 99L, 5);

        assertThrows(Http403Exception.class, () -> controller.delete(List.of(100L)));
        verify(service, never()).end(anyLong(), anyShort());
    }

    @Test
    void aUserOfHigherRankCannotBeForcedOut() {
        // 等级数字越小越高：3 级的操作员踢不了 1 级的人
        session(100L, 7L, 11L, 1);

        assertThrows(Http403Exception.class, () -> controller.delete(List.of(100L)));
        verify(service, never()).end(anyLong(), anyShort());
    }

    @Test
    void oneForbiddenSessionInABatchEndsNone() {
        session(100L, 7L, 11L, 5);
        session(101L, 8L, 99L, 5);

        assertThrows(Http403Exception.class, () -> controller.delete(List.of(100L, 101L)));
        verify(service, never()).end(anyLong(), anyShort());
    }

    @Test
    void theOperatorsOwnSessionsNeedNoScopeCheck() {
        // 自己的会话：等同于退出登录，不看组织和等级
        session(100L, 5L, 99L, 1);

        controller.delete(List.of(100L));

        verify(service).end(100L, LoginSession.END_FORCED);
    }

    @Test
    void sessionsThatAreGoneAreSkipped() {
        session(100L, 7L, 11L, 5);

        controller.delete(Arrays.asList(404L, null, 100L));

        verify(service).end(100L, LoginSession.END_FORCED);
        verify(service, never()).end(404L, LoginSession.END_FORCED);
    }
}
