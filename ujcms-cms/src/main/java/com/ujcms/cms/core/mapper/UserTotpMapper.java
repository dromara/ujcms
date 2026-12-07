package com.ujcms.cms.core.mapper;

import com.ujcms.cms.core.domain.UserTotp;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 用户动态口令 Mapper。
 * <p>
 * 不设二级缓存：密钥不进缓存；“这个时间步用过没有”要以数据库为准，集群里另一个节点刚核对过的口令，这个节点不能再放行一次。
 * 状态只由下面带条件的语句修改，两个请求同时到达时只有一个成功。
 *
 * @author PONY
 */
@Mapper
@Repository
public interface UserTotpMapper {
    /**
     * 插入数据
     *
     * @param bean 实体对象
     * @return 插入条数
     */
    int insert(UserTotp bean);

    /**
     * 更新数据
     *
     * @param bean 实体对象
     * @return 更新条数
     */
    int update(UserTotp bean);

    /**
     * 删除数据
     *
     * @param id 用户ID
     * @return 删除条数
     */
    int delete(Long id);

    /**
     * 根据主键获取数据
     *
     * @param id 用户ID
     * @return 实体对象。没有找到数据，则返回 {@code null}
     */
    @Nullable
    UserTotp select(Long id);

    /**
     * 换一个还没有确认的密钥。已经登记完成的不动
     *
     * @param id      用户ID
     * @param secret  新的密钥
     * @param created 生成时间
     * @return 更新条数。0：没有这一行，或已经登记完成
     */
    int replacePending(@Param("id") Long id, @Param("secret") String secret, @Param("created") OffsetDateTime created);

    /**
     * 登记完成：只对还没有确认的那个密钥生效
     *
     * @param id        用户ID
     * @param created   确认的是哪一个密钥，用它的生成时间指明。核对口令的那一刻密钥被换过的，不能把新的密钥确认掉
     * @param step      确认时用掉的时间步
     * @param confirmed 确认时间
     * @return 更新条数。0：已经登记完成，或密钥已经换过
     */
    int confirm(@Param("id") Long id, @Param("created") OffsetDateTime created, @Param("step") long step,
                @Param("confirmed") OffsetDateTime confirmed);

    /**
     * 记下用掉的时间步：只在它比已经用到的新时才更新
     *
     * @param id   用户ID
     * @param step 时间步
     * @return 更新条数。0：这个时间步（或更新的）已经用过
     */
    int advanceStep(@Param("id") Long id, @Param("step") long step);

    /**
     * 这些用户里已经登记完成的
     *
     * @param ids 用户ID列表
     * @return 已登记的用户ID
     */
    List<Long> listEnrolledIds(@Param("ids") List<Long> ids);

    /**
     * 更换数据密钥之后重新加密：取出 ID 大于 {@code lastId} 的行
     *
     * @param lastId 上一批的最大ID
     * @return 数据列表
     */
    List<UserTotp> listForReencrypt(@Param("lastId") long lastId);

    /**
     * 用当前的数据密钥重写密钥列
     *
     * @param bean 实体对象
     * @return 更新条数
     */
    int updateEncrypted(UserTotp bean);
}
