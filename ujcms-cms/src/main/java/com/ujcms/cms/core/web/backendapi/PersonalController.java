package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.aop.annotations.OperationLog;
import com.ujcms.cms.core.aop.enums.OperationType;
import com.ujcms.cms.core.component.PasswordService;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.domain.UserExt;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.security.LoginSessions;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.common.web.exception.Http401Exception;
import com.ujcms.common.web.exception.Http404Exception;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.web.support.RecentLogins;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Servlets;
import jakarta.validation.Valid;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotBlank;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static com.ujcms.cms.core.support.UrlConstants.BACKEND_API;

/**
 * 个人设置 Controller
 *
 * @author PONY
 */
@RestController("backendPersonalController")
@RequestMapping(BACKEND_API + "/core/personal")
public class PersonalController {
    private final ConfigService configService;
    private final PasswordService passwordService;
    private final UserService userService;
    private final LoginSessionService loginSessionService;
    private final Props props;

    public PersonalController(ConfigService configService, PasswordService passwordService,
                              UserService userService, LoginSessionService loginSessionService, Props props) {
        this.configService = configService;
        this.passwordService = passwordService;
        this.userService = userService;
        this.loginSessionService = loginSessionService;
        this.props = props;
    }

    @PutMapping("password")
    @PreAuthorize("hasAnyAuthority('password:update','*')")
    @OperationLog(module = "personal", operation = "updatePassword", type = OperationType.UPDATE)
    public ResponseEntity<Responses.Body> updatePassword(
            @RequestBody UpdatePasswordParams params, HttpServletRequest request) {
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        Config.Security security = configService.getUnique().getSecurity();
        User currentUser = Contexts.getCurrentUser();
        // 与登录相同的 IP 限制：已登录也不例外，否则拿到会话的人可以不受约束地猜测原密码
        ResponseEntity<Responses.Body> rejected = passwordService.rejectByIp(currentUser.getId(),
                currentUser.getUsername(), params.captchaToken, params.captcha, ip, security, request);
        if (rejected != null) {
            return rejected;
        }
        // 没有本地口令的账号（单点登录建立的）在这里设置第一个口令，没有原口令可核对：要求刚刚登录过，
        // 否则借来的会话可以给这个账号安上一个自己知道的口令
        if (!currentUser.isHasPassword()) {
            RecentLogins.require();
        }
        return passwordService.updatePassword(currentUser, params.password, params.newPassword, ip,
                security, request);
    }

    /**
     * 当前用户的控制台偏好（docs/spec/console-shell）。每个后台用户都可读写自己的偏好，故只要求 backend 权限，
     * 与 {@code HomepageController.contentStat} 同例，不设独立权限码。
     */
    @GetMapping("preferences")
    @PreAuthorize("hasAnyAuthority('backend','*')")
    public UserExt.Preferences preferences() {
        return Optional.ofNullable(Contexts.getCurrentUser().getExt())
                .map(UserExt::getPreferences).orElseGet(UserExt.Preferences::new);
    }

    @PutMapping("preferences")
    @PreAuthorize("hasAnyAuthority('backend','*')")
    public ResponseEntity<Responses.Body> updatePreferences(@RequestBody @Valid UserExt.Preferences bean) {
        userService.updatePreferences(Contexts.getCurrentUser().getId(), bean);
        return Responses.ok();
    }

    /**
     * 签发前台登录码：控制台预览未发布的文章时，凭它在前台以当前用户建立会话（{@code /auth/jwt/login?code=}）。
     * 登录码是随机数，只有 {@value #FRONT_LOGIN_CODE_TTL} 秒有效、只能用一次、调不了任何接口：它出现在地址里，
     * 会进访问日志和浏览器历史，控制台的会话凭据不能放在那里。同一个会话再取时前一个作废。
     * 每个后台用户都可为自己签发，只要求 backend 权限。
     */
    @PostMapping("front-login-code")
    @PreAuthorize("hasAnyAuthority('backend','*')")
    public FrontLoginCode frontLoginCode(HttpServletRequest request) {
        LoginSession session = Optional.ofNullable(LoginSessions.consoleSession(request))
                .orElseThrow(Http401Exception::new);
        return new FrontLoginCode(loginSessionService.mintHandoff(session, FRONT_LOGIN_CODE_TTL),
                FRONT_LOGIN_CODE_TTL);
    }

    /**
     * 当前用户仍然有效的登录（控制台和应用），以及这个请求用的是哪一个。每个后台用户都可以看自己的登录，
     * 只要求 backend 权限。
     */
    @GetMapping("sessions")
    @PreAuthorize("hasAnyAuthority('backend','*')")
    public OwnSessions sessions(HttpServletRequest request) {
        LoginSession current = Optional.ofNullable(LoginSessions.consoleSession(request))
                .orElseThrow(Http401Exception::new);
        return new OwnSessions(current.getId(), loginSessionService.listLive(current.getUserId(), null));
    }

    /**
     * 结束自己的一个登录（在别的浏览器、别的设备上忘了退出）。不是自己的登录按不存在处理
     */
    @DeleteMapping("sessions/{id}")
    @PreAuthorize("hasAnyAuthority('backend','*')")
    @OperationLog(module = "personal", operation = "endSession", type = OperationType.DELETE)
    public ResponseEntity<Responses.Body> endSession(@PathVariable("id") Long id) {
        LoginSession bean = loginSessionService.select(id);
        if (bean == null || !Objects.equals(bean.getUserId(), Contexts.getCurrentUser().getId())) {
            throw new Http404Exception("LoginSession not found. ID = " + id);
        }
        loginSessionService.end(id, LoginSession.END_LOGOUT);
        return Responses.ok();
    }

    /**
     * 结束自己的其它全部登录，只留下当前这一个。只结束登录会话（控制台和应用）；
     * 连同网站的会话和“记住我”一起结束，要靠修改密码
     */
    @DeleteMapping("sessions")
    @PreAuthorize("hasAnyAuthority('backend','*')")
    @OperationLog(module = "personal", operation = "endOtherSessions", type = OperationType.DELETE)
    public ResponseEntity<Responses.Body> endOtherSessions(HttpServletRequest request) {
        LoginSession current = Optional.ofNullable(LoginSessions.consoleSession(request))
                .orElseThrow(Http401Exception::new);
        loginSessionService.endOthers(current.getUserId(), current.getId());
        return Responses.ok();
    }

    /**
     * 当前用户的登录
     *
     * @param currentId 这个请求所用的登录会话
     * @param sessions  仍然有效的登录，按登录时间从早到晚
     */
    public record OwnSessions(Long currentId, List<LoginSession> sessions) {
    }

    /**
     * 前台登录码的有效期，秒。只够浏览器打开新窗口、发出一次请求
     */
    public static final long FRONT_LOGIN_CODE_TTL = 60;

    /**
     * 前台登录码
     *
     * @param code      登录码
     * @param expiresIn 有效期，秒
     */
    public record FrontLoginCode(String code, long expiresIn) {
    }

    public static class UpdatePasswordParams {
        @NotBlank
        public String password;
        @NotBlank
        public String newPassword;
        /**
         * 人机验证的令牌与答案。同一 IP 登录、改密失败达到“IP验证码次数”后必填
         */
        @Nullable
        public String captchaToken;
        @Nullable
        public String captcha;
    }
}
