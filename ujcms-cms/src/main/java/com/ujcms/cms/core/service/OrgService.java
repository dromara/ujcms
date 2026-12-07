package com.ujcms.cms.core.service;

import com.github.pagehelper.page.PageMethod;
import com.ujcms.cms.core.domain.*;
import com.ujcms.cms.core.domain.generated.GeneratedOrg;
import com.ujcms.cms.core.listener.OrgDeleteListener;
import com.ujcms.cms.core.mapper.*;
import com.ujcms.cms.core.service.args.OrgArgs;
import com.ujcms.common.db.identifier.SnowflakeSequence;
import com.ujcms.common.db.tree.TreeMoveType;
import com.ujcms.common.db.tree.TreeService;
import com.ujcms.common.db.tree.TreeSortEntity;
import com.ujcms.common.query.QueryInfo;
import com.ujcms.common.query.QueryParser;
import com.ujcms.common.web.exception.Http403Exception;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * 组织 Service
 *
 * @author PONY
 */
@Service
public class OrgService {
    private final OrgMapper mapper;
    private final OrgTreeMapper treeMapper;
    private final OrgArticleMapper orgArticleMapper;
    private final OrgChannelMapper orgChannelMapper;
    private final OrgPermMapper orgPermMapper;
    private final UserOrgMapper userOrgMapper;
    private final RoleOrgMapper roleOrgMapper;
    private final SnowflakeSequence snowflakeSequence;
    private final TreeService<Org> treeService;

    public OrgService(OrgMapper mapper, OrgTreeMapper treeMapper, OrgArticleMapper orgArticleMapper,
                      OrgChannelMapper orgChannelMapper, OrgPermMapper orgPermMapper, UserOrgMapper userOrgMapper,
                      RoleOrgMapper roleOrgMapper, SnowflakeSequence snowflakeSequence) {
        this.mapper = mapper;
        this.treeMapper = treeMapper;
        this.orgArticleMapper = orgArticleMapper;
        this.orgChannelMapper = orgChannelMapper;
        this.orgPermMapper = orgPermMapper;
        this.userOrgMapper = userOrgMapper;
        this.roleOrgMapper = roleOrgMapper;
        this.snowflakeSequence = snowflakeSequence;
        this.treeService = new TreeService<>(mapper, treeMapper);
    }

