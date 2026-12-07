package com.ujcms.cms.core.security;

import com.ujcms.cms.core.domain.Role;
import com.ujcms.cms.core.domain.User;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.Set;

/**
 * 把角色分配给用户时的规则（权限设置、批量添加角色、批量录入和导入用户时带的角色共用）。
 * <p>
 * 分配角色就是授出角色里的权限，所以与修改角色权限同一条界线（{@code RoleController#validateNotBeyondOperator}）：
 * 不能超出操作者本人。只看等级是不够的——角色的等级默认是最低一级，谁都够得着；没有这一条，不能往角色里加某项权限的人，
 * 把一个已经有这项权限的角色分配给自己或别人就行了。
 * <p>
 * 只核对这次新分配的角色：用户原来就持有的角色照常保留，不会因为操作者够不着而保存不了。
 *
 * @author PONY
 */
public final class RoleAssignment {
    /**
     * 角色在这个站点里能不能分配：本站点的角色，或全局共享的角色。与角色列表（权限设置里可以勾选的那些）同一口径，
     * 直接提交别的站点的角色 ID 不行
     */
    public static boolean inSite(Role role, Long siteId) {
        return role.isGlobal() || siteId.equals(role.getSiteId());
    }

    /**
     * 角色的权限是否都在操作者可以授出的范围之内：
     * <ul>
     *   <li>功能权限、可授权限里的每一项都在操作者的“可授权限”之内；带“全部功能权限”“全部可授权限”的角色，
     *   要求操作者有“全部可授权限”；</li>
     *   <li>“全局数据”“全部文章 / 栏目 / 状态权限”，操作者本人有才能分配；</li>
     *   <li>数据范围不能比操作者的更宽。</li>
     * </ul>
     */
    public static boolean withinOperator(Role role, User operator) {
        if (!operator.hasAllGrantPermission()) {
            if (Boolean.TRUE.equals(role.getAllPermission()) || Boolean.TRUE.equals(role.getAllGrantPermission())) {
                return false;
            }
            Set<String> granted = codes(role.getPermission());
            granted.addAll(codes(role.getGrantPermission()));
            if (!new HashSet<>(operator.getGrantPermissions()).containsAll(granted)) {
                return false;
            }
        }
        if ((Boolean.TRUE.equals(role.getGlobalPermission()) && !operator.hasGlobalPermission())
                || (Boolean.TRUE.equals(role.getAllArticlePermission()) && !operator.hasAllArticlePermission())
                || (Boolean.TRUE.equals(role.getAllChannelPermission()) && !operator.hasAllChannelPermission())
                || (Boolean.TRUE.equals(role.getAllStatusPermission()) && !operator.hasAllStatusPermission())) {
            return false;
        }
        // 数据范围数值越小越宽
        Short scope = role.getDataScope();
        return scope == null || scope >= operator.getDataScope();
    }

    /**
     * 逗号分隔的权限码
     */
    public static Set<String> codes(@Nullable String permission) {
        Set<String> codes = new HashSet<>();
        if (StringUtils.isNotBlank(permission)) {
            for (String token : StringUtils.split(permission, ",")) {
                if (StringUtils.isNotBlank(token)) {
                    codes.add(token.trim());
                }
            }
        }
        return codes;
    }

    private RoleAssignment() {
        throw new IllegalStateException("Utility class");
    }
}
