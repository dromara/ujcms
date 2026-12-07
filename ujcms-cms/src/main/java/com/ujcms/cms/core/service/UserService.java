package com.ujcms.cms.core.service;

import com.github.pagehelper.Page;
import com.github.pagehelper.page.PageMethod;
import com.ujcms.cms.core.component.ContentStatEvictor;
import com.ujcms.cms.core.domain.*;
import com.ujcms.cms.core.domain.generated.GeneratedUser;
import com.ujcms.cms.core.listener.GroupDeleteListener;
import com.ujcms.cms.core.listener.OrgDeleteListener;
import com.ujcms.cms.core.listener.UserDeleteListener;
import com.ujcms.cms.core.mapper.*;
import com.ujcms.cms.core.service.args.UserArgs;
import com.ujcms.common.db.identifier.SnowflakeSequence;
import com.ujcms.common.query.QueryInfo;
import com.ujcms.common.query.QueryParser;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.LogicException;
import org.apache.commons.lang3.StringUtils;
import com.ujcms.cms.core.security.HtmlSanitizeService;
import com.ujcms.cms.core.security.PiiBlindIndex;
import com.ujcms.cms.core.support.StaticProps;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DataIntegrityViolationException;
import org.jspecify.annotations.Nullable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.rememberme.PersistentTokenRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.ujcms.cms.core.domain.User.ANONYMOUS_ID;

/**
 * 用户 Service
 *
 * @author PONY
 */
@Service
public class UserService implements OrgDeleteListener, GroupDeleteListener {
    private final PasswordEncoder passwordEncoder;
    private final AttachmentService attachmentService;
    private final ModelService modelService;
    private final HtmlSanitizeService sanitizeService;
    private final UserMapper mapper;
    private final UserExtMapper extMapper;
    private final UserOpenidMapper openidMapper;
    private final UserRoleMapper userRoleMapper;
    private final UserOrgMapper userOrgMapper;
    private final OrgMapper orgMapper;
    private final SnowflakeSequence snowflakeSequence;
    private final ContentStatEvictor contentStatEvictor;

    private LoginSessionService loginSessionService;
    private PersistentTokenRepository persistentTokenRepository;
    private ShortMessageService shortMessageService;

    /**
     * 登录会话 Service 和“记住我”的令牌库用 setter 注入：只有结束登录的那一处用到，不进构造器。
     * 延迟解析（与 {@link #setDeleteListeners} 相同）：登录会话 Service 本身是用户删除的监听器之一
     */
    @Lazy
    @Autowired
    public void setLoginSessionService(LoginSessionService loginSessionService) {
        this.loginSessionService = loginSessionService;
    }

    @Lazy
    @Autowired
    public void setPersistentTokenRepository(PersistentTokenRepository persistentTokenRepository) {
        this.persistentTokenRepository = persistentTokenRepository;
    }

    /**
     * 验证码发送记录 Service 只在注销账号时用到（把记录中的原号码、邮箱脱敏），同样用 setter 注入
     */
    @Lazy
    @Autowired
    public void setShortMessageService(ShortMessageService shortMessageService) {
        this.shortMessageService = shortMessageService;
    }

    public UserService(PasswordEncoder passwordEncoder, AttachmentService attachmentService,
                       ModelService modelService, HtmlSanitizeService sanitizeService,
                       UserMapper mapper, UserExtMapper extMapper, UserOpenidMapper openidMapper,
                       UserRoleMapper userRoleMapper, UserOrgMapper userOrgMapper,
                       OrgMapper orgMapper, SnowflakeSequence snowflakeSequence,
                       ContentStatEvictor contentStatEvictor) {
        this.passwordEncoder = passwordEncoder;
        this.attachmentService = attachmentService;
        this.modelService = modelService;
        this.sanitizeService = sanitizeService;
        this.mapper = mapper;
        this.extMapper = extMapper;
        this.openidMapper = openidMapper;
        this.userRoleMapper = userRoleMapper;
        this.userOrgMapper = userOrgMapper;
        this.orgMapper = orgMapper;
        this.snowflakeSequence = snowflakeSequence;
        this.contentStatEvictor = contentStatEvictor;
    }

