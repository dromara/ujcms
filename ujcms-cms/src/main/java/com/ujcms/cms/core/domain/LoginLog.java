package com.ujcms.cms.core.domain;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonIncludeProperties;
import com.ujcms.cms.core.domain.generated.GeneratedLoginLog;

/**
 * 登录日志实体类
 *
 * @author PONY
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties("handler")
public class LoginLog extends GeneratedLoginLog {

    public static LoginLog ofLoginFailure(@Nullable Long userId, String loginName, String ip, short status) {
        LoginLog bean = new LoginLog();
        bean.setUserId(userId);
        bean.setLoginName(loginName);
        bean.setIp(ip);
        bean.setType(LoginLog.TYPE_LOGIN);
        bean.setStatus(status);
        return bean;
    }

    /**
     * 修改密码失败。用户名不存在时 {@code userId} 为空，只记提交的用户名
     */
    public static LoginLog ofChangePasswordFailure(@Nullable Long userId, String loginName, String ip, short status) {
        LoginLog bean = new LoginLog();
        bean.setUserId(userId);
        bean.setLoginName(loginName);
        bean.setIp(ip);
        bean.setType(LoginLog.TYPE_CHANGE_PASSWORD);
        bean.setStatus(status);
        return bean;
    }

    /**
     * 账号状态不正常（不能登录）时记入登录日志的状态
     */
    public static short disabledStatus(User user) {
        if (user.isUnactivated()) {
            return STATUS_USER_INACTIVATED;
        }
        if (user.isLocked()) {
            return STATUS_USER_LOCKED;
        }
        if (user.isCancelled()) {
            return STATUS_USER_CANCELLED;
        }
        return STATUS_USER_DISABLED;
    }

    public static LoginLog ofChangePasswordSuccess(Long userId, String loginName, String ip) {
        LoginLog bean = new LoginLog();
        bean.setUserId(userId);
        bean.setLoginName(loginName);
        bean.setIp(ip);
        bean.setType(LoginLog.TYPE_CHANGE_PASSWORD);
        bean.setStatus(STATUS_SUCCESS);
        return bean;
    }

    public static LoginLog ofLoginSuccess(@Nullable Long userId, String loginName, String ip) {
        LoginLog bean = new LoginLog();
        bean.setUserId(userId);
        bean.setLoginName(loginName);
        bean.setIp(ip);
        bean.setType(LoginLog.TYPE_LOGIN);
        bean.setStatus(STATUS_SUCCESS);
        return bean;
    }

    public static LoginLog ofLogout(Long userId, String ip) {
        LoginLog bean = new LoginLog();
        bean.setUserId(userId);
        bean.setIp(ip);
        bean.setType(LoginLog.TYPE_LOGOUT);
        bean.setStatus(LoginLog.STATUS_SUCCESS);
        return bean;
    }

    @JsonIncludeProperties({"id", "username", "nickname"})
    @Nullable
    private User user;
    /**
     * 审计签名（HMAC-SM3，64 个十六进制字符）。开启 {@code ujcms.security.audit-integrity} 后，
     * 由 {@code LoginLogService} 写入时统一计算；历史行 / 未开启时为 {@code null}（合法的未签名行）。
     */
    @Nullable
    private String sign;

    @Nullable
    public User getUser() {
        return user;
    }

    public void setUser(@Nullable User user) {
        this.user = user;
    }

    @JsonIgnore
    @Nullable
    public String getSign() {
        return sign;
    }

    public void setSign(@Nullable String sign) {
        this.sign = sign;
    }

    /**
     * 类型：登录
     */
    public static final short TYPE_LOGIN = 1;
    /**
     * 类型：修改密码
     */
    public static final short TYPE_CHANGE_PASSWORD = 2;
    /**
     * 类型：退出
     */
    public static final short TYPE_LOGOUT = 9;

    /**
     * 状态：成功
     */
    public static final short STATUS_SUCCESS = 0;
    /**
     * 状态：用户名不存在
     */
    public static final short STATUS_LOGIN_NAME_NOT_FOUND = 1;
    /**
     * 状态：密码错误
     */
    public static final short STATUS_PASSWORD_WRONG = 2;
    /**
     * 状态：验证码错误
     */
    public static final short STATUS_CAPTCHA_WRONG = 3;
    /**
     * 状态：短信错误
     */
    public static final short STATUS_SHORT_MESSAGE_WRONG = 4;
    /**
     * 状态：未登记手机号码。已开启双因子认证，但账号没有可接收验证码的手机号码
     */
    public static final short STATUS_MOBILE_MISSING = 5;
    /**
     * 状态：IP超过尝试次数
     */
    public static final short STATUS_IP_EXCESSIVE_ATTEMPTS = 11;
    /**
     * 状态：用户超过尝试次数
     */
    public static final short STATUS_USER_EXCESSIVE_ATTEMPTS = 12;
    /**
     * 状态：密码已过期
     */
    public static final short STATUS_PASSWORD_EXPIRED = 13;
    /**
     * 状态：用户未激活
     */
    public static final short STATUS_USER_INACTIVATED = 14;
    /**
     * 状态：用户已锁定
     */
    public static final short STATUS_USER_LOCKED = 15;
    /**
     * 状态：用户已注销
     */
    public static final short STATUS_USER_CANCELLED = 16;
    /**
     * 状态：用户已禁用
     */
    public static final short STATUS_USER_DISABLED = 17;
    /**
     * 状态：须先修改密码（首次登录强制改密、密码被管理员重置过）
     */
    public static final short STATUS_PASSWORD_CHANGE_REQUIRED = 18;
    /**
     * 状态：没有后台角色，不能登录控制台
     */
    public static final short STATUS_NO_BACKEND_ACCESS = 19;
    /**
     * 状态：刷新令牌被重复使用。已经换代作废的刷新令牌又被提交，说明令牌被复制过，这次登录随即结束
     */
    public static final short STATUS_REFRESH_TOKEN_REUSED = 20;
    /**
     * 状态：同时登录数已达上限，新的登录被拒绝
     */
    public static final short STATUS_SESSION_LIMIT = 21;
    /**
     * 状态：动态口令错误
     */
    public static final short STATUS_TOTP_WRONG = 22;
    /**
     * 状态：未登记动态口令。已开启双因子认证（动态口令），账号还没有在控制台登记验证器，不能从别的入口登录
     */
    public static final short STATUS_TOTP_MISSING = 23;


}