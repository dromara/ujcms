package com.ujcms.cms.core.web.api;

import com.google.common.collect.ImmutableMap;
import com.ujcms.cms.core.component.SmsCodeSender;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.ShortMessage;
import com.ujcms.cms.core.security.PiiNormalizer;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.ShortMessageService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.captcha.CaptchaTokenService;
import com.ujcms.common.security.Secures;
import com.ujcms.common.sms.IpSmsCounterService;
import com.ujcms.common.sms.SmsCooldownCache;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Responses.Body;
import com.ujcms.common.web.Servlets;
import com.ujcms.common.web.exception.Http400Exception;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

import java.time.OffsetDateTime;
import java.util.Set;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 短信验证码 Controller
 *
 * @author PONY
 */
@Tag(name = "短信接口", description = "发送短信、邮件验证码和提交前预先检查验证码，供注册、找回密码、修改手机号码和邮箱使用。没有对应的模板标签；默认主题的“获取验证码”对话框调用它们。")
@RestController
@RequestMapping({API + "/sms", FRONTEND_API + "/sms"})
public class SmsController {
    /**
     * 公开接口允许发送的手机验证码用途。“测试”只能由后台发送；“登录”没有任何校验方；“双因子登录”只能在口令校验通过后
     * 由登录流程发往账号登记的号码（见 {@code JwtAuthController#mfaSend}），不接受匿名请求指定号码。
     * 验证码与用途绑定（见 {@link ShortMessageService#validateCode}），不在此列的用途发出去也无处可用，只会白白消耗短信。
     */
    private static final Set<Short> MOBILE_USAGES = Set.of(ShortMessage.USAGE_REGISTER,
            ShortMessage.USAGE_RESET_PASSWORD, ShortMessage.USAGE_MODIFY_MOBILE);
    /**
     * 公开接口允许发送的邮件验证码用途
     */
    private static final Set<Short> EMAIL_USAGES = Set.of(ShortMessage.USAGE_REGISTER,
            ShortMessage.USAGE_RESET_PASSWORD, ShortMessage.USAGE_MODIFY_EMAIL);

    private final ConfigService configService;
    private final ShortMessageService shortMessageService;
    private final SmsCodeSender smsCodeSender;
    private final IpSmsCounterService ipSmsCounterService;
    private final SmsCooldownCache smsCooldownCache;
    private final CaptchaTokenService captchaTokenService;
    private final Props props;

    public SmsController(ConfigService configService, ShortMessageService shortMessageService,
                         SmsCodeSender smsCodeSender, IpSmsCounterService ipSmsCounterService,
                         SmsCooldownCache smsCooldownCache, CaptchaTokenService captchaTokenService, Props props) {
        this.configService = configService;
        this.shortMessageService = shortMessageService;
        this.smsCodeSender = smsCodeSender;
        this.ipSmsCounterService = ipSmsCounterService;
        this.smsCooldownCache = smsCooldownCache;
        this.captchaTokenService = captchaTokenService;
        this.props = props;
    }