    @Transactional(rollbackFor = Exception.class)
    public void insert(Org bean) {
        bean.setId(snowflakeSequence.nextId());
        treeService.insert(bean);
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(Org bean) {
        mapper.update(bean);
    }

    @Transactional(rollbackFor = Exception.class)
    public void move(Org from, Org to, TreeMoveType type) {
        treeService.move(from, to, type);
    }

    @Transactional(rollbackFor = Exception.class)
    public void updatePermission(
            Long id, Long siteId, Collection<Long> articlePermissions, Collection<Long> channelPermissions,
            @Nullable Long ancestorOrgId, Collection<Long> orgPermissions) {
        orgArticleMapper.deleteByOrgId(id, siteId);
        orgChannelMapper.deleteByOrgId(id, siteId);
        orgPermMapper.deleteByOrgIdAndAncestorOrgId(id, ancestorOrgId, Org.MEMBER_ORG_ID);
        articlePermissions.forEach(channelId ->
                orgArticleMapper.insert(new OrgArticle(id, channelId, siteId)));
        channelPermissions.forEach(channelId ->
                orgChannelMapper.insert(new OrgChannel(id, channelId, siteId)));
        orgPermissions.forEach(perOrgId -> {
            if (orgPermMapper.select(id, perOrgId) == null) {
                orgPermMapper.insert(new OrgPerm(id, perOrgId));
            }
        });
    }

    public List<Org> listForTidy() {
        return mapper.listForTidy();
    }

    public List<TreeSortEntity> toTree(List<Org> list) {
        return treeService.toTree(list);
    }

    @Transactional(rollbackFor = Exception.class)
    public void tidyTreeOrderAndDepth(List<TreeSortEntity> tree, int size) {
        treeService.tidyTreeOrderAndDepth(tree, size);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteRelation() {
        treeMapper.deleteAll();
    }

    @Transactional(rollbackFor = Exception.class)
    public void tidyTreeRelation(List<TreeSortEntity> tree, int size) {
        treeService.tidyTreeRelation(tree, size);
    }

    /**
     * 删除组织及其下级组织，下级先删。整棵子树在一个事务里：任何一个组织被引用（用户、站点、文章、表单）删不掉时，
     * 整棵子树都不删除，不会留下删了一半的子树
     *
     * @return 删除的组织数
     */
    @Transactional(rollbackFor = Exception.class)
    public int deleteTree(Org bean) {
        int deleted = 0;
        for (Org child : listChildren(bean.getId())) {
            deleted += deleteTree(child);
        }
        return deleted + delete(bean);
    }

    @Transactional(rollbackFor = Exception.class)
    public int delete(Org bean) {
        deleteListeners.forEach(it -> it.preOrgDelete(bean.getId()));
        orgArticleMapper.deleteByOrgId(bean.getId(), null);
        orgChannelMapper.deleteByOrgId(bean.getId(), null);
        orgPermMapper.deleteByOrgId(bean.getId());
        userOrgMapper.deleteByOrgId(bean.getId());
        roleOrgMapper.deleteByOrgId(bean.getId());
        return treeService.delete(bean.getId(), bean.getOrder());
    }

    @Nullable
    public Org select(Long id) {
        return mapper.select(id);
    }

    public List<Org> selectList(OrgArgs args) {
        QueryInfo queryInfo = QueryParser.parse(args.getQueryMap(), GeneratedOrg.TABLE_NAME, "order,id");
        return mapper.selectAll(queryInfo, args.getAncestorId(), args.isQueryHasChildren());
    }

    public List<Org> selectList(OrgArgs args, int offset, int limit) {
        return PageMethod.offsetPage(offset, limit, false).doSelectPage(() -> selectList(args));
    }

    public List<Org> listChildren(Long parentId) {
        return mapper.listChildren(parentId);
    }

    public List<Long> listByAncestorId(Long ancestorId) {
        return treeMapper.listByAncestorId(ancestorId);
    }

    public List<Long> listArticlePermissions(Long orgId, @Nullable Long siteId) {
        return orgArticleMapper.listChannelByOrgId(orgId, siteId);
    }

    public List<Long> listChannelPermissions(Long orgId, @Nullable Long siteId) {
        return orgChannelMapper.listChannelByOrgId(orgId, siteId);
    }

    /**
     * 组织获授权的组织
     *
     * @param orgId         组织ID
     * @param ancestorOrgId 只取该组织子树内的（另加前台组织）。为 {@code null} 时取全部
     */
    public List<Long> listOrgPermissions(Long orgId, @Nullable Long ancestorOrgId) {
        return orgPermMapper.listPermOrgByOrgId(orgId, ancestorOrgId, Org.MEMBER_ORG_ID);
    }

    public List<Long> listPermissions(Collection<Long> roleIds, Collection<Long> orgIds) {
        return mapper.listPermissions(roleIds, orgIds);
    }

    public boolean existsByArticleOrgId(Long channelId, Collection<Long> orgIds) {
        return mapper.existsByArticleOrgId(channelId, orgIds) > 0;
    }

    /**
     * 用户能否进入站点：站点组织与用户的所属组织或任一扩展组织存在上下级关系（或就是其中之一）。
     * 与站点切换列表同一规则（{@code SiteService.listByUserIdAndOrgId}），扩展组织也算。
     * <p>
     * 直接取 {@code count(*)}，不经 PageHelper 的 {@code doCount}：PageHelper 把含聚合函数的查询包成
     * {@code select count(0) from (select count(*) ...)}，数的是那一行汇总，结果恒为 1——以前的判断因此从不拒绝，
     * 改请求头就能进入任何站点
     *
     * @param user      用户
     * @param siteOrgId 站点组织ID
     * @return 能进入返回 {@code true}
     */
    public boolean canEnterSite(User user, Long siteOrgId) {
        return treeMapper.countByUser(user.getId(), user.getOrgId(), siteOrgId) > 0;
    }

    /**
     * 是否后代（含本级）。只看向下一个方向：以前用的是不分上下的关系查询，上级组织也算作“后代”；
     * 又经 PageHelper 的 {@code doCount} 计数，结果恒为 1（见 {@link #canEnterSite}），实际从不拒绝
     *
     * @param ancestorId   祖先ID
     * @param descendantId 后代ID
     * @return 是否后代
     */
    public boolean isDescendant(Long ancestorId, Long descendantId) {
        return treeMapper.countByAncestorId(ancestorId, descendantId) > 0;
    }

    /**
     * 要求组织在操作者的组织范围之内：有全局数据权限的不限，否则须是操作者所属组织或其下级组织。
     * 把站点交给某个组织、给用户加上某个组织，都先问这里——组织决定了谁能进入站点、谁的数据看得到，
     * 不能由调用方随意填一个范围之外的
     *
     * @throws Http403Exception 组织不在范围之内
     */
    public void requireWithinOperatorRange(User operator, Long orgId) {
        if (!operator.hasGlobalPermission() && !isDescendant(operator.getOrgId(), orgId)) {
            throw new Http403Exception("Org data forbidden. ID: " + orgId);
        }
    }

    private List<OrgDeleteListener> deleteListeners = Collections.emptyList();

    @Lazy
    @Autowired(required = false)
    public void setDeleteListeners(List<OrgDeleteListener> deleteListeners) {
        this.deleteListeners = deleteListeners;
    }
}