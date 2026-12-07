package com.ujcms.cms.core.mapper;

import com.ujcms.cms.core.domain.Org;
import com.ujcms.cms.core.domain.User;
import com.ujcms.common.query.QueryInfo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 用户 Mapper
 *
 * @author PONY
 */
@Mapper
@Repository
public interface UserMapper {
    /**
     * 插入数据
     *
     * @param bean 实体对象
     * @return 插入条数
     */
    int insert(User bean);

    /**
     * 更新数据
     *
     * @param bean 实体对象
     * @return 更新条数
     */
    int update(User bean);

    /**
     * 删除数据
     *
     * @param id 主键ID
     * @return 删除条数
     */
    int delete(Long id);

    /**
     * 根据主键获取引用对象（不包括关联对象属性）
     *
     * @param id 主键ID
     * @return 实体对象。没有找到数据，则返回 {@code null}
     */
    @Nullable
    Org selectRefer(Long id);

    /**
     * 根据主键获取数据
     *
     * @param id 主键ID
     * @return 实体对象。没有找到数据，则返回 {@code null}
     */
    @Nullable
    User select(Long id);

    /**
     * 根据用户名获取用户
     *
     * @param username 用户名
     * @return 用户对象
     */
    @Nullable
    User selectByUsername(String username);

    /**
     * 根据邮箱盲索引获取用户。索引由 {@code UserService.selectByEmail} 对规范化邮箱计算后传入：同一个邮箱在当前密钥和
     * 各旧密钥下各有一个索引，命中任意一个即是这个邮箱的用户。
     *
     * @param emailIndexes 邮箱盲索引（HMAC-SM3），不能为空列表
     * @return 用户对象。没有找到数据，则返回 {@code null}
     * @see com.ujcms.cms.core.security.PiiBlindIndex#emailIndexes(String)
     */
    @Nullable
    User selectByEmail(@Param("emailIndexes") List<String> emailIndexes);

    /**
     * 根据手机号盲索引获取用户。索引由 {@code UserService.selectByMobile} 对规范化手机号计算后传入，含各旧密钥下的索引。
     *
     * @param mobileIndexes 手机号盲索引（HMAC-SM3），不能为空列表
     * @return 用户对象。没有找到数据，则返回 {@code null}
     * @see com.ujcms.cms.core.security.PiiBlindIndex#mobileIndexes(String)
     */
    @Nullable
    User selectByMobile(@Param("mobileIndexes") List<String> mobileIndexes);

    /**
     * 是否存在使用该邮箱盲索引的其它用户（排除自身）。盲索引回填、重新加密时用于在写入前发现冲突并明确报错。
     *
     * @param emailIndexes 邮箱在各密钥下的盲索引，不能为空列表
     * @param excludeId    需排除的用户ID（通常为正在处理的用户自身）
     * @return 存在返回大于 0
     */
    int existsByEmailIndex(@Param("emailIndexes") List<String> emailIndexes, @Param("excludeId") Long excludeId);

    /**
     * 是否存在使用该手机号盲索引的其它用户（排除自身）。
     *
     * @param mobileIndexes 手机号在各密钥下的盲索引，不能为空列表
     * @param excludeId     需排除的用户ID
     * @return 存在返回大于 0
     */
    int existsByMobileIndex(@Param("mobileIndexes") List<String> mobileIndexes, @Param("excludeId") Long excludeId);

    /**
     * 盲索引回填：按 ID 升序、键集分页（{@code id_ > lastId}）取出仍需计算索引的用户
     * （手机号 / 邮箱非空但对应索引列为 {@code NULL}）。返回对象的手机号 / 邮箱已由 TypeHandler 解密为明文。
     * 行数限制由调用方用 PageHelper 施加（跨库方言安全），本方法不在 SQL 中写 LIMIT。
     *
     * @param lastId 上一批已处理的最大用户ID（首批传 0）
     * @return 待回填用户列表（仅含 id / 手机号 / 邮箱 / 两个索引列）
     */
    List<User> listForPiiBackfill(@Param("lastId") long lastId);