    @Operation(summary = "发送短信验证码。向手机号码发送验证码", description = """
            给一个手机号码发送短信验证码，返回短信 ID `shortMessageId`。用户收到验证码后，把号码、短信 ID 和验证码一起提交给
            “[会员注册](https://docs.ujcms.com/api-docs/post-register.html)”“[重置密码](https://docs.ujcms.com/api-docs/put-reset-password.html)”
            “[修改手机号码](https://docs.ujcms.com/api-docs/put-settings-mobile.html)”接口。默认主题的“获取短信验证码”对话框用它。

            匿名可以调用。请求体：

            - `receiver`：手机号码，其中的空格、`-` 等分隔符会被去掉。
            - `usage`：用途，只能是 `1`（注册）、`4`（找回密码）、`5`（修改手机号码），其它值返回 HTTP 400。
              验证码与用途绑定，为注册发送的不能用来找回密码。
            - `captcha`、`captchaToken`：人机验证的答案和题目令牌。每次都要可见的题（字符、滑块、第三方厂商），不接受 `pow`，
              见“[获取验证码题目](https://docs.ujcms.com/api-docs/get-captcha.html)”接口。

            返回 HTTP 200 和响应对象，看 `status`：

            - `0`：已发送，`result` 为 `{"shortMessageId": "1876543210987654321"}`，ID 是字符串。
            - `-1`：没有发送，`message` 为原因，按检查的先后：“图片验证码不正确”（答案不对或题目已用过，重新出题）；
              “系统限制：当前IP发送验证码次数已达上限，请稍后再试”（短信设置的“IP每日最大量”，默认每个 IP 每天 100 条）；
              “短信服务未开启”；“系统限制：同一手机号码或邮箱地址 60 秒内只能发送一次验证码，请稍后再试”；
              “系统限制：同一手机号码或邮箱地址 24 小时内最多发送 5 条验证码，请明天再试”（同一号码的每日上限，不能设置；双因子登录的验证码另计）；
              以“短信平台”开头的服务商错误。

            - 不检查号码是否已注册：找回密码时号码没有登记在任何账号上，验证码照常发出，提交时才提示“手机号码不存在”；注册时号码已被使用，提交注册时才提示。
            - 人机验证的题在检查其它限制之前就用掉了，发送被拒绝后要重新出题。
            - 验证码的位数和有效时间取 **全局设置 › 短信设置** 的“验证码长度”（默认 6 位）和“验证码有效时间”（默认 10 分钟）。
              一条验证码只能成功使用一次，输错 3 次作废。每次发送都生成新的短信 ID，提交时用最后一次返回的 ID 和最后收到的验证码。

            限制详见[短信与邮件服务](https://docs.ujcms.com/ops/sms-email.html#四、发送限制)的“发送限制”一节。

            ## 接口调用示例

            ### 主题模板

            `cap` 是 `window.UjcmsCaptcha.mount(…)` 挂载的人机验证组件，发送验证码时不写 `scope`，总是出可见的题：

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function sendMobileCode(cap, mobile) {
                try {
                  var answer = await cap.answer();
                  await window.fetchCsrf();
                  var res = await window.request('POST', '${api}/sms/mobile', {
                    receiver: mobile,
                    usage: 1,
                    captcha: answer.captcha,
                    captchaToken: answer.captchaToken,
                  });
                  return res.result.shortMessageId;
                } finally {
                  cap.refresh(); // 每道题只能用一次
                }
              }
            </script>
            ```

            ### App

            ```js
            const captcha = await fetch('/api/captcha?type=char').then((r) => r.json());
            // 显示 'data:image/png;base64,' + captcha.image，让用户输入图中的字符
            const sent = await fetch('/api/sms/mobile', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify({ receiver: '13800138000', usage: 4, captcha: '7KX2P', captchaToken: captcha.token }),
            }).then((r) => r.json());
            if (sent.status !== 0) throw new Error(sent.message);
            const mobileMessageId = sent.result.shortMessageId; // 提交时作为 mobileMessageId
            ```
            """)
    @PostMapping("/mobile")
    public ResponseEntity<Body> mobileMessage(@RequestBody @Valid ShortMessageParams params,
                                              HttpServletRequest request) {
        if (!MOBILE_USAGES.contains(params.usage)) {
            throw new Http400Exception("usage not allowed: " + params.usage);
        }
        // 验证码是否正确
        if (!captchaTokenService.validateCaptcha(params.captchaToken, params.captcha)) {
            return Responses.failure(request, "error.captchaIncorrect");
        }
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        Config.Sms sms = configService.getUnique().getSms();
        SmsCodeSender.SendResult result = smsCodeSender.sendMobileCode(params.receiver, params.usage, ip, sms);
        if (!result.isSuccess()) {
            return result.toFailure(request);
        }
        return Responses.ok(ImmutableMap.of("shortMessageId", result.getMessage().getId()));
    }

