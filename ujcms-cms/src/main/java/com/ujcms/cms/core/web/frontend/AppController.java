package com.ujcms.cms.core.web.frontend;

import com.ujcms.cms.core.component.TemplateService;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.web.support.FrontendController;
import com.ujcms.common.web.exception.Http404Exception;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * App Controller — serves XHR-fragment templates accessed via {@code /app/<name>}.
 *
 * <p>{@code /app/user} resolves to {@code <theme>/templates/app/user.html}.
 *
 * @author PONY
 */
@FrontendController("frontendAppController")
public class AppController {
    private final TemplateService templateService;

    public AppController(TemplateService templateService) {
        this.templateService = templateService;
    }

    @GetMapping("/app/{name:[\\w-]+}")
    public String app(Site site, @PathVariable String name) {
        // 名称来自地址：主题里没有这个片段时 404。否则在找视图时失败，访客得到 500，日志里每次一条错误
        if (!templateService.templateExists(site, "app/" + name)) {
            throw new Http404Exception("App template not found: " + name);
        }
        return site.assembleTemplate("app/" + name);
    }
}
