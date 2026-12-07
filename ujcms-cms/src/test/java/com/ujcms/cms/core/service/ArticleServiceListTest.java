package com.ujcms.cms.core.service;

import com.ujcms.cms.core.component.ContentStatEvictor;
import com.ujcms.cms.core.component.SlugGenerator;
import com.ujcms.cms.core.component.StaticPathGuard;
import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.generator.HtmlService;
import com.ujcms.cms.core.lucene.ArticleLucene;
import com.ujcms.cms.core.mapper.ArticleExtMapper;
import com.ujcms.cms.core.mapper.ArticleI18nMapper;
import com.ujcms.cms.core.mapper.ArticleMapper;
import com.ujcms.cms.core.mapper.ArticleRelatedMapper;
import com.ujcms.cms.core.mapper.ArticleTagMapper;
import com.ujcms.cms.core.mapper.ArticleTopicMapper;
import com.ujcms.cms.core.mapper.SiteMapper;
import com.ujcms.cms.core.security.HtmlSanitizeService;
import com.ujcms.cms.core.service.args.ArticleArgs;
import com.ujcms.common.db.identifier.SnowflakeSequence;
import com.ujcms.common.query.QueryParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 文章列表的栏目范围与排行列表候选缓存：{@link ArticleService} 把“含子栏目”展开成什么条件交给 Mapper。
 * 语句本身（{@code ArticleMapper.xml} 的 {@code selectAllWhere}）要连数据库才验证得到，这里只验证交出去的参数
 *
 * @author PONY
 */
class ArticleServiceListTest {
    private static final long PARENT = 5L;
    private static final long CHILD_A = 6L;
    private static final long CHILD_B = 7L;

