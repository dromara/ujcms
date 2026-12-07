package com.ujcms.cms.core.web.api;

import com.ujcms.cms.core.component.PasswordService;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.ShortMessage;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.ChangeTokenService;
import com.ujcms.cms.core.security.LoginSessions;
import com.ujcms.cms.core.security.SiteSessionGuard;
import com.ujcms.cms.core.security.TwoFactorGuard;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.ShortMessageService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.security.Secures;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Servlets;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http401Exception;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.Optional;

import static com.ujcms.cms.core.support.Constants.DEMO_USER_ID;
import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 密码 Controller
 *
 * @author PONY
 */
@Tag(name = "密码接口", description = "凭原密码修改密码，以及凭邮件、短信验证码重置密码。没有对应的模板标签；默认主题会员中心的“账号设置”和重置密码页调用它们。")
@RestController
public class PasswordController {
    private final UserService userService;
    private final ConfigService configService;
    private final PasswordService passwordService;
    private final LoginLogService loginLogService;
    private final ShortMessageService shortMessageService;
    private final TwoFactorGuard twoFactorGuard;
    private final ChangeTokenService changeTokenService;
    private final Props props;

    public PasswordController(UserService userService, ConfigService configService, PasswordService passwordService,
                              LoginLogService loginLogService, ShortMessageService shortMessageService,
                              TwoFactorGuard twoFactorGuard,
                              ChangeTokenService changeTokenService, Props props) {
        this.changeTokenService = changeTokenService;
        this.twoFactorGuard = twoFactorGuard;
        this.userService = userService;
        this.configService = configService;
        this.passwordService = passwordService;
        this.loginLogService = loginLogService;
        this.shortMessageService = shortMessageService;
        this.props = props;
    }

