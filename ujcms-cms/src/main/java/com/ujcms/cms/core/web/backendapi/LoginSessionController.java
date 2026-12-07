package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.aop.annotations.OperationLog;
import com.ujcms.cms.core.aop.enums.OperationType;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.service.OrgService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.service.args.LoginSessionArgs;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Responses.Body;
import com.ujcms.common.web.exception.Http403Exception;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static com.ujcms.cms.core.support.Constants.validPage;
import static com.ujcms.cms.core.support.Constants.validPageSize;
import static com.ujcms.cms.core.support.UrlConstants.BACKEND_API;
import static com.ujcms.cms.core.web.support.ValidUtils.rankPermission;
import static com.ujcms.common.db.MyBatis.springPage;
import static com.ujcms.common.query.QueryUtils.getQueryMap;

/**
 * 在线会话 Controller：仍然有效的登录（控制台和应用），以及强制下线（docs/spec/login-session/plan.md D10）。
 * <p>
 * 数据范围与用户列表同一口径：没有全局数据权限的操作员只看得到当前站点所属组织及其下级组织的用户的会话；
 * 强制下线另按用户管理的规则校验组织范围和等级，不能把等级比自己高的人踢下线。
 *
 * @author PONY
 */
@RestController("backendLoginSessionController")
@RequestMapping(BACKEND_API + "/core/login-session")
public class LoginSessionController {
    private final LoginSessionService service;
    private final UserService userService;
    private final OrgService orgService;

    public LoginSessionController(LoginSessionService service, UserService userService, OrgService orgService) {
        this.service = service;
        this.userService = userService;
        this.orgService = orgService;
    }

    /**
     * 列表的查询条件、排序可以关联的字段（docs/spec/article-data-permission/plan.md D24）：按用户名筛选、排序
     */
    private static final Set<String> QUERY_JOINS = Set.of("user-username");

    @GetMapping
    @PreAuthorize("hasAnyAuthority('loginSession:list','*')")
    public Page<LoginSession> list(@RequestParam("page") Integer page, @RequestParam("pageSize") Integer pageSize,
                                   HttpServletRequest request) {
        LoginSessionArgs args = LoginSessionArgs.of(getQueryMap(request.getQueryString(), QUERY_JOINS))
                .orgId(scopeOrgId());
        return springPage(service.selectLivePage(args, validPage(page), validPageSize(pageSize)));
    }

    /**
     * 强制下线。已经结束的会话、不存在的会话略过：列表是几秒钟前取的，这期间用户自己退出了不算错误
     */
    @DeleteMapping
    @PreAuthorize("hasAnyAuthority('loginSession:delete','*')")
    @OperationLog(module = "loginSession", operation = "delete", type = OperationType.DELETE)
    public ResponseEntity<Body> delete(@RequestBody List<Long> ids) {
        User currentUser = Contexts.getCurrentUser();
        List<LoginSession> sessions = new ArrayList<>();
        // 先全部校验、再动手：有一个不允许，就一个也不结束
        for (Long id : ids) {
            LoginSession session = id == null ? null : service.select(id);
            if (session == null) {
                continue;
            }
            User user = userService.select(session.getUserId());
            if (user != null && !Objects.equals(user.getId(), currentUser.getId())) {
                validatePermission(user, currentUser);
            }
            sessions.add(session);
        }
        sessions.forEach(session -> service.end(session.getId(), LoginSession.END_FORCED));
        return Responses.ok();
    }

    /**
     * 列表的组织范围由服务端决定：有全局数据权限的看全部，否则只看当前站点所属组织及其下级组织的用户
     */
    @Nullable
    private static Long scopeOrgId() {
        return Contexts.getCurrentUser().hasGlobalPermission() ? null : Contexts.getCurrentSite().getOrgId();
    }

    /**
     * 与用户管理（{@code UserController#validatePermission}）同一条线：用户须在操作员的组织范围内，等级不高于操作员
     */
    private void validatePermission(User user, User currentUser) {
        if (!currentUser.hasGlobalPermission()
                && !orgService.isDescendant(currentUser.getOrg().getId(), user.getOrgId())) {
            throw new Http403Exception("error.user.orgOutOfScope", String.valueOf(user.getOrgId()));
        }
        rankPermission(user.getRank(), user.getRank(), currentUser.getRank());
    }
}
