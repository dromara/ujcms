package com.ujcms.cms.core.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;

import java.io.IOException;

/**
 * 前台登录页没有登录成功时去哪里：口令不对回登录页（{@code /login?error}，与原来相同）；口令对了还差一步的，
 * 转到那一步的页面（{@link LoginStepException}）。
 * <p>
 * 下一步的页面要显示的提示（“动态口令不正确”）放在会话里，页面取走即删：放在地址参数里的话，刷新页面它还在。
 *
 * @author PONY
 */
public class SiteLoginFailureHandler extends SimpleUrlAuthenticationFailureHandler {
    /** 会话属性名：下一个页面要显示的消息代码。 */
    static final String MESSAGE_ATTRIBUTE = "ujcms.loginStepMessage";

    public SiteLoginFailureHandler() {
        super(EncryptedPasswordAuthenticationFilter.LOGIN_URL + "?error");
    }

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
                                        AuthenticationException exception) throws IOException, ServletException {
        if (!(exception instanceof LoginStepException step)) {
            super.onAuthenticationFailure(request, response, exception);
            return;
        }
        if (step.isError()) {
            request.getSession(true).setAttribute(MESSAGE_ATTRIBUTE, step.getMessage());
        }
        getRedirectStrategy().sendRedirect(request, response, step.getTarget());
    }

    /**
     * 取走留给页面的消息代码
     */
    @Nullable
    public static String takeMessage(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null || !(session.getAttribute(MESSAGE_ATTRIBUTE) instanceof String message)) {
            return null;
        }
        session.removeAttribute(MESSAGE_ATTRIBUTE);
        return message;
    }
}
