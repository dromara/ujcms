package com.ujcms.cms.ext.domain;

import org.jspecify.annotations.Nullable;
import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.ujcms.cms.ext.domain.generated.GeneratedSurveyOption;

/**
 * 调查问卷选项 实体类
 *
 * @author PONY
 */
public class SurveyOption extends GeneratedSurveyOption {

    /**
     * 得票百分比：本选项得票数占本条目总票数（`total`）的百分比，0～100 之间，未取整，如 `33.333333333333336`；条目总票数为 0 时为 `0`
     */
    public double getPercent() {
        int total = getItem().getTotal();
        if (total > 0) {
            return (double) getCount() * 100 / total;
        }
        return 0;
    }

    /**
     * 控制台打开编辑框时载入的票数（只用于保存，不入库、不输出）。保存时按“改后的票数 − 载入时的票数”调整库中的票数，
     * 编辑期间访客新投的票不被覆盖；不传时票数保持库中的值
     */
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @Schema(hidden = true)
    @Nullable
    private transient Integer originalCount;

    @Nullable
    public Integer getOriginalCount() {
        return originalCount;
    }

    public void setOriginalCount(@Nullable Integer originalCount) {
        this.originalCount = originalCount;
    }

    /**
     * 保存时写入的票数：在库中现有的票数上加上操作员的改动
     *
     * @param stored 库中现有的票数
     */
    public int countToSave(int stored) {
        Integer changed = getCount();
        if (originalCount == null || changed == null) {
            return stored;
        }
        return Math.max(0, stored + changed - originalCount);
    }

    @JsonIgnore
    private SurveyItem item = new SurveyItem();

    public SurveyItem getItem() {
        return item;
    }

    public void setItem(SurveyItem item) {
        this.item = item;
    }
}