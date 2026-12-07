package com.ujcms.cms.core.service.args;

import com.ujcms.common.query.BaseQueryArgs;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * 文章查询参数
 *
 * @author PONY
 */
public class ArticleArgs extends BaseQueryArgs {
    @Nullable
    private Collection<Long> channelAncestorIds;
    @Nullable
    private Collection<Long> orgIds;
    @Nullable
    private Collection<Long> orgRoleIds;
    @Nullable
    private Collection<Long> orgPermIds;
    @Nullable
    private Collection<Long> articleRoleIds;
    @Nullable
    private Collection<Long> articleOrgIds;

    public ArticleArgs channelAncestorId(@Nullable Long channelAncestorId) {
        if (channelAncestorId != null) {
            this.channelAncestorIds = Collections.singleton(channelAncestorId);
        }
        return this;
    }

    public ArticleArgs channelAncestorIds(@Nullable Collection<Long> channelAncestorIds) {
        if (channelAncestorIds != null) {
            this.channelAncestorIds = channelAncestorIds;
        }
        return this;
    }

    public ArticleArgs orgIds(@Nullable Collection<Long> orgIds) {
        if (orgIds != null) {
            this.orgIds = orgIds;
        }
        return this;
    }

    public ArticleArgs orgPermission(Collection<Long> orgRoleIds, Collection<Long> orgPermIds) {
        this.orgRoleIds = orgRoleIds;
        this.orgPermIds = orgPermIds;
        return this;
    }

    public ArticleArgs articlePermission(Collection<Long> articleRoleIds, Collection<Long> articleOrgIds) {
        this.articleRoleIds = articleRoleIds;
        this.articleOrgIds = articleOrgIds;
        return this;
    }

    public ArticleArgs channelId(@Nullable Long channelId) {
        if (channelId != null) {
            queryMap.put("EQ_channelId_Long", channelId);
        }
        return this;
    }

    public ArticleArgs inChannelIds(@Nullable Collection<Long> channelIds) {
        if (CollectionUtils.isNotEmpty(channelIds)) {
            queryMap.put("In_channelId_Long", channelIds);
        }
        return this;
    }

    /**
     * 只取该用户组可以浏览的栏目里的文章（前台浏览权限）。按栏目关联 ujcms_group_access：组与栏目是联合主键，
     * 一篇文章至多连出一行，不会重复
     */
    public ArticleArgs browsableBy(Long groupId) {
        queryMap.put("EQ_channel@GroupAccess@channel-groupId_Long", groupId);
        return this;
    }

    public ArticleArgs siteAncestorId(@Nullable Long siteAncestorId) {
        if (siteAncestorId != null) {
            queryMap.put("EQ_site@SiteTree@descendant-ancestorId_Long", siteAncestorId);
        }
        return this;
    }

    public ArticleArgs siteId(@Nullable Long siteId) {
        if (siteId != null) {
            queryMap.put("EQ_siteId_Long", siteId);
        }
        return this;
    }

    public ArticleArgs tagId(@Nullable Long tagId) {
        if (tagId != null) {
            queryMap.put("EQ_article@ArticleTag-tagId_Long", tagId);
        }
        return this;
    }

    public ArticleArgs userId(@Nullable Long userId) {
        if (userId != null) {
            queryMap.put("EQ_userId_Long", userId);
        }
        return this;
    }

    public ArticleArgs minId(@Nullable Long minId) {
        if (minId != null) {
            queryMap.put("GT_id_Long", minId);
        }
        return this;
    }

    public ArticleArgs gePublishDate(@Nullable OffsetDateTime begin) {
        if (begin != null) {
            queryMap.put("GE_publishDate_DateTime", begin);
        }
        return this;
    }

    /**
     * 发布日期早于（不含）这一刻。只写日期的截止日期先由 {@code Directives#getEndOffsetDateTime} 换成次日零点，
     * 这一天就含在内，与全文检索的 {@code endPublishDate} 相同
     */
    public ArticleArgs ltPublishDate(@Nullable OffsetDateTime end) {
        if (end != null) {
            queryMap.put("LT_publishDate_DateTime", end);
        }
        return this;
    }

    public ArticleArgs isWithImage(@Nullable Boolean isWithImage) {
        if (isWithImage != null) {
            queryMap.put("EQ_withImage_Boolean", isWithImage);
        }
        return this;
    }

