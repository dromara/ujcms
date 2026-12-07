package com.ujcms.cms.core.mapper;

import com.ujcms.cms.core.domain.RoleOrg;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 角色组织权限 Mapper
 *
 * @author PONY
 */
@Mapper
@Repository
public interface RoleOrgMapper {
    /**
     * 插入数据
     *
     * @param bean 实体对象
     * @return 插入条数
     */
    int insert(RoleOrg bean);

    /**
     * 更新数据
     *
     * @param bean 实体对象
     * @return 更新条数
     */
    int update(RoleOrg bean);


    /**
     * 根据主键获取数据
     *
     * @param roleId 角色ID
     * @param orgId  组织ID
     * @return 实体对象。没有找到数据，则返回 {@code null}
     */
    @Nullable
    RoleOrg select(@Param("roleId") Long roleId, @Param("orgId") Long orgId);

    /**
     * 根据 角色ID 查询组织ID列表。组织权限与站点无关，按组织子树取
     *
     * @param roleId        角色ID
     * @param ancestorOrgId 只取该组织及其下级组织，另加前台组织。为 {@code null} 时取全部
     * @param memberOrgId   前台组织ID
     * @return 组织ID列表
     */
    List<Long> listOrgByRoleId(@Param("roleId") Long roleId, @Nullable @Param("ancestorOrgId") Long ancestorOrgId,
                               @Param("memberOrgId") Long memberOrgId);
    /**
     * 根据 组织ID 删除数据
     *
     * @param orgId 组织ID
     * @return 删除条数
     */
    int deleteByOrgId(@Param("orgId") Long orgId);

    /**
     * 根据 角色ID 删除数据
     *
     * @param roleId 角色ID
     * @return 删除条数
     */
    int deleteByRoleId(@Param("roleId") Long roleId);

    /**
     * 删除角色在某组织子树内的组织权限（另加前台组织），子树之外的保留：各站点的组织树只显示本站点组织之下的部分
     *
     * @param roleId        角色ID
     * @param ancestorOrgId 组织子树的根。为 {@code null} 时删除全部
     * @param memberOrgId   前台组织ID
     * @return 删除条数
     */
    int deleteByRoleIdAndAncestorOrgId(@Param("roleId") Long roleId, @Nullable @Param("ancestorOrgId") Long ancestorOrgId,
                                       @Param("memberOrgId") Long memberOrgId);

    /**
     * 删除站点私有角色的组织权限（站点删除时）
     *
     * @param siteId 站点ID
     * @return 被删除的数据条数
     */
    int deleteBySiteId(Long siteId);

    /**
     * 站点删除时，把全局角色在该站点勾选的组织权限改记到另一个站点。组织权限与站点无关，{@code site_id_} 只记录勾选所在的站点
     *
     * @param siteId 被删除的站点ID
     * @return 更新条数
     */
    int moveOffSite(Long siteId);
}