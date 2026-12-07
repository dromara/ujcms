package com.ujcms.cms.core.security.spi;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.User;
import org.jspecify.annotations.Nullable;

/**
 * 第二因子校验 SPI（双因素认证）。
 * <p>
 * 每种验证方式一个实现，登录流程按全局设置里选定的方式（{@code Config.Security#getTwoFactorMethod}）取用：
 * {@link SmsSecondFactorProvider} 短信验证码，{@link TotpSecondFactorProvider} 动态口令。
 * 测评机构要求别的因子（SM2 软证书、USBKey）时，新增一个实现并注册为 Bean，{@code LoginService} 按 {@link #method()} 取到它；
 * 但只加一个实现还不够：设置项的取值是写死的两种（{@code Config.Security} 的 {@code twoFactorMethod} 用
 * {@code @Pattern} 限定为 {@code sms}、{@code totp}），登录流程和 {@code TwoFactorGuard#usesSms} 把“不是动态口令”
 * 当作短信，发送验证码、登记验证器这两步也在 {@code LoginService} 里，控制台的验证对话框按这两种方式显示——
 * 新的因子要把这几处一并改到。
 * <p>
 * 实现只管“这一次提交的凭据对不对”。登录失败次数的累计、账号锁定由调用方统一处理（{@code LoginThrottle#verifyCode}）。
 *
 * @author PONY
 */
public interface SecondFactorProvider {
    /**
     * 验证方式的名称，与全局设置里保存的取值相同（{@code sms}、{@code totp}）；
     * 同时是登录会话里记下的登录方式（{@code LoginSession#getMethod}）
     */
    String method();

    /**
     * 账号是否已经具备这种因子，可以直接进入验证这一步：短信看有没有登记手机号码，动态口令看有没有登记验证器
     */
    boolean isEnrolled(User user);

    /**
     * 校验第二因子是否通过。
     *
     * @param user      已经通过口令校验的用户
     * @param messageId 短信记录 ID。只有短信验证码用得到
     * @param code      用户提交的验证码
     * @param config    全局设置
     * @return 校验通过返回 {@code true}
     */
    boolean validate(User user, @Nullable Long messageId, @Nullable String code, Config config);
}
