package com.ujcms.cms.core.component;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.mapper.ArticleMapper;
import com.ujcms.cms.core.mapper.ChannelMapper;
import com.ujcms.cms.core.mapper.SiteMapper;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.common.web.exception.Http400Exception;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StaticPathGuardTest {
    private static final Long SITE = 1L;
    private SiteMapper siteMapper;
    private ChannelMapper channelMapper;
    private ArticleMapper articleMapper;
    private StaticPathGuard guard;

    @BeforeEach
    void setUp() {
        ConfigService configService = mock(ConfigService.class);
        Config config = new Config();
        Config.Storage template = new Config.Storage();
        template.setType(Config.Storage.TYPE_LOCAL);
        template.setPath("/tpl");
        config.setTemplateStorage(template);
        when(configService.getUnique()).thenReturn(config);
        siteMapper = mock(SiteMapper.class);
        when(siteMapper.countBySubDir(eq("en"), isNull())).thenReturn(1);
        channelMapper = mock(ChannelMapper.class);
        articleMapper = mock(ArticleMapper.class);
        guard = new StaticPathGuard(configService, siteMapper, channelMapper, articleMapper);
    }

    private static String code(Runnable check) {
        return assertThrows(Http400Exception.class, check::run).getCode();
    }

    @Test
    void programDirectoriesAndTheHomePageAreReserved() {
        for (String path : new String[]{"/cp/index", "/CP/index", "cp/index", "/themes/1/default/templates/index",
                "/theme-packages/x", "/uploads/a", "/static/x", "/WEB-INF/web", "/index", "/tpl/1/x", "/en/news", "/m/news"}) {
            assertEquals("error.staticPath.reserved", code(() -> guard.checkChannel(path, SITE, null)), path);
            assertEquals("error.staticPath.reserved", code(() -> guard.checkArticle(path, SITE, null)), path);
        }
    }

    @Test
    void charactersAndDotDotAreChecked() {
        for (String path : new String[]{"/a/../cp/index", "/a b", "/a.html", "/a?x"}) {
            assertEquals("error.staticPath.invalid", code(() -> guard.checkChannel(path, SITE, null)), path);
        }
    }

    @Test
    void ordinaryPathsPass() {
        for (String path : new String[]{"", "/news/index", "/index/about", "/special/{channel_slug}", "/a-b_c"}) {
            assertDoesNotThrow(() -> guard.checkChannel(path, SITE, 5L), path);
            assertDoesNotThrow(() -> guard.checkArticle(path, SITE, 5L), path);
        }
        assertDoesNotThrow(() -> guard.checkChannel(null, SITE, null));
    }

    @Test
    void fixedPathMustBeUniqueWithinTheSite() {
        when(channelMapper.existsByStaticPath(SITE, "/special", 5L)).thenReturn(1);
        assertEquals("error.staticPath.duplicated", code(() -> guard.checkChannel("/special", SITE, 5L)));
        when(articleMapper.existsByStaticPath(SITE, "/special", null)).thenReturn(1);
        assertEquals("error.staticPath.duplicated", code(() -> guard.checkArticle("/special", SITE, null)));
    }

    @Test
    void pathWithVariablesIsNotCheckedForDuplicates() {
        guard.checkChannel("/c/{channel_id}", SITE, null);
        guard.checkArticle("/a/{article_id}", SITE, null);
        verify(channelMapper, never()).existsByStaticPath(anyLong(), anyString(), any());
        verify(articleMapper, never()).existsByStaticPath(anyLong(), anyString(), any());
    }
}
