package com.ujcms.cms.core.security;

import com.ujcms.cms.core.component.LoginService;
import com.ujcms.cms.core.component.PasswordService;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Constants;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.web.api.JwtAuthController.MfaSendResult;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Responses.Body;
import com.ujcms.common.web.Servlets;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/**
 * 前台登录页走到一半的登录里，不由登录过滤器处理的两个动作：发送登录验证码、提交新口令。
 * <p>
 * 凭据（挑战令牌、修改口令凭据）取自会话里的 {@link PendingLogin}，请求只带验证码或新口令。放在这个包里而不是控制器里：
 * 凭据的读取方法不对外公开。
 *
 * @author PONY
 */
@Component
public class SiteLoginSteps {
    private final LoginService loginService;
    private final PasswordService passwordService;
    private final ChangeTokenService changeTokenService;
    private final UserService userService;
    private final ConfigService configService;
    private final Props props;

    public SiteLoginSteps(LoginService loginService, PasswordService passwordService,
                          ChangeTokenService changeTokenService, UserService userService,
                          ConfigService configService, Props props) {
        this.loginService = loginService;
        this.passwordService = passwordService;
        this.changeTokenService = changeTokenService;
        this.userService = userService;
        this.configService = configService;
        this.props = props;
    }

    /**
     * 发送双因子登录验证码。答复与登录接口的发送接口相同；发出的短信 ID 记在会话里，校验时不用页面提交
     */
    public ResponseEntity<Body> sendCode(HttpServletRequest request) {
        PendingLogin pending = PendingLogin.get(request, PendingLogin.STEP_VERIFY);
        if (pending == null) {
            return Responses.status(LoginService.STATUS_SECOND_FACTOR_EXPIRED, request, "error.secondFactorExpired");
        }
        ResponseEntity<Body> response = loginService.sendSecondFactor(pending.token(), LoginService.CARRIER_SITE,
                request);
        Body body = response.getBody();
        if (body != null && body.getStatus() == LoginService.STATUS_SECOND_FACTOR_EXPIRED) {
            PendingLogin.clear(request);
        } else if (body != null && body.getResult() instanceof MfaSendResult sent) {
            PendingLogin.set(request, pending.withShortMessageId(sent.shortMessageId()));
        }
        return response;
    }

    /**
     * 提交新口令（须先改密的登录）。成功后这一次登录到此为止：用新口令重新登录
     *
     * @param newPassword SM2 加密的新口令
     */
    public ResponseEntity<Body> changePassword(HttpServletRequest request, String newPassword) {
        PendingLogin pending = PendingLogin.get(request, PendingLogin.STEP_PASSWORD);
        String username = pending == null ? null : changeTokenService.username(pending.token());
        User user = username == null ? null : userService.selectByUsername(username);
        if (pending == null || user == null || user.isDisabled()
                || !changeTokenService.matches(pending.token(), user)) {
            PendingLogin.clear(request);
            return Responses.failure(request, "error.changeTokenInvalid");
        }
        if (props.isDemo() && Constants.DEMO_USER_ID == user.getId()) {
            return Responses.failure(request, "error.demoUserForbidden");
        }
        ResponseEntity<Body> response = passwordService.changeWithToken(user, newPassword,
                Servlets.getRemoteAddr(request, props.getIpProxyDepth()), configService.getUnique().getSecurity(),
                request);
        Body body = response.getBody();
        if (body != null && body.getStatus() == Body.SUCCESS) {
            PendingLogin.clear(request);
        }
        return response;
    }
}
