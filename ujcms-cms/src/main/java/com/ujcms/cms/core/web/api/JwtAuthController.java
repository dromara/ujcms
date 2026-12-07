package com.ujcms.cms.core.web.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ujcms.cms.core.component.LoginOutcome;
import com.ujcms.cms.core.component.LoginService;
import com.ujcms.cms.core.domain.LoginLog;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.LoginTokens;
import com.ujcms.cms.core.security.LoginTokens.AppToken;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.service.LoginSessionService.RefreshOutcome;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.support.UrlConstants;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Responses.Body;
import com.ujcms.common.web.Servlets;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;

/**
 * 应用的登录接口：小程序、App、前后端分离网站用访问令牌和刷新令牌登录（docs/spec/login-session/plan.md D5）。
 * 控制台不用这里，见 {@link ConsoleAuthController}。地址里的 {@code jwt} 是历史名称：令牌是不透明的字符串，不是 JWT。
 *
 * @author PONY
 */
@Tag(name = "JWT认证接口", description = "前后端分离的网站、App、小程序的登录：用户名密码登录、双因子验证（短信验证码或动态口令）、刷新令牌和退出，只有 `/api` 地址。没有对应的模板标签，主题里的会员登录用登录页的表单。")
@RestController
@RequestMapping(UrlConstants.API + "/auth/jwt")
public class JwtAuthController {
    private static final Logger logger = LoggerFactory.getLogger(JwtAuthController.class);

    private final Props props;
    private final LoginService loginService;
    private final LoginSessionService loginSessionService;
    private final LoginTokens loginTokens;
    private final UserService userService;
    private final LoginLogService loginLogService;

    public JwtAuthController(Props props, LoginService loginService,
                             LoginSessionService loginSessionService, LoginTokens loginTokens,
                             UserService userService, LoginLogService loginLogService) {
        this.props = props;
        this.loginService = loginService;
        this.loginSessionService = loginSessionService;
        this.loginTokens = loginTokens;
        this.userService = userService;
        this.loginLogService = loginLogService;
    }

