package com.ujcms.cms.core.web.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.LoginSessions;
import com.ujcms.cms.core.domain.UserExt;
import com.ujcms.cms.core.security.ConsoleOrigin;
import com.ujcms.cms.core.security.TwoFactorGuard;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.InstallService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.support.Commercial;
import com.ujcms.cms.core.support.Constants;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.web.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.*;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 环境 Controller
 *
 * @author PONY
 */
@Tag(name = "环境接口", description = "前端启动时读取的环境信息：全局设置的公开部分、加密密码用的 SM2 公钥，以及管理控制台使用的启动状态和站点列表。")
@RestController
@RequestMapping({API + "/env", FRONTEND_API + "/env"})
public class EnvController {
    private final SiteService siteService;
    private final ConfigService configService;
    private final InstallService installService;
    private final TwoFactorGuard twoFactorGuard;
    private final ConsoleOrigin consoleOrigin;
    private final Props props;

    public EnvController(SiteService siteService, ConfigService configService, InstallService installService,
                         TwoFactorGuard twoFactorGuard, ConsoleOrigin consoleOrigin, Props props) {
        this.twoFactorGuard = twoFactorGuard;
        this.consoleOrigin = consoleOrigin;
        this.siteService = siteService;
        this.configService = configService;
        this.installService = installService;
        this.props = props;
    }

    /**
     * 管理控制台的启动状态。
     */
    @Operation(summary = "控制台启动状态。控制台专用：当前后台用户的身份、权限和安装状态", description = """
            管理控制台启动和刷新时调用：取系统的安装状态，以及当前登录用户的身份、权限、数据范围和控制台偏好，
            控制台据此显示安装向导、登录页或主界面。这是控制台内部使用的接口，返回的字段随控制台调整，网站、App、小程序不要依赖它。

            - 匿名可以调用。未登录或账号已停用时只返回安装状态：`{"installed": true}`，还没有安装时为 `false`。
              配置了控制台的外部登录（单点登录）入口时另有 `externalLogin`：外部登录地址、按钮文字、是否自动跳转和退出后转到的地址。
            - 已登录时另有用户名、头像、权限代码、数据范围、所在组织、本次登录的时间和 IP、当前版本没有的功能的权限（`lockedPermissions`）、
              商业版级别（`commercialTier`）、个人的控制台外观（`preferences`）和控制台默认外观（`console`）等。
            - 前后端分离的网站取当前登录会员的资料用“当前登录会员信息”接口（`GET /api/user/me`），不用这个接口。
            """)
    @GetMapping("/backend-state")
    public Object backendState(HttpServletRequest request) {
        // 面向管理控制台，不是会员侧取登录用户资料的接口（会员资料走 /api/user/me）。原地址 /api/env/current-user
        // 名字容易被误当作通用的当前用户接口，2026-04-29 改为 /api/env/backend-state
        // 只对控制台会话答复用户信息（docs/spec/login-session/plan.md D4）：应用的令牌拿到这里与未登录一样
        User user = LoginSessions.consoleSession(request) == null ? null
                : Optional.ofNullable(Contexts.findCurrentUser()).filter(User::isEnabled).orElse(null);
        if (user == null) {
            // 匿名亦须暴露安装状态（install-flow §3）：控制台据 installed=false 渲染安装页
            // 而非登录页。username 保持缺省，不影响既有"未登录"判定。
            return new AnonymousStateResult(installService.isInstalled(), externalLogin());
        }
        return new BackendStateResult(
                installService.isInstalled(),
                props.getDatabaseType(),
                user.getUsername(),
                user.getAvatar(),
                user.getRank(),
                user.getPermissions(),
                user.getGrantPermissions(),
                user.hasGlobalPermission(),
                user.hasAllChannelPermission(),
                user.hasAllArticlePermission(),
                user.hasAllStatusPermission(),
                user.getDataScope(),
                user.getOrgId(),
                user.getLoginDate(),
                user.getLoginIp(),
                props.isDataMigrationEnabled(),
                Commercial.getLockedPermissions(),
                Commercial.getTier(),
                // 控制台偏好（侧栏风格、主题色、首页设置）随启动状态下发，外壳首屏即按偏好绘制（docs/spec/console-shell）；
                // 外观两项为空即跟随随行下发的控制台默认外观（全局设置 › 基础设置，D7），合成由控制台完成
                Optional.ofNullable(user.getExt()).map(UserExt::getPreferences).orElseGet(UserExt.Preferences::new),
                configService.getUnique().getConsole(),
                consoleOrigin.isConfigured(),
                props.isDemo() && user.getId() == Constants.DEMO_USER_ID,
                externalLogin());
    }

