package com.ujcms.cms.core.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.ujcms.cms.core.aop.annotations.OperationLogMask;
import com.ujcms.cms.core.domain.generated.GeneratedUserTotp;

/**
 * 用户动态口令实体类：一个账号的验证器 App 与服务器共享的密钥（docs/spec/two-factor-login/plan.md “TOTP”）。
 * <p>
 * 密钥等同于第二因子本身，任何接口都不输出它；登记时给用户看的那一次由登记接口单独返回。
 *
 * @author PONY
 */
@OperationLogMask({"secret"})
@JsonIgnoreProperties({"secret", "lastStep", "handler"})
public class UserTotp extends GeneratedUserTotp {
    /**
     * 是否已经登记完成。扫了码还没有输对过口令的不算：那个密钥不能用来登录
     */
    @JsonIgnore
    public boolean isEnrolled() {
        return getConfirmed() != null;
    }
}
