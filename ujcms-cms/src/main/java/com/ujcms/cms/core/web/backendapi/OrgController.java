package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.aop.annotations.OperationLog;
import com.ujcms.cms.core.aop.enums.OperationType;
import com.ujcms.cms.core.component.ArticleDataPermission;
import com.ujcms.cms.core.domain.*;
import com.ujcms.cms.core.service.OrgService;
import com.ujcms.cms.core.service.args.OrgArgs;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.web.support.MoveParams;
import com.ujcms.cms.core.web.support.ValidUtils;
import com.ujcms.common.db.tree.TreeMoveType;
import com.ujcms.common.db.tree.TreeSortEntity;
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
import java.util.*;

import static com.ujcms.cms.core.support.Contexts.getCurrentSiteId;
import static com.ujcms.cms.core.support.UrlConstants.BACKEND_API;
import static com.ujcms.common.query.QueryUtils.getQueryMap;

/**
 * 组织 Controller
 *
 * @author PONY
 */
@RestController("backendOrgController")
@RequestMapping(BACKEND_API + "/core/org")
public class OrgController {
    private final ArticleDataPermission dataPermission;
    private final OrgService service;

    public OrgController(ArticleDataPermission dataPermission, OrgService service) {
        this.dataPermission = dataPermission;
        this.service = service;
    }

    /**
     * @param includeMemberOrg 另加前台组织：它不在任何站点组织之下，是单独的一个根。授“有权限的组织”的组织树要用，
     *                         否则访客、前台会员提交的数据没法授给按“有权限的组织”的角色、组织
     */
    @GetMapping
    @PreAuthorize("hasAnyAuthority('org:list','*')")
    public Object list(@RequestParam(defaultValue = "false") boolean current,
                       @RequestParam(defaultValue = "true") boolean isIncludeChildren,
                       @RequestParam(defaultValue = "false") boolean isIncludeSelf,
                       @RequestParam(defaultValue = "false") boolean includeMemberOrg,
                       @Nullable Long parentId,
                       HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        boolean needParentId = current || !user.hasGlobalPermission();
        if (parentId == null && needParentId) {
            parentId = Contexts.getCurrentSite().getOrgId();
        }
        OrgArgs args = OrgArgs.of(getQueryMap(request.getQueryString()));
        if (isIncludeChildren) {
            args.ancestorId(parentId);
        } else if (parentId == null) {
            args.parentIdIsNull();
        } else if (isIncludeSelf) {
            args.parentIdAndSelf(parentId);
        } else {
            args.parentId(parentId);
        }
        List<Org> list = service.selectList(args);
        if (includeMemberOrg && list.stream().noneMatch(org -> Org.MEMBER_ORG_ID.equals(org.getId()))) {
            Org memberOrg = service.select(Org.MEMBER_ORG_ID);
            if (memberOrg != null) {
                list = new ArrayList<>(list);
                list.add(memberOrg);
            }
        }
        return list;
    }

    @GetMapping("{id}")
    @PreAuthorize("hasAnyAuthority('org:show','*')")
    public Object show(@PathVariable Long id) {
        Org bean = service.select(id);
        if (bean == null) {
            return Responses.notFound(ORG_NOT_FOUND + id);
        }
        Site site = Contexts.getCurrentSite();
        User user = Contexts.getCurrentUser();
        List<Long> orgIds = service.listByAncestorId(site.getOrgId());
        validateDataPermission(orgIds, user, bean.getId());
        return bean;
    }

    @PostMapping
    @PreAuthorize("hasAnyAuthority('org:create','*')")
    @OperationLog(module = "org", operation = "create", type = OperationType.CREATE)
    public ResponseEntity<Body> create(@RequestBody Org bean) {
        ValidUtils.properties(bean, null, TEXT_FIELDS);
        Org org = new Org();
        Entities.copy(bean, org);
        Site site = Contexts.getCurrentSite();
        User user = Contexts.getCurrentUser();
        List<Long> orgIds = service.listByAncestorId(site.getOrgId());
        validateDataPermission(orgIds, user, org.getParentId());
        service.insert(org);
        return Responses.ok();
    }

