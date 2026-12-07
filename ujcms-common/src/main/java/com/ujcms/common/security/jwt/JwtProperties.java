package com.ujcms.common.security.jwt;

import com.ujcms.common.security.Secures;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 应用登录（小程序、App、前后端分离的网站）的令牌期限，以及签发各类短期令牌所用的密钥。
 * <p>
 * 配置前缀沿用 {@code jwt}：访问令牌和刷新令牌已不是 JWT（是会话编号加校验码的不透明令牌，会话本身在
 * {@code ujcms_login_session} 表里），但这几个配置项的名称、含义和默认值对部署方没有变化。控制台的会话期限不在这里，
 * 见 {@code ujcms.security.console-idle-minutes}、{@code ujcms.security.console-max-hours}。
 *
 * @author PONY
 */
@ConfigurationProperties("jwt")
public class JwtProperties {
    /**
     * 密钥。访问令牌、刷新令牌的校验码，以及双因子验证、修改密码、预览等短期令牌的签名，都由它派生出各自的密钥。
     * 应设置一个 64 位的随机密钥，且不能泄露；少于 32 位时程序启动即报错。没有设置时启动会自动生成一个随机密钥：
     * 重启后应用登录全部失效（控制台的会话不受影响），集群里各节点密钥不同则令牌互不相认，所以集群必须设置。
     */
    private String secret = Secures.randomAlphanumeric(64);
    /**
     * 访问令牌有效期。默认 30。单位：分钟。
     * <p>
     * 也是浏览器类应用登录（登录时 {@code browser: true}）的闲置期限：这么久没有用刷新令牌换新，登录即结束。
     */
    private int expires = 30;
    /**
     * 应用登录的最长期限。默认 365。单位：天。自登录起超过这个时间，不论是否一直在用，都须重新登录。
     */
    private int refreshExpires = 365;
    /**
     * 应用登录的闲置期限（非浏览器类：小程序、App）。默认 30。单位：天。这么久没有用刷新令牌换新，登录即结束。
     */
    private int refreshAuthExpires = 30;

    /**
     * @return expires * 60
     */
    public int getExpiresSeconds() {
        return expires * 60;
    }

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret;
    }

    public int getExpires() {
        return expires;
    }

    public void setExpires(int expires) {
        this.expires = expires;
    }

    public int getRefreshExpires() {
        return refreshExpires;
    }

    public void setRefreshExpires(int refreshExpires) {
        this.refreshExpires = refreshExpires;
    }

    public int getRefreshAuthExpires() {
        return refreshAuthExpires;
    }

    public void setRefreshAuthExpires(int refreshAuthExpires) {
        this.refreshAuthExpires = refreshAuthExpires;
    }
}
