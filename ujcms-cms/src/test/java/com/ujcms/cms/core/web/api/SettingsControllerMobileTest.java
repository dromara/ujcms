package com.ujcms.cms.core.web.api;

import com.ujcms.cms.core.component.LoginThrottle;
import com.ujcms.cms.core.component.PasswordService;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.TwoFactorGuard;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.ShortMessageService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.web.PathResolver;
import com.ujcms.common.web.Responses;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 换绑手机号码（{@code PUT /api/settings/mobile}）：开启双因子认证后，后台账号不能自己换绑（号码是第二因子的通道）；
 * 账号暂时锁定期间不再核对口令。
 */
class SettingsControllerMobileTest {
    private final ShortMessageService shortMessageService = mock(ShortMessageService.class);
    private final UserService userService = mock(UserService.class);
    private final LoginThrottle loginThrottle = mock(LoginThrottle.class);
    private final TwoFactorGuard twoFactorGuard = mock(TwoFactorGuard.class);
    private final Config.Security security = new Config.Security();
    private final User user = new User();
    private SettingsController controller;

    @BeforeEach
    void setUp() {
        ConfigService configService = mock(ConfigService.class);
        Config config = new Config();
        security.setUserMaxAttempts(5);
        config.setSecurity(security);
        when(configService.getUnique()).thenReturn(config);
        controller = new SettingsController(shortMessageService, configService, userService,
                mock(PasswordService.class), loginThrottle, mock(LoginLogService.class),
                mock(PathResolver.class), mock(Props.class), twoFactorGuard);
        user.setId(9L);
        user.setUsername("alice");
        Contexts.setCurrentUser(user);
    }

    @AfterEach
    void tearDown() {
        Contexts.clearCurrentUser();
    }

    private String failure() {
        Responses.Body body = controller.updateMobile(new SettingsController.MobileParams(),
                new MockHttpServletRequest()).getBody();
        assertNotNull(body);
        assertEquals(Responses.Body.FAILURE, body.getStatus());
        return body.getMessage();
    }

    @Test
    void aBackOfficeAccountCannotRebindItsSecondFactorWithTwoFactorOn() {
        user.setId(1L);
        // 短信双因子：手机号码就是第二因子的通道
        when(twoFactorGuard.usesSms(any())).thenReturn(true);

        assertEquals("error.changeMobileRequiresAdmin", failure());
        verifyNoInteractions(shortMessageService, loginThrottle);
        verify(userService, never()).update(any(User.class));
    }

    /**
     * 第二因子是动态口令时，手机号码不是它的通道：后台账号可以自己换绑（走到后面的检查，不再被这一条挡住）
     */
    @Test
    void underAnAuthenticatorAppTheMobileIsNotTheFactor() {
        user.setId(1L);
        when(twoFactorGuard.isEnabled(any())).thenReturn(true);
        when(twoFactorGuard.usesSms(any())).thenReturn(false);

        assertNotEquals("error.changeMobileRequiresAdmin", failure());
    }

    @Test
    void aNumberUsedByAnotherAccountIsRefusedBeforeTheCodeIsSpent() {
        // 号码已被别的账号使用：直接说明原因，不去校验（作废）验证码，也不撞唯一约束（D119）
        User other = new User();
        other.setId(10L);
        when(userService.selectByMobile("13800000000")).thenReturn(other);
        SettingsController.MobileParams params = new SettingsController.MobileParams();
        params.mobile = "13800000000";
        Responses.Body body = controller.updateMobile(params, new MockHttpServletRequest()).getBody();
        assertNotNull(body);
        assertEquals("error.mobileExist", body.getMessage());
        verifyNoInteractions(shortMessageService);
        verify(userService, never()).update(any(User.class));
    }

    @Test
    void aTemporarilyLockedAccountIsRefusedBeforeThePasswordCheck() {
        user.getExt().setErrorCount(5);

        assertEquals("error.userExcessiveAttempts", failure());
        verifyNoInteractions(shortMessageService, loginThrottle);
    }
}
