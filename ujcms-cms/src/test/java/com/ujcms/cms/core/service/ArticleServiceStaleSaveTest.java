package com.ujcms.cms.core.service;

import com.ujcms.cms.core.component.ContentStatEvictor;
import com.ujcms.cms.core.component.SlugGenerator;
import com.ujcms.cms.core.component.StaticPathGuard;
import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.generator.HtmlService;
import com.ujcms.cms.core.lucene.ArticleLucene;
import com.ujcms.cms.core.mapper.*;
import com.ujcms.cms.core.security.HtmlSanitizeService;
import com.ujcms.common.db.identifier.SnowflakeSequence;
import com.ujcms.common.web.exception.Http409Exception;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 文章保存的版本核对：编辑者带上打开文章时读到的修改时间（{@code baseModified}），这期间别人保存过就答 409，
 * 不用旧稿盖掉对方的内容。核对在取得源文章行锁之后；不带这个参数则不核对
 */
@SuppressWarnings("unchecked")
class ArticleServiceStaleSaveTest {
    private static final long SITE = 1L;
    private static final long ID = 100L;
    private static final OffsetDateTime STORED = OffsetDateTime.of(2026, 11, 23, 10, 0, 0, 0, ZoneOffset.ofHours(8));

    private ArticleMapper mapper;
    private SiteMapper siteMapper;
    private ChannelService channelService;
    private ArticleService service;
    private final User editor = mock(User.class);

    @BeforeEach
    void setUp() {
        mapper = mock(ArticleMapper.class);
        siteMapper = mock(SiteMapper.class);
        channelService = mock(ChannelService.class);
        service = new ArticleService(mock(HtmlService.class), mock(HtmlSanitizeService.class),
                mock(ObjectProvider.class), channelService, mock(TagService.class),
                mock(BlockItemService.class), mock(ArticleLucene.class), mapper, mock(ArticleExtMapper.class),
                mock(ArticleTagMapper.class), mock(ArticleTopicMapper.class), mock(ArticleRelatedMapper.class),
                mock(ArticleI18nMapper.class), mock(ArticleI18nAnchorService.class), mock(TopicService.class),
                mock(AttachmentService.class), mock(SnowflakeSequence.class),
                new SlugGenerator(mock(SiteMapper.class)),
                mock(ContentStatEvictor.class), siteMapper, mock(StaticPathGuard.class));
        Article stored = article();
        stored.setModified(STORED);
        User colleague = new User();
        colleague.setUsername("zhangsan");
        stored.setModifiedUser(colleague);
        when(mapper.select(ID)).thenReturn(stored);
    }

    private static Article article() {
        Article article = new Article();
        article.setId(ID);
        article.setSiteId(SITE);
        article.setChannelId(5L);
        return article;
    }

    private void save(OffsetDateTime baseModified) {
        service.update(article(), 2L, null, null, null, null, null, editor, baseModified);
    }

    @Test
    void aSaveFromAStaleCopyIsRefusedAndNamesWhoSavedInBetween() {
        Http409Exception e = assertThrows(Http409Exception.class, () -> save(STORED.minusMinutes(5)));
        assertTrue(e.getMessage().contains("error.article.modifiedSince"), e.getMessage());
        assertArrayEquals(new String[]{"zhangsan"}, e.getArgs());
        verify(mapper, never()).update(any(Article.class));
        // 核对在行锁之后：两个同时到达的保存只有先到的一个通过
        InOrder order = inOrder(siteMapper, mapper);
        order.verify(siteMapper).lockById(SITE);
        order.verify(mapper).lockById(ID);
        order.verify(mapper).select(ID);
    }

    @Test
    void aSaveFromTheCurrentCopyPassesTheCheck() {
        // 通过核对后进入保存：这里没有备栏目，保存在读栏目处以 IllegalArgumentException 停下，说明没有被 409 拦住
        assertThrows(IllegalArgumentException.class, () -> save(STORED));
        // 同一时刻，换了时区的写法
        assertThrows(IllegalArgumentException.class, () -> save(STORED.withOffsetSameInstant(ZoneOffset.UTC)));
    }

    @Test
    void withoutABaseNothingIsChecked() {
        assertThrows(IllegalArgumentException.class, () -> save(null));
        assertThrows(IllegalArgumentException.class,
                () -> service.update(article(), 2L, null, null, null, null, null, editor));
    }

    @Test
    void timesAreComparedToTheMillisecond() {
        OffsetDateTime micros = STORED.plusNanos(123_456_000);
        // 浏览器的日期对象丢了微秒，仍是同一份
        assertTrue(ArticleService.sameModified(micros, STORED.plusNanos(123_000_000)));
        assertFalse(ArticleService.sameModified(micros, STORED.plusNanos(124_000_000)));
        assertFalse(ArticleService.sameModified(STORED, STORED.plusSeconds(1)));
    }
}