    @Operation(summary = "修改密码。凭原密码或登录时取得的凭据设置新密码", description = """
            设置新密码，有两种用法：

            - 已登录的用户修改自己的密码：提交原密码 `password` 和新密码 `newPassword`。默认主题会员中心的 **账号设置 › 修改密码** 这样用。
            - 登录时被要求先修改密码：“[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口返回 `1010`（首次登录强制改密）、
              `1011`（密码已过期）时，`result` 里有一个修改密码凭据 `changeToken`。提交 `changeToken` 和新密码 `newPassword`，不用再写原密码，
              改完用新密码重新登录。凭据 10 分钟内有效，只能用一次。

            两种用法之外不能调用：没有登录又没有带 `changeToken` 时返回 HTTP 401。`password` 和 `newPassword` 都是 SM2 加密后的值，
            加密的写法见“登录”接口。没有设置过密码的账号（如第三方登录注册的会员）在已登录时可以不写原密码，直接设置第一个密码。

            凭原密码修改时，原密码输错与登录失败一样计入 IP 的失败次数，和登录共用一个计数：同一 IP 的失败次数达到安全设置的“IP验证码次数”（默认 3）后，
            要带人机验证的答案 `captcha` 和题目令牌 `captchaToken`。要不要带，先问
            “[是否需要人机验证](https://docs.ujcms.com/api-docs/get-captcha-is-display.html)”接口（不写 `scope`），题目的取法见“登录”接口的示例。

            返回 HTTP 200 和响应对象，`status` 为 `0` 成功，`-1` 失败，`message` 为原因：

            - 原密码不对：“用户名或密码错误”；安全设置填了“用户允许尝试次数”时为“密码不正确，还有 N 次机会”。输错计入账号和 IP 的登录失败次数，
              账号暂时锁定期间提示“用户登录失败次数超过限制次数”。
            - “修改密码的凭据已失效，请重新登录”：`changeToken` 无效、已过期或已经用过。
            - “图片验证码不正确”：需要人机验证而没有带，或者答案不对。每道题只能提交一次，失败后要重新出题。
            - “IP登录失败次数超过限制次数”：IP 的失败次数达到安全设置的“IP最大尝试次数”，被暂时锁定。
            - 没写原密码：`password cannot be null`。
            - 新密码不符合安全设置的“密码最小长度”“密码最大长度”“密码强度”：如“密码长度须为 8-64 个字符”“密码中必须包含字母、数字”，
              见[安全设置](https://docs.ujcms.com/ops/security-settings.html#_1-1-密码规则)的“密码规则”一节。
            - “新密码不能与当前密码相同”；“请使用以前未用过的密码”（强制密码历史，标准版）；
              “密码未达到最小使用天数”（标准版，须先改密才能登录的账号和第一次设置密码的账号不受此限）。

            成功后记入登录日志，账号的“须改密”标记清除，登录失败次数清零。这个账号在各处的登录随即全部结束：访问令牌和刷新令牌失效，
            别的浏览器里的网站会话和“记住我”也失效，都要用新密码重新登录。提交这次修改的网站会话保留，不用重新登录。

            ## 接口调用示例

            ### 会员中心修改密码（主题模板）

            页面要加载 SM2 加密的脚本，见“会员注册”接口的示例。

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function changePassword(oldPassword, newPassword) {
                await window.fetchCsrf();
                var body = { newPassword: await window.sm2Encrypt(newPassword) };
                [#if user.hasPassword]
                body.password = await window.sm2Encrypt(oldPassword);
                [/#if]
                await window.request('PUT', '${api}/update-password', body);
                window.displaySuccess('密码已更新');
              }
            </script>
            ```

            ### 登录返回 1010、1011 后修改密码

            `encryptPassword` 见“登录”接口的示例，`changeToken` 取自登录接口返回的 `result`。

            ```js
            const data = await fetch('/api/update-password', {
              method: 'PUT',
              headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify({ changeToken, newPassword: await encryptPassword(newPassword) }),
            }).then((r) => r.json());
            if (data.status === 0) {
              // 用新密码重新登录
            } else {
              alert(data.message);
            }
            ```
            """)
    @PutMapping({API + "/update-password", FRONTEND_API + "/update-password"})
    public ResponseEntity<Responses.Body> updatePassword(
            @RequestBody @Valid UpdatePasswordParams params, HttpServletRequest request) {
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        Config.Security security = configService.getUnique().getSecurity();
        // 登录时被要求先改密：口令刚核对过，凭登录接口给的凭据改，不再要原口令。凭据绑定着当时的口令，改过一次即作废
        if (StringUtils.isNotBlank(params.changeToken)) {
            String username = changeTokenService.username(params.changeToken);
            User user = username == null ? null : userService.selectByUsername(username);
            if (user == null || user.isDisabled() || !changeTokenService.matches(params.changeToken, user)) {
                return Responses.failure(request, "error.changeTokenInvalid");
            }
            if (props.isDemo() && DEMO_USER_ID == user.getId()) {
                return Responses.failure(request, "error.demoUserForbidden");
            }
            return passwordService.changeWithToken(user, params.newPassword, ip, security, request);
        }
        // 否则只能是已登录的本人。不登录、凭用户名和原口令改密的用法已经取消：那是一个可以匿名试口令的入口
        User user = Optional.ofNullable(Contexts.findCurrentUser()).orElseThrow(Http401Exception::new);
        // 与登录相同的 IP 限制：失败次数过多时拒绝，或须先通过人机验证
        ResponseEntity<Responses.Body> rejected = passwordService.rejectByIp(user.getId(), user.getUsername(),
                params.captchaToken, params.captcha, ip, security, request);
        if (rejected != null) {
            return rejected;
        }
        if (props.isDemo() && DEMO_USER_ID == user.getId()) {
            return Responses.failure(request, "error.demoUserForbidden");
        }
        ResponseEntity<Responses.Body> result = passwordService.updatePassword(user, params.password,
                params.newPassword, ip, security, request);
        // 改密结束了这个账号在各处的登录。提交这次修改的若是前台网站的会话，把它留下：记上新的登录代次
        if (isOk(result) && LoginSessions.session(request) == null) {
            SiteSessionGuard.bind(request, user);
        }
        return result;
    }

    private static boolean isOk(ResponseEntity<Responses.Body> response) {
        Responses.Body body = response.getBody();
        return body != null && body.getStatus() == Responses.Body.SUCCESS;
    }

