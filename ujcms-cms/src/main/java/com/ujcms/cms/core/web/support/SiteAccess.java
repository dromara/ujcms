package com.ujcms.cms.core.web.support;

import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.OrgService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.common.web.exception.Http403Exception;
import com.ujcms.common.web.exception.Http404Exception;
import org.springframework.stereotype.Component;

/**
 * 后台接口按请求里给出的站点ID操作<b>当前站点以外</b>的站点之前的检查。
 * <p>
 * 当前站点由 {@code BackendInterceptor} 按请求头确定，并检查过操作者能否进入（{@link OrgService#canEnterSite}）。
 * 少数接口另从路径或请求体里取站点ID（主题画廊可以在操作者管理的站点之间切换）：这个ID同样要过这一关，
 * 否则换一个ID就能在自己进不去的站点上安装、激活、卸载主题。只读出本站内容的操作（主题导出）要求更严，
 * 只认当前站点，见 {@code ThemeController#requireCurrentSite}。
 *
 * @author PONY
 */
@Component
public class SiteAccess {
    private final SiteService siteService;
    private final OrgService orgService;

    public SiteAccess(SiteService siteService, OrgService orgService) {
        this.siteService = siteService;
        this.orgService = orgService;
    }

    /**
     * 站点须存在，并且当前用户可以进入
     *
     * @return 这个站点
     * @throws Http404Exception 站点不存在
     * @throws Http403Exception 当前用户不能进入这个站点。不用 {@code SiteForbiddenException}：
     *                          那是“控制台的当前站点失效了”，控制台会清空当前站点并刷新
     */
    public Site requireEnterable(Long siteId) {
        Site site = siteService.select(siteId);
        if (site == null) {
            throw new Http404Exception(Site.NOT_FOUND + siteId);
        }
        User user = Contexts.getCurrentUser();
        if (!orgService.canEnterSite(user, site.getOrgId())) {
            throw new Http403Exception("error.siteForbidden", site.getName(), String.valueOf(site.getId()));
        }
        return site;
    }
}
