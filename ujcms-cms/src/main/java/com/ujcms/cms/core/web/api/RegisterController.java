package com.ujcms.cms.core.web.api;

import com.ujcms.cms.core.component.PasswordService;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.Group;
import com.ujcms.cms.core.domain.Org;
import com.ujcms.cms.core.domain.ShortMessage;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.ShortMessageService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.captcha.CaptchaTokenService;
import com.ujcms.common.security.Secures;
import com.ujcms.common.web.Entities;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Responses.Body;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http404Exception;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.hibernate.validator.constraints.Length;
import org.springframework.http.ResponseEntity;
import org.jspecify.annotations.NonNull;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

import java.util.Collections;
import java.util.regex.Pattern;

import static com.ujcms.cms.core.domain.Config.Register.*;
import static com.ujcms.cms.core.domain.User.STATUS_ENABLED;
import static com.ujcms.cms.core.domain.User.STATUS_UNACTIVATED;
import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 注册 Controller
 *
 * @author PONY
 */
@Tag(name = "注册接口", description = "会员注册。没有对应的模板标签；默认主题的注册页 `/register` 调用它，人机验证、短信和邮件验证码由验证码接口、短信接口提供。")
@RestController
@RequestMapping({API + "/register", FRONTEND_API + "/register"})
public class RegisterController {
    private final CaptchaTokenService captchaTokenService;
    private final ShortMessageService shortMessageService;
    private final UserService userService;
    private final ConfigService configService;
    private final Props props;

    public RegisterController(CaptchaTokenService captchaTokenService, ShortMessageService shortMessageService,
                              UserService userService, ConfigService configService, Props props) {
        this.captchaTokenService = captchaTokenService;
        this.shortMessageService = shortMessageService;
        this.userService = userService;
        this.configService = configService;
        this.props = props;
    }

