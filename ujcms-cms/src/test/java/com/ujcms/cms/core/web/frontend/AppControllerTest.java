package com.ujcms.cms.core.web.frontend;

import com.ujcms.cms.core.component.TemplateService;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.common.web.exception.Http404Exception;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@code /app/{name}} 的名称来自地址：主题里没有这个片段时 404，不交给视图解析（那里失败是 500）
 */
class AppControllerTest {
    private final TemplateService templateService = mock(TemplateService.class);
    private final AppController controller = new AppController(templateService);
    private final Site site = new Site();

    AppControllerTest() {
        site.setId(1L);
        site.setTheme("default");
    }

    @Test
    void anExistingFragmentIsRendered() {
        when(templateService.templateExists(site, "app/user")).thenReturn(true);
        assertEquals("/1/default/templates/app/user", controller.app(site, "user"));
    }

    @Test
    void aMissingFragmentIsNotFound() {
        when(templateService.templateExists(site, "app/nope")).thenReturn(false);
        assertThrows(Http404Exception.class, () -> controller.app(site, "nope"));
    }
}
