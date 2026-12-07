package com.ujcms.cms.core.web.support;

import com.ujcms.cms.core.support.Commercial;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.method.HandlerMethod;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 留在 core、却只属于某个商业版本的后台接口清单：社区版（级别 0）下，{@link BackendInterceptor#isTierLocked}
 * 对它们一律 403，全部功能权限 {@code *} 也不例外。清单要与 {@code features.yaml} 各功能的 {@code corePinned} 相符——
 * 往 core 里加只对商业权限码开放的接口（或把已有接口改成这样）时，这里会失败，确认是有意为之后再更新清单。
 */
class CoreTierLockedHandlerTest {
    private static final Set<String> EXPECTED = Set.of(
            // 基础版
            "GeneratorController#fulltextSiteReindex",
            // 标准版
            "ArticleI18nController#createTranslation",
            "GlobalSettingsController#showAi",
            "GlobalSettingsController#updateAi",
            "SiteSettingsController#aiReadiness",
            "SiteSettingsController#updateAi",
            "SiteSettingsController#updateEditor",
            // 高级版
            "OrgController#updatePermission",
            // 旗舰版
            "SiteSettingsController#updateAccessibility",
            "SiteSettingsController#updateCensus",
            "SiteSettingsController#updateDisclosure",
            "SiteSettingsController#updateInterview",
            "SiteSettingsController#updateMailbox");

    @Test
    void theHandlersLockedOnTheCommunityEditionAreTheRegisteredOnes() throws ReflectiveOperationException {
        Field field = Commercial.class.getDeclaredField("tier");
        field.setAccessible(true);
        int saved = Commercial.getTier();
        Set<String> locked = new TreeSet<>();
        try {
            field.setInt(null, 0);
            ClassPathScanningCandidateComponentProvider scanner =
                    new ClassPathScanningCandidateComponentProvider(false);
            scanner.addIncludeFilter(new AnnotationTypeFilter(Controller.class));
            for (BeanDefinition definition : scanner.findCandidateComponents("com.ujcms.cms.core")) {
                Class<?> type = Class.forName(definition.getBeanClassName());
                if (type.getEnclosingClass() != null) {
                    continue;
                }
                Map<Method, RequestMapping> handlers = MethodIntrospector.selectMethods(type,
                        (MethodIntrospector.MetadataLookup<RequestMapping>) method ->
                                AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class));
                Object bean = org.mockito.Mockito.mock(type);
                for (Method method : handlers.keySet()) {
                    if (BackendInterceptor.isTierLocked(new HandlerMethod(bean, method))) {
                        locked.add(type.getSimpleName() + "#" + method.getName());
                    }
                }
            }
        } finally {
            field.setInt(null, saved);
        }
        assertEquals(new TreeSet<>(EXPECTED), locked);
    }
}
