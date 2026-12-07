package com.ujcms.cms.core.web.support;

import com.ujcms.cms.core.component.TemplateService;
import com.ujcms.cms.core.composition.SandboxSiteRegistry;
import com.ujcms.cms.core.composition.ThemeSettingsService;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.PreviewTrust;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.common.web.exception.Http401Exception;
import com.ujcms.common.web.exception.Http403Exception;
import com.ujcms.common.web.exception.Http404Exception;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.ModelAndView;
import ua_parser.Parser;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 前台拦截器测试。X-Robots-Tag 盖章（sandbox-preview-site §5 / S3）：站点为注册沙箱时响应头
 * 携带 {@code noindex, nofollow}，普通站点不携带——沙箱是启用的演示站，靠该头把爬虫挡在
 * 演示内容之外并避免生产域名重复内容。预览门槛：草稿预览、主题预览要求持有签发预览令牌的权限，
 * 前台会话登录的会员不行。
 */
class FrontendInterceptorTest {
    private static final Long SITE_ID = 55L;

    private SandboxSiteRegistry sandboxSiteRegistry;
    private UserService userService;
    private PreviewTrust previewTrust;
    private TemplateService templateService;
    private FrontendInterceptor interceptor;

    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @BeforeEach
    void setUp() {
        SiteService siteService = mock(SiteService.class);
        ConfigService configService = mock(ConfigService.class);
        ThemeSettingsService themeSettingsService = mock(ThemeSettingsService.class);
        sandboxSiteRegistry = mock(SandboxSiteRegistry.class);
        Config config = mock(Config.class);
        when(config.getDefaultSiteId()).thenReturn(1L);
        Config.Storage storage = mock(Config.Storage.class);
        when(storage.getUrl()).thenReturn("/templates");
        when(storage.getPath()).thenReturn("/templates");
        when(config.getTemplateStorage()).thenReturn(storage);
        when(configService.getUnique()).thenReturn(config);

        Site site = mock(Site.class);
        when(site.getId()).thenReturn(SITE_ID);
        when(site.getDy()).thenReturn("/");
        when(site.getDynamicUrl()).thenReturn("/");
        when(site.getTheme()).thenReturn("default");
        Site defaultSite = mock(Site.class);
        when(defaultSite.getDynamicUrl()).thenReturn("/");
        when(siteService.getDefaultSite(1L)).thenReturn(defaultSite);

        userService = mock(UserService.class);
        // 预览的用例默认是控制台担保的身份（预览令牌，或控制台“前台预览”带过来的会话）
        previewTrust = mock(PreviewTrust.class);
        when(previewTrust.covers(any(), any())).thenReturn(true);
        templateService = mock(TemplateService.class);
        when(templateService.templateExists(any(String.class), any(String.class))).thenReturn(true);
        interceptor = new FrontendInterceptor(userService, siteService, configService,
                themeSettingsService, sandboxSiteRegistry, previewTrust, templateService, new Parser());
        Contexts.setCurrentSite(site);
    }

    @AfterEach
    void tearDown() {
        Contexts.clearCurrentSite();
        Contexts.clearCurrentUser();
        Contexts.clearMobile();
        Contexts.clearSlotPreview();
        Contexts.clearPreviewTrusted();
        Contexts.clearThemePreview();
        SecurityContextHolder.clearContext();
    }

    /**
     * 以给定权限登录（会话或预览令牌置的身份在拦截器看来一样：SecurityContext 里的用户名 → 查库）。
     */
    private void loginWith(String... permissions) {
        User user = mock(User.class);
        when(user.isEnabled()).thenReturn(true);
        doReturn(Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toList()).when(user).getAuthorities();
        when(userService.selectByUsername("someone")).thenReturn(user);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("someone", null, Collections.emptyList()));
    }

    private MockHttpServletRequest preview(String name, String value) {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/");
        req.setParameter(name, value);
        return req;
    }

    @Test
    void memberSessionGetsNoDraftPreview() {
        loginWith("backend");
        interceptor.preHandle(preview("_preview", "draft"), response, new Object());
        assertFalse(Contexts.isSlotPreview());
    }

    @Test
    void memberSessionIsRefusedThemePreview() {
        loginWith();
        MockHttpServletRequest req = preview("_theme", "candidate");
        assertThrows(Http403Exception.class, () -> interceptor.preHandle(req, response, new Object()));
        assertNull(Contexts.findThemePreview());
        assertNull(Contexts.findCurrentUser());
    }

    @Test
    void anonymousThemePreviewIsUnauthorized() {
        MockHttpServletRequest req = preview("_theme", "candidate");
        assertThrows(Http401Exception.class, () -> interceptor.preHandle(req, response, new Object()));
    }

    @Test
    void previewPermissionUnlocksDraftAndThemePreview() {
        for (String permission : List.of("pageRegion:show", "theme:list", "*")) {
            loginWith(permission);
            interceptor.preHandle(preview("_preview", "draft"), response, new Object());
            assertTrue(Contexts.isSlotPreview(), permission);
            interceptor.preHandle(preview("_theme", "candidate"), response, new Object());
            assertEquals("candidate", Contexts.findThemePreview(), permission);
            Contexts.clearThemePreview();
        }
    }

    /**
     * 后台账号在前台登录页登录的会话（不经过双因子验证）：权限都有，仍然看不到草稿、试不了主题——
     * 预览只认控制台担保的身份
     */
    @Test
    void aBackOfficeAccountSignedInOnTheSiteLoginPageGetsNoPreview() {
        when(previewTrust.covers(any(), any())).thenReturn(false);
        loginWith("*");

        interceptor.preHandle(preview("_preview", "draft"), response, new Object());
        assertFalse(Contexts.isSlotPreview());
        assertFalse(Contexts.isPreviewTrusted());

        MockHttpServletRequest req = preview("_theme", "candidate");
        Http403Exception refused = assertThrows(Http403Exception.class,
                () -> interceptor.preHandle(req, response, new Object()));
        assertEquals("error.previewFromConsole", refused.getMessage());
        assertNull(Contexts.findThemePreview());
        assertFalse(Contexts.isPreviewTrusted());
    }

    @Test
    void aVouchedIdentityIsMarkedForTheArticlePreviewCheck() {
        loginWith("backend");
        interceptor.preHandle(new MockHttpServletRequest("GET", "/article/1"), response, new Object());
        assertTrue(Contexts.isPreviewTrusted());

        interceptor.afterCompletion(request, response, new Object(), null);
        assertFalse(Contexts.isPreviewTrusted());
    }

    @Test
    void postHandleStampsNoindexOnSandboxSite() {
        when(sandboxSiteRegistry.isSandboxSite(SITE_ID)).thenReturn(true);
        interceptor.postHandle(request, response, new Object(), null);
        assertEquals("noindex, nofollow", response.getHeader("X-Robots-Tag"));
    }

    @Test
    void postHandleLeavesNormalSiteUnstamped() {
        when(sandboxSiteRegistry.isSandboxSite(SITE_ID)).thenReturn(false);
        interceptor.postHandle(request, response, new Object(), null);
        assertNull(response.getHeader("X-Robots-Tag"));
    }

    @Test
    void postHandleWithoutResolvedSiteNeverStamps() {
        // 未解析出站点（如异常路径）：走 templateUrl 兜底分支，绝不盖章
        Contexts.clearCurrentSite();
        interceptor.postHandle(request, response, new Object(), null);
        assertNull(response.getHeader("X-Robots-Tag"));
    }

    @Test
    void aMissingThemeTemplateIsNotFound() {
        // 视图名 /{主题}/templates/{模板名}：到模板存储下的这个主题里找，找不到时 404，不等到渲染时成为 500
        when(templateService.templateExists("/templates/55/default", "sys_search")).thenReturn(false);
        ModelAndView view = new ModelAndView("/55/default/templates/sys_search");
        assertThrows(Http404Exception.class, () -> interceptor.postHandle(request, response, new Object(), view));
    }

    @Test
    void anExistingThemeTemplateRendersAsUsual() {
        ModelAndView view = new ModelAndView("/55/default/templates/app/user");
        interceptor.postHandle(request, response, new Object(), view);
        verify(templateService).templateExists("/templates/55/default", "app/user");
    }

    @Test
    void redirectsAreNotTemplates() {
        when(templateService.templateExists(any(String.class), any(String.class))).thenReturn(false);
        interceptor.postHandle(request, response, new Object(), new ModelAndView("redirect:/55/default/templates/x"));
        interceptor.postHandle(request, response, new Object(), null);
        verify(templateService, never()).templateExists(any(String.class), any(String.class));
    }
}