    @Operation(summary = "会员注册。按注册设置的验证方式新建会员账号", description = """
            新建一个会员账号，默认主题的注册页 `/register` 用它提交。注册在 **配置 → 全局设置 › 注册设置** 里开启，
            见[会员注册与会员中心](https://docs.ujcms.com/users/member.html#一、开启会员注册)的“开启会员注册”一节。页面可以先从
            [`GET /api/env/config`](https://docs.ujcms.com/api-docs/get-env-config.html) 读出 `register`（`enabled`、`verifyMode`、`usernameMinLength`、
            `usernameMaxLength`、`usernameRegex`）和 `security`（`passwordMinLength`、`passwordMaxLength`、`passwordPattern`），提交前在页面上提示。

            匿名可以调用。请求体是 JSON，除 `username`、`password` 外，按注册设置的验证方式 `verifyMode` 填写：

            | `verifyMode` | 验证方式 | 还要填 |
            |---|---|---|
            | `1` | 不验证 | `captcha`、`captchaToken`：人机验证，每次都要可见的题，见“[获取验证码题目](https://docs.ujcms.com/api-docs/get-captcha.html)” |
            | `2` | 人工验证 | 同上 |
            | `3` | 邮箱地址验证 | `email`、`emailMessageId`、`emailMessageValue`：先用“[发送邮件验证码](https://docs.ujcms.com/api-docs/post-sms-email.html)”接口发送，`usage` 为 `1` |
            | `4` | 手机号码验证 | `mobile`、`mobileMessageId`、`mobileMessageValue`：先用“[发送短信验证码](https://docs.ujcms.com/api-docs/post-sms-mobile.html)”接口发送，`usage` 为 `1` |

            - `password` 是 SM2 加密后的密码，加密的写法见“[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口。
            - 还可以带 `nickname`、`realName`、`gender`（`0` 保密、`1` 男、`2` 女，不写为 `1`）、`birthday`、`location`、`bio`；请求体里的其它字段不读。
              验证方式为不验证、人工验证时不收 `email`、`mobile`。
            - 新会员属于用户组“普通组”和组织“前台组织”，没有角色，不能进入控制台。

            返回值：

            - 成功：HTTP 200，`status` 为 `0`。人工验证时 `status` 为 `100`、`message` 为“注册成功，等待管理员审核”，账号为“未激活”，管理员激活后才能登录，
              见[会员注册与会员中心](https://docs.ujcms.com/users/member.html#四、人工验证的会员怎样激活)的“人工验证的会员怎样激活”一节。
            - 注册接口不登录。前后端分离的客户端注册成功后接着调用登录接口，默认主题提交登录表单。
            - 注册未开启：HTTP 404，`message` 为“用户注册未开启”。
            - 其它失败为 HTTP 400，`message` 为原因，按检查的先后：用户名长度不在“用户名最小长度”～“用户名最大长度”之间，如“用户名长度应为 4～12 个字符”；
              用户名不符合“用户名正则表达式”，`message` 为英文的 `username '…' not matches pattern: …`；“用户名已存在”；
              密码不符合安全设置，如“密码长度须为 8-64 个字符”“密码中必须包含字母、数字”；“图片验证码不正确”；
              “邮件验证码不正确”“手机验证码不正确”；“邮箱地址已被注册”“手机号码已被注册”。

            用户名、密码先于验证码检查：用户名重复、密码太短时，人机验证的题和收到的验证码都没有用掉，改正后可以接着提交。
            验证码核对通过即作废，之后再失败（邮箱、手机号码已被注册）要重新获取。人机验证的题不论对错，提交一次就作废。

            ## 接口调用示例

            ### 主题模板里注册（不验证、人工验证）

            页面套用默认主题的布局（提供 `window.fetchCsrf`、`window.request`），并加载 SM2 加密的脚本（提供 `window.sm2Encrypt`）和人机验证组件：

            ```freemarker
            <script src="${assets}/vendor/sm-crypto/dist/sm2.js?v=${v}" defer></script>
            <script src="${assets}/js/auth.js?v=${v}" defer></script>
            <script src="${ctx}/static/captcha.js?v=${v}" data-lang="zh" defer></script>

            <form id="register-form">
              <input name="username" required minlength="${config.register.usernameMinLength?c}" maxlength="${config.register.usernameMaxLength?c}">
              <input name="password" type="password" required>
              <div id="register-captcha" data-captcha></div>
              <button type="submit">注册</button>
            </form>

            <script nonce="${csp_nonce!''}">
              document.addEventListener('DOMContentLoaded', function () {
                var form = document.getElementById('register-form');
                // 弹层模式：点“注册”时才出题
                var cap = window.UjcmsCaptcha.mount('#register-captcha', { api: '${api}', popup: true });
                form.addEventListener('submit', async function (event) {
                  event.preventDefault();
                  try {
                    var answer = await cap.answer();
                    await window.fetchCsrf();
                    var res = await window.request('POST', '${api}/register', {
                      username: form.elements.username.value,
                      password: await window.sm2Encrypt(form.elements.password.value),
                      captcha: answer.captcha,
                      captchaToken: answer.captchaToken,
                    });
                    window.displaySuccess(res.status === 100 ? res.message : '注册成功，请登录');
                  } catch (e) {
                    window.displayAlert(e.message);
                    cap.refresh();
                  }
                });
              });
            </script>
            ```

            `window.request` 遇到 HTTP 400、404 时抛出错误，错误信息就是 `message`。

            ### App 用手机号码注册

            `encryptPassword` 见“登录”接口的示例。

            ```js
            // 1. 发送短信验证码，usage 1 为注册；captcha、captchaToken 是用户答完的人机验证题
            const sent = await fetch('/api/sms/mobile', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify({ receiver: '13800138000', usage: 1, captcha, captchaToken }),
            }).then((r) => r.json());
            if (sent.status !== 0) throw new Error(sent.message);

            // 2. 用户填入收到的验证码后注册
            const response = await fetch('/api/register', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify({
                username: 'zhangsan',
                password: await encryptPassword('明文密码'),
                mobile: '13800138000',
                mobileMessageId: sent.result.shortMessageId,
                mobileMessageValue: '386521',
              }),
            });
            const data = await response.json();
            if (!response.ok) throw new Error(data.message); // 400、404
            if (data.status === 100) {
              alert(data.message); // 注册成功，等待管理员审核
            } else {
              // 注册成功，接着调用登录接口
            }
            ```

            ## 注意事项

            - 用户名是否已被使用可以在提交前用“[用户名是否可用](https://docs.ujcms.com/api-docs/get-user-username-not-exist.html)”接口检查；
              手机号码、邮箱地址没有这样的接口，已被使用的在核对验证码之后才提示。
            """)
    @PostMapping
    public ResponseEntity<Body> register(@RequestBody @Valid RegisterParams params, HttpServletRequest request) {
        Config config = configService.getUnique();
        Config.Register register = config.getRegister();
        if (!register.isEnabled()) {
            throw new Http404Exception("error.registerNotEnabled");
        }
        // 用户名的格式与重复先于人机验证报出：用户名是访客自己选定的公开标识（匿名预检 /api/user/username-not-exist
        // 本就存在），先报不泄露任何信息，还省得一个重复用户名白白消耗一次验证码或短信。
        validateUsername(params.getUsername(), register);
        // 先校验密码，再核对验证码：验证码核对成功即被用掉
        String password = Secures.sm2Decrypt(params.getPassword(), props.getClientSm2PrivateKey());
        PasswordService.validatePolicy(password, config.getSecurity());
        int verifyMode = register.getVerifyMode();
        User user = new User();
        Entities.copyIncludes(params, user, "username", "nickname", "realName", "gender", "birthday",
                "location", "bio");
        // 手机号 / 邮箱是否已注册只在验证码通过之后才查、才报（backend-authorization §3）：验证码由该号码 / 地址的
        // 持有者收取，重复的答案只会回到持有者手里，这里才不是账号枚举口子。不验证 / 人工验证模式不收手机号与邮箱
        // （下方不写入），也就无从重复，连查都不查。
        switch (verifyMode) {
            case VERIFY_MODE_NONE:
            case VERIFY_MODE_MANUAL:
                // 验证码是否正确
                if (!captchaTokenService.validateCaptcha(params.captchaToken, params.captcha)) {
                    throw new Http400Exception("error.captchaIncorrect");
                }
                break;
            case VERIFY_MODE_EMAIL:
                if (!shortMessageService.validateCode(params.emailMessageId, params.getEmail(),
                        params.emailMessageValue, config.getEmail().getCodeExpires(), ShortMessage.USAGE_REGISTER)) {
                    throw new Http400Exception("error.emailMessageIncorrect");
                }
                if (userService.selectByEmail(params.getEmail()) != null) {
                    throw new Http400Exception("error.emailExist");
                }
                user.setEmail(params.getEmail());
                break;
            case VERIFY_MODE_MOBILE:
                if (!shortMessageService.validateCode(params.mobileMessageId, params.getMobile(),
                        params.mobileMessageValue, config.getSms().getCodeExpires(), ShortMessage.USAGE_REGISTER)) {
                    throw new Http400Exception("error.mobileMessageIncorrect");
                }
                if (userService.selectByMobile(params.getMobile()) != null) {
                    throw new Http400Exception("error.mobileExist");
                }
                user.setMobile(params.getMobile());
                break;
            default:
                throw new IllegalStateException("Registration verify mode is illegal: " + verifyMode);
        }
        user.setStatus(verifyMode == VERIFY_MODE_MANUAL ? STATUS_UNACTIVATED : STATUS_ENABLED);
        user.setGroupId(Group.MEMBER_GROUP_ID);
        user.setOrgId(Org.MEMBER_ORG_ID);
        user.setType(User.TYPE_MEMBER);
        userService.insert(user, user.getExt(), Collections.emptyList());
        userService.updatePassword(user, user.getExt(), password);
        if (verifyMode == VERIFY_MODE_MANUAL) {
            return Responses.status(100, request, "register.waitForReview");
        }
        return Responses.ok();
    }

    private void validateUsername(String username, Config.Register register) {
        register.requireUsernameLength(username);
        if (!Pattern.matches(register.getUsernameRegex(), username)) {
            throw new Http400Exception(String.format("username '%s' not matches pattern: %s",
                    username, register.getUsernameRegex()));
        }
        if (userService.selectByUsername(username) != null) {
            throw new Http400Exception("error.usernameExist");
        }
    }

    @Schema(name = "RegisterController.RegisterParams", description = "注册参数")
    public static class RegisterParams extends User {
        private static final long serialVersionUID = 1L;
        @Schema(description = "人机验证的题目令牌。验证方式为不验证、人工验证时必填")
        public String captchaToken;
        @Schema(description = "人机验证的答案。验证方式为不验证、人工验证时必填")
        public String captcha;
        @Schema(description = "邮件验证码的ID，即发送邮件验证码时返回的 `shortMessageId`。验证方式为邮箱地址验证时必填")
        public Long emailMessageId;
        @Schema(description = "收到的邮件验证码。验证方式为邮箱地址验证时必填")
        public String emailMessageValue;
        @Schema(description = "短信验证码的ID，即发送短信验证码时返回的 `shortMessageId`。验证方式为手机号码验证时必填")
        public Long mobileMessageId;
        @Schema(description = "收到的短信验证码。验证方式为手机号码验证时必填")
        public String mobileMessageValue;

        @Schema(description = "SM2 加密后的密码（Base64），不能提交明文")
        @Length(max = 1000)
        @NotBlank
        private String password;

        @NonNull
        @Override
        public String getPassword() {
            return this.password;
        }

        @Override
        public void setPassword(String password) {
            this.password = password;
        }
    }
}
