package com.ujcms.cms.core.component;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.mapper.ArticleMapper;
import com.ujcms.cms.core.mapper.ChannelMapper;
import com.ujcms.cms.core.mapper.SiteMapper;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.common.web.exception.Http400Exception;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 栏目静态路径、文章的独立静态路径的写入校验。
 * <p>
 * 静态页默认写在网站根目录下，与控制台（{@code /cp/}）、主题、上传文件同在一处。这两个路径由有栏目、文章编辑权限的人填写，
 * 不加限制时可以把栏目页写成 {@code /cp/index.html}，覆盖控制台的首页，所有人都进不了后台；写进主题目录则覆盖模板。
 * 校验：只能用字母、数字、下划线、连字符、斜杠和 {@code {变量}}，不能有 {@code ..}；第一级目录不能是控制台、静态资源、
 * 主题、主题安装包、上传文件、{@code WEB-INF}、手机端静态页等程序目录，也不能是子目录站点的目录；不能是首页 {@code /index}；
 * 不带变量的固定路径不能与站内其他栏目（或其他文章）相同，否则后生成的页面覆盖先生成的。
 *
 * @author PONY
 */
@Component
public class StaticPathGuard {
    /**
     * 与站点设置里静态页路径的写法相同
     */
    static final Pattern PATH = Pattern.compile("^(?!.*\\.\\.)[\\w\\-{}/]*$");
    /**
     * 网站根目录下程序自己的目录（小写比较）；{@code m} 是手机端静态页的目录（{@code Site.Html.MOBILE_PATH}）
     */
    static final Set<String> RESERVED_DIRS = Set.of("cp", "static", "themes", "theme-packages", "uploads",
            "web-inf", "meta-inf", "m");
    private static final String HOME_PAGE = "index";

    private final ConfigService configService;
    private final SiteMapper siteMapper;
    private final ChannelMapper channelMapper;
    private final ArticleMapper articleMapper;

    public StaticPathGuard(ConfigService configService, SiteMapper siteMapper, ChannelMapper channelMapper,
                           ArticleMapper articleMapper) {
        this.configService = configService;
        this.siteMapper = siteMapper;
        this.channelMapper = channelMapper;
        this.articleMapper = articleMapper;
    }

    /**
     * 校验栏目静态路径
     *
     * @param path      栏目静态路径，为空时不校验
     * @param siteId    站点ID
     * @param channelId 栏目ID，新增时为空
     */
    public void checkChannel(@Nullable String path, Long siteId, @Nullable Long channelId) {
        if (StringUtils.isEmpty(path)) {
            return;
        }
        checkCommon(path);
        if (isFixed(path) && channelMapper.existsByStaticPath(siteId, path, channelId) > 0) {
            throw new Http400Exception("error.staticPath.duplicated", path);
        }
    }

    /**
     * 校验文章的独立静态路径。同一篇文章与它在扩展栏目里的副本共用路径，不算重复
     *
     * @param path     独立静态路径，为空时不校验
     * @param siteId   站点ID
     * @param familyId 源文章ID（文章自身或它的源文章），新增源文章时为空
     */
    public void checkArticle(@Nullable String path, Long siteId, @Nullable Long familyId) {
        if (StringUtils.isEmpty(path)) {
            return;
        }
        checkCommon(path);
        if (isFixed(path) && articleMapper.existsByStaticPath(siteId, path, familyId) > 0) {
            throw new Http400Exception("error.staticPath.duplicated", path);
        }
    }

    private void checkCommon(String path) {
        if (!PATH.matcher(path).matches()) {
            throw new Http400Exception("error.staticPath.invalid", path);
        }
        String first = firstSegment(path);
        if (first.isEmpty()) {
            return;
        }
        if (HOME_PAGE.equals(first) && path.replace("/", "").equalsIgnoreCase(HOME_PAGE)) {
            throw new Http400Exception("error.staticPath.reserved", path);
        }
        if (isReservedDir(first)) {
            throw new Http400Exception("error.staticPath.reserved", path);
        }
    }

    private boolean isReservedDir(String first) {
        if (RESERVED_DIRS.contains(first)) {
            return true;
        }
        Config config = configService.getUnique();
        for (Config.Storage storage : new Config.Storage[]{config.getTemplateStorage(), config.getPackageStorage(),
                config.getUploadStorage()}) {
            if (storage.getType() == Config.Storage.TYPE_LOCAL && first.equals(firstSegment(storage.getPath()))) {
                return true;
            }
        }
        // 子目录站点的静态页写在同名目录下
        return siteMapper.countBySubDir(first, null) > 0;
    }

    /**
     * 第一级目录（小写），没有时为空字符串
     */
    static String firstSegment(@Nullable String path) {
        String trimmed = StringUtils.stripStart(StringUtils.defaultString(path), "/");
        return StringUtils.substringBefore(trimmed, "/").toLowerCase(Locale.ROOT);
    }

    /**
     * 不带 {@code {变量}} 的固定路径
     */
    private static boolean isFixed(String path) {
        return path.indexOf('{') < 0;
    }
}
