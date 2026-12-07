package com.ujcms.cms.core.web.api;

import com.ujcms.cms.core.component.CaptchaGuard;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.captcha.CaptchaToken;
import com.ujcms.common.captcha.CaptchaTokenService;
import com.ujcms.common.captcha.IpLoginAttemptService;
import com.ujcms.common.web.Servlets;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 验证码 Controller。契约见 docs/spec/captcha/plan.md。
 *
 * @author PONY
 */
@Tag(name = "验证码接口", description = "人机验证：出题、当前验证码类型、预先检查答案、是否需要验证。没有对应的模板标签；主题里用共用的验证组件 `/static/captcha.js`，它调用这组接口。")
@RestController
@RequestMapping({API + "/captcha", FRONTEND_API + "/captcha"})
public class CaptchaController {
    private final ConfigService configService;
    private final IpLoginAttemptService ipLoginAttemptService;
    private final CaptchaTokenService service;
    private final CaptchaGuard guard;
    private final Props props;

    public CaptchaController(ConfigService configService, IpLoginAttemptService ipLoginAttemptService,
                             CaptchaTokenService service, CaptchaGuard guard, Props props) {
        this.configService = configService;
        this.ipLoginAttemptService = ipLoginAttemptService;
        this.service = service;
        this.guard = guard;
        this.props = props;
    }

    @Operation(summary = "获取验证码题目。出一道人机验证题", description = """
            出一道人机验证题。答完后把答案 `captcha` 和题目的 `token`（提交时叫 `captchaToken`）随业务请求一起提交，如登录、注册、发送短信验证码、发表评论。
            主题模板里不用直接调用：共用的验证组件 `${ctx}/static/captcha.js` 负责出题、显示和取答案，
            见[验证码](https://docs.ujcms.com/ops/captcha.html#六、主题开发)的“主题开发”一节。前后端分离的网站、App 自己画验证界面时调用它。

            匿名可以调用。`type` 不写时按 **全局设置 › 验证码** 的“验证码类型”出题；写 `slider`、`char`、`pow` 时出系统自带的这种题，
            不论设置的是哪种类型都能取到。写了别的值，且不是当前设置的类型时，返回 HTTP 400。

            返回题目对象：`type` 类型，`token` 题目令牌，`expiresIn` 有效期（秒，默认 `900`，即 15 分钟），以及按类型不同的题目数据，与这三项平铺在同一层：

            | `type` | 题目数据 | 答案 `captcha` |
            |---|---|---|
            | `char` 字符验证码 | `image`：Base64 编码的 PNG 图片，不带 `data:` 前缀 | 图中的 5 个字符，不区分大小写 |
            | `slider` 滑块拼图 | `image` 背景图、`piece` 拼图块（都是 Base64 编码的 PNG）；`width`、`height` 背景的逻辑尺寸（默认 300×150）；`pieceWidth`、`pieceHeight` 拼图块的尺寸；`y` 拼图块的纵坐标 | 拼图块应移到的横坐标，按逻辑尺寸计的像素，可以带小数，允许 5 像素的误差 |
            | `pow` 免验证计算 | `salt`、`difficulty` | 由字母和数字组成的 `nonce`（最长 32 位），使 `salt + ':' + nonce` 的 SHA-256 摘要前 `difficulty` 位为 0 |
            | 第三方厂商（基础版） | 厂商的公开标识，如 `captchaId`、`appId`、`siteKey` | 厂商组件给出的凭证 |

            - 每道题只能提交一次，不论对错都要重新出题；超过 `expiresIn` 判为不正确。提交之前可以用“[检查验证码答案](https://docs.ujcms.com/api-docs/get-captcha-try.html)”接口预先检查。
            - `pow` 是评论、留言等互动场景在免验证额度内用的计算题，见“[是否需要人机验证](https://docs.ujcms.com/api-docs/get-captcha-is-display.html)”接口；
              登录、注册、发送短信验证码只接受可见的题。
            - App、小程序最简单的做法是固定出字符题 `?type=char`：显示图片，让用户输入图中的字符。

            ## 接口调用示例

            App 出一道字符题，答案随登录、发送验证码等请求提交：

            ```js
            const captcha = await fetch('/api/captcha?type=char').then((r) => r.json());
            imageElement.src = 'data:image/png;base64,' + captcha.image;
            // 用户输入后
            const answer = { captcha: inputElement.value.trim(), captchaToken: captcha.token };
            ```
            """)
    @GetMapping()
    public CaptchaToken captchaToken(
            @Parameter(description = "题目类型。不写时按全局设置的验证码类型；可写 `slider`（滑块拼图）、`char`（字符验证码）、`pow`（免验证计算）") @RequestParam(required = false) String type,
            HttpServletRequest request) {
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        return service.getCaptchaToken(guard.resolveType(type), ip);
    }

