package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.generator.HtmlGenerator;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.OrgService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.service.ThemeInstallService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http403Exception;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 站点设置 › 基础设置改换自定义设置模型时先校验绑定（docs/spec/model-management/plan.md M11）：改了才校验，校验在写入之前，
 * 拒绝时当前站点对象不被改写
 */
class SiteSettingsControllerModelTest {
    private SiteService service;
    private ThemeInstallService themeInstallService;
    private HtmlGenerator htmlGenerator;
    private OrgService orgService;
    private SiteSettingsController controller;
    private Site current;

    @BeforeEach
    void setUp() {
        service = mock(SiteService.class);
        themeInstallService = mock(ThemeInstallService.class);
        htmlGenerator = mock(HtmlGenerator.class);
        orgService = mock(OrgService.class);
        controller = new SiteSettingsController(service, mock(ConfigService.class), themeInstallService, htmlGenerator,
                orgService);
        current = new Site();
        current.setId(1L);
        current.setModelId(5L);
        current.setConfig(new Config());
        Contexts.setCurrentSite(current);
        User user = new User();
        user.setId(1L);
        Contexts.setCurrentUser(user);
    }

    @AfterEach
    void tearDown() {
        Contexts.clearCurrentSite();
        Contexts.clearCurrentUser();
    }

    private static Site bean(long modelId) {
        Site bean = new Site();
        bean.setModelId(modelId);
        return bean;
    }

    @Test
    void aChangedModelIsValidatedBeforeTheWrite() {
        controller.updateBase(bean(9L), new MockHttpServletRequest());
        InOrder inOrder = inOrder(service);
        inOrder.verify(service).validateModel(1L, 9L);
        inOrder.verify(service).update(current);
        assertEquals(9L, current.getModelId());
    }

    @Test
    void anUnchangedModelIsNotRevalidated() {
        controller.updateBase(bean(5L), new MockHttpServletRequest());
        verify(service, never()).validateModel(any(), any());
        verify(service).update(current);
    }

    @Test
    void aRefusedModelWritesNothing() {
        doThrow(new Http400Exception("error.site.modelInvalid", "9")).when(service).validateModel(1L, 9L);
        assertThrows(Http400Exception.class, () -> controller.updateBase(bean(9L), new MockHttpServletRequest()));
        verify(service, never()).update(any());
        assertEquals(5L, current.getModelId(), "the current site object is untouched");
    }

    /**
     * 所属组织改了才校验：须是已存在的后台组织、且在操作者的组织范围之内；校验在写入之前，拒绝时站点对象不被改写。
     * 站点的所属组织决定谁能进入站点，以前这里照抄请求里的 orgId，站点设置的权限就能把站点交给任意组织
     */
    @Test
    void aChangedOrgIsValidatedBeforeTheWrite() {
        current.setOrgId(10L);
        Site bean = bean(5L);
        bean.setOrgId(11L);

        controller.updateBase(bean, new MockHttpServletRequest());

        InOrder inOrder = inOrder(service, orgService);
        inOrder.verify(service).validateOrg(bean);
        inOrder.verify(orgService).requireWithinOperatorRange(Contexts.getCurrentUser(), 11L);
        inOrder.verify(service).update(current);
        assertEquals(11L, current.getOrgId());
    }

    @Test
    void anOrgOutsideTheOperatorsRangeWritesNothing() {
        current.setOrgId(10L);
        Site bean = bean(5L);
        bean.setOrgId(1L);
        doThrow(new Http403Exception("Org data forbidden. ID: 1")).when(orgService)
                .requireWithinOperatorRange(any(), eq(1L));

        assertThrows(Http403Exception.class, () -> controller.updateBase(bean, new MockHttpServletRequest()));

        verify(service, never()).update(any());
        assertEquals(10L, current.getOrgId(), "the current site object is untouched");
    }

    @Test
    void anUnchangedOrgIsNotRevalidated() {
        current.setOrgId(10L);
        Site bean = bean(5L);
        bean.setOrgId(10L);

        controller.updateBase(bean, new MockHttpServletRequest());

        verify(service, never()).validateOrg(any());
        verify(orgService, never()).requireWithinOperatorRange(any(), any());
        verify(service).update(current);
    }

    /**
     * 站点保存是激活的等价写入面：模板主题与手机端模板主题都经过可绑定校验（D146）
     */
    @Test
    void themesAreCheckedBeforeTheWrite() {
        Site bean = bean(5L);
        bean.setTheme("data-pack");
        doThrow(new Http400Exception("theme.install.error.notActivatable")).when(themeInstallService)
                .validateThemeAssignable(1L, "data-pack");
        assertThrows(Http400Exception.class, () -> controller.updateBase(bean, new MockHttpServletRequest()));
        verify(service, never()).update(any());
    }

    /**
     * 开启了静态化的站点改了开启 / 关闭状态时，与站点管理的开启、关闭一样重新生成（关闭时删除）静态页（D145）
     */
    @Test
    void aStatusChangeRefreshesStaticPagesWhenHtmlIsEnabled() {
        Site.Html html = new Site.Html();
        html.setEnabled(true);
        current.setHtml(html);
        current.setStatus(Site.STATUS_NORMAL);
        Site bean = bean(5L);
        bean.setStatus(Site.STATUS_DISABLED);
        controller.updateBase(bean, new MockHttpServletRequest());
        verify(htmlGenerator).updateAllHtml(eq(1L), eq(1L), any(), eq(List.of(current)));
    }

    @Test
    void anUnchangedStatusLeavesStaticPagesAlone() {
        Site.Html html = new Site.Html();
        html.setEnabled(true);
        current.setHtml(html);
        current.setStatus(Site.STATUS_NORMAL);
        Site bean = bean(5L);
        bean.setStatus(Site.STATUS_NORMAL);
        controller.updateBase(bean, new MockHttpServletRequest());
        verify(htmlGenerator, never()).updateAllHtml(any(), any(), any(), anyList());
    }
}
