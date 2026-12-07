package com.ujcms.cms.core.web.support;

import com.ujcms.cms.core.support.Contexts;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 请求结束时清掉 {@link Contexts} 的全部线程变量。前台、前台接口、后台拦截器各自清掉自己置的，但带点的前台路由
 * （站点地图、robots.txt、llms.txt、IndexNow 密钥文件）不经过前台拦截器——它为了静态文件不处理带点的地址——
 * 这些路由解析站点时置了当前站点，没有谁清掉：线程回到线程池，下一个请求在站点确定之前出错时，错误页用的是上一个请求的站点。
 * 排在最前（最后一个回调 {@code afterCompletion}），不排除任何地址
 *
 * @author PONY
 */
public class ContextsCleanupInterceptor implements HandlerInterceptor {
    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                @Nullable Exception ex) {
        Contexts.clearAll();
    }
}
