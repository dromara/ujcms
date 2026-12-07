package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.domain.Role;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.SeparationOfDuties;
import com.ujcms.cms.core.service.RoleService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 角色的“类型”是高级版功能：低于高级版时页面上不能选，直接调用接口同样不能改——新增取默认值（常规角色），修改保持原值。
 */
class RoleControllerTierTest {
    private static final short TYPE_AUDIT = 3;
    private static final short TYPE_REGULAR = 4;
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
        site.setId(1L);
        site.setOrgId(10L);
        Contexts.setCurrentSite(site);
    }

    @AfterEach
    void tearDown() {
        Contexts.clearCurrentUser();
        Contexts.clearCurrentSite();
    }

    private static Role request(Long id) {
        Role bean = new Role();
        bean.setId(id);
        bean.setName("审计");
        bean.setType(TYPE_AUDIT);
        return bean;
    }

    private Role created() {
        ArgumentCaptor<Role> captor = ArgumentCaptor.forClass(Role.class);
        verify(roleService).insert(captor.capture(), eq(1L));
        return captor.getValue();
    }

    @Test
    void aNewRoleIsARegularOneBelowTheTierThatHasTypes() {
        controller.create(request(null), RoleController.TIER_ROLE_TYPE - 1);
        assertEquals(TYPE_REGULAR, created().getType());
    }

    @Test
    void aNewRoleTakesTheRequestedTypeFromTheTierThatHasTypes() {
        controller.create(request(null), RoleController.TIER_ROLE_TYPE);
        assertEquals(TYPE_AUDIT, created().getType());
    }

    @Test
    void anExistingRoleKeepsItsTypeBelowTheTierThatHasTypes() {
        Role stored = new Role();
        stored.setId(9L);
        stored.setSiteId(1L);
        when(roleService.select(9L)).thenReturn(stored);

        controller.update(request(9L), RoleController.TIER_ROLE_TYPE - 1);
        assertEquals(TYPE_REGULAR, stored.getType());
        assertEquals("审计", stored.getName());

        controller.update(request(9L), RoleController.TIER_ROLE_TYPE);
        assertEquals(TYPE_AUDIT, stored.getType());
    }
}