    /**
     * 在加载 / 保存 User 前注入用户模型。{@link ModelService#selectUserModel()} 返回 ID=2
     * 的种子用户模型；如不存在则抛异常（说明数据库未初始化）。
     */
    private void attachUserModel(User bean) {
        if (bean.getUserModel() == null) {
            bean.setUserModel(modelService.selectUserModel());
        }
    }

    private void insertUserOrg(Long userId, List<Long> orgIds) {
        for (Long orgId : orgIds) {
            Org org = orgMapper.select(orgId);
            if (org == null || userOrgMapper.select(userId, orgId) != null) {
                continue;
            }
            userOrgMapper.insert(new UserOrg(userId, orgId, org.getOrder()));
        }
    }

    /**
     * 由手机号 / 邮箱计算并写入盲索引列。所有写库路径（insert / update / updatePassword）统一调用，
     * 保证索引始终与值同步；空值对应索引为 {@code null}（UNIQUE 下允许多行无值并存）。
     * 集中于此后，{@code selectByMobile / selectByEmail} 的众多调用方无需改动。
     *
     * @see PiiBlindIndex
     */
    private void applyPiiIndex(User bean) {
        bean.setMobileIndex(PiiBlindIndex.mobileIndex(bean.getMobile()));
        bean.setEmailIndex(PiiBlindIndex.emailIndex(bean.getEmail()));
    }

    /**
     * 查询键里指向手机号 / 邮箱列的那一段：操作符、可选的分组、列名、可选的类型
     */
    private static final Pattern PII_QUERY_KEY = Pattern.compile("^([A-Za-z]+)_((?:\\d+(?:-\\d+)?_)?)(mobile|email)(?:_[A-Za-z]+)?$");
    private static final Pattern PII_ORDER_BY = Pattern.compile("^(?:\\d+(?:-\\d+)?_)?(mobile|email)(?:_(?:asc|desc))?$");

    /**
     * 把列表查询里针对手机号 / 邮箱的条件改写到盲索引上（docs/spec/article-data-permission/plan.md §13.5）：两列整列加密、
     * 随机 IV，按密文筛选永远筛不到，按密文排序只是乱序。值按精确匹配（规范化后取盲索引）——加密列只能精确查找；
     * 操作符不论是什么都按精确处理。空值即“没有填”；按这两列排序一律拒绝。更换过 {@code ujcms.data-secret-key}、
     * 旧密钥还留在 {@code ujcms.data-secret-key-previous} 里时，同一个值有多个索引，条件改写成 {@code In}
     */
    public static void rewritePiiQuery(Map<String, Object> queryMap) {
        Map<String, Object> rewritten = new HashMap<>();
        for (Iterator<Map.Entry<String, Object>> it = queryMap.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Object> entry = it.next();
            String key = entry.getKey();
            if (QueryParser.ORDER_BY.equals(key) && entry.getValue() instanceof String orderBy) {
                for (String item : StringUtils.split(orderBy, ',')) {
                    if (PII_ORDER_BY.matcher(item.trim()).matches()) {
                        throw new Http400Exception("Query not allowed: " + item.trim());
                    }
                }
                continue;
            }
            Matcher matcher = PII_QUERY_KEY.matcher(key);
            if (!matcher.matches()) {
                continue;
            }
            it.remove();
            String group = matcher.group(2);
            String column = matcher.group(3);
            String value = Objects.toString(entry.getValue(), "");
            List<String> indexes = "mobile".equals(column)
                    ? PiiBlindIndex.mobileIndexes(value) : PiiBlindIndex.emailIndexes(value);
            if (indexes.isEmpty()) {
                rewritten.put("IsNull_" + group + column + "Index", "true");
            } else if (indexes.size() == 1) {
                rewritten.put("EQ_" + group + column + "Index", indexes.get(0));
            } else {
                // 索引是十六进制串，不含逗号，可以直接拼成 In 的值
                rewritten.put("In_" + group + column + "Index", String.join(",", indexes));
            }
        }
        queryMap.putAll(rewritten);
    }

