package com.ujcms.cms.core.security;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 主题源文件防护：模板存储路径下只放行公开目录与图片，主题包存储路径整体不对外；其它路径不受影响；
 * 大小写、编码、路径参数、{@code ..} 等变形写法绕不过去。
 */
class ThemeSourceGuardFilterTest {
    private static final ThemeSourceGuardFilter.Roots ROOTS =
            new ThemeSourceGuardFilter.Roots("/themes", "/theme-packages");
    private static final String PUBLIC_DIRS = "assets,thumbnails,_files";

    private final ThemeSourceGuardFilter filter = new ThemeSourceGuardFilter(() -> ROOTS, PUBLIC_DIRS);

    /** @return 经过过滤器后的响应状态码（404 = 拦截，200 = 放行）；Servlet 路径按容器的做法给出解码后的地址 */
    private int run(ThemeSourceGuardFilter filter, String contextPath, String uri, String servletPath)
            throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", contextPath + uri);
        req.setContextPath(contextPath);
        req.setServletPath(servletPath);
        MockHttpServletResponse resp = new MockHttpServletResponse();
        filter.doFilter(req, resp, new MockFilterChain());
        return resp.getStatus();
    }

    private int run(String uri) throws Exception {
        return run(filter, "", uri, uri);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/themes/1/default/assets/css/style.css",
            "/themes/1/default/assets/vendor/pdfjs/build/pdf.mjs",
            "/themes/1/default/assets/fonts/a.woff2",
            // 资源目录里的 html（如 pdf.js 的 viewer.html）属于资源，不是模板
            "/themes/1/default/assets/vendor/pdfjs/web/viewer.html",
            "/themes/1/default/thumbnails/hero-carousel.svg",
            // 13.0 之前主题的资源目录
            "/themes/1/old/_files/js/visit.js",
            // 封面、截图、缩略图允许放在主题目录内的任意位置
            "/themes/1/default/preview.svg",
            "/themes/1/shuili/preview.webp",
            "/themes/1/default/screenshots/home.PNG",
            "/themes/12/my-theme/docs/shot.jpeg",
    })
    void publicThemeFiles_pass(String uri) throws Exception {
        assertEquals(HttpServletResponse.SC_OK, run(uri));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/themes/1/default/templates/index.html",
            "/themes/1/default/templates/app/demo.html",
            "/themes/1/default/layout/base.html",
            "/themes/1/default/snippets/panels/hero.html",
            "/themes/1/default/theme.manifest.json",
            "/themes/1/default/pages/index.manifest.json",
            "/themes/1/default/shapes/hero.json",
            "/themes/1/default/seed/content/articles/a.json",
            "/themes/1/default/package.json",
            "/themes/1/default/_src/style.css",
            "/themes/1/default/LICENSE",
            // 旧版平铺结构：模板直接放在主题目录下
            "/themes/1/old/index.html",
            "/themes/1/old/inc_header.html",
            // 公开目录本身、站点目录、存储根目录下的其它内容（错误页模板）
            "/themes/1/default/assets",
            "/themes/1/default/",
            "/themes/1/logo.png",
            "/themes/error/404.html",
            "/themes",
            // 主题安装包
            "/theme-packages/default/1.5.3.zip",
            "/theme-packages/default/preview.png",
            "/theme-packages/",
    })
    void sourceFiles_notFound(String uri) throws Exception {
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(uri));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/",
            "/article/123",
            "/channel/news",
            "/uploads/1/image/a.jpg",
            "/uploads/1/file/themes/a.html",
            "/cp/index.html",
            "/api/article/1",
            "/static/captcha.js",
            // 只是名字相近，不在存储路径之下
            "/themes-doc/index.html",
            "/theme-packages2/a.zip",
    })
    void otherPaths_pass(String uri) throws Exception {
        assertEquals(HttpServletResponse.SC_OK, run(uri));
    }

    /** 不区分大小写的文件系统上，换个大小写就能命中同一个文件；公开目录也按不区分大小写放行。 */
    @Test
    void caseVariants() throws Exception {
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run("/Themes/1/default/Templates/index.html"));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run("/THEMES/1/DEFAULT/THEME.MANIFEST.JSON"));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run("/Theme-Packages/default/1.5.3.zip"));
        assertEquals(HttpServletResponse.SC_OK, run("/Themes/1/default/Assets/css/style.css"));
    }

    /** 编码、路径参数、重复斜杠、点段：原始地址与容器解析后的路径不一致，任何一种落在主题目录下都要过白名单。 */
    @Test
    void obfuscatedPaths_notFound() throws Exception {
        String decoded = "/themes/1/default/templates/index.html";
        // %74 = t，%2e = .
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(filter, "", "/%74hemes/1/default/templates/index.html", decoded));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(filter, "", "/themes/1/default/templates/index%2ehtml", decoded));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(filter, "", "//themes/1/default//templates/index.html", decoded));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(filter, "", "/x/../themes/1/default/templates/index.html", decoded));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(filter, "", "/themes/1/default/assets/../templates/index.html", decoded));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(filter, "", "/themes/1/default/assets/%2e%2e/templates/index.html", decoded));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(filter, "", "/themes/1/default/assets/..%2ftemplates/index.html", decoded));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(filter, "", "/themes/1/default/assets/..;/templates/index.html", decoded));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(filter, "", "/themes/1/default/templates/index.html;.png", decoded));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(filter, "", "/themes/1/default/templates;a=.png/index.html", decoded));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(filter, "", "/themes\\1\\default\\templates\\index.html", decoded));
        // 后缀看最后一段：伪装成图片后缀的写法定位不到模板文件，尾部的点或空格不算图片
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run("/themes/1/default/templates/index.html."));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run("/themes/1/default/templates/index.html%20"));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run("/themes/1/default/templates/.png/../index.html"));
        // 无法解码、含控制字符：另一种写法落在主题目录下时拦截
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(filter, "", "/themes/1/default/templates/index.html%zz", decoded));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(filter, "", "/themes/1/default/templates/index.html%00.png",
                "/themes/1/default/templates/index.html"));
        // 两种写法对不上（一种在公开目录、一种不在）同样拦截
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(filter, "", "/themes/1/default/assets/a.css", decoded));
    }

    /** 正常的编码写法（空格、中文文件名）不受影响。 */
    @Test
    void encodedPublicFile_passes() throws Exception {
        assertEquals(HttpServletResponse.SC_OK, run(filter, "", "/themes/1/default/assets/img/a%20b.png",
                "/themes/1/default/assets/img/a b.png"));
        assertEquals(HttpServletResponse.SC_OK, run(filter, "", "/themes/1/default/assets/img/%E5%9B%BE.png",
                "/themes/1/default/assets/img/图.png"));
        assertEquals(HttpServletResponse.SC_OK, run(filter, "", "/themes/1/default/assets/css/style.css;jsessionid=abc",
                "/themes/1/default/assets/css/style.css"));
    }

    /** 部署路径（context path）不属于存储路径：先去掉再判断。 */
    @Test
    void contextPath_isStripped() throws Exception {
        assertEquals(HttpServletResponse.SC_NOT_FOUND,
                run(filter, "/cms", "/themes/1/default/templates/index.html", "/themes/1/default/templates/index.html"));
        assertEquals(HttpServletResponse.SC_OK,
                run(filter, "/cms", "/themes/1/default/assets/a.css", "/themes/1/default/assets/a.css"));
        // 部署路径恰好叫 /themes：其下的普通页面不受影响
        assertEquals(HttpServletResponse.SC_OK, run(filter, "/themes", "/article/1", "/article/1"));
    }

    /** 存储路径可在后台修改：按当前配置的路径保护；不在程序目录内（file: 前缀、对象存储、空、根目录）时不限制。 */
    @Test
    void configuredRoots() throws Exception {
        ThemeSourceGuardFilter moved = new ThemeSourceGuardFilter(
                () -> new ThemeSourceGuardFilter.Roots("/tpl/Themes/", "packages"), PUBLIC_DIRS);
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(moved, "", "/tpl/themes/1/default/templates/index.html",
                "/tpl/themes/1/default/templates/index.html"));
        assertEquals(HttpServletResponse.SC_OK, run(moved, "", "/tpl/themes/1/default/assets/a.css",
                "/tpl/themes/1/default/assets/a.css"));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(moved, "", "/packages/default/1.0.0.zip",
                "/packages/default/1.0.0.zip"));
        // 原来的默认路径不再是存储路径
        assertEquals(HttpServletResponse.SC_OK, run(moved, "", "/themes/1/default/templates/index.html",
                "/themes/1/default/templates/index.html"));

        for (String root : new String[]{"file:/data/ujcms/themes", "", "/", null}) {
            ThemeSourceGuardFilter external = new ThemeSourceGuardFilter(
                    () -> new ThemeSourceGuardFilter.Roots(root, root), PUBLIC_DIRS);
            assertEquals(HttpServletResponse.SC_OK, run(external, "", "/themes/1/default/templates/index.html",
                    "/themes/1/default/templates/index.html"));
            assertEquals(HttpServletResponse.SC_OK, run(external, "", "/article/1", "/article/1"));
        }
        assertNull(ThemeSourceGuardFilter.normalizeRoot("file:/data/ujcms/themes"));
        assertEquals("/themes", ThemeSourceGuardFilter.normalizeRoot(" /Themes/ "));
    }

    /** ujcms.theme-public-dirs：加入的目录放行，去掉的目录不再放行；写成路径的条目忽略。 */
    @Test
    void publicDirs_configurable() throws Exception {
        ThemeSourceGuardFilter custom = new ThemeSourceGuardFilter(() -> ROOTS, " assets , /Static/ ,a/b,");
        assertEquals(HttpServletResponse.SC_OK, run(custom, "", "/themes/1/old/static/app.js", "/themes/1/old/static/app.js"));
        assertEquals(HttpServletResponse.SC_OK, run(custom, "", "/themes/1/old/assets/app.js", "/themes/1/old/assets/app.js"));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(custom, "", "/themes/1/old/_files/app.js", "/themes/1/old/_files/app.js"));
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(custom, "", "/themes/1/old/a/b/app.js", "/themes/1/old/a/b/app.js"));
    }

    /** 测试桩之类没有 Servlet 路径的请求：只按原始地址判断。 */
    @Test
    void emptyServletPath_usesRequestUri() throws Exception {
        assertEquals(HttpServletResponse.SC_NOT_FOUND, run(filter, "", "/themes/1/default/templates/index.html", ""));
        assertEquals(HttpServletResponse.SC_OK, run(filter, "", "/themes/1/default/assets/a.css", ""));
    }
}
