package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.domain.Role;
import com.ujcms.cms.core.domain.User;
import com.ujcms.common.web.exception.Http403Exception;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 保存角色的权限时，不能授出操作者本人没有的权限；角色原有、这次没改动的权限照常保留。
 */
class RoleControllerGrantTest {
    private static User operator(String grantPermission, short dataScope) {
        Role own = new Role();
        own.setId(1L);
        own.setPermission("article:list,user:list");
        own.setGrantPermission(grantPermission);
        own.setDataScope(dataScope);
        // 字段默认值是“全部可授权限”“全部文章 / 栏目权限”，这里按受限的管理员设置
        own.setAllGrantPermission(false);
        own.setAllArticlePermission(false);
        own.setAllChannelPermission(false);
        User user = new User();
        user.setId(5L);
        user.setRoleList(List.of(own));
        return user;
    }

    private static Role role(String permission) {
        Role role = new Role();
        role.setId(9L);
        role.setPermission(permission);
        role.setDataScope(Role.DATA_SCOPE_ORG);
        return role;
    }

    @Test
    void permissionsOutsideTheOperatorsGrantableOnesAreRefused() {
        User operator = operator("article:list", Role.DATA_SCOPE_ORG);
        Role orig = role("article:list");
        assertThrows(Http403Exception.class,
                () -> RoleController.validateNotBeyondOperator(role("article:list,role:updatePermission"), orig, operator));
        assertDoesNotThrow(() -> RoleController.validateNotBeyondOperator(role("article:list"), orig, operator));
    }

    @Test
    void allPermissionAndGlobalDataNeedTheOperatorToHoldThem() {
        User operator = operator("article:list", Role.DATA_SCOPE_ORG);
        Role orig = role("article:list");
        Role all = role("article:list");
        all.setAllPermission(true);
        assertThrows(Http403Exception.class, () -> RoleController.validateNotBeyondOperator(all, orig, operator));
        Role global = role("article:list");
        global.setGlobalPermission(true);
        assertThrows(Http403Exception.class, () -> RoleController.validateNotBeyondOperator(global, orig, operator));
    }

    @Test
    void theDataScopeCannotBeWidenedBeyondTheOperators() {
        User operator = operator("article:list", Role.DATA_SCOPE_ORG);
        Role orig = role("article:list");
        Role wider = role("article:list");
        wider.setDataScope(Role.DATA_SCOPE_ALL);
        assertThrows(Http403Exception.class, () -> RoleController.validateNotBeyondOperator(wider, orig, operator));
    }

    @Test
    void whatTheRoleAlreadyHadIsKeptEvenIfTheOperatorLacksIt() {
        User operator = operator("article:list", Role.DATA_SCOPE_ORG);
        Role orig = role("article:list,config:update");
        orig.setGlobalPermission(true);
        orig.setDataScope(Role.DATA_SCOPE_ALL);
        Role unchanged = role("article:list,config:update");
        unchanged.setGlobalPermission(true);
        unchanged.setDataScope(Role.DATA_SCOPE_ALL);
        assertDoesNotThrow(() -> RoleController.validateNotBeyondOperator(unchanged, orig, operator));
    }

    @Test
    void anOperatorWithAllGrantPermissionsIsNotLimitedByCodes() {
        User operator = operator("", Role.DATA_SCOPE_ALL);
        operator.getRoleList().get(0).setAllGrantPermission(true);
        assertDoesNotThrow(() -> RoleController.validateNotBeyondOperator(role("anything:at:all"), role(""), operator));
    }
}
