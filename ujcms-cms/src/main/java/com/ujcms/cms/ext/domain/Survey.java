package com.ujcms.cms.ext.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.ext.domain.generated.GeneratedSurvey;
import com.ujcms.common.db.order.OrderEntity;
import com.ujcms.common.web.Views;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 调查问卷 实体类
 *
 * @author PONY
 */
@JsonIgnoreProperties("handler")
public class Survey extends GeneratedSurvey implements OrderEntity {

    /**
     * 状态(0:正常,1:未启用,2:未开始,3:已结束)。按是否启用和开始、结束日期实时计算
     */
    public short getStatus() {
        OffsetDateTime now = OffsetDateTime.now();
        if (Boolean.FALSE.equals(getEnabled())) {
            return STATUS_DISABLED;
        } else if (getStartDate() != null && now.compareTo(getStartDate()) < 0) {
            return STATUS_NOT_STARTED;
        } else if (getEndDate() != null && now.compareTo(getEndDate()) > 0) {
            return STATUS_HAS_ENDED;
        } else {
            return STATUS_NORMAL;
        }
    }

    /**
     * 问卷条目（题目）列表，按排列顺序，每项带自己的选项 `options`。只在问卷详情中返回，问卷列表、分页中没有此字段
     */
    @JsonView(Views.Whole.class)
    private List<SurveyItem> items = new ArrayList<>();

    public List<SurveyItem> getItems() {
        return items;
    }

    public void setItems(List<SurveyItem> items) {
        this.items = items;
    }

    /**
     * 模式：独立访客
     */
    public static final short MODE_COOKIE = 1;
    /**
     * 模式：独立IP
     */
    public static final short MODE_IP = 2;
    /**
     * 模式：独立用户
     */
    public static final short MODE_USER = 3;

    /**
     * 状态：正常
     */
    public static final short STATUS_NORMAL = 0;
    /**
     * 状态：未启用
     */
    public static final short STATUS_DISABLED = 1;
    /**
     * 状态：未开始
     */
    public static final short STATUS_NOT_STARTED = 2;
    /**
     * 状态：已结束
     */
    public static final short STATUS_HAS_ENDED = 3;

    public static final String NOT_FOUND = "Survey not found. ID: ";
}