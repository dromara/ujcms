package com.ujcms.cms.core.mapper;

import com.ujcms.common.db.tree.TreeRelationMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

/**
 * 栏目属性结构 Mapper
 *
 * @author PONY
 */
@Mapper
@Repository
public interface ChannelTreeMapper extends TreeRelationMapper {
    /**
     * 这些栏目及其全部下级栏目的ID（去重，按ID升序）
     *
     * @param ancestorIds 栏目ID，不可为空
     */
    List<Long> listDescendantIds(@Param("ancestorIds") Collection<Long> ancestorIds);
}
