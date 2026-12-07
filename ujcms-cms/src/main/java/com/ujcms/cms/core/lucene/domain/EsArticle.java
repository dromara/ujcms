package com.ujcms.cms.core.lucene.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.Channel;
import com.ujcms.cms.core.support.Anchor;
import com.ujcms.common.query.QueryException;
import io.swagger.v3.oas.annotations.media.Schema;
import org.apache.commons.lang3.StringUtils;
import org.apache.lucene.document.IntPoint;
import org.apache.lucene.document.LongPoint;
import org.apache.lucene.document.NumericDocValuesField;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.IndexableField;
import org.apache.lucene.search.SortField;
import org.springframework.data.annotation.Id;
import org.springframework.data.domain.Sort;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.apache.lucene.document.Field.Store;

/**
 * 全文检索文章实体类。Lucene 与 Elasticsearch 共用；Elasticsearch 的索引名、设置与映射由商业模块 T3 的文档类承载
 *
 * @author PONY
 */
@Schema(description = "全文检索结果中的一篇文章：写入检索索引时的标题、摘要、正文、地址等，没有值的字段不出现")
@JsonInclude(JsonInclude.Include.NON_NULL)
public class EsArticle extends WebPageWithCustoms {
    @Serial
    private static final long serialVersionUID = 1L;

    public EsArticle() {
        setDiscType("Article");
    }

    public static final String FIELD_ID = "id";
    public static final String FIELD_STATUS = "status";
    public static final String FIELD_PUBLISH_DATE = "publishDate";
    public static final String FIELD_AI_GENERATED = "aiGenerated";
    public static final String FIELD_CHANNEL_ID = "channel.id";
    public static final String FIELD_CHANNEL_NAME = "channel.name";
    public static final String FIELD_CHANNEL_URL = "channel.url";
    public static final String FIELD_CHANNEL_PATHS_ID = "channel.paths.id";
    public static final String FIELD_CHANNEL_PATHS_NAME = "channel.paths.name";
    public static final String FIELD_CHANNEL_PATHS_URL = "channel.paths.url";

    public static SortField.Type getSortType(String property) {
        return switch (property) {
            case FIELD_ID, FIELD_PUBLISH_DATE, FIELD_CHANNEL_ID, FIELD_CHANNEL_PATHS_ID -> SortField.Type.LONG;
            case FIELD_STATUS -> SortField.Type.INT;
            default -> WebPageWithCustoms.getSortType(property);
        };
    }

    /**
     * 全文检索能排序的字段：建了排序值（doc values）的发布日期和数字、日期类的自定义字段。其它字段（id、标题……）排序时
     * Lucene 报错，写错的字段名更不必说——当作调用方的错误（400），不是服务器的错误（500）
     */
    public static final Set<String> SORTABLE_FIELDS = Set.of(FIELD_PUBLISH_DATE,
            "i1", "i2", "i3", "i4", "i5", "i6", "n1", "n2", "n3", "n4", "d1", "d2", "d3", "d4");

    public static void requireSortable(Sort sort) {
        for (Sort.Order order : sort) {
            if (!SORTABLE_FIELDS.contains(order.getProperty())) {
                throw new QueryException("Full-text search cannot sort by '"
                        + order.getProperty() + "'; sortable: publishDate, i1-i6, n1-n4, d1-d4");
            }
        }
    }

    public static EsArticle of(org.apache.lucene.document.Document doc) {
        EsArticle bean = new EsArticle();
        bean.fillWithDocument(doc);
        return bean;
    }

    @Override
    protected void fillWithDocument(org.apache.lucene.document.Document doc) {
        super.fillWithDocument(doc);
        setId(doc.getField(FIELD_ID).numericValue().longValue());
        setStatus(doc.getField(FIELD_STATUS).numericValue().shortValue());
        long publishMilli = doc.getField(FIELD_PUBLISH_DATE).numericValue().longValue();
        setPublishDate(OffsetDateTime.ofInstant(Instant.ofEpochMilli(publishMilli), ZoneId.systemDefault()));

        // 旧索引文档没有该字段，保持默认值 false
        Optional.ofNullable(doc.get(FIELD_AI_GENERATED)).map(Boolean::valueOf).ifPresent(this::setAiGenerated);

        getChannel().setId(doc.getField(FIELD_CHANNEL_ID).numericValue().longValue());
        getChannel().setName(doc.get(FIELD_CHANNEL_NAME));
        getChannel().setUrl(doc.get(FIELD_CHANNEL_URL));
        IndexableField[] pathIds = doc.getFields(FIELD_CHANNEL_PATHS_ID);
        IndexableField[] pathNames = doc.getFields(FIELD_CHANNEL_PATHS_NAME);
        IndexableField[] pathUrls = doc.getFields(FIELD_CHANNEL_PATHS_URL);
        for (int i = 0, len = pathIds.length; i < len; i++) {
            ChannelBaseInner channelBaseInner = new ChannelBaseInner();
            channelBaseInner.setId(pathIds[i].numericValue().longValue());
            channelBaseInner.setName(pathNames[i].stringValue());
            channelBaseInner.setUrl(pathUrls[i].stringValue());
            getChannel().getPaths().add(channelBaseInner);
        }
    }

