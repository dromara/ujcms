package com.ujcms.cms.core.service;

import com.ujcms.cms.core.component.StaticPathGuard;
import com.ujcms.cms.core.component.ContentStatEvictor;
import com.ujcms.cms.core.component.SlugGenerator;
import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.ArticleTopic;
import com.ujcms.cms.core.domain.Topic;
import com.ujcms.cms.core.generator.HtmlService;
import com.ujcms.cms.core.lucene.ArticleLucene;
import com.ujcms.cms.core.mapper.*;
import com.ujcms.cms.core.security.HtmlSanitizeService;
import com.ujcms.common.db.identifier.SnowflakeSequence;
import com.ujcms.common.web.exception.LogicException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * {@link ArticleService#assignToTopics}：文章编辑页保存时按专题差量更新——仍在的专题保留排序，移出的删除，
 * 新加入的排到专题末尾；不再整体删除重建（那会把文章在各专题里排好的位置冲掉）
 */
@SuppressWarnings("unchecked")
class ArticleTopicAssignTest {
    private ArticleTopicMapper topicMapper;
    private TopicService topicService;
    private ArticleService service;

    @BeforeEach
    void setUp() {
        ArticleMapper mapper = mock(ArticleMapper.class);
        topicMapper = mock(ArticleTopicMapper.class);
        topicService = mock(TopicService.class);
        service = new ArticleService(mock(HtmlService.class), mock(HtmlSanitizeService.class),
                mock(ObjectProvider.class), mock(ChannelService.class), mock(TagService.class),
                mock(BlockItemService.class), mock(ArticleLucene.class), mapper, mock(ArticleExtMapper.class),
                mock(ArticleTagMapper.class), topicMapper, mock(ArticleRelatedMapper.class),
                mock(ArticleI18nMapper.class), mock(ArticleI18nAnchorService.class), topicService,
                mock(AttachmentService.class), mock(SnowflakeSequence.class), mock(SlugGenerator.class),
                mock(ContentStatEvictor.class), mock(SiteMapper.class), mock(StaticPathGuard.class));
        Article article = new Article();
        article.setId(1L);
        article.setSiteId(1L);
        when(mapper.select(1L)).thenReturn(article);
        when(topicService.select(anyLong())).thenAnswer(inv -> topic(inv.getArgument(0), 1L));
    }

    private static Topic topic(Long id, Long siteId) {
        Topic topic = new Topic();
        topic.setId(id);
        topic.setSiteId(siteId);
        return topic;
    }

    @Test
    void keepsExistingRowsRemovesDroppedAndAppendsNew() {
        when(topicMapper.listTopicIdsByArticleId(1L)).thenReturn(List.of(10L, 20L));
        when(topicMapper.selectMaxOrderByTopicId(30L)).thenReturn(50000);

        service.assignToTopics(1L, List.of(20L, 30L, 30L));

        verify(topicMapper, never()).deleteByArticleId(anyLong());
        verify(topicMapper).delete(1L, 10L);
        verify(topicMapper, never()).delete(1L, 20L);
        ArgumentCaptor<List<ArticleTopic>> rows = ArgumentCaptor.forClass(List.class);
        verify(topicMapper).insertAll(rows.capture());
        assertEquals(1, rows.getValue().size());
        assertEquals(30L, rows.getValue().get(0).getTopicId());
        assertEquals(60000, rows.getValue().get(0).getOrder());
    }

    @Test
    void unchangedTopicsWriteNothing() {
        when(topicMapper.listTopicIdsByArticleId(1L)).thenReturn(List.of(10L, 20L));

        service.assignToTopics(1L, List.of(20L, 10L));

        verify(topicMapper, never()).delete(anyLong(), anyLong());
        verify(topicMapper, never()).insertAll(anyList());
    }

    @Test
    void firstArticleOfAnEmptyTopicStartsAtZeroAndEmptyListRemovesAll() {
        when(topicMapper.listTopicIdsByArticleId(1L)).thenReturn(List.of(10L));
        when(topicMapper.selectMaxOrderByTopicId(40L)).thenReturn(null);

        service.assignToTopics(1L, List.of(40L));
        ArgumentCaptor<List<ArticleTopic>> rows = ArgumentCaptor.forClass(List.class);
        verify(topicMapper).insertAll(rows.capture());
        assertEquals(0, rows.getValue().get(0).getOrder());
        verify(topicMapper).delete(1L, 10L);

        service.assignToTopics(1L, null);
        verify(topicMapper, times(2)).delete(1L, 10L);
    }

    @Test
    void rejectsCrossSiteTopicBeforeWriting() {
        when(topicService.select(99L)).thenReturn(topic(99L, 2L));
        when(topicMapper.listTopicIdsByArticleId(1L)).thenReturn(List.of(10L));

        assertThrows(LogicException.class, () -> service.assignToTopics(1L, List.of(99L)));
        verify(topicMapper, never()).delete(anyLong(), anyLong());
        verify(topicMapper, never()).insertAll(any());
    }
}
