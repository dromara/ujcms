package com.ujcms.cms.core.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonIncludeProperties;
import com.ujcms.cms.core.domain.generated.GeneratedLoginSession;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.time.OffsetDateTime;

/**
 * 登录会话实体类。每一次登录一行（docs/spec/login-session/plan.md）。
 * <p>
 * 凭据的摘要、盐、代次和前台登录码都不输出到接口：会话列表给人看的是“谁、在哪里、什么时候登录的”。
 *
 * @author PONY
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties({"handler", "tokenHash", "salt", "generation", "acknowledged", "rotated", "handoffHash",
        "handoffExpires"})
public class LoginSession extends GeneratedLoginSession {
    /**
     * 会话是否已经不能使用：已结束、已到期或已闲置超时
     */
    @JsonIgnore
    public boolean isDead(OffsetDateTime now) {
        return deadReason(now) != END_NONE;
    }

    /**
     * 会话不能使用的原因。仍可使用时返回 {@link #END_NONE}
     */
    @JsonIgnore
    public short deadReason(OffsetDateTime now) {
        if (getEnded() != null) {
            return getEndReason() == END_NONE ? END_LOGOUT : getEndReason();
        }
        if (!now.isBefore(getExpires())) {
            return END_EXPIRED;
        }
        if (!now.isBefore(getIdleExpires())) {
            return END_IDLE;
        }
        return END_NONE;
    }

    @JsonIgnore
    public boolean isConsole() {
        return getType() == TYPE_CONSOLE;
    }

    @JsonIgnore
    public boolean isApp() {
        return getType() == TYPE_APP;
    }

    // region Association

    /**
     * 用户。只在会话列表的查询里填充
     */
    @Nullable
    private User user;

    @Nullable
    @Schema(description = "用户")
    @JsonIncludeProperties({"id", "username", "nickname"})
    public User getUser() {
        return user;
    }

    public void setUser(@Nullable User user) {
        this.user = user;
    }

    // endregion

    /**
     * 类型：控制台（浏览器里的会话 Cookie）
     */
    public static final short TYPE_CONSOLE = 1;
    /**
     * 类型：应用（小程序、App、前后端分离网站的访问令牌和刷新令牌）
     */
    public static final short TYPE_APP = 2;

    /**
     * 结束原因：未结束
     */
    public static final short END_NONE = 0;
    /**
     * 结束原因：退出登录
     */
    public static final short END_LOGOUT = 1;
    /**
     * 结束原因：闲置超时
     */
    public static final short END_IDLE = 2;
    /**
     * 结束原因：到期
     */
    public static final short END_EXPIRED = 3;
    /**
     * 结束原因：被新登录顶替（同时登录数超过限制）
     */
    public static final short END_REPLACED = 4;
    /**
     * 结束原因：管理员强制下线
     */
    public static final short END_FORCED = 5;
    /**
     * 结束原因：账号的全部登录被结束（修改或重置口令、结束全部会话）
     */
    public static final short END_ALL = 6;
    /**
     * 结束原因：刷新令牌被重复使用
     */
    public static final short END_REUSE = 7;

    /**
     * 登录方式：口令
     */
    public static final String METHOD_PASSWORD = "password";
    /**
     * 登录方式：口令加短信验证码
     */
    public static final String METHOD_SMS = "sms";
    /**
     * 登录方式：口令加动态口令
     */
    public static final String METHOD_TOTP = "totp";
}
