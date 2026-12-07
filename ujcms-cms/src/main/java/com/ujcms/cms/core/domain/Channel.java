package com.ujcms.cms.core.domain;

import java.io.Serial;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;
import com.ujcms.cms.core.component.BrowsePermission;
import com.ujcms.cms.core.security.HtmlSanitizeService;
import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonIncludeProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.support.ApplicationContextHolder;
import com.ujcms.cms.core.domain.generated.GeneratedChannel;
import com.ujcms.cms.core.service.ChannelService;
import com.ujcms.cms.core.support.Anchor;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.UrlConstants;
import com.ujcms.common.db.tree.TreeEntity;
import com.ujcms.common.web.HtmlParserUtils;
import com.ujcms.common.web.PageUrlResolver;
import com.ujcms.common.web.UrlBuilder;
import com.ujcms.common.web.Views;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * 栏目实体类
 *
 * @author PONY
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties("handler")
public class Channel extends GeneratedChannel implements PageUrlResolver, Anchor, TreeEntity {
    @Serial
    private static final long serialVersionUID = 1L;
    // region Normal

    @Schema(description = "标题。获取`seoTitle`，如不存在，则获取栏目名称")
    public String getTitle() {
        return Optional.ofNullable(getSeoTitle()).orElseGet(this::getName);
    }

    @Schema(description = "关键词。获取`seoKeywords`")
    public String getKeywords() {
        return Optional.ofNullable(getSeoKeywords()).orElse("");
    }

    @Schema(description = "描述。获取`seoDescription`")
    public String getDescription() {
        return Optional.ofNullable(getSeoDescription()).orElse("");
    }

    @JsonIgnore
    public String getTemplate() {
        return getSite().assembleTemplate(getTemplateName());
    }

    /**
     * 栏目页的未组装模板名（渲染上下文钩子用，页面构成 §10.2）
     */
    @JsonIgnore
    public String getTemplateName() {
        String template = getChannelTemplate();
        if (StringUtils.isBlank(template)) {
            template = TEMPLATE_PREFIX;
        }
        return template;
    }

    @Schema(description = "栏目层级。从一级栏目到当前栏目的列表。只有在单独查询栏目对象时，才有此属性；查询栏目列表时，此属性只包含当前栏目")
    @JsonIncludeProperties({"id", "name", "slug", "url", "nav"})
    public List<Channel> getPaths() {
        LinkedList<Channel> parents = new LinkedList<>();
        Channel bean = this;
        while (bean != null) {
            parents.addFirst(bean);
            bean = bean.getParent();
        }
        return parents;
    }

    @Schema(description = "栏目层级名称。从一级栏目到当前栏目的名称列表。只有在单独查询栏目对象时，才有此属性；查询栏目列表时，此属性只包含当前栏目名称")
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public List<String> getNames() {
        return getPaths().stream().map(GeneratedChannel::getName).toList();
    }

    /**
     * 获取所有字段中的附件
     *
     * @return 附件列表
     */
    @JsonIgnore
    public List<String> getAttachmentUrls() {
        return getAttachmentUrls(getChannelModel());
    }

    public List<String> getAttachmentUrls(Model model) {
        List<String> urls = new ArrayList<>();
        Optional.ofNullable(getImage()).ifPresent(urls::add);
        // 获取正文中的附件url
        urls.addAll(HtmlParserUtils.getUrls(getExt().getText()));
        urls.addAll(model.getUrlsFromMap(getCustoms()));
        return urls;
    }

    @Nullable
    @Schema(description = "栏目静态路径")
    @Pattern(regexp = "^(?!.*\\.\\.)[\\w-{}/]*$")
    @Override
    public String getChannelStaticPath() {
        return super.getChannelStaticPath();
    }

    @Nullable
    @Schema(description = "文章模板")
    @Pattern(regexp = "^(?!.*\\.\\.).*$")
    @Override
    public String getArticleTemplate() {
        return super.getArticleTemplate();
    }


    @Nullable
    @Schema(description = "栏目模板")
    @Pattern(regexp = "^(?!.*\\.\\.).*$")
    @Override
    public String getChannelTemplate() {
        return super.getChannelTemplate();
    }

