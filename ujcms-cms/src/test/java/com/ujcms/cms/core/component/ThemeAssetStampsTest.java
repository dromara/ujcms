package com.ujcms.cms.core.component;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.Site;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.FileSystemResourceLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 主题资源的版本戳随 assets 里最新的修改时间变（D603）；10 秒内不重扫；存储点不在本机时没有版本戳
 */
class ThemeAssetStampsTest {

    private static Site site(Path root, int storageType) {
        Site site = mock(Site.class);
        Config config = mock(Config.class);
        when(config.getTemplateStorage()).thenReturn(new Config.Storage(storageType,
                "file:" + root.toAbsolutePath(), "/themes"));
        when(site.getConfig()).thenReturn(config);
        when(site.getThemeKey()).thenReturn("1/default");
        return site;
    }

    @Test
    void theStampFollowsTheNewestAssetAndIsCachedBriefly(@TempDir Path root) throws IOException {
        Path css = root.resolve("1/default/assets/css/style.css");
        Files.createDirectories(css.getParent());
        Files.writeString(css, "a{}");
        Files.setLastModifiedTime(css, FileTime.fromMillis(1_700_000_000_000L));
        long[] now = {0};
        ThemeAssetStamps stamps = new ThemeAssetStamps(new FileSystemResourceLoader(), () -> now[0]);
        Site site = site(root, Config.Storage.TYPE_LOCAL);

        String first = stamps.stamp(site);
        assertEquals(Long.toString(1_700_000_000L, 36), first);

        Files.setLastModifiedTime(css, FileTime.fromMillis(1_700_000_100_000L));
        assertEquals(first, stamps.stamp(site), "cached for 10 seconds");
        now[0] = 10_001;
        assertNotEquals(first, stamps.stamp(site));
    }

    @Test
    void aRemoteStorageHasNoStamp(@TempDir Path root) {
        ThemeAssetStamps stamps = new ThemeAssetStamps(new FileSystemResourceLoader(), () -> 0);
        assertEquals("", stamps.stamp(site(root, 1)));
    }
}
