package com.ujcms.cms.core.mapper;

import com.ujcms.cms.core.domain.AttachmentRefer;
import com.ujcms.common.query.QueryInfo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 附件引用 Mapper
 *
 * @author PONY
 */
@Mapper
@Repository
public interface AttachmentReferMapper {
    /**
     * 插入数据
     *
     * @param bean 实体对象
     * @return 插入条数
     */
    int insert(AttachmentRefer bean);

    /**
     * 根据主键获取数据
     *
     * @param attachmentId 附件ID
     * @param referType    引用类型
     * @param referId      引用ID
     * @return 实体对象。没有找到数据，则返回 {@code null}
     */
    @Nullable
    AttachmentRefer select(@Param("attachmentId") Long attachmentId,
                           @Param("referType") String referType,
                           @Param("referId") Long referId);

    /**
     * 根据查询条件获取列表
     *
     * @param queryInfo 查询条件
     * @return 数据列表
     */
    List<AttachmentRefer> selectAll(@Nullable @Param("queryInfo") QueryInfo queryInfo);

    /**
     * 根据附件ID获取列表
     *
     * @param attachmentId 附件ID
     * @return 数据列表
     */
    List<AttachmentRefer> listByAttachmentId(Long attachmentId);

    /**
     * 根据引用类型和引用ID删除数据
     *
     * @param referType 引用类型
     * @param referId   引用ID
     * @return 删除条数
     */
    int deleteByReferTypeAndReferId(@Param("referType") String referType, @Param("referId") Long referId);

    /**
     * 根据引用类型和引用ID获取数据列表
     *
     * @param referType 引用类型
     * @param referId   引用ID
     * @return 数据列表
     */
    List<AttachmentRefer> listByReferTypeAndReferId(@Param("referType") String referType, @Param("referId") Long referId);

    /**
     * 根据站点ID删除数据
     *
     * @param siteId 站点ID
     * @return 被删除的数据条数
     */
    int deleteBySiteId(Long siteId);

    /**
     * 引用方已不存在的引用（孤立引用）所指的附件ID。{@code table} 为引用方的表名（由 {@code referType} 推出，调用方校验过写法）
     *
     * @param referType 引用类型
     * @param table     引用方的表名
     * @return 附件ID列表
     */
    List<Long> listOrphanAttachmentIds(@Param("referType") String referType, @Param("table") String table);

    /**
     * 删除引用方已不存在的引用
     *
     * @param referType 引用类型
     * @param table     引用方的表名
     * @return 删除条数
     */
    int deleteOrphans(@Param("referType") String referType, @Param("table") String table);

    /**
     * 已有的全部引用类型
     *
     * @return 引用类型列表
     */
    List<String> listReferTypes();
}