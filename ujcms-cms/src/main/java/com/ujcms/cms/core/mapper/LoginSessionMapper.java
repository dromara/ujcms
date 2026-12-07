package com.ujcms.cms.core.mapper;

import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.common.query.QueryInfo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 登录会话 Mapper。
 * <p>
 * 不设二级缓存：一个节点结束的会话，别的节点在下一个请求就要看到。会话的状态只由下面这些带条件的语句修改，
 * 不用通用的 {@code update}：两个请求同时到达时，后写的一方不能把先写的一方的结果盖掉。
 *
 * @author PONY
 */
@Mapper
@Repository
public interface LoginSessionMapper {
    /**
     * 插入数据
     *
     * @param bean 实体对象
     * @return 插入条数
     */
    int insert(LoginSession bean);

    /**
     * 更新数据
     *
     * @param bean 实体对象
     * @return 更新条数
     */
    int update(LoginSession bean);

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
    LoginSession select(Long id);

    /**
     * 根据查询条件获取列表
     *
     * @param queryInfo 查询条件
     * @param now       当前时间。不为空时只取仍然有效的会话（未结束、未到期、未闲置超时）
     * @param orgId     组织ID。不为空时只取这个组织及其下级组织的用户的会话（没有全局数据权限的操作员）
     * @return 数据列表
     */
    List<LoginSession> selectAll(@Nullable @Param("queryInfo") QueryInfo queryInfo,
                                 @Nullable @Param("now") OffsetDateTime now,
                                 @Nullable @Param("orgId") Long orgId);

    /**
     * 某个用户仍然有效的会话，按登录时间从早到晚
     *
     * @param userId 用户ID
     * @param type   会话类型。为空时不限
     * @param now    当前时间
     * @return 会话列表
     */
    List<LoginSession> selectLiveByUserId(@Param("userId") Long userId, @Nullable @Param("type") Short type,
                                          @Param("now") OffsetDateTime now);

    /**
     * 记一次访问：更新最后访问时间、闲置到期时间和最后访问 IP。已结束的会话不更新
     *
     * @return 更新条数
     */
    int touch(@Param("id") Long id, @Param("lastAccess") OffsetDateTime lastAccess,
              @Param("idleExpires") OffsetDateTime idleExpires, @Param("lastIp") String lastIp);

    /**
     * 刷新令牌换代：代次仍是 {@code generation} 时加一，并标记新一代尚未被使用。两个请求同时刷新时只有一个成功
     *
     * @return 更新条数。0 表示代次已经变了
     */
    int rotate(@Param("id") Long id, @Param("generation") int generation,
               @Param("lastAccess") OffsetDateTime lastAccess, @Param("idleExpires") OffsetDateTime idleExpires,
               @Param("lastIp") String lastIp);

    /**
     * 标记当前代次的令牌已被使用。之后上一代的刷新令牌再提交即视为被盗用
     *
     * @return 更新条数
     */
    int acknowledge(@Param("id") Long id, @Param("generation") int generation);

    /**
     * 更新最近一次验证口令的时间
     *
     * @return 更新条数
     */
    int updateAuthTime(@Param("id") Long id, @Param("authTime") OffsetDateTime authTime);

    /**
     * 结束一个会话。已结束的不再更新，保留最初的结束原因
     *
     * @return 更新条数
     */
    int end(@Param("id") Long id, @Param("ended") OffsetDateTime ended, @Param("endReason") short endReason);

    /**
     * 结束某个用户的会话
     *
     * @param userId   用户ID
     * @param exceptId 不结束的会话。为空时全部结束
     * @return 更新条数
     */
    int endByUserId(@Param("userId") Long userId, @Nullable @Param("exceptId") Long exceptId,
                    @Param("ended") OffsetDateTime ended, @Param("endReason") short endReason);

    /**
     * 保存前台登录码的摘要和到期时间。同一个会话只保留最近取的一个
     *
     * @return 更新条数
     */
    int updateHandoff(@Param("id") Long id, @Param("handoffHash") String handoffHash,
                      @Param("handoffExpires") OffsetDateTime handoffExpires);

    /**
     * 使用前台登录码：摘要相符、未过期、会话未结束时清除它。一个登录码只能成功一次
     *
     * @return 更新条数。1 表示登录码有效，且从此作废
     */
    int consumeHandoff(@Param("id") Long id, @Param("handoffHash") String handoffHash,
                       @Param("now") OffsetDateTime now);

    /**
     * 删除早已结束或早已到期的会话
     *
     * @param before 结束时间或到期时间早于这个时间的被删除
     * @return 删除条数
     */
    int deleteEndedBefore(@Param("before") OffsetDateTime before);

    /**
     * 根据用户ID删除数据
     *
     * @param userId 用户ID
     * @return 被删除的数据条数
     */
    int deleteByUserId(@Param("userId") Long userId);
}
