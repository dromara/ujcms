package com.ujcms.cms.core.web.support;

import com.ujcms.cms.core.support.UrlConstants;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.service.ConfigService;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * URL重写 拦截器。允许用户自定义 /channel、/article、/topic 的动态地址（全局设置的栏目、文章、专题访问地址）：
 * 自定义前缀下的地址转发到默认前缀的同一个路由，默认前缀的地址始终可用。
 *
 * @author PONY
 */
public class UrlRedirectInterceptor implements HandlerInterceptor {
    /**
     * 可选的站点子目录段（第 1 组）
     */
    private static final String SUB_DIR_GROUP = "(/" + UrlConstants.SUB_DIR_SEGMENT_REGEX + ")?";
    /**
     * 前缀之后的部分（第 2 组）：别名或文章路径段（{id} | {id}-{slug} | {slug}，固定链接三形态，docs/spec/permalinks/plan.md D7），
     * 可带 /{page}。与栏目、文章、专题路由的路径变量一致
     */
    private static final String TAIL_GROUP = "(/[\\w-]+(?:/\\d+)?)";

    private final ConfigService configService;

    public UrlRedirectInterceptor(ConfigService configService) {
        this.configService = configService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws ServletException, IOException {
        Config config = configService.getUnique();
        String servletPath = request.getServletPath();
        return !forward(request, response, servletPath, UrlConstants.CHANNEL, config.getChannelUrl())
                && !forward(request, response, servletPath, UrlConstants.ARTICLE, config.getArticleUrl())
                && !forward(request, response, servletPath, UrlConstants.TOPIC, config.getTopicUrl());
    }

    /**
     * 地址为 {@code [/{subDir}]{changed}/{…}[/{page}]} 时，把 {@code changed} 换回 {@code orig} 后转发。
     * 子目录取地址的第一段，不在地址里查找前缀（子目录 {@code news} 以前缀 {@code /n} 开头时，查找会错找到子目录里）
     *
     * @return 已转发
     */
    private static boolean forward(HttpServletRequest request, HttpServletResponse response, String servletPath,
                                   String orig, @Nullable String changed) throws ServletException, IOException {
        if (StringUtils.isBlank(changed) || orig.equals(changed)) {
            return false;
        }
        Matcher matcher = Pattern.compile(SUB_DIR_GROUP + Pattern.quote(changed) + TAIL_GROUP).matcher(servletPath);
        if (!matcher.matches()) {
            return false;
        }
        String subDir = matcher.group(1);
        String to = (subDir != null ? subDir : "") + orig + matcher.group(2);
        request.getRequestDispatcher(to).forward(request, response);
        return true;
    }
}