    @Operation(summary = "登录。用户名和加密的密码换取令牌", description = """
            用用户名和密码登录，成功后返回访问令牌 `accessToken` 和刷新令牌 `refreshToken`。前后端分离的网站、App、小程序都用它登录，
            之后在请求头带 `Authorization: Bearer <访问令牌>` 调用 `/api/…` 下需要登录的接口，不使用会话，也不需要 CSRF 令牌。
            主题模板里的会员登录不用它：默认主题的登录页把表单提交到 `/login`，登录状态保存在会话里，模板里的脚本用 `${api}` 调用接口即可。
            这里取得的令牌只能调用公开接口，调用不了后台接口（`/api/backend/…`），不论账号有没有后台角色。

            匿名可以调用。请求体是 JSON：

            - `username`：用户名。只认用户名，填邮箱、手机号码会提示“用户名或密码错误”。
            - `password`：用 SM2 公钥加密后的密码，不能提交明文。公钥从 [`GET /api/env/client-public-key`](https://docs.ujcms.com/api-docs/get-env-client-public-key.html) 现取，
              加密的写法见下面的示例和[密码加密](https://docs.ujcms.com/develop/password-encryption.html#_2-2-客户端的加密步骤)的“客户端的加密步骤”一节。
              后端解不开密文（没有补 `04`、没有转成 Base64、用了程序重启之前取的公钥）时返回 HTTP 400“密码的密文无法解密：请重新获取公钥，按要求加密后再提交”，
              不是“密码错误”，也不计入登录失败次数。
            - `captcha`、`captchaToken`：人机验证的答案和题目令牌。同一 IP 登录失败的次数达到安全设置的“IP验证码次数”（默认 3）后才要求，
              用“[是否需要人机验证](https://docs.ujcms.com/api-docs/get-captcha-is-display.html)”接口（不带 `scope`）判断；不要求时不读这两项。
              只接受可见的题（字符、滑块、第三方厂商），App 出字符题最简单，见下面的示例。
            - `browser`：布尔值，默认 `true`，App、小程序写 `false`。它决定这次登录闲置多久后结束：`true` 时是访问令牌的有效期（默认 30 分钟），
              `false` 时是 30 天（配置项 `jwt.refreshAuthExpires`，单位天）。调用接口和刷新令牌都算使用，闲置时间从最后一次使用算起。

            返回 HTTP 200 和响应对象 `{status, result, message, exception}`，成败看 `status`：

            | `status` | 含义 | 处理 |
            |---|---|---|
            | `0` | 登录成功，`result` 是令牌 | 保存 `accessToken`、`refreshToken` |
            | `-1` | 登录失败，`message` 为原因 | 显示 `message`，人机验证重新出题 |
            | `1010` | 开启了“首次登录强制改密”，账号首次登录或密码被管理员重置过，`result` 为 `{changeToken}` | 让用户输入新密码，用“[修改密码](https://docs.ujcms.com/api-docs/put-update-password.html)”接口提交 `changeToken` 和新密码，再重新登录 |
            | `1011` | 密码已过期（标准版的密码有效期），`result` 为 `{changeToken}` | 同上 |
            | `1020` | 密码正确，还要双因子验证（高级版）。只有能登录控制台的账号（有后台角色的用户）会遇到，会员不会。`result` 为 `{mfaToken, method, maskedMobile}` | `method` 为 `sms`（短信验证码）时调用“[发送双因子登录验证码](https://docs.ujcms.com/api-docs/post-auth-jwt-mfa-send.html)”，再调用“[校验双因子登录验证码](https://docs.ujcms.com/api-docs/post-auth-jwt-mfa-verify.html)”；为 `totp`（动态口令）时让用户输入验证器 App 上的 6 位数字，直接调用校验接口 |

            `status` 为 `-1` 时的 `message`：

            - “用户名或密码错误”：用户名不存在、密码错误，或者账号因连续输错被暂时锁定，三种情况的答复相同，不能据此判断用户名是否存在。
              安全设置填了“用户允许尝试次数”时，这句话后面多一句“连续多次输错后，账号会被暂时锁定”。
            - “IP登录失败次数超过限制次数”：这个 IP 被暂时禁止登录。
            - “图片验证码不正确”：需要人机验证而没有带，或者答错、题目已用过。
            - “用户未激活”“用户已锁定”“用户已注销”“用户已禁用”：密码正确，但账号状态不是“正常”。
            - “账号未登记手机号码，无法完成双因子验证，请联系管理员”：开启了双因子验证（短信验证码），这个后台账号没有手机号码。
            - “账号尚未登记动态口令：请先登录控制台，按提示用验证器 App 完成登记”：开启了双因子验证（动态口令），这个后台账号还没有登记验证器。
              登记只能在控制台的登录页进行，这里不提供。

            登录失败计入账号和 IP 的失败次数，安全设置的各项策略都在这里执行（社区版按默认值），
            见[安全设置](https://docs.ujcms.com/ops/security-settings.html#_1-2-登录失败的处理)的“登录失败的处理”一节。成功和失败都记入登录日志。

            登录成功时的 `result`：

            - `accessToken`：访问令牌。`expiresIn` 是它的有效期，秒，默认 `"1800"`（30 分钟，配置项 `jwt.expires`，单位分钟）。
            - `refreshToken`：刷新令牌，用它换新的访问令牌，每个刷新令牌只能用一次。`refreshExpiresIn` 是这次登录最长还能保持多少秒，
              从登录时算起默认 365 天（配置项 `jwt.refreshExpires`，单位天），到期后只能重新登录。
            - `remainingDays`：密码还有几天过期，数字。只在开启了密码有效期和到期提醒（标准版）、且快到期时才有，可以借此提醒用户修改密码。

            `expiresIn` 等长整数在 JSON 里是字符串，用 `Number()` 转换。两个令牌都是不透明的字符串，不要解析它们的内容。

            ## 接口调用示例

            ### 完整的登录流程

            浏览器和 Node.js 18 以上都能运行，SM2 加密用 npm 包 `sm-crypto`。令牌保存在哪里由客户端决定，这里用一个变量代替；
            浏览器里的网站不要把令牌放在页面脚本读得到的地方（`localStorage`、普通 Cookie），应由自己的服务端保存在 HttpOnly Cookie 里：

            ```js
            import smCrypto from 'sm-crypto';

            const base = 'https://www.example.com';
            let tokens = null; // { accessToken, refreshToken, ... }

            // 十六进制转 Base64
            function hexToBase64(hex) {
              let binary = '';
              for (let i = 0; i < hex.length; i += 2) binary += String.fromCharCode(parseInt(hex.substring(i, i + 2), 16));
              return btoa(binary);
            }

            // 1. 加密密码：公钥是纯文本（不带引号），每次现取；cipherMode 取 1（C1C3C2），密文前补 04，再转成 Base64
            async function encryptPassword(plain) {
              const publicKey = (await (await fetch(`${base}/api/env/client-public-key`)).text()).trim();
              return hexToBase64('04' + smCrypto.sm2.doEncrypt(plain, publicKey, 1));
            }

            async function post(path, body) {
              const response = await fetch(`${base}/api${path}`, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(body),
              });
              if (!response.ok) throw new Error(`HTTP ${response.status}`); // 服务器故障：不要丢弃令牌，稍后重试
              return response.json();
            }

            // 2. 登录
            const data = await post('/auth/jwt/login', {
              username: 'zhangsan',
              password: await encryptPassword('明文密码'),
              browser: false, // App、小程序写 false；浏览器里不写
            });
            if (data.status === 0) {
              tokens = data.result;
            } else if (data.status === 1020) {
              // 双因子验证，见下面的示例
            } else if (data.status === 1010 || data.status === 1011) {
              // 先修改密码，见下面的示例，再重新登录
            } else {
              throw new Error(data.message);
            }

            // 3. 带访问令牌调用需要登录的接口；返回 401 时刷新一次再重试
            async function authFetch(path, options = {}) {
              const send = () => fetch(`${base}/api${path}`, {
                ...options,
                headers: { ...options.headers, Authorization: `Bearer ${tokens.accessToken}` },
              });
              let response = await send();
              if (response.status === 401) {
                const refreshed = await post('/auth/jwt/refresh-token', { refreshToken: tokens.refreshToken });
                if (refreshed.status !== 0) {
                  tokens = null; // 这次登录已经结束，回到登录页
                  throw new Error('登录已过期，请重新登录');
                }
                tokens = refreshed.result; // 两个令牌都换成返回的
                response = await send();
              }
              return response;
            }

            const me = await (await authFetch('/user/me')).json();

            // 4. 退出：结束这一次登录，删除本地令牌
            await post('/auth/jwt/logout', { refreshToken: tokens.refreshToken });
            tokens = null;
            ```

            ### 需要人机验证时

            同一 IP 登录失败几次之后要带人机验证。每次登录前问一次，需要时出一道字符题（`askUser` 代表让用户输入的界面）：

            ```js
            const body = { username: 'zhangsan', password: await encryptPassword('明文密码'), browser: false };
            const required = await (await fetch(`${base}/api/captcha/is-display`)).json(); // true 或 false
            if (required) {
              const captcha = await (await fetch(`${base}/api/captcha?type=char`)).json();
              // captcha.image 是 Base64 编码的 PNG：显示 'data:image/png;base64,' + captcha.image，让用户输入图中的 5 个字符
              body.captchaToken = captcha.token;
              body.captcha = await askUser(); // 不区分大小写
            }
            const data = await post('/auth/jwt/login', body);
            ```

            每道题只能提交一次，登录失败后要重新出题。

            ### 须先修改密码

            ```js
            let data = await post('/auth/jwt/login', body);
            if (data.status === 1010 || data.status === 1011) {
              const newPassword = await askUser(data.message); // 让用户输入新密码
              const changed = await fetch(`${base}/api/update-password`, {
                method: 'PUT',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ changeToken: data.result.changeToken, newPassword: await encryptPassword(newPassword) }),
              }).then((r) => r.json());
              if (changed.status !== 0) throw new Error(changed.message);
              // 用新密码重新登录
            }
            ```

            ### 双因子验证

            只有能登录控制台的账号会走到这一步。验证方式由全局设置决定，登录接口在 `result.method` 里给出：

            ```js
            let data = await post('/auth/jwt/login', body);
            if (data.status === 1020) {
              const { mfaToken, method, maskedMobile } = data.result;
              if (method === 'totp') {
                // 动态口令：没有发送这一步
                const code = await askUser('请输入验证器 App 上的 6 位动态口令');
                data = await post('/auth/jwt/mfa/verify', { mfaToken, code });
              } else {
                const sent = await post('/auth/jwt/mfa/send', { mfaToken });
                if (sent.status !== 0) throw new Error(sent.message);
                const code = await askUser(`验证码已发送到 ${maskedMobile}`);
                data = await post('/auth/jwt/mfa/verify', { mfaToken, shortMessageId: sent.result.shortMessageId, code });
              }
            }
            if (data.status === 0) {
              tokens = data.result;
            } else {
              throw new Error(data.message);
            }
            ```

            ## 注意事项

            - 带了过期、无效或所属的登录已经结束的访问令牌时，任何 `/api/…` 接口都返回 401，包括匿名可以调用的：刷新后重试，
              刷新被拒绝（`status` 不为 `0`）就删除令牌，按未登录处理。
            - 每一次登录在服务器上是一个登录会话。它在这几种情况下结束：调用退出接口；闲置超过 `browser` 对应的时间；到了最长期限；
              这个账号修改或重置了密码（各处的登录一起结束）；管理员把它强制下线；账号被锁定、禁用或注销。结束后访问令牌和刷新令牌都不能再用。
            - 配置文件没有设置 `jwt.secret` 时，程序每次启动随机生成密钥，重启后已签发的令牌全部失效，用户要重新登录；集群部署时各节点必须设置相同的值。
            - 程序默认不允许跨域调用。前端部署在另一个域名、由浏览器直接请求时，要在配置项 `ujcms.api-cors-allowed-origins` 里列出前端的来源，
              见[简介](https://docs.ujcms.com/start/introduction.html#vue-api)的“Vue + API”一节。
            """)
    @PostMapping("/login")
    public ResponseEntity<Body> login(@RequestBody @Valid LoginParams params, HttpServletRequest request) {
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        LoginOutcome outcome = loginService.authenticate(new LoginService.Attempt(params.username, params.password,
                params.captchaToken, params.captcha, params.browser, ip), LoginService.Policy.APP);
        return deliver(outcome, ip, request);
    }