    @Override
    public org.apache.lucene.document.Document toDocument() {
        org.apache.lucene.document.Document doc = super.toDocument();
        doc.add(new LongPoint(FIELD_ID, id));
        doc.add(new StringField(FIELD_ID, String.valueOf(id), Store.NO));
        doc.add(new StoredField(FIELD_ID, id));

        doc.add(new IntPoint(FIELD_STATUS, status));
        doc.add(new StoredField(FIELD_STATUS, status));

        long publishMilli = publishDate.toInstant().toEpochMilli();
        doc.add(new LongPoint(FIELD_PUBLISH_DATE, publishMilli));
        doc.add(new StoredField(FIELD_PUBLISH_DATE, publishMilli));
        doc.add(new NumericDocValuesField(FIELD_PUBLISH_DATE, publishMilli));

        doc.add(new StoredField(FIELD_AI_GENERATED, getAiGenerated().toString()));

        doc.add(new LongPoint(FIELD_CHANNEL_ID, getChannel().getId()));
        doc.add(new StoredField(FIELD_CHANNEL_ID, getChannel().getId()));
        doc.add(new StoredField(FIELD_CHANNEL_NAME, getChannel().getName()));
        doc.add(new StoredField(FIELD_CHANNEL_URL, getChannel().getUrl()));
        for (ChannelBaseInner bean : getChannel().getPaths()) {
            doc.add(new LongPoint(FIELD_CHANNEL_PATHS_ID, bean.getId()));
            doc.add(new StoredField(FIELD_CHANNEL_PATHS_ID, bean.getId()));
            doc.add(new StoredField(FIELD_CHANNEL_PATHS_NAME, bean.getName()));
            doc.add(new StoredField(FIELD_CHANNEL_PATHS_URL, bean.getUrl()));
        }
        return doc;
    }

    public static EsArticle of(Article article) {
        EsArticle bean = new EsArticle();
        bean.setId(article.getId());
        bean.setStatus(article.getStatus());
        bean.setEnabled(article.getChannel().getAllowSearch());
        bean.setTitle(article.getTitle());
        bean.setDescription(article.getSeoDescription());

        StringBuilder body = new StringBuilder();
        Optional.ofNullable(article.getSubtitle()).filter(StringUtils::isNotBlank).ifPresent(body::append);
        Optional.ofNullable(article.getFullTitle()).filter(StringUtils::isNotBlank).ifPresent(body::append);
        Optional.ofNullable(article.getSeoDescription()).filter(StringUtils::isNotBlank).ifPresent(body::append);
        article.getImageList().forEach(articleImage -> {
            Optional.ofNullable(articleImage.getName()).filter(StringUtils::isNotBlank).ifPresent(body::append);
            Optional.ofNullable(articleImage.getDescription()).filter(StringUtils::isNotBlank).ifPresent(body::append);
        });
        body.append(article.getPlainText());
        bean.setBody(body.toString());

        bean.setUrl(article.getUrl());
        bean.setPublishDate(article.getPublishDate());
        bean.setAiGenerated(article.getAiGenerated());
        bean.setImage(article.getImage());
        bean.setChannel(ChannelInner.of(article.getChannel()));
        bean.setSite(SiteInner.of(article.getSite()));
        return bean;
    }

    /**
     * ID
     */
    @Id
    private Long id = 0L;
    /**
     * 状态
     */
    private Short status = 0;
    /**
     * 发布日期
     */
    private OffsetDateTime publishDate = OffsetDateTime.now();
    /**
     * 是否含AI生成内容
     */
    private Boolean aiGenerated = false;
    /**
     * 栏目
     */
    private ChannelInner channel = new ChannelInner();

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Short getStatus() {
        return status;
    }

    public void setStatus(Short status) {
        this.status = status;
    }

    public OffsetDateTime getPublishDate() {
        return publishDate;
    }

    public void setPublishDate(OffsetDateTime publishDate) {
        this.publishDate = publishDate;
    }

    public Boolean getAiGenerated() {
        return aiGenerated;
    }

    public void setAiGenerated(Boolean aiGenerated) {
        this.aiGenerated = aiGenerated;
    }

    public ChannelInner getChannel() {
        return channel;
    }

    public void setChannel(ChannelInner channel) {
        this.channel = channel;
    }

    /**
     * 全文检索栏目基础实体类
     */
    @Schema(name = "EsArticle.ChannelBaseInner", description = "全文检索栏目基础实体类")
    public static class ChannelBaseInner implements Anchor, Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        public static ChannelBaseInner of(Channel channel) {
            ChannelBaseInner bean = new ChannelInner();
            bean.setId(channel.getId());
            bean.setName(channel.getName());
            bean.setUrl(channel.getUrl());
            return bean;
        }

        /**
         * ID
         */
        private Long id = 0L;
        /**
         * 名称
         */
        private String name = "";
        /**
         * URL地址
         */
        private String url = "";

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        @Override
        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        @Override
        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }
    }

    /**
     * 全文检索栏目实体类
     */
    @Schema(name = "EsArticle.ChannelInner", description = "全文检索栏目实体类")
    public static class ChannelInner extends ChannelBaseInner {
        @Serial
        private static final long serialVersionUID = 1L;

        public static ChannelInner of(Channel channel) {
            ChannelInner bean = new ChannelInner();
            bean.setId(channel.getId());
            bean.setName(channel.getName());
            bean.setUrl(channel.getUrl());
            channel.getPaths().forEach(it -> bean.getPaths().add(ChannelBaseInner.of(it)));
            return bean;
        }

        /**
         * 栏目层级。从一级栏目到当前栏目的列表
         */
        private List<ChannelBaseInner> paths = new ArrayList<>();

        public List<ChannelBaseInner> getPaths() {
            return paths;
        }

        public void setPaths(List<ChannelBaseInner> paths) {
            this.paths = paths;
        }
    }
}
