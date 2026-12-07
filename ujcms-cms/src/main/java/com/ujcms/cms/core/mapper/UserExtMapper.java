package com.ujcms.cms.core.mapper;

import com.ujcms.cms.core.domain.UserExt;
import com.ujcms.common.query.QueryInfo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 用户扩展数据 Mapper
 *
 * @author PONY
 */
@Mapper
@Repository
public interface UserExtMapper {
    /**
     * 插入数据
     *
     * @param bean 实体对象
     * @return 插入条数
     */
    int insert(UserExt bean);

    /**
     * 更新数据。不含登录和失败计数的五列（最后登录时间、IP、登录次数、失败时间、失败次数）：它们只由
     * {@link #reserveAttempt}、{@link #releaseAttempt}、{@link #updateLoginSuccess}、{@link #resetErrors} 在库里修改
     *
     * @param bean 实体对象
     * @return 更新条数
     */
    int update(UserExt bean);

    /**
     * 占用一次口令尝试：失败次数加一。{@code maxAttempts} 大于 0 而账号处于锁定期（失败次数已满、且上一次失败还在锁定时长之内）时不更新
     *
     * @param id          用户ID
     * @param maxAttempts 允许的失败次数。0 为不锁定：总是加一
     * @param windowStart 锁定时长的起点（现在减去锁定时长）：上一次失败早于它的，失败次数从一重新计
     * @param now         现在
     * @return 1：占用成功；0：账号处于锁定期（或用户不存在）
     */
    int reserveAttempt(@Param("id") Long id, @Param("maxAttempts") int maxAttempts,
                       @Param("windowStart") OffsetDateTime windowStart, @Param("now") OffsetDateTime now);

    /**
     * 把 {@link #reserveAttempt} 占用的一次还回去（口令核对通过）
     *
     * @param id 用户ID
     * @return 更新条数
     */
    int releaseAttempt(@Param("id") Long id);

    /**
     * 登录成功：登录次数加一，记下时间和 IP，失败次数清零
     *
     * @param id        用户ID
     * @param loginDate 登录时间
     * @param loginIp   登录 IP
     * @return 更新条数
     */
    int updateLoginSuccess(@Param("id") Long id, @Param("loginDate") OffsetDateTime loginDate,
                           @Param("loginIp") String loginIp);

    /**
     * 失败次数清零
     *
     * @param id 用户ID
     * @return 更新条数
     */
    int resetErrors(@Param("id") Long id);

    /**
     * 只更新控制台偏好列（docs/spec/console-shell）
     *
     * @param id          用户ID
     * @param preferences 偏好 JSON；可为 {@code null}
     * @return 更新条数
     */
    int updatePreferences(@Param("id") Long id, @Param("preferences") @Nullable String preferences);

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
    UserExt select(Long id);

    /**
     * 根据查询条件获取列表
     *
     * @param queryInfo 查询条件
     * @return 数据列表
     */
    List<UserExt> selectAll(@Nullable @Param("queryInfo") QueryInfo queryInfo);
}