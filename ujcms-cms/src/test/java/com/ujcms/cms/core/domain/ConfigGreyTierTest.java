package com.ujcms.cms.core.domain;

import com.ujcms.cms.core.support.Commercial;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 一键置灰只在包含它的版本里生效（标准版起）。置灰设置只能在标准版及以上修改：换到基础版或社区版后，
 * 已开启的置灰曾经照旧在设定的日期把前台变灰，而控制台里没有任何地方能关掉它。设置留在库里，换回后照旧生效
 */
class ConfigGreyTierTest {
    private int savedTier;

    @BeforeEach
    void saveTier() {
        savedTier = Commercial.getTier();
    }

    @AfterEach
    void restoreTier() throws ReflectiveOperationException {
        setTier(savedTier);
    }

    private static void setTier(int tier) throws ReflectiveOperationException {
        Field field = Commercial.class.getDeclaredField("tier");
        field.setAccessible(true);
        field.setInt(null, tier);
    }

    private static Config greyToday() {
        Config.Grey grey = new Config.Grey();
        grey.setEnabled(true);
        grey.setGreyDates("01-01," + LocalDate.now().format(DateTimeFormatter.ofPattern("MM-dd")));
        Config config = new Config();
        config.setGrey(grey);
        return config;
    }

    @Test
    void anEnabledGreyDayOnlyGreysTheSiteFromTheStandardEditionUp() throws ReflectiveOperationException {
        Config config = greyToday();
        for (int tier = 0; tier <= 4; tier++) {
            setTier(tier);
            if (tier >= 2) {
                assertTrue(config.isGreyStyle(), "tier " + tier);
            } else {
                assertFalse(config.isGreyStyle(), "tier " + tier);
            }
            // 设置本身不动：换回包含这项功能的版本后照旧生效
            assertTrue(config.getGrey().isEnabled());
        }
    }

    @Test
    void aDisabledScheduleNeverGreysTheSite() throws ReflectiveOperationException {
        setTier(4);
        Config config = greyToday();
        Config.Grey grey = config.getGrey();
        grey.setEnabled(false);
        config.setGrey(grey);
        assertFalse(config.isGreyStyle());
    }
}
