package com.ujcms.cms.core.component;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.support.Constants;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Frontends;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

/**
 * 主题资源的版本戳：主题 {@code assets} 目录里最新的修改时间。模板里静态资源地址的 {@code ?v=${v}} 带上它
 * （{@link Frontends}），主题更新、在“模板”里改了 CSS / JS 之后地址随之改变，CDN、Nginx 给 {@code /themes/} 设的缓存
 * 不会继续发旧文件。目录 10 秒内只扫一次；模板存储点不在本机（FTP、对象存储）时没有版本戳，只用程序版本号
 *
 * @author PONY
 */
@Component
public class ThemeAssetStamps {
    private static final long TTL_MILLIS = 10_000;

    private final ResourceLoader resourceLoader;
    private final LongSupplier clock;
    private final Map<String, Stamp> cache = new ConcurrentHashMap<>();

    private record Stamp(String value, long computedAt) {
    }

    @Autowired
    public ThemeAssetStamps(ResourceLoader resourceLoader) {
        this(resourceLoader, System::currentTimeMillis);
    }

    ThemeAssetStamps(ResourceLoader resourceLoader, LongSupplier clock) {
        this.resourceLoader = resourceLoader;
        this.clock = clock;
    }

    @PostConstruct
    void register() {
        Frontends.setAssetStampResolver(this::stamp);
    }

    /**
     * 站点当前主题（手机端访问时为手机端主题）的资源版本戳；取不到时为空串
     */
    public String stamp(Site site) {
        Config.Storage storage = site.getConfig().getTemplateStorage();
        if (storage.getType() != Config.Storage.TYPE_LOCAL) {
            return "";
        }
        String themeKey = Contexts.isMobile() ? site.getMobileThemeKey() : site.getThemeKey();
        String location = storage.getPath() + "/" + themeKey + "/" + Constants.TEMPLATE_ASSETS;
        long now = clock.getAsLong();
        Stamp cached = cache.get(location);
        if (cached != null && now - cached.computedAt() < TTL_MILLIS) {
            return cached.value();
        }
        Stamp fresh = new Stamp(compute(location), now);
        cache.put(location, fresh);
        return fresh.value();
    }

    private String compute(String location) {
        try {
            Resource resource = resourceLoader.getResource(location);
            File dir = resource.getFile();
            if (!dir.isDirectory()) {
                return "";
            }
            long newest;
            try (Stream<Path> files = Files.walk(dir.toPath())) {
                newest = files.filter(Files::isRegularFile).mapToLong(ThemeAssetStamps::lastModified).max()
                        .orElse(0L);
            }
            return newest > 0 ? Long.toString(newest / 1000, 36) : "";
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    private static long lastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException e) {
            return 0L;
        }
    }
}
