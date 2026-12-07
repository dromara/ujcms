package com.ujcms.cms.core.mapper;

import com.ujcms.common.db.tree.TreeRelationMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 组织树形结构 Mapper
 *
 * @author PONY
 */
@Mapper
@Repository
public interface OrgTreeMapper extends TreeRelationMapper {
    /**
     * 站点组织与用户的组织（所属组织及扩展组织）之间是否存在上下级关系。与站点切换列表
     * （SiteMapper.listByUserIdAndOrgId）同一规则：列得出的站点就进得去
     *
     * @param userId    用户ID（扩展组织）
     * @param orgId     用户所属组织ID
     * @param siteOrgId 站点组织ID
     * @return 匹配数量。匹配数量大于0，代表存在上下级关系
     */
    int countByUser(@Param("userId") Long userId, @Param("orgId") Long orgId, @Param("siteOrgId") Long siteOrgId);

    /**
     * 查询是否存在上下级关系
     *
     * @param ancestorId   祖先ID
     * @param descendantId 后代ID
     * @return 上下级关系数量
     */
    int countByAncestorId(@Param("ancestorId") Long ancestorId, @Param("descendantId") Long descendantId);

    /**
     * 获取后代ID
     *
     * @param ancestorId 祖先ID
     * @return 后代ID列表
     */
    List<Long> listByAncestorId(@Param("ancestorId") Long ancestorId);
}