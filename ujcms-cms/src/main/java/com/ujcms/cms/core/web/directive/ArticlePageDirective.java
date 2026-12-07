package com.ujcms.cms.core.web.directive;

import com.ujcms.cms.core.component.BrowsePermission;
import com.ujcms.cms.core.service.ArticleService;
import com.ujcms.cms.core.service.ChannelService;
import freemarker.core.Environment;
import freemarker.template.TemplateDirectiveBody;
import freemarker.template.TemplateException;
import freemarker.template.TemplateModel;

import java.io.IOException;
import java.util.Map;

/**
 * 文章分页 标签
 *
 * @author PONY
 */
public class ArticlePageDirective extends ArticleListDirective {
    @SuppressWarnings({"rawtypes", "unchecked"})
    @Override
    public void execute(Environment env, Map params, TemplateModel[] loopVars, TemplateDirectiveBody body)
            throws TemplateException, IOException {
        doExecute(env, params, loopVars, body, true);
    }

    public ArticlePageDirective(ArticleService articleService, ChannelService channelService,
                                BrowsePermission browsePermission) {
        super(articleService, channelService, browsePermission);
    }
}