    private ArticleMapper mapper;
    private ChannelService channelService;
    private ArticleService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        mapper = mock(ArticleMapper.class);
        channelService = mock(ChannelService.class);
        service = new ArticleService(mock(HtmlService.class), mock(HtmlSanitizeService.class),
                mock(ObjectProvider.class), channelService, mock(TagService.class),
                mock(BlockItemService.class), mock(ArticleLucene.class), mapper, mock(ArticleExtMapper.class),
                mock(ArticleTagMapper.class), mock(ArticleTopicMapper.class), mock(ArticleRelatedMapper.class),
                mock(ArticleI18nMapper.class), mock(ArticleI18nAnchorService.class), mock(TopicService.class),
                mock(AttachmentService.class), mock(SnowflakeSequence.class),
                new SlugGenerator(mock(SiteMapper.class)),
                mock(ContentStatEvictor.class), mock(SiteMapper.class), mock(StaticPathGuard.class));
    }

    @AfterEach
    void tearDown() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    private ArticleArgs subtree(List<Long> descendants) {
        when(channelService.listDescendantIds(List.of(PARENT))).thenReturn(descendants);
        return ArticleArgs.of().channelAncestorIds(List.of(PARENT));
    }

    private static Article article(long id) {
        Article article = new Article();
        article.setId(id);
        return article;
    }

    /**
     * Mapper 收到的三个范围参数：栏目树子查询、展开的栏目、候选文章
     */
    private void verifySelectAll(Collection<Long> ancestorIds, Collection<Long> channelIds,
                                 Collection<Long> candidateIds) {
        verify(mapper).selectAll(any(), ancestorIds == null ? isNull() : eq(ancestorIds),
                channelIds == null ? isNull() : eq(channelIds), candidateIds == null ? isNull() : eq(candidateIds),
                any(), any(), any(), any(), any());
    }

    @Test
    void aChannelWithoutChildrenIsComparedDirectly() {
        service.selectList(subtree(List.of(PARENT)), 0, 10);

        verifySelectAll(null, List.of(PARENT), null);
        verify(mapper, never()).selectIds(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void aChannelThatDoesNotExistMatchesNothing() {
        service.selectList(subtree(List.of()), 0, 10);

        // 空的栏目列表在语句里是 1=2
        verifySelectAll(null, List.of(), null);
    }

    @Test
    void noChannelPermissionStaysAnEmptyAncestorList() {
        service.selectList(ArticleArgs.of().channelAncestorIds(Collections.emptyList()), 0, 10);

        verifySelectAll(Collections.emptyList(), null, null);
        verify(channelService, never()).listDescendantIds(anyCollection());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aSubtreeWindowTakesCandidatesPerChannelThenSortsThemTogether() {
        ArticleArgs args = subtree(List.of(PARENT, CHILD_A, CHILD_B));
        when(mapper.selectIds(any(), isNull(), eq(List.of(PARENT)), isNull(), any(), any(), any(), any(), any()))
                .thenReturn(List.of());
        when(mapper.selectIds(any(), isNull(), eq(List.of(CHILD_A)), isNull(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(11L, 12L));
        when(mapper.selectIds(any(), isNull(), eq(List.of(CHILD_B)), isNull(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(21L));

        service.selectList(args, 0, 2);

        ArgumentCaptor<Collection<Long>> candidates = ArgumentCaptor.forClass(Collection.class);
        verify(mapper).selectAll(any(), isNull(), isNull(), candidates.capture(),
                any(), any(), any(), any(), any());
        assertEquals(List.of(11L, 12L, 21L), new ArrayList<>(candidates.getValue()));
    }

    @Test
    void aSubtreeWithNoCandidatesSkipsTheSecondStatement() {
        List<Article> list = service.selectList(subtree(List.of(PARENT, CHILD_A)), 0, 10);

        assertTrue(list.isEmpty());
        verify(mapper, never()).selectAll(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void aSubtreeWithoutALimitKeepsTheSubquery() {
        ArticleArgs args = subtree(List.of(PARENT, CHILD_A));

        service.selectList(args);

        verifySelectAll(List.of(PARENT), null, null);
    }

    @Test
    void manyChannelsOrADeepWindowKeepTheSubquery() {
        List<Long> nine = List.of(5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L, 13L);
        service.selectList(subtree(nine), 0, 10);
        // 3 个栏目 × 第 667 行起的窗口，候选超过 2000
        service.selectList(subtree(List.of(PARENT, CHILD_A, CHILD_B)), 660, 10);

        verify(mapper, times(2)).selectAll(any(), eq(List.of(PARENT)), isNull(), isNull(),
                any(), any(), any(), any(), any());
        verify(mapper, never()).selectIds(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void countingComparesTheExpandedChannels() {
        service.count(subtree(List.of(PARENT, CHILD_A)));

        verifySelectAll(null, List.of(PARENT, CHILD_A), null);
    }

    @Test
    void aRankListRunsInFullOnceThenOnlyAmongItsCandidates() {
        ArticleArgs args = ArticleArgs.of().siteId(1L);
        args.getQueryMap().put(QueryParser.ORDER_BY, "@articleExt-weekViews_desc");
        when(mapper.selectAll(any(), isNull(), isNull(), isNull(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(article(31L), article(32L)));
        when(mapper.selectAll(any(), isNull(), isNull(), eq(List.of(31L, 32L)), any(), any(), any(), any(), any()))
                .thenReturn(List.of(article(32L)));

        assertEquals(2, service.selectList(args, 0, 9).size());
        // 第二次：只在上次的两篇里按原条件再查，其中一篇已不符合条件
        List<Article> second = service.selectList(args, 0, 9);

        assertEquals(1, second.size());
        assertEquals(32L, second.get(0).getId());
        verify(mapper, times(1)).selectAll(any(), isNull(), isNull(), isNull(), any(), any(), any(), any(), any());
        // 取数范围不同是另一个列表
        service.selectList(args, 0, 5);
        verify(mapper, times(2)).selectAll(any(), isNull(), isNull(), isNull(), any(), any(), any(), any(), any());
    }

    @Test
    void anEmptyRankListIsRememberedToo() {
        ArticleArgs args = ArticleArgs.of().siteId(2L);
        args.getQueryMap().put(QueryParser.ORDER_BY, "@articleExt-downloads_desc");

        service.selectList(args, 0, 10);
        assertTrue(service.selectList(args, 0, 10).isEmpty());

        verify(mapper, times(1)).selectAll(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void aRankListInsideATransactionIsNotCached() {
        ArticleArgs args = ArticleArgs.of().siteId(3L);
        args.getQueryMap().put(QueryParser.ORDER_BY, "@articleExt-views_desc");
        when(mapper.selectAll(any(), isNull(), isNull(), isNull(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(article(41L)));
        TransactionSynchronizationManager.setActualTransactionActive(true);

        service.selectList(args, 0, 10);
        service.selectList(args, 0, 10);

        verify(mapper, times(2)).selectAll(any(), isNull(), isNull(), isNull(), any(), any(), any(), any(), any());
    }

    @Test
    void anOrdinaryListIsNeverCached() {
        ArticleArgs args = ArticleArgs.of().siteId(4L);
        args.getQueryMap().put(QueryParser.ORDER_BY, "publishDate_desc");
        when(mapper.selectAll(any(), isNull(), isNull(), isNull(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(article(51L)));

        service.selectList(args, 0, 10);
        service.selectList(args, 0, 10);

        verify(mapper, times(2)).selectAll(any(), isNull(), isNull(), isNull(), any(), any(), any(), any(), any());
    }
}
