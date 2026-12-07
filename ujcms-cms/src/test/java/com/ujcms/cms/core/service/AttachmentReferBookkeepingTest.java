package com.ujcms.cms.core.service;

import com.ujcms.cms.core.component.ContentStatEvictor;
import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.BlockItem;
import com.ujcms.cms.core.domain.Model;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.mapper.AttachmentFavoriteMapper;
import com.ujcms.cms.core.mapper.AttachmentMapper;
import com.ujcms.cms.core.mapper.AttachmentReferMapper;
import com.ujcms.cms.ext.domain.Link;
import com.ujcms.common.db.identifier.SnowflakeSequence;
import com.ujcms.common.web.PathResolver;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 附件引用的记录：各类数据里的附件字段都要记下，批量删除引用方之后要清掉孤立引用，否则“清理未使用”误删或永远删不掉。
 */
class AttachmentReferBookkeepingTest {

    private static Model emptyModel() {
        Model model = mock(Model.class);
        when(model.getUrlsFromMap(any())).thenReturn(List.of());
        return model;
    }

    @Test
    void articleRecordsAudioAndOriginalFiles() {
        Article article = new Article();
        article.getExt().setAudio("/uploads/1/audio/a.mp3");
        article.getExt().setAudioOrig("/uploads/1/audio/a.wav");
        article.getExt().setVideoOrig("/uploads/1/video/v.mov");
        article.getExt().setDocOrig("/uploads/1/doc/d.docx");
        List<String> urls = article.getAttachmentUrls(emptyModel());
        assertTrue(urls.containsAll(List.of("/uploads/1/audio/a.mp3", "/uploads/1/audio/a.wav",
                "/uploads/1/video/v.mov", "/uploads/1/doc/d.docx")), urls.toString());
    }

    @Test
    void blockItemRecordsVideo() {
        BlockItem item = new BlockItem();
        item.setVideo("/uploads/1/video/b.mp4");
        assertTrue(item.getAttachmentUrls().contains("/uploads/1/video/b.mp4"));
    }

    @Test
    void siteRecordsWatermarkOverlay() {
        Site site = new Site();
        Site.Watermark watermark = new Site.Watermark();
        watermark.setOverlay("/uploads/1/image/wm.png");
        site.setWatermark(watermark);
        assertTrue(site.getAttachmentUrls(emptyModel()).contains("/uploads/1/image/wm.png"));
    }

    @Test
    void linkRecordsLogo() {
        Link link = new Link();
        link.setLogo("/uploads/1/image/logo.png");
        assertEquals(List.of("/uploads/1/image/logo.png"), link.getAttachmentUrls());
        assertEquals(List.of(), new Link().getAttachmentUrls());
    }

    @Test
    void urlsInSettingsWalkNestedValuesAndRichText() {
        Map<String, Object> settings = Map.of(
                "hero", Map.of("image", "/uploads/1/image/hero.jpg", "title", "Welcome"),
                "slides", List.of(Map.of("src", "https://cdn.example.com/s.png"), Map.of("n", 3)),
                "intro", "<p><img src=\"/uploads/1/image/in.png\"></p>");
        List<String> urls = AttachmentService.urlsIn(settings);
        assertTrue(urls.containsAll(List.of("/uploads/1/image/hero.jpg", "https://cdn.example.com/s.png",
                "/uploads/1/image/in.png")), urls.toString());
        assertTrue(!urls.contains("Welcome"));
        assertEquals(List.of("/uploads/1/image/x.png"),
                AttachmentService.urlsInJson("{\"a\":{\"b\":[\"/uploads/1/image/x.png\"]}}"));
        assertEquals(List.of(), AttachmentService.urlsInJson("not json"));
        assertEquals(List.of(), AttachmentService.urlsInJson(null));
    }

    private static AttachmentService service(AttachmentMapper mapper, AttachmentReferMapper referMapper) {
        return new AttachmentService(mapper, referMapper, mock(AttachmentFavoriteMapper.class),
                mock(ResourceCategoryService.class), mock(PathResolver.class), mock(SnowflakeSequence.class),
                mock(ContentStatEvictor.class));
    }

    @Test
    void orphanRefersAreDeletedAndUsageRecomputed() {
        AttachmentMapper mapper = mock(AttachmentMapper.class);
        AttachmentReferMapper referMapper = mock(AttachmentReferMapper.class);
        when(referMapper.listOrphanAttachmentIds("block_item", "ujcms_block_item")).thenReturn(List.of(7L, 8L));
        service(mapper, referMapper).deleteOrphanRefers("block_item");
        verify(referMapper).deleteOrphans("block_item", "ujcms_block_item");
        verify(mapper).updateUsed(Set.of(7L, 8L));
    }

    @Test
    void noOrphansNoWrites() {
        AttachmentMapper mapper = mock(AttachmentMapper.class);
        AttachmentReferMapper referMapper = mock(AttachmentReferMapper.class);
        when(referMapper.listOrphanAttachmentIds(anyString(), anyString())).thenReturn(List.of());
        service(mapper, referMapper).deleteOrphanRefers("link");
        verify(referMapper, never()).deleteOrphans(anyString(), anyString());
        verify(mapper, never()).updateUsed(any());
    }

    @Test
    void referTypeMustBeATableName() {
        AttachmentService service = service(mock(AttachmentMapper.class), mock(AttachmentReferMapper.class));
        assertThrows(IllegalArgumentException.class, () -> service.deleteOrphanRefers("article; drop table x"));
        assertThrows(IllegalArgumentException.class, () -> service.deleteOrphanRefers("Article"));
    }

    @Test
    void siteDeleteSweepsEveryReferType() {
        AttachmentMapper mapper = mock(AttachmentMapper.class);
        AttachmentReferMapper referMapper = mock(AttachmentReferMapper.class);
        when(referMapper.listReferTypes()).thenReturn(List.of("article", "comment"));
        when(referMapper.listOrphanAttachmentIds(anyString(), anyString())).thenReturn(List.of());
        AttachmentService service = service(mapper, referMapper);
        new AttachmentReferSiteDeleteListener(service).preSiteDelete(3L);
        verify(referMapper).deleteByReferTypeAndReferId("site", 3L);
        verify(referMapper).listOrphanAttachmentIds("article", "ujcms_article");
        verify(referMapper).listOrphanAttachmentIds("comment", "ujcms_comment");
    }
}
