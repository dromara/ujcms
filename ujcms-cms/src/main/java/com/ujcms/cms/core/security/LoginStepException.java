package com.ujcms.cms.core.security;

import org.springframework.security.core.AuthenticationException;

/**
 * 前台登录页的登录还没有完成，要转到另一个页面继续：第二因子验证页、修改口令页，或者回到登录页重来。
 * <p>
 * 它借用“登录失败”的出口（过滤器只有成功和失败两条路），但不都是失败：{@link #isError()} 为假时是“口令对了，请继续下一步”。
 *
 * @author PONY
 */
public class LoginStepException extends AuthenticationException {
    private final String target;
    private final boolean error;

    /**
     * @param message 消息代码
     * @param target  接下来的地址（部署路径之内，以 {@code /} 开头）
     * @param error   是否出了错（验证码不对、挑战已超时）。出错时消息留给下一个页面显示
     */
    public LoginStepException(String message, String target, boolean error) {
        super(message);
        this.target = target;
        this.error = error;
    }

    public String getTarget() {
        return target;
    }

    public boolean isError() {
        return error;
    }
}