    /**
     * 重新加密：按 ID 升序、键集分页（{@code id_ > lastId}）取出有手机号或邮箱的用户，不论有没有索引。
     * 返回对象的手机号 / 邮箱已由 TypeHandler 解密为明文（当前密钥解不开的用旧密钥）。行数限制由调用方用 PageHelper 施加。
     *
     * @param lastId 上一批已处理的最大用户ID（首批传 0）
     * @return 待重新加密的用户列表（仅含 id / 手机号 / 邮箱 / 两个索引列）
     */
    List<User> listForPiiReencrypt(@Param("lastId") long lastId);

    /**
     * 盲索引回填、重新加密：重写单个用户的手机号 / 邮箱密文（顺带把历史明文转为密文）并写入对应盲索引列。
     *
     * @param id          用户ID
     * @param mobile      手机号明文（写入时由 TypeHandler 加密）；可为 {@code null}
     * @param mobileIndex 手机号盲索引；值为空时为 {@code null}
     * @param email       邮箱明文（写入时由 TypeHandler 加密）；可为 {@code null}
     * @param emailIndex  邮箱盲索引；值为空时为 {@code null}
     * @return 更新条数
     */
    int updatePiiIndex(@Param("id") Long id,
                       @Param("mobile") @Nullable String mobile, @Param("mobileIndex") @Nullable String mobileIndex,
                       @Param("email") @Nullable String email, @Param("emailIndex") @Nullable String emailIndex);

    /**
     * 登录代次加一：这个用户此前建立的前台网站会话随即失效
     *
     * @param id 用户ID
     * @return 更新条数
     */
    int increaseTokenVersion(@Param("id") Long id);

    /**
     * 把口令的存储值换成同一个口令按新参数算出的值。只在库里的值还是 {@code expected} 时才换
     *
     * @param id       用户ID
     * @param expected 读出用户时的存储值
     * @param password 新的存储值
     * @return 更新条数。口令在读出之后被别处改掉时为 0
     */
    int updateEncodedPassword(@Param("id") Long id, @Param("expected") String expected,
                              @Param("password") String password);

    /**
     * 根据提供商和openid获取用户
     *
     * @param provider 提供商
     * @param openid   openid
     * @return 用户对象
     */
    @Nullable
    User selectByOpenid(@Param("provider") String provider, @Param("openid") String openid);

    /**
     * 根据查询条件获取列表
     *
     * @param queryInfo 查询条件
     * @param orgId     组织ID
     * @return 数据列表
     */
    List<User> selectAll(@Nullable @Param("queryInfo") QueryInfo queryInfo, @Nullable @Param("orgId") Long orgId);

    /**
     * 统计用户数量
     *
     * @param created 创建日期
     * @return 用户数量
     */
    int countByCreated(@Param("created") @Nullable OffsetDateTime created);

    /**
     * 统计未登记手机号码的后台用户数量。后台用户指拥有任一角色的正常状态用户，以及超级管理员（id=1）
     *
     * @param includeRoot 是否计入超级管理员。开启三权分立时超级管理员被强制停用，不计入
     * @return 用户数量
     */
    long countBackendUsersWithoutMobile(@Param("includeRoot") boolean includeRoot);

    /**
     * 根据组织ID统计用户数量
     *
     * @param orgId 组织ID
     * @return 用户数量
     */
    int existsByOrgId(Long orgId);

    /**
     * 根据用户组ID统计用户数量
     *
     * @param groupId 用户组ID
     * @return 用户数量
     */
    int existsByGroupId(Long groupId);

    /**
     * 根据角色ID和组织ID统计数量
     *
     * @param roleId   角色ID
     * @param notOrgId 非本组织ID
     * @return 数据条数
     */
    int existsByRoleId(@Param("roleId") Long roleId, @Param("notOrgId") Long notOrgId);
}