    @Schema(name = "PasswordController.UpdatePasswordParams", description = "更新密码参数")
    public static class UpdatePasswordParams {
        @Schema(description = "修改密码凭据。登录接口返回 `1010`、`1011` 时给出；带了它就不用写原密码")
        public String changeToken;
        @Schema(description = "原密码，SM2 加密。带了 `changeToken`，或没有设置过密码的账号在已登录时，可以不写")
        public String password;
        @Schema(description = "新密码，SM2 加密")
        @NotBlank
        public String newPassword;
        @Schema(description = "人机验证的令牌。同一 IP 登录、改密失败达到“IP验证码次数”后必填")
        public String captchaToken;
        @Schema(description = "人机验证的答案。同一 IP 登录、改密失败达到“IP验证码次数”后必填")
        public String captcha;
    }

    @Operation(summary = "重置密码。凭邮件或短信验证码设置新密码", description = """
            忘记密码时，凭发到账号登记的邮箱或手机号码的验证码设置新密码，不需要原密码。默认主题的重置密码页 `/password-reset` 用它。

            匿名可以调用。先用“[发送邮件验证码](https://docs.ujcms.com/api-docs/post-sms-email.html)”或
            “[发送短信验证码](https://docs.ujcms.com/api-docs/post-sms-mobile.html)”接口发送验证码（`usage` 为 `4` 找回密码），再提交：

            - 邮箱找回：`email`、`emailMessageId`、`emailMessageValue`；
            - 手机找回：`mobile`、`mobileMessageId`、`mobileMessageValue`；
            - 都要带 `password`：SM2 加密后的新密码，加密的写法见“[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口。

            `email`、`mobile` 都写时按邮箱找回。成功时 HTTP 200、`status` 为 `0`；失败时 HTTP 400，`message` 为原因：

            - 新密码不符合安全设置（先于验证码检查，这时验证码不作废），如“密码长度须为 8-64 个字符”“密码中必须包含字母、数字”；
            - “邮件验证码不正确”“手机验证码不正确”：验证码错误、过期、已用过、输错 3 次作废，或者提交的邮箱、号码与发送时不同；
            - “邮箱地址不存在”“手机号码不存在”：验证码正确，但没有账号登记这个邮箱或号码；
            - “已开启短信双因子认证，后台账号不能通过短信找回密码，请联系管理员重置密码”：开启了双因子验证（高级版）且验证方式是短信验证码时，
              能登录控制台的账号不能用手机号码找回，邮箱找回不受影响；验证方式是动态口令时没有这个限制；
            - “用户已禁用”：账号的状态不是正常（已锁定、未激活、已注销），不能重置密码，由管理员先把状态改回正常；
            - “新密码不能与当前密码相同”；“请使用以前未用过的密码”（强制密码历史，标准版）。这两项在验证码核对通过之后才检查，
              验证码已经用掉，换一个密码时要重新获取验证码；
            - 邮箱、手机号码都没写：`Email and mobile cannot be empty at the same time`。

            验证码核对通过即作废，之后再失败要重新获取。重置成功后记入登录日志（类型为“修改密码”），登录失败次数清零，“须改密”标记清除，
            这个账号此前签发的访问令牌和刷新令牌全部失效。
            不检查密码最短使用天数。见[会员注册与会员中心](https://docs.ujcms.com/users/member.html#_3-3-找回密码)的“找回密码”一节。

            ## 接口调用示例

            ### 主题模板里用手机号码重置

            `mobileMessageId` 是发送短信验证码时返回的 `result.shortMessageId`；页面要加载 SM2 加密的脚本，见“会员注册”接口的示例。

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function resetPassword(mobile, mobileMessageId, code, newPassword) {
                await window.fetchCsrf();
                await window.request('PUT', '${api}/reset-password', {
                  mobile: mobile,
                  mobileMessageId: mobileMessageId,
                  mobileMessageValue: code,
                  password: await window.sm2Encrypt(newPassword),
                });
                window.displaySuccess('密码已重置，请重新登录');
              }
            </script>
            ```

            ### App 用邮箱重置

            ```js
            const response = await fetch('/api/reset-password', {
              method: 'PUT',
              headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify({
                email: 'zhangsan@example.com',
                emailMessageId: '1876543210987654321', // 发送邮件验证码时返回的 shortMessageId
                emailMessageValue: '386521',
                password: await encryptPassword(newPassword),
              }),
            });
            if (!response.ok) throw new Error((await response.json()).message);
            ```
            """)
    @PutMapping({API + "/reset-password", FRONTEND_API + "/reset-password"})
    public ResponseEntity<Responses.Body> resetPassword(
            @RequestBody @Valid ResetPasswordParams params, HttpServletRequest request) {
        Config config = configService.getUnique();
        // 先校验新密码，再核对验证码：验证码核对成功即被用掉，密码不合规时不该白白作废
        String password = Secures.sm2Decrypt(params.password, props.getClientSm2PrivateKey());
        PasswordService.validatePolicy(password, config.getSecurity());
        User user;
        if (StringUtils.isNotBlank(params.email)) {
            if (!shortMessageService.validateCode(params.emailMessageId, params.email,
                    params.emailMessageValue, config.getEmail().getCodeExpires(), ShortMessage.USAGE_RESET_PASSWORD)) {
                throw new Http400Exception("error.emailMessageIncorrect");
            }
            // 验证码核对通过才告知邮箱未注册：能走到这里的人已经掌握了这个邮箱
            user = Optional.ofNullable(userService.selectByEmail(params.email)).orElseThrow(() ->
                    new Http400Exception("error.emailNotExist"));
        } else if (StringUtils.isNotBlank(params.mobile)) {
            if (!shortMessageService.validateCode(params.mobileMessageId, params.mobile,
                    params.mobileMessageValue, config.getSms().getCodeExpires(), ShortMessage.USAGE_RESET_PASSWORD)) {
                throw new Http400Exception("error.mobileMessageIncorrect");
            }
            user = Optional.ofNullable(userService.selectByMobile(params.mobile)).orElseThrow(() ->
                    new Http400Exception("error.mobileNotExist"));
            // 开启短信双因子认证后，后台账号不能经短信自助找回密码：否则只要控制了手机，就能先重置口令、再通过短信验证码，
            // 两个因子退化为一个。这类账号由管理员重置密码；邮件找回与第二因子不是同一通道，不受影响。
            // 第二因子是动态口令时，短信与它不是同一通道，同样不受影响
            if (twoFactorGuard.usesSms(config.getSecurity()) && user.hasBackendAccess()) {
                throw new Http400Exception("error.resetPasswordRequiresAdmin");
            }
        } else {
            throw new Http400Exception("Email and mobile cannot be empty at the same time");
        }
        // 以下与凭原密码改密同一套规则。验证码已经核对通过（提交的人掌握着这个邮箱、号码），答复确切的原因不构成试探
        if (props.isDemo() && DEMO_USER_ID == user.getId()) {
            throw new Http400Exception("error.demoUserForbidden");
        }
        // 被锁定、注销、未激活的账号不能在这里换口令：换了也登录不了，还会结束它在各处的登录
        if (user.isDisabled()) {
            throw new Http400Exception("error.userDisabled");
        }
        // 不能与当前口令、最近用过的口令相同：否则“历史密码”的限制走一遍找回密码就绕过去了
        PasswordService.PolicyViolation reuse = passwordService.checkReuse(user, password, config.getSecurity());
        if (reuse != null) {
            throw reuse.toException();
        }
        userService.updatePassword(user, user.getExt(), password);
        // 与凭原密码改密一样留下记录：否则账号的密码被人凭验证码换掉，登录日志里查不到是什么时候、从哪个 IP 换的
        loginLogService.updatePasswordSuccess(user.getId(), user.getUsername(),
                Servlets.getRemoteAddr(request, props.getIpProxyDepth()));
        return Responses.ok();
    }

    @Schema(name = "PasswordController.ResetPasswordParams", description = "重置密码参数")
    public static class ResetPasswordParams {
        @Schema(description = "新密码，SM2 加密")
        @NotBlank
        public String password;
        @Schema(description = "邮箱地址。用邮箱找回时写，与 `mobile` 都写时按邮箱找回")
        public String email;
        @Schema(description = "邮件验证码的ID，即发送邮件验证码时返回的 `shortMessageId`")
        public Long emailMessageId;
        @Schema(description = "收到的邮件验证码")
        public String emailMessageValue;
        @Schema(description = "手机号码。用手机号码找回时写")
        public String mobile;
        @Schema(description = "短信验证码的ID，即发送短信验证码时返回的 `shortMessageId`")
        public Long mobileMessageId;
        @Schema(description = "收到的短信验证码")
        public String mobileMessageValue;
    }
}
