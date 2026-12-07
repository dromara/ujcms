package com.ujcms.cms.core.web.api;

import com.ujcms.cms.core.component.LoginThrottle;
import com.ujcms.cms.core.component.PasswordService;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.LoginLog;
import com.ujcms.cms.core.domain.ShortMessage;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.TwoFactorGuard;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.ShortMessageService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.file.FileHandler;
import com.ujcms.common.security.Secures;
import com.ujcms.common.web.PathResolver;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Servlets;
import com.ujcms.common.web.Responses.Body;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.lang3.StringUtils;
import org.hibernate.validator.constraints.Length;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.time.OffsetDateTime;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import static com.ujcms.cms.core.support.Constants.DEMO_USER_ID;
import static com.ujcms.cms.core.support.ErrorConstants.DEMO_USER_FORBIDDEN;
import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;
import static com.ujcms.common.web.Uploads.AVATAR_TYPE;

/**
 * 会员设置 Controller
 *
 * @author PONY
 */
@Tag(name = "会员设置接口", description = "会员修改自己的资料、头像、邮箱、手机号码和注销账号，都要登录。没有对应的模板标签；默认主题会员中心的“基本设置”“头像设置”“账号设置”调用它们。")
@RestController
@RequestMapping({API + "/settings", FRONTEND_API + "/settings"})
public class SettingsController {
    private final ShortMessageService shortMessageService;
    private final ConfigService configService;
    private final UserService userService;
    private final PasswordService passwordService;
    private final LoginThrottle loginThrottle;
    private final LoginLogService loginLogService;
    private final PathResolver pathResolver;
    private final Props props;
    private final TwoFactorGuard twoFactorGuard;

    public SettingsController(ShortMessageService shortMessageService, ConfigService configService,
                              UserService userService, PasswordService passwordService, LoginThrottle loginThrottle,
                              LoginLogService loginLogService, PathResolver pathResolver, Props props,
                              TwoFactorGuard twoFactorGuard) {
        this.twoFactorGuard = twoFactorGuard;
        this.shortMessageService = shortMessageService;
        this.configService = configService;
        this.userService = userService;
        this.passwordService = passwordService;
        this.loginThrottle = loginThrottle;
        this.loginLogService = loginLogService;
        this.pathResolver = pathResolver;
        this.props = props;
    }

