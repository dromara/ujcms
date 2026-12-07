package com.ujcms.cms.core.component;

import com.ujcms.cms.core.domain.User;
import org.jspecify.annotations.Nullable;

/**
 * 登录流程（{@link LoginService}）的结果。各个登录入口按自己的方式把它交给客户端：控制台写会话 Cookie，
 * 应用返回令牌，前台登录页建立服务器会话。
 *
 * @author PONY
 */
public sealed interface LoginOutcome {
    /**
     * 全部鉴别步骤通过，可以开始登录会话。登录成功的记录（失败次数清零、最后登录时间、登录日志）已经写好
     *
     * @param user          用户
     * @param method        登录方式，见 {@code LoginSession#METHOD_PASSWORD}
     * @param browser       是否浏览器访问（应用登录接口的 {@code browser} 参数）
     * @param remainingDays 口令还有几天过期。只在开启了到期提醒且快到期时有值
     */
    record Success(User user, String method, boolean browser, @Nullable Integer remainingDays) implements LoginOutcome {
    }

    /**
     * 口令正确，但要先修改口令才能登录
     *
     * @param status      响应状态码：1010 首次登录强制改密，1011 口令已过期
     * @param message     消息代码
     * @param changeToken 修改口令凭据
     */
    record ChangeRequired(User user, int status, String message, String changeToken) implements LoginOutcome {
    }

    /**
     * 口令正确，还要完成第二因子验证
     *
     * @param mfaToken      挑战令牌
     * @param method        验证方式：{@code sms} 短信验证码，{@code totp} 动态口令
     * @param maskedMobile  脱敏的手机号码。只有短信验证码有
     * @param setupRequired 账号还没有登记动态口令，要先登记（只在控制台登录时出现）
     */
    record SecondFactor(User user, String mfaToken, String method, @Nullable String maskedMobile,
                        boolean setupRequired) implements LoginOutcome {
    }

    /**
     * 登录失败
     *
     * @param status  响应状态码：-1 失败，1021 双因子挑战已失效
     * @param reason  记入登录日志的状态，见 {@code LoginLog#STATUS_PASSWORD_WRONG} 等；没有记日志的为 -1
     * @param message 消息代码
     * @param args    消息参数
     */
    record Failure(int status, short reason, String message, Object... args) implements LoginOutcome {
    }
}