    @Transactional(rollbackFor = Exception.class)
    public void insert(User bean, UserExt ext, List<Long> orgIds) {
        bean.setId(snowflakeSequence.nextId());
        ext.setId(bean.getId());
        attachUserModel(bean);
        bean.disassembleCustoms(bean.getUserModel(), sanitizeService);
        applyPiiIndex(bean);
        mapper.insert(bean);
        extMapper.insert(ext);
        insertUserOrg(bean.getId(), orgIds);
        attachmentService.insertRefer(GeneratedUser.TABLE_NAME, bean.getId(), bean.getAvatarList());
        contentStatEvictor.user();
    }

    /**
     * 新建用户并一并分配角色（批量录入 / 导入用户，docs/spec/user-management/plan.md D8）。角色的等级与三权分立由调用方核对
     */
    @Transactional(rollbackFor = Exception.class)
    public void insert(User bean, UserExt ext, List<Long> orgIds, List<Long> roleIds) {
        insert(bean, ext, orgIds);
        roleIds.stream().distinct().forEach(roleId -> userRoleMapper.insert(new UserRole(bean.getId(), roleId)));
    }

    @Transactional(rollbackFor = Exception.class)
    public void insertOpenid(UserOpenid bean) {
        openidMapper.insert(bean);
    }

