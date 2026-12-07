package com.ujcms.cms.core.service;

import com.ujcms.cms.core.composition.CompositionCacheSync;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.generated.GeneratedConfig;
import com.ujcms.cms.core.mapper.ConfigMapper;
import com.ujcms.cms.core.support.Props;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.stream.Stream;

/**
 * 全局配置 Service
 *
 * @author PONY
 */
@Service
public class ConfigService {
    private final AttachmentService attachmentService;
    private final ConfigMapper mapper;
    private final Props props;
    private final CompositionCacheSync compositionCacheSync;

    public ConfigService(AttachmentService attachmentService, ConfigMapper mapper, Props props,
                         CompositionCacheSync compositionCacheSync) {
        this.attachmentService = attachmentService;
        this.mapper = mapper;
        this.props = props;
        this.compositionCacheSync = compositionCacheSync;
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(Config bean) {
        mapper.update(bean);
        attachmentService.updateRefer(GeneratedConfig.TABLE_NAME, bean.getId(), bean.getAttachmentUrls());
    }

    /** 基础设置控制站内链接的前缀和域名，面板中已解析的地址随本次保存一同失效。 */
    @Transactional(rollbackFor = Exception.class)
    public void updateBase(Config bean) {
        update(bean);
        compositionCacheSync.invalidateAll("config-base");
    }

    @Transactional(rollbackFor = Exception.class)
    public void updatePort(@Nullable Integer port) {
        mapper.updatePort(port);
    }

    /**
     * 不经二级缓存读取应用市场连接设置（令牌刷新前的重读用）
     */
    @Nullable
    public String selectMarketplaceSettingsUncached() {
        Config config = mapper.selectMarketplaceSettings();
        return config != null ? config.getMarketplaceSettings() : null;
    }

    /**
     * 更新应用市场连接设置（remote-marketplace C2 / D-C1-1：单列写入，SM4 加密落库；
     * refresh token 单次有效，新令牌对须先落库再作废旧令牌）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateMarketplaceSettings(@Nullable String marketplaceSettings) {
        mapper.updateMarketplaceSettings(marketplaceSettings);
    }

    /**
     * 更换 {@code ujcms.data-secret-key} 之后，用当前密钥重写全局设置里登记加密的各列。读取时当前密钥解不开的，
     * 由 {@code ujcms.data-secret-key-previous} 里的旧密钥解开；只写这些列，其它设置不动。重复执行只是再写一遍。
     *
     * @return 重写的列数（有内容的加密列）
     */
    @Transactional(rollbackFor = Exception.class)
    public int reencryptSecrets() {
        Config config = mapper.selectEncryptedSettingsForUpdate();
        if (config == null) {
            return 0;
        }
        mapper.updateEncryptedSettings(config);
        return (int) Stream.of(config.getSmsSettings(), config.getEmailSettings(), config.getUploadStorageSettings(),
                config.getHtmlStorageSettings(), config.getTemplateStorageSettings(),
                config.getPackageStorageSettings(), config.getAiSettings(), config.getOauthSettings(),
                config.getCaptchaSettings(), config.getMarketplaceSettings()).filter(StringUtils::isNotEmpty).count();
    }

    public Config getUnique() {
        Config config = mapper.findUnique();
        if (config == null) {
            throw new IllegalStateException("Config data not exist!");
        }
        config.setFilesExtensionBlacklist(props.getFilesExtensionBlacklist());
        config.setUploadsExtensionBlacklist(props.getUploadsExtensionBlacklist());
        return config;
    }
}