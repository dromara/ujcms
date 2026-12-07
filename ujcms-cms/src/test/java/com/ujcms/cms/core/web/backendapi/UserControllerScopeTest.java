package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.component.UserBatchService;
import com.ujcms.cms.core.domain.Org;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.SeparationOfDuties;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.OrgService;
import com.ujcms.cms.core.service.RoleService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.web.exception.Http403Exception;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 没有全局数据权限的管理员：用户列表只能看当前站点所属组织及其下级组织；编辑用户先按用户现在的组织校验，
 * 不能把别的组织的用户改到自己的组织下来。
 */
class UserControllerScopeTest {
    private static final long SITE_ORG = 10L;
    private final OrgService orgService = mock(OrgService.class);
    private final UserService userService = mock(UserService.class);
    private final UserController controller = new UserController(mock(RoleService.class), orgService, userService,
            mock(UserBatchService.class), mock(Props.class), mock(SeparationOfDuties.class), mock(ConfigService.class),
            mock(com.ujcms.cms.core.service.UserTotpService.class));

    @BeforeEach
    void setUp() {
        Org org = new Org();
        org.setId(SITE_ORG);
        User operator = new User();
        operator.setId(5L);
        operator.setOrgId(SITE_ORG);
        operator.setOrg(org);
        operator.setRank((short) 1);
        Contexts.setCurrentUser(operator);
        Site site = new Site();
        site.setId(1L);
        site.setOrgId(SITE_ORG);
        Contexts.setCurrentSite(site);
        when(orgService.isDescendant(SITE_ORG, SITE_ORG)).thenReturn(true);
        when(orgService.isDescendant(SITE_ORG, 11L)).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        Contexts.clearCurrentUser();
        Contexts.clearCurrentSite();
    }

    @Test
    void listingAnOrgOutsideTheSitesOrgIsRefused() {
        assertThrows(Http403Exception.class,
                () -> controller.page(99L, false, 1, 20, new MockHttpServletRequest()));
        assertThrows(Http403Exception.class,
                () -> controller.list(99L, false, null, null, new MockHttpServletRequest()));
    }

    @Test
    void aUserOfAnotherOrgCannotBeMovedIntoTheOperatorsOrg() {
        User target = new User();
        target.setId(7L);
        target.setOrgId(99L);
        target.setRank((short) 5);
        when(userService.select(7L)).thenReturn(target);
        UserController.UserParams params = new UserController.UserParams();
        params.setId(7L);
        params.setOrgId(11L);

        assertThrows(Http403Exception.class, () -> controller.update(params));
        verify(userService, never()).update(any(), any(), any(), any());
    }

    /**
     * 单个读取与列表同一组织范围：返回值里有完整的手机号码和邮箱，以前不检查，换个 ID 就能读出任何组织的用户
     */
    @Test
    void aUserOutsideTheSitesOrgCannotBeRead() {
        User target = new User();
        target.setId(7L);
        target.setOrgId(99L);
        when(userService.select(7L)).thenReturn(target);

        assertThrows(Http403Exception.class, () -> controller.show(7L));
    }

    @Test
    void aUserInsideTheSitesOrgAndOneselfCanBeRead() {
        User inside = new User();
        inside.setId(7L);
        inside.setOrgId(11L);
        when(userService.select(7L)).thenReturn(inside);
        // 自己的资料不看组织：操作者的主组织可以在当前站点的组织之外（靠扩展组织进入站点）
        User self = new User();
        self.setId(5L);
        self.setOrgId(99L);
        when(userService.select(5L)).thenReturn(self);

        assertSame(inside, controller.show(7L));
        assertSame(self, controller.show(5L));
    }

    /**
     * 扩展组织（高级版）决定用户的数据范围：新加上的须在操作者的组织范围之内，原来就有的照常保留
     */
    @Test
    void anExtendedOrgOutsideTheOperatorsRangeIsRefused() {
        User target = new User();
        target.setId(7L);
        target.setOrgId(11L);
        target.setRank((short) 5);
        when(userService.select(7L)).thenReturn(target);
        UserController.UserParams params = new UserController.UserParams();
        params.setId(7L);
        params.setOrgId(11L);
        params.setOrgIds(List.of(99L));
        doThrow(new Http403Exception("Org data forbidden. ID: 99")).when(orgService)
                .requireWithinOperatorRange(any(), eq(99L));

        assertThrows(Http403Exception.class, () -> controller.update(params, UserController.TIER_EXTENDED_ORGS));
        verify(userService, never()).update(any(), any(), any(), any());
    }

    @Test
    void anExtendedOrgTheUserAlreadyHasIsKeptWithoutAsking() {
        Org heldOrg = new Org();
        heldOrg.setId(99L);
        User target = new User();
        target.setId(7L);
        target.setOrgId(11L);
        target.setRank((short) 5);
        target.setOrgList(List.of(heldOrg));
        when(userService.select(7L)).thenReturn(target);
        UserController.UserParams params = new UserController.UserParams();
        params.setId(7L);
        params.setOrgId(11L);
        params.setOrgIds(List.of(99L));

        controller.update(params, UserController.TIER_EXTENDED_ORGS);

        verify(orgService, never()).requireWithinOperatorRange(any(), eq(99L));
        verify(userService).update(eq(target), any(), eq(SITE_ORG), eq(List.of(99L)));
    }

    @Test
    void replacingExtendedOrgsOnEverySiteNeedsGlobalPermission() {
        User target = new User();
        target.setId(7L);
        target.setOrgId(11L);
        target.setRank((short) 5);
        when(userService.select(7L)).thenReturn(target);
        UserController.UserParams params = new UserController.UserParams();
        params.setId(7L);
        params.setOrgId(11L);
        params.setGlobal(true);

        assertThrows(Http403Exception.class, () -> controller.update(params, UserController.TIER_EXTENDED_ORGS));
        verify(userService, never()).update(any(), any(), any(), any());
    }
}
