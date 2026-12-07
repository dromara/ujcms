package com.ujcms.cms.core.security.spi;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.ShortMessage;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.PiiNormalizer;
import com.ujcms.cms.core.service.ShortMessageService;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 第二因子：短信验证码。验证码发往账号登记的手机号码。
 *
 * @author PONY
 */
@Component
public class SmsSecondFactorProvider implements SecondFactorProvider {
    private final ShortMessageService shortMessageService;

    public SmsSecondFactorProvider(ShortMessageService shortMessageService) {
        this.shortMessageService = shortMessageService;
    }

    @Override
    public String method() {
        return Config.Security.TWO_FACTOR_SMS;
    }

    @Override
    public boolean isEnrolled(User user) {
        return PiiNormalizer.normalizeMobile(user.getMobile()) != null;
    }

    @Override
    public boolean validate(User user, @Nullable Long messageId, @Nullable String code, Config config) {
        // 只接受为“双因子登录”发送的验证码：注册、找回密码等用途的验证码不能充当登录第二因子
        return shortMessageService.validateCode(messageId, user.getMobile(), code, config.getSms().getCodeExpires(),
                ShortMessage.USAGE_MFA_LOGIN);
    }
}
