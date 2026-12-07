package com.ujcms.cms.core.web.backendapi;

import java.util.Objects;
import com.ujcms.cms.core.aop.annotations.OperationLog;
import com.ujcms.cms.core.aop.enums.OperationType;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.generator.HtmlGenerator;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.OrgService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.service.ThemeInstallService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.UrlConstants;
import com.ujcms.common.web.Entities;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Servlets;
import com.ujcms.common.web.Responses.Body;
import com.ujcms.common.web.exception.Http400Exception;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;

/**
 * 站点设置 Controller
 *
 * @author PONY
 */
@RestController("backendSiteSettingsController")
@RequestMapping(UrlConstants.BACKEND_API + "/core/site-settings")
public class SiteSettingsController {
    private final SiteService service;
    private final ConfigService configService;
    private final ThemeInstallService themeInstallService;
    private final HtmlGenerator htmlGenerator;
    private final OrgService orgService;

    public SiteSettingsController(SiteService service, ConfigService configService,
                                  ThemeInstallService themeInstallService, HtmlGenerator htmlGenerator,
                                  OrgService orgService) {
        this.orgService = orgService;
        this.service = service;
        this.configService = configService;
        this.themeInstallService = themeInstallService;
        this.htmlGenerator = htmlGenerator;
    }

    @GetMapping()
    @PreAuthorize("hasAnyAuthority('siteSettings:show','*')")
    public Site show() {
        return Contexts.getCurrentSite();
    }

