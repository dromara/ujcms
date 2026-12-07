package com.ujcms.cms.core.domain;

import com.ujcms.cms.ext.web.backendapi.NotificationController;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 主题直接跳转的地址只接受本站路径或 http(s)：无障碍工具条的声明页、长者版地址，系统通知的链接。
 * {@code javascript:} 一类地址经 HTML 转义也挡不住，只能在保存时拒绝。
 */
class UnsafeLinkValidationTest {
    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    private static boolean accessibilityAccepts(String url) {
        Site.Accessibility bean = new Site.Accessibility();
        bean.setHelpUrl(url);
        bean.setElderUrl(url);
        return validator.validate(bean).isEmpty();
    }

    private static boolean notificationAccepts(String url) {
        NotificationController.SendSystemParams params = new NotificationController.SendSystemParams();
        params.setUrl(url);
        return validator.validateProperty(params, "url").isEmpty();
    }

    @Test
    void scriptSchemesAreRejected() {
        for (String bad : new String[]{"javascript:alert(1)", "JavaScript:alert(1)", "data:text/html,x", "vbscript:x"}) {
            assertFalse(accessibilityAccepts(bad), bad);
            assertFalse(notificationAccepts(bad), bad);
        }
    }

    @Test
    void localPathsAndHttpAreAccepted() {
        for (String good : new String[]{"", "/accessibility", "https://example.com/elder", "http://example.com"}) {
            assertTrue(accessibilityAccepts(good), good);
            assertTrue(notificationAccepts(good), good);
        }
    }
}