    @Nullable
    @Schema(description = "转向链接")
    @Pattern(regexp = "^$|^(http|/).*$")
    @Override
    public String getLinkUrl() {
        return super.getLinkUrl();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        Channel bean = (Channel) o;
        return Objects.equals(getId(), bean.getId());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getId());
    }

    @Override
    public String toString() {
        return "Channel{id=" + getId() + ", name=" + getName() + "}";
    }
    // endregion
    // region Urls

    @Schema(description = "URL地址")
    @Override
    public String getUrl() {
        return resolvedUrls != null ? resolvedUrls.url() : getUrl(1);
    }

    @Override
    public String getUrl(int page) {
        return isStaticPage() ? getStaticUrl(page) : getDynamicUrl(page);
    }

    /**
     * 链接是否用静态页地址：站点开启了静态化，且游客能浏览本栏目。需要登录才能浏览的栏目不生成静态页
     * （静态页访问时不再判断浏览权限），用动态地址
     */
    private boolean isStaticPage() {
        return getSite().isHtmlEnabled() && BrowsePermission.staticAllowed(getSiteId(), getId());
    }

    @Schema(description = "动态URL地址")
    public String getDynamicUrl() {
        return resolvedUrls != null ? resolvedUrls.dynamicUrl() : getDynamicUrl(1);
    }

    @Override
    public String getDynamicUrl(int page) {
        String linkUrl = getLinkUrl();
        if (getType() == TYPE_LINK && StringUtils.isNotBlank(linkUrl)) {
            return getSite().assembleLinkUrl(linkUrl);
        }
        if (getType() == TYPE_LINK_CHILD) {
            return getFirstChannel(getId()).map(channel -> channel.getDynamicUrl(page)).orElse("");
        }
        String prefix = Optional.ofNullable(getSite().getConfig().getChannelUrl()).orElse(UrlConstants.CHANNEL);
        String url = UrlBuilder.of(getSite().getDynamicUrl()).appendPath(prefix).appendPath(getSlug()).toString();
        if (page <= 1) {
            return url;
        }
        return url + "/" + page;
    }

    @Schema(description = "静态页URL地址。按静态页设置的栏目路径拼出，与站点是否开启静态化无关；转向链接栏目为转向链接，"
            + "链接到第一个子栏目的为该子栏目的地址。页面上的链接用 `url`：站点开启静态化且游客能浏览本栏目时取本地址，否则取动态地址")
    public String getStaticUrl() {
        return resolvedUrls != null ? resolvedUrls.staticUrl() : getStaticUrl(1);
    }

    public String getStaticUrl(int page) {
        String linkUrl = getLinkUrl();
        if (getType() == TYPE_LINK && StringUtils.isNotBlank(linkUrl)) {
            return getSite().assembleLinkUrl(linkUrl);
        }
        if (getType() == TYPE_LINK_CHILD) {
            return getFirstChannel(getId()).map(channel -> channel.getStaticUrl(page)).orElse("");
        }
        // 如果页数大于最大静态化页数，则使用动态页
        if (page > getSite().getHtml().getListPages()) {
            return getDynamicUrl(page);
        }
        return Contexts.isMobile() ? getMobileStaticUrl(page) : getNormalStaticUrl(page);
    }

    private Optional<Channel> getFirstChannel(Long channelId) {
        return Optional.ofNullable(ApplicationContextHolder.getApplicationContext())
                .map((applicationContext -> applicationContext.getBean(ChannelService.class)))
                .map(channelService -> channelService.findFirstChild(channelId));
    }

    public String getNormalStaticUrl(int page) {
        return getSite().getNormalStaticUrl(getChannelUrl(page));
    }

    public String getMobileStaticUrl(int page) {
        return getSite().getMobileStaticUrl(getChannelUrl(page));
    }

    private String getChannelUrl(int page) {
        return getSite().getHtml().getChannelUrl(getChannelStaticPath(), getId(), getSlug(), page);
    }

    public String getNormalStaticPath(int page) {
        return getSite().getNormalStaticPath(getChannelPath(page));
    }

    public String getMobileStaticPath(int page) {
        return getSite().getMobileStaticPath(getChannelPath(page));
    }

    private String getChannelPath(int page) {
        return getSite().getHtml().getChannelPath(getChannelStaticPath(), getId(), getSlug(), page);
    }

    /**
     * 是否是链接
     */
    /**
     * 完整URL地址（始终含协议、域名、端口）
     */
    @Schema(description = "完整URL地址")
    @Override
    public String getFullUrl() {
        return resolvedUrls != null ? resolvedUrls.fullUrl() : getFullUrl(1);
    }

    public String getFullUrl(int page) {
        return isStaticPage() ? getStaticFullUrl(page) : getDynamicFullUrl(page);
    }

    @Schema(description = "完整动态URL地址")
    public String getDynamicFullUrl() {
        return resolvedUrls != null ? resolvedUrls.dynamicFullUrl() : getDynamicFullUrl(1);
    }

    public String getDynamicFullUrl(int page) {
        String linkUrl = getLinkUrl();
        if (getType() == TYPE_LINK && StringUtils.isNotBlank(linkUrl)) {
            return getSite().assembleLinkUrl(linkUrl);
        }
        if (getType() == TYPE_LINK_CHILD) {
            return getFirstChannel(getId()).map(channel -> channel.getDynamicFullUrl(page)).orElse("");
        }
        String prefix = Optional.ofNullable(getSite().getConfig().getChannelUrl()).orElse(UrlConstants.CHANNEL);
        String url = UrlBuilder.of(getSite().getDynamicFullUrl()).appendPath(prefix).appendPath(getSlug()).toString();
        if (page <= 1) {
            return url;
        }
        return url + "/" + page;
    }

    public String getStaticFullUrl(int page) {
        String linkUrl = getLinkUrl();
        if (getType() == TYPE_LINK && StringUtils.isNotBlank(linkUrl)) {
            return getSite().assembleLinkUrl(linkUrl);
        }
        if (getType() == TYPE_LINK_CHILD) {
            return getFirstChannel(getId()).map(channel -> channel.getStaticFullUrl(page)).orElse("");
        }
        if (page > getSite().getHtml().getListPages()) {
            return getDynamicFullUrl(page);
        }
        return Contexts.isMobile()
                ? getSite().getMobileStaticFullUrl(getChannelUrl(page))
                : getSite().getNormalStaticFullUrl(getChannelUrl(page));
    }

    @Schema(description = "是否链接")
    public boolean isLink() {
        return getType() == TYPE_LINK || getType() == TYPE_LINK_CHILD;
    }

    /**
     * For TYPE_LINK_CHILD channels, the five zero-arg URL getters chase the
     * first child via ApplicationContext + ChannelService.findFirstChild during
     * JSON serialization. ChannelService can pre-walk the chain once after a
     * list load and store the resolved URLs here so serialization is a pure
     * field read. Null on non-LINK_CHILD channels and on any channel loaded
     * outside the list-precompute path; the zero-arg getters fall back to the
     * original lookup in that case.
     * <p>
     * Marked {@code transient} so it isn't persisted by Java serialization
     * (e.g. when a Channel goes through the MyBatis second-level cache or
     * Redis); the precompute runs at the service layer above the cache, so
     * cached entities re-acquire it on the next list load that touches them.
     */
    @JsonIgnore
    @Nullable
    private transient ResolvedUrls resolvedUrls;

    @JsonIgnore
    @Nullable
    public ResolvedUrls getResolvedUrls() {
        return resolvedUrls;
    }

    public void setResolvedUrls(@Nullable ResolvedUrls resolvedUrls) {
        this.resolvedUrls = resolvedUrls;
    }

    /**
     * Holder for the five zero-arg URL strings precomputed by
     * {@code ChannelService} for TYPE_LINK_CHILD channels. See
     * {@link #resolvedUrls} for lifecycle.
     */
    public record ResolvedUrls(String url, String dynamicUrl, String staticUrl,
                               String fullUrl, String dynamicFullUrl) {
    }
    // endregion

    // region JsonFields

    /**
     * 自定义字段
     */
    @Nullable
    private transient Map<String, Object> customs;

    @Schema(description = "自定义字段")
    public Map<String, Object> getCustoms() {
        if (customs != null) {
            return customs;
        }
        customs = new HashMap<>(16);
        customs.putAll(getChannelModel().assembleMap(getMainsJson()));
        customs.putAll(getChannelModel().assembleMap(getClobsJson()));
        return customs;
    }

    public void setCustoms(Map<String, Object> customs) {
        this.customs = customs;
    }

    public void disassembleCustoms(Model model, HtmlSanitizeService sanitizeService) {
        Map<String, Object> map = model.sanitizeMap(getCustoms(), sanitizeService);
        setCustoms(map);
        model.disassembleMap(map, this::setMainsJson, this::setClobsJson);
    }
    // endregion

    // region Associations
    /**
     * 是否有子栏目。只有在查询栏目列表时有效；查询栏目对象时无效，请使用 `channel.children?size > 0` 判断
     */
    @Nullable
    private Boolean hasChildren;
    /**
     * 栏目扩展对象
     */
    @JsonIgnore
    private ChannelExt ext = new ChannelExt();
    /**
     * 投稿用户组ID列表（docs/spec/member-contribute/plan.md）。只有单独查询栏目对象时才有；为空表示全部用户组可投。
     * 新增、修改时随表单提交：{@code null} 表示不改动（新增时沿用上级栏目的）
     */
    @Schema(description = "允许投稿的用户组ID列表，空列表表示全部用户组都可投稿。只在控制台的栏目详情中返回，公开接口的响应中没有此字段")
    @Nullable
    private List<Long> contributeGroupIds;
    /**
     * 子栏目列表。只有在单独查询栏目对象时，才有此属性；查询栏目列表时，此属性为`null`
     */
    @JsonIncludeProperties({"id", "name", "url", "image", "nav"})
    @Nullable
    private List<Channel> children;
    /**
     * 上级栏目。只有在单独查询栏目对象时，才有此属性；查询栏目列表时，此属性为`null`
     */
    @JsonIncludeProperties({"id", "name", "slug", "url", "nav"})
    @Nullable
    private Channel parent;
    /**
     * 站点
     */
    @JsonIncludeProperties({"id", "name"})
    private Site site = new Site();
    /**
     * 栏目模型
     */
    @JsonIncludeProperties({"id", "name", "fieldList"})
    private Model channelModel = new Model();
    /**
     * 文章模型
     */
    @JsonIncludeProperties({"id", "name", "fieldList"})
    private Model articleModel = new Model();
    /**
     * 绩效类型
     */
    @JsonIncludeProperties({"id", "name"})
    @Nullable
    private PerformanceType performanceType;

    @Nullable
    public Boolean getHasChildren() {
        return hasChildren;
    }

    public void setHasChildren(@Nullable Boolean hasChildren) {
        this.hasChildren = hasChildren;
    }

    public ChannelExt getExt() {
        return ext;
    }

    public void setExt(ChannelExt ext) {
        this.ext = ext;
    }

    @Nullable
    public List<Channel> getChildren() {
        return children;
    }

    public void setChildren(@Nullable List<Channel> children) {
        this.children = children;
    }

    @Nullable
    public List<Long> getContributeGroupIds() {
        return contributeGroupIds;
    }

    public void setContributeGroupIds(@Nullable List<Long> contributeGroupIds) {
        this.contributeGroupIds = contributeGroupIds;
    }

    @Nullable
    @Override
    public Channel getParent() {
        return parent;
    }

    public void setParent(Channel parent) {
        this.parent = parent;
    }

    public Site getSite() {
        return site;
    }

    public void setSite(Site site) {
        this.site = site;
    }

    public Model getChannelModel() {
        return channelModel;
    }

    public void setChannelModel(Model channelModel) {
        this.channelModel = channelModel;
    }

    public Model getArticleModel() {
        return articleModel;
    }

    public void setArticleModel(Model articleModel) {
        this.articleModel = articleModel;
    }

    @Nullable
    public PerformanceType getPerformanceType() {
        return performanceType;
    }

    public void setPerformanceType(@Nullable PerformanceType performanceType) {
        this.performanceType = performanceType;
    }
    // endregion

    // region GeneratedChannel

    @Schema(description = "别名")
    @Override
    @NotNull
    @Pattern(regexp = "^[\\w-]*$")
    public String getSlug() {
        return super.getSlug();
    }
    // endregion

    // region ChannelExt

    @JsonIgnore
    @Nullable
    public String getStaticFile() {
        return getExt().getStaticFile();
    }

    public void setStaticFile(@Nullable String staticFile) {
        getExt().setStaticFile(staticFile);
    }

    @JsonIgnore
    @Nullable
    public String getMobileStaticFile() {
        return getExt().getMobileStaticFile();
    }

    public void setMobileStaticFile(@Nullable String mobileStaticFile) {
        getExt().setMobileStaticFile(mobileStaticFile);
    }

    @Schema(description = "正文（HTML格式）")
    @JsonView(Views.Whole.class)
    @Nullable
    public String getText() {
        return getExt().getText();
    }

    public void setText(@Nullable String text) {
        getExt().setText(text);
    }

    @Schema(description = "正文（Markdown格式）")
    @JsonView(Views.Whole.class)
    @Nullable
    public String getMarkdown() {
        return getExt().getMarkdown();
    }

    public void setMarkdown(@Nullable String markdown) {
        getExt().setMarkdown(markdown);
    }

    @Schema(description = "正文编辑器类型")
    @JsonView(Views.Whole.class)
    public Short getEditorType() {
        return getExt().getEditorType();
    }

    public void setEditorType(Short editorType) {
        getExt().setEditorType(editorType);
    }
    // endregion

    // region StaticField
    /**
     * 常规栏目
     */
    public static final short TYPE_NORMAL = 1;
    /**
     * 单页栏目
     */
    public static final short TYPE_SINGLE = 2;
    /**
     * 转向链接
     */
    public static final short TYPE_LINK = 3;
    /**
     * 链接到第一个子栏目
     */
    public static final short TYPE_LINK_CHILD = 4;

    /**
     * 编辑器类型：富文本编辑器
     */
    public static final short EDITOR_TYPE_HTML = 1;
    /**
     * 编辑器类型：Markdown编辑器
     */
    public static final short EDITOR_TYPE_MARKDOWN = 2;

    /**
     * 栏目模型类别
     */
    public static final String MODEL_TYPE = "channel";
    /**
     * 栏目模板前缀
     */
    public static final String TEMPLATE_PREFIX = "channel";

    public static final String NOT_FOUND = "Channel not found. ID: ";
    // endregion
}
