package com.ujcms.cms.core.web.backendapi;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.ujcms.cms.core.aop.annotations.OperationLog;
import com.ujcms.cms.core.aop.annotations.OperationLogMask;
import com.ujcms.cms.core.aop.enums.OperationType;
import com.ujcms.cms.core.component.PasswordService;
import com.ujcms.cms.core.component.UserBatchService;
import com.ujcms.cms.core.domain.Role;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.RoleAssignment;
import com.ujcms.cms.core.security.SeparationOfDuties;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.OrgService;
import com.ujcms.cms.core.service.RoleService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.service.UserTotpService;
import com.ujcms.cms.core.service.args.UserArgs;
import com.ujcms.cms.core.support.Commercial;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.web.support.RecentLogin;
import com.ujcms.cms.core.web.support.RecentLogins;
import com.ujcms.cms.core.web.support.ValidUtils;
import com.ujcms.common.security.Secures;
import com.ujcms.common.web.Entities;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Responses.Body;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http403Exception;
import com.ujcms.common.web.exception.Http404Exception;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.RequestContextUtils;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;

import static com.ujcms.cms.core.support.Constants.*;
import static com.ujcms.cms.core.support.Constants.validLimit;
import static com.ujcms.cms.core.support.UrlConstants.BACKEND_API;
import static com.ujcms.cms.core.web.support.ValidUtils.rankPermission;
import static com.ujcms.cms.core.web.support.ValidUtils.requireAuthority;
import static com.ujcms.common.db.MyBatis.springPage;
import static com.ujcms.common.query.QueryUtils.getQueryMap;

/**
 * 用户 Controller
 *
 * @author PONY
 */
@RestController("backendUserController")
@RequestMapping(BACKEND_API + "/core/user")
public class UserController {
    private final RoleService roleService;
    private final OrgService orgService;
    private final UserService service;
    private final UserBatchService batchService;
    private final Props props;
    private final SeparationOfDuties separationOfDuties;
    private final ConfigService configService;
    private final UserTotpService userTotpService;

    public UserController(RoleService roleService, OrgService orgService, UserService service,
                          UserBatchService batchService, Props props, SeparationOfDuties separationOfDuties,
                          ConfigService configService, UserTotpService userTotpService) {
        this.configService = configService;
        this.userTotpService = userTotpService;
        this.roleService = roleService;
        this.orgService = orgService;
        this.service = service;
        this.batchService = batchService;
        this.props = props;
        this.separationOfDuties = separationOfDuties;
    }

    /**
     * 列表的查询条件、排序可以关联的字段（docs/spec/article-data-permission/plan.md D24）：用户扩展表是用户自身的字段，
     * 另有组织、用户组的名称
     */
    private static final Set<String> QUERY_JOINS = Set.of("@userExt-*", "org-name", "group-name");