    @Operation(summary = "发送双因子登录验证码。验证码发往账号登记的手机号码，验证方式是短信验证码时使用", description = """
            “[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口返回 `status` 为 `1020`、且 `result.method` 为 `sms` 时
            （安全设置开启了双因子验证，验证方式是短信验证码，高级版），用它给账号登记的手机号码发送登录验证码。号码取自账号，不能指定；
            请求体只有登录接口返回的 `mfaToken`。验证方式是动态口令（`method` 为 `totp`）时没有这一步，不必调用：调用了答复 `-1`，
            `mfaToken` 仍然有效，直接校验验证器 App 上的口令即可。

            匿名可以调用，凭 `mfaToken` 识别用户。`mfaToken` 是登录接口在密码校验通过后下发的挑战令牌，只用于发送和校验这两步，不能当访问令牌用，
            默认 10 分钟内有效（配置项 `ujcms.security.mfa-token-ttl-seconds`，单位秒）。

            返回 HTTP 200 和响应对象，看 `status`：

            - `0`：已发送。`result` 为 `{shortMessageId, maskedMobile, cooldownSeconds, codeLength}`：`shortMessageId` 是短信 ID（字符串），
              校验时原样提交；`maskedMobile` 是脱敏的号码，如 `138****8000`；`cooldownSeconds` 是距下次可以重发的秒数，可用于倒计时；
              `codeLength` 是验证码的位数。
            - `1021`：`mfaToken` 无效或已过期，或者账号已被禁用、手机号码已被清空。`message` 为“双因子验证已超时，请重新登录”，回到用户名密码一步。
            - `-1`：没有发送，`message` 为原因：“短信服务未开启”；“系统限制：同一手机号码或邮箱地址 60 秒内只能发送一次验证码，请稍后再试”；
              “系统限制：该账号 24 小时内获取登录验证码的次数已达上限，请稍后再试或联系管理员”（同一号码 24 小时内最多 20 条）；
              以“短信平台”开头的服务商错误；账号或 IP 被暂时锁定时的“用户登录失败次数超过限制次数”“IP登录失败次数超过限制次数”；
              验证方式是动态口令时的“验证方式是动态口令，不发送验证码。请输入验证器 App 上显示的 6 位数字”。

            60 秒内重复调用不会再发一条，返回刚发出、还没用过的那条验证码的 `shortMessageId`，`cooldownSeconds` 为剩余的秒数：
            用户关掉验证框马上重新登录，仍然用刚收到的验证码。登录验证码不需要人机验证，不占用短信设置的“IP每日最大量”。
            规则详见[安全设置](https://docs.ujcms.com/ops/security-settings.html#_3-3-登录过程)的“登录过程”一节。

            ## 接口调用示例

            完整的流程见“登录”接口的“短信双因子验证”示例。

            ```js
            const sent = await fetch('/api/auth/jwt/mfa/send', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify({ mfaToken }),
            }).then((r) => r.json());
            if (sent.status === 0) {
              shortMessageId = sent.result.shortMessageId; // 校验时提交
              startCountdown(sent.result.cooldownSeconds);
            } else if (sent.status === 1021) {
              // 超时：回到用户名密码一步
            } else {
              alert(sent.message);
            }
            ```
            """)
    @PostMapping("/mfa/send")
    public ResponseEntity<Body> mfaSend(@RequestBody @Valid MfaSendParams params, HttpServletRequest request) {
        return loginService.sendSecondFactor(params.mfaToken, LoginService.CARRIER_APP, request);
    }

