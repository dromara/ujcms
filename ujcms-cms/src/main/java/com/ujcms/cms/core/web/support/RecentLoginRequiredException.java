package com.ujcms.cms.core.web.support;

import com.ujcms.common.web.exception.Http403Exception;

/**
 * 敏感操作须先再次验证口令（{@link RecentLogin}）。控制台按异常的类名识别它，弹出口令框，验证后重试原请求。
 *
 * @author PONY
 */
public class RecentLoginRequiredException extends Http403Exception {
    private static final long serialVersionUID = 1L;

    public RecentLoginRequiredException() {
        super("error.recentLoginRequired");
    }
}
