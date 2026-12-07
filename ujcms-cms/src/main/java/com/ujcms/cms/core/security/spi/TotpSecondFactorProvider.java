package com.ujcms.cms.core.security.spi;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.UserTotpService;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 第二因子：动态口令（手机上的验证器 App 按共享密钥和当前时间算出的 6 位数字，RFC 6238）。不依赖任何外部通道，
 * 没有短信出口的内网环境也能用。
 * <p>
 * 还没有登记的账号在登录控制台时登记：开始登记后输对的第一个口令即完成登记（{@link UserTotpService#check}）。
 *
 * @author PONY
 */
@Component
public class TotpSecondFactorProvider implements SecondFactorProvider {
    private final UserTotpService userTotpService;

    public TotpSecondFactorProvider(UserTotpService userTotpService) {
        this.userTotpService = userTotpService;
    }

    @Override
    public String method() {
        return Config.Security.TWO_FACTOR_TOTP;
    }

    @Override
    public boolean isEnrolled(User user) {
        return userTotpService.isEnrolled(user.getId());
    }

    @Override
    public boolean validate(User user, @Nullable Long messageId, @Nullable String code, Config config) {
        return userTotpService.check(user.getId(), code);
    }
}
