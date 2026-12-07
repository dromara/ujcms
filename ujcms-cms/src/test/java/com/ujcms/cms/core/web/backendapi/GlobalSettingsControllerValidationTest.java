package com.ujcms.cms.core.web.backendapi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.security.HtmlSanitizeService;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.ModelService;
import com.ujcms.cms.core.service.ShortMessageService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.captcha.CaptchaTokenService;
import com.ujcms.common.web.exception.Http400Exception;

/**
 * 全局设置保存前的校验：用户名正则（D116）、访问地址前缀与站点子目录（D131）、关闭多域名（D134）、
 * 存储类型的版本（D132）
 */
class GlobalSettingsControllerValidationTest {
    private Config config;
    private Props props;
    private ConfigService service;
    private SiteService siteService;
    private GlobalSettingsController controller;

    @BeforeEach
    void setUp() {
        config = new Config();
        service = mock(ConfigService.class);
        when(service.getUnique()).thenReturn(config);
        siteService = mock(SiteService.class);
        props = new Props();
        controller = new GlobalSettingsController(mock(HtmlSanitizeService.class), mock(ModelService.class),
                mock(ShortMessageService.class), service, mock(CaptchaTokenService.class), props, siteService);
    }

    @Test
    void anInvalidUsernameRegexIsRefusedBeforeTheWrite() {
        Config.Register register = new Config.Register();
        register.setUsernameRegex("[a-z");
        Http400Exception e = assertThrows(Http400Exception.class, () -> controller.updateRegister(register));
        assertEquals("error.usernameRegexInvalid", e.getCode());
        verify(service, never()).update(any());
    }

    @Test
    void aUrlPrefixUsedAsASiteSubDirIsRefused() {
        when(siteService.existsSubDir("en")).thenReturn(true);
        Config bean = new Config();
        bean.setChannelUrl("/en");
        Http400Exception e = assertThrows(Http400Exception.class, () -> controller.updateBase(bean));
        assertEquals("error.urlPrefixIsSubDir", e.getCode());
        verify(service, never()).updateBase(any());
    }

    @Test
    void multiDomainCannotBeTurnedOffWhileSitesShareASubDir() {
        config.setMultiDomain(true);
        when(siteService.listSharedSubDirs()).thenReturn(List.of("en"));
        Config bean = new Config();
        bean.setMultiDomain(false);
        Http400Exception e = assertThrows(Http400Exception.class, () -> controller.updateBase(bean));
        assertEquals("error.multiDomainSubDirShared", e.getCode());
        verify(service, never()).updateBase(any());
    }

    @Test
    void htmlStorageFormCanKeepItsDefaultAccessUrlAndRestoreTheDefaultPath() throws Exception {
        props.setStorageFilePrefix("file:/data/ujcms-test");
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();
        String endpoint = "/api/backend/core/config/html-storage";
        String response = mvc.perform(get(endpoint)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        ObjectNode form = (ObjectNode) new ObjectMapper().readTree(response);
        String external = "file:/data/ujcms-test/html";
        form.put("path", external);
        mvc.perform(put(endpoint).contentType(MediaType.APPLICATION_JSON).content(form.toString()))
                .andExpect(status().isOk());
        assertEquals(external, config.getHtmlStorage().getPath());
        assertEquals("", config.getHtmlStorage().getUrl());

        form.put("path", "");
        mvc.perform(put(endpoint).contentType(MediaType.APPLICATION_JSON).content(form.toString()))
                .andExpect(status().isOk());
        assertEquals("", config.getHtmlStorage().getPath());
    }

    @Test
    void htmlStorageRequiresRegistrationBeforeSavingAnExternalPath() {
        Config.Storage form = controller.showHtmlStorage();
        form.setPath("file:/data/ujcms-test/html");
        assertThrows(Http400Exception.class, () -> controller.updateHtmlStorage(form));
        verify(service, never()).update(any());
    }

    @Test
    void remoteStorageNeedsTheStandardEdition() {
        // ujcms-cms 的测试类路径上没有商业版配置：版本为社区版
        Config.Storage storage = new Config.Storage(Config.Storage.TYPE_FTP, "/uploads", "/uploads");
        Http400Exception e = assertThrows(Http400Exception.class, () -> controller.updateUploadStorage(storage));
        assertEquals("error.storageTypeLocked", e.getCode());
        verify(service, never()).update(any());
    }
}