    @Operation(summary = "当前验证码类型。全局设置里生效的验证码类型", description = """
            返回 **全局设置 › 验证码** 里当前生效的“验证码类型”，如 `{"type": "slider"}`：`slider`（滑块拼图）、`char`（字符验证码），
            或第三方厂商的代码 `geetest`、`tencent`、`aliyun`、`yidun`、`turnstile`（基础版）。设置的厂商在当前版本不可用时
            （如由商业版换回社区版）返回 `slider`。不会是 `pow`。

            匿名可以调用。验证组件 `captcha.js` 以弹层方式挂载时据此决定怎样显示：第三方厂商的组件自带弹层，一开始就显示；系统自带的题到提交时才弹出。
            自己画验证界面的客户端可以据此判断要不要接入厂商的组件；只用系统自带的题时不必调用，直接 `GET /api/captcha?type=char`。
            """)
    @GetMapping("/type")
    public TypeResult type() {
        return new TypeResult(guard.configuredType());
    }

    @Operation(summary = "检查验证码答案。提交前预先检查，不作废题目", description = """
            提交业务请求之前，先检查人机验证的答案对不对，题目不作废，答对后照常随业务请求提交。验证组件 `captcha.js` 在松开滑块、
            输完字符时用它即时提示“未对齐，请重试”。

            匿名可以调用。返回布尔值：

            - `true`：答案正确，题目仍然有效。
            - `false`：答案不对，或者参数没写、题目已过期、已提交过、令牌无效。答错计入这道题的尝试次数，同一道题最多试 5 次，之后总是 `false`，要重新出题。
            - 第三方厂商的题总是 `false`：厂商的凭证只能核对一次，不支持预先检查。

            不影响登录失败次数、免验证额度等任何计数。

            ## 接口调用示例

            ```js
            const ok = await fetch('/api/captcha/try?token=' + encodeURIComponent(captcha.token)
              + '&captcha=' + encodeURIComponent(answer)).then((r) => r.json());
            if (!ok) alert('验证码不正确，请重试');
            ```
            """)
    @GetMapping("/try")
    public boolean tryCaptcha(@Parameter(description = "题目令牌，即获取验证码题目时返回的 `token`") @RequestParam(required = false) String token,
                              @Parameter(description = "答案") @RequestParam(required = false) String captcha) {
        if (StringUtils.isBlank(token) || StringUtils.isBlank(captcha)) {
            return false;
        }
        return service.tryCaptcha(token, captcha);
    }

    @Operation(summary = "是否需要人机验证。登录或互动场景当前是否要出题", description = """
            判断当前访客这一次要不要做可见的人机验证，返回布尔值 `true` 或 `false`。匿名可以调用。

            - **不带 `scope`：登录。** 同一 IP 登录失败的次数达到安全设置的“IP验证码次数”（默认 3）后为 `true`，这时
              “[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口要带 `captcha`、`captchaToken`；“IP验证码次数”为 0 时总是 `false`。
              用户名不存在、密码错误、双因子的验证码或动态口令错误各计一次失败；从这个 IP 登录成功后清零，否则最后一次失败 2 小时后清零。
              见[验证码](https://docs.ujcms.com/ops/captcha.html#登录时的验证码)的“登录时的验证码”一节。
            - **带 `scope`：互动场景。** 可写 `comment`（评论）、`messageBoard`（留言）、`contribute`（会员投稿）、`form`（自定义表单，标准版）、
              `mailbox`（领导信箱，旗舰版）、`disclosure`（依申请公开，旗舰版）、`interview`（在线访谈提问，旗舰版）、`example`（二次开发示例）。
              同一 IP 一小时内在这个场景被接受的提交达到“免验证提交次数”（默认 3）后为 `true`，要出可见的题；之前为 `false`，
              提交 `pow` 计算题的结果即可。写了其它值时总是 `true`。
              见[验证码](https://docs.ujcms.com/ops/captcha.html#免验证提交次数怎样计数)的“免验证提交次数怎样计数”一节。

            注册、发送短信和邮件验证码不经过这个判断，总是要可见的题。验证组件 `captcha.js` 挂载时自动调用它。

            ## 接口调用示例

            ```js
            // 登录前：要不要带人机验证
            const loginNeedsCaptcha = await fetch('/api/captcha/is-display').then((r) => r.json());
            // 发表评论前：要可见的题（true），还是做免验证计算（false）
            const commentNeedsVisible = await fetch('/api/captcha/is-display?scope=comment').then((r) => r.json());
            ```
            """)
    @GetMapping("/is-display")
    public boolean isDisplayCaptcha(
            @Parameter(description = "互动场景，如：`comment`。不写时判断登录。可写 `comment`、`messageBoard`、`contribute`、`form`、`mailbox`、`disclosure`、`interview`、`example`") @RequestParam(required = false) String scope,
            HttpServletRequest request) {
        if (StringUtils.isNotBlank(scope)) {
            return guard.isVisibleRequired(request, scope);
        }
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        Config.Security security = configService.getUnique().getSecurity();
        return ipLoginAttemptService.isExcessive(ip, security.getIpCaptchaAttempts());
    }

    /**
     * 当前生效的验证码类型：slider | char | 厂商代码（未注册的厂商已回落为 slider）
     */
    public record TypeResult(
            @Schema(description = "验证码类型：`slider` 滑块拼图、`char` 字符验证码，或第三方厂商的代码 `geetest`、`tencent`、`aliyun`、`yidun`、`turnstile`")
            String type) {
    }
}
