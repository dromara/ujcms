package com.ujcms.cms.core.web.support;

import com.ujcms.common.web.exception.Http403Exception;

/**
 * 演示站只读账号的修改操作被拒绝（{@code ujcms.demo=true} 时，ID 为 {@code Constants.DEMO_USER_ID} 的账号只能执行 GET 请求）。
 * <p>
 * 单独一个类：错误答复里的 {@code exception} 是类名，控制台据它识别这种情况并给出“演示账号不能保存”的提示，
 * 不依赖随语言变化的 {@code message}（{@code ujcms-ui-console/src/utils/request.ts}）。类名改动时两处一起改。
 *
 * @author PONY
 */
public class DemoUserForbiddenException extends Http403Exception {
    private static final long serialVersionUID = 1L;

    public DemoUserForbiddenException() {
        super("error.demoUserForbidden");
    }
}
