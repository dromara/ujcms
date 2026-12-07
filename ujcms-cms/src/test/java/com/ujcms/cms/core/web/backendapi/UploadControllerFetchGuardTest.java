package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.domain.Config;
import org.junit.jupiter.api.Test;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 远程图片抓取地址校验（协议、端口、域名合法性、SSRF 白名单）。不做 DNS 解析；
 * 内网地址判定由 IpAddresses.isInternalHost 负责，另行测试。
 */
class UploadControllerFetchGuardTest {

    private static String check(String url, List<String> whiteList) throws MalformedURLException {
        return UploadController.checkFetchUrl(new URL(url), whiteList);
    }

    @Test
    void rejectsSchemePortLiteralAndUnlistedHosts() throws MalformedURLException {
        assertTrue(check("ftp://example.com/a.jpg", List.of("*")).startsWith("Only supports http"));
        assertTrue(check("http://example.com:8080/a.jpg", List.of("*")).startsWith("Only default port"));
        // IP 字面量（IPv4 与 IPv6）不是合法域名，即便白名单放开也拒绝
        assertTrue(check("http://8.8.8.8/a.jpg", List.of("*")).startsWith("Host is not valid"));
        assertTrue(check("http://[2001:db8::1]/a.jpg", List.of("*")).startsWith("Host is not valid"));
        assertTrue(check("http://example.com/a.jpg", List.of("other.com")).startsWith("Host not in whitelist"));
        assertTrue(check("http://example.com/a.jpg", List.of()).startsWith("Host not in whitelist"));
    }

    @Test
    void acceptsListedHostsAndWildcard() throws MalformedURLException {
        assertNull(check("http://example.com/a.jpg", List.of("example.com")));
        assertNull(check("https://sub.example.com/a.jpg", List.of("example.com")));
        assertNull(check("https://example.com/a.jpg", List.of("*")));
    }

    /**
     * 域名不区分大小写：白名单写成大写、图片地址的域名带大写都能匹配（N050）
     */
    @Test
    void hostMatchingIgnoresCase() throws MalformedURLException {
        Config.Security security = new Config.Security();
        security.setSsrfWhiteList("Example.COM\r\n");
        assertEquals(List.of("example.com"), security.getSsrfList());
        assertNull(check("http://IMG.Example.com/a.jpg", security.getSsrfList()));
    }

    /**
     * 抓取的图片登记为附件时的名称：远程地址的最后一段（%XX 还原成原来的字符），没有时用 image.扩展名，过长的截到附件名称上限
     */
    @Test
    void fetchedImageAttachmentName() {
        assertEquals("photo.jpg", UploadController.fetchedName("/a/b/photo.jpg", "jpg"));
        // 地址里的 %XX 还原成原来的字符；不是 %XX 的百分号保持原样
        assertEquals("图 1.png", UploadController.fetchedName("/a/%E5%9B%BE%201.png", "png"));
        assertEquals("100%.png", UploadController.fetchedName("/a/100%.png", "png"));
        assertEquals("image.png", UploadController.fetchedName("/", "png"));
        assertEquals("image.png", UploadController.fetchedName(null, "png"));
        assertEquals(150, UploadController.fetchedName("/" + "x".repeat(300), "png").length());
    }
}
