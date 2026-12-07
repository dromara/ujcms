package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.aop.annotations.OperationLog;
import com.ujcms.cms.core.aop.enums.OperationType;
import com.ujcms.cms.core.domain.Role;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.RoleAssignment;
import com.ujcms.cms.core.security.SeparationOfDuties;
import com.ujcms.cms.core.service.RoleService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.service.args.RoleArgs;
import com.ujcms.cms.core.support.Commercial;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.web.support.RecentLogin;
import com.ujcms.common.web.Entities;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Responses.Body;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http403Exception;
import com.ujcms.common.web.exception.Http404Exception;
import org.springframework.http.ResponseEntity;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static com.ujcms.cms.core.domain.support.EntityConstants.SCOPE_PRIVATE;
import static com.ujcms.cms.core.support.Contexts.getCurrentSiteId;
import static com.ujcms.cms.core.support.UrlConstants.BACKEND_API;
import static com.ujcms.cms.core.web.support.ValidUtils.*;
import static com.ujcms.common.query.QueryUtils.getQueryMap;

/**
 * 角色 Controller
 *
 * @author PONY
 */
@RestController("backendRoleController")
@RequestMapping(BACKEND_API + "/core/role")
public class RoleController {
    private final UserService userService;
    private final RoleService service;
    private final SeparationOfDuties separationOfDuties;

