package com.ujcms.cms.core.service;

import com.ujcms.cms.core.component.ThemeInstallException;
import com.ujcms.cms.core.component.ThemeMetadata;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 更新版本只接受同一主题的主题包：按清单的 themeName 比较，两边都声明了才比较
 */
class ThemeInstallServiceSameThemeTest {
    private static ThemeMetadata meta(String themeName) {
        ThemeMetadata metadata = new ThemeMetadata();
        metadata.setThemeName(themeName);
        return metadata;
    }

    @Test
    void anotherThemesPackageIsRefused() {
        ThemeInstallException e = assertThrows(ThemeInstallException.class,
                () -> ThemeInstallService.requireSameTheme(meta("acme"), meta("journal"), "acme-copy"));
        assertEquals("theme.install.error.themeMismatch", e.getMessage());
    }

    @Test
    void sameThemeUnderAnotherDirectoryNameIsAccepted() {
        assertDoesNotThrow(() -> ThemeInstallService.requireSameTheme(meta("acme"), meta("acme"), "acme-copy"));
    }

    @Test
    void undeclaredThemeNameIsNotCompared() {
        assertDoesNotThrow(() -> ThemeInstallService.requireSameTheme(null, meta("journal"), "acme"));
        assertDoesNotThrow(() -> ThemeInstallService.requireSameTheme(meta("acme"), new ThemeMetadata(), "acme"));
    }
}
