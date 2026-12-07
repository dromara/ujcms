package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.component.ArticleDataPermission;
import com.ujcms.cms.core.component.SlugGenerator;
import com.ujcms.cms.core.component.WordScreeningService;
import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.ArticleExt;
import com.ujcms.cms.core.domain.Role;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.generator.HtmlGenerator;
import com.ujcms.cms.core.service.ArticleExportService;
import com.ujcms.cms.core.service.ArticleRelatedService;
import com.ujcms.cms.core.service.ArticleService;
import com.ujcms.cms.core.service.ChannelService;
import com.ujcms.cms.core.service.TagService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.common.web.exception.Http400Exception;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 文章管理的“提交”：会员投稿在这里通过即发布，与编辑保存一样筛查敏感词；编辑自己的文章保存时已经筛查过，不再查
 */
class ArticleControllerSubmitTest {
    private static final long SITE = 1L;
    private static final String URL = "/api/backend/core/article/submit";

    private ArticleService service;
    private WordScreeningService wordScreeningService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(ArticleService.class);
        wordScreeningService = mock(WordScreeningService.class);
        ArticleDataPermission dataPermission = mock(ArticleDataPermission.class);
        mvc = MockMvcBuilders.standaloneSetup(new ArticleController(mock(HtmlGenerator.class), service,
                wordScreeningService, mock(SlugGenerator.class), mock(ArticleRelatedService.class),
                mock(TagService.class), mock(ChannelService.class), dataPermission,
                mock(ArticleExportService.class))).build();
        Site site = new Site();
        site.setId(SITE);
        site.setHtml(new Site.Html());
        Contexts.setCurrentSite(site);
        User user = new User();
        user.setId(2L);
        Contexts.setCurrentUser(user);
        when(dataPermission.scopeOf(eq(user), anyLong()))
                .thenReturn(new ArticleDataPermission.Scope(2L, Role.DATA_SCOPE_ALL, null, null));
    }

    @AfterEach
    void tearDown() {
        Contexts.setCurrentSite(null);
        Contexts.setCurrentUser(null);
    }

    private Article article(long id, short inputType) {
        Article article = new Article();
        article.setId(id);
        article.setSiteId(SITE);
        article.setStatus(Article.STATUS_PENDING);
        article.setInputType(inputType);
        // 标题存在扩展对象上，先设扩展对象
        article.setExt(new ArticleExt());
        article.setTitle("t" + id);
        when(service.select(id)).thenReturn(article);
        return article;
    }

    @Test
    void contributionWithASensitiveWordIsRefusedAndNothingIsSubmitted() {
        Article clean = article(100L, Article.INPUT_TYPE_CONTRIBUTE);
        Article dirty = article(101L, Article.INPUT_TYPE_CONTRIBUTE);
        when(wordScreeningService.firstSensitiveWord(dirty.getExt())).thenReturn("坏词");

        Throwable thrown = assertThrows(Throwable.class, () -> mvc.perform(put(URL)
                .contentType(MediaType.APPLICATION_JSON).content("[100,101]")));
        Throwable cause = thrown;
        while (cause.getCause() != null && !(cause instanceof Http400Exception)) {
            cause = cause.getCause();
        }
        assertInstanceOf(Http400Exception.class, cause);
        assertEquals("error.contribute.sensitiveWord", ((Http400Exception) cause).getCode());
        assertArrayEquals(new String[]{"t101", "坏词"}, ((Http400Exception) cause).getArgs());
        // 一篇不合格整批不提交
        verify(service, never()).submit(any(), anyLong());
        verify(wordScreeningService).firstSensitiveWord(clean.getExt());
    }

    @Test
    void editorsOwnArticleIsNotRescreened() throws Exception {
        Article own = article(100L, Article.INPUT_TYPE_NORMAL);
        when(wordScreeningService.firstSensitiveWord(any())).thenReturn("坏词");

        mvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("[100]")).andExpect(status().isOk());

        verify(service).submit(own, 2L);
    }
}