    @Operation(summary = "发送邮件验证码。向邮箱地址发送验证码", description = """
            给一个邮箱地址发送验证码邮件，返回 ID `shortMessageId`。用户收到验证码后，把邮箱、ID 和验证码一起提交给
            “[会员注册](https://docs.ujcms.com/api-docs/post-register.html)”“[重置密码](https://docs.ujcms.com/api-docs/put-reset-password.html)”
            “[修改邮箱](https://docs.ujcms.com/api-docs/put-settings-email.html)”接口。默认主题的“获取邮件验证码”对话框用它。

            匿名可以调用。请求体与“[发送短信验证码](https://docs.ujcms.com/api-docs/post-sms-mobile.html)”接口相同：

            - `receiver`：邮箱地址。
            - `usage`：用途，只能是 `1`（注册）、`4`（找回密码）、`6`（修改邮箱地址），其它值返回 HTTP 400。验证码与用途绑定。
            - `captcha`、`captchaToken`：人机验证的答案和题目令牌，每次都要可见的题，不接受 `pow`。

            返回 HTTP 200 和响应对象，看 `status`：

            - `0`：已发送，`result` 为 `{"shortMessageId": "1876543210987654321"}`，ID 是字符串。
            - `-1`：没有发送，`message` 为原因，按检查的先后：“图片验证码不正确”；
              “系统限制：当前IP发送验证码次数已达上限，请稍后再试”（邮件设置的“IP每日最大量”，默认每个 IP 每天 100 封，与短信分开计数）；
              “邮件服务未开启”（没有填 SMTP 服务器）；“系统限制：同一手机号码或邮箱地址 60 秒内只能发送一次验证码，请稍后再试”；
              “系统限制：同一手机号码或邮箱地址 24 小时内最多发送 5 条验证码，请明天再试”（同一邮箱地址的每日上限，不能设置）。
            - SMTP 服务器连接或认证失败时返回 HTTP 500。

            - 不检查邮箱是否已注册，提交时才提示“邮箱地址不存在”“邮箱地址已被注册”。人机验证的题在检查其它限制之前就用掉了。
            - 验证码的位数和有效时间取 **全局设置 › 邮件设置** 的“验证码长度”（默认 6 位）和“验证码有效时间”（默认 20 分钟）；
              邮件的标题和正文也在那里设置，见[短信与邮件服务](https://docs.ujcms.com/ops/sms-email.html#验证码邮件的标题和正文)的“验证码邮件的标题和正文”一节。
            - 一条验证码只能成功使用一次，输错 3 次作废。每次发送都生成新的 ID，提交时用最后一次返回的 ID 和最后收到的验证码。

            ## 接口调用示例

            写法与“发送短信验证码”接口相同，地址换成 `/sms/email`，`receiver` 填邮箱地址。主题模板里：

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function sendEmailCode(cap, email) {
                try {
                  var answer = await cap.answer();
                  await window.fetchCsrf();
                  var res = await window.request('POST', '${api}/sms/email', {
                    receiver: email,
                    usage: 6,
                    captcha: answer.captcha,
                    captchaToken: answer.captchaToken,
                  });
                  return res.result.shortMessageId; // 修改邮箱时作为 emailMessageId 提交
                } finally {
                  cap.refresh();
                }
              }
            </script>
            ```
            """)
    @PostMapping("/email")
    public ResponseEntity<Body> emailMessage(@RequestBody @Valid ShortMessageParams params,
                                             HttpServletRequest request) {
        if (!EMAIL_USAGES.contains(params.usage)) {
            throw new Http400Exception("usage not allowed: " + params.usage);
        }
        // 验证码是否正确
        if (!captchaTokenService.validateCaptcha(params.captchaToken, params.captcha)) {
            return Responses.failure(request, "error.captchaIncorrect");
        }
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        Config.Email emailConfig = configService.getUnique().getEmail();
        // IP发送短信是否超过限制次数
        if (ipSmsCounterService.isExcessive(IpSmsCounterService.CHANNEL_EMAIL, ip, emailConfig.getMaxPerIp())) {
            return Responses.failure(request, "error.ipSendSmsExcessive");
        }
        // 短信功能未开启
        if (StringUtils.isBlank(emailConfig.getHost())) {
            return Responses.failure(request, "error.emailNotEnabled");
        }
        // 地址按规范形式（去首尾空白、小写）发送和记录：冷却和每日上限都按它计，换个大小写不算另一个地址
        String receiver = PiiNormalizer.normalizeEmail(params.receiver);
        if (receiver == null) {
            throw new Http400Exception("receiver is not a valid email address");
        }
        // 同一邮箱地址是否处于发送冷却中
        String cooldownKey = SmsCooldownCache.key(receiver);
        if (smsCooldownCache.isCoolingDown(cooldownKey)) {
            return Responses.failure(request, "error.codeSendCooldown", SmsCooldownCache.EXPIRES_SECONDS);
        }
        // 同一邮箱地址的每日上限
        if (shortMessageService.countPublicSince(receiver, OffsetDateTime.now().minusDays(1))
                >= SmsCodeSender.RECEIVER_DAILY_LIMIT) {
            return Responses.failure(request, "error.receiverSendExcessive", SmsCodeSender.RECEIVER_DAILY_LIMIT);
        }
        String code = Secures.randomNumeric(emailConfig.getCodeLength());
        String text = Strings.CS.replace(emailConfig.getText(), "${code}", code);
        emailConfig.sendMail(new String[]{receiver}, emailConfig.getSubject(), text);
        smsCooldownCache.start(cooldownKey);
        ipSmsCounterService.updateCount(IpSmsCounterService.CHANNEL_EMAIL, ip);
        ShortMessage shortMessage = shortMessageService.insertEmailMessage(receiver, code, ip, params.usage);
        return Responses.ok(ImmutableMap.of("shortMessageId", shortMessage.getId()));
    }