    @Operation(summary = "校验双因子登录验证码。提交短信验证码或动态口令，通过后返回令牌，完成登录", description = """
            双因子登录的最后一步，按登录接口给出的验证方式提交：

            - 短信验证码（`method` 为 `sms`）：`mfaToken`、“[发送双因子登录验证码](https://docs.ujcms.com/api-docs/post-auth-jwt-mfa-send.html)”接口返回的
              `shortMessageId` 和用户收到的验证码 `code`。
            - 动态口令（`method` 为 `totp`）：`mfaToken` 和验证器 App 上当前显示的 6 位数字 `code`，不带 `shortMessageId`。

            `mfaToken` 和 `code` 必填，缺少时返回 HTTP 400。通过后返回的令牌与
            “[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口成功时相同（`status` 为 `0`，`result` 含 `accessToken`、`refreshToken` 等），
            这次登录的闲置时间沿用登录请求里的 `browser`。

            匿名可以调用。返回 HTTP 200 和响应对象，看 `status`：

            - `0`：登录成功。
            - `1021`：`mfaToken` 无效或已过期（默认 10 分钟），`message` 为“双因子验证已超时，请重新登录”，回到用户名密码一步。
            - `-1`：“手机验证码不正确”，改正后可以再提交；“验证码已失效，请重新获取”，验证码已过期、已输错 3 次或 `shortMessageId` 不对，
              要重新调用发送接口；“动态口令不正确。请输入验证器 App 上当前显示的 6 位数字；每个口令只能用一次”，等 App 换出下一个口令再提交；
              “用户登录失败次数超过限制次数”“IP登录失败次数超过限制次数”，已被暂时锁定。

            输错验证码、动态口令与输错密码一样，计入账号和 IP 的登录失败次数，达到安全设置的上限后被锁定。
            短信验证码的有效时间取 **全局设置 › 短信设置** 的“验证码有效时间”（默认 10 分钟）。动态口令每 30 秒换一个，
            服务器接受当前这一个和前后各一个，用过的不能再用；手机和服务器的时间相差超过半分钟左右时会一直不对。

            ## 接口调用示例

            ```js
            const data = await fetch('/api/auth/jwt/mfa/verify', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify({ mfaToken, shortMessageId, code: '386521' }),
            }).then((r) => r.json());
            if (data.status === 0) {
              saveTokens(data.result); // 与登录成功时相同
            } else if (data.status === 1021) {
              // 超时：回到用户名密码一步
            } else {
              alert(data.message);
            }
            ```
            """)
    @PostMapping("/mfa/verify")
    public ResponseEntity<Body> mfaVerify(@RequestBody @Valid MfaVerifyParams params, HttpServletRequest request) {
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        LoginOutcome outcome = loginService.verifySecondFactor(params.mfaToken, LoginService.CARRIER_APP,
                params.shortMessageId, params.code, ip);
        return deliver(outcome, ip, request);
    }

