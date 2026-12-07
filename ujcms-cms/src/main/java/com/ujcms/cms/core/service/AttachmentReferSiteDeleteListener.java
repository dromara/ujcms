package com.ujcms.cms.core.service;

import com.ujcms.cms.core.domain.generated.GeneratedSite;
import com.ujcms.cms.core.listener.SiteDeleteListener;
import org.springframework.stereotype.Component;

/**
 * 删除站点时清理指向其他站点附件的引用。
 * <p>
 * {@link AttachmentService#preSiteDelete} 只删除本站附件的引用。本站的文章、栏目、区块项、评论等也可能引用其他站点的附件
 * （按地址记录引用时不分站点），这些引用随引用方的行被批量删除后留了下来，那些附件就一直显示为“使用中”。
 * 本监听器排在最后执行，此时本站的内容都已删除：删除站点自身的引用，再删除全部孤立引用并重算使用状态。
 *
 * @author PONY
 */
@Component
public class AttachmentReferSiteDeleteListener implements SiteDeleteListener {
    private final AttachmentService attachmentService;

    public AttachmentReferSiteDeleteListener(AttachmentService attachmentService) {
        this.attachmentService = attachmentService;
    }

    @Override
    public void preSiteDelete(Long siteId) {
        // 站点行在全部监听器之后才删除，按引用方是否存在判断不到，单独删除
        attachmentService.deleteRefer(GeneratedSite.TABLE_NAME, siteId);
        attachmentService.deleteOrphanRefers();
    }

    /**
     * 排在全部站点删除监听器之后（值越大越先执行）
     */
    @Override
    public int deleteListenerOrder() {
        return 10;
    }
}
