package com.ujcms.cms.core.component;

import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.Group;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.lucene.ArticleLuceneArgs;
import com.ujcms.cms.core.service.GroupService;
import com.ujcms.cms.core.service.args.ArticleArgs;
import com.ujcms.cms.core.support.ApplicationContextHolder;
import com.ujcms.cms.core.support.Contexts;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 前台浏览权限（用户组的“浏览权限”：可以浏览全部栏目，或只浏览勾选的栏目）用在成批的内容上。
 * <p>
 * 单篇文章、栏目页由 {@link ArticleAccessGuard} 与前台栏目控制器判定；这里管列表与搜索：文章列表与分页（标签与公共接口）、
 * 全文检索、相关文章、专题文章、区域面板（含手选置顶）、猜你喜欢、关联了文章的区块项——没有权限的文章不出现，
 * 标题、摘要和检索片段也就不会带出去。
 * <p>
 * 静态页事先生成，访问时不再判断，所以只为游客能浏览的栏目及其文章生成；其余的链接用动态地址，访问时照常判断
 * （{@link #isStaticAllowed}）。生成静态页时没有访问者，列表按游客组取。
 *
 * @author PONY
 */
@Component
public class BrowsePermission {
    private final GroupService groupService;

    public BrowsePermission(GroupService groupService) {
        this.groupService = groupService;
    }

    /**
     * 当前访问者的用户组：已登录为其所属用户组，未登录（以及生成静态页）为游客组
     */
    public Group currentGroup() {
        User user = Contexts.findCurrentUser();
        return user != null ? user.getGroup() : groupService.getAnonymous();
    }

    /**
     * 游客组。面向所有人公开的输出（站点地图、llms.txt、静态页）按它取
     */
    public Group anonymousGroup() {
        return groupService.getAnonymous();
    }

    /**
     * 当前访问者的用户组受浏览权限限制时为其ID，可以浏览全部栏目时为 {@code null}。供自带语句的查询（专题文章）使用
     */
    @Nullable
    public Long browseGroupId() {
        Group group = currentGroup();
        return Boolean.TRUE.equals(group.getAllAccessPermission()) ? null : group.getId();
    }

    /**
     * 文章查询只取当前访问者可以浏览的栏目里的文章
     */
    public ArticleArgs restrict(ArticleArgs args) {
        return restrict(args, currentGroup());
    }

    public ArticleArgs restrict(ArticleArgs args, Group group) {
        if (!Boolean.TRUE.equals(group.getAllAccessPermission())) {
            args.browsableBy(group.getId());
        }
        return args;
    }

    /**
     * 全文检索只在当前访问者可以浏览的栏目里检索
     */
    public ArticleLuceneArgs restrict(ArticleLuceneArgs args) {
        return restrict(args, currentGroup());
    }

    public ArticleLuceneArgs restrict(ArticleLuceneArgs args, Group group) {
        args.setBrowsableChannelIds(channelIds(group));
        return args;
    }

    /**
     * 用户组可以浏览的栏目ID（全部站点）。可以浏览全部栏目时为 {@code null}
     */
    @Nullable
    public Set<Long> channelIds(Group group) {
        if (Boolean.TRUE.equals(group.getAllAccessPermission())) {
            return null;
        }
        return new HashSet<>(groupService.listAccessPermissions(group.getId(), null));
    }

    /**
     * 用户组能否浏览该栏目
     */
    public boolean permits(Group group, Long siteId, Long channelId) {
        if (Boolean.TRUE.equals(group.getAllAccessPermission())) {
            return true;
        }
        return groupService.listAccessPermissions(group.getId(), siteId).contains(channelId);
    }

    /**
     * 只留下用户组可以浏览的栏目里的文章。用于不经查询条件取出的列表（手选的相关文章等）；每个站点只取一次栏目
     */
    public List<Article> filter(List<Article> articles, Group group) {
        if (Boolean.TRUE.equals(group.getAllAccessPermission()) || articles.isEmpty()) {
            return articles;
        }
        Map<Long, Set<Long>> bySite = new HashMap<>(4);
        return articles.stream().filter(article -> bySite.computeIfAbsent(article.getSiteId(),
                siteId -> new HashSet<>(groupService.listAccessPermissions(group.getId(), siteId)))
                .contains(article.getChannelId())).toList();
    }

    /**
     * 该栏目及其文章能否生成静态页：游客组可以浏览。需要登录才能浏览的栏目不生成静态页，链接也用动态地址
     */
    public boolean isStaticAllowed(Long siteId, Long channelId) {
        return permits(anonymousGroup(), siteId, channelId);
    }

    /**
     * 供领域对象生成链接时使用（栏目、文章的 URL）。容器未就绪时（单元测试）不作限制
     */
    public static boolean staticAllowed(Long siteId, Long channelId) {
        return Optional.ofNullable(ApplicationContextHolder.getApplicationContext())
                .map(context -> context.getBean(BrowsePermission.class))
                .map(permission -> permission.isStaticAllowed(siteId, channelId))
                .orElse(true);
    }
}
