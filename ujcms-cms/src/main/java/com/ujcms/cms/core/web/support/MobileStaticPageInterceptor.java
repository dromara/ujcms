package com.ujcms.cms.core.web.support;

import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.common.web.Servlets;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.HandlerInterceptor;
import ua_parser.Parser;

import java.io.IOException;

/**
 * 手机端静态页拦截器。站点开启了静态化并设置了手机端主题时，手机访问电脑端静态页（目录或 .html 文件），
 * 手机端静态页（{@link Site.Html#MOBILE_PATH} 目录下的同名文件）存在就转发过去；不存在的照常处理，由动态页面按手机端渲染。
 * <p>
 * 同一个地址按访问设备返回不同的页面，响应带 {@code Vary: User-Agent}，以免 CDN、代理把电脑端页面缓存给手机。
 * 多域名站点的静态页按域名分目录，须由 Web 服务器分发，这里不处理。
 *
 * @author PONY
 */
public class MobileStaticPageInterceptor implements HandlerInterceptor {
    private static final String HTML_SUFFIX = ".html";
    private static final String INDEX_HTML = "index.html";

    private final SiteService siteService;
    private final ConfigService configService;
    private final ResourceLoader resourceLoader;
    private final Parser uaParser;

    public MobileStaticPageInterceptor(SiteService siteService, ConfigService configService,
                                       ResourceLoader resourceLoader, Parser uaParser) {
        this.siteService = siteService;
        this.configService = configService;
        this.resourceLoader = resourceLoader;
        this.uaParser = uaParser;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException, ServletException {
        if (request.getDispatcherType() != DispatcherType.REQUEST
                || !("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod()))) {
            return true;
        }
        String path = Servlets.getRelativePath(request);
        if (!path.endsWith("/") && !path.endsWith(HTML_SUFFIX)) {
            return true;
        }
        Site site = findSite(request, path);
        if (site == null || !site.isHtmlEnabled() || !site.hasMobileTheme()
                || Boolean.TRUE.equals(site.getConfig().getMultiDomain())) {
            return true;
        }
        response.addHeader(HttpHeaders.VARY, HttpHeaders.USER_AGENT);
        if (!FrontendInterceptor.isMobile(uaParser, request.getHeader(HttpHeaders.USER_AGENT))) {
            return true;
        }
        String mobilePath = mobilePath(site.getSubDir(), path);
        if (mobilePath == null || !resourceLoader.getResource(mobilePath).isReadable()) {
            return true;
        }
        request.getRequestDispatcher(mobilePath).forward(request, response);
        return false;
    }

    /**
     * 按请求的域名和第一段路径找站点：先找子目录站点，没有就按域名找，再没有用默认站点
     */
    @Nullable
    private Site findSite(HttpServletRequest request, String path) {
        String host = request.getServerName();
        String first = firstSegment(path);
        if (first != null) {
            Site site = siteService.findByDomainAndSubDir(host, first);
            if (site == null) {
                site = siteService.findBySubDir(first);
            }
            if (site != null) {
                return site;
            }
        }
        Site site = siteService.findByDomain(host);
        return site != null ? site : siteService.select(configService.getUnique().getDefaultSiteId());
    }

    @Nullable
    private static String firstSegment(String path) {
        int end = path.indexOf('/', 1);
        return end > 1 ? path.substring(1, end) : null;
    }

    /**
     * 电脑端静态页地址对应的手机端静态页地址：站点子目录之后插入 {@code /m}，目录补上 {@code index.html}。
     * 已经是手机端地址的，或不在这个站点子目录下的，返回 {@code null}
     *
     * @param subDir 站点子目录，没有为 {@code null}
     * @param path   请求路径（不含上下文路径），以 {@code /} 或 {@code .html} 结尾
     */
    @Nullable
    static String mobilePath(@Nullable String subDir, String path) {
        String prefix = subDir != null && !subDir.isEmpty() ? "/" + subDir : "";
        if (!path.startsWith(prefix + "/")) {
            return null;
        }
        String rest = path.substring(prefix.length());
        String mobileDir = Site.Html.MOBILE_PATH + "/";
        if (rest.startsWith(mobileDir)) {
            return null;
        }
        if (rest.endsWith("/")) {
            rest += INDEX_HTML;
        }
        return prefix + Site.Html.MOBILE_PATH + rest;
    }
}