    /**
     * 列表的查询参数：关联按许可名单，手机号 / 邮箱的条件改写到盲索引上（{@link UserService#rewritePiiQuery}）
     */
    private static Map<String, Object> queryMap(HttpServletRequest request) {
        Map<String, Object> queryMap = getQueryMap(request.getQueryString(), QUERY_JOINS);
        UserService.rewritePiiQuery(queryMap);
        return queryMap;
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('user:list','*')")
    public Page<User> page(@Nullable Long orgId, @RequestParam(defaultValue = "false") boolean current,
                           Integer page, Integer pageSize, HttpServletRequest request) {
        orgId = scopeOrgId(orgId, current);
        UserArgs args = UserArgs.of(queryMap(request)).orgId(orgId);
        return springPage(service.selectPage(args, validPage(page), validPageSize(pageSize)));
    }

    @GetMapping("list")
    @PreAuthorize("hasAnyAuthority('user:list','*')")
    public List<User> list(@Nullable Long orgId, @RequestParam(defaultValue = "false") boolean current,
                           @Nullable Integer offset, @Nullable Integer limit, HttpServletRequest request) {
        orgId = scopeOrgId(orgId, current);
        UserArgs args = UserArgs.of(queryMap(request)).orgId(orgId);
        return service.selectList(args, validOffset(offset), validLimit(limit));
    }

    @GetMapping("{id}")
    @PreAuthorize("hasAnyAuthority('user:show','*')")
    public User show(@PathVariable Long id) {
        User bean = service.select(id);
        if (bean == null) {
            throw new Http404Exception(USER_NOT_FOUND + id);
        }
        // 与列表同一组织范围：列表里列不出来的用户，单个也读不到（自己的资料不限）。返回值里有完整的手机号码和邮箱，
        // 不检查的话，换个 ID 就能读出任何组织的用户
        if (!Objects.equals(bean.getId(), Contexts.getCurrentUser().getId())) {
            scopeOrgId(bean.getOrgId(), false);
        }
        return bean;
    }

    /**
     * 扩展组织所需版本：高级版。低于这个版本时页面上不能填写，接口同样不认：新增不写入，修改保持原有的不动
     */
    static final int TIER_EXTENDED_ORGS = 3;

    @PostMapping
    @PreAuthorize("hasAnyAuthority('user:create','*')")
    @OperationLog(module = "user", operation = "create", type = OperationType.CREATE)
    public ResponseEntity<Body> create(@RequestBody UserParams bean) {
        return create(bean, Commercial.getTier());
    }

    /**
     * 按版本新增（单元测试按版本分别验证）
     */
    ResponseEntity<Body> create(UserParams bean, int tier) {
        User currentUser = Contexts.getCurrentUser();
        ValidUtils.properties(bean, null, LENGTH_CHECKED_FIELDS);
        User user = new User();
        Entities.copyIncludes(bean, user, EDITABLE_FIELDS);
        user.setType(accountType(null, bean));
        // customs 是 Map，Entities.copy 不复制非简单值类型，需显式赋值
        user.setCustoms(bean.getCustoms());
        user.setRank((short) (currentUser.getRank() + 1));
        // 后台新建用户：标记首次登录强制改密（仅在 Config.Security.forceChangePasswordOnFirstLogin 开启时于登录处生效）
        user.setPwdMustChange(true);
        validateBean(user, user.getRank(), null, null, null, currentUser);
        List<Long> orgIds = tier >= TIER_EXTENDED_ORGS ? extendedOrgIds(bean, Set.of(), currentUser) : List.of();
        service.insert(user, user.getExt(), orgIds);
        return Responses.ok();
    }

    /**
     * 批量录入：一次新建多个用户，全有或全无。规则与单个新增相同（{@link UserBatchService}）：任何一行有问题就一个也不建，
     * 把问题逐行返回给控制台改正。密码（统一的初始密码、行里的密码）由控制台以 SM2 加密后提交。
     * 给了角色时须另有“权限设置”的权限（D8）：新建账号与授权是两件事，各有各的权限码与日志
     */
    @PostMapping("batch")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('user:create','*')")
    @OperationLog(module = "user", operation = "batchCreate", type = OperationType.CREATE)
    public BatchCreateResult batchCreate(@RequestBody @Valid BatchCreateParams params, HttpServletRequest request) {
        User currentUser = Contexts.getCurrentUser();
        validatePermission(params.orgId(), currentUser.getRank(), currentUser.getRank(), currentUser);
        List<Long> roleIds = params.roleIds() == null ? List.of()
                : params.roleIds().stream().filter(Objects::nonNull).distinct().toList();
        if (!roleIds.isEmpty()) {
            requireAuthority(currentUser, "user:updatePermission");
            roleIds.stream().map(roleService::select).filter(Objects::nonNull).forEach(UserController::requireInSite);
        }
        List<UserBatchService.Row> rows = new ArrayList<>(params.users().size());
        for (int i = 0; i < params.users().size(); i++) {
            BatchCreateRow row = params.users().get(i);
            rows.add(new UserBatchService.Row(i + 1, row.username(), row.realName(), row.mobile(), row.email(),
                    decryptPassword(row.password()), null, null, null, null));
        }
        UserBatchService.Defaults defaults = new UserBatchService.Defaults(params.orgId(), params.groupId(),
                decryptPassword(params.password()), roleIds, false, Boolean.TRUE.equals(params.member()));
        UserBatchService.Plan plan = batchService.plan(rows, defaults, currentUser, RequestContextUtils.getLocale(request));
        if (!plan.issues().isEmpty()) {
            return new BatchCreateResult(0, plan.issues());
        }
        // 密码的散列值在事务之外先算好（各行并行）
        batchService.encodePasswords(plan.prepared());
        return new BatchCreateResult(batchService.createAll(plan.prepared()), List.of());
    }

    @Nullable
    private String decryptPassword(@Nullable String encrypted) {
        if (StringUtils.isBlank(encrypted)) {
            return null;
        }
        return Secures.sm2Decrypt(encrypted, props.getClientSm2PrivateKey());
    }

    /**
     * 批量录入的一行。密码已 SM2 加密；为空时用统一的初始密码
     */
    public record BatchCreateRow(@Nullable String username, @Nullable String realName, @Nullable String mobile,
                                 @Nullable String email, @Nullable String password) {
    }

    /**
     * 批量录入的参数
     *
     * @param password 统一的初始密码，已 SM2 加密；为空且行里也没有密码时，用户没有密码
     * @param roleIds  分配给这一批用户的角色；可为空。给了就须有权限设置的权限
     */
    @OperationLogMask({"mobile", "email"})
    public record BatchCreateParams(@NotNull Long orgId, @NotNull Long groupId, @Nullable String password,
                                    @Nullable List<Long> roleIds, @Nullable Boolean member,
                                    @NotNull @Size(min = 1, max = BATCH_MAX_ROWS) List<@Valid BatchCreateRow> users) {
    }

    /**
     * 批量录入的结果：有问题时一个也没建，{@code issues} 逐行说明
     */
    public record BatchCreateResult(int created, List<UserBatchService.Issue> issues) {
    }

    /**
     * 一次最多录入的用户数
     */
    public static final int BATCH_MAX_ROWS = 200;

    @PutMapping
    @PreAuthorize("hasAnyAuthority('user:update','*')")
    @OperationLog(module = "user", operation = "update", type = OperationType.UPDATE)
    public ResponseEntity<Body> update(@RequestBody UserParams bean) {
        return update(bean, Commercial.getTier());
    }

    /**
     * 按版本修改（单元测试按版本分别验证）
     */
    ResponseEntity<Body> update(UserParams bean, int tier) {
        Site site = Contexts.getCurrentSite();
        User user = service.select(bean.getId());
        if (user == null) {
            return Responses.notFound(USER_NOT_FOUND + bean.getId());
        }
        User currentUser = Contexts.getCurrentUser();
        Short origRank = user.getRank();
        Short origType = user.getType();
        String origUsername = user.getUsername();
        String origMobile = user.getMobile();
        String origEmail = user.getEmail();
        // 先按用户现在的组织校验：否则只看新组织，就能把别的组织的用户改到自己的组织下来
        validatePermission(user.getOrgId(), origRank, origRank, currentUser);
        ValidUtils.properties(bean, user, LENGTH_CHECKED_FIELDS);
        Entities.copyIncludes(bean, user, EDITABLE_FIELDS);
        // 请求没带 type 时保留原值，不按实体默认值改成普通用户（三员管理员会因此丢掉类型）
        user.setType(accountType(origType, bean));
        // customs 是 Map，Entities.copy 不复制非简单值类型，需显式赋值
        user.setCustoms(bean.getCustoms());
        validateBean(user, origRank, origUsername, origEmail, origMobile, currentUser);
        // 改的是邮箱或手机号码：那是这个账号凭验证码找回口令的通道（改自己的也一样），换掉它就能接着重置口令。
        // 与重置别人的口令同样要在再次验证的窗口之内，借一个已登录的会话发来的请求过不了这一关
        if (!Objects.equals(user.getEmail(), origEmail) || !Objects.equals(user.getMobile(), origMobile)) {
            RecentLogins.require();
        }
        // 三权分立：变更用户类型时，校验新类型与其已持有角色权限是否冲突（关闭时不访问 roleList，零开销）
        if (separationOfDuties.isEnabled()) {
            separationOfDuties.check(user.getType(), user.getRoleList());
        }
        List<Long> orgIds = List.of();
        if (tier >= TIER_EXTENDED_ORGS) {
            // “全局”是把用户在所有站点的扩展组织整体替换：没有全局数据权限的只能替换当前站点组织之下的那部分
            if (bean.isGlobal() && !currentUser.hasGlobalPermission()) {
                throw new Http403Exception("error.user.orgOutOfScope", "*");
            }
            orgIds = extendedOrgIds(bean, user.fetchAllOrgIds(), currentUser);
        }
        // 改了用户名：这个账号的登录一律结束，用新用户名重新登录。前台会话和“记住我”的令牌是按用户名找人的，
        // 原用户名随后可以被别人注册，留着它们，新注册的人就成了原账号那些浏览器里的登录者
        if (!Objects.equals(user.getUsername(), origUsername)) {
            service.endAllLogins(user, origUsername);
        }
        if (tier >= TIER_EXTENDED_ORGS) {
            service.update(user, user.getExt(), bean.isGlobal() ? null : site.getOrgId(), orgIds);
        } else {
            service.update(user, user.getExt());
        }
        return Responses.ok();
    }

    @PutMapping("permission")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('user:updatePermission','*')")
    @OperationLog(module = "user", operation = "updatePermission", type = OperationType.UPDATE)
    public ResponseEntity<Body> updatePermission(@RequestBody UserParams bean) {
        User currentUser = Contexts.getCurrentUser();
        User user = service.select(bean.getId());
        if (user == null) {
            return Responses.notFound(USER_NOT_FOUND + bean.getId());
        }
        Short origRank = user.getRank();
        short origType = user.getType();
        Entities.copyIncludes(bean, user, PERMISSION_FIELDS);
        validateType(origType, bean.isTypeSent() ? bean.getType() : null, user);
        validatePermission(user.getOrgId(), user.getRank(), origRank, currentUser);
        List<Role> roles = bean.getRoleIds().stream().filter(Objects::nonNull).map(roleService::select)
                .filter(Objects::nonNull).toList();
        Set<Long> heldIds = new HashSet<>(user.fetchRoleIds());
        roles.forEach(role -> {
            if (role.getRank() < user.getRank()) {
                throw new Http403Exception(String.format("user rank(%d) below then role rank(%d)",
                        bean.getRank(), role.getRank()));
            }
            // 新分配的角色须在本站点可分配的范围内，权限不能超出操作者本人；原来就持有的照常保留
            if (!heldIds.contains(role.getId())) {
                requireInSite(role);
                if (!RoleAssignment.withinOperator(role, currentUser)) {
                    throw new Http403Exception("error.user.roleBeyondOperator", role.getName());
                }
            }
        });
        // 三权分立：校验用户类型与其拟持有权限（所分配角色的并集）是否满足约束（关闭时不做任何校验）
        separationOfDuties.check(user.getType(), roles);
        service.update(user, bean.getRoleIds());
        return Responses.ok();
    }

    /**
     * 用户类型（三员：系统、安全、审计管理员，或普通用户）只在后台用户之间切换；前台会员与后台用户的切换在编辑窗口的“账号类型”里。
     * 请求没带类型时保留原值。新类型与所分配角色是否冲突，随后由三权分立校验
     */
    private static void validateType(short origType, @Nullable Short requested, User user) {
        if (requested == null) {
            user.setType(origType);
            return;
        }
        if (requested != origType && (origType == User.TYPE_MEMBER || requested < User.TYPE_SYSTEM
                || requested > User.TYPE_NORMAL)) {
            throw new Http400Exception("User type cannot be changed here: " + origType + " -> " + requested);
        }
        user.setType(requested);
    }

    /**
     * 批量添加 / 移除角色（D9）：给列表里选中的用户统一加上或去掉几个角色，各人其余的角色不动——不是整体替换，
     * 免得把各人原有的、互不相同的角色悄悄抹掉。规则与单个“权限设置”相同（{@link UserBatchService#planRoles}）：
     * 任何一个用户有问题就一个也不改，逐个返回原因；角色已持有、或本来就没有的用户不算问题
     */
    @PutMapping("roles")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('user:updatePermission','*')")
    @OperationLog(module = "user", operation = "batchUpdateRoles", type = OperationType.UPDATE)
    public BatchRolesResult batchUpdateRoles(@RequestBody @Valid BatchRolesParams params, HttpServletRequest request) {
        User currentUser = Contexts.getCurrentUser();
        List<Role> roles = new ArrayList<>();
        for (Long roleId : params.roleIds().stream().filter(Objects::nonNull).distinct().toList()) {
            Role role = roleService.select(roleId);
            if (role == null) {
                throw new Http404Exception("Role not found: " + roleId);
            }
            roles.add(role);
        }
        boolean remove = "remove".equals(params.action());
        if (!remove) {
            roles.forEach(UserController::requireInSite);
        }
        UserBatchService.RolesPlan plan = batchService.planRoles(params.ids(), roles, remove, currentUser,
                RequestContextUtils.getLocale(request));
        if (!plan.issues().isEmpty()) {
            return new BatchRolesResult(0, plan.unchanged(), plan.issues());
        }
        return new BatchRolesResult(batchService.applyRoles(plan.changes()), plan.unchanged(), List.of());
    }

    /**
     * 批量添加 / 移除角色的参数
     *
     * @param ids     选中的用户
     * @param roleIds 要添加或移除的角色
     * @param action  {@code add} 添加，{@code remove} 移除
     */
    public record BatchRolesParams(@NotNull @Size(min = 1, max = BATCH_ROLES_MAX_USERS) List<Long> ids,
                                   @NotNull @Size(min = 1) List<Long> roleIds,
                                   @NotNull @Pattern(regexp = "add|remove") String action) {
    }

    /**
     * 批量添加 / 移除角色的结果：有问题时一个也没改，{@code issues} 逐个说明
     *
     * @param updated   角色改写了的用户数
     * @param unchanged 角色没有变化的用户数
     */
    public record BatchRolesResult(int updated, int unchanged, List<UserBatchService.UserIssue> issues) {
    }

    /**
     * 一次最多加减角色的用户数：与控制台列表一页最多的行数相同
     */
    public static final int BATCH_ROLES_MAX_USERS = 800;

    public static class UpdateStatusParams {
        @NotNull
        public List<Long> ids;
        @NotNull
        @Min(0)
        @Max(3)
        public Short status;
    }

    @PutMapping("status")
    @PreAuthorize("hasAnyAuthority('user:updateStatus','*')")
    @OperationLog(module = "user", operation = "updateStatus", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateStatus(@RequestBody @Valid UpdateStatusParams params) {
        User currentUser = Contexts.getCurrentUser();
        params.ids.stream().filter(Objects::nonNull).map(service::select).filter(Objects::nonNull).forEach(user -> {
            requireNotRoot(user);
            validatePermission(user.getOrgId(), user.getRank(), user.getRank(), currentUser);
            service.updateStatus(user, params.status);
        });
        return Responses.ok();
    }

    public static class UpdatePasswordParams {
        @NotNull
        public Long id;
        @NotBlank
        public String password;
    }

    @PutMapping("password")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('user:updatePassword','*')")
    @OperationLog(module = "user", operation = "updatePassword", type = OperationType.UPDATE)
    public ResponseEntity<Body> updatePassword(@RequestBody @Valid UpdatePasswordParams params) {
        User currentUser = Contexts.getCurrentUser();
        User user = service.select(params.id);
        if (user == null) {
            return Responses.notFound(USER_NOT_FOUND + params.id);
        }
        validatePermission(user.getOrgId(), user.getRank(), user.getRank(), currentUser);
        String password = Secures.sm2Decrypt(params.password, props.getClientSm2PrivateKey());
        PasswordService.validatePolicy(password, configService.getUnique().getSecurity());
        // 管理员重置他人口令：要求该用户下次登录先改密（仅在开启首次登录强制改密时生效）
        service.updatePassword(user, user.getExt(), password, true);
        return Responses.ok();
    }

    public static class ResetTotpParams {
        @NotNull
        public Long id;
    }

    /**
     * 重置动态口令：删除这个账号登记的验证器。用于换手机、手机丢失、验证器 App 被卸载——用户自己重置不了（能自己重置的
     * 第二因子，拿到口令的人也能重置）。双因子验证的方式是动态口令时，这个账号下一次登录控制台要重新登记。
     * 与重置密码同一个权限、同样要再次验证口令：两者都是替别人重设登录凭据
     *
     * @return {@code result} 为是否删除了登记；账号本来就没有登记时为 {@code false}
     */
    @PutMapping("totp-reset")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('user:updatePassword','*')")
    @OperationLog(module = "user", operation = "resetTotp", type = OperationType.UPDATE)
    public ResponseEntity<Body> resetTotp(@RequestBody @Valid ResetTotpParams params) {
        User currentUser = Contexts.getCurrentUser();
        User user = service.select(params.id);
        if (user == null) {
            return Responses.notFound(USER_NOT_FOUND + params.id);
        }
        validatePermission(user.getOrgId(), user.getRank(), user.getRank(), currentUser);
        return Responses.ok(userTotpService.reset(user.getId()));
    }

    @DeleteMapping
    @PreAuthorize("hasAnyAuthority('user:delete','*')")
    @OperationLog(module = "user", operation = "delete", type = OperationType.DELETE)
    public ResponseEntity<Body> delete(@RequestBody List<Long> ids) {
        User currentUser = Contexts.getCurrentUser();
        ids.stream().filter(Objects::nonNull).map(service::select).filter(Objects::nonNull).forEach(user -> {
            requireNotRoot(user);
            validatePermission(user.getOrgId(), user.getRank(), user.getRank(), currentUser);
        });
        service.delete(ids);
        return Responses.ok();
    }

    /**
     * 只能分配本站点的角色和全局共享的角色（与权限设置里列出的角色同一口径）：直接提交别的站点的角色 ID 不行
     */
    private static void requireInSite(Role role) {
        if (!RoleAssignment.inSite(role, Contexts.getCurrentSiteId())) {
            throw new Http403Exception("error.user.roleOutOfSite", role.getName());
        }
    }

    /**
     * ID 为 1 的内置超级管理员不能删除、不能改状态（控制台不让选中它，接口同样拒绝），免得把最后的入口锁在外面
     */
    private static void requireNotRoot(User user) {
        if (user.getId() == 1L) {
            throw new Http403Exception("The built-in administrator (ID 1) cannot be deleted or have its status changed");
        }
    }

    @GetMapping("username-exist")
    @PreAuthorize("hasAnyAuthority('user:create','user:update','*')")
    public boolean usernameExist(@NotBlank String username) {
        return service.selectByUsername(username) != null;
    }

    @GetMapping("email-exist")
    @PreAuthorize("hasAnyAuthority('user:create','user:update','*')")
    public boolean emailExist(@NotBlank String email) {
        return service.selectByEmail(email) != null;
    }

    @GetMapping("mobile-exist")
    @PreAuthorize("hasAnyAuthority('user:create','user:update','*')")
    public boolean mobileExist(@NotBlank String mobile) {
        return service.selectByMobile(mobile) != null;
    }

    /** 盲索引回填的批大小。一次性维护操作，按 ID 键集分页逐批独立提交。 */
    private static final int PII_BACKFILL_BATCH_SIZE = 500;

    /**
     * 一次性回填用户手机号 / 邮箱盲索引（并把历史明文转为密文）。仅超级管理员可执行、且记审计日志。
     * <p>
     * 批量、可断点续跑、幂等；遇盲索引冲突或密文无法解密则中止并返回已处理条数与原因（fail-loud），
     * 不会静默丢数据。<strong>不在应用启动时自动运行</strong>。需在数据库迁移（加列 + UNIQUE 索引）
     * 完成后、依赖按索引查询前执行。
     */
    @PostMapping("rebuild-pii-index")
    @PreAuthorize("hasAnyAuthority('*')")
    @OperationLog(module = "user", operation = "rebuildPiiIndex", type = OperationType.OTHER)
    public ResponseEntity<Body> rebuildPiiIndex() {
        long lastId = 0;
        int total = 0;
        try {
            while (true) {
                UserService.PiiBackfillResult result = service.backfillPiiBatch(lastId, PII_BACKFILL_BATCH_SIZE);
                if (result.selected() == 0) {
                    break;
                }
                total += result.processed();
                lastId = result.lastId();
            }
        } catch (RuntimeException e) {
            return Responses.failure("用户 PII 盲索引回填中止，停在用户 ID 大于 " + lastId + " 的一批，已成功处理 " + total
                    + " 个用户：" + DataReencryptController.reason(e));
        }
        return Responses.ok(new RebuildPiiIndexResult(total));
    }

    /**
     * 盲索引回填结果。
     *
     * @param processed 成功写入索引的用户数
     */
    public record RebuildPiiIndexResult(int processed) {
    }

    /**
     * 列表的组织范围由服务端决定（与组织列表同一口径）：没有全局数据权限的，只能看当前站点所属组织及其下级组织的用户，
     * 不传组织时按这个范围列出，传了范围以外的组织拒绝
     */
    @Nullable
    private Long scopeOrgId(@Nullable Long orgId, boolean current) {
        Long siteOrgId = Contexts.getCurrentSite().getOrgId();
        boolean global = Contexts.getCurrentUser().hasGlobalPermission();
        if (orgId == null) {
            return current || !global ? siteOrgId : null;
        }
        if (!global && !orgService.isDescendant(siteOrgId, orgId)) {
            throw new Http403Exception("Org data forbidden. ID: " + orgId);
        }
        return orgId;
    }

    private void validatePermission(Long orgId, Short rank, Short origRank, User currentUser) {
        // 没有全局权限且用户不属于当前组织
        if (!currentUser.hasGlobalPermission() &&
                !orgService.isDescendant(currentUser.getOrg().getId(), orgId)) {
            throw new Http403Exception("error.user.orgOutOfScope", String.valueOf(orgId));
        }
        // rank权限
        rankPermission(origRank, rank, currentUser.getRank());
    }

    private void validateBean(User user, Short origRank, @Nullable String origUsername, @Nullable String origEmail,
                              @Nullable String origMobile, User currentUser) {
        validatePermission(user.getOrgId(), user.getRank(), origRank, currentUser);
        String username = user.getUsername();
        if (!Objects.equals(username, origUsername)) {
            // 与批量录入、导入同一套规则（最多 30 字、不含空白和控制字符）：登录页的用户名框只能填 30 字
            String problem = UserBatchService.usernameProblem(StringUtils.defaultString(username));
            if (problem != null) {
                throw new Http400Exception(problem, UserBatchService.usernameProblemArg(problem, username));
            }
            if (usernameExist(username)) {
                throw new Http400Exception("username exist: " + username);
            }
        }
        // 邮箱、手机号码的写法与批量录入、导入同一规则；没有改动的不查，以前存进去的旧号码不妨碍保存别的属性
        String email = user.getEmail();
        if (!Objects.equals(email, origEmail)) {
            if (email != null && !UserBatchService.isEmail(email)) {
                throw new Http400Exception("user.batch.row.emailInvalid", email);
            }
            if (emailExist(email)) {
                throw new Http400Exception("email exist: " + email);
            }
        }
        String mobile = user.getMobile();
        if (!Objects.equals(mobile, origMobile)) {
            if (mobile != null && !UserBatchService.isMobile(mobile)) {
                throw new Http400Exception("user.batch.row.mobileInvalid", mobile);
            }
            if (mobileExist(mobile)) {
                throw new Http400Exception("mobile exist: " + mobile);
            }
        }
    }

    public static class UserParams extends User {
        private static final long serialVersionUID = 1L;

        private boolean global = false;
        private List<Long> roleIds = new ArrayList<>();
        private List<Long> orgIds = new ArrayList<>();
        /**
         * 请求里是否带了 type：没带时 type 是实体的默认值 4（普通用户），不能当成“改为普通用户”
         */
        private boolean typeSent = false;

        @Override
        public void setType(Short type) {
            super.setType(type);
            this.typeSent = true;
        }

        @JsonIgnore
        public boolean isTypeSent() {
            return typeSent;
        }

        public boolean isGlobal() {
            return global;
        }

        public void setGlobal(boolean global) {
            this.global = global;
        }

        public List<Long> getRoleIds() {
            return roleIds;
        }

        public void setRoleIds(List<Long> roleIds) {
            this.roleIds = roleIds;
        }

        public List<Long> getOrgIds() {
            return orgIds;
        }

        public void setOrgIds(List<Long> orgIds) {
            this.orgIds = orgIds;
        }
    }

    /**
     * 需排除的字段。不能直接修改
     */
    /**
     * 新增、编辑时不从请求复制的字段。等级只在“权限设置”里修改（PUT /core/user/permission，有角色等级的校验）
     */
    /**
     * 新增、修改用户时从请求里取的字段。按“允许的”列出，不按“不允许的”排除：实体每添一个可写的属性，排除清单漏掉一个
     * 就多一个可以从请求里改写的字段。以前的排除清单漏了历史密码和密码修改时间——历史密码的 getter 是 {@code @JsonIgnore}，
     * 请求里永远是空值，照抄过去，后台每保存一次用户就把他的历史密码清空（“不得重复使用最近的口令”失效）；
     * 密码修改时间可以由请求指定，口令有效期随之失效。口令、状态、等级、登录与失败计数另有专门的接口，类型见
     * {@link #accountType}，自定义字段单独赋值
     */
    static final String[] EDITABLE_FIELDS = {"username", "alias", "nickname", "realName", "gender", "birthday",
            "location", "bio", "avatar", "email", "mobile", "orgId", "groupId"};

    /**
     * 按实体的 {@code @Length} 检查长度的属性：新增、修改都不整体校验请求体（{@code @Valid} 会连带检查由服务器填写的属性），
     * 这几项超长时也不能进数据库。用户名另有自己的规则（{@link UserBatchService#usernameProblem}）
     */
    static final String[] LENGTH_CHECKED_FIELDS = {"alias", "nickname", "realName", "location", "bio", "avatar",
            "email", "mobile"};

    /**
     * 新增、修改时的账号类型：这里只在“管理员（普通用户）”与“前台会员”之间切换，与编辑窗口的“账号类型”一致；
     * 系统、安全、审计管理员的类型在“权限设置”里改（{@link #validateType}，须另有权限并再次验证口令）。
     * 请求没带类型时保留原值（新增为普通用户）
     *
     * @param origType 原来的类型。新增时为 {@code null}
     */
    private static Short accountType(@Nullable Short origType, UserParams bean) {
        short fallback = origType != null ? origType : User.TYPE_NORMAL;
        if (!bean.isTypeSent() || bean.getType() == null || bean.getType() == fallback) {
            return fallback;
        }
        short requested = bean.getType();
        boolean switchable = (fallback == User.TYPE_NORMAL || fallback == User.TYPE_MEMBER)
                && (requested == User.TYPE_NORMAL || requested == User.TYPE_MEMBER);
        if (!switchable) {
            throw new Http400Exception("User type cannot be changed here: " + origType + " -> " + requested);
        }
        return requested;
    }

    /**
     * 请求里的扩展组织（高级版）。新加上的组织须在操作者的组织范围之内：扩展组织决定用户的数据范围和组织权限，
     * 只检查组织存在的话，可以把任何组织加给任何人（包括自己）。用户原来就有的照常保留
     *
     * @param held 用户原来所属的组织（主组织和扩展组织）
     */
    private List<Long> extendedOrgIds(UserParams bean, Set<Long> held, User currentUser) {
        List<Long> orgIds = bean.getOrgIds().stream().filter(Objects::nonNull).distinct().toList();
        for (Long orgId : orgIds) {
            if (!held.contains(orgId)) {
                orgService.requireWithinOperatorRange(currentUser, orgId);
            }
        }
        return orgIds;
    }
    /**
     * 权限字段。用户类型也在“权限设置”里改，单独处理（{@link #validateType}）
     */
    private static final String[] PERMISSION_FIELDS = {"rank"};

    private static final String USER_NOT_FOUND = "User not found. ID = ";
}