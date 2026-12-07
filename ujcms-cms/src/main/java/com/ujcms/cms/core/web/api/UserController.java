package com.ujcms.cms.core.web.api;

import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.common.web.exception.Http404Exception;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.constraints.NotBlank;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.Optional;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 用户 Controller
 *
 * @author PONY
 */
@Tag(name = "用户接口", description = "用户名是否可用、用户的公开资料和当前登录会员自己的资料。没有对应的模板标签：模板里当前登录的用户是变量 `user`，个人主页的主人是 `targetUser`。")
@RestController
@RequestMapping({API + "/user", FRONTEND_API + "/user"})
public class UserController {
    private final UserService service;

    public UserController(UserService service) {
        this.service = service;
    }

    /**
     * 注册表单的用户名预检，用户名没有被使用时返回 true。
     */
    @Operation(summary = "用户名是否可用。注册前检查用户名是否已被使用", description = """
            注册页在提交前检查用户名有没有被别人用过。默认主题的注册页提交时先调用它，返回 `false` 时提示“用户名已存在”。

            匿名可以调用。返回布尔值：`true` 表示还没有这个用户名，可以注册；`false` 表示已被使用（“未激活”“已锁定”的账号也算）。
            已注销账号的原用户名可以再注册。只检查是否重复，不检查长度和“用户名正则表达式”，这两项在“[会员注册](https://docs.ujcms.com/api-docs/post-register.html)”接口提交时检查。
            `username` 必须写：不写或为空时返回 400。

            手机号码、邮箱地址没有这样的检查接口：“某个号码在本站注册过没有”不对外回答，注册时填了已被使用的，核对验证码之后才提示。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function isUsernameAvailable(username) {
                var res = await fetch('${api}/user/username-not-exist?username=' + encodeURIComponent(username));
                return (await res.json()) === true;
              }
            </script>
            ```
            """)
    @GetMapping("/username-not-exist")
    public boolean usernameNotExist(@Parameter(description = "要检查的用户名，如：`zhangsan`") @NotBlank String username) {
        return service.selectByUsername(username) == null;
    }

    @Operation(summary = "用户公开信息。个人主页上显示的资料", description = """
            按用户 ID 取一个用户的公开资料：用户名、昵称、居住地、自我介绍、头像（原图和大、中、小三种尺寸）、
            个人主页地址 `homepage` 和注册时间 `created`。不含邮箱、手机号码、真实姓名、性别、出生日期、用户组和登录记录。
            前后端分离的网站做个人主页、评论署名的资料卡时用它；模板里的个人主页 `/users/{用户ID}` 直接用变量 `targetUser`。

            匿名可以调用。用户不存在或已注销时返回 HTTP 404；“未激活”“已锁定”的用户照常返回。

            - `avatar` 为 `null` 表示没有上传头像，这时显示注册设置里的默认头像（[`GET /api/env/config`](https://docs.ujcms.com/api-docs/get-env-config.html) 返回的 `register.avatar`）。
            - `homepage` 是 `/users/{用户ID}`，不带域名和站点的子目录。
            - `id` 是字符串，日期是带时区的 ISO 8601 格式。
            """)
    @GetMapping("/{id:[\\d]+}")
    public PublicUser show(@Parameter(description = "用户ID") @PathVariable Long id) {
        User user = service.select(id);
        // 已注销账号与不存在同样答 404：个人信息已抹除，也不暴露账号曾经存在
        if (user == null || user.isCancelled()) {
            throw new Http404Exception(User.NOT_FOUND + id);
        }
        return PublicUser.from(user);
    }

    /**
     * 当前登录会员自己的资料，未登录时返回空对象。
     */
    @Operation(summary = "当前登录会员信息。当前会员自己的资料，未登录为空对象", description = """
            取当前登录用户自己的资料：公开资料（同“[用户公开信息](https://docs.ujcms.com/api-docs/get-user-id.html)”接口）之外，还有真实姓名 `realName`、
            邮箱 `email`、手机号码 `mobile`，以及 `hasPassword`：是否设置过密码，第三方登录注册、还没设置密码的账号为 `false`，
            这时修改密码、修改邮箱等接口可以不写原密码。不含用户组、角色和权限。
            前后端分离的网站、App 用它判断是否已登录、在页头显示头像和昵称、填充资料设置表单。

            匿名可以调用：未登录，或账号状态不是“正常”时，返回空对象 `{}`（HTTP 200），不是 401；判断是否登录看返回值有没有 `id`。
            App 调用 `/api/user/me` 时请求头带 `Authorization: Bearer <访问令牌>`，令牌已过期时返回 401，刷新后重试，
            见“[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口。

            模板里当前登录的用户就是变量 `user`，不必调用。只有生成了静态页的页面（静态页按游客生成，`user` 总是空的）要在浏览器里问：
            默认主题的 `window.currentMember()` 就是调用 `${api}/user/me`，未登录时得到 `null`，一个页面只问一次。

            ## 接口调用示例

            ### 静态页上判断登录状态（主题模板）

            ```freemarker
            <span id="member-name"></span>
            <script nonce="${csp_nonce!''}">
              window.currentMember().then(function (member) {
                document.getElementById('member-name').textContent = member ? (member.nickname || member.username) : '未登录';
              });
            </script>
            ```

            ### App

            ```js
            const me = await fetch('/api/user/me', {
              headers: { Authorization: `Bearer ${accessToken}` },
            }).then((r) => r.json());
            if (me.id) {
              showMember(me.nickname || me.username, me.smallAvatar);
            } else {
              showLoginLink();
            }
            ```
            """)
    @GetMapping("/me")
    public Object me() {
        User user = Optional.ofNullable(Contexts.findCurrentUser()).filter(User::isEnabled).orElse(null);
        if (user == null) {
            return Collections.emptyMap();
        }
        return MeUser.from(user);
    }

    /**
     * 当前登录会员的个人资料 DTO。包含 PublicUser 的所有公开字段，外加仅当前
     * 用户自己可见的敏感字段（email / mobile）以及衍生字段 hasPassword（用于
     * 区分纯第三方登录账号 / 设置过密码的账号），不包含密码哈希或权限集合。
     */
    @Schema(name = "UserController.MeUser", description = "当前登录会员信息")
    public record MeUser(
            @Schema(description = "用户ID") Long id,
            @Schema(description = "用户名") String username,
            @Schema(description = "昵称") @Nullable String nickname,
            @Schema(description = "真实姓名") @Nullable String realName,
            @Schema(description = "性别(0:保密,1:男,2:女)") Short gender,
            @Schema(description = "出生日期") @Nullable OffsetDateTime birthday,
            @Schema(description = "居住地") @Nullable String location,
            @Schema(description = "自我介绍") @Nullable String bio,
            @Schema(description = "邮箱") @Nullable String email,
            @Schema(description = "手机号") @Nullable String mobile,
            @Schema(description = "头像URL") @Nullable String avatar,
            @Schema(description = "小头像") @Nullable String smallAvatar,
            @Schema(description = "中头像") @Nullable String mediumAvatar,
            @Schema(description = "大头像") @Nullable String largeAvatar,
            @Schema(description = "个人主页") String homepage,
            @Schema(description = "是否设置过密码（区分纯 OAuth 账号）") boolean hasPassword,
            @Schema(description = "注册日期") OffsetDateTime created
    ) {
        public static MeUser from(User u) {
            boolean hasPw = u.isHasPassword();
            return new MeUser(
                    u.getId(),
                    u.getUsername(),
                    u.getNickname(),
                    u.getRealName(),
                    u.getGender(),
                    u.getBirthday(),
                    u.getLocation(),
                    u.getBio(),
                    u.getEmail(),
                    u.getMobile(),
                    u.getAvatar(),
                    u.getSmallAvatar(),
                    u.getMediumAvatar(),
                    u.getLargeAvatar(),
                    u.getHomepage(),
                    hasPw,
                    u.getCreated()
            );
        }
    }

    /**
     * 用户公开信息。仅暴露公共主页所需的字段，刻意排除 email / mobile / 真实姓名 / 性别 / 出生日期 / 等级 /
     * 组织 / 历史登录信息等字段，避免直接序列化 {@link User} 实体造成隐私泄漏：匿名可调，任何账号（含后台用户）都能查到。
     */
    @Schema(name = "UserController.PublicUser", description = "用户公开信息")
    public record PublicUser(
            @Schema(description = "用户ID") Long id,
            @Schema(description = "用户名") String username,
            @Schema(description = "昵称") @Nullable String nickname,
            @Schema(description = "居住地") @Nullable String location,
            @Schema(description = "自我介绍") @Nullable String bio,
            @Schema(description = "头像URL") @Nullable String avatar,
            @Schema(description = "小头像") @Nullable String smallAvatar,
            @Schema(description = "中头像") @Nullable String mediumAvatar,
            @Schema(description = "大头像") @Nullable String largeAvatar,
            @Schema(description = "个人主页") String homepage,
            @Schema(description = "注册日期") OffsetDateTime created
    ) {
        public static PublicUser from(User u) {
            return new PublicUser(
                    u.getId(),
                    u.getUsername(),
                    u.getNickname(),
                    u.getLocation(),
                    u.getBio(),
                    u.getAvatar(),
                    u.getSmallAvatar(),
                    u.getMediumAvatar(),
                    u.getLargeAvatar(),
                    u.getHomepage(),
                    u.getCreated()
            );
        }
    }
}