    @PutMapping
    @PreAuthorize("hasAnyAuthority('org:update','*')")
    @OperationLog(module = "org", operation = "update", type = OperationType.UPDATE)
    public ResponseEntity<Body> update(@RequestBody Org bean) {
        Org org = service.select(bean.getId());
        if (org == null) {
            return Responses.notFound(ORG_NOT_FOUND + bean.getId());
        }
        Long origParentId = org.getParentId();
        ValidUtils.properties(bean, org, TEXT_FIELDS);
        Entities.copy(bean, org, "parentId", "order");
        List<Long> ancestorIds = service.listByAncestorId(org.getId());
        if (ancestorIds.contains(org.getParentId())) {
            return Responses.notFound("Org parentId cannot be its own descendant. ID = " + org.getParentId());
        }
        User user = Contexts.getCurrentUser();
        List<Long> permissionOrgIds = service.listByAncestorId(user.getOrgId());
        if (Objects.equals(origParentId, org.getParentId())) {
            validateDataPermission(permissionOrgIds, user, org.getId());
        } else {
            validateDataPermission(permissionOrgIds, user, org.getId(), org.getParentId());
        }
        service.update(org);
        return Responses.ok();
    }

    @PutMapping("permission")
    @PreAuthorize("hasAnyAuthority('org:updatePermission','*')")
    @OperationLog(module = "org", operation = "updatePermission", type = OperationType.UPDATE)
    public ResponseEntity<Body> updatePermission(@RequestBody RoleController.RoleParams bean) {
        Site site = Contexts.getCurrentSite();
        User user = Contexts.getCurrentUser();
        Org org = service.select(bean.getId());
        if (org == null) {
            throw new Http404Exception(ORG_NOT_FOUND + bean.getId());
        }
        List<Long> permissionOrgIds = service.listByAncestorId(user.getOrgId());
        validateDataPermission(permissionOrgIds, user, bean.getId());
        service.updatePermission(org.getId(), site.getId(), bean.getArticlePermissions(), bean.getChannelPermissions(),
                bean.isGlobal() ? null : site.getOrgId(), bean.getOrgPermissions());
        return Responses.ok();
    }

    @PutMapping("move")
    @PreAuthorize("hasAnyAuthority('org:update','*')")
    @OperationLog(module = "org", operation = "move", type = OperationType.UPDATE)
    public ResponseEntity<Body> move(@RequestBody MoveParams params) {
        Org from = Optional.ofNullable(service.select(params.getFromId()))
                .orElseThrow(() -> new Http404Exception(Channel.NOT_FOUND + params.getFromId()));
        Org to = Optional.ofNullable(service.select(params.getToId()))
                .orElseThrow(() -> new Http404Exception(Channel.NOT_FOUND + params.getToId()));
        // 不能移动到自己的子节点下
        for (Org parent : to.getPaths()) {
            if (parent.getId().equals(from.getId())) {
                throw new Http400Exception(String.format("Cannot move Org(id=%s) to child(id=%s)",
                        params.getFromId(), params.getToId()));
            }
        }
        // 移动的组织、目标组织和移动后的上级组织都要在操作者的组织范围内，与修改上级组织同一口径；
        // 放在目标前后时，新的上级是目标的上级（目标是顶级组织时为空，没有全局数据权限的不能移到顶级）
        User user = Contexts.getCurrentUser();
        Long newParentId = params.getType() == TreeMoveType.INNER ? to.getId() : to.getParentId();
        validateDataPermission(service.listByAncestorId(user.getOrgId()), user, from.getId(), to.getId(), newParentId);
        service.move(from, to, params.getType());
        return Responses.ok();
    }

    /**
     * 整理树形结构
     */
    @PutMapping("tidy-tree")
    @PreAuthorize("hasAnyAuthority('org:tidyTree','*')")
    @OperationLog(module = "org", operation = "tidyTree", type = OperationType.UPDATE)
    public ResponseEntity<Body> tidyTree() {
        List<Org> list = service.listForTidy();
        List<TreeSortEntity> tree = service.toTree(list);
        int size = list.size();
        service.tidyTreeOrderAndDepth(tree, size);
        service.deleteRelation();
        service.tidyTreeRelation(tree, size);
        return Responses.ok();
    }

