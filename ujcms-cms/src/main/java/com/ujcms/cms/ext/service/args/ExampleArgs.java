package com.ujcms.cms.ext.service.args;

import com.ujcms.common.query.BaseQueryArgs;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Example 查询参数
 *
 * @author Generator
 */
public class ExampleArgs extends BaseQueryArgs {
    private ExampleArgs(Map<String, Object> queryMap) {
        super(queryMap);
    }

    /**
     * 是否启用。前台只给启用的数据
     */
    public ExampleArgs enabled(@Nullable Boolean enabled) {
        if (enabled != null) {
            queryMap.put("EQ_enabled_Boolean", enabled);
        }
        return this;
    }

    public ExampleArgs name(@Nullable String name) {
        if (StringUtils.isNoneBlank(name)) {
            queryMap.put("Contains_name", name);
        }
        return this;
    }

    public static ExampleArgs of() {
        return of(new HashMap<>(16));
    }

    public static ExampleArgs of(Map<String, Object> queryMap) {
        return new ExampleArgs(queryMap);
    }
}