package com.ujcms.cms.core.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.io.Serializable;

/**
 * 前台登录页走到一半的登录：口令已经通过，还差一步——第二因子验证，或者先修改口令（docs/spec/login-session/plan.md D7）。
 * <p>
 * 登录接口把这一步的凭据（挑战令牌、修改口令凭据）交给客户端保管；前台登录页是服务器会话，凭据就留在会话里，
 * 不写进页面。模板能读到会话里的对象，所以凭据没有公开的读取方法：模板拿得到的只有给人看的那几项
 * （验证方式、脱敏的手机号码、是哪一种改密）。
 * <p>
 * 登录完成、凭据失效或者重新提交口令时清除。它不是登录状态：会话里只有它的访客仍然是匿名的。
 *
 * @author PONY
 */
public final class PendingLogin implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;
    /** 会话属性名。 */
    static final String ATTRIBUTE = "ujcms.pendingLogin";

    /** 还差哪一步：第二因子验证。 */
    public static final String STEP_VERIFY = "verify";
    /** 还差哪一步：修改口令。 */
    public static final String STEP_PASSWORD = "password";

    private final String step;
    private final String token;
    private final int status;
    @Nullable
    private final String method;
    @Nullable
    private final String maskedMobile;
    private final boolean rememberMe;
    @Nullable
    private final Long shortMessageId;

    private PendingLogin(String step, String token, int status, @Nullable String method,
                         @Nullable String maskedMobile, boolean rememberMe, @Nullable Long shortMessageId) {
        this.step = step;
        this.token = token;
        this.status = status;
        this.method = method;
        this.maskedMobile = maskedMobile;
        this.rememberMe = rememberMe;
        this.shortMessageId = shortMessageId;
    }

    /**
     * 等待第二因子验证
     *
     * @param mfaToken     挑战令牌
     * @param method       验证方式
     * @param maskedMobile 脱敏的手机号码（短信验证码）
     * @param rememberMe   登录表单是否勾选了“记住我”，验证通过时照此处理
     */
    static PendingLogin verify(String mfaToken, String method, @Nullable String maskedMobile, boolean rememberMe) {
        return new PendingLogin(STEP_VERIFY, mfaToken, 0, method, maskedMobile, rememberMe, null);
    }

    /**
     * 等待修改口令
     *
     * @param changeToken 修改口令凭据
     * @param status      原因：1010 首次登录强制改密，1011 口令已过期
     */
    static PendingLogin password(String changeToken, int status) {
        return new PendingLogin(STEP_PASSWORD, changeToken, status, null, null, false, null);
    }

    /**
     * 记下刚发出的验证码的短信 ID：校验时只要用户提交验证码
     */
    PendingLogin withShortMessageId(Long id) {
        return new PendingLogin(step, token, status, method, maskedMobile, rememberMe, id);
    }

    @Nullable
    public static PendingLogin get(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session != null && session.getAttribute(ATTRIBUTE) instanceof PendingLogin pending ? pending : null;
    }

    /**
     * 取指定步骤的那一个；会话里没有、或是另一个步骤的，返回 {@code null}
     */
    @Nullable
    public static PendingLogin get(HttpServletRequest request, String step) {
        PendingLogin pending = get(request);
        return pending != null && pending.step.equals(step) ? pending : null;
    }

    static void set(HttpServletRequest request, PendingLogin pending) {
        request.getSession(true).setAttribute(ATTRIBUTE, pending);
    }

    public static void clear(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.removeAttribute(ATTRIBUTE);
        }
    }

    public String getStep() {
        return step;
    }

    /**
     * 须先改密的原因：1010 首次登录强制改密，1011 口令已过期。第二因子验证时为 0
     */
    public int getStatus() {
        return status;
    }

    @Nullable
    public String getMethod() {
        return method;
    }

    @Nullable
    public String getMaskedMobile() {
        return maskedMobile;
    }

    String token() {
        return token;
    }

    boolean rememberMe() {
        return rememberMe;
    }

    @Nullable
    Long shortMessageId() {
        return shortMessageId;
    }
}
