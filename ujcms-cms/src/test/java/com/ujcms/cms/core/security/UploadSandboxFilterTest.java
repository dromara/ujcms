package com.ujcms.cms.core.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 上传目录里的页面类文件在沙箱里打开：按响应的内容类型判断（HTML、SVG、XML），图片、PDF 等不带沙箱；上传路径之外的不受影响；
 * 路径的各种写法（大小写、编码、路径参数）都算上传路径。
 */
class UploadSandboxFilterTest {
    private final UploadSandboxFilter filter = new UploadSandboxFilter(() -> List.of("/uploads"));

    private MockHttpServletResponse serve(String uri, String contentType) throws Exception {
        return serve(uri, (response) -> response.setContentType(contentType));
    }

    private interface Writer {
        void write(HttpServletResponse response);
    }

    private MockHttpServletResponse serve(String uri, Writer writer) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setServletPath(uri);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = (req, res) -> writer.write((HttpServletResponse) res);
        filter.doFilter(request, response, chain);
        return response;
    }

    @Test
    void anHtmlFileUnderUploadsIsSandboxedWithoutTheSitesOrigin() throws Exception {
        MockHttpServletResponse response = serve("/uploads/1/2026/a.html", "text/html;charset=UTF-8");

        String csp = response.getHeader(UploadSandboxFilter.CSP);
        assertThat(csp).startsWith("sandbox").doesNotContain("allow-same-origin");
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
    }

    @Test
    void svgAndXmlAreDocumentsToo() throws Exception {
        assertThat(serve("/uploads/a.svg", "image/svg+xml").getHeader(UploadSandboxFilter.CSP)).isNotNull();
        assertThat(serve("/uploads/a.xml", "application/xml").getHeader(UploadSandboxFilter.CSP)).isNotNull();
        assertThat(serve("/uploads/a.xhtml", "application/xhtml+xml").getHeader(UploadSandboxFilter.CSP)).isNotNull();
    }

    @Test
    void theContentTypeCountsHoweverItIsSet() throws Exception {
        assertThat(serve("/uploads/a.html", (r) -> r.setHeader("Content-Type", "text/html"))
                .getHeader(UploadSandboxFilter.CSP)).isNotNull();
        assertThat(serve("/uploads/a.html", (r) -> r.addHeader("content-type", "TEXT/HTML"))
                .getHeader(UploadSandboxFilter.CSP)).isNotNull();
    }

    @Test
    void imagesPdfAndDownloadsAreNotSandboxed() throws Exception {
        for (String type : List.of("image/png", "application/pdf", "video/mp4", "text/plain", "application/zip",
                // Office 文档的类型名里有 xml 字样，但不是页面
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document")) {
            MockHttpServletResponse response = serve("/uploads/a.bin", type);
            assertThat(response.getHeader(UploadSandboxFilter.CSP)).as(type).isNull();
            // 类型不是页面的文件，浏览器也不得自行猜成页面
            assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        }
    }

    @Test
    void aFileWithoutAContentTypeStillForbidsSniffing() throws Exception {
        MockHttpServletResponse response = serve("/uploads/a", (r) -> { });

        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
    }

    @Test
    void pagesOutsideUploadsAreUntouched() throws Exception {
        MockHttpServletResponse response = serve("/channels/news/index.html", "text/html");

        assertThat(response.getHeader(UploadSandboxFilter.CSP)).isNull();
        assertThat(response.getHeader("X-Content-Type-Options")).isNull();
        assertThat(serve("/uploads-other/a.html", "text/html").getHeader(UploadSandboxFilter.CSP)).isNull();
    }

    @Test
    void otherSpellingsOfTheUploadPathCount() throws Exception {
        assertThat(serve("/Uploads/a.HTML", "text/html").getHeader(UploadSandboxFilter.CSP)).isNotNull();
        assertThat(serve("/x/../uploads/a.html", "text/html").getHeader(UploadSandboxFilter.CSP)).isNotNull();
        assertThat(serve("/uploads;x=1/a.html", "text/html").getHeader(UploadSandboxFilter.CSP)).isNotNull();
        assertThat(serve("/%75ploads/a.html", "text/html").getHeader(UploadSandboxFilter.CSP)).isNotNull();
    }

    @Test
    void rootsOutsideTheWebRootAreIgnored() {
        assertThat(UploadSandboxFilter.isUpload(List.of("/a.html"), List.of("", "/", "file:/data/uploads"))).isFalse();
        assertThat(UploadSandboxFilter.isUpload(List.of("/files/a.html"), List.of("/uploads", "/files"))).isTrue();
    }
}
