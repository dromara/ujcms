package com.ujcms.cms.ext.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonIncludeProperties;
import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.Channel;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.support.Anchor;
import com.ujcms.cms.ext.domain.generated.GeneratedLink;
import com.ujcms.common.db.order.OrderEntity;
import com.ujcms.common.web.UrlBuilder;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.lang.Nullable;

import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Optional;

/**
 * 链接实体类。linkUrl / channelId / articleId 三选一（link-groups D2）：
 * 栏目、文章引用在渲染期迟绑（引用目标改名/换别名不断链）。
 *
 * @author PONY
 */
@Schema(description = "链接。指向一个地址（`linkUrl`）、一个栏目（`channelId`）或一篇文章（`articleId`），三者选一；"
        + "指向栏目、文章的，`url` 取栏目、文章当前的地址")
@JsonIgnoreProperties("handler")
public class Link extends GeneratedLink implements Anchor, OrderEntity {
    /**
     * 渲染URL为派生值（link-groups D1）：栏目/文章引用迟绑；普通链接经站点装配上下文路径。
     * 原始列值在 {@link #getLinkUrl()}，MyBatis 只读写该属性。
     */
    @Schema(description = "URL地址。指向栏目、文章的，取栏目、文章当前的地址（改名、换别名后随之变化）；否则为 `linkUrl`，以 `/` 开头的站内地址补上部署路径和子目录")
    @Override
    public String getUrl() {
        Channel referChannel = getChannel();
        if (referChannel != null) {
            return referChannel.getUrl();
        }
        Article referArticle = getArticle();
        if (referArticle != null) {
            return referArticle.getUrl();
        }
        return Optional.ofNullable(getLinkUrl()).map(linkUrl -> getSite().assembleLinkUrl(linkUrl)).orElse("");
    }

    /**
     * 完整URL地址（含协议、域名、端口）：栏目、文章引用取它们的完整地址；站内相对的普通链接补上站点的协议、域名、端口
     */
    @Schema(description = "完整URL地址")
    @Override
    public String getFullUrl() {
        Channel referChannel = getChannel();
        if (referChannel != null) {
            return referChannel.getFullUrl();
        }
        Article referArticle = getArticle();
        if (referArticle != null) {
            return referArticle.getFullUrl();
        }
        String linkUrl = getLinkUrl();
        if (linkUrl == null) {
            return "";
        }
        if (linkUrl.startsWith("/") && !linkUrl.startsWith("//")) {
            Site site = getSite();
            return UrlBuilder.of().appendProtocol(site.getProtocol()).appendDomain(site.getDomain())
                    .appendPort(site.getConfig().getPort()).appendPath(site.assembleLinkUrl(linkUrl)).toString();
        }
        return linkUrl;
    }

    /**
     * 前台能不能显示：指向文章的，文章须是公开的（已发布、已归档）。文章下线、进了回收站时链接点开是 404，
     * 前台（链接标签、公开接口）不列出，文章重新发布后自动回来
     */
    @JsonIgnore
    public boolean isPubliclyVisible() {
        Article referArticle = getArticle();
        return referArticle == null || referArticle.isNormal();
    }

    /**
     * 获取所有字段中的附件
     *
     * @return 附件列表
     */
    @JsonIgnore
    public List<String> getAttachmentUrls() {
        return Optional.ofNullable(getLogo()).map(List::of).orElseGet(List::of);
    }

    @Schema(description = "链接地址")
    @Pattern(regexp = "^(http|/).*$")
    @Nullable
    @Override
    public String getLinkUrl() {
        return super.getLinkUrl();
    }

    /**
     * 链接组
     */
    @JsonIncludeProperties({"id", "name", "alias", "type"})
    private LinkGroup group = new LinkGroup();

    /**
     * 引用栏目（channelId 非空时由 Mapper 装配；目标已删时为 {@code null}，getUrl 顺延降级）
     */
    @Schema(description = "链接指向的栏目，只含 `id`、`name`、`url`。链接不指向栏目，或栏目已删除时为空")
    @Nullable
    @JsonIncludeProperties({"id", "name", "url"})
    private Channel channel;

    /**
     * 引用文章（articleId 非空时由 Mapper 装配）
     */
    @Schema(description = "链接指向的文章，只含 `id`、`title`、`url`。链接不指向文章时为空")
    @Nullable
    @JsonIncludeProperties({"id", "title", "url"})
    private Article article;

    /**
     * 所属站点，只含 `id`、`name`
     */
    @JsonIncludeProperties({"id", "name"})
    private Site site = new Site();

    public LinkGroup getGroup() {
        return group;
    }

    public void setGroup(LinkGroup group) {
        this.group = group;
    }

    @Nullable
    public Channel getChannel() {
        return channel;
    }

    public void setChannel(@Nullable Channel channel) {
        this.channel = channel;
    }

    @Nullable
    public Article getArticle() {
        return article;
    }

    public void setArticle(@Nullable Article article) {
        this.article = article;
    }

    public Site getSite() {
        return site;
    }

    public void setSite(Site site) {
        this.site = site;
    }

    public static final String NOT_FOUND = "Link not found. ID = ";
}
