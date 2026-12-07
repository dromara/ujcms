package com.ujcms.cms.core.service;

import com.ujcms.cms.core.domain.Org;
import com.ujcms.cms.core.domain.Role;
import com.ujcms.cms.core.domain.RoleArticle;
import com.ujcms.cms.core.domain.RoleChannel;
import com.ujcms.cms.core.domain.RoleOrg;
import com.ujcms.cms.core.domain.generated.GeneratedRole;
import com.ujcms.cms.core.listener.SiteDeleteListener;
import com.ujcms.cms.core.mapper.*;
import com.ujcms.cms.core.service.args.RoleArgs;
import com.ujcms.common.db.identifier.SnowflakeSequence;
import com.ujcms.common.query.QueryInfo;
import com.ujcms.common.query.QueryParser;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * 角色 Service
 *
 * @author PONY
 */
@Service
public class RoleService implements SiteDeleteListener {
    private final RoleChannelMapper roleChannelMapper;
    private final RoleArticleMapper roleArticleMapper;
    private final RoleOrgMapper roleOrgMapper;
    private final UserRoleMapper userRoleMapper;
    private final RoleMapper mapper;
    private final SnowflakeSequence snowflakeSequence;

    public RoleService(RoleChannelMapper roleChannelMapper, RoleArticleMapper roleArticleMapper,
                       RoleOrgMapper roleOrgMapper, UserRoleMapper userRoleMapper,
                       RoleMapper mapper, SnowflakeSequence snowflakeSequence) {
        this.roleChannelMapper = roleChannelMapper;
        this.roleArticleMapper = roleArticleMapper;
        this.roleOrgMapper = roleOrgMapper;
        this.userRoleMapper = userRoleMapper;
        this.mapper = mapper;
        this.snowflakeSequence = snowflakeSequence;
    }

    @Transactional(rollbackFor = Exception.class)
    public void insert(Role bean, Long siteId) {
        bean.setId(snowflakeSequence.nextId());
        // 全局共享数据的站点ID设置为null
        bean.setSiteId(bean.isGlobal() ? null : siteId);
        mapper.insert(bean);
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(Role bean, Long siteId) {
        // 全局共享数据的站点ID设置为null
        bean.setSiteId(bean.isGlobal() ? null : siteId);
        mapper.update(bean);
    }

    /**
     * 更新角色及其权限。文章、栏目权限按站点存取；组织权限与站点无关（数据权限的判定不分站点），
     * 只替换本站点组织子树内的部分（另加前台组织），即本站点组织树里看得到的那些，其它站点组织之下的勾选保留
     *
     * @param ancestorOrgId 本站点的组织ID
     */
    @Transactional(rollbackFor = Exception.class)
    public void update(Role bean, Collection<Long> articlePermissions, Collection<Long> channelPermissions,
                       Collection<Long> orgPermissions, Long siteId, Long ancestorOrgId) {
        // 全局共享数据的站点ID设置为null
        bean.setSiteId(bean.isGlobal() ? null : siteId);
        mapper.update(bean);
        roleArticleMapper.deleteByRoleId(bean.getId(), siteId);
        roleChannelMapper.deleteByRoleId(bean.getId(), siteId);
        roleOrgMapper.deleteByRoleIdAndAncestorOrgId(bean.getId(), ancestorOrgId, Org.MEMBER_ORG_ID);
        articlePermissions.forEach(channelId ->
                roleArticleMapper.insert(new RoleArticle(bean.getId(), channelId, siteId)));
        channelPermissions.forEach(channelId ->
                roleChannelMapper.insert(new RoleChannel(bean.getId(), channelId, siteId)));
        // 子树之外的勾选没有删除，再勾一次不能重复插入（主键是角色ID + 组织ID）
        new LinkedHashSet<>(orgPermissions).forEach(orgId -> {
            if (roleOrgMapper.select(bean.getId(), orgId) == null) {
                roleOrgMapper.insert(new RoleOrg(bean.getId(), orgId, siteId));
            }
        });
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateOrder(List<Role> list) {
        int order = 1;
        for (Role bean : list) {
            bean.setOrder(order);
            mapper.update(bean);
            order += 1;
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public int delete(Long id) {
        roleArticleMapper.deleteByRoleId(id, null);
        roleChannelMapper.deleteByRoleId(id, null);
        roleOrgMapper.deleteByRoleId(id);
        userRoleMapper.deleteByRoleId(id);
        return mapper.delete(id);
    }


    @Transactional(rollbackFor = Exception.class)
    public int delete(List<Long> ids) {
        return ids.stream().filter(Objects::nonNull).mapToInt(this::delete).sum();
    }

    @Nullable
    public Role select(Long id) {
        return mapper.select(id);
    }

    public List<Role> selectList(RoleArgs args) {
        QueryInfo queryInfo = QueryParser.parse(args.getQueryMap(), GeneratedRole.TABLE_NAME, "scope_desc,rank,order,id");
        return mapper.selectAll(queryInfo);
    }

    public List<Long> listArticlePermissions(Long roleId, @Nullable Long siteId) {
        return roleArticleMapper.listChannelByRoleId(roleId, siteId);
    }

    public List<Long> listChannelPermissions(Long roleId, @Nullable Long siteId) {
        return roleChannelMapper.listChannelByRoleId(roleId, siteId);
    }

    /**
     * 角色获授权的组织。与站点无关，按组织子树取
     *
     * @param ancestorOrgId 只取该组织子树内的（另加前台组织），即站点组织树里看得到的那些。为 {@code null} 时取全部
     */
    public List<Long> listOrgPermissions(Long roleId, @Nullable Long ancestorOrgId) {
        return roleOrgMapper.listOrgByRoleId(roleId, ancestorOrgId, Org.MEMBER_ORG_ID);
    }

    public List<Role> listNotAllArticlePermission(@Nullable Long siteId) {
        RoleArgs args = RoleArgs.of().allArticlePermission(false).scopeSiteId(siteId);
        return selectList(args);
    }

    public List<Role> listNotAllChannelPermission(@Nullable Long siteId) {
        RoleArgs args = RoleArgs.of().allChannelPermission(false).scopeSiteId(siteId);
        return selectList(args);
    }

    @Override
    public void preSiteDelete(Long siteId) {
        roleChannelMapper.deleteBySiteId(siteId);
        roleArticleMapper.deleteBySiteId(siteId);
        roleOrgMapper.deleteBySiteId(siteId);
        roleOrgMapper.moveOffSite(siteId);
        userRoleMapper.deleteBySiteId(siteId);
        mapper.deleteBySiteId(siteId);
    }

    @Override
    public int deleteListenerOrder() {
        return 150;
    }
}