    public RoleController(UserService userService, RoleService service, SeparationOfDuties separationOfDuties) {
        this.userService = userService;
        this.service = service;
        this.separationOfDuties = separationOfDuties;
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('role:list','*')")
    public List<Role> list(HttpServletRequest request) {
        RoleArgs args = RoleArgs.of(getQueryMap(request.getQueryString()))
                .scopeSiteId(getCurrentSiteId());
        return service.selectList(args);
    }

    @GetMapping("{id}")
    @PreAuthorize("hasAnyAuthority('role:show','*')")
    public Role show(@PathVariable Long id) {
        Role bean = service.select(id);
        if (bean == null) {
            throw new Http404Exception(ROLE_NOT_FOUND + id);
        }
        dataInSite(bean.getSiteId(), getCurrentSiteId());
        return bean;
    }

    /**
     * 角色的“类型”所需版本：高级版。低于这个版本时页面上不能选，接口同样不认：新增取默认值（常规角色），修改保持原值
     */
    static final int TIER_ROLE_TYPE = 3;

    @PostMapping
    @PreAuthorize("hasAnyAuthority('role:create','*')")
    @OperationLog(module = "role", operation = "create", type = OperationType.CREATE)
    public ResponseEntity<Body> create(@RequestBody Role bean) {
        return create(bean, Commercial.getTier());
    }

    /**
     * 按版本新增（单元测试按版本分别验证）
     */
    ResponseEntity<Body> create(Role bean, int tier) {
        User currentUser = Contexts.getCurrentUser();
        Role role = new Role();
        Short defaultType = role.getType();
        Entities.copy(bean, role, Role.PERMISSION_FIELDS);
        if (tier < TIER_ROLE_TYPE) {
            role.setType(defaultType);
        }
        validateBean(role, false, role.getRank(), null, currentUser);
        // 赋予当前用户相同的数据权限
        role.setAllPermission(currentUser.hasAllPermission());
        role.setAllGrantPermission(currentUser.hasAllGrantPermission());
        role.setAllArticlePermission(currentUser.hasAllArticlePermission());
        role.setAllChannelPermission(currentUser.hasAllChannelPermission());
        role.setGlobalPermission(currentUser.hasGlobalPermission());
        role.setDataScope(currentUser.getDataScope());
        service.insert(role, getCurrentSiteId());
        return Responses.ok();
    }

    @PutMapping
    @PreAuthorize("hasAnyAuthority('role:update','*')")
    @OperationLog(module = "role", operation = "update", type = OperationType.UPDATE)
    public ResponseEntity<Body> update(@RequestBody Role bean) {
        return update(bean, Commercial.getTier());
    }

    /**
     * 按版本修改（单元测试按版本分别验证）
     */
    ResponseEntity<Body> update(Role bean, int tier) {
        User currentUser = Contexts.getCurrentUser();
        Role role = service.select(bean.getId());
        if (role == null) {
            throw new Http404Exception(ROLE_NOT_FOUND + bean.getId());
        }
        boolean origGlobal = role.isGlobal();
        Short origRank = role.getRank();
        Short origScope = role.getScope();
        Short origType = role.getType();
        // 权限字段只经“权限设置”修改。站点也不从请求里取：下面按角色<b>原来所在</b>的站点判断能不能改——
        // 照抄请求里的 siteId 再校验，校验的就是调用方自己填的值，别的站点的私有角色填上当前站点即可改写，并被改到当前站点名下
        Entities.copy(bean, role, UPDATE_EXCLUDES);
        if (tier < TIER_ROLE_TYPE) {
            role.setType(origType);
        }
        validateBean(role, origGlobal, origRank, origScope, currentUser);
        service.update(role, getCurrentSiteId());
        return Responses.ok();
    }

    @PutMapping("permission")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('role:updatePermission','*')")
    @OperationLog(module = "role", operation = "updatePermission", type = OperationType.UPDATE)
    public ResponseEntity<Body> updatePermission(@RequestBody RoleParams bean) {
        User currentUser = Contexts.getCurrentUser();
        Role role = service.select(bean.getId());
        if (role == null) {
            throw new Http404Exception(ROLE_NOT_FOUND + bean.getId());
        }
        Short origRank = role.getRank();
        Short origScope = role.getScope();
        Role orig = new Role();
        Entities.copyIncludes(role, orig, Role.PERMISSION_FIELDS);
        Entities.copyIncludes(bean, role, Role.PERMISSION_FIELDS);
        validateBean(role, false, origRank, origScope, currentUser);
        validateNotBeyondOperator(role, orig, currentUser);
        checkSeparationOfDuties(role);
        Site site = Contexts.getCurrentSite();
        service.update(role, bean.getArticlePermissions(), bean.getChannelPermissions(), bean.getOrgPermissions(),
                site.getId(), site.getOrgId());
        return Responses.ok();
    }

    @PutMapping("order")
    @PreAuthorize("hasAnyAuthority('role:update','*')")
    @OperationLog(module = "role", operation = "updateOrder", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateOrder(@RequestBody Long[] ids) {
        User currentUser = Contexts.getCurrentUser();
        Site currentSite = Contexts.getCurrentSite();
        List<Role> list = new ArrayList<>();
        for (Long id : ids) {
            Role role = service.select(id);
            if (role == null) {
                throw new Http404Exception(ROLE_NOT_FOUND + id);
            }
            dataInSite(role.getSiteId(), currentSite.getId());
            if (role.isGlobal() && !currentUser.hasGlobalPermission()) {
                continue;
            }
            list.add(role);
        }
        service.updateOrder(list);
        return Responses.ok();
    }

    @DeleteMapping
    @PreAuthorize("hasAnyAuthority('role:delete','*')")
    @OperationLog(module = "role", operation = "delete", type = OperationType.DELETE)
    public ResponseEntity<Body> delete(@RequestBody List<Long> ids) {
        User currentUser = Contexts.getCurrentUser();
        ids.forEach(id -> Optional.ofNullable(id).map(service::select).ifPresent(bean -> {
            // 内置的“管理角色”（ID 1）不能删除，与角色编辑窗口一致：删了它，持有它的用户都失去权限
            if (bean.getId() <= 1) {
                throw new Http400Exception("Built-in role cannot be deleted: " + bean.getId());
            }
            validatePermission(bean.getSiteId(), bean.isGlobal(), bean.getRank(), bean.getRank(), currentUser);
        }));
        service.delete(ids);
        return Responses.ok();
    }

    @GetMapping("article-permissions")
    @PreAuthorize("hasAnyAuthority('role:list','*')")
    public List<Long> articlePermissions(Long roleId, @Nullable Long siteId) {
        return service.listArticlePermissions(roleId, siteId != null ? siteId : getCurrentSiteId());
    }

    @GetMapping("channel-permissions")
    @PreAuthorize("hasAnyAuthority('role:list','*')")
    public List<Long> channelPermissions(Long roleId, @Nullable Long siteId) {
        return service.listChannelPermissions(roleId, siteId != null ? siteId : getCurrentSiteId());
    }

    @GetMapping("org-permissions")
    @PreAuthorize("hasAnyAuthority('role:list','*')")
    public List<Long> orgPermissions(Long roleId) {
        // 组织权限与站点无关：取本站点组织树里看得到的那些（站点组织子树 + 前台组织）
        return service.listOrgPermissions(roleId, Contexts.getCurrentSite().getOrgId());
    }

    /**
     * 全局共享数据如果被其它站点使用，则不可以改为本站私有数据
     */
    @GetMapping("scope-not-allowed")
    @PreAuthorize("hasAnyAuthority('role:validation','*')")
    public boolean scopeNotAllowed(@RequestParam int scope, Long roleId) {
        Site site = Contexts.getCurrentSite();
        return scope == SCOPE_PRIVATE && userService.existsByRoleId(roleId, site.getOrgId());
    }

    private void validatePermission(Long siteId, boolean isGlobal, Short origRank, Short newRank, User currentUser) {
        dataInSite(siteId, getCurrentSiteId());
        rankPermission(origRank, newRank, currentUser.getRank());
        globalPermission(isGlobal, currentUser.hasGlobalPermission());
    }

    private void validateBean(Role role, boolean origGlobal, Short origRank, @Nullable Short origScope,
                              User currentUser) {
        boolean isGlobal = role.isGlobal() || origGlobal;
        validatePermission(role.getSiteId(), isGlobal, origRank, role.getRank(), currentUser);
        // 共享范围未修改时不校验，避免存量数据不符合规则（如私有角色已被本机构外用户使用）导致无法保存
        if (!Objects.equals(role.getScope(), origScope) && scopeNotAllowed(role.getScope(), role.getId())) {
            throw new Http400Exception("scope not allowed " + role.getScope());
        }
    }

    /**
     * 角色的权限不能超出操作者本人：新授出的功能权限要在操作者的“可授权限”之内（操作者有“全部可授权限”时不限）；
     * 新开启的“全部功能权限”“全部可授权限”要求操作者有“全部可授权限”，“全局数据”“全部文章 / 栏目 / 状态权限”要求操作者本人有；
     * 数据范围不能放宽到比操作者更宽。只检查这次改动的部分：角色原有的权限照常保留，不会因为操作者没有而保存不了。
     * 把角色分配给用户时是同一条界线，见 {@link RoleAssignment#withinOperator}
     */
    static void validateNotBeyondOperator(Role role, Role orig, User operator) {
        boolean allGrant = operator.hasAllGrantPermission();
        if (!allGrant && (newlyOn(role.getAllPermission(), orig.getAllPermission())
                || newlyOn(role.getAllGrantPermission(), orig.getAllGrantPermission()))) {
            throw new Http403Exception("Cannot grant all permissions beyond your own");
        }
        if (!allGrant) {
            Set<String> grantable = new HashSet<>(operator.getGrantPermissions());
            Set<String> added = new HashSet<>(codes(role.getPermission()));
            added.addAll(codes(role.getGrantPermission()));
            added.removeAll(codes(orig.getPermission()));
            added.removeAll(codes(orig.getGrantPermission()));
            for (String code : added) {
                if (!grantable.contains(code)) {
                    throw new Http403Exception("Cannot grant permission beyond your own: " + code);
                }
            }
        }
        if ((newlyOn(role.getGlobalPermission(), orig.getGlobalPermission()) && !operator.hasGlobalPermission())
                || (newlyOn(role.getAllArticlePermission(), orig.getAllArticlePermission())
                && !operator.hasAllArticlePermission())
                || (newlyOn(role.getAllChannelPermission(), orig.getAllChannelPermission())
                && !operator.hasAllChannelPermission())
                || (newlyOn(role.getAllStatusPermission(), orig.getAllStatusPermission())
                && !operator.hasAllStatusPermission())) {
            throw new Http403Exception("Cannot grant data permissions beyond your own");
        }
        // 数据范围数值越小越宽
        Short scope = role.getDataScope();
        if (scope != null && !Objects.equals(scope, orig.getDataScope()) && scope < operator.getDataScope()) {
            throw new Http403Exception("Cannot widen the data scope beyond your own: " + scope);
        }
    }

    private static boolean newlyOn(@Nullable Boolean now, @Nullable Boolean before) {
        return Boolean.TRUE.equals(now) && !Boolean.TRUE.equals(before);
    }

    private static Set<String> codes(@Nullable String permission) {
        return RoleAssignment.codes(permission);
    }

    /**
     * 三权分立开启时，改了角色的功能权限，持有这个角色的每个用户都要重新按其用户类型校验：
     * 否则给系统管理员持有的角色加上审计权限，就绕开了分配角色时的检查
     */
    private void checkSeparationOfDuties(Role edited) {
        if (!separationOfDuties.isEnabled()) {
            return;
        }
        for (Long userId : userService.listIdByRoleId(edited.getId())) {
            User user = userService.select(userId);
            if (user == null) {
                continue;
            }
            List<Role> roles = user.getRoleList().stream()
                    .map(r -> r.getId().equals(edited.getId()) ? edited : r).toList();
            separationOfDuties.check(user.getType(), roles);
        }
    }

    private static final String ROLE_NOT_FOUND = "Role not found. ID = ";
    /**
     * 修改角色时不从请求里取的字段：权限字段（{@link Role#PERMISSION_FIELDS}）和所属站点
     */
    private static final List<String> UPDATE_EXCLUDES;

    static {
        List<String> excludes = new ArrayList<>(Role.PERMISSION_FIELDS);
        excludes.add("siteId");
        UPDATE_EXCLUDES = List.copyOf(excludes);
    }

    public static class RoleParams extends Role {
        private static final long serialVersionUID = 1L;
        /**
         * 文章权限，栏目ID列表
         */
        private List<Long> articlePermissions = new ArrayList<>();
        /**
         * 栏目权限，栏目ID列表
         */
        private List<Long> channelPermissions = new ArrayList<>();
        /**
         * 组织ID权限
         */
        private List<Long> orgPermissions = new ArrayList<>();

        public List<Long> getArticlePermissions() {
            return articlePermissions;
        }

        public void setArticlePermissions(List<Long> articlePermissions) {
            this.articlePermissions = articlePermissions;
        }

        public List<Long> getChannelPermissions() {
            return channelPermissions;
        }

        public void setChannelPermissions(List<Long> channelPermissions) {
            this.channelPermissions = channelPermissions;
        }

        public List<Long> getOrgPermissions() {
            return orgPermissions;
        }

        public void setOrgPermissions(List<Long> orgPermissions) {
            this.orgPermissions = orgPermissions;
        }
    }
}