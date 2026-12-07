package com.ujcms.cms.core.web.api;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.AttachmentService;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.web.backendapi.AbstractUploadController.CropParams;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.common.image.ImageHandler;
import com.ujcms.common.web.PathResolver;
import com.ujcms.common.web.exception.Http400Exception;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.mock.web.MockMultipartHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 会员头像的上传和裁剪与评论图片、投稿图片受同样的限制：会员每日图片上限、会员图片最大长度。
 * 以前头像按后台的“图片最大长度”（出厂不限）且不查张数——任何一个登录会员都可以不限量、不限大小地往头像目录里传文件。
 */
class UploadControllerAvatarQuotaTest {
    private static final long USER_ID = 7L;

    private final AttachmentService attachmentService = mock(AttachmentService.class);
    private final ConfigService configService = mock(ConfigService.class);
    private final SiteService siteService = mock(SiteService.class);
    private final Config config = new Config();
    private final UploadController controller = new UploadController(attachmentService, mock(ImageHandler.class),
            mock(PathResolver.class), configService, siteService, mock(SiteResolver.class), new Props());

    @BeforeEach
    void setUp() {
        config.setDefaultSiteId(1L);
        // 出厂设置：后台“图片最大长度”不限，会员单张 5 MB、24 小时 50 张
        Config.Upload upload = new Config.Upload();
        config.setUpload(upload);
        when(configService.getUnique()).thenReturn(config);
        Site site = new Site();
        site.setId(1L);
        when(siteService.select(1L)).thenReturn(site);
        User user = new User();
        user.setId(USER_ID);
        Contexts.setCurrentUser(user);
    }

    @AfterEach
    void tearDown() {
        Contexts.clearCurrentUser();
        Contexts.clearCurrentSite();
    }

    private static MockMultipartHttpServletRequest upload(int bytes) {
        MockMultipartHttpServletRequest request = new MockMultipartHttpServletRequest();
        request.addFile(new MockMultipartFile("file", "avatar.png", "image/png", new byte[bytes]));
        return request;
    }

    @Test
    void theFactoryLimitsAreTheOnesTheTestAssumes() {
        Config.Upload upload = config.getUpload();
        assertEquals(0, upload.getImageLimitByte(), "后台图片最大长度出厂不限");
        assertEquals(5L * 1024 * 1024, upload.getMemberImageLimitByte());
        assertEquals(50, upload.getMemberImageDailyLimit());
    }

    @Test
    void anAvatarUploadIsRefusedOnceTheDailyQuotaIsUsedUp() {
        when(attachmentService.countByUserCreated(eq(USER_ID), any())).thenReturn(50);

        Http400Exception e = assertThrows(Http400Exception.class, () -> controller.avatarUpload(upload(16)));

        assertEquals("error.upload.memberImageDailyLimit", e.getMessage());
        verify(attachmentService, never()).insert(any());
    }

    @Test
    void anAvatarLargerThanTheMemberImageLimitIsRefused() {
        when(attachmentService.countByUserCreated(eq(USER_ID), any())).thenReturn(0);

        Http400Exception e = assertThrows(Http400Exception.class,
                () -> controller.avatarUpload(upload(5 * 1024 * 1024 + 1)));

        assertEquals("error.upload.sizeTooLarge", e.getMessage());
        verify(attachmentService, never()).insert(any());
    }

    @Test
    void aCropIsRefusedOnceTheDailyQuotaIsUsedUp() {
        // 裁剪一次生成四个文件：不查的话，反复裁剪同一张原图就是不限量写文件
        when(attachmentService.countByUserCreated(eq(USER_ID), any())).thenReturn(50);
        CropParams params = new CropParams();
        params.setUrl("/uploads/avatar/7/a.png");
        params.setWidth(100);
        params.setHeight(100);

        Http400Exception e = assertThrows(Http400Exception.class, () -> controller.avatarCrop(params));

        assertEquals("error.upload.memberImageDailyLimit", e.getMessage());
        verify(attachmentService, never()).insert(any());
    }

    @Test
    void noQuotaIsCheckedWhenTheLimitIsSwitchedOff() {
        config.getUpload().setMemberImageDailyLimit(0);

        // 过了配额这一关，停在大小上限上
        Http400Exception e = assertThrows(Http400Exception.class,
                () -> controller.avatarUpload(upload(5 * 1024 * 1024 + 1)));

        assertEquals("error.upload.sizeTooLarge", e.getMessage());
        verify(attachmentService, never()).countByUserCreated(any(), any());
    }
}