    /**
     * 登录成功时开一个应用会话并返回令牌；其它结果原样答复
     */
    private ResponseEntity<Body> deliver(LoginOutcome outcome, String ip, HttpServletRequest request) {
        if (!(outcome instanceof LoginOutcome.Success success)) {
            return LoginService.respond(outcome, request);
        }
        LoginSession session = loginSessionService.openApp(success.user(), success.method(), success.browser(), ip,
                request.getHeader(HttpHeaders.USER_AGENT));
        return Responses.ok(tokenResult(session, success.remainingDays()));
    }

    /**
     * 会话当前这一代的令牌。同一代的刷新令牌每次都是同一个字符串
     */
    private JwtTokenResult tokenResult(LoginSession session, @Nullable Integer remainingDays) {
        LoginTokens.Pair pair = loginTokens.pair(session);
        return new JwtTokenResult(pair.accessToken(), pair.expiresIn(), pair.refreshToken(), pair.refreshExpiresIn(),
                remainingDays);
    }

    @Operation(summary = "退出登录。结束这一次登录", description = """
            结束刷新令牌所属的这一次登录：它的访问令牌和刷新令牌随即失效，并在 **日志 → 登录日志** 里记一条退出。
            同一个账号在别的设备上的登录不受影响。客户端退出时调用这个接口，再删除本地保存的访问令牌和刷新令牌。

            匿名可以调用，请求体为 `{refreshToken}`，即登录或上次刷新时返回的刷新令牌。返回 HTTP 200 和响应对象，`status` 总是 `0`：
            刷新令牌无效，或者这次登录此前已经结束时，什么也不做、不记日志。不论返回什么，客户端都删除本地令牌。
            请求头不要带访问令牌：带了已失效的访问令牌，任何 `/api/…` 接口都返回 401。

            ## 接口调用示例

            ```js
            const refreshToken = tokens && tokens.refreshToken;
            tokens = null; // 先删除本地保存的令牌
            if (refreshToken) {
              await fetch('/api/auth/jwt/logout', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ refreshToken }),
              }).catch(() => {});
            }
            ```

            ## 注意事项

            - 只删除本地令牌而不调用这个接口时，服务器不知道用户退出了，这次登录要等到闲置超时才结束。
            - 要让一个账号在各处的登录一起结束，修改它的密码；管理员也可以在控制台的在线会话里把某一次登录强制下线。
            """)
    @PostMapping("/logout")
    public ResponseEntity<Body> logout(@RequestBody RefreshTokenParams params, HttpServletRequest request) {
        LoginSession session = sessionOf(params.refreshToken);
        // 已经结束的会话不再记一条退出：否则拿着旧令牌的人可以反复往登录日志里写
        if (session != null && loginSessionService.end(session.getId(), LoginSession.END_LOGOUT)) {
            loginLogService.logout(session.getUserId(), Servlets.getRemoteAddr(request, props.getIpProxyDepth()));
        }
        return Responses.ok();
    }

