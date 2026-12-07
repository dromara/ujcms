package com.ujcms.cms.ext.web.backendapi;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.Role;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.web.PathResolver;
import com.ujcms.common.web.exception.Http400Exception;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 上传压缩包并解压：包里的每个条目都按单个文件的规则检查。HTML 文件管理不能改动模板目录、控制台目录、上传目录，
 * 单个文件的操作靠 ID 检查挡住；压缩包只检查了解压到哪个目录，条目自带的路径（{@code themes/…}、{@code cp/…}）
 * 以前照写不误。
 */
class WebFileHtmlUploadZipTest {
    @TempDir
    Path webRoot;

    private WebFileHtmlController controller;

    @BeforeEach
    void setUp() {
        PathResolver pathResolver = mock(PathResolver.class);
        // HTML 存储点是网站根目录（默认）：/foo → <webRoot>/foo
        when(pathResolver.getRealPath(anyString(), any()))
                .thenAnswer(invocation -> webRoot + invocation.<String>getArgument(0));
        Props props = mock(Props.class);
        when(props.isFilesManagementEnabled()).thenReturn(true);
        when(props.getFilesExtensionExcludes()).thenReturn(List.of("jsp", "php"));
        controller = new WebFileHtmlController(pathResolver, props, mock(SiteService.class));

        Site site = new Site();
        site.setId(1L);
        site.setConfig(new Config());
        Contexts.setCurrentSite(site);
        User user = new User();
        user.setId(2L);
        Role role = new Role();
        role.setGlobalPermission(true);
        user.setRoleList(List.of(role));
        Contexts.setCurrentUser(user);
    }

    @AfterEach
    void tearDown() {
        Contexts.clearCurrentSite();
        Contexts.clearCurrentUser();
    }

    @Test
    void anOrdinaryArchiveIsExtracted() throws IOException {
        controller.uploadZip(zip("about/index.html", "about/img/logo.png"), "/");

        assertTrue(Files.isRegularFile(webRoot.resolve("about/index.html")));
        assertTrue(Files.isRegularFile(webRoot.resolve("about/img/logo.png")));
    }

    @Test
    void anEntryUnderTheTemplateDirectoryRefusesTheWholeArchive() throws IOException {
        MockMultipartFile file = zip("about/index.html", "themes/1/default/templates/index.html");

        // 不允许的是压缩包的内容，不是操作人的权限：400，说明是哪个条目
        Http400Exception e = assertThrows(Http400Exception.class, () -> controller.uploadZip(file, "/"));
        assertTrue(e.getMessage().contains("themes/1/default/templates/index.html"), e.getMessage());
        assertNothingWritten();
    }

    @Test
    void anEntryUnderTheConsoleOrUploadDirectoryRefusesTheWholeArchive() throws IOException {
        MockMultipartFile console = zip("cp/assets/index.js");
        MockMultipartFile uploads = zip("ok.html", "uploads/1/file/x.html");

        assertThrows(Http400Exception.class, () -> controller.uploadZip(console, "/"));
        assertThrows(Http400Exception.class, () -> controller.uploadZip(uploads, "/"));
        assertNothingWritten();
    }

    @Test
    void theExcludedDirectoryIsMatchedWhateverItsCase() throws IOException {
        // 大小写不敏感的文件系统上 Themes/ 与 themes/ 是同一个目录
        MockMultipartFile file = zip("Themes/1/default/templates/index.html");

        assertThrows(Http400Exception.class, () -> controller.uploadZip(file, "/"));
        assertNothingWritten();
    }

    @Test
    void aBackslashPathIsJudgedAsAPath() throws IOException {
        // Windows 上反斜杠是路径分隔符：拼目标路径时反斜杠按斜杠处理，落在模板目录下的照样拒绝
        MockMultipartFile file = zip("themes\\1\\default\\x.html");

        assertThrows(Http400Exception.class, () -> controller.uploadZip(file, "/"));
        assertNothingWritten();
    }

    @Test
    void anEntryClimbingOutOfTheTargetDirectoryIsRefused() throws IOException {
        MockMultipartFile file = zip("a/../../etc/x.html");

        assertThrows(Http400Exception.class, () -> controller.uploadZip(file, "/"));
        assertNothingWritten();
    }

    @Test
    void ignoredExtensionsAreSkippedNotRefused() throws IOException {
        controller.uploadZip(zip("a/shell.jsp", "a/page.html"), "/");

        assertFalse(Files.exists(webRoot.resolve("a/shell.jsp")));
        assertTrue(Files.isRegularFile(webRoot.resolve("a/page.html")));
    }

    private void assertNothingWritten() throws IOException {
        try (Stream<Path> files = Files.list(webRoot)) {
            assertEquals(List.of(), files.toList());
        }
    }

    private static MockMultipartFile zip(String... entryNames) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (String name : entryNames) {
                out.putNextEntry(new ZipEntry(name));
                out.write("x".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return new MockMultipartFile("file", "site.zip", "application/zip", bytes.toByteArray());
    }
}