    /**
     * 控制台的外部登录入口（{@code ujcms.external-login.*}）。没有配置外部登录地址时为 {@code null}，不输出。
     */
    @Nullable
    private ExternalLoginResult externalLogin() {
        Props.ExternalLogin external = props.getExternalLogin();
        String loginUrl = external.getConsoleLoginUrl();
        if (loginUrl == null || loginUrl.isBlank()) {
            return null;
        }
        return new ExternalLoginResult(loginUrl, external.getConsoleLoginLabel(), external.isConsoleAutoRedirect(),
                external.getConsoleLogoutUrl());
    }

    /**
     * 匿名（未登录）时的后台状态：仅暴露安装状态。{@code installed=false} 时控制台渲染
     * 安装向导（install-flow D2）。
     */
    public record AnonymousStateResult(
            boolean installed,
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable ExternalLoginResult externalLogin) {}

    /**
     * 控制台的外部登录入口：登录页的外部登录按钮指向 {@code loginUrl}，{@code autoRedirect} 时直接跳转；退出后转到 {@code logoutUrl}。
     */
    public record ExternalLoginResult(
            String loginUrl,
            @Nullable String label,
            boolean autoRedirect,
            @Nullable String logoutUrl) {}

    public record BackendStateResult(
            boolean installed,
            String databaseType,
            String username,
            @Nullable String avatar,
            Short rank,
            List<String> permissions,
            List<String> grantPermissions,
            boolean globalPermission,
            boolean allChannelPermission,
            boolean allArticlePermission,
            boolean allStatusPermission,
            short dataScope,
            // 所在组织：没有全局数据权限的操作员只能把用户放在这个组织及其下级（批量录入、导入用户的组织下拉）
            Long orgId,
            @Nullable OffsetDateTime loginDate,
            @Nullable String loginIp,
            boolean dataMigrationEnabled,
            List<String> lockedPermissions,
            int commercialTier,
            UserExt.Preferences preferences,
            Config.Console console,
            // 控制台有自己的访问地址（ujcms.security.console-origin）：前台页面不在这个地址下，预览要从站点自己的地址打开
            boolean consoleIsolated,
            // 演示站的只读账号（ujcms.demo=true 且 ID 为 Constants.DEMO_USER_ID）：后台只放行它的 GET 请求（BackendInterceptor）
            boolean readOnlyDemo,
            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable ExternalLoginResult externalLogin) {}

    /**
     * 当前用户可以进入的站点。
     */
    @Operation(summary = "当前用户的站点列表。控制台切换站点用", description = """
            取当前登录用户可以进入的站点，管理控制台页头的站点切换菜单用它。站点按用户所属的组织确定：
            这些组织及其上级、下级组织的站点，按站点的排列顺序。

            - 匿名可以调用：未登录时返回空数组 `[]`。
            - 返回站点数组，每项是列表形式的站点对象。
            - 前后端分离的网站取站点用站点接口（“站点列表”“当前站点”等），不用这个接口。
            """)
    @GetMapping("/current-site-list")
    @JsonView(Views.List.class)
    public List<Site> currentSiteList() {
        User user = Contexts.findCurrentUser();
        if (user == null) {
            return Collections.emptyList();
        }
        return siteService.listByUserIdAndOrgId(user.getId(), user.getOrgId());
    }

