package com.ujcms.cms.ext.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.ujcms.cms.ext.domain.generated.GeneratedLinkGroup;
import com.ujcms.common.db.order.OrderEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.lang.Nullable;

/**
 * 链接组 实体类
 *
 * @author PONY
 */
public class LinkGroup extends GeneratedLinkGroup implements OrderEntity {
    /**
     * 链接数。只有在查询链接组列表且要求统计时有效（{@code LinkGroupArgs.queryLinkCount()}），其余为 {@code null}
     */
    @Schema(description = "链接数。只在控制台的链接组列表中统计，公开接口不统计，此字段不出现")
    @Nullable
    private Integer linkCount;

    /**
     * 未统计时不输出：链接组也经公开接口（{@code /api/link-group}）返回，不应多出一个恒为 null 的字段
     */
    @Nullable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public Integer getLinkCount() {
        return linkCount;
    }

    public void setLinkCount(@Nullable Integer linkCount) {
        this.linkCount = linkCount;
    }

    /*
     * 种子来历（来源、来源ID、来源散列）只供主题种子导入、导出比对用，不经接口输出：
     * 链接组也经公开接口（/api/link-group）返回，前台用不到它们。编辑时由控制器保留原值（Entities.copy 排除）
     */

    @Nullable
    @JsonIgnore
    @Override
    public String getOrigin() {
        return super.getOrigin();
    }

    @Nullable
    @JsonIgnore
    @Override
    public String getOriginId() {
        return super.getOriginId();
    }

    @Nullable
    @JsonIgnore
    @Override
    public String getOriginHash() {
        return super.getOriginHash();
    }

    /**
     * 类型：文字链接
     */
    public static final short TYPE_TEXT = 1;
    /**
     * 类型：图片链接
     */
    public static final short TYPE_IMAGE = 2;

    public static final String NOT_FOUND = "LinkGroup not found. ID = ";
}
