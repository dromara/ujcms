package com.ujcms.cms.ext.mapper;

import com.ujcms.cms.ext.domain.MessageBoard;
import com.ujcms.common.query.QueryInfo;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * @author PONY
 */
@Mapper
@Repository
public interface MessageBoardMapper {
    /**
     * 插入数据
     *
     * @param bean 实体对象
     * @return 插入条数
     */
    int insert(MessageBoard bean);

    /**
     * 更新数据
     *
     * @param bean 实体对象
     * @return 更新条数
     */
    int update(MessageBoard bean);

    /**
     * 删除数据
     *
     * @param id 主键ID
     * @return 删除条数
     */
    int delete(Long id);

    /**
     * 根据站点ID删除数据（站点删除级联）
     *
     * @param siteId 站点ID
     * @return 删除条数
     */
    int deleteBySiteId(Long siteId);

    /**
     * 根据 类型ID 查询数据是否存在
     *
     * @param typeId 类型ID
     * @return 数据是否存在。0: 不存在, 1: 存在。
     */
    int existsByTypeId(Long typeId);

    /**
     * 用户是否提交过或答复过留言
     *
     * @param userId 用户ID
     * @return 数据是否存在。0: 不存在, 1: 存在。
     */
    int existsByUserId(Long userId);

    /**
     * 根据主键获取数据
     *
     * @param id 主键ID
     * @return 实体对象。没有找到数据，则返回 {@code null}
     */
    @Nullable
    MessageBoard select(Long id);

    /**
     * 重新加密：按 ID 升序、键集分页（{@code id_ > lastId}）取出填了联系人、电话、邮箱或地址的留言。
     * 返回对象的这四项已由 TypeHandler 解密为明文。行数限制由调用方用 PageHelper 施加。
     *
     * @param lastId 上一批已处理的最大留言ID（首批传 0）
     * @return 待重新加密的留言（仅含 id 与四个加密列）
     */
    List<MessageBoard> listForReencrypt(@Param("lastId") long lastId);

    /**
     * 重新加密：只写留言的四个加密列（写入时由 TypeHandler 用当前密钥加密）
     *
     * @param bean 留言，取其 id 与四个加密列
     * @return 更新条数
     */
    int updateEncrypted(MessageBoard bean);

    /**
     * 根据查询条件获取列表
     *
     * @param queryInfo 查询条件
     * @return 数据列表
     */
    List<MessageBoard> selectAll(@Nullable @Param("queryInfo") QueryInfo queryInfo);
}