    /**
     * 客户端加密密码用的 SM2 公钥。
     */
    @Operation(summary = "获取客户端SM2加密公钥。提交密码前用它加密密码", description = """
            取 SM2 公钥，用来在客户端加密密码。登录、注册、修改密码、重设密码，以及会员修改邮箱、手机号和注销账号的接口，
            都只接受用这个公钥加密后的密码，不接受明文。加密步骤和要加密的字段见
            [密码加密](https://docs.ujcms.com/develop/password-encryption.html#二、传输)的“传输”一节。

            - 匿名可以调用。
            - 返回纯文本，不是 JSON：十六进制的公钥，以 `04` 开头，共 130 个字符，不带引号。按文本读取，去掉首尾空白。
            - 加密的要点：密文排列方式为 C1C3C2（`sm-crypto` 的 `cipherMode` 取 `1`），在密文前补上 `04`，由十六进制转成 Base64，作为密码字段提交。
              后端解不开密文时（没有补 `04`、没有转成 Base64、用了别的公钥）返回 500，不提示“密码错误”。
            - 密钥对由配置项 `ujcms.client-sm2-public-key`、`ujcms.client-sm2-private-key` 指定；没有配置时程序每次启动都生成一对新的。
              所以要在提交密码前取公钥，不要长期缓存，也不要写死在代码里；集群的各节点必须配置同一对，
              见[密码加密](https://docs.ujcms.com/develop/password-encryption.html#_2-4-密钥对)的“密钥对”一节。

            ## 接口调用示例

            ### 在主题模板里

            默认主题的 `assets/js/auth.js` 已经封装了取公钥和加密，提供 `window.sm2Encrypt(明文)`，返回要提交的 Base64 字符串。
            页面先加载 `sm-crypto`，再加载 `auth.js`。下面的登录表单 `loginForm` 提交到 `/login`，表单里照常带 CSRF 令牌的隐藏域：

            ```freemarker
            <script src="${assets}/vendor/sm-crypto/dist/sm2.js?v=${v}" defer></script>
            <script src="${assets}/js/auth.js?v=${v}" defer></script>
            <script nonce="${csp_nonce!''}">
              document.addEventListener('DOMContentLoaded', function () {
                var form = document.getElementById('loginForm');
                form.addEventListener('submit', async function (event) {
                  event.preventDefault();
                  var input = form.querySelector('input[name=password]');
                  input.value = await window.sm2Encrypt(input.value);
                  form.submit();
                });
              });
            </script>
            ```

            ### 前后端分离的网站、App

            ```js
            import smCrypto from 'sm-crypto';

            const publicKey = (await (await fetch('/api/env/client-public-key')).text()).trim();
            // 1 表示密文排列为 C1C3C2；sm-crypto 的结果不带开头的 04，要补上，再由十六进制转成 Base64
            const cipherHex = '04' + smCrypto.sm2.doEncrypt('明文密码', publicKey, 1);
            const bytes = cipherHex.match(/../g).map((h) => parseInt(h, 16));
            const password = btoa(String.fromCharCode(...bytes)); // Node.js 用 Buffer.from(cipherHex, 'hex').toString('base64')

            const res = await fetch('/api/auth/jwt/login', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify({ username: 'zhangsan', password }),
            });
            ```

            小程序用 `wx.request` 取公钥时把 `dataType` 设为 `text`，否则返回值被当作 JSON 解析而出错。
            """)
    @GetMapping("/client-public-key")
    public String clientPublicKey() {
        return props.getClientSm2PublicKey();
    }

    /**
     * 全局设置的公开部分。
     */
    @Operation(summary = "全局设置的公开部分。注册、密码、上传等前端要用的设置", description = """
            取全局设置里可以公开的部分：会员注册的规则、密码要求、上传限制、一键置灰、可用的第三方登录、全局自定义设置等。
            前后端分离的网站、App、小程序启动时取一次，用来决定显示哪些入口、在提交前检查输入；管理控制台也用它。
            主题模板里不需要调用它，模板变量 `config` 就是全局设置，如 `config.register.enabled`、`config.greyStyle`。

            匿名可以调用。返回一个对象，只含下表的各项；短信、邮件、存储等服务的凭据，以及登录失败限制、密码有效期、
            上传扩展名黑名单、SSRF 白名单等管理设置都不在其中。

            | 字段 | 内容与用途 |
            |---|---|
            | `register` | 注册设置：`enabled` 是否开放注册（为 `false` 时不显示注册入口）、`verifyMode` 验证方式（`1` 不验证、`2` 人工验证、`3` 邮箱验证、`4` 手机验证）、用户名长度 `usernameMinLength` `usernameMaxLength` 和规则 `usernameRegex`、默认头像和头像尺寸 |
            | `security` | 密码要求：最小长度、最大长度、强度（`0` 不限制到 `4` 大小写字母、数字和特殊字符都要有）、与强度对应的正则表达式 `passwordPattern`，以及是否开启了双因子验证 `twoFactor` 和验证方式 `twoFactorMethod`（`sms` 短信验证码、`totp` 动态口令）。注册、修改密码页据此在提交前提示 |
            | `upload` | 上传设置：各类文件允许的扩展名（如 `imageTypes`）、大小上限（如 `imageLimit` 单位 MB，`imageLimitByte` 单位字节）、文件选择框的 `accept` 值（如 `imageInputAccept`） |
            | `uploadUrlPrefix` | 上传文件地址的前缀，如 `/uploads`，用对象存储时是它的访问地址 |
            | `greyStyle` | 今天是否置灰。为 `true` 时给页面加灰度样式，见[全局设置](https://docs.ujcms.com/ops/global-settings.html#主题里的置灰样式)的“主题里的置灰样式”一节 |
            | `oauthProviders` | 可用的第三方登录服务商代码（`weixin`、`qq`、`weibo`），据此显示第三方登录按钮；没有时为空数组 |
            | `customs` | 全局自定义设置：在全局设置模型里自己定义的字段，按字段代码取，见[站点自定义设置](https://docs.ujcms.com/content/site-custom-settings.html#五、全局自定义设置)的“全局自定义设置”一节 |
            | `commercialTier` | 当前的版本：`0` 社区版、`1` 基础版、`2` 标准版、`3` 高级版、`4` 旗舰版。据此显示或隐藏商业版功能的入口 |
            | `defaultSiteId` | 默认站点的ID：访问的域名找不到对应站点时显示的站点 |
            | `contextPath`、`port`、`multiDomain` | 上下文路径、端口、是否多域名，见[全局设置](https://docs.ujcms.com/ops/global-settings.html#二、基础设置)的“基础设置”一节 |
            | `channelUrl`、`articleUrl`、`topicUrl` | 栏目页、文章页、专题页动态地址的前缀 |
            | `console` | 控制台默认外观，控制台的登录页按它着色 |
            | `id` | 全局设置的ID |

            - 没有填写的 `contextPath`、`port`、`channelUrl`、`articleUrl`、`topicUrl` 不出现在返回中；地址前缀没有填写时，
              使用默认的 `/channel`、`/article`、`/topic`。
            - 全局设置保存后立即生效，前端缓存了这份设置时要重新取。

            ## 接口调用示例

            ### 注册页：按设置显示入口、检查密码

            ```js
            const config = await fetch('/api/env/config').then((res) => res.json());
            if (!config.register.enabled) {
              // 关闭了会员注册，隐藏注册入口
            }
            const { passwordMinLength, passwordMaxLength, passwordPattern } = config.security;
            function checkPassword(password) {
              if (password.length < passwordMinLength || password.length > passwordMaxLength) {
                return `密码长度应为 ${passwordMinLength}–${passwordMaxLength} 个字符`;
              }
              if (!new RegExp(`^${passwordPattern}$`).test(password)) return '密码强度不够';
              return null;
            }
            // 第三方登录按钮
            const showWeixin = config.oauthProviders.includes('weixin');
            ```

            页面上的检查只是提示，服务端始终会按同样的规则再检查一次。
            """)
    @GetMapping("/config")
    public ConfigResult config() {
        // 匿名接口，返回值按白名单在 ConfigResult 中逐项声明：Config 新增的字段默认不会出现在这里。
        // 管理员专用的设置（SSRF 白名单、密码使用期限、登录尝试阈值、上传扩展名黑名单等）由控制台登录后
        // 经 GET /backend/core/config 另取；凭据类配置由 Config 的 @JsonIgnore 隔离，同样到不了这里
        Config config = configService.getUnique();
        Config.Security security = config.getSecurity();
        return new ConfigResult(
                config.getId(),
                config.getContextPath(),
                config.getPort(),
                config.getMultiDomain(),
                config.getChannelUrl(),
                config.getArticleUrl(),
                config.getTopicUrl(),
                config.getDefaultSiteId(),
                config.getUpload(),
                config.isGreyStyle(),
                config.getRegister(),
                new ConfigResult.PublicSecurity(
                        security.getPasswordMinLength(),
                        security.getPasswordMaxLength(),
                        security.getPasswordStrength(),
                        security.getPasswordPattern(),
                        twoFactorGuard.isEnabled(security),
                        security.getTwoFactorMethod()),
                config.getCustoms(),
                config.getCommercialTier(),
                config.getUploadUrlPrefix(),
                // 控制台默认外观（侧栏风格、主题色，无机密）：登录页在登录前即按安装默认着色（console-shell D7）
                config.getConsole(),
                // 可用的第三方登录服务商代码（无凭据）：前后端分离的登录页据此显示第三方登录入口
                config.getOauthProviders());
    }

    /**
     * 匿名 {@code /env/config} 的公开投影。<strong>白名单</strong>：只有在此显式声明的字段
     * 才会暴露给匿名调用者。
     * <p>
     * 刻意排除：{@code sms}/{@code email}/{@code *Storage}/{@code ai} 凭据、{@code grey} 原始对象
     * （仅保留计算属性 {@code greyStyle}）、{@code uploadsExtensionBlacklist}/
     * {@code filesExtensionBlacklist} 上传黑名单、以及 {@code security} 中的限流/密码
     * 有效期/SSRF 白名单等运维字段（仅保留密码复杂度公开子集）。
     */
    @Schema(description = "全局设置的公开部分。没有填写的地址类设置（contextPath、port、channelUrl、articleUrl、topicUrl）不出现在返回中")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ConfigResult(
            @Schema(description = "全局设置ID") Long id,
            @Schema(description = "上下文路径。程序部署在子路径下时为该路径，如 `/ujcms`；部署在根路径时不返回") @Nullable String contextPath,
            @Schema(description = "端口。只用来生成完整网址；用 80 / 443 端口访问时不返回") @Nullable Integer port,
            @Schema(description = "是否多域名。各站点使用不同的域名时为 `true`，站内链接带上协议、域名和端口") Boolean multiDomain,
            @Schema(description = "栏目页动态地址的前缀，如 `/categories`。没有填写时不返回，使用默认的 `/channel`") @Nullable String channelUrl,
            @Schema(description = "文章页动态地址的前缀，如 `/archives`。没有填写时不返回，使用默认的 `/article`") @Nullable String articleUrl,
            @Schema(description = "专题页动态地址的前缀。没有填写时不返回，使用默认的 `/topic`") @Nullable String topicUrl,
            @Schema(description = "默认站点ID。访问的域名找不到对应站点时显示的站点") Long defaultSiteId,
            Config.Upload upload,
            @Schema(description = "今天是否置灰。开启了一键置灰且今天是置灰日时为 `true`，前端据此给页面加灰度样式") boolean greyStyle,
            Config.Register register,
            PublicSecurity security,
            @Schema(description = "全局自定义设置。在全局设置模型里定义的字段，键是字段代码") Map<String, Object> customs,
            @Schema(description = "当前的版本：`0` 社区版、`1` 基础版、`2` 标准版、`3` 高级版、`4` 旗舰版") int commercialTier,
            @Schema(description = "上传文件地址的前缀，如 `/uploads`；附件存在对象存储时是它的访问地址") String uploadUrlPrefix,
            Config.Console console,
            @Schema(description = "可用的第三方登录服务商代码：`weixin`、`qq`、`weibo`。已启用且填好凭据的才列出，没有时为空数组") List<String> oauthProviders) {

        /**
         * 密码复杂度公开子集。登录/注册/改密页面用于前端校验提示；服务端始终独立校验，
         * 故公开这些不构成风险。运维类阈值（限流、密码有效期、SSRF）不在此。
         */
        @Schema(description = "密码要求。注册、修改密码页据此在提交前提示，服务端始终按同样的规则再检查")
        public record PublicSecurity(
                @Schema(description = "密码最小长度，0–16。`0` 为不限制") int passwordMinLength,
                @Schema(description = "密码最大长度，16–64") int passwordMaxLength,
                @Schema(description = "密码强度：`0` 不限制、`1` 要有字母和数字、`2` 要有大写字母、小写字母和数字、`3` 要有字母、数字和特殊字符、`4` 要有大写字母、小写字母、数字和特殊字符") int passwordStrength,
                @Schema(description = "与密码强度对应的正则表达式，整个密码要匹配它。强度为 `0` 时为 `.*`") String passwordPattern,
                @Schema(description = "是否开启了双因子验证。为 `true` 时，能登录控制台的账号（有后台角色的用户）在密码正确后还要过第二步验证；会员不受影响") boolean twoFactor,
                @Schema(description = "双因子验证的方式：`sms` 短信验证码，`totp` 动态口令（手机上的验证器 App）。没有开启双因子验证时这一项没有意义") String twoFactorMethod) {
        }
    }
}