    @DeleteMapping
    @PreAuthorize("hasAnyAuthority('org:delete','*')")
    @OperationLog(module = "org", operation = "delete", type = OperationType.DELETE)
    public ResponseEntity<Body> delete(@RequestBody List<Long> ids) {
        Site site = Contexts.getCurrentSite();
        User user = Contexts.getCurrentUser();
        List<Long> orgIds = service.listByAncestorId(site.getOrgId());
        for (Long id : ids) {
            Org bean = service.select(id);
            if (bean == null) {
                continue;
            }
            // 前台组织（0）和总部（1）是内置组织，与控制台一样不能删除
            if (bean.getId() <= 1) {
                throw new Http400Exception("Built-in org cannot be deleted: " + bean.getId());
            }
            validateDataPermission(orgIds, user, bean.getId());
            service.deleteTree(bean);
        }
        return Responses.ok();
    }

    @GetMapping("article-permissions")
    @PreAuthorize("hasAnyAuthority('org:list','*')")
    public List<Long> articlePermissions(Long orgId, @Nullable Long siteId) {
        return service.listArticlePermissions(orgId, siteId != null ? siteId : getCurrentSiteId());
    }

    @GetMapping("channel-permissions")
    @PreAuthorize("hasAnyAuthority('org:list','*')")
    public List<Long> channelPermissions(Long orgId, @Nullable Long siteId) {
        return service.listChannelPermissions(orgId, siteId != null ? siteId : getCurrentSiteId());
    }

    @GetMapping("org-permissions")
    @PreAuthorize("hasAnyAuthority('org:list','*')")
    public List<Long> orgPermissions(Long orgId, @RequestParam(defaultValue = "false") boolean global) {
        Site site = Contexts.getCurrentSite();
        return service.listOrgPermissions(orgId, global ? null : site.getOrgId());
    }

    @GetMapping("permissions")
    @PreAuthorize("hasAnyAuthority('org:list','*')")
    public Collection<Long> permissions() {
        User user = Contexts.getCurrentUser();
        // 与保存时的校验同一集合：本人的各组织，“有权限的组织”另加获授权的组织。数据范围为全部时不限，也给本人的组织
        Set<Long> orgIds = dataPermission.dataScopeOrgIds(user);
        return orgIds != null ? orgIds : user.fetchAllOrgIds();
    }

    private void validateDataPermission(List<Long> permissionOrgIds, User currentUser, Long... orgIds) {
        if (currentUser.hasGlobalPermission()) {
            return;
        }
        for (Long orgId : orgIds) {
            if (!permissionOrgIds.contains(orgId)) {
                throw new Http403Exception("Org data forbidden. ID: " + orgId);
            }
        }
    }

    private static final String ORG_NOT_FOUND = "Org not found. ID = ";
    /**
     * 按实体的 {@code @NotNull}、{@code @Length} 检查的属性：新增、修改都不整体校验请求体，缺少名称、这几项超长时也不能进数据库
     */
    private static final String[] TEXT_FIELDS = {"name", "phone", "address", "contacts"};

    public static class OrgParams extends Org {
        private static final long serialVersionUID = 1L;
        /**
         * 是否全局数据
         */
        private boolean global = false;
        /**
         * 文章权限，栏目ID列表
         */
        private List<Integer> articlePermissions = new ArrayList<>();
        /**
         * 栏目权限，栏目ID列表
         */
        private List<Integer> channelPermissions = new ArrayList<>();
        /**
         * 组织ID权限
         */
        private List<Integer> orgPermissions = new ArrayList<>();

        public boolean isGlobal() {
            return global;
        }

        public void setGlobal(boolean global) {
            this.global = global;
        }

        public List<Integer> getArticlePermissions() {
            return articlePermissions;
        }

        public void setArticlePermissions(List<Integer> articlePermissions) {
            this.articlePermissions = articlePermissions;
        }

        public List<Integer> getChannelPermissions() {
            return channelPermissions;
        }

        public void setChannelPermissions(List<Integer> channelPermissions) {
            this.channelPermissions = channelPermissions;
        }

        public List<Integer> getOrgPermissions() {
            return orgPermissions;
        }

        public void setOrgPermissions(List<Integer> orgPermissions) {
            this.orgPermissions = orgPermissions;
        }
    }
}