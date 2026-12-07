package com.ujcms.cms.core.web.support;

import com.ujcms.cms.core.component.TemplateService;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.composition.SandboxSiteRegistry;
import com.ujcms.cms.core.security.PreviewTokenService;
import com.ujcms.cms.core.security.PreviewTrust;
import com.ujcms.cms.core.security.SiteSessionGuard;
import com.ujcms.cms.core.composition.ThemeSettingsService;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Frontends;
import com.ujcms.common.web.exception.Http401Exception;
import com.ujcms.common.web.exception.Http403Exception;
import com.ujcms.common.web.exception.Http404Exception;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.jspecify.annotations.Nullable;
import ua_parser.Client;
import ua_parser.Parser;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.Optional;

/**
 * 前台拦截器
 *
 * @author PONY
 */
public class FrontendInterceptor implements HandlerInterceptor {
    /**
     * 结构化主题布局的页面模板目录段（{@link Site#assembleTemplate}），用于从视图名反推裸模板名。
     */
    private static final String TEMPLATES_SEGMENT = "/templates/";
    /**
     * 按 User-Agent 记下是否手机（{@link #isMobile}）。解析要用几百条正则表达式逐条匹配，每个前台请求都解析一次的话，
     * 占去程序一成多的 CPU；访客的 User-Agent 种类不多，记住结果即可。条数有上限，乱填的 User-Agent 只是每次重新解析
     */
    private static final Cache<String, Boolean> MOBILE_BY_USER_AGENT = Caffeine.newBuilder().maximumSize(10_000).build();
    /**
     * 记住结果的 User-Agent 的最大长度。条数的上限管不住每条的长度：请求头可以有几 KB，不限长度的话，
     * 一个脚本用上万个不同的长 User-Agent 就能占去几十 MB 内存。浏览器的 User-Agent 远短于此，更长的照常解析、不记
     */
    public static final int CACHED_USER_AGENT_MAX_LENGTH = 512;

    private final UserService userService;
    private final SiteService siteService;
    private final ConfigService configService;
    private final ThemeSettingsService themeSettingsService;
    private final SandboxSiteRegistry sandboxSiteRegistry;
    private final PreviewTrust previewTrust;
    private final TemplateService templateService;
    private final Parser uaParser;

    public FrontendInterceptor(UserService userService, SiteService siteService, ConfigService configService,
                               ThemeSettingsService themeSettingsService,
                               SandboxSiteRegistry sandboxSiteRegistry, PreviewTrust previewTrust,
                               TemplateService templateService, Parser uaParser) {
        this.userService = userService;
        this.siteService = siteService;
        this.configService = configService;
        this.themeSettingsService = themeSettingsService;
        this.sandboxSiteRegistry = sandboxSiteRegistry;
        this.previewTrust = previewTrust;
        this.templateService = templateService;
        this.uaParser = uaParser;
    }

    /**
     * 是否手机访问：设备为 Mobile，或系统为 Android、iOS，平板除外。动态页面按此选用手机端主题，手机端静态页也按此分发，
     * 页面组件的“仅移动 / 仅桌面”也按它判断。平板按电脑显示，与“手机端模板主题”的说明、构建器的“平板”预览一致：
     * iPad 的标识里有 iPad；安卓平板的标识里没有 Mobile（安卓手机都有）
     */
    public static boolean isMobile(Parser uaParser, @Nullable String userAgent) {
        // 没有 User-Agent（脚本、探测请求）按电脑处理：解析结果里没有设备信息
        if (userAgent == null || isTablet(userAgent)) {
            return false;
        }
        if (userAgent.length() > CACHED_USER_AGENT_MAX_LENGTH) {
            return parseMobile(uaParser, userAgent);
        }
        return MOBILE_BY_USER_AGENT.get(userAgent, ua -> parseMobile(uaParser, ua));
    }

    private static boolean parseMobile(Parser uaParser, String userAgent) {
        Client client = uaParser.parse(userAgent);
        return "Mobile".equals(client.device.family)
                || "Android".equals(client.os.family)
                || "iOS".equals(client.os.family);
    }

    static boolean isTablet(String userAgent) {
        if (userAgent.contains("iPad") || userAgent.contains("Tablet")) {
            return true;
        }
        return userAgent.contains("Android") && !userAgent.contains("Mobile");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 当前用户。账号已被锁定、注销、禁用时按未登录处理，不等会话到期；口令改过、全部登录被结束之后，
        // 此前建立的会话同样按未登录处理（SiteSessionGuard）
        Optional.ofNullable(Contexts.findCurrentUsername()).map(userService::selectByUsername)
                .filter(found -> SiteSessionGuard.isCurrent(request, found))
                .filter(User::isEnabled).ifPresent(Contexts::setCurrentUser);
        // 访问设备
        Contexts.setMobile(isMobile(uaParser, request.getHeader("User-Agent")));
        // 能否预览：身份是控制台担保的（预览令牌，或控制台“前台预览”带过来的会话，见 PreviewTrust），
        // 且持有签发预览令牌的权限之一（PreviewTokenService#canPreview）。只看“已登录”不够：前台会话登录的会员也是已登录；
        // 只看权限也不够：后台账号在前台登录页登录不经过双因子验证
        User user = Contexts.findCurrentUser();
        boolean trusted = user != null && previewTrust.covers(request, user);
        Contexts.setPreviewTrusted(trusted);
        boolean canPreview = trusted && PreviewTokenService.canPreview(user);
        // 插槽预览（§11.2）：?_preview=draft 且可预览时置位（草稿可见 + 编辑深链锚点）；不可预览时照常渲染已发布内容
        Contexts.setSlotPreview("draft".equals(request.getParameter("_preview")) && canPreview);
        // 主题预览覆盖（design-review P2-1 / H1）：?_theme=<候选主题> 且可预览时置位——门槛与草稿预览同一口径。
        // 仅安全方法（与 PreviewAuthFilter §21 Q12(g) 一致）：预览是只读渲染，写请求不承载覆盖。不可预览时
        // 401 / 403 而非静默回退——静默渲染活动主题会让操作员误以为看到了候选主题（令牌过期同理，失败要响亮）。
        // 候选主题的存在性/可激活性在 SiteResolver 确定站点后校验。
        String themePreview = request.getParameter(Contexts.THEME_PREVIEW_PARAM);
        if (themePreview != null && !themePreview.isBlank() && isSafeMethod(request)) {
            if (!canPreview) {
                // preHandle 中途抛出时 Spring 不会回调本拦截器的 afterCompletion，先清掉已置的线程变量
                Contexts.clearCurrentUser();
                Contexts.clearMobile();
                Contexts.clearSlotPreview();
                Contexts.clearPreviewTrusted();
                if (user == null) {
                    throw new Http401Exception();
                }
                if (!trusted) {
                    throw new Http403Exception("error.previewFromConsole");
                }
                throw new Http403Exception("Theme preview requires one of " + PreviewTokenService.PREVIEW_PERMISSIONS);
            }
            Contexts.setThemePreview(themePreview);
        }
        return true;
    }

    private static boolean isSafeMethod(HttpServletRequest request) {
        String method = request.getMethod();
        return "GET".equals(method) || "HEAD".equals(method);
    }

    @Override
    public void postHandle(HttpServletRequest request, HttpServletResponse response, Object handler,
                           @Nullable ModelAndView modelAndView) {
        Site site = Contexts.findCurrentSite();
        Config config = configService.getUnique();
        if (site == null) {
            // 未找到站点，一般是因为抛出了异常，设置 templateUrl 让错误页面可以正确访问css、js等资源
            request.setAttribute(Frontends.TEMPLATE_URL, config.getTemplateStorage().getUrl());
            return;
        }
        requireTemplate(modelAndView, config);
        // 沙箱站点盖 noindex（sandbox-preview-site §5 / D8）：沙箱是启用的、知道地址即可访问的
        // 演示站——把爬虫挡在演示内容之外，并避免生产域名上的重复内容 SEO 损伤。沙箱强制动态渲染
        // （html 关闭，D8），前台控制器响应即全部渲染面；postHandle 在视图渲染前，响应头尚可写。
        if (sandboxSiteRegistry.isSandboxSite(site.getId())) {
            response.setHeader("X-Robots-Tag", "noindex, nofollow");
        }
        Site defaultSite = siteService.getDefaultSite(config.getDefaultSiteId());
        Frontends.setData(request, defaultSite);
        Frontends.setUser(request, Contexts.findCurrentUser());
        // 主题设置模型（§8.2）：theme.config.<group>.<name>。移动端用 mobileTheme（与 setData 的资源路径一致）。
        String themeName = Contexts.isMobile() ? site.getMobileTheme() : site.getTheme();
        request.setAttribute(Frontends.THEME, themeSettingsService.themeModel(site.getId(), themeName));
        setPageConfig(request, modelAndView, site, themeName);
    }

    /**
     * 控制器给出的模板在主题里没有时 404（页面找不到），不改用其它模板。
     * <p>
     * 不在这里查，就要到渲染时才发现找不到视图：那时已过了异常处理，访客得到 500，日志里每次一条错误。
     * postHandle 抛出的异常与控制器抛出的一样交给异常处理，显示 404 页面。无法校验（存储不可读、没有 {@code templates/} 目录）时放行
     */
    private void requireTemplate(@Nullable ModelAndView modelAndView, Config config) {
        String viewName = modelAndView != null ? modelAndView.getViewName() : null;
        // 只管主题模板：视图名形如 /{主题}/templates/{模板名}（Site#assembleTemplate），redirect:、forward: 不管
        if (viewName == null || !viewName.startsWith("/")) {
            return;
        }
        int idx = viewName.lastIndexOf(TEMPLATES_SEGMENT);
        if (idx < 0) {
            return;
        }
        String theme = config.getTemplateStorage().getPath() + viewName.substring(0, idx);
        String name = viewName.substring(idx + TEMPLATES_SEGMENT.length());
        if (!templateService.templateExists(theme, name)) {
            throw new Http404Exception("Template not found: " + viewName);
        }
    }

    /**
     * 页面作用域设置模型（manifest 2.0 §4.2）：{@code pageConfig.<group>.<field>}。
     * 按渲染上下文解析：控制器写入的未组装模板名 → 活动主题的页面清单
     * （页面名），叠加控制器写入的活动变体键（{@code surface:value}）的变体作用域设置（变体胜出）。
     * 无匹配页面清单且无活动变体 → 空 Map（模板取值宽松为空）。
     */
    private void setPageConfig(HttpServletRequest request, @Nullable ModelAndView modelAndView,
                               Site site, String themeName) {
        if (modelAndView == null || (modelAndView.getViewName() != null
                && modelAndView.getViewName().startsWith("redirect:"))) {
            return;
        }
        Map<String, Object> model = modelAndView.getModel();
        // 模板名兜底（component-settings §13）：仅 首页/栏目/文章/专题 控制器写 TEMPLATE_NAME
        // （轨道变体需要）；Search/Tag/Vote/Survey/FormType/Member 等系统页控制器不写——从已
        // 组装视图名（/{themeKey}/templates/<name>）反推裸模板名，让 system 页面清单
        // （pages/system.manifest.json）在区域指令与页面设置解析中生效。
        String viewName = modelAndView.getViewName();
        if (!(model.get(Frontends.TEMPLATE_NAME) instanceof String) && viewName != null) {
            int idx = viewName.lastIndexOf(TEMPLATES_SEGMENT);
            if (idx >= 0) {
                modelAndView.addObject(Frontends.TEMPLATE_NAME,
                        viewName.substring(idx + TEMPLATES_SEGMENT.length()));
            }
        }
        String templateName = model.get(Frontends.TEMPLATE_NAME) instanceof String name ? name : null;
        String variantKey = model.get(Frontends.LAYOUT_VARIANT) instanceof String key ? key : null;
        // 与静态页生成（HtmlService）同一口径
        Map<String, Map<String, Object>> pageConfig =
                themeSettingsService.pageConfigByTemplate(site.getId(), themeName, templateName, variantKey);
        request.setAttribute(Frontends.PAGE_CONFIG, pageConfig);
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                @Nullable Exception ex) {
        Contexts.clearCurrentUser();
        Contexts.clearCurrentSite();
        Contexts.clearMobile();
        Contexts.clearSlotPreview();
        Contexts.clearPreviewTrusted();
        Contexts.clearThemePreview();
    }
}
