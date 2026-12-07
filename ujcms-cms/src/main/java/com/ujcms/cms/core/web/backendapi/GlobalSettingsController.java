package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.aop.annotations.OperationLog;
import com.ujcms.cms.core.aop.enums.OperationType;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.Model;
import com.ujcms.cms.core.domain.ShortMessage;
import com.ujcms.cms.core.security.HtmlSanitizeService;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.ModelService;
import com.ujcms.cms.core.service.ShortMessageService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.support.Commercial;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.support.UrlConstants;
import com.ujcms.cms.core.web.support.FrontendRouteWords;
import com.ujcms.cms.core.web.support.RecentLogin;
import com.ujcms.common.captcha.CaptchaProvider;
import com.ujcms.common.captcha.CaptchaTokenService;
import com.ujcms.common.file.FilesEx;
import com.ujcms.common.security.Secures;
import com.ujcms.common.sms.SmsError;
import com.ujcms.common.web.Entities;
import com.ujcms.common.web.PathResolver;
import com.ujcms.common.web.Responses.Body;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Servlets;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.LogicException;
import com.ujcms.common.web.Uploads;

import io.swagger.v3.oas.annotations.media.Schema;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 全局设置 Controller
 *
 * @author PONY
 */
@RestController("backendGlobalSettingsController")
@RequestMapping(UrlConstants.BACKEND_API + "/core/config")
public class GlobalSettingsController {
    private final HtmlSanitizeService sanitizeService;
    private final ModelService modelService;
    private final ShortMessageService shortMessageService;
    private final ConfigService service;
    private final CaptchaTokenService captchaTokenService;
    /**
     * FTP 服务器、对象存储所需版本：标准版
     */
    private static final int STORAGE_REMOTE_TIER = 2;

    private final Props props;
    private final SiteService siteService;

    public GlobalSettingsController(HtmlSanitizeService sanitizeService, ModelService modelService,
                                    ShortMessageService shortMessageService, ConfigService service,
                                    CaptchaTokenService captchaTokenService, Props props, SiteService siteService) {
        this.sanitizeService = sanitizeService;
        this.modelService = modelService;
        this.shortMessageService = shortMessageService;
        this.service = service;
        this.captchaTokenService = captchaTokenService;
        this.props = props;
        this.siteService = siteService;
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('backend','*')")
    public Config show() {
        return service.getUnique();
    }

    @GetMapping("model")
    @PreAuthorize("hasAnyAuthority('config:show','*')")
    public Model configModel() {
        return modelService.selectConfigModel();
    }

    @PutMapping("base")
    @PreAuthorize("hasAnyAuthority('config:base:update','*')")
    @OperationLog(module = "config", operation = "updateBase", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateBase(@RequestBody @Valid Config bean) {
        Config config = service.getUnique();
        // 自定义栏目 / 文章 / 专题访问地址的首段成了路由保留字，不能与已有站点的子目录同名（否则该站点的页面被转发走）
        validateUrlPrefixNotSubDir(bean.getChannelUrl());
        validateUrlPrefixNotSubDir(bean.getArticleUrl());
        validateUrlPrefixNotSubDir(bean.getTopicUrl());
        // 关闭多域名后子目录在全部站点中须唯一：先改开共用的子目录
        if (Boolean.TRUE.equals(config.getMultiDomain()) && !Boolean.TRUE.equals(bean.getMultiDomain())) {
            List<String> shared = siteService.listSharedSubDirs();
            if (!shared.isEmpty()) {
                throw new Http400Exception("error.multiDomainSubDirShared", String.join(", ", shared));
            }
        }
        // Entities.copy 连 null 一并拷贝：各设置块的原始列都要排除。其中凭据类（短信、邮件、存储点、AI、第三方登录）的原始列
        // 与类型化对象均不随 Config 序列化，请求体里必然为空——漏排除即“保存基础设置清空该项设置”
        Entities.copy(bean, config, "id", "uploadSettings", "securitySettings", "registerSettings", "smsSettings",
                "emailSettings", "uploadStorageSettings", "htmlStorageSettings", "templateStorageSettings",
                "packageStorageSettings", "aiSettings", "oauthSettings", "marketplaceSettings", "customsSettings",
                "captchaSettings");
        service.updateBase(config);
        return Responses.ok();
    }

    @PutMapping("upload")
    @PreAuthorize("hasAnyAuthority('config:upload:update','*')")
    @OperationLog(module = "config", operation = "updateUpload", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateUpload(@RequestBody @Valid Config.Upload bean) {
        Config config = service.getUnique();
        // 允许的类型里不能有上传黑名单中的后缀（exe、jsp、html……）：控制台的表单会拦，直接调接口时这里兜底
        for (String types : List.of(bean.getImageTypes(), bean.getVideoTypes(), bean.getAudioTypes(),
                bean.getLibraryTypes(), bean.getDocTypes(), bean.getFileTypes())) {
            for (String type : types.split(",")) {
                Uploads.validateNotBlacklisted(config.getUploadsExtensionBlacklist(), type.trim());
            }
        }
        config.setUpload(bean);
        service.update(config);
        return Responses.ok();
    }

    @PutMapping("register")
    @PreAuthorize("hasAnyAuthority('config:register:update','*')")
    @OperationLog(module = "config", operation = "updateRegister", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateRegister(@RequestBody @Valid Config.Register bean) {
        Config config = service.getUnique();
        // 用户名正则在注册时用于校验，写错会让注册一律 500：保存前先编译
        try {
            Pattern.compile(bean.getUsernameRegex());
        } catch (PatternSyntaxException e) {
            throw new Http400Exception("error.usernameRegexInvalid", e.getDescription());
        }
        config.setRegister(bean);
        service.update(config);
        return Responses.ok();
    }

    @GetMapping("captcha")
    @PreAuthorize("hasAnyAuthority('config:captcha:show','*')")
    public CaptchaResult showCaptcha() {
        Config.Captcha captcha = service.getUnique().getCaptcha();
        // 可选类型：已注册且可见（工作量证明是互动场景的静默附加项，不是“验证码类型”）
        List<String> types = captchaTokenService.types().stream().filter(type -> {
            CaptchaProvider provider = captchaTokenService.provider(type);
            return provider != null && provider.visible();
        }).toList();
        return new CaptchaResult(captcha.masked(), captcha.storedSecrets(), types);
    }

    @PutMapping("captcha")
    @OperationLog(module = "config", operation = "updateCaptcha", type = OperationType.UPDATE, body = false)
    @PreAuthorize("hasAnyAuthority('config:captcha:update','*')")
    public ResponseEntity<Body> updateCaptcha(@RequestBody @Valid Config.Captcha bean) {
        Config config = service.getUnique();
        // 类型须为本发行版已注册的可见类型：社区版选不到厂商；pow 只能作为静默附加项
        CaptchaProvider provider = captchaTokenService.provider(bean.getType());
        if (provider == null || !provider.visible()) {
            throw new Http400Exception("Captcha type not available: " + bean.getType());
        }
        // 写时合并：表单留空的密钥沿用库中原值（配合 showCaptcha 的“只写不回显”脱敏）
        config.getCaptcha().fillStoredSecrets(bean);
        // 选中的厂商须凭据齐全，否则出题即失败、所有互动表单都提交不了
        if (bean.isVendor() && !bean.isVendorUsable(bean.getType())) {
            throw new Http400Exception("Captcha provider '" + bean.getType() + "' is selected but its credentials are incomplete");
        }
        config.setCaptcha(bean);
        service.update(config);
        return Responses.ok();
    }

    /**
     * 验证码设置表单数据：脱敏后的设置（可原样回传保存）、各厂商是否已存密钥、本发行版可选的类型。
     *
     * @param captcha       设置（密钥置空）
     * @param storedSecrets 厂商代码 → 是否已存密钥
     * @param types         可选类型代码（已注册且可见）
     */
    @Schema(name = "GlobalSettingsController.CaptchaResult", description = "验证码设置表单数据")
    public record CaptchaResult(Config.Captcha captcha, Map<String, Boolean> storedSecrets, List<String> types) {
    }

    @GetMapping("sms")
    @PreAuthorize("hasAnyAuthority('config:sms:show','*')")
    public Config.Sms showSms() {
        Config config = service.getUnique();
        return maskSms(config.getSms());
    }

    @PutMapping("sms")
    @RecentLogin
    @OperationLog(module = "config", operation = "updateSms", type = OperationType.UPDATE, body = false)
    @PreAuthorize("hasAnyAuthority('config:sms:update','*')")
    public ResponseEntity<Body> updateSms(@RequestBody @Valid Config.Sms bean) {
        Config config = service.getUnique();
        // 短信双因子认证依赖短信：开启期间关闭短信服务，后台用户都将无法登录。方式是动态口令时不依赖短信
        Config.Security security = config.getSecurity();
        if (bean.getProvider() == Config.Sms.PROVIDER_NONE && security.isTwoFactor() && !security.isTwoFactorTotp()) {
            throw new LogicException("error.twoFactorRequiresSms");
        }
        // 写时合并：表单留空的密钥沿用库中原值（配合 showSms 的“只写不回显”脱敏）
        mergeSmsSecrets(bean, config.getSms());
        // 第一次配置时没有已存的密钥可沿用：密钥空着保存，每次发短信都会被服务商拒绝
        if ((bean.getProvider() == Config.Sms.PROVIDER_ALIYUN && StringUtils.isBlank(bean.getAccessKeySecret()))
                || (bean.getProvider() == Config.Sms.PROVIDER_TENCENTCLOUD && StringUtils.isBlank(bean.getSecretKey()))) {
            throw new Http400Exception("error.smsSecretRequired");
        }
        config.setSms(bean);
        service.update(config);
        return Responses.ok();
    }

    @PostMapping("sms/send")
    @PreAuthorize("hasAnyAuthority('config:sms:update','*')")
    @OperationLog(module = "config", operation = "sendSms", type = OperationType.CREATE, body = false)
    public ResponseEntity<Body> sendSms(@RequestBody @Valid Config.Sms bean, HttpServletRequest request) {
        // 表单未重新录入密钥时，测试发送沿用库中原值
        mergeSmsSecrets(bean, service.getUnique().getSms());
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        String testMobile = bean.getTestMobile();
        if (StringUtils.isBlank(testMobile)) {
            return Responses.badRequest("testMobile cannot be empty");
        }
        String code = Secures.randomNumeric(bean.getCodeLength());
        SmsError error = shortMessageService.sendMobileMessage(testMobile, code, bean);
        if (error != null) {
            // 后台测试发送：向管理员输出错误来源（短信平台）及其原始错误信息，便于排查配置问题
            String provider = Servlets.getMessage(request, "smsProvider." + error.provider());
            return Responses.failure(request, "error.smsPlatformError", provider, error.detail());
        }
        shortMessageService.insertMobileMessage(testMobile, code, ip, ShortMessage.USAGE_TEST);
        return Responses.ok();
    }

    @GetMapping("ai")
    @PreAuthorize("hasAnyAuthority('config:ai:show','*')")
    public Config.Ai showAi() {
        Config config = service.getUnique();
        return maskAi(config.getAi());
    }

    @PutMapping("ai")
    @OperationLog(module = "config", operation = "updateAi", type = OperationType.UPDATE, body = false)
    @PreAuthorize("hasAnyAuthority('config:ai:update','*')")
    public ResponseEntity<Body> updateAi(@RequestBody @Valid Config.Ai bean) {
        Config config = service.getUnique();
        Set<String> codes = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (Config.Ai.Provider provider : bean.getProviders()) {
            if (!codes.add(provider.getCode())) {
                throw new Http400Exception("Duplicate provider code: " + provider.getCode());
            }
            if (!names.add(provider.getName())) {
                throw new Http400Exception("Duplicate provider name: " + provider.getName());
            }
            provider.normalizeBaseUrl();
            // 附加参数必须是 JSON 对象，保存时即拒绝，避免每次调用才失败
            try {
                provider.extraParamsObject();
            } catch (IllegalArgumentException e) {
                throw new Http400Exception("Provider '" + provider.getName() + "': " + e.getMessage());
            }
            // 写时合并：表单留空的密钥沿用库中同代码、同接口地址服务商的原值（配合 showAi 的“只写不回显”脱敏）；
            // 地址已变更则不沿用、以空密钥保存，否则改地址即可让之后的每次调用把已存密钥发往新主机
            config.getAi().fillStoredApiKey(provider);
        }
        // getMt 对显式 null 兜底返回新实例：先回填字段再合并密钥，避免存入 null 丢失已存凭证
        Config.Ai.Mt mtBean = bean.getMt();
        mtBean.fillStoredSecrets(config.getAi().getMt());
        bean.setMt(mtBean);
        validateProviderCode(codes, bean.getDefaultProvider(), "defaultProvider");
        validateProviderCode(codes, bean.getWritingProvider(), "writingProvider");
        validateProviderCode(codes, bean.getModerationProvider(), "moderationProvider");
        // 翻译服务商额外接受机器翻译引擎保留代码（mt:*）
        Set<String> translationCodes = new HashSet<>(codes);
        translationCodes.addAll(Set.of(Config.Ai.MT_BAIDU, Config.Ai.MT_YOUDAO, Config.Ai.MT_DEEPL));
        validateProviderCode(translationCodes, bean.getTranslationProvider(), "translationProvider");
        config.setAi(bean);
        service.update(config);
        return Responses.ok();
    }

    private static void validateProviderCode(Set<String> codes, @Nullable String code, String name) {
        if (StringUtils.isNotBlank(code) && !codes.contains(code)) {
            throw new Http400Exception("Provider code of '" + name + "' not found: " + code);
        }
    }

    @GetMapping("email")
    @PreAuthorize("hasAnyAuthority('config:email:show','*')")
    public Config.Email showEmail() {
        Config config = service.getUnique();
        return maskEmail(config.getEmail());
    }

    @PutMapping("email")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('config:email:update','*')")
    @OperationLog(module = "config", operation = "updateEmail", type = OperationType.UPDATE, body = false)
    public ResponseEntity<Body> updateEmail(@RequestBody @Valid Config.Email bean) {
        Config config = service.getUnique();
        // 写时合并：表单留空的邮箱密码沿用库中原值（配合 showEmail 的“只写不回显”脱敏）；服务器地址已变更则不沿用、以空密码保存
        bean.fillStoredSecrets(config.getEmail());
        config.setEmail(bean);
        service.update(config);
        return Responses.ok();
    }

    @PostMapping("email/send")
    @PreAuthorize("hasAnyAuthority('config:email:update','*')")
    @OperationLog(module = "config", operation = "sendEmail", type = OperationType.CREATE, body = false)
    public ResponseEntity<Body> sendEmail(@RequestBody @Valid Config.Email bean, HttpServletRequest request) {
        // 表单未重新录入密码时，测试发送沿用库中原值；服务器地址改过则不沿用、不发信，直接提示重新填写
        if (bean.fillStoredSecrets(service.getUnique().getEmail())) {
            return Responses.failure(request, "error.emailPasswordRebind");
        }
        String code = Secures.randomNumeric(6);
        shortMessageService.sendEmailMessage(bean.getTestTo(), code, bean);
        return Responses.ok();
    }

    @GetMapping("upload-storage")
    @PreAuthorize("hasAnyAuthority('config:uploadStorage:show','*')")
    public Config.Storage showUploadStorage() {
        Config config = service.getUnique();
        return maskStorage(config.getUploadStorage());
    }

    @PutMapping("upload-storage")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('config:uploadStorage:update','*')")
    @OperationLog(module = "config", operation = "updateUploadStorage", type = OperationType.UPDATE, body = false)
    public ResponseEntity<Body> updateUploadStorage(@RequestBody @Valid Config.Storage bean) {
        Config config = service.getUnique();
        bean.fillStoredSecrets(config.getUploadStorage());
        config.setUploadStorage(bean);
        validateStorageType(bean.getType());
        validateStoragePath(bean.getPath(), false);
        service.update(config);
        return Responses.ok();
    }

    @GetMapping("html-storage")
    @PreAuthorize("hasAnyAuthority('config:htmlStorage:show','*')")
    public Config.Storage showHtmlStorage() {
        Config config = service.getUnique();
        Config.Storage masked = maskStorage(config.getHtmlStorage());
        // 此表单以空串表示程序目录和本站访问路径。Entities.copy 将空串转为 null，原样回存会违反 @NotNull。
        masked.setPath(Objects.toString(masked.getPath(), ""));
        masked.setUrl(Objects.toString(masked.getUrl(), ""));
        return masked;
    }

    @PutMapping("html-storage")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('config:htmlStorage:update','*')")
    @OperationLog(module = "config", operation = "updateHtmlStorage", type = OperationType.UPDATE, body = false)
    public ResponseEntity<Body> updateHtmlStorage(@RequestBody @Valid Config.Storage bean) {
        Config config = service.getUnique();
        bean.fillStoredSecrets(config.getHtmlStorage());
        config.setHtmlStorage(bean);
        validateStorageType(bean.getType());
        validateStoragePath(bean.getPath(), true);
        service.update(config);
        return Responses.ok();
    }

    @GetMapping("template-storage")
    @PreAuthorize("hasAnyAuthority('config:templateStorage:show','*')")
    public Config.Storage showTemplateStorage() {
        Config config = service.getUnique();
        return maskStorage(config.getTemplateStorage());
    }

    @PutMapping("template-storage")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('config:templateStorage:update','*')")
    @OperationLog(module = "config", operation = "updateTemplateStorage", type = OperationType.UPDATE, body = false)
    public ResponseEntity<Body> updateTemplateStorage(@RequestBody @Valid Config.Storage bean) {
        Config config = service.getUnique();
        bean.fillStoredSecrets(config.getTemplateStorage());
        config.setTemplateStorage(bean);
        validateStorageType(bean.getType());
        validateStoragePath(bean.getPath(), false);
        service.update(config);
        return Responses.ok();
    }

    @GetMapping("package-storage")
    @PreAuthorize("hasAnyAuthority('config:packageStorage:show','*')")
    public Config.Storage showPackageStorage() {
        Config config = service.getUnique();
        return maskStorage(config.getPackageStorage());
    }

    @PutMapping("package-storage")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('config:packageStorage:update','*')")
    @OperationLog(module = "config", operation = "updatePackageStorage", type = OperationType.UPDATE, body = false)
    public ResponseEntity<Body> updatePackageStorage(@RequestBody @Valid Config.Storage bean) {
        Config config = service.getUnique();
        bean.fillStoredSecrets(config.getPackageStorage());
        config.setPackageStorage(bean);
        validateStorageType(bean.getType());
        validateStoragePath(bean.getPath(), false);
        service.update(config);
        return Responses.ok();
    }

    // region 凭据“只写不回显”脱敏与写时合并
    // 读取时密钥置空（不回传浏览器），保存/测试发送时若表单留空则沿用库中原值。
    // 目的地可由表单填写的凭据（AI 接口地址、邮件服务器、存储 endpoint/FTP 主机）只沿用到原目的地，
    // 规则在各配置类的 fillStored* 中；短信、验证码、第三方登录、机器翻译的服务端地址固定，不受此限。
    // 标识类字段（accessKeyId/secretId/sdkAppId）非密钥，保留可见，便于管理员确认配置。

    private Config.Sms maskSms(Config.Sms src) {
        Config.Sms masked = new Config.Sms();
        Entities.copy(src, masked);
        masked.setAccessKeySecret("");
        masked.setSecretKey("");
        return masked;
    }

    private void mergeSmsSecrets(Config.Sms bean, Config.Sms current) {
        if (StringUtils.isBlank(bean.getAccessKeySecret())) {
            bean.setAccessKeySecret(current.getAccessKeySecret());
        }
        if (StringUtils.isBlank(bean.getSecretKey())) {
            bean.setSecretKey(current.getSecretKey());
        }
    }

    private Config.Email maskEmail(Config.Email src) {
        Config.Email masked = new Config.Email();
        Entities.copy(src, masked);
        masked.setPassword("");
        return masked;
    }

    private Config.Storage maskStorage(Config.Storage src) {
        Config.Storage masked = new Config.Storage();
        Entities.copy(src, masked);
        masked.setAccessKey("");
        masked.setSecretKey("");
        masked.setPassword("");
        return masked;
    }

    private Config.Ai maskAi(Config.Ai src) {
        Config.Ai masked = new Config.Ai();
        Entities.copy(src, masked);
        // Entities.copy 只拷贝简单值类型，服务商列表须逐个复制后置空密钥，避免就地修改污染源对象
        masked.setProviders(src.getProviders().stream().map(provider -> {
            Config.Ai.Provider copy = new Config.Ai.Provider();
            Entities.copy(provider, copy);
            copy.setApiKey("");
            return copy;
        }).toList());
        // 机器翻译引擎凭证同样只写不回显（ID类字段回显，便于确认所配账号）
        Config.Ai.Mt mtCopy = new Config.Ai.Mt();
        Entities.copy(src.getMt(), mtCopy);
        mtCopy.setBaiduSecret("");
        mtCopy.setYoudaoSecret("");
        mtCopy.setDeeplAuthKey("");
        masked.setMt(mtCopy);
        return masked;
    }
    // endregion

    /**
     * FTP 服务器、对象存储需要标准版（控制台只在标准版起列出这两种类型，服务端同样拒绝）
     */
    private static void validateStorageType(int type) {
        if (type != Config.Storage.TYPE_LOCAL && Commercial.getTier() < STORAGE_REMOTE_TIER) {
            throw new Http400Exception("error.storageTypeLocked");
        }
    }

    private void validateUrlPrefixNotSubDir(@Nullable String url) {
        String word = url != null ? FrontendRouteWords.firstLiteralSegment(url) : null;
        if (word != null && siteService.existsSubDir(word)) {
            throw new Http400Exception("error.urlPrefixIsSubDir", word);
        }
    }

    /**
     * 存储路径校验。静态页存储点的路径默认留空（即程序目录），留空可以保存；其它存储点必须填写
     */
    private void validateStoragePath(@Nullable String path, boolean blankAllowed) {
        if (StringUtils.isBlank(path)) {
            if (!blankAllowed) {
                throw new Http400Exception("Storage path not allowed: " + path);
            }
            return;
        }
        if (!storagePathAllowed(path)) {
            throw new Http400Exception("Storage path not allowed: " + path);
        }
    }

    @GetMapping("storage-path-allowed")
    @PreAuthorize("hasAnyAuthority('config:uploadStorage:update','config:htmlStorage:update','config:templateStorage:update','config:packageStorage:update','*')")
    public boolean storagePathAllowed(@Nullable String path) {
        // 只判断 file: 白名单；留空是否允许由各存储点自己决定（静态页存储点可以留空）
        if (StringUtils.isBlank(path)) {
            return true;
        }
        path = path.trim();
        if (!path.startsWith(PathResolver.FILE_PREFIX)) {
            return true;
        }
        for (String prefix : props.getStorageFilePrefixList()) {
            if (path.equals(prefix) || path.startsWith(prefix + FilesEx.SLASH)) {
                return true;
            }
        }
        return false;
    }

    @PutMapping("customs")
    @PreAuthorize("hasAnyAuthority('config:customs:update','*')")
    @OperationLog(module = "config", operation = "updateCustoms", type = OperationType.UPDATE)
    public ResponseEntity<Body> updateCustoms(@RequestBody Map<String, Object> customs) {
        Config config = service.getUnique();
        config.setCustoms(customs);
        Model model = config.getModel();
        config.disassembleCustoms(model,sanitizeService);
        service.update(config);
        return Responses.ok();
    }
}