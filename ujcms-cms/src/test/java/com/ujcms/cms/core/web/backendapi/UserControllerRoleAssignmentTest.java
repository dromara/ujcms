package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.component.UserBatchService;
import com.ujcms.cms.core.domain.Org;
import com.ujcms.cms.core.domain.Role;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.domain.support.EntityConstants;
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

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 权限设置里分配角色：新分配的角色须是本站点的或全局共享的，权限不能超出操作者本人可以授出的范围；用户原来就持有的角色照常保留。
 * 扩展组织是高级版功能：低于高级版时新增不写入、修改不改动。
 */
class UserControllerRoleAssignmentTest {
    private static final long SITE = 1L;
    private static final long SITE_ORG = 10L;
    private static final long TARGET = 7L;
    private final OrgService orgService = mock(OrgService.class);
    private final UserService userService = mock(UserService.class);
    private final RoleService roleService = mock(RoleService.class);
    private final UserController controller = new UserController(roleService, orgService, userService,
            mock(UserBatchService.class), mock(Props.class), mock(SeparationOfDuties.class), mock(ConfigService.class),
            mock(com.ujcms.cms.core.service.UserTotpService.class));
    private final User target = new User();

    @BeforeEach
    void setUp() {
        // 受限的管理员：只能授出“文章列表”
        Role own = role(2L, SITE, "article:list,user:updatePermission");
        own.setGrantPermission("article:list");
        Org org = new Org();
        org.setId(SITE_ORG);
        User operator = new User();
        operator.setId(5L);
        operator.setOrgId(SITE_ORG);
        operator.setOrg(org);
        operator.setRank((short) 1);
        operator.setRoleList(List.of(own));
        Contexts.setCurrentUser(operator);
        Site site = new Site();
        site.setId(SITE);
        site.setOrgId(SITE_ORG);
        Contexts.setCurrentSite(site);
        when(orgService.isDescendant(SITE_ORG, SITE_ORG)).thenReturn(true);
        target.setId(TARGET);
        target.setUsername("alice");
        target.setOrgId(SITE_ORG);
        target.setRank((short) 5);
        target.setRoleList(new ArrayList<>());
        when(userService.select(TARGET)).thenReturn(target);
    }

    @AfterEach
    void tearDown() {
        Contexts.clearCurrentUser();
        Contexts.clearCurrentSite();
    }

    private static Role role(long id, long siteId, String permission) {
        Role role = new Role();
        role.setId(id);
        role.setName("role" + id);
        role.setSiteId(siteId);
        role.setPermission(permission);
        role.setAllGrantPermission(false);
        return role;
    }

    private UserController.UserParams assign(Long... roleIds) {
        UserController.UserParams params = new UserController.UserParams();
        params.setId(TARGET);
        params.setRank((short) 5);
        params.setRoleIds(List.of(roleIds));
        return params;
    }

    @Test
    void aRoleWithinTheOperatorsGrantablePermissionsIsAssigned() {
        when(roleService.select(30L)).thenReturn(role(30L, SITE, "article:list"));

        controller.updatePermission(assign(30L));

        verify(userService).update(target, List.of(30L));
    }

    @Test
    void aRoleBeyondTheOperatorsGrantablePermissionsIsRefused() {
        when(roleService.select(31L)).thenReturn(role(31L, SITE, "article:list,role:updatePermission"));

        Http403Exception e = assertThrows(Http403Exception.class, () -> controller.updatePermission(assign(31L)));

        assertEquals("error.user.roleBeyondOperator", e.getMessage());
        verify(userService, never()).update(any(User.class), anyList());
    }

    @Test
    void aRoleOfAnotherSiteIsRefusedUnlessItIsSharedGlobally() {
        when(roleService.select(32L)).thenReturn(role(32L, 2L, "article:list"));
        Role shared = role(33L, 2L, "article:list");
        shared.setScope(EntityConstants.SCOPE_GLOBAL);
        when(roleService.select(33L)).thenReturn(shared);

        Http403Exception e = assertThrows(Http403Exception.class, () -> controller.updatePermission(assign(32L)));
        assertEquals("error.user.roleOutOfSite", e.getMessage());

        controller.updatePermission(assign(33L));
        verify(userService).update(target, List.of(33L));
    }

    @Test
    void rolesTheUserAlreadyHoldsAreKeptWhateverTheyCarry() {
        Role held = role(34L, 2L, "config:update");
        held.setAllPermission(true);
        target.setRoleList(new ArrayList<>(List.of(held)));
        when(roleService.select(34L)).thenReturn(held);
        when(roleService.select(30L)).thenReturn(role(30L, SITE, "article:list"));

        controller.updatePermission(assign(34L, 30L));

        verify(userService).update(target, List.of(34L, 30L));
    }

    private UserController.UserParams edit() {
        UserController.UserParams params = new UserController.UserParams();
        params.setId(TARGET);
        params.setUsername("alice");
        params.setOrgId(SITE_ORG);
        params.setOrgIds(List.of(11L));
        return params;
    }

    @Test
    void extendedOrgsAreLeftAloneBelowTheTierThatHasThem() {
        controller.update(edit(), UserController.TIER_EXTENDED_ORGS - 1);

        verify(userService).update(target, target.getExt());
        verify(userService, never()).update(any(), any(), any(), any());
    }

    @Test
    void extendedOrgsAreSavedFromTheTierThatHasThem() {
        controller.update(edit(), UserController.TIER_EXTENDED_ORGS);

        verify(userService).update(eq(target), eq(target.getExt()), eq(SITE_ORG), eq(List.of(11L)));
    }

    @Test
    void aNewUserGetsNoExtendedOrgsBelowTheTierThatHasThem() {
        UserController.UserParams params = edit();
        params.setId(null);
        params.setUsername("bob");

        controller.create(params, UserController.TIER_EXTENDED_ORGS - 1);
        verify(userService).insert(any(User.class), any(), eq(List.of()));

        controller.create(params, UserController.TIER_EXTENDED_ORGS);
        verify(userService).insert(any(User.class), any(), eq(List.of(11L)));
    }
}