    @Operation(summary = "刷新令牌。用刷新令牌换新的访问令牌和刷新令牌", description = """
            访问令牌默认 30 分钟过期，用刷新令牌换一对新的，不必让用户重新输入密码。常见做法是请求返回 401 时刷新一次再重试。

            匿名可以调用，请求体为 `{refreshToken}`：登录或上次刷新时返回的刷新令牌。返回 HTTP 200 和响应对象：

            - `status` 为 `0`：`result` 与登录成功时相同，`accessToken`、`refreshToken` 都是新的，一律用返回值替换本地保存的两个令牌。
              `refreshExpiresIn` 是这次登录最长还能保持多少秒。没有 `remainingDays`。
            - `status` 为 `-1`：这次登录已经结束，或者刷新令牌无效。删除本地令牌，让用户重新登录。

            **每个刷新令牌只能用一次**，刷新之后旧的作废：

            - 刷新的响应没有收到（断网、程序被挂起）时，用手里的旧刷新令牌再刷新一次，得到的是与上一次完全相同的一对新令牌。
              几个请求同时刷新也是这样，各自得到同一对。
            - 新的访问令牌被用过之后，旧的刷新令牌只再保留 10 秒（留给同时发出、还在路上的请求），随后彻底作废。此后它再被提交，
              说明令牌被复制过：这次登录立即结束，登录日志里记一条“刷新令牌被重复使用”，新旧令牌都不能再用，用户要重新登录。

            这次登录的最长期限从登录时算起，默认 365 天（配置项 `jwt.refreshExpires`，单位天），刷新不会延长它，到期后只能重新登录。
            闲置的时间从最后一次调用接口或刷新算起，见“[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口的 `browser` 参数。

            ## 接口调用示例

            ```js
            async function refreshTokens() {
              const response = await fetch('/api/auth/jwt/refresh-token', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ refreshToken: tokens.refreshToken }),
              });
              if (!response.ok) throw new Error('服务器暂时不可用'); // 保留令牌，稍后重试
              const data = await response.json();
              if (data.status !== 0) {
                tokens = null; // 这次登录已经结束
                throw new Error('登录已过期，请重新登录');
              }
              tokens = data.result;
            }
            ```

            带令牌调用接口、遇到 401 刷新再重试的完整写法，见“[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口的示例。

            ## 注意事项

            - 几个请求同时返回 401 时，只发一次刷新请求，其它请求等它完成后用新的访问令牌重试。
            - 只在 `status` 不为 `0` 时删除本地令牌。网络错误和 HTTP 5xx 是暂时的故障，令牌仍然有效，删掉它用户就得重新登录。
            - 刷新之后把返回的两个令牌都保存下来再使用。只换访问令牌、不换刷新令牌的客户端，下一次刷新会被当作重复使用。
            """)
    @PostMapping("/refresh-token")
    public ResponseEntity<Body> refreshToken(@RequestBody RefreshTokenParams params, HttpServletRequest request) {
        AppToken token = LoginTokens.parseApp(params.refreshToken);
        LoginSession session = sessionOf(params.refreshToken);
        if (token == null || session == null || session.isDead(OffsetDateTime.now())) {
            return Responses.failure("refresh token is invalid or the login has ended");
        }
        User user = userService.select(session.getUserId());
        if (user == null || user.isDisabled()) {
            return Responses.failure("user not found or user is disabled");
        }
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        RefreshOutcome outcome = loginSessionService.refresh(session, token.generation(), ip);
        if (outcome == RefreshOutcome.REUSED) {
            // 作废的刷新令牌又被提交：令牌被复制过。会话已结束，记下是从哪里提交的
            logger.warn("Refresh token reused, login session ended. user: {}, session: {}, IP: {}",
                    user.getUsername(), session.getId(), ip);
            loginLogService.loginFailure(user.getId(), user.getUsername(), ip, LoginLog.STATUS_REFRESH_TOKEN_REUSED);
        }
        if (outcome == RefreshOutcome.REUSED || outcome == RefreshOutcome.ENDED) {
            return Responses.failure("refresh token is invalid or the login has ended");
        }
        return Responses.ok(tokenResult(session, null));
    }

