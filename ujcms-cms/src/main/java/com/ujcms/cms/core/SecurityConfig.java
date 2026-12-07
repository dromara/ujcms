package com.ujcms.cms.core;

import static com.ujcms.cms.core.support.UrlConstants.API;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import org.apache.commons.lang3.StringUtils;
import org.owasp.html.PolicyFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.boot.web.servlet.server.CookieSameSiteSupplier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import com.ujcms.common.web.Servlets;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.rememberme.JdbcTokenRepositoryImpl;
import org.springframework.security.web.authentication.rememberme.PersistentTokenRepository;
import org.springframework.web.filter.ForwardedHeaderFilter;

import com.ujcms.cms.core.component.CaptchaGuard;
import com.ujcms.cms.core.component.LoginService;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.AdminAccessWindowFilter;
import com.ujcms.cms.core.security.AdminIpWhitelistFilter;
import com.ujcms.cms.core.security.ClientAddressKeepingForwardedHeaderFilter;
import com.ujcms.cms.core.security.ConsoleCookie;
import com.ujcms.cms.core.security.ConsoleOrigin;
import com.ujcms.cms.core.security.ConsoleOriginFilter;
import com.ujcms.cms.core.security.ApiCors;
import com.ujcms.cms.core.security.EncryptedPasswordLoginConfigurer;
import com.ujcms.cms.core.security.HtmlSanitizeService;
import com.ujcms.cms.core.security.LoginSessionAuthenticationFilter;
import com.ujcms.cms.core.security.LoginTokens;
import com.ujcms.cms.core.security.PolicyTier;
import com.ujcms.cms.core.security.PreviewBridgeInjectionFilter;
import com.ujcms.cms.core.security.SecurityHeadersFilter;
import com.ujcms.cms.core.security.ThemeSourceGuardFilter;
import com.ujcms.cms.core.security.UploadSandboxFilter;
import com.ujcms.cms.core.security.AuthenticatedCacheControlFilter;
import com.ujcms.cms.core.security.PreviewAuthFilter;
import com.ujcms.cms.core.security.PreviewTokenService;
import com.ujcms.cms.core.security.UserDetailsServiceImpl;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.InstallService;
import com.ujcms.cms.core.service.LoginLogService;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.service.args.SiteArgs;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.support.SecurityProperties;
import com.ujcms.cms.core.web.support.ExceptionResolver;
import com.ujcms.common.security.Pbkdf2WithHmacSm3PasswordEncoder;
import com.ujcms.common.web.JspDispatcherFilter;

import jakarta.servlet.DispatcherType;