    @Operation(summary = "检查短信验证码。提交前预先检查，不作废验证码", description = """
            在提交注册、重置密码等表单之前，先检查用户填的短信验证码对不对，用于在表单上即时提示。验证码不作废，答对后照常随表单提交。

            匿名可以调用。返回布尔值：

            - `true`：验证码正确，仍然有效。
            - `false`：验证码不对，或者参数没写、位数与短信设置的“验证码长度”不同、号码与发送时不同、验证码已过期、已用过、已作废。
              位数正确而答错时计入这条验证码的尝试次数：一条验证码一共只能校验 3 次（包括正式提交），输错 3 次作废。

            不检查用途：为注册发送的验证码在这里也会返回 `true`，提交给重置密码接口时仍然通不过。双因子登录的验证码不能用它检查，总是 `false`。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function checkMobileCode(mobile, mobileMessageId, code) {
                var url = '${api}/sms/mobile/try?mobile=' + encodeURIComponent(mobile)
                  + '&mobileMessageId=' + mobileMessageId + '&mobileMessageValue=' + encodeURIComponent(code);
                return (await (await fetch(url)).json()) === true;
              }
            </script>
            ```
            """)
    @GetMapping("/mobile/try")
    public boolean tryMobile(@Parameter(description = "短信验证码的ID，即发送短信验证码时返回的 `shortMessageId`") Long mobileMessageId,
                             @Parameter(description = "发送验证码时的手机号码") String mobile,
                             @Parameter(description = "用户填的短信验证码") String mobileMessageValue) {
        if (mobileMessageId == null || StringUtils.isBlank(mobileMessageValue)) {
            return false;
        }
        Config.Sms sms = configService.getUnique().getSms();
        return shortMessageService.tryCode(mobileMessageId, mobile, mobileMessageValue,
                sms.getCodeExpires(), sms.getCodeLength());
    }

    @Operation(summary = "检查邮件验证码。提交前预先检查，不作废验证码", description = """
            在提交注册、重置密码等表单之前，先检查用户填的邮件验证码对不对，用于在表单上即时提示。验证码不作废，答对后照常随表单提交。

            匿名可以调用。返回布尔值：

            - `true`：验证码正确，仍然有效。
            - `false`：验证码不对，或者参数没写、位数与邮件设置的“验证码长度”不同、邮箱与发送时不同、验证码已过期、已用过、已作废。
              位数正确而答错时计入这条验证码的尝试次数：一条验证码一共只能校验 3 次（包括正式提交），输错 3 次作废。

            不检查用途：为注册发送的验证码在这里也会返回 `true`，提交给重置密码接口时仍然通不过。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function checkEmailCode(email, emailMessageId, code) {
                var url = '${api}/sms/email/try?email=' + encodeURIComponent(email)
                  + '&emailMessageId=' + emailMessageId + '&emailMessageValue=' + encodeURIComponent(code);
                return (await (await fetch(url)).json()) === true;
              }
            </script>
            ```
            """)
    @GetMapping("/email/try")
    public boolean tryEmail(@Parameter(description = "邮件验证码的ID，即发送邮件验证码时返回的 `shortMessageId`") Long emailMessageId,
                            @Parameter(description = "发送验证码时的邮箱地址") String email,
                            @Parameter(description = "用户填的邮件验证码") String emailMessageValue) {
        if (emailMessageId == null || StringUtils.isBlank(emailMessageValue)) {
            return false;
        }
        Config.Email emailConfig = configService.getUnique().getEmail();
        return shortMessageService.tryCode(emailMessageId, email, emailMessageValue,
                emailConfig.getCodeExpires(), emailConfig.getCodeLength());
    }

    @Schema(name = "SmsController.ShortMessageParams", description = "短信验证码参数")
    public static class ShortMessageParams {
        @Schema(description = "人机验证的题目令牌，即获取验证码题目时返回的 `token`。必填，只接受可见的题")
        public String captchaToken;
        @Schema(description = "人机验证的答案。必填")
        public String captcha;
        @Schema(description = "接收人。发送短信验证码时为手机号码，发送邮件验证码时为邮箱地址")
        @NotBlank
        public String receiver;
        @Schema(description = "用途。`1` 注册、`4` 找回密码；发送短信验证码另可用 `5` 修改手机号码，发送邮件验证码另可用 `6` 修改邮箱地址。其它值返回 400")
        @Min(0)
        @Max(6)
        public short usage;
    }
}