    /**
     * 刷新令牌所属的会话。令牌格式不对、不是刷新令牌、校验码不符、会话不存在时返回 {@code null}
     */
    @Nullable
    private LoginSession sessionOf(@Nullable String refreshToken) {
        AppToken token = LoginTokens.parseApp(refreshToken);
        if (token == null || !token.isRefresh()) {
            return null;
        }
        LoginSession session = loginSessionService.selectChecked(token.sessionId());
        return session != null && loginTokens.verify(token, session) ? session : null;
    }

    @Schema(name = "JwtAuthController.LoginParams", description = "登录参数")
    public static class LoginParams {
        @NotNull
        @Schema(description = "用户名。不能用邮箱、手机号码登录")
        public String username;
        @NotNull
        @Schema(description = "SM2 加密后的密码（Base64），不能提交明文")
        public String password;
        @Schema(description = "人机验证的题目令牌，即获取验证码题目时返回的 `token`。同一 IP 登录失败达到“IP验证码次数”后才要求")
        public String captchaToken;
        @Schema(description = "人机验证的答案")
        public String captcha;
        @Schema(description = "是否浏览器。`true`（默认）时这次登录闲置超过访问令牌的有效期即结束，`false`（App、小程序）时为 30 天")
        public boolean browser = true;
    }

