package com.ujcms.cms.core.web.support;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.support.SubDirRouteWords;
import com.ujcms.cms.core.support.UrlConstants;
import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 前台路由保留字。由 {@link SiteRoutingHandlerMapping} 在注册路由时收集每个路由模式的首个字面路径段，
 * 叠加各商业版本前台路由的首段（{@link #EDITION_ROUTE_WORDS}），再叠加运行时可配置的栏目、文章、专题 URL 前缀
 * （{@code Config.channelUrl/articleUrl/topicUrl}）。
 *
 * @author PONY
 */
public class FrontendRouteWords implements SubDirRouteWords {
    /**
     * 各商业版本前台路由的首段，在任何版本里都是保留字。注册的路由只有运行中这个版本的：只靠它们时，标准版的站点可以用
     * {@code mailbox} 作子目录、栏目可以用它作别名，升级到旗舰版后 {@code /mailbox} 路由盖住这个站点的首页。
     * 商业版模块的 {@code CommercialFrontendControllerGuardTest} 核对每个商业版前台路由的首段都在这里、这里的每一个都是商业版路由
     */
    public static final Set<String> EDITION_ROUTE_WORDS = Set.of("disclosure", "form-create", "form-item", "form-list",
            "form-type", "interview", "mailbox", "oauth", "survey", "topic");

    private static final Pattern SEGMENT = Pattern.compile(UrlConstants.SUB_DIR_SEGMENT_REGEX);

    private final Set<String> registered = ConcurrentHashMap.newKeySet();
    private final ConfigService configService;

    public FrontendRouteWords(ConfigService configService) {
        this.configService = configService;
    }

    /**
     * 登记一个路由模式。首段为路径变量或通配符、或含子目录不允许的字符（如 {@code sitemap.xml}）时无冲突可能，忽略
     */
    public void register(String pattern) {
        String word = firstLiteralSegment(pattern);
        if (word != null) {
            registered.add(word);
        }
    }

    /** Registered literal prefixes cannot designate a site subdirectory. */
    boolean isRegistered(String segment) {
        return registered.contains(segment.toLowerCase(Locale.ROOT));
    }

    @Override
    public Set<String> routeWords() {
        Set<String> words = new HashSet<>(registered);
        words.addAll(EDITION_ROUTE_WORDS);
        Config config = configService.getUnique();
        addIfPresent(words, config.getChannelUrl());
        addIfPresent(words, config.getArticleUrl());
        addIfPresent(words, config.getTopicUrl());
        return words;
    }

    private static void addIfPresent(Set<String> words, @Nullable String url) {
        String word = url != null ? firstLiteralSegment(url) : null;
        if (word != null) {
            words.add(word);
        }
    }

    @Nullable
    public static String firstLiteralSegment(String pattern) {
        int start = pattern.startsWith("/") ? 1 : 0;
        int end = pattern.indexOf('/', start);
        String segment = end < 0 ? pattern.substring(start) : pattern.substring(start, end);
        return SEGMENT.matcher(segment).matches() ? segment.toLowerCase(Locale.ROOT) : null;
    }
}
