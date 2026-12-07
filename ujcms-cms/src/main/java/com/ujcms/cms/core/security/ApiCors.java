package com.ujcms.cms.core.security;

import java.io.IOException;
import java.util.List;

import org.apache.commons.lang3.StringUtils;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.DefaultCorsProcessor;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

/**
 * 公开接口的跨域（CORS）支持：让其它来源的网页（独立部署的前端、文档站的在线调试）在浏览器里调用 {@code /api/**}。
 * 由 {@code ujcms.api-cors-allowed-origins} 开启，默认关闭。
 * <ul>
 * <li>只作用于公开接口。{@code /api/backend/**} 和控制台的登录接口 {@code /api/auth/console/**} 不在其中：
 * 它们只供同源的后台界面调用。</li>
 * <li>不允许携带凭据（没有 {@code Access-Control-Allow-Credentials}）。{@code /api/**} 不使用会话，
 * 登录状态只来自 {@code Authorization} 请求头里的令牌，跨域页面只能带上它自己已经持有的令牌。</li>
 * <li>未列入的来源不拒绝请求，只是不返回跨域响应头，由浏览器拦截——与没有开启时完全相同。Spring 默认会以 403 拒绝，
 * 但它靠比较 {@code Origin} 与请求的协议、域名、端口来判断是否跨域：反向代理终结 HTTPS 而程序没有采用
 * {@code X-Forwarded-Proto} 时，站点自己页面发出的同源 POST 也会被当成跨域，开启本功能就会把它们拒掉。</li>
 * </ul>
 *
 * @author PONY
 */
public final class ApiCors {
    /**
     * 公开接口的路径：{@code /api} 之下、第一段不是 {@code backend} 的地址。按解码后的路径匹配。
     */
    static final String PUBLIC_API_PATTERN = "/api/{module:(?!backend$).*}/**";
    /**
     * 控制台的登录接口：只供同源的控制台调用，不在跨域之列
     */
    static final String CONSOLE_AUTH_PATTERN = "/api/auth/console/**";
    /**
     * 预检结果的缓存时间（秒）
     */
    private static final long MAX_AGE = 3600;

    private ApiCors() {
    }

    /**
     * 去掉空白项后的来源列表。为空即没有开启。
     */
    public static List<String> origins(List<String> allowedOrigins) {
        return allowedOrigins.stream().map(StringUtils::trimToEmpty).filter(StringUtils::isNotEmpty).toList();
    }

    /**
     * 创建跨域过滤器。
     *
     * @param allowedOrigins 允许的来源，支持 {@code *} 通配，不能为空
     */
    public static CorsFilter filter(List<String> allowedOrigins) {
        List<String> origins = origins(allowedOrigins);
        if (origins.isEmpty()) {
            throw new IllegalArgumentException("allowedOrigins must not be empty");
        }
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(origins);
        config.addAllowedMethod(CorsConfiguration.ALL);
        config.addAllowedHeader(CorsConfiguration.ALL);
        config.setMaxAge(MAX_AGE);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        // 控制台的登录接口在 /api/auth 之下，却不是公开接口：给它一份不放行任何来源的配置，别的来源的预检在这里就被拒绝。
        // 必须先登记：UrlBasedCorsConfigurationSource 按登记的先后取第一个匹配的路径，不比较哪个更具体
        source.registerCorsConfiguration(CONSOLE_AUTH_PATTERN, new CorsConfiguration());
        source.registerCorsConfiguration(PUBLIC_API_PATTERN, config);
        CorsFilter filter = new CorsFilter(source);
        filter.setCorsProcessor(new LenientCorsProcessor());
        return filter;
    }

    /**
     * 未列入的来源发来的实际请求照常处理、不加跨域响应头；预检请求仍按默认规则拒绝（没有开启时预检也是 403）。
     */
    private static final class LenientCorsProcessor extends DefaultCorsProcessor {
        @Override
        protected boolean handleInternal(ServerHttpRequest request, ServerHttpResponse response,
                                         CorsConfiguration config, boolean preFlightRequest) throws IOException {
            if (!preFlightRequest && checkOrigin(config, request.getHeaders().getOrigin()) == null) {
                return true;
            }
            return super.handleInternal(request, response, config, preFlightRequest);
        }
    }
}