    @Schema(name = "JwtAuthController.MfaSendParams", description = "发送双因子登录验证码参数")
    public static class MfaSendParams {
        @NotBlank
        @Schema(description = "双因子挑战令牌。口令校验通过后由登录接口下发")
        public String mfaToken;
    }

    @Schema(name = "JwtAuthController.MfaVerifyParams", description = "校验双因子登录验证码参数")
    public static class MfaVerifyParams {
        @NotBlank
        @Schema(description = "双因子挑战令牌。口令校验通过后由登录接口下发")
        public String mfaToken;
        @Nullable
        @Schema(description = "短信ID。发送双因子登录验证码时返回的 `shortMessageId`；验证方式是动态口令（`method` 为 `totp`）时不填")
        public Long shortMessageId;
        @NotBlank
        @Schema(description = "收到的短信验证码，或验证器 App 上显示的 6 位动态口令")
        public String code;
    }

    /**
     * 双因子挑战。口令校验通过后下发，此时才向用户提示验证码将发往哪个号码（脱敏）——只知道用户名的人看不到该提示。
     */
    @Schema(name = "JwtAuthController.SecondFactorChallenge", description = "双因子挑战")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SecondFactorChallenge(
            @Schema(description = "双因子挑战令牌") String mfaToken,
            @Schema(description = "脱敏的手机号码。只有短信验证码有") @Nullable String maskedMobile,
            @Schema(description = "验证方式。`sms`：短信验证码，先调用发送接口；`totp`：动态口令，直接提交验证器 App 上的 6 位数字")
            String method,
            @Schema(description = "账号还没有登记动态口令，要先登记。只在控制台登录时出现", hidden = true)
            @Nullable Boolean setupRequired) {
    }

    /**
     * 登记动态口令用的信息。只在控制台登录、开始登记时返回这一次
     *
     * @param secret 密钥（Base32），无法扫码时手工输入
     * @param uri    生成二维码的地址
     */
    @Schema(hidden = true)
    public record TotpSetupResult(String secret, String uri) {
    }

    /**
     * 须先修改密码。口令校验通过后下发修改口令凭据，客户端凭它和新口令调用修改密码接口。
     */
    @Schema(name = "JwtAuthController.PasswordChangeChallenge", description = "须先修改密码")
    public record PasswordChangeChallenge(
            @Schema(description = "修改密码凭据。10 分钟内有效，只能用一次") String changeToken) {
    }

    @Schema(name = "JwtAuthController.MfaSendResult", description = "发送双因子登录验证码响应")
    public record MfaSendResult(
            @Schema(description = "短信ID") Long shortMessageId,
            @Schema(description = "脱敏的手机号码") String maskedMobile,
            @Schema(description = "距下次可发送的剩余秒数") int cooldownSeconds,
            @Schema(description = "验证码长度") int codeLength) {
    }

    @Schema(name = "JwtAuthController.RefreshTokenParams", description = "RefreshToken参数")
    public static class RefreshTokenParams {
        @NotNull
        @Schema(description = "刷新令牌。登录或上次刷新时返回的 `refreshToken`")
        public String refreshToken;
    }

    /**
     * 令牌响应体。
     */
    @Schema(name = "JwtAuthController.JwtTokenResult", description = "令牌响应")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record JwtTokenResult(
            @Schema(description = "访问令牌") String accessToken,
            @Schema(description = "访问令牌的有效期（秒）") long expiresIn,
            @Schema(description = "刷新令牌。每个只能用一次") String refreshToken,
            @Schema(description = "这次登录最长还能保持的时间（秒）") long refreshExpiresIn,
            @Schema(description = "密码剩余有效天数（即将过期时下发）") @Nullable Integer remainingDays) {
    }
}