    public ArticleArgs q(@Nullable String q) {
        if (StringUtils.isNotBlank(q)) {
            queryMap.put("Contains_0q_@articleExt-title", q);
            queryMap.put("Contains_0q_@articleExt-text", q);
        }
        return this;
    }

    public ArticleArgs containsTitle(@Nullable String title) {
        if (StringUtils.isNotBlank(title)) {
            queryMap.put("Contains_@articleExt-title", title);
        }
        return this;
    }

    public ArticleArgs containText(@Nullable String text) {
        if (StringUtils.isNotBlank(text)) {
            queryMap.put("Contains_@articleExt-text", text);
        }
        return this;
    }

    public ArticleArgs geSticky(@Nullable Short sticky) {
        if (sticky != null) {
            queryMap.put("GE_sticky_Short", sticky);
        }
        return this;
    }

    public ArticleArgs leStickyDate(@Nullable OffsetDateTime stickyDate) {
        if (stickyDate != null) {
            queryMap.put("LE_stickyDate_DateTime", stickyDate);
        }
        return this;
    }

    public ArticleArgs leOnlineDateOrNull(@Nullable OffsetDateTime onlineDate) {
        if (onlineDate != null) {
            queryMap.put("LE_0online_onlineDate_DateTime", onlineDate);
            queryMap.put("IsNull_0online_onlineDate_DateTime", null);
        }
        return this;
    }

    public ArticleArgs leOfflineDate(@Nullable OffsetDateTime offlineDate) {
        if (offlineDate != null) {
            queryMap.put("LE_offlineDate_DateTime", offlineDate);
        }
        return this;
    }

    /**
     * 只在给定的文章里查。空集合视为没有这个条件（与其它条件一致）：要表达“一篇也没有”，请传入一个不存在的ID
     */
    public ArticleArgs inIds(@Nullable Collection<Long> ids) {
        if (CollectionUtils.isNotEmpty(ids)) {
            queryMap.put("In_id_Long", ids);
        }
        return this;
    }

    public ArticleArgs excludeIds(@Nullable Collection<Long> excludeIds) {
        if (CollectionUtils.isNotEmpty(excludeIds)) {
            queryMap.put("NotIn_id_Long", excludeIds);
        }
        return this;
    }

    public ArticleArgs status(@Nullable Collection<Short> status) {
        if (CollectionUtils.isNotEmpty(status)) {
            queryMap.put("In_status_Short", status);
        }
        return this;
    }

    /**
     * 创建时间不早于。会员投稿按人计数的 24 小时窗口（docs/spec/member-contribute/plan.md D10）
     */
    public ArticleArgs geCreated(@Nullable OffsetDateTime created) {
        if (created != null) {
            queryMap.put("GE_created_DateTime", created);
        }
        return this;
    }

    public ArticleArgs inputType(@Nullable Short inputType) {
        if (inputType != null) {
            queryMap.put("EQ_inputType_Short", inputType);
        }
        return this;
    }

    /**
     * 没有流程实例的文章：待审核而未进入审批流程的（会员投稿到无流程栏目，docs/spec/member-contribute/plan.md）
     */
    public ArticleArgs withoutProcessInstance() {
        queryMap.put("IsNull_@articleExt-processInstanceId", null);
        return this;
    }

    public ArticleArgs orderById() {
        queryMap.put("OrderBy", "id");
        return this;
    }

    public static ArticleArgs of() {
        return of(new HashMap<>(16));
    }

    public static ArticleArgs of(Map<String, Object> queryMap) {
        return new ArticleArgs(queryMap);
    }

    private ArticleArgs(Map<String, Object> queryMap) {
        super(queryMap);
    }

    @Nullable
    public Collection<Long> getChannelAncestorIds() {
        return channelAncestorIds;
    }

    @Nullable
    public Collection<Long> getOrgIds() {
        return orgIds;
    }

    public void setChannelAncestorIds(@Nullable Collection<Long> channelAncestorIds) {
        this.channelAncestorIds = channelAncestorIds;
    }

    @Nullable
    public Collection<Long> getOrgRoleIds() {
        return orgRoleIds;
    }

    @Nullable
    public Collection<Long> getOrgPermIds() {
        return orgPermIds;
    }

    @Nullable
    public Collection<Long> getArticleRoleIds() {
        return articleRoleIds;
    }

    @Nullable
    public Collection<Long> getArticleOrgIds() {
        return articleOrgIds;
    }
}