    @Transactional(rollbackFor = Exception.class)
    public int deleteOpenid(Long userId, String provider) {
        return openidMapper.delete(userId, provider);
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(User bean, UserExt ext, @Nullable Long ancestorOrgId, List<Long> orgIds) {
        update(bean);
        update(ext);
        userOrgMapper.deleteByUserIdAndAncestorOrgId(bean.getId(), ancestorOrgId);
        insertUserOrg(bean.getId(), orgIds);
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(User bean, UserExt ext) {
        update(bean);
        update(ext);
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(User bean, List<Long> roleIds) {
        update(bean);
        userRoleMapper.deleteByUserId(bean.getId());
        roleIds.forEach(roleId -> userRoleMapper.insert(new UserRole(bean.getId(), roleId)));
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(User bean) {
        attachUserModel(bean);
        bean.disassembleCustoms(bean.getUserModel(), sanitizeService);
        applyPiiIndex(bean);
        attachmentService.updateRefer(GeneratedUser.TABLE_NAME, bean.getId(), bean.getAvatarList());
        mapper.update(bean);
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(UserExt ext) {
        extMapper.update(ext);
    }

    /**
     * 保存当前用户的控制台偏好（docs/spec/console-shell）。只写 preferences_ 一列，不经 {@link #update(UserExt)} 的全列 SET。
     */
    @Transactional(rollbackFor = Exception.class)
    public void updatePreferences(Long userId, UserExt.Preferences preferences) {
        UserExt carrier = new UserExt();
        carrier.setPreferences(preferences);
        extMapper.updatePreferences(userId, carrier.getPreferencesJson());
    }

    /**
     * 修改口令。用于用户自助改密 / 短信邮箱验证码自助重置——成功后清除“首次登录强制改密”标记。
     */
    @Transactional(rollbackFor = Exception.class)
    public void updatePassword(User user, UserExt userExt, String password) {
        updatePassword(user, userExt, password, false);
    }

    /**
     * 修改口令并设置“首次登录强制改密”标记。后台管理员重置他人口令时传 {@code mustChangeNext=true}，
     * 要求该用户下次登录先改密；用户自助改密 / 验证码自助重置传 {@code false} 清除该标记。
     */
    @Transactional(rollbackFor = Exception.class)
    public void updatePassword(User user, UserExt userExt, String password, boolean mustChangeNext) {
        // 没有本地口令的账号（空值或哨兵值 "0"）没有可记入历史的口令
        if (user.isHasPassword()) {
            user.addHistoryPassword(user.getPassword());
        }
        user.setPassword(passwordEncoder.encode(password));
        user.setPasswordModified(OffsetDateTime.now());
        user.setPwdMustChange(mustChangeNext);
        userExt.setErrorCount(0);
        applyPiiIndex(user);
        mapper.update(user);
        extMapper.update(userExt);
        // 失败次数不在通用的 update 里，单独清零：管理员给被锁定的人重置口令，就是替他解锁
        extMapper.resetErrors(user.getId());
        // 口令变了：这个账号在各处的登录一律结束，拿着旧凭据的人（包括偷到凭据的人）要用新口令重新登录
        endAllLogins(user);
    }

    /**
     * 结束这个用户在各处的全部登录（docs/spec/login-session/plan.md D6）：控制台会话和应用会话逐个结束；
     * 登录代次加一，此前建立的前台网站会话在下一个请求失效；“记住我”的令牌一并删除，不能再凭它自动登录。
     * 修改或重置口令时调用，也用于“结束全部登录”。
     * <p>
     * 登录代次只由 {@code UserMapper#increaseTokenVersion} 在库里加一，通用的 insert / update 不写它：
     * 在加一之前读出用户的请求，不能把旧值写回去。
     */
    @Transactional(rollbackFor = Exception.class)
    public void endAllLogins(User user) {
        endAllLogins(user, user.getUsername());
    }

    /**
     * 结束全部登录，“记住我”的令牌按指定的用户名删除。用于用户名正在改掉的账号（后台改名、注销）：令牌记在原用户名之下，
     * 原用户名随后可以被别人注册，留着令牌，新注册的人就会被原账号的浏览器自动登录
     *
     * @param username 这个账号此前登录用的用户名
     */
    @Transactional(rollbackFor = Exception.class)
    public void endAllLogins(User user, String username) {
        mapper.increaseTokenVersion(user.getId());
        user.setTokenVersion(user.getTokenVersion() + 1);
        loginSessionService.endAll(user.getId(), LoginSession.END_ALL);
        persistentTokenRepository.removeUserTokens(username);
    }

    /**
     * 修改账号状态。改成正常以外的状态（未激活、锁定、注销）时结束这个账号的全部登录：停用期间这些登录本来就不被承认，
     * 但登录会话还在有效期内，不结束的话，账号一恢复正常，停用之前的登录（包括别人手里的）又都活过来
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(User user, short status) {
        user.setStatus(status);
        update(user);
        if (status != User.STATUS_ENABLED) {
            endAllLogins(user);
        }
    }

    /**
     * 保存已算好的口令存储值，用于登录成功时按当前的算法和参数重存（{@code LoginService}、
     * {@code UserDetailsServiceImpl#updatePassword}）：迭代次数调高之后，每个账号下一次登录都会走到这里。
     * 口令本身没有变：不记入历史密码，不改密码修改时间和“须改密”标记，不结束登录。
     * <p>
     * 只写口令这一列，并且只在库里的值还是读出时的那个值时才写：整行回写会把读出之后别处改过的资料改回去，
     * 口令恰好在这一瞬间被改掉的，还会把旧口令写回去。
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateEncodedPassword(User user, String encodedPassword) {
        if (mapper.updateEncodedPassword(user.getId(), user.getPassword(), encodedPassword) == 1) {
            user.setPassword(encodedPassword);
        }
    }

    /**
     * 持有这个角色的用户ID
     */
    public List<Long> listIdByRoleId(Long roleId) {
        return userRoleMapper.listUserIdByRoleId(roleId);
    }

    // region 登录与口令尝试的计数
    // 这几列（最后登录时间、IP、登录次数、失败时间、失败次数）只由下面的方法在库里修改，一条语句完成“读、判断、写”。
    // 以前是把请求开始时读到的 UserExt 改一改再整行写回：同时到达的几个猜口令的请求读到的是同一个失败次数，各自加一后
    // 互相覆盖，次数只涨一；而且它们在任何一次失败记下之前都已经通过了“是否锁定”的检查——锁定次数拦不住并发的猜测。

    /**
     * 登录成功：登录次数加一，记下时间和 IP，失败次数清零
     */
    @Transactional(rollbackFor = Exception.class)
    public void loginSuccess(Long userId, String ip) {
        extMapper.updateLoginSuccess(userId, OffsetDateTime.now(), ip);
    }

    /**
     * 核对口令（或登录验证码）之前占用一次尝试：失败次数加一。核对通过后用 {@link #releaseAttempt} 还回去，
     * 不通过就留着，它就是这一次失败。开启了失败锁定（{@code maxAttempts} 大于 0）而账号处于锁定期时占用不到——
     * 同时到达的请求由数据库逐个处理，一个锁定时长之内放行的核对不超过 {@code maxAttempts} 次。
     * <p>
     * 不要在事务里调用：这一条要在核对开始之前提交，别的请求才看得到。
     *
     * @param maxAttempts 允许的失败次数。0 为不锁定：总是占用得到，等同于“记一次失败”
     * @param lockMinutes 锁定时长，分钟。上一次失败早于这么久的，失败次数从一重新计
     * @return 是否占用到。{@code false}：账号处于锁定期
     */
    public boolean reserveAttempt(Long userId, int maxAttempts, int lockMinutes) {
        OffsetDateTime now = OffsetDateTime.now();
        return extMapper.reserveAttempt(userId, Math.max(maxAttempts, 0), now.minusMinutes(lockMinutes), now) > 0;
    }

    /**
     * 把 {@link #reserveAttempt} 占用的一次还回去（核对通过）
     */
    public void releaseAttempt(Long userId) {
        extMapper.releaseAttempt(userId);
    }

    /**
     * 现在的失败次数，直接读库。提示“还可以尝试几次”时用：内存里的用户对象是这次失败之前读出的
     */
    public int errorCount(Long userId) {
        UserExt ext = extMapper.select(userId);
        return ext == null ? 0 : ext.getErrorCount();
    }
    // endregion

    /**
     * 会员自助注销：抹除个人信息并置为已注销（{@link User#cancel()}），删除第三方登录绑定，
     * 验证码发送记录中的原手机号、邮箱脱敏。
     * 这个账号在各处的登录一并结束（原用户名随后可以被别人注册，不能留下按原用户名找人的登录）。
     * 走 {@link #update(User)} 的整行写入：自定义字段随之清空，盲索引随空值置空，头像附件引用解除。
     * 不是 {@link #delete(Long)}：删除会级联清掉评论、收藏、私信，且作者有文章时被拒。
     */
    @Transactional(rollbackFor = Exception.class)
    public void cancel(User user) {
        // 先结束全部登录：“记住我”的令牌记在原用户名之下，要在用户名改掉之前删除
        endAllLogins(user);
        String mobile = user.getMobile();
        String email = user.getEmail();
        user.cancel();
        openidMapper.deleteByUserId(user.getId());
        update(user, user.getExt());
        // 验证码发送记录里的原手机号、邮箱脱敏：记录留作审计，不再含完整的联系方式
        shortMessageService.maskReceivers(mobile, email);
    }

    @Transactional(rollbackFor = Exception.class)
    public int delete(Long id) {
        // “记住我”的令牌记在用户名之下：用户删除后用户名可以被别人注册，留着令牌，原浏览器就会自动登录成新注册的账号
        User user = mapper.select(id);
        if (user != null) {
            persistentTokenRepository.removeUserTokens(user.getUsername());
        }
        deleteListeners.forEach(it -> it.preUserDelete(id));
        userRoleMapper.deleteByUserId(id);
        userOrgMapper.deleteByUserId(id);
        attachmentService.deleteRefer(GeneratedUser.TABLE_NAME, id);
        openidMapper.deleteByUserId(id);
        extMapper.delete(id);
        int count;
        try {
            count = mapper.delete(id);
        } catch (DataIntegrityViolationException e) {
            // 删除监听器没有处理到的外键（某个功能的数据仍记着这个用户）：给出可读的提示，而不是数据库错误
            throw new LogicException("error.user.deleteReferenced", referencingConstraint(e));
        }
        contentStatEvictor.user();
        return count;
    }

    private static final Pattern FOREIGN_KEY_NAME = Pattern.compile("\\b(fk_\\w+)", Pattern.CASE_INSENSITIVE);

    /**
     * 从外键错误里取出约束名（各数据库的错误文字都带着它），取不到时返回 "?"
     */
    static String referencingConstraint(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            Matcher matcher = FOREIGN_KEY_NAME.matcher(String.valueOf(t.getMessage()));
            if (matcher.find()) {
                return matcher.group(1).toLowerCase(Locale.ROOT);
            }
        }
        return "?";
    }

    @Transactional(rollbackFor = Exception.class)
    public int delete(List<Long> ids) {
        return ids.stream().filter(Objects::nonNull).mapToInt(this::delete).sum();
    }

    @Nullable
    public User select(Long id) {
        User user = mapper.select(id);
        if (user != null) {
            attachUserModel(user);
        }
        return user;
    }

    @Nullable
    public User selectByUsername(String username) {
        return mapper.selectByUsername(username);
    }

    @Nullable
    public User selectByEmail(String email) {
        // 邮箱以盲索引精确匹配：对查询值做与写入完全一致的规范化 + HMAC-SM3 后比对 email_index_。
        // 更换过数据密钥的，旧行的索引是用旧密钥算的，所以各密钥下的索引一起比对
        List<String> emailIndexes = PiiBlindIndex.emailIndexes(email);
        return emailIndexes.isEmpty() ? null : mapper.selectByEmail(emailIndexes);
    }

    @Nullable
    public User selectByMobile(String mobile) {
        List<String> mobileIndexes = PiiBlindIndex.mobileIndexes(mobile);
        return mobileIndexes.isEmpty() ? null : mapper.selectByMobile(mobileIndexes);
    }

    /**
     * 盲索引回填（单批，独立事务）。取出一批仍缺索引的用户（手机号 / 邮箱非空但索引列为 {@code NULL}），
     * 逐行计算并写回索引列，同时把历史明文转为 SM4-GCM 密文。
     * <ul>
     *   <li><strong>批量 / 可续跑</strong>：键集分页（{@code id_ > lastId}）+ PageHelper 限批；
     *       每批独立提交，中断后从已提交进度继续。控制器循环调用，直至返回 {@code processed == 0}。</li>
     *   <li><strong>幂等</strong>：已写入索引的行不再被选中；重复运行只处理残留行。</li>
     *   <li><strong>fail-loud</strong>：写入前检测盲索引冲突（同值不同用户）即抛异常中止，不静默丢数据；
     *       密文无法解密的行由 {@link com.ujcms.cms.core.security.Sm4StringTypeHandler} 在读取时抛异常中止。</li>
     * </ul>
     * 不在应用启动时自动运行——仅由后台维护端点显式触发。
     *
     * @param lastId    上一批已处理的最大用户ID（首批传 0）
     * @param batchSize 批大小
     * @return 本批处理结果（已处理条数 + 本批最大用户ID）
     */
    @Transactional(rollbackFor = Exception.class)
    public PiiBackfillResult backfillPiiBatch(long lastId, int batchSize) {
        List<User> batch = PageMethod.offsetPage(0, batchSize, false)
                .doSelectPage(() -> mapper.listForPiiBackfill(lastId));
        return rewritePii(batch, lastId);
    }

    /**
     * 更换 {@code ujcms.data-secret-key} 之后的重新加密（单批，独立事务）。取出一批有手机号或邮箱的用户，
     * 用当前密钥重写密文和盲索引；读取时当前密钥解不开的由 {@code ujcms.data-secret-key-previous} 里的旧密钥解开。
     * 与 {@link #backfillPiiBatch} 同样批量、可续跑、遇冲突或解不开的密文即中止；重复执行只是用当前密钥再写一遍。
     *
     * @param lastId    上一批已处理的最大用户ID（首批传 0）
     * @param batchSize 批大小
     * @return 本批处理结果（已处理条数 + 本批最大用户ID）
     */
    @Transactional(rollbackFor = Exception.class)
    public PiiBackfillResult reencryptPiiBatch(long lastId, int batchSize) {
        List<User> batch = PageMethod.offsetPage(0, batchSize, false)
                .doSelectPage(() -> mapper.listForPiiReencrypt(lastId));
        return rewritePii(batch, lastId);
    }

    /**
     * 逐个用户用当前密钥重写手机号 / 邮箱的密文和盲索引。查重用各密钥下的索引：别的用户的索引可能还是用旧密钥算的。
     * 包级可见以便单元测试（PageHelper 的分页结果由拦截器填充，mock 的 Mapper 给不出一批用户）
     */
    PiiBackfillResult rewritePii(List<User> batch, long lastId) {
        long maxId = lastId;
        int processed = 0;
        for (User user : batch) {
            maxId = Math.max(maxId, user.getId());
            String mobileIndex = PiiBlindIndex.mobileIndex(user.getMobile());
            String emailIndex = PiiBlindIndex.emailIndex(user.getEmail());
            if (mobileIndex != null
                    && mapper.existsByMobileIndex(PiiBlindIndex.mobileIndexes(user.getMobile()), user.getId()) > 0) {
                throw new IllegalStateException("手机号盲索引冲突：用户 ID=" + user.getId()
                        + " 与已有用户的手机号重复，请先消除重复后再执行。");
            }
            if (emailIndex != null
                    && mapper.existsByEmailIndex(PiiBlindIndex.emailIndexes(user.getEmail()), user.getId()) > 0) {
                throw new IllegalStateException("邮箱盲索引冲突：用户 ID=" + user.getId()
                        + " 与已有用户的邮箱重复，请先消除重复后再执行。");
            }
            // 只有空白、分隔符的值（如“--”）算不出索引：清为空，下次回填不再选中它，也不算作处理过
            String mobile = mobileIndex != null ? user.getMobile() : null;
            String email = emailIndex != null ? user.getEmail() : null;
            mapper.updatePiiIndex(user.getId(), mobile, mobileIndex, email, emailIndex);
            if (mobileIndex != null || emailIndex != null) {
                processed++;
            }
        }
        return new PiiBackfillResult(processed, batch.size(), maxId);
    }

    /**
     * 盲索引回填单批结果。
     *
     * @param processed 本批写入了索引的用户数
     * @param selected  本批选出的用户数（含只清空了空白值的）；为 0 表示已无残留、回填完成
     * @param lastId    本批已处理的最大用户ID，作为下一批的游标
     */
    public record PiiBackfillResult(int processed, int selected, long lastId) {
    }

    @Nullable
    public User selectByOpenid(String provider, String openid) {
        return mapper.selectByOpenid(provider, openid);
    }

    public List<User> selectList(UserArgs args) {
        Map<String, Object> queryMap = args.getQueryMap();
        if (queryMap != null) {
            queryMap = new HashMap<>(queryMap);
            rewritePiiQuery(queryMap);
        }
        QueryInfo queryInfo = QueryParser.parse(queryMap, GeneratedUser.TABLE_NAME, "id_desc");
        return mapper.selectAll(queryInfo, args.getOrgId());
    }

    public User anonymous() {
        return Optional.ofNullable(select(ANONYMOUS_ID)).orElseThrow(() ->
                new IllegalStateException("Anonymous user(ID=0) not found."));
    }

    public List<User> selectList(UserArgs args, int offset, int limit) {
        return PageMethod.offsetPage(offset, limit, false).doSelectPage(() -> selectList(args));
    }

    public Page<User> selectPage(UserArgs args, int page, int pageSize) {
        return PageMethod.startPage(page, pageSize).doSelectPage(() -> selectList(args));
    }

    /**
     * 统计用户数量
     *
     * @param created 创建日期
     * @return 用户数量
     */
    public int countByCreated(@Nullable OffsetDateTime created) {
        return mapper.countByCreated(created);
    }

    /**
     * 统计未登记手机号码的后台用户数量。开启短信双因子认证后，这些用户将无法登录
     */
    public long countBackendUsersWithoutMobile() {
        // 开启三权分立时超级管理员（id=1）被强制停用，本就不能登录，不计入
        return mapper.countBackendUsersWithoutMobile(!StaticProps.isSeparationOfDuties());
    }

    public boolean existsByOrgId(Long orgId) {
        return mapper.existsByOrgId(orgId) > 0;
    }

    public boolean existsByGroupId(Long groupId) {
        return mapper.existsByGroupId(groupId) > 0;
    }

    public boolean existsByRoleId(Long roleId, Long notOrgId) {
        return mapper.existsByRoleId(roleId, notOrgId) > 0;
    }

    @Override
    public void preOrgDelete(Long orgId) {
        if (existsByOrgId(orgId)) {
            throw new LogicException("error.refer.user");
        }
    }

    @Override
    public void preGroupDelete(Long groupId) {
        if (existsByGroupId(groupId)) {
            throw new LogicException("error.refer.user");
        }
    }

    private List<UserDeleteListener> deleteListeners = Collections.emptyList();

    @Lazy
    @Autowired(required = false)
    public void setDeleteListeners(List<UserDeleteListener> deleteListeners) {
        this.deleteListeners = deleteListeners;
    }
}