package com.ujcms.cms.core.service.args;

import com.ujcms.common.query.BaseQueryArgs;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * 登录会话查询参数
 *
 * @author PONY
 */
public class LoginSessionArgs extends BaseQueryArgs {
    @Nullable
    private Long orgId;

    /**
     * 只取这个组织及其下级组织的用户的会话
     */
    public LoginSessionArgs orgId(@Nullable Long orgId) {
        this.orgId = orgId;
        return this;
    }

    @Nullable
    public Long getOrgId() {
        return orgId;
    }

    public static LoginSessionArgs of() {
        return of(new HashMap<>(16));
    }

    public static LoginSessionArgs of(Map<String, Object> queryMap) {
        return new LoginSessionArgs(queryMap);
    }

    private LoginSessionArgs(Map<String, Object> queryMap) {
        super(queryMap);
    }
}