/**
 * 安全配置
 *
 * @author PONY
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {
    @Bean
    @Order(1)
    public SecurityFilterChain backendApiFilterChain(HttpSecurity http, InstallService installService,
                                                     Props props, SecurityProperties securityProperties,
                                                     LoginSessionService loginSessionService,
                                                     UserService userService, LoginTokens loginTokens,
                                                     ConsoleCookie consoleCookie,
                                                     ConsoleOrigin consoleOrigin) throws Exception {
        // 所有 /api 开头的请求都凭登录会话认证（docs/spec/login-session/plan.md D3）：控制台带会话 Cookie，
        // 应用带访问令牌，由 LoginSessionAuthenticationFilter 解析。链级放行（permitAll），/api/backend/** 的登录
        // 校验由 BackendInterceptor + @PreAuthorize 承担。
        // 管理终端 IP 白名单和访问时段另有挂在后台路径上的过滤器；这里各建一个只用来询问的实例：
        // 控制台的会话在 /api/** 的其它接口上同样有效，采信它之前也要问一次。
        LoginSessionAuthenticationFilter loginSessionFilter = new LoginSessionAuthenticationFilter(
                loginSessionService, userService, loginTokens, consoleCookie,
                new AdminIpWhitelistFilter(securityProperties.getAdminIpWhitelist(), props.getIpProxyDepth()),
                new AdminAccessWindowFilter(securityProperties.getAdminAccessWindow()), consoleOrigin,
                props.getIpProxyDepth());
        // 安装端点（install-flow §3/§5）：仅在安装状态非 INSTALLED 时开放，完成翻转后在
        // 过滤链层原子关闭（控制器内另有运行时双重校验 + 一次性令牌门禁，D12）。
        http.securityMatcher(API + "/**")
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(API + "/install/**")
                        .access((authentication, context) ->
                                new AuthorizationDecision(!installService.isInstalled()))
                        .anyRequest().permitAll())
                // 这条链不用 CSRF 令牌：应用的访问令牌放在请求头里，别的网站带不上；控制台的会话 Cookie 只在请求带着
                // 自定义请求头且同源时才被采信，见 LoginSessionAuthenticationFilter
                .csrf(AbstractHttpConfigurer::disable)
                .addFilterBefore(loginSessionFilter, AuthorizationFilter.class)
                // 登录状态都在登录会话里，这条链不建服务器会话
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // SecurityHeadersFilter owns Cache-Control on every response (no-store for /api).
                // Disabling Spring Security's default writer prevents two Cache-Control headers
                // racing each other.
                .headers(headers -> headers.cacheControl(cc -> cc.disable()))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED))
                        // 使用Exception中的message信息
                        .accessDeniedHandler((request, response, ex) -> response.sendError(HttpStatus.FORBIDDEN.value(),
                                ExceptionResolver.getMessage(ex, request))));
        // 公开接口跨域（ujcms.api-cors-allowed-origins，默认关闭）。放在过滤链里而不是 Spring MVC 的跨域映射上：
        // 令牌无效等由过滤链直接给出的 401 / 403 也要带上跨域响应头，否则调用方的页面读不到错误信息。
        List<String> corsOrigins = ApiCors.origins(props.getApiCorsAllowedOrigins());
        if (!corsOrigins.isEmpty()) {
            http.addFilter(ApiCors.filter(corsOrigins));
        }
        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain frontendFilterChain(HttpSecurity http, DataSource dataSource, Props props,
                                                   LoginService loginService, LoginLogService loginLogService,
                                                   SecurityProperties securityProperties,
                                                   PreviewTokenService slotPreviewTokenService,
                                                   UserService userService) throws Exception {
        // 无后缀的请求
        http.authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                // 插槽预览（Phase 7 / §7.0）：?_preview=draft&_ptoken=<令牌> 时据预览令牌置 SecurityContext，
                // 令 FrontendInterceptor 既有草稿门禁通过。位于授权前、上下文加载之后。
                .addFilterBefore(new PreviewAuthFilter(slotPreviewTokenService), AuthorizationFilter.class)
                // 已认证响应一律 no-store（docs/spec/http-cache/plan.md）：SecurityHeadersFilter 先于安全链给前台页
                // 写入 private, max-age=300，此时会话未解析；在 PreviewAuthFilter 之后按真实登录态（表单登录、
                // 记住我、预览令牌）改写，登录态页面既不进共享缓存，也不留在浏览器缓存。
                .addFilterAfter(new AuthenticatedCacheControlFilter(), PreviewAuthFilter.class)
                // 预览桥注入（visual-builder §3）：模板轨道草稿预览响应在 </body> 前注入
                // /_ujcms/preview-bridge.js（协议 v2）。位于 PreviewAuthFilter 之后——仅在预览令牌
                // 已置身份时缓冲并注入；非预览请求零成本跳过。
                .addFilterAfter(new PreviewBridgeInjectionFilter(), AuthorizationFilter.class)
                // 传输安全（Phase 4 / G6）：开启后记住我 Cookie 置 Secure（SameSite 由 CookieSameSiteSupplier 统一处理）
                .rememberMe(rememberMe -> rememberMe.tokenRepository(persistentTokenRepository(dataSource))
                        .useSecureCookie(securityProperties.isHttpsEnabled()))
                // 退出记入登录日志。只有会话里确实有登录状态时才有认证对象：匿名访客提交退出不记
                .logout(logout -> logout.logoutSuccessUrl("/").addLogoutHandler((request, response, authentication) -> {
                    if (authentication != null) {
                        User user = userService.selectByUsername(authentication.getName());
                        if (user != null) {
                            loginLogService.logout(user.getId(),
                                    Servlets.getRemoteAddr(request, props.getIpProxyDepth()));
                        }
                    }
                }))
                // SecurityHeadersFilter owns Cache-Control + Content-Security-Policy on the
                // public site too (browser-private 5-min TTL for anonymous GETs to /, /channel/**,
                // /article/**; shared-cacheable 1 h for sitemap, RSS; no-store everywhere else, and
                // AuthenticatedCacheControlFilter above turns every authenticated response into
                // no-store). Disable Spring's default Cache-Control
                // so the per-route value survives. Likewise disable the frame-options writer:
                // SecurityHeadersFilter sets X-Frame-Options itself (DENY, but SAMEORIGIN for
                // ?_preview=draft so the console live-preview iframe can same-origin-embed the
                // front page). Spring's writer overwrites DENY/SAMEORIGIN unconditionally, so
                // leaving it on would clobber the per-request value back to DENY.
                .headers(headers -> headers.cacheControl(cc -> cc.disable())
                        .frameOptions(frame -> frame.disable()))
                // 使用Exception中的message信息。AccessDeniedHandlerImpl不使用Exception中的message信息会丢失。
                // CSRF 校验失败（会话过期后提交、表单漏了令牌）给访客一句能照做的提示，不显示 Spring Security 的英文原文
                .exceptionHandling(exceptions -> exceptions.accessDeniedHandler((request, response, ex) -> response
                        .sendError(HttpStatus.FORBIDDEN.value(), ex instanceof CsrfException
                                ? Servlets.getMessage(request, "error.csrf")
                                : ExceptionResolver.getMessage(ex, request))))
                .with(new EncryptedPasswordLoginConfigurer<>(props, loginService), Customizer.withDefaults());
        return http.build();
    }

    /**
     * Per-route Cache-Control + Content-Security-Policy header writer plus the per-request CSP
     * nonce that FreeMarker templates consume via {@code ${csp_nonce!''}}. Runs before Spring
     * Security's filter chain so the headers it sets are not clobbered. See
     * {@link SecurityHeadersFilter} for the full route → policy mapping.
     */
    /**
     * 控制台自己的访问地址（{@code ujcms.security.console-origin}，docs/spec/console-origin/plan.md）。没有配置时是一个
     * “所有请求都算控制台地址”的空对象。写法不对时在这里抛出，启动失败：配置错了不能悄悄当作没有配置
     */
    @Bean
    public ConsoleOrigin consoleOrigin(SecurityProperties securityProperties) {
        return ConsoleOrigin.parse(securityProperties.getConsoleOrigin());
    }

    /**
     * 把控制台限制在它自己的访问地址之下，见 {@link ConsoleOriginFilter}。排在管理终端 IP 白名单之前：
     * 前台域名下的后台路径一律 404，不必再问白名单。错误分派同样经过（错误页也要加沙箱）
     */
    @Bean
    public FilterRegistrationBean<ConsoleOriginFilter> consoleOriginFilterRegistration(ConsoleOrigin consoleOrigin) {
        FilterRegistrationBean<ConsoleOriginFilter> reg =
                new FilterRegistrationBean<>(new ConsoleOriginFilter(consoleOrigin));
        reg.setOrder(Ordered.HIGHEST_PRECEDENCE + 40);
        reg.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ERROR);
        reg.addUrlPatterns("/*");
        return reg;
    }

    @Bean
    public FilterRegistrationBean<SecurityHeadersFilter> securityHeadersFilterRegistration(
            SecurityProperties securityProperties, ObjectProvider<CaptchaGuard> captchaGuard,
            ObjectProvider<ConfigService> configService, ConsoleOrigin consoleOrigin,
            ObjectProvider<SiteService> siteService) {
        // 后台 CSP 只放行当前选中的第三方验证码厂商的域名（docs/spec/captcha/plan.md）；ObjectProvider 延迟取用，避免启动期循环依赖
        FilterRegistrationBean<SecurityHeadersFilter> reg = new FilterRegistrationBean<>(
                new SecurityHeadersFilter(securityProperties.isHttpsEnabled(),
                        securityProperties.isServiceWorkerAllowed(), () -> {
                    CaptchaGuard guard = captchaGuard.getIfAvailable();
                    return guard == null ? Map.of() : guard.cspSources();
                }, () -> customPagePrefixes(configService), consoleOrigin, () -> siteOrigins(siteService)));
        reg.setOrder(Ordered.HIGHEST_PRECEDENCE + 100);
        reg.addUrlPatterns("/*");
        return reg;
    }

    /**
     * 各站点前台地址的来源（协议、域名、端口）。控制台有自己的访问地址时，它的内容安全策略要点名允许内嵌这些来源
     * （构建器的预览）。站点表有缓存；库尚未就绪（安装之前）时为空
     */
    private static List<String> siteOrigins(ObjectProvider<SiteService> siteService) {
        try {
            SiteService service = siteService.getIfAvailable();
            if (service == null) {
                return List.of();
            }
            List<String> origins = new ArrayList<>();
            for (Site site : service.selectList(SiteArgs.of())) {
                String origin = Site.originOf(site.getDynamicFullUrl());
                if (origin != null && !origins.contains(origin)) {
                    origins.add(origin);
                }
            }
            return origins;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /**
     * 全局设置里改过的栏目、文章访问地址前缀（http-cache：与 /channel/、/article/ 同样按前台页缓存）。
     * 库尚未就绪（安装之前）时为空
     */
    private static List<String> customPagePrefixes(ObjectProvider<ConfigService> configService) {
        try {
            ConfigService service = configService.getIfAvailable();
            if (service == null) {
                return List.of();
            }
            Config config = service.getUnique();
            List<String> prefixes = new ArrayList<>(2);
            for (String prefix : new String[]{config.getChannelUrl(), config.getArticleUrl()}) {
                if (StringUtils.isNotBlank(prefix)) {
                    prefixes.add(prefix + "/");
                }
            }
            return prefixes;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /**
     * 主题源文件防护：模板存储路径（默认 {@code /themes}）下只放行主题的公开目录与图片，主题包存储路径
     * （默认 {@code /theme-packages}）整体不对外，其余返回 404——否则静态资源处理器会把模板源码、清单乃至
     * 整个主题安装包发给任何访客。排在 {@link SecurityHeadersFilter} 之后，404 响应同样带安全响应头。
     * 存储路径取自全局配置（有二级缓存）；库尚未就绪（安装之前）时按默认路径处理。
     */
    @Bean
    public FilterRegistrationBean<ThemeSourceGuardFilter> themeSourceGuardFilterRegistration(
            ConfigService configService, Props props) {
        ThemeSourceGuardFilter.Roots defaults = new ThemeSourceGuardFilter.Roots("/themes", "/theme-packages");
        FilterRegistrationBean<ThemeSourceGuardFilter> reg = new FilterRegistrationBean<>(
                new ThemeSourceGuardFilter(() -> {
                    try {
                        Config config = configService.getUnique();
                        // 存储点不是本机时同样守卫这个路径：网站目录里可能还留着本机的主题文件
                        return new ThemeSourceGuardFilter.Roots(config.getTemplateStorage().getPath(),
                                config.getPackageStorage().getPath());
                    } catch (RuntimeException e) {
                        return defaults;
                    }
                }, props.getThemePublicDirs()));
        reg.setOrder(Ordered.HIGHEST_PRECEDENCE + 110);
        reg.addUrlPatterns("/*");
        return reg;
    }

    /**
     * 上传目录里的页面类文件（HTML、SVG、XML）在沙箱里打开：它们与控制台同源，不加限制时其中的脚本能借已登录的控制台会话调用后台接口。
     * 路径取自全局配置的上传存储点（存储路径和访问路径，默认都是 {@code /uploads}）和 {@code ujcms.uploads-location}，
     * 见 {@link UploadSandboxFilter}。存储路径在程序目录之外（{@code file:}）而仍由程序发送时，请求地址对应的是访问路径。
     */
    @Bean
    public FilterRegistrationBean<UploadSandboxFilter> uploadSandboxFilterRegistration(
            ConfigService configService, Props props) {
        FilterRegistrationBean<UploadSandboxFilter> reg = new FilterRegistrationBean<>(
                new UploadSandboxFilter(() -> {
                    List<String> roots = new ArrayList<>(3);
                    try {
                        // 存储点不是本机时同样处理这个路径：网站目录里可能还留着本机的上传文件
                        Config.Storage storage = configService.getUnique().getUploadStorage();
                        roots.add(storage.getPath());
                        roots.add(storage.getUrl());
                    } catch (RuntimeException e) {
                        // 库尚未就绪（安装之前）：按默认路径处理
                        roots.add("/uploads");
                    }
                    if (StringUtils.isNotBlank(props.getUploadsLocation())) {
                        roots.add(props.getUploadsLocation());
                    }
                    return roots;
                }));
        reg.setOrder(Ordered.HIGHEST_PRECEDENCE + 120);
        reg.addUrlPatterns("/*");
        return reg;
    }

    /**
     * 传输安全加固（等保三级 传输 / G6 应用侧，Phase 4），仅当 {@code ujcms.security.https-enabled=true} 时注册。
     * 对所有响应 Cookie 置 {@code SameSite=Lax}（涵盖会话与记住我 Cookie）。HSTS 由 {@link SecurityHeadersFilter}
     * 发送，会话 Cookie 的 {@code Secure} 由 {@link #secureSessionCookieInitializer()} 设置，记住我 Cookie 的
     * {@code Secure} 在前台过滤链中按开关设置。真正的传输合规由网关 TLS / 国密 SSL 承担。
     */
    @Bean
    @ConditionalOnProperty(prefix = "ujcms.security", name = "https-enabled", havingValue = "true")
    public CookieSameSiteSupplier httpsCookieSameSiteSupplier() {
        return CookieSameSiteSupplier.ofLax();
    }

    /**
     * 仅当 {@code ujcms.security.https-enabled=true} 时注册：将会话 Cookie 置 {@code Secure}。容器无关
     * （{@link jakarta.servlet.SessionCookieConfig}）。⚠️ 仅适用于确经 HTTPS 提供的站点。
     */
    @Bean
    @ConditionalOnProperty(prefix = "ujcms.security", name = "https-enabled", havingValue = "true")
    public ServletContextInitializer secureSessionCookieInitializer() {
        return servletContext -> servletContext.getSessionCookieConfig().setSecure(true);
    }

    /**
     * {@code server.forward-headers-strategy: framework} 时替换 Spring Boot 注册的 {@link ForwardedHeaderFilter}：
     * 照常按代理传来的请求头识别协议、域名与端口，但访客地址与 {@code X-Forwarded-For} 保持原样，仍由
     * {@code ujcms.ip-proxy-depth} 决定取哪一个地址，见 {@link ClientAddressKeepingForwardedHeaderFilter}。
     * 返回类型须为 {@code FilterRegistrationBean<ForwardedHeaderFilter>}，Spring Boot 才会让出自己的注册
     * （{@code @ConditionalOnMissingFilterBean(ForwardedHeaderFilter.class)}）；顺序与派发类型与之一致。
     */
    @Bean
    @ConditionalOnProperty(name = "server.forward-headers-strategy", havingValue = "framework")
    public FilterRegistrationBean<ForwardedHeaderFilter> clientAddressKeepingForwardedHeaderFilter(
            ServerProperties serverProperties) {
        ForwardedHeaderFilter filter = new ClientAddressKeepingForwardedHeaderFilter();
        filter.setRelativeRedirects(serverProperties.getTomcat().isUseRelativeRedirects());
        FilterRegistrationBean<ForwardedHeaderFilter> reg = new FilterRegistrationBean<>(filter);
        reg.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR);
        reg.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return reg;
    }

    /**
     * 管理终端 IP 白名单过滤器（等保三级 入侵防范 / G5，Phase 3B）。基于存在性（presence-based，D2）：
     * {@code ujcms.security.admin-ip-whitelist} 为空则放行全部；非空时对 {@code /cp/**}、
     * {@code /api/backend/**} 和控制台登录接口 {@code /api/auth/console/**} 校验客户端真实 IP。配置仅在 yaml / {@code level3} Profile，保证误配可自救。
     * 高优先级运行（早于 Spring Security 过滤链），命中拒绝即短路。
     */
    @Bean
    public FilterRegistrationBean<AdminIpWhitelistFilter> adminIpWhitelistFilterRegistration(
            SecurityProperties securityProperties, Props props) {
        AdminIpWhitelistFilter filter = new AdminIpWhitelistFilter(
                securityProperties.getAdminIpWhitelist(), props.getIpProxyDepth());
        FilterRegistrationBean<AdminIpWhitelistFilter> reg = new FilterRegistrationBean<>(filter);
        reg.setOrder(Ordered.HIGHEST_PRECEDENCE + 50);
        reg.addUrlPatterns("/cp/*", "/api/backend/*", "/api/auth/console/*");
        return reg;
    }

    /**
     * 管理终端访问时段限制过滤器（等保三级 访问控制 可选项，Phase 3D）。基于存在性：
     * {@code ujcms.security.admin-access-window} 为空则放行全部；非空时按服务器本地时间对 {@code /cp/**}、
     * {@code /api/backend/**} 和控制台登录接口 {@code /api/auth/console/**} 持续校验。仅 yaml 配置，默认关闭（非高风险项），便于误配自救。
     */
    @Bean
    public FilterRegistrationBean<AdminAccessWindowFilter> adminAccessWindowFilterRegistration(
            SecurityProperties securityProperties) {
        AdminAccessWindowFilter filter = new AdminAccessWindowFilter(securityProperties.getAdminAccessWindow());
        FilterRegistrationBean<AdminAccessWindowFilter> reg = new FilterRegistrationBean<>(filter);
        reg.setOrder(Ordered.HIGHEST_PRECEDENCE + 60);
        reg.addUrlPatterns("/cp/*", "/api/backend/*", "/api/auth/console/*");
        return reg;
    }

    @Bean
    public PasswordEncoder passwordEncoder(Props props) {
        String pepper = props.getPasswordPepper();
        // 迭代次数随配置（ujcms.password-iterations）。存储值自己写明次数：调高之后，已有的值照原来的次数核对，
        // 登录成功时按新的次数重新保存（LoginService 里的 upgradeEncoding）
        Pbkdf2WithHmacSm3PasswordEncoder pbkdf2WithHmacSm3PasswordEncoder = new Pbkdf2WithHmacSm3PasswordEncoder(
                StringUtils.isNotBlank(pepper) ? pepper : "", props.getPasswordIterations());
        String defaultEncoder = "pbkdf2";
        Map<String, PasswordEncoder> encoders = new HashMap<>(16);
        encoders.put(defaultEncoder, pbkdf2WithHmacSm3PasswordEncoder);
        encoders.put("bcrypt", new BCryptPasswordEncoder());
        DelegatingPasswordEncoder delegatingPasswordEncoder = new DelegatingPasswordEncoder(defaultEncoder, encoders);
        // 对于没有设置加密标识的密码，使用默认密码处理器。
        // 默认密码处理器是必须的：没有本地口令的账号（第三方注册、新建时未设口令）口令列为空或旧哨兵值"0"，都没有标识前缀。
        // 默认处理器对这类值答复“不匹配”，不抛异常（Pbkdf2WithHmacSm3PasswordEncoder.matches）。
        delegatingPasswordEncoder.setDefaultPasswordEncoderForMatches(pbkdf2WithHmacSm3PasswordEncoder);
        return delegatingPasswordEncoder;
    }

    @Bean
    public UserDetailsServiceImpl userDetailsService(UserService userService) {
        return new UserDetailsServiceImpl(userService);
    }

    @Bean
    public PersistentTokenRepository persistentTokenRepository(DataSource dataSource) {
        JdbcTokenRepositoryImpl tokenRepository = new JdbcTokenRepositoryImpl();
        tokenRepository.setDataSource(dataSource);
        return tokenRepository;
    }

    /**
     * HTML 过滤器。防止跨站攻击。返回 {@link PolicyTier#RICH}（后台可信编辑者）策略，供注入
     * {@link PolicyFactory} 的既有代码使用。所有分级策略集中维护在 {@link HtmlSanitizeService}。
     */
    @Bean
    public PolicyFactory policyFactory(HtmlSanitizeService htmlSanitizeService) {
        return htmlSanitizeService.getFactory(PolicyTier.RICH);
    }

    /**
     * 拒绝 JSP（{@link JspDispatcherFilter}）。程序不运行 JSP，过滤器总是注册，没有开关：以前的条件（H2 控制台开启时不注册）
     * 让开发环境里的 devtools（它默认开启 H2 控制台）把它关掉，与正式环境不一致。
     */
    @Bean
    public FilterRegistrationBean<JspDispatcherFilter> jspDispatcherFilterRegistrationBean() {
        FilterRegistrationBean<JspDispatcherFilter> reg = new FilterRegistrationBean<>(new JspDispatcherFilter());
        reg.addUrlPatterns("*.jsp", "*.jspx");
        reg.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.FORWARD, DispatcherType.INCLUDE);
        return reg;
    }
}
