package com.ujcms.cms.core.component;

import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.Group;
import com.ujcms.cms.core.domain.generated.GeneratedArticle;
import com.ujcms.cms.core.lucene.ArticleLuceneArgs;
import com.ujcms.cms.core.service.GroupService;
import com.ujcms.cms.core.service.args.ArticleArgs;
import com.ujcms.common.query.QueryInfo;
import com.ujcms.common.query.QueryParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link BrowsePermission}：用户组的浏览权限落到列表、检索与静态页上
 */
class BrowsePermissionTest {
    private GroupService groupService;
    private BrowsePermission permission;
    private Group anonymous;

    @BeforeEach
    void setUp() {
        groupService = mock(GroupService.class);
        permission = new BrowsePermission(groupService);
        anonymous = group(Group.ANONYMOUS_ID, true);
        when(groupService.getAnonymous()).thenReturn(anonymous);
    }

    private static Group group(Long id, boolean all) {
        Group group = new Group();
        group.setId(id);
        group.setAllAccessPermission(all);
        return group;
    }

    private static Article article(long id, long siteId, long channelId) {
        Article article = new Article();
        article.setId(id);
        article.setSiteId(siteId);
        article.setChannelId(channelId);
        return article;
    }

    @Test
    void aGroupThatBrowsesEverythingAddsNoCondition() {
        ArticleArgs args = permission.restrict(ArticleArgs.of(), group(3L, true));
        assertTrue(args.getQueryMap().isEmpty());
        assertNull(permission.restrict(new ArticleLuceneArgs(), group(3L, true)).getBrowsableChannelIds());
        // 未登录即游客组
        assertNull(permission.browseGroupId());
    }

    @Test
    void aRestrictedGroupJoinsItsGrantsOnTheArticleChannel() {
        ArticleArgs args = permission.restrict(ArticleArgs.of(), group(7L, false));
        QueryInfo info = QueryParser.parse(args.getQueryMap(), GeneratedArticle.TABLE_NAME);
        assertNotNull(info);
        // 组与栏目是 ujcms_group_access 的联合主键：按栏目关联、按组过滤，一篇文章至多连出一行
        QueryInfo.JoinTable join = info.getJoinTables().get(0);
        assertEquals("ujcms_group_access", join.getTableName());
        assertEquals("t.channel_id_", join.getLeftId());
        assertEquals("groupAccess_.channel_id_", join.getRightId());
        QueryInfo.WhereCondition condition = info.getWhereConditions().get(0);
        assertEquals("groupAccess_.group_id_", condition.getColumn());
        assertEquals(7L, condition.getValue());
    }

    @Test
    void searchIsLimitedToBrowsableChannelsOfEverySite() {
        when(groupService.listAccessPermissions(7L, null)).thenReturn(List.of(5L, 6L));
        ArticleLuceneArgs args = permission.restrict(new ArticleLuceneArgs(), group(7L, false));
        assertEquals(Set.of(5L, 6L), Set.copyOf(args.getBrowsableChannelIds()));

        // 一个栏目也不能浏览：空集合，检索不到任何文章（而不是不限）
        when(groupService.listAccessPermissions(8L, null)).thenReturn(List.of());
        assertTrue(permission.restrict(new ArticleLuceneArgs(), group(8L, false)).getBrowsableChannelIds().isEmpty());
    }

    @Test
    void filterKeepsArticlesInBrowsableChannelsPerSite() {
        when(groupService.listAccessPermissions(7L, 1L)).thenReturn(List.of(5L));
        when(groupService.listAccessPermissions(7L, 2L)).thenReturn(List.of(9L));
        List<Article> kept = permission.filter(List.of(article(1, 1, 5), article(2, 1, 6), article(3, 2, 9),
                article(4, 2, 5)), group(7L, false));
        assertEquals(List.of(1L, 3L), kept.stream().map(Article::getId).toList());
    }

    @Test
    void staticPagesFollowTheAnonymousGroup() {
        assertTrue(permission.isStaticAllowed(1L, 5L));

        anonymous.setAllAccessPermission(false);
        when(groupService.listAccessPermissions(eq(Group.ANONYMOUS_ID), any())).thenReturn(List.of(5L));
        assertTrue(permission.isStaticAllowed(1L, 5L));
        assertFalse(permission.isStaticAllowed(1L, 6L));
        assertEquals(Group.ANONYMOUS_ID, permission.browseGroupId());
    }
}
