package com.ujcms.cms.ext.web.backendapi;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.web.PathResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.ujcms.cms.core.domain.Config.Storage.TYPE_LOCAL;
import static com.ujcms.cms.core.domain.Config.Storage.TYPE_MINIO;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * HTML 文件管理不列出、不放行落在 HTML 存储目录之下的其它本地存储点（默认的 /theme-packages 等）
 */
class WebFileHtmlExcludesTest {
    private WebFileHtmlController controller;

    @BeforeEach
    void setUp() {
        PathResolver pathResolver = mock(PathResolver.class);
        when(pathResolver.getRealPath("/")).thenReturn("/srv/web/");
        when(pathResolver.getRealPath("/theme-packages")).thenReturn("/srv/web/theme-packages");
        when(pathResolver.getRealPath("/html")).thenReturn("/srv/web/html");
        controller = new WebFileHtmlController(pathResolver, mock(Props.class), mock(SiteService.class));
    }

    @Test
    void defaultPackageStorageUnderTheWebRootIsExcluded() {
        Config.Storage html = new Config.Storage(TYPE_LOCAL, "", "");
        assertEquals("/theme-packages", controller.nestedDir(html, new Config.Storage(TYPE_LOCAL, "/theme-packages", "")));
    }

    @Test
    void absoluteStorageUnderTheHtmlRootIsExcludedRelativeToIt() {
        Config.Storage html = new Config.Storage(TYPE_LOCAL, "file:/data/html", "");
        assertEquals("/pkgs", controller.nestedDir(html, new Config.Storage(TYPE_LOCAL, "file:/data/html/pkgs/", "")));
        assertNull(controller.nestedDir(html, new Config.Storage(TYPE_LOCAL, "file:/data/html2/pkgs", "")));
    }

    @Test
    void storageOutsideTheHtmlRootOrNotLocalIsNotExcluded() {
        Config.Storage html = new Config.Storage(TYPE_LOCAL, "/html", "");
        assertNull(controller.nestedDir(html, new Config.Storage(TYPE_LOCAL, "/theme-packages", "")));
        assertNull(controller.nestedDir(new Config.Storage(TYPE_LOCAL, "", ""), new Config.Storage(TYPE_MINIO, "/theme-packages", "")));
        // 同一个目录不算“之下”
        assertNull(controller.nestedDir(html, new Config.Storage(TYPE_LOCAL, "/html", "")));
    }
}