    @PutMapping("base")
    @PreAuthorize("hasAnyAuthority('siteSettings:base:update','*')")
    @OperationLog(module = "siteSettings", operation = "updateBase", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateBase(@RequestBody @Valid Site bean, HttpServletRequest request) {
        Site site = Contexts.getCurrentSite();
        // 改换自定义设置模型时校验绑定（本站或全局的站点设置模型）；未改时不校验，存量数据照常保存
        if (!Objects.equals(bean.getModelId(), site.getModelId())) {
            service.validateModel(site.getId(), bean.getModelId());
        }
        // 所属组织改了：与站点管理的编辑同一口径——须是已存在的后台组织，并且在操作者的组织范围之内。
        // 站点的所属组织决定谁能进入这个站点，也是用户列表、在线会话等的组织范围；不检查就能把站点交给任意组织。
        // 与上面的模型一样在写入之前校验：拒绝时当前站点对象不被改写
        if (!Objects.equals(bean.getOrgId(), site.getOrgId())) {
            service.validateOrg(bean);
            orgService.requireWithinOperatorRange(Contexts.getCurrentUser(), bean.getOrgId());
        }
        Short origStatus = site.getStatus();
        Entities.copy(bean, site, "id", "parentId", "order", "watermark", "html", "customs");
        // 站点保存是激活的等价写入面（与站点管理的编辑一致）：纯数据包、要求更高版本的主题不能绑定
        themeInstallService.validateThemeAssignable(site.getId(), site.getTheme());
        themeInstallService.validateThemeAssignable(site.getId(), site.getMobileTheme());
        service.validateAddress(site, Boolean.TRUE.equals(site.getConfig().getMultiDomain()));
        service.update(site);
        // 开启、关闭站点时与站点管理的开启、关闭一致：已开启静态化的站点关闭时删除静态页，开启时重新生成
        if (!Objects.equals(origStatus, site.getStatus()) && site.getHtml().isEnabled()) {
            User user = Contexts.getCurrentUser();
            htmlGenerator.updateAllHtml(site.getId(), user.getId(), Servlets.getMessage(request, "task.html.all"),
                    List.of(site));
        }
        return Responses.ok();
    }

    @PutMapping("watermark")
    @PreAuthorize("hasAnyAuthority('siteSettings:watermark:update','*')")
    @OperationLog(module = "siteSettings", operation = "updateWatermark", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateWatermark(@RequestBody @Valid Site.Watermark bean) {
        Site site = Contexts.getCurrentSite();
        site.setWatermark(bean);
        service.update(site);
        return Responses.ok();
    }

    @PutMapping("message-board")
    @PreAuthorize("hasAnyAuthority('siteSettings:messageBoard:update','*')")
    @OperationLog(module = "siteSettings", operation = "updateMessageBoard", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateMessageBoard(@RequestBody @Valid Site.MessageBoard bean) {
        Site site = Contexts.getCurrentSite();
        site.setMessageBoard(bean);
        service.update(site);
        return Responses.ok();
    }

    @PutMapping("comment")
    @PreAuthorize("hasAnyAuthority('siteSettings:comment:update','*')")
    @OperationLog(module = "siteSettings", operation = "updateComment", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateComment(@RequestBody @Valid Site.Comment bean) {
        Site site = Contexts.getCurrentSite();
        site.setComment(bean);
        service.update(site);
        return Responses.ok();
    }

    @PutMapping("contribute")
    @PreAuthorize("hasAnyAuthority('siteSettings:contribute:update','*')")
    @OperationLog(module = "siteSettings", operation = "updateContribute", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateContribute(@RequestBody @Valid Site.Contribute bean) {
        Site site = Contexts.getCurrentSite();
        site.setContribute(bean);
        service.update(site);
        return Responses.ok();
    }

    @PutMapping("disclosure")
    @PreAuthorize("hasAnyAuthority('siteSettings:disclosure:update','*')")
    @OperationLog(module = "siteSettings", operation = "updateDisclosure", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateDisclosure(@RequestBody @Valid Site.Disclosure bean) {
        Site site = Contexts.getCurrentSite();
        site.setDisclosure(bean);
        service.update(site);
        return Responses.ok();
    }

    @PutMapping("mailbox")
    @PreAuthorize("hasAnyAuthority('siteSettings:mailbox:update','*')")
    @OperationLog(module = "siteSettings", operation = "updateMailbox", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateMailbox(@RequestBody @Valid Site.Mailbox bean) {
        // 延期是为了多给时间：延期后的期限不比原期限长，延期的信件反而更早超期
        if (bean.getExtendedDays() <= bean.getHandlingDays()) {
            throw new Http400Exception("error.site.mailbox.extendedDays", String.valueOf(bean.getExtendedDays()),
                    String.valueOf(bean.getHandlingDays()));
        }
        Site site = Contexts.getCurrentSite();
        site.setMailbox(bean);
        service.update(site);
        return Responses.ok();
    }

    @PutMapping("interview")
    @PreAuthorize("hasAnyAuthority('siteSettings:interview:update','*')")
    @OperationLog(module = "siteSettings", operation = "updateInterview", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateInterview(@RequestBody @Valid Site.Interview bean) {
        Site site = Contexts.getCurrentSite();
        site.setInterview(bean);
        service.update(site);
        return Responses.ok();
    }

    @PutMapping("accessibility")
    @PreAuthorize("hasAnyAuthority('siteSettings:accessibility:update','*')")
    @OperationLog(module = "siteSettings", operation = "updateAccessibility", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateAccessibility(@RequestBody @Valid Site.Accessibility bean) {
        Site site = Contexts.getCurrentSite();
        site.setAccessibility(bean);
        service.update(site);
        return Responses.ok();
    }

    @PutMapping("permalink")
    @PreAuthorize("hasAnyAuthority('siteSettings:permalink:update','*')")
    @OperationLog(module = "siteSettings", operation = "updatePermalink", type = OperationType.UPDATE)
    public ResponseEntity<Body> updatePermalink(@RequestBody @Valid Site.Permalink bean) {
        Site site = Contexts.getCurrentSite();
        site.setPermalink(bean);
        service.update(site);
        return Responses.ok();
    }

    @PutMapping("census")
    @PreAuthorize("hasAnyAuthority('siteSettings:census:update','*')")
    @OperationLog(module = "siteSettings", operation = "updateCensus", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateCensus(@RequestBody @Valid Site.Census bean) {
        Site site = Contexts.getCurrentSite();
        site.setCensus(bean);
        service.update(site);
        return Responses.ok();
    }

    @PutMapping("ai")
    @PreAuthorize("hasAnyAuthority('siteSettings:ai:update','*')")
    @OperationLog(module = "siteSettings", operation = "updateAi", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateAi(@RequestBody @Valid Site.Ai bean) {
        if (bean.getAutoApproveBelow() >= bean.getAutoBlockAbove()) {
            throw new Http400Exception("autoApproveBelow must be less than autoBlockAbove");
        }
        Site site = Contexts.getCurrentSite();
        site.setAi(bean);
        service.update(site);
        return Responses.ok();
    }

    /**
     * 站点 AI 功能页的全局就绪状态：全局开关与各功能服务商是否可解析，仅布尔值、不含任何凭证。
     * 站点管理员通常没有 config:ai:show 权限、看不到全局设置，本接口让站点页能提示“开关不生效”的原因
     * 并给出处理去向（docs/spec/ai/ai-foundation.md §5、§7）
     */
    @GetMapping("ai/readiness")
    @PreAuthorize("hasAnyAuthority('siteSettings:ai:update','*')")
    public AiReadinessResult aiReadiness() {
        Config.Ai ai = configService.getUnique().getAi();
        return new AiReadinessResult(ai.isEnabled(), ai.resolvesProvider(null),
                ai.resolvesProvider(ai.getWritingProvider()), ai.resolvesProvider(ai.getModerationProvider()),
                ai.resolvesTranslationProvider());
    }

    /**
     * AI 全局就绪状态。服务商字段表示对应功能的服务商是否可解析（含回落到默认服务商）
     *
     * @param enabled             全局是否开启
     * @param defaultProvider     默认服务商是否可解析（未单独指定服务商的功能，如智能SEO）
     * @param writingProvider     写作服务商是否可解析（写作助手、回复拟稿）
     * @param moderationProvider  审核服务商是否可解析（AI审核）
     * @param translationProvider 翻译服务商默认路径是否可用（AI预翻译；机器翻译引擎看凭证是否完整）
     */
    public record AiReadinessResult(boolean enabled, boolean defaultProvider, boolean writingProvider,
                                    boolean moderationProvider, boolean translationProvider) {
    }

    @PutMapping("geo")
    @PreAuthorize("hasAnyAuthority('siteSettings:geo:update','*')")
    @OperationLog(module = "siteSettings", operation = "updateGeo", type = OperationType.UPDATE, body = false)
    public ResponseEntity<Body> updateGeo(@RequestBody @Valid Site.Geo bean) {
        Site site = Contexts.getCurrentSite();
        // 百度推送接口地址带令牌，接口不回显：留空表示沿用已存的地址
        if (StringUtils.isBlank(bean.getBaiduPushUrl())) {
            bean.setBaiduPushUrl(site.getGeo().getBaiduPushUrl());
        }
        site.setGeo(bean);
        service.update(site);
        return Responses.ok();
    }

    @PutMapping("editor")
    @PreAuthorize("hasAnyAuthority('siteSettings:editor:update','*')")
    @OperationLog(module = "siteSettings", operation = "updateEditor", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateEditor(@RequestBody Map<String, Object> bean) {
        Site site = Contexts.getCurrentSite();
        site.setEditor(bean);
        service.update(site);
        return Responses.ok();
    }

    @PutMapping("customs")
    @PreAuthorize("hasAnyAuthority('siteSettings:customs:update','*')")
    @OperationLog(module = "siteSettings", operation = "updateCustoms", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateCustoms(@RequestBody Map<String, Object> customs) {
        Site site = Contexts.getCurrentSite();
        site.setCustoms(customs);
        service.update(site);
        return Responses.ok();
    }

    @GetMapping("html")
    @PreAuthorize("hasAnyAuthority('siteSettings:html:show','*')")
    public Site.Html showHtml() {
        return Contexts.getCurrentSite().getHtml();
    }

    @PutMapping("html")
    @PreAuthorize("hasAnyAuthority('siteSettings:html:update','*')")
    @OperationLog(module = "siteSettings", operation = "updateHtml", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateHtml(@RequestBody @Valid Site.Html bean) {
        Site site = Contexts.getCurrentSite();
        service.updateHtml(site, bean);
        return Responses.ok();
    }
}