    @Operation(summary = "修改个人资料。需登录。修改昵称、性别、简介等资料", description = """
            修改当前登录会员的昵称 `nickname`、真实姓名 `realName`、性别 `gender`（`0` 保密、`1` 男、`2` 女）、出生日期 `birthday`、
            居住地 `location`、自我介绍 `bio`。默认主题会员中心的 **基本设置** 用它保存。

            需要登录：未登录返回 401。请求体只读这六项；用户名、邮箱、手机号码、头像等写了也不改。成功时 HTTP 200、`status` 为 `0`。

            - 六项一起覆盖：`gender` 以外，请求体里没有的项、`null` 和空字符串都把这一项清空；`gender` 没写或为 `null` 时不改。
              只改一项时，先用“[当前登录会员信息](https://docs.ujcms.com/api-docs/get-user-me.html)”接口取出原值，一起提交。
            - `gender` 只能是 `0`、`1`、`2`；`birthday` 写成带时区的日期时间，如 `2000-05-01T00:00:00Z`。
            - 字段的长度上限：昵称、真实姓名 50 个字符，居住地 200，自我介绍 1000。超长或 `gender` 写了其它值时返回 400，什么也不改。

            ## 接口调用示例

            主题模板里的写法，`user` 是当前登录的用户：

            ```freemarker
            <form id="profile-form">
              <input name="nickname" value="${user.nickname!}" maxlength="50">
              <input name="realName" value="${user.realName!}" maxlength="50">
              <select name="gender">
                <option value="0"[#if user.gender == 0] selected[/#if]>保密</option>
                <option value="1"[#if user.gender == 1] selected[/#if]>男</option>
                <option value="2"[#if user.gender == 2] selected[/#if]>女</option>
              </select>
              <input name="birthday" type="date" value="[#if user.birthday??]${format(user.birthday, 'yyyy-MM-dd')}[/#if]">
              <input name="location" value="${user.location!}">
              <textarea name="bio">${user.bio!}</textarea>
              <button type="submit">保存</button>
            </form>
            <script nonce="${csp_nonce!''}">
              document.getElementById('profile-form').addEventListener('submit', async function (event) {
                event.preventDefault();
                var f = event.target.elements;
                try {
                  await window.fetchCsrf();
                  await window.request('PUT', '${api}/settings/profile', {
                    nickname: f.nickname.value || null,
                    realName: f.realName.value || null,
                    gender: parseInt(f.gender.value, 10),
                    birthday: f.birthday.value ? f.birthday.value + 'T00:00:00Z' : null,
                    location: f.location.value || null,
                    bio: f.bio.value || null,
                  });
                  window.displaySuccess('保存成功');
                } catch (e) {
                  window.displayAlert(e.message);
                }
              });
            </script>
            ```

            App 调用 `PUT /api/settings/profile`，请求头带 `Authorization: Bearer <访问令牌>`，请求体同上。
            """)
    @PreAuthorize("isAuthenticated()")
    @PutMapping("/profile")
    public ResponseEntity<Body> updateProfile(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "个人资料：nickname、realName、gender、birthday、location、bio 六项。gender 以外没写的项被清空")
            @RequestBody @Valid ProfileParams params, HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        if (props.isDemo() && DEMO_USER_ID == user.getId()) {
            return Responses.failure(request, DEMO_USER_FORBIDDEN);
        }
        user.setNickname(StringUtils.trimToNull(params.nickname));
        user.setRealName(StringUtils.trimToNull(params.realName));
        // 性别不能为空：没写时保持原值，不落到实体的默认值（男）
        if (params.gender != null) {
            user.setGender(params.gender);
        }
        user.setBirthday(params.birthday);
        user.setLocation(StringUtils.trimToNull(params.location));
        user.setBio(StringUtils.trimToNull(params.bio));
        userService.update(user, user.getExt());
        return Responses.ok();
    }

    @Operation(summary = "修改头像。需登录。把裁剪好的图片设为头像", description = """
            头像设置的最后一步：把“[裁剪头像](https://docs.ujcms.com/api-docs/post-upload-avatar-crop.html)”接口生成的图片设为当前登录会员的头像。
            默认主题会员中心的 **头像设置** 依次调用“[上传头像](https://docs.ujcms.com/api-docs/post-upload-avatar-upload.html)”“裁剪头像”和本接口。

            需要登录：未登录返回 401。请求体 `{image}`：裁剪接口返回的 `url` 的文件名部分，即最后一个 `/` 之后的部分，如 `20261119153012345_k3j9x2m8q1ab.jpg`。
            只能是“主名.扩展名”的形式（字母、数字、下划线），带路径或其它字符时返回 HTTP 400。接口把头像设为当前会员头像目录 `/avatar/{用户ID}/` 下的这个文件，
            不检查文件是否存在。成功时 HTTP 200、`status` 为 `0`。

            设好后，用户的 `avatar` 是裁剪前的原图（复制出来的那份），`largeAvatar`、`mediumAvatar`、`smallAvatar` 是裁剪出的三种尺寸，
            见[会员注册与会员中心](https://docs.ujcms.com/users/member.html#_1-2-头像尺寸与默认头像)的“头像尺寸与默认头像”一节。

            ## 接口调用示例

            ### 主题模板里上传、裁剪、设为头像

            三步连起来的写法。这里裁剪取图片中间的正方形，实际页面让用户选取范围（默认主题用 Cropper.js，传它给出的 `x`、`y`、`width`、`height`）：

            ```freemarker
            <input type="file" id="avatar-file" accept="${config.upload.imageInputAccept}">
            <script nonce="${csp_nonce!''}">
              document.getElementById('avatar-file').addEventListener('change', async function (event) {
                var file = event.target.files[0];
                if (!file) return;
                try {
                  var csrf = await window.fetchCsrf();
                  // 1. 上传原图：multipart，文件放在字段 file 里，不能用 JSON 版的 window.request
                  var formData = new FormData();
                  formData.append('file', file);
                  var res = await fetch('${api}/upload/avatar-upload', {
                    method: 'POST',
                    credentials: 'include',
                    headers: { [csrf.headerName]: csrf.token },
                    body: formData,
                  });
                  var uploaded = await res.json();
                  if (!res.ok) throw new Error(uploaded.message || '上传失败');
                  // 2. 裁剪：x、y、width、height 是原图上的像素
                  var img = await createImageBitmap(file);
                  var side = Math.min(img.width, img.height);
                  var cropped = await window.request('POST', '${api}/upload/avatar-crop', {
                    url: uploaded.url,
                    x: Math.floor((img.width - side) / 2),
                    y: Math.floor((img.height - side) / 2),
                    width: side,
                    height: side,
                  });
                  // 3. 设为头像：只传文件名
                  await window.request('PUT', '${api}/settings/avatar', {
                    image: cropped.url.substring(cropped.url.lastIndexOf('/') + 1),
                  });
                  window.displaySuccess('头像更新成功');
                } catch (e) {
                  window.displayAlert(e.message);
                }
              });
            </script>
            ```

            ### App

            ```js
            const auth = { Authorization: `Bearer ${accessToken}` };
            const form = new FormData();
            form.append('file', file);
            const uploaded = await fetch('/api/upload/avatar-upload', { method: 'POST', headers: auth, body: form }).then((r) => r.json());
            const cropped = await fetch('/api/upload/avatar-crop', {
              method: 'POST',
              headers: { ...auth, 'Content-Type': 'application/json' },
              body: JSON.stringify({ url: uploaded.url, x: 0, y: 0, width: 512, height: 512 }),
            }).then((r) => r.json());
            await fetch('/api/settings/avatar', {
              method: 'PUT',
              headers: { ...auth, 'Content-Type': 'application/json' },
              body: JSON.stringify({ image: cropped.url.split('/').pop() }),
            });
            ```
            """)
    @PreAuthorize("isAuthenticated()")
    @PutMapping("/avatar")
    public ResponseEntity<Body> updateAvatar(@RequestBody @Valid AvatarParams params, HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        if (props.isDemo() && DEMO_USER_ID == user.getId()) {
            return Responses.failure(request, DEMO_USER_FORBIDDEN);
        }
        Config config = configService.getUnique();
        FileHandler fileHandler = config.getUploadStorage().getFileHandler(pathResolver);
        String url = fileHandler.getDisplayPrefix() + "/" + AVATAR_TYPE + "/" + user.getId() + "/" + params.image;
        user.setAvatar(url);
        userService.update(user);
        return Responses.ok();
    }

    @Operation(summary = "修改邮箱。需登录。凭邮件验证码更换邮箱地址", description = """
            给当前登录的会员登记或更换邮箱地址。新邮箱要先收到验证码：用“[发送邮件验证码](https://docs.ujcms.com/api-docs/post-sms-email.html)”接口发送，
            `usage` 为 `6`（修改邮箱地址），再把 `email`、`emailMessageId`（发送时返回的 `shortMessageId`）、`emailMessageValue` 和当前密码 `password`
            一起提交。默认主题会员中心的 **账号设置 › 修改邮箱** 用它。

            需要登录：未登录返回 401。`password` 是 SM2 加密后的当前密码，加密的写法见“[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口；
            没有设置过密码的账号（第三方登录注册的）可以不写。

            返回 HTTP 200 和响应对象，`status` 为 `0` 成功，`-1` 失败，`message` 为原因，按检查的先后：

            - “用户登录失败次数超过限制次数”：账号因输错密码被暂时锁定；
            - 没写密码：`password cannot be null`；
            - “IP登录失败次数超过限制次数”“图片验证码不正确”：核对密码与登录共用同一 IP 的失败次数，达到安全设置的“IP验证码次数”后要带人机验证
              （`captchaToken`、`captcha`，用法见“[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口），达到“IP最大尝试次数”后被拒绝；
            - 密码不对：“用户名或密码错误”，安全设置填了“用户允许尝试次数”时为“密码不正确，还有 N 次机会”，计入账号和 IP 的登录失败次数，并记入登录日志；
            - “邮箱地址已被注册”：已被别的账号使用，这时验证码不作废，换一个邮箱重新获取验证码即可；
            - “邮件验证码不正确”：验证码错误、过期、已用过、输错 3 次作废，或者与发送时的邮箱不同。

            改好的邮箱可以用来找回密码。

            ## 接口调用示例

            主题模板里的写法，页面要加载 SM2 加密的脚本，见“会员注册”接口的示例：

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function updateEmail(email, emailMessageId, code, password) {
                await window.fetchCsrf();
                var body = { email: email, emailMessageId: emailMessageId, emailMessageValue: code };
                [#if user.hasPassword]
                body.password = await window.sm2Encrypt(password);
                [/#if]
                await window.request('PUT', '${api}/settings/email', body);
                window.displaySuccess('邮箱已更新');
              }
            </script>
            ```

            `window.request` 在 `status` 为 `-1` 时抛出错误，错误信息就是 `message`。
            """)
    @PreAuthorize("isAuthenticated()")
    @PutMapping("/email")
    public ResponseEntity<Body> updateEmail(@RequestBody EmailParams params, HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        if (props.isDemo() && DEMO_USER_ID == user.getId()) {
            return Responses.failure(request, DEMO_USER_FORBIDDEN);
        }
        Config config = configService.getUnique();
        Config.Security securityConfig = config.getSecurity();
        // 用户登录是否超过尝试次数
        if (user.isExcessiveAttempts(securityConfig.getUserMaxAttempts(), securityConfig.getUserLockMinutes())) {
            return Responses.failure(request, "error.userExcessiveAttempts");
        }
        ResponseEntity<Body> failure = validatePassword(params.password, params.captchaToken, params.captcha, user,
                securityConfig, request);
        if (failure != null) {
            return failure;
        }
        // 已被其它账号使用：在校验验证码之前说明原因，不消耗验证码（否则唯一约束只报“数据已存在”）
        User emailOwner = userService.selectByEmail(params.email);
        if (emailOwner != null && !emailOwner.getId().equals(user.getId())) {
            return Responses.failure(request, "error.emailExist");
        }
        if (!shortMessageService.validateCode(params.emailMessageId, params.email, params.emailMessageValue,
                config.getEmail().getCodeExpires(), ShortMessage.USAGE_MODIFY_EMAIL)) {
            return Responses.failure(request, "error.emailMessageIncorrect");
        }
        user.setEmail(params.email);
        userService.update(user);
        return Responses.ok();
    }

    @Operation(summary = "修改手机号码。需登录。凭短信验证码更换手机号码", description = """
            给当前登录的会员登记或更换手机号码。新号码要先收到验证码：用“[发送短信验证码](https://docs.ujcms.com/api-docs/post-sms-mobile.html)”接口发送，
            `usage` 为 `5`（修改手机号码），再把 `mobile`、`mobileMessageId`（发送时返回的 `shortMessageId`）、`mobileMessageValue` 和当前密码 `password`
            一起提交。默认主题会员中心的 **账号设置 › 修改手机号** 用它。

            需要登录：未登录返回 401。`password` 是 SM2 加密后的当前密码，加密的写法见“[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口；
            没有设置过密码的账号（第三方登录注册的）可以不写。

            返回 HTTP 200 和响应对象，`status` 为 `0` 成功，`-1` 失败，`message` 为原因，按检查的先后：

            - “已开启短信双因子认证，后台账号不能自行更换手机号码，请联系管理员修改”：开启了双因子验证（高级版）且验证方式是短信验证码时，
              能登录控制台的账号不能在这里换号码，由管理员在 **用户 → 用户管理** 修改；验证方式是动态口令时没有这个限制；
            - “用户登录失败次数超过限制次数”：账号因输错密码被暂时锁定；
            - 没写密码：`password cannot be null`；
            - “IP登录失败次数超过限制次数”“图片验证码不正确”：核对密码与登录共用同一 IP 的失败次数，达到安全设置的“IP验证码次数”后要带人机验证
              （`captchaToken`、`captcha`，用法见“[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口），达到“IP最大尝试次数”后被拒绝；
            - 密码不对：“用户名或密码错误”，安全设置填了“用户允许尝试次数”时为“密码不正确，还有 N 次机会”，计入账号和 IP 的登录失败次数，并记入登录日志；
            - “手机号码已被注册”：已被别的账号使用，这时验证码不作废，换一个号码重新获取验证码即可；
            - “手机验证码不正确”：验证码错误、过期、已用过、输错 3 次作废，或者与发送时的号码不同。

            改好的号码可以用来找回密码；开启双因子验证（短信验证码）后，后台用户的登录验证码也发往登记的号码。

            ## 接口调用示例

            App 的写法，`encryptPassword` 见“登录”接口的示例：

            ```js
            const data = await fetch('/api/settings/mobile', {
              method: 'PUT',
              headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${accessToken}` },
              body: JSON.stringify({
                mobile: '13800138000',
                mobileMessageId: shortMessageId, // 发送短信验证码时返回
                mobileMessageValue: '386521',
                password: await encryptPassword(password), // 没有设置过密码的账号不写
              }),
            }).then((r) => r.json());
            if (data.status !== 0) alert(data.message);
            ```

            主题模板里的写法与“修改邮箱”接口相同，地址换成 `${api}/settings/mobile`。
            """)
    @PreAuthorize("isAuthenticated()")
    @PutMapping("/mobile")
    public ResponseEntity<Body> updateMobile(@RequestBody MobileParams params, HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        if (props.isDemo() && DEMO_USER_ID == user.getId()) {
            return Responses.failure(request, DEMO_USER_FORBIDDEN);
        }
        Config config = configService.getUnique();
        Config.Security securityConfig = config.getSecurity();
        // 开启短信双因子认证后，后台账号不能在这里换绑手机：手机号码是第二因子的通道，只凭口令和新号码的验证码就能换绑，
        // 拿到口令的人把号码换成自己的，两个因子就退化为一个。这类账号由管理员在用户管理里修改。
        // 第二因子是动态口令时手机号码不是它的通道，不受限制
        if (twoFactorGuard.usesSms(securityConfig) && user.hasBackendAccess()) {
            return Responses.failure(request, "error.changeMobileRequiresAdmin");
        }
        // 用户登录是否超过尝试次数
        if (user.isExcessiveAttempts(securityConfig.getUserMaxAttempts(), securityConfig.getUserLockMinutes())) {
            return Responses.failure(request, "error.userExcessiveAttempts");
        }
        ResponseEntity<Body> failure = validatePassword(params.password, params.captchaToken, params.captcha, user,
                securityConfig, request);
        if (failure != null) {
            return failure;
        }
        // 已被其它账号使用：在校验验证码之前说明原因，不消耗验证码
        User mobileOwner = userService.selectByMobile(params.mobile);
        if (mobileOwner != null && !mobileOwner.getId().equals(user.getId())) {
            return Responses.failure(request, "error.mobileExist");
        }
        if (!shortMessageService.validateCode(params.mobileMessageId, params.mobile, params.mobileMessageValue,
                config.getSms().getCodeExpires(), ShortMessage.USAGE_MODIFY_MOBILE)) {
            return Responses.failure(request, "error.mobileMessageIncorrect");
        }
        user.setMobile(params.mobile);
        userService.update(user);
        return Responses.ok();
    }

    /**
     * 会员自助注销账号。
     */
    @Operation(summary = "注销账号。需登录。注销当前会员账号，不能恢复", description = """
            当前登录的会员自助注销账号，注销后不能恢复。默认主题会员中心 **账号设置** 最下方的 **注销账号** 用它。

            需要登录：未登录返回 401。请求体 `{password}`：SM2 加密后的当前密码，加密的写法见“[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口；
            没有设置过密码的账号（第三方登录注册的）提交空对象 `{}`。请求体不能省略，省略时返回 HTTP 400。

            返回 HTTP 200 和响应对象，`status` 为 `0` 成功，`-1` 失败，`message` 为原因：

            - “管理员账号不能自助注销，请联系管理员处理”：只有前台注册的会员能自助注销，分配了角色的账号、在控制台新增或导入的账号由管理员处理；
            - “用户登录失败次数超过限制次数”：账号因输错密码被暂时锁定；
            - 没写密码：`password cannot be null`；
            - “IP登录失败次数超过限制次数”“图片验证码不正确”：核对密码与登录共用同一 IP 的失败次数，达到安全设置的“IP验证码次数”后要带人机验证
              （`captchaToken`、`captcha`，用法见“[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口），达到“IP最大尝试次数”后被拒绝；
            - 密码不对：“用户名或密码错误”，安全设置填了“用户允许尝试次数”时为“密码不正确，还有 N 次机会”，计入账号和 IP 的登录失败次数，并记入登录日志。

            注销不删除账号这一行：用户名改为 `cancelled_<用户ID>`，昵称改为“已注销用户”，清除密码、真实姓名、头像、邮箱、手机号码等个人信息，
            解除第三方登录绑定；评论、投稿等内容保留，署名显示为“已注销用户”。原用户名、邮箱、手机号码可以再用来注册。
            逐项见[会员注册与会员中心](https://docs.ujcms.com/users/member.html#七、注销账号)的“注销账号”一节。

            成功后这个账号在各处的登录一并结束：当前会话退出，别的浏览器里的前台会话、“记住我”、App 的访问令牌和刷新令牌随即失效。
            App 删除自己保存的令牌即可。

            ## 接口调用示例

            ### 主题模板

            ```freemarker
            [#if !(user.adminType || user.hasBackendAccess())]
            <script nonce="${csp_nonce!''}">
              async function cancelAccount(password) {
                if (!confirm('注销后账号无法恢复，确定注销吗？')) return;
                await window.fetchCsrf();
                var body = {};
                [#if user.hasPassword]
                body.password = await window.sm2Encrypt(password);
                [/#if]
                await window.request('DELETE', '${api}/settings/account', body);
                location.href = '${site.url}';
              }
            </script>
            [/#if]
            ```

            ### App

            ```js
            const data = await fetch('/api/settings/account', {
              method: 'DELETE',
              headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${accessToken}` },
              body: JSON.stringify({ password: await encryptPassword(password) }),
            }).then((r) => r.json());
            if (data.status === 0) {
              localStorage.removeItem('accessToken');
              localStorage.removeItem('refreshToken');
            } else {
              alert(data.message);
            }
            ```
            """)
    @PreAuthorize("isAuthenticated()")
    @DeleteMapping("/account")
    public ResponseEntity<Body> cancelAccount(@RequestBody @Valid CancelAccountParams params,
                                              HttpServletRequest request, HttpServletResponse response) {
        User user = Contexts.getCurrentUser();
        if (props.isDemo() && DEMO_USER_ID == user.getId()) {
            return Responses.failure(request, DEMO_USER_FORBIDDEN);
        }
        // 仅前台会员可自助注销。管理员类型或持有后台角色的账号牵涉权限与审计，由管理员在控制台处理
        if (user.isAdminType() || user.hasBackendAccess()) {
            return Responses.failure(request, "error.cancelAccountBackendUser");
        }
        Config.Security securityConfig = configService.getUnique().getSecurity();
        if (user.isExcessiveAttempts(securityConfig.getUserMaxAttempts(), securityConfig.getUserLockMinutes())) {
            return Responses.failure(request, "error.userExcessiveAttempts");
        }
        ResponseEntity<Body> failure = validatePassword(params.password, params.captchaToken, params.captcha, user,
                securityConfig, request);
        if (failure != null) {
            return failure;
        }
        // 这个账号在各处的登录（登录会话、别的浏览器里的前台会话、“记住我”的令牌）随注销一并结束
        userService.cancel(user);
        // 当前这个前台会话就地结束
        new SecurityContextLogoutHandler().logout(request, response,
                SecurityContextHolder.getContext().getAuthentication());
        return Responses.ok();
    }

    /**
     * 核对当前密码。与登录共用 IP 和账号的失败次数（{@link LoginThrottle}）：同一 IP 失败到一定次数须先通过人机验证或被拒绝，
     * 输错计入 IP 和账号的失败次数，并记入登录日志。以前这里自己核对、只记账号的次数——出厂设置不开账号锁定，
     * 拿着一个登录状态的人就能在这里不受限制地猜这个账号的密码。
     * <p>
     * 没有本地密码的账号（第三方登录注册的）不用核对。
     *
     * @return 没有通过时的响应；通过时为 {@code null}
     */
    @Nullable
    private ResponseEntity<Body> validatePassword(@Nullable String encryptedPassword, @Nullable String captchaToken,
                                                  @Nullable String captcha, User user, Config.Security security,
                                                  HttpServletRequest request) {
        if (!user.isHasPassword()) {
            return null;
        }
        if (StringUtils.isBlank(encryptedPassword)) {
            return Responses.failure("password cannot be null");
        }
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        ResponseEntity<Body> rejected = passwordService.rejectByIp(user.getId(), user.getUsername(), captchaToken,
                captcha, ip, security, request);
        if (rejected != null) {
            return rejected;
        }
        String rawPassword = Secures.sm2Decrypt(encryptedPassword, props.getClientSm2PrivateKey());
        LoginThrottle.Verdict verdict = loginThrottle.verifyPassword(user, rawPassword, ip, security);
        if (verdict == LoginThrottle.Verdict.LOCKED) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip,
                    LoginLog.STATUS_USER_EXCESSIVE_ATTEMPTS);
            return Responses.failure(request, "error.userExcessiveAttempts");
        }
        if (verdict == LoginThrottle.Verdict.WRONG) {
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip, LoginLog.STATUS_PASSWORD_WRONG);
            return passwordService.wrongPassword(user, security, request);
        }
        return null;
    }

    @Schema(name = "SettingsController.ProfileParams", description = "个人资料参数")
    public static class ProfileParams {
        @Schema(description = "昵称，最多 50 个字符。不写或为空时清空")
        @Length(max = 50)
        @Nullable
        public String nickname;
        @Schema(description = "真实姓名，最多 50 个字符。不写或为空时清空")
        @Length(max = 50)
        @Nullable
        public String realName;
        @Schema(description = "性别：`0` 保密、`1` 男、`2` 女。不写时不改")
        @Min(0)
        @Max(2)
        @Nullable
        public Short gender;
        @Schema(description = "出生日期，带时区的日期时间，如 `2000-05-01T00:00:00Z`。不写时清空")
        @Nullable
        public OffsetDateTime birthday;
        @Schema(description = "居住地，最多 200 个字符。不写或为空时清空")
        @Length(max = 200)
        @Nullable
        public String location;
        @Schema(description = "自我介绍，最多 1000 个字符。不写或为空时清空")
        @Length(max = 1000)
        @Nullable
        public String bio;
    }

    @Schema(name = "SettingsController.EmailParams", description = "邮箱参数")
    public static class EmailParams {
        @Schema(description = "新邮箱地址")
        @NotBlank
        public String email;
        @Schema(description = "当前密码，SM2 加密。没有设置过密码的账号可以不写")
        public String password;
        @Schema(description = "邮件验证码的ID，即发送邮件验证码时返回的 `shortMessageId`")
        @NotNull
        public Long emailMessageId;
        @Schema(description = "收到的邮件验证码")
        @NotBlank
        public String emailMessageValue;
        @Schema(description = "人机验证的题目令牌。同一 IP 登录、核对密码失败达到“IP验证码次数”后必填")
        public String captchaToken;
        @Schema(description = "人机验证的答案。同一 IP 登录、核对密码失败达到“IP验证码次数”后必填")
        public String captcha;
    }

    @Schema(name = "SettingsController.MobileParams", description = "手机参数")
    public static class MobileParams {
        @Schema(description = "新手机号码")
        @NotBlank
        public String mobile;
        @Schema(description = "当前密码，SM2 加密。没有设置过密码的账号可以不写")
        public String password;
        @Schema(description = "短信验证码的ID，即发送短信验证码时返回的 `shortMessageId`")
        @NotNull
        public Long mobileMessageId;
        @Schema(description = "收到的短信验证码")
        @NotBlank
        public String mobileMessageValue;
        @Schema(description = "人机验证的题目令牌。同一 IP 登录、核对密码失败达到“IP验证码次数”后必填")
        public String captchaToken;
        @Schema(description = "人机验证的答案。同一 IP 登录、核对密码失败达到“IP验证码次数”后必填")
        public String captcha;
    }

    @Schema(name = "SettingsController.CancelAccountParams", description = "注销账号参数")
    public static class CancelAccountParams {
        @Schema(description = "当前密码，SM2 加密。没有设置过密码的账号（第三方登录注册的）可以不写")
        public String password;
        @Schema(description = "人机验证的题目令牌。同一 IP 登录、核对密码失败达到“IP验证码次数”后必填")
        public String captchaToken;
        @Schema(description = "人机验证的答案。同一 IP 登录、核对密码失败达到“IP验证码次数”后必填")
        public String captcha;
    }

    @Schema(name = "SettingsController.AvatarParams", description = "头像参数")
    public static class AvatarParams {
        /**
         * 头像目录 /avatar/{userId}/ 下的裸文件名（{@code Uploads#getRandomName} 生成）：只允许一段主名加一段扩展名，不含路径分隔符
         */
        @Schema(description = "图片文件名：裁剪头像时返回的 `url` 中最后一个 `/` 之后的部分，如 `20261119153012345_k3j9x2m8q1ab.jpg`")
        @Pattern(regexp = "^\\w{1,64}\\.\\w{1,16}$")
        public String image;
    }
}
