package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.domain.Role;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.SeparationOfDuties;
import com.ujcms.cms.core.service.RoleService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Commercial;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.common.web.exception.Http400Exception;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 修改角色按角色<b>原来所在</b>的站点判断：请求体里的 siteId 不作数。以前先把请求体抄到角色上再校验，
 * 校验的是调用方自己填的站点——别的站点的私有角色填上当前站点（或不填）就能改写，并随保存被改到当前站点名下。
 */
class RoleControllerScopeTest {
    private static final long CURRENT_SITE = 2L;
    private static final long OTHER_SITE = 1L;
    private final RoleService roleService = mock(RoleService.class);
    private final RoleController controller = new RoleController(mock(UserService.class), roleService,
            mock(SeparationOfDuties.class));

    @BeforeEach
    void setUp() {
        User operator = new User();
        operator.setId(5L);
        operator.setRank((short) 1);
        Contexts.setCurrentUser(operator);
        Site site = new Site();
        site.setId(CURRENT_SITE);
        site.setOrgId(10L);
        Contexts.setCurrentSite(site);
    }

    @AfterEach
    void tearDown() {
        Contexts.clearCurrentUser();
        Contexts.clearCurrentSite();
    }

    private Role stored(long siteId) {
        Role role = new Role();
        role.setId(9L);
        role.setSiteId(siteId);
        role.setName("原名");
        when(roleService.select(9L)).thenReturn(role);
        return role;
    }

    private static Role request(Long siteId) {
        Role bean = new Role();
        bean.setId(9L);
        bean.setSiteId(siteId);
        bean.setName("改名");
        return bean;
    }

    @Test
    void aRoleOfAnotherSiteIsRefusedWhateverSiteTheRequestNames() {
        Role role = stored(OTHER_SITE);

        assertThrows(Http400Exception.class, () -> controller.update(request(CURRENT_SITE), Commercial.getTier()));
        assertThrows(Http400Exception.class, () -> controller.update(request(null), Commercial.getTier()));
        assertThrows(Http400Exception.class, () -> controller.update(request(OTHER_SITE), Commercial.getTier()));

        verify(roleService, never()).update(any(Role.class), anyLong());
        assertEquals(OTHER_SITE, role.getSiteId());
    }

    @Test
    void aRoleOfTheCurrentSiteIsUpdatedAndKeepsItsSite() {
        Role role = stored(CURRENT_SITE);

        controller.update(request(OTHER_SITE), Commercial.getTier());

        assertEquals("改名", role.getName());
        // 请求里写的别的站点不作数
        assertEquals(CURRENT_SITE, role.getSiteId());
        verify(roleService).update(role, CURRENT_SITE);
    }
}
