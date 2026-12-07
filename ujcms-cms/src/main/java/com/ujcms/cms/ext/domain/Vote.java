package com.ujcms.cms.ext.domain;

import jakarta.validation.Valid;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.ext.domain.generated.GeneratedVote;
import com.ujcms.cms.ext.domain.generated.GeneratedVoteOption;
import com.ujcms.common.db.order.OrderEntity;
import com.ujcms.common.web.Views;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 投票 实体类
 *
 * @author PONY
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties("handler")
public class Vote extends GeneratedVote implements OrderEntity {

    /**
     * 总票数：各选项得票数之和
     */
    public int getTotal() {
        return getOptions().stream().mapToInt(GeneratedVoteOption::getCount).sum();
    }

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
     * 投票选项列表，按排列顺序
     */
    @Valid
    @JsonView(Views.Whole.class)
    private List<VoteOption> options = new ArrayList<>();

    public List<VoteOption> getOptions() {
        return options;
    }

    public void setOptions(List<VoteOption> options) {
        this.options = options;
    }

    public static final String ACTION_TYPE = "Vote";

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

    public static final String NOT_FOUND = "Vote not found. ID: ";
}