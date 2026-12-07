package com.ujcms.cms.ext.domain;

import com.ujcms.cms.ext.domain.generated.GeneratedSurveyItem;
import com.ujcms.cms.ext.domain.generated.GeneratedSurveyOption;

import java.util.ArrayList;
import java.util.List;

/**
 * 调查问卷条目 实体类
 *
 * @author PONY
 */
public class SurveyItem extends GeneratedSurveyItem {

    /**
     * 总票数：本条目各选项得票数之和
     */
    public int getTotal() {
        return getOptions().stream().mapToInt(GeneratedSurveyOption::getCount).sum();
    }

    /**
     * 本条目的选项列表，按排列顺序。问答题（`essay` 为 `true`）没有选项，为空数组
     */
    private List<SurveyOption> options = new ArrayList<>();

    public List<SurveyOption> getOptions() {
        return options;
    }

    public void setOptions(List<SurveyOption> options) {
        this.options = options;
    }
}