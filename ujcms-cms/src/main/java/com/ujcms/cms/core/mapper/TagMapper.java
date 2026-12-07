package com.ujcms.cms.core.mapper;

import com.ujcms.cms.core.domain.Tag;
import com.ujcms.common.query.QueryInfo;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * Tag Mapper
 *
 * @author PONY
 */
@Mapper
@Repository
public interface TagMapper {
    /**
     * 插入数据
     *
     * @param bean 实体对象
     * @return 插入条数
     */
    int insert(Tag bean);

    /**
     * 更新数据
     *
     * @param bean 实体对象
     * @return 更新条数
     */
    int update(Tag bean);

    /**
     * 删除数据
     *
     * @param id 主键ID
     * @return 删除条数
     */
    int delete(Long id);

    /**
     * 根据主键获取数据
     *
     * @param id 主键ID
     * @return 实体对象。没有找到数据，则返回 {@code null}
     */
    @Nullable
    Tag select(Long id);

    /**
     * 根据查询条件获取列表
     *
     * @param queryInfo 查询条件
     * @return 数据列表
     */
    List<Tag> selectAll(@Nullable @Param("queryInfo") QueryInfo queryInfo);

    /**
     * 根据文章ID获取列表
     *
     * @param articleId 文章ID
     * @return 数据列表
     */
    List<Tag> listByArticleId(@Param("articleId") Long articleId);

    /**
     * 根据名称获取数据
     *
     * @param siteId 站点ID
     * @param name   名称
     * @return 同名的标签，按ID排序。正常只有一个；以前允许重名时留下的，取第一个，不至于因重名报错
     */
    List<Tag> selectByName(@Param("siteId") Long siteId, @Param("name") String name);

    /**
     * 根据文章ID减少Tag的引用数
     *
     * @param articleId 文章ID
     * @return 更新条数
     */
    int reduceReferByArticleId(Long articleId);

    /**
     * 根据站点ID删除TAG
     *
     * @param siteId 站点ID
     * @return 删除条数
     */
    int deleteBySiteId(Long siteId);

    /**
     * 将某用户创建的Tag改派给另一用户。用于删除会员时把其博文所创标签改派为匿名，避免 fk_tag_user 阻断删除
     *
     * @param fromUserId 原用户ID
     * @param toUserId   目标用户ID
     * @return 更新条数
     */
    int updateUser(@Param("fromUserId") Long fromUserId, @Param("toUserId") Long toUserId);
}