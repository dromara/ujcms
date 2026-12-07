package com.ujcms.cms.core.generator;

import com.ujcms.cms.core.component.BrowsePermission;
import com.ujcms.cms.core.composition.LayoutVariantCatalog;
import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.ArticleExt;
import com.ujcms.cms.core.domain.Channel;
import com.ujcms.cms.core.composition.ThemeSettingsService;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.mapper.ArticleExtMapper;
import com.ujcms.cms.core.mapper.ChannelExtMapper;
import com.ujcms.cms.core.mapper.SiteMapper;
import com.ujcms.cms.core.service.LayoutVariantService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Frontends;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.common.file.FileHandler;
import com.ujcms.common.web.PathResolver;
import freemarker.template.Configuration;
import freemarker.template.Template;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.freemarker.FreeMarkerProperties;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.ujcms.cms.core.support.Frontends.PAGE_SIZE;

/**
 * HTML Service
 *
 * @author PONY
 */
@Service
public class HtmlService {
    private final SiteMapper siteMapper;
    private final ArticleExtMapper articleExtMapper;
    private final ChannelExtMapper channelExtMapper;
    private final PathResolver pathResolver;
    private final Configuration configuration;
    private final FreeMarkerProperties properties;
    private final ThemeSettingsService themeSettingsService;
    private final LayoutVariantService layoutVariantService;
    private final BrowsePermission browsePermission;

    public HtmlService(SiteMapper siteMapper, ArticleExtMapper articleExtMapper, ChannelExtMapper channelExtMapper,
                       PathResolver pathResolver, Configuration configuration, FreeMarkerProperties properties,
                       ThemeSettingsService themeSettingsService, LayoutVariantService layoutVariantService,
                       BrowsePermission browsePermission) {
        this.siteMapper = siteMapper;
        this.articleExtMapper = articleExtMapper;
        this.channelExtMapper = channelExtMapper;
        this.pathResolver = pathResolver;
        this.configuration = configuration;
        this.properties = properties;
        this.themeSettingsService = themeSettingsService;
        this.layoutVariantService = layoutVariantService;
        this.browsePermission = browsePermission;
    }

    /**
     * 生成首页静态页。先生成新页面，成功后再删除路径变了的旧页面：模板出错时旧页面仍在，首页不会变成 404。
     * 静态化关闭时删除以前生成的首页，库里记着的路径随之清掉
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateHomeHtml(Site site) {
        String oldFile = site.getStaticFile();
        String oldMobileFile = site.getMobileStaticFile();
        if (!site.isHtmlEnabled()) {
            if (oldFile != null || oldMobileFile != null) {
                deleteHomeHtml(site);
                siteMapper.updateStaticFile(site.getId(), null, null);
            }
            return;
        }
        Map<String, Object> dataModel = new HashMap<>(16);
        Site defaultSite = getDefaultSite(site.getConfig().getDefaultSiteId());
        Frontends.setDate(dataModel, site, defaultSite, site.getUrl(), 1, null);
        dataModel.put(PAGE_SIZE, site.getPageSize());
        dataModel.put("isHome", true);
        User operator = asVisitor();
        try {
            Contexts.setMobile(false);
            String filename = site.getNormalStaticPath();
            FileHandler fileHandler = site.getConfig().getHtmlStorage().getFileHandler(pathResolver);
            putThemeContext(dataModel, site, site.getTemplateName(), null);
            fileHandler.store(filename, resolveTemplate(site.getTemplate()), dataModel);
            site.setStaticFile(filename);

            site.setMobileStaticFile(null);
            if (site.hasMobileTheme()) {
                Contexts.setMobile(true);
                filename = site.getMobileStaticPath();
                putThemeContext(dataModel, site, site.getTemplateName(), null);
                fileHandler.store(filename, resolveTemplate(site.getTemplate()), dataModel);
                site.setMobileStaticFile(filename);
            }
            Set<String> current = currentFiles(site.getStaticFile(), site.getMobileStaticFile());
            deleteStaleFile(fileHandler, oldFile, current);
            deleteStaleFile(fileHandler, oldMobileFile, current);
            siteMapper.updateStaticFile(site.getId(), site.getStaticFile(), site.getMobileStaticFile());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            Contexts.clearMobile();
            restoreOperator(operator);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteHomeHtml(Site site) {
        FileHandler fileHandler = site.getConfig().getHtmlStorage().getFileHandler(pathResolver);
        Optional.ofNullable(site.getStaticFile()).ifPresent(filename -> {
            fileHandler.deleteFileAndEmptyParentDir(filename);
            site.setStaticFile(null);
        });
        Optional.ofNullable(site.getMobileStaticFile()).ifPresent(filename -> {
            fileHandler.deleteFileAndEmptyParentDir(filename);
            site.setMobileStaticFile(null);
        });
    }

    /**
     * 生成文章静态页。只回写静态页路径两列（{@link ArticleExtMapper#updateStaticFile}），不回写整行扩展数据：
     * 传进来的文章可能是任务排队之前读出的，整行写回会把期间编辑保存的正文、标题盖掉
     * （docs/spec/article-management/plan.md D9）。
     * <p>
     * 先生成新页面，成功后再删除路径变了的旧页面：模板出错时旧页面仍在，静态地址不会变成 404
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateArticleHtml(Article article) {
        String oldFile = article.getStaticFile();
        String oldMobileFile = article.getMobileStaticFile();
        Site site = siteMapper.select(article.getSiteId());
        if (site == null) {
            deleteArticleHtml(article);
            return;
        }
        // 跳转连接不用静态化。游客不能浏览的栏目里的文章也不生成：静态页访问时不再判断浏览权限，
        // 链接用动态地址（Article#getUrl），访问时照常判断
        if (!site.isHtmlEnabled()
                || !StringUtils.isBlank(article.getLinkUrl())
                || !article.isNormal()
                || !browsePermission.isStaticAllowed(site.getId(), article.getChannelId())) {
            deleteArticleHtml(article);
            // 页面已删除，库里记着的路径随之清掉
            if (oldFile != null || oldMobileFile != null) {
                articleExtMapper.updateStaticFile(article.getId(), null, null);
            }
            return;
        }
        Map<String, Object> dataModel = new HashMap<>(16);
        dataModel.put("article", article);
        dataModel.put("channel", article.getChannel());
        int page = 1;
        Site defaultSite = getDefaultSite(site.getConfig().getDefaultSiteId());
        Frontends.setDate(dataModel, site, defaultSite, article.getUrl(page), page, article);
        User operator = asVisitor();
        try {
            ArticleExt ext = article.getExt();
            Contexts.setMobile(false);
            String filename = article.getNormalStaticPath(page);
            FileHandler fileHandler = site.getConfig().getHtmlStorage().getFileHandler(pathResolver);
            // 静态化与动态渲染同规（template-track-variants Q2）：经共享 helper 解析有效模板，
            // 孤立显式选择回退默认而非模板缺失中断。移动端另行解析（移动主题的文件与目录不同）。
            fileHandler.store(filename, resolveTemplate(articleTemplate(site, article, dataModel)), dataModel);
            ext.setStaticFile(filename);

            ext.setMobileStaticFile(null);
            if (site.hasMobileTheme()) {
                Contexts.setMobile(true);
                filename = article.getMobileStaticPath(page);
                fileHandler.store(filename, resolveTemplate(articleTemplate(site, article, dataModel)), dataModel);
                ext.setMobileStaticFile(filename);
            }
            // 13.1 之前的子行记着源文章的页面路径，见 deleteArticleHtml：这样的路径不删文件
            Article src = article.getSrcId() != null ? article.getSrc() : null;
            Set<String> current = currentFiles(ext.getStaticFile(), ext.getMobileStaticFile(),
                    src != null ? src.getStaticFile() : null, src != null ? src.getMobileStaticFile() : null);
            deleteStaleFile(fileHandler, oldFile, current);
            deleteStaleFile(fileHandler, oldMobileFile, current);
            articleExtMapper.updateStaticFile(article.getId(), ext.getStaticFile(), ext.getMobileStaticFile());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            Contexts.clearMobile();
            restoreOperator(operator);
        }
    }

    public void deleteArticleHtml(Article article) {
        FileHandler fileHandler = article.getSite().getConfig().getHtmlStorage().getFileHandler(pathResolver);
        // 13.1 之前，扩展栏目与推送产生的子行把源文章的静态页路径也复制了过来。按这个路径删除，删掉的是源文章的页面：
        // 路径与源文章相同的不删文件，只清掉子行自己记着的路径（新建的子行已不再复制，见 ArticleExt#copyForChild）
        Article src = article.getSrcId() != null ? article.getSrc() : null;
        Optional.ofNullable(article.getStaticFile()).ifPresent(filename -> {
            if (src == null || !filename.equals(src.getStaticFile())) {
                fileHandler.deleteFileAndEmptyParentDir(filename);
            }
            article.setStaticFile(null);
        });
        Optional.ofNullable(article.getMobileStaticFile()).ifPresent(filename -> {
            if (src == null || !filename.equals(src.getMobileStaticFile())) {
                fileHandler.deleteFileAndEmptyParentDir(filename);
            }
            article.setMobileStaticFile(null);
        });
    }

    /**
     * 生成栏目静态页。须传入完整读取的栏目（{@code ChannelService.select}）：列表、关联查询带出的栏目没有扩展数据、
     * 子栏目和正文，模板一用到就出错。只回写静态页路径两列，不回写栏目正文（D9）
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateChannelHtml(Channel channel) {
        String oldFile = channel.getStaticFile();
        String oldMobileFile = channel.getMobileStaticFile();
        Site site = siteMapper.select(channel.getSiteId());
        // 静态化关闭、跳转连接不用静态化。游客不能浏览的栏目也不生成：静态页访问时不再判断浏览权限，链接用动态地址
        // （Channel#getUrl），访问时照常判断。删除以前生成过的页面，库里记着的路径随之清掉
        if (site == null || !channel.getSite().isHtmlEnabled()
                || channel.isLink() || !browsePermission.isStaticAllowed(site.getId(), channel.getId())) {
            deleteChannelHtml(channel);
            if (oldFile != null || oldMobileFile != null) {
                channelExtMapper.updateStaticFile(channel.getId(), null, null);
            }
            return;
        }
        User operator = asVisitor();
        try {
            // 先生成新页面，成功后再删除旧页面中多出来的分页和路径变了的页面：模板出错时旧页面仍在，不会变成 404
            FileHandler fileHandler = site.getConfig().getHtmlStorage().getFileHandler(pathResolver);
            Contexts.setMobile(false);
            int pages = doMakeChannelHtml(channel, site);
            deleteStaleList(fileHandler, oldFile, channel.getStaticFile(), pages);
            channel.setMobileStaticFile(null);
            // 手机端模板和PC端模板一样，则不用另外生成手机端页面
            if (channel.getSite().hasMobileTheme()) {
                Contexts.setMobile(true);
                pages = doMakeChannelHtml(channel, site);
            }
            deleteStaleList(fileHandler, oldMobileFile, channel.getMobileStaticFile(), pages);
            channelExtMapper.updateStaticFile(channel.getId(), channel.getStaticFile(), channel.getMobileStaticFile());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            Contexts.clearMobile();
            restoreOperator(operator);
        }
    }

    /**
     * 按 {@code Contexts.isMobile()} 生成栏目的电脑端或手机端各页
     *
     * @return 生成的页数
     */
    private int doMakeChannelHtml(Channel channel, Site site) throws IOException {
        Site defaultSite = getDefaultSite(site.getConfig().getDefaultSiteId());
        Map<String, Object> dataModel = new HashMap<>(16);
        dataModel.put("channel", channel);
        dataModel.put(PAGE_SIZE, channel.getPageSize());

        FileHandler fileHandler = site.getConfig().getHtmlStorage().getFileHandler(pathResolver);
        // 静态化与动态渲染同规（template-track-variants Q2）：孤立显式选择回退默认。
        // 本方法按 Contexts.isMobile() 各调用一次，主题与回退判定随之解析。
        LayoutVariantService.EffectiveTemplate effective = layoutVariantService.effectiveChannelTemplate(site, channel);
        putThemeContext(dataModel, site, effective.template(),
                effective.variantKey(LayoutVariantCatalog.SURFACE_CHANNEL));
        Template template = resolveTemplate(site.assembleTemplate(effective.template()));
        int page = 1;
        int totalPages = 1;
        int maxPages = site.getHtml().getListPages();
        for (; page <= totalPages && page <= maxPages; page += 1) {
            Frontends.setDate(dataModel, site, defaultSite, channel.getUrl(page), page, channel);
            String filename = Contexts.isMobile() ?
                    channel.getMobileStaticPath(page) : channel.getNormalStaticPath(page);
            // ArticlePage 标签会设置 totalPages。先清除，执行模板后再获取，以免获取到无效数据。
            Directives.clearTotalPages();
            fileHandler.store(filename, template, dataModel);
            totalPages = Directives.getTotalPages();
            if (page == 1) {
                if (Contexts.isMobile()) {
                    channel.setMobileStaticFile(filename);
                } else {
                    channel.setStaticFile(filename);
                }
            }
        }
        return page - 1;
    }

    public void deleteChannelHtml(Channel channel) {
        Site site = channel.getSite();
        FileHandler fileHandler = site.getConfig().getHtmlStorage().getFileHandler(pathResolver);
        Optional.ofNullable(channel.getStaticFile()).ifPresent(filename -> {
            deleteHtmlList(fileHandler, filename);
            channel.setStaticFile(null);
        });
        Optional.ofNullable(channel.getMobileStaticFile()).ifPresent(filename -> {
            deleteHtmlList(fileHandler, filename);
            channel.setMobileStaticFile(null);
        });
    }

    private void deleteHtmlList(FileHandler fileHandler, @Nullable String filename) {
        deleteHtmlList(fileHandler, filename, 1);
    }

    /**
     * 删除栏目列表页的各分页：第 1 页是 {@code filename}，第 n 页是 {@code xxx_n.html}。从 {@code fromPage} 页删起，删到没有为止
     */
    private void deleteHtmlList(FileHandler fileHandler, @Nullable String filename, int fromPage) {
        if (StringUtils.isBlank(filename)) {
            return;
        }
        if (!filename.endsWith(Site.Html.SUFFIX)) {
            throw new IllegalArgumentException("filename must ends with '.html': " + filename);
        }
        String baseFilename = filename.substring(0, filename.length() - Site.Html.SUFFIX.length());
        int page = fromPage;
        String pageFilename = page <= 1 ? filename : baseFilename + "_" + page + Site.Html.SUFFIX;
        while (fileHandler.deleteFileAndEmptyParentDir(pageFilename)) {
            page += 1;
            pageFilename = baseFilename + "_" + page + Site.Html.SUFFIX;
        }
    }

    /**
     * 重新生成栏目页之后删除旧页面：路径没变的，删掉这次没有生成的后面几页；路径变了的，旧页面全部删掉
     */
    private void deleteStaleList(FileHandler fileHandler, @Nullable String oldFile, @Nullable String newFile,
                                 int generatedPages) {
        if (oldFile == null) {
            return;
        }
        deleteHtmlList(fileHandler, oldFile, oldFile.equals(newFile) ? generatedPages + 1 : 1);
    }

    private static Set<String> currentFiles(@Nullable String... files) {
        Set<String> set = new HashSet<>();
        for (String file : files) {
            if (file != null) {
                set.add(file);
            }
        }
        return set;
    }

    /**
     * 重新生成之后删除路径变了的旧页面（路径没变的已被新页面覆盖）
     */
    private static void deleteStaleFile(FileHandler fileHandler, @Nullable String oldFile, Set<String> current) {
        if (oldFile != null && !current.contains(oldFile)) {
            fileHandler.deleteFileAndEmptyParentDir(oldFile);
        }
    }

    /**
     * 静态页面向所有访问者，按游客渲染：控制台里同步生成（更新首页）时线程上挂着操作员，页面里的文章列表会按他的
     * 用户组取，把游客看不到的文章写进静态页。返回挂着的用户，生成完由 {@link #restoreOperator} 放回
     */
    @Nullable
    private static User asVisitor() {
        User operator = Contexts.findCurrentUser();
        Contexts.clearCurrentUser();
        return operator;
    }

    private static void restoreOperator(@Nullable User operator) {
        if (operator != null) {
            Contexts.setCurrentUser(operator);
        }
    }

    private Template resolveTemplate(String template) throws IOException {
        return configuration.getTemplate(properties.getPrefix() + template + properties.getSuffix());
    }

    /**
     * 文章静态页的已组装模板路径：经共享 helper 解析有效模板（显式级联 &gt; 默认，孤立回退，
     * template-track-variants Q2），按当前 {@code Contexts.isMobile()} 组装主题路径，同时放好主题渲染上下文。
     */
    private String articleTemplate(Site site, Article article, Map<String, Object> dataModel) {
        LayoutVariantService.EffectiveTemplate effective =
                layoutVariantService.effectiveArticleTemplate(site, article, article.getChannel());
        putThemeContext(dataModel, site, effective.template(),
                effective.variantKey(LayoutVariantCatalog.SURFACE_ARTICLE));
        return site.assembleTemplate(effective.template());
    }

    /**
     * 主题渲染上下文，与动态渲染同规（前台首页、栏目、文章控制器写入模板名与活动变体，{@code FrontendInterceptor}
     * 据此放入主题设置与页面设置）：区域标签按未组装模板名找页面清单取区域，模板按 {@code pageConfig} 取页面设置。
     * 主题按当前 {@code Contexts.isMobile()} 取，电脑端、手机端各放一次
     *
     * @param templateName 未组装模板名（{@code index}、{@code channel_video}…）
     * @param variantKey   活动布局变体（{@code <surface>:<value>}）；没有为 {@code null}
     */
    private void putThemeContext(Map<String, Object> dataModel, Site site, String templateName,
                                 @Nullable String variantKey) {
        String themeName = Contexts.isMobile() ? site.getMobileTheme() : site.getTheme();
        dataModel.put(Frontends.TEMPLATE_NAME, templateName);
        if (variantKey != null) {
            dataModel.put(Frontends.LAYOUT_VARIANT, variantKey);
        } else {
            dataModel.remove(Frontends.LAYOUT_VARIANT);
        }
        dataModel.put(Frontends.THEME, themeSettingsService.themeModel(site.getId(), themeName));
        dataModel.put(Frontends.PAGE_CONFIG,
                themeSettingsService.pageConfigByTemplate(site.getId(), themeName, templateName, variantKey));
    }

    private Site getDefaultSite(Long defaultSiteId) {
        return Optional.ofNullable(siteMapper.select(defaultSiteId))
                .orElseThrow(() -> new IllegalStateException("default site not exist. id: " + defaultSiteId));
    }
}
