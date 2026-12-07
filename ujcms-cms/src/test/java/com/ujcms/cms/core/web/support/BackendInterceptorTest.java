package com.ujcms.cms.core.web.support;

import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.security.LoginSessions;
import com.ujcms.cms.core.service.LoginSessionService;
import com.ujcms.cms.core.service.OrgService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.support.Commercial;
import com.ujcms.cms.core.support.Constants;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http401Exception;
import com.ujcms.common.web.exception.Http403Exception;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 后台拦截器。
 * <ul>
 *   <li>只接受控制台会话（docs/spec/login-session/plan.md D4）：匿名请求、应用的令牌一律 401，账号被停用的也是。</li>
 *   <li>默认拒绝（backend-authorization §2）：已登录用户访问没有 {@code @PreAuthorize} 的控制器方法在装配站点上下文之前
 *       即被 403，响应不带处理器身份；方法级、类级、父类方法、接口方法上的注解均算声明（与 Spring Security 的查找策略一致）；
 *       非 {@code @Controller} 处理器（静态资源、框架的 OPTIONS 应答）不在范围内。</li>
 *   <li>敏感操作要在再次验证的窗口之内验证过口令（D9）；定时器自动发出的请求不把闲置到期时间往后推（D8）。</li>
 * </ul>
 */
@ExtendWith(OutputCaptureExtension.class)
class BackendInterceptorTest {
    private final LoginSessionService loginSessionService = mock(LoginSessionService.class);
    private final SiteService siteService = mock(SiteService.class);
    private final OrgService orgService = mock(OrgService.class);
    private final BackendInterceptor interceptor = new BackendInterceptor(loginSessionService, siteService,
            orgService, mock(Props.class));

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
        Contexts.clearCurrentUser();
        Contexts.clearCurrentSite();
    }

    /** 认证过滤器解析出的登录会话和用户，放在请求属性里 */
    private static MockHttpServletRequest requestOf(short type, User user) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        LoginSession session = new LoginSession();
        session.setId(100L);
        session.setType(type);
        LoginSessions.set(request, session, user);
        return request;
    }

    private static MockHttpServletRequest console(User user) {
        return requestOf(LoginSession.TYPE_CONSOLE, user);
    }

    private static User user() {
        User user = new User();
        user.setId(7L);
        user.setUsername("alice");
        return user;
    }

    /** 让请求一路通过，到站点上下文装配完成 */
    private void siteResolves() {
        when(siteService.findFirstByUserIdAndOrgId(any(), any())).thenReturn(new Site());
    }

    /** 账号被锁定、注销、禁用后，手里还没到期的会话立即不能用 */
    @Test
    void aDisabledAccountGets401WithItsStillLiveSession() throws NoSuchMethodException {
        for (short status : new short[]{User.STATUS_LOCKED, User.STATUS_CANCELLED, User.STATUS_UNACTIVATED}) {
            User user = user();
            user.setStatus(status);
            HandlerMethod handler = handlerOf(new MethodSecured(), "list");
            assertThrows(Http401Exception.class, () -> interceptor.preHandle(
                    console(user), new MockHttpServletResponse(), handler));
        }
        verifyNoInteractions(siteService);
    }

    @Test
    void anonymousCallerGets401WhetherOrNotTheHandlerIsAnnotated() throws NoSuchMethodException {
        for (Object bean : new Object[]{new Unsecured(), new MethodSecured()}) {
            HandlerMethod handler = handlerOf(bean, "list");
            assertThrows(Http401Exception.class, () -> interceptor.preHandle(
                    new MockHttpServletRequest(), new MockHttpServletResponse(), handler));
        }
        verifyNoInteractions(siteService);
    }

    /** 小程序、App、前后端分离网站登录得到的令牌不是后台的凭据，不论账号有没有后台角色 */
    @Test
    void anAppSessionIsNotABackendCredential() throws NoSuchMethodException {
        User admin = user();
        admin.setRoleList(java.util.List.of(new com.ujcms.cms.core.domain.Role()));
        HandlerMethod handler = handlerOf(new MethodSecured(), "list");

        assertThrows(Http401Exception.class, () -> interceptor.preHandle(
                requestOf(LoginSession.TYPE_APP, admin), new MockHttpServletResponse(), handler));
        verifyNoInteractions(siteService, loginSessionService);
    }

    @Test
    void signedInCallerIsRejectedBeforeTheSiteContextIsBuilt() throws NoSuchMethodException {
        HandlerMethod handler = handlerOf(new Unsecured(), "list");

        Http403Exception ex = assertThrows(Http403Exception.class, () -> interceptor.preHandle(
                console(user()), new MockHttpServletResponse(), handler));
        assertFalse(ex.getCode().contains("Unsecured"), "response must not name the handler: " + ex.getCode());
        verifyNoInteractions(siteService, orgService);
    }

    // ---- 演示站只读账号 ----

    /**
     * 只读账号的修改请求以专门的异常拒绝：控制台按类名识别这种情况（request.ts 的 DEMO_USER_FORBIDDEN），类名不能随手改。
     * 每个被拒绝的请求在日志里恰好留一行“Demo account write refused”，售前据此数保存被拦的次数。
     * 查看（GET）照常放行；同一个站上的其他账号不受影响，两者都不记这一行。
     */
    @Test
    void theReadOnlyDemoAccountIsRefusedWritesWithItsOwnException(CapturedOutput output) throws Exception {
        siteResolves();
        Props props = new Props();
        props.setDemo(true);
        BackendInterceptor demoSite = new BackendInterceptor(loginSessionService, siteService, orgService, props);
        HandlerMethod handler = handlerOf(new MethodSecured(), "list");
        User demo = user();
        demo.setId((long) Constants.DEMO_USER_ID);

        for (String method : new String[]{"POST", "PUT", "DELETE"}) {
            MockHttpServletRequest write = console(demo);
            write.setMethod(method);
            DemoUserForbiddenException ex = assertThrows(DemoUserForbiddenException.class,
                    () -> demoSite.preHandle(write, new MockHttpServletResponse(), handler));
            assertEquals("error.demoUserForbidden", ex.getCode());
        }
        assertEquals("com.ujcms.cms.core.web.support.DemoUserForbiddenException",
                DemoUserForbiddenException.class.getName());
        assertEquals(3, countLines(output, "Demo account write refused: "));

        MockHttpServletRequest read = console(demo);
        read.setMethod("GET");
        assertTrue(demoSite.preHandle(read, new MockHttpServletResponse(), handler));

        MockHttpServletRequest otherAccount = console(user());
        otherAccount.setMethod("POST");
        assertTrue(demoSite.preHandle(otherAccount, new MockHttpServletResponse(), handler));
        assertEquals(3, countLines(output, "Demo account write refused: "));
    }

    private static long countLines(CapturedOutput output, String needle) {
        return output.getAll().lines().filter(line -> line.contains(needle)).count();
    }

    // ---- 敏感操作的再次验证 ----

    @Test
    void aSensitiveOperationNeedsARecentPasswordCheck() throws NoSuchMethodException {
        siteResolves();
        HandlerMethod handler = handlerOf(new Sensitive(), "resetPassword");

        when(loginSessionService.isRecentlyAuthenticated(any())).thenReturn(false);
        assertThrows(RecentLoginRequiredException.class, () -> interceptor.preHandle(
                console(user()), new MockHttpServletResponse(), handler));
        // 被挡回的请求不算一次操作，也不装配上下文
        verify(loginSessionService, never()).touch(any(), any());
        verifyNoInteractions(siteService);

        when(loginSessionService.isRecentlyAuthenticated(any())).thenReturn(true);
        assertTrue(interceptor.preHandle(console(user()), new MockHttpServletResponse(), handler));
    }

    /** 站点请求头写的不是数字：调用方的错误（400），不是服务器错误 */
    @Test
    void aSiteHeaderThatIsNotANumberIsABadRequest() throws NoSuchMethodException {
        MockHttpServletRequest request = console(user());
        request.addHeader(BackendInterceptor.BACKEND_SITE_HEADER, "1 or 1=1");
        HandlerMethod handler = handlerOf(new MethodSecured(), "list");

        assertThrows(Http400Exception.class,
                () -> interceptor.preHandle(request, new MockHttpServletResponse(), handler));
        verifyNoInteractions(siteService);
    }

    @Test
    void anOrdinaryOperationIsNotAskedToConfirm() throws NoSuchMethodException {
        siteResolves();

        assertTrue(interceptor.preHandle(console(user()), new MockHttpServletResponse(),
                handlerOf(new MethodSecured(), "list")));
        verify(loginSessionService, never()).isRecentlyAuthenticated(any());
    }

    @Test
    void theStepUpAnnotationCountsOnTheMethodOrTheClass() throws NoSuchMethodException {
        assertTrue(BackendInterceptor.isRecentLoginRequired(handlerOf(new Sensitive(), "resetPassword")));
        assertTrue(BackendInterceptor.isRecentLoginRequired(handlerOf(new SensitiveClass(), "list")));
        assertFalse(BackendInterceptor.isRecentLoginRequired(handlerOf(new MethodSecured(), "list")));
        assertFalse(BackendInterceptor.isRecentLoginRequired(new ResourceHttpRequestHandler()));
    }

    // ---- 闲置超时：操作把到期时间往后推，定时请求不推 ----

    @Test
    void anOperationSlidesTheIdleDeadline() throws NoSuchMethodException {
        siteResolves();
        MockHttpServletRequest request = console(user());

        interceptor.preHandle(request, new MockHttpServletResponse(), handlerOf(new MethodSecured(), "list"));

        verify(loginSessionService).touch(eq(LoginSessions.session(request)), any());
    }

    @Test
    void aTimerDrivenRequestDoesNotSlideTheIdleDeadline() throws NoSuchMethodException {
        siteResolves();

        assertTrue(interceptor.preHandle(console(user()), new MockHttpServletResponse(),
                handlerOf(new Polled(), "unreadCount")));
        verify(loginSessionService, never()).touch(any(), any());
        assertTrue(BackendInterceptor.isBackground(handlerOf(new PolledClass(), "list")));
    }

    @Test
    void aRequestTheConsoleDeclaresAsTimerDrivenDoesNotSlideEither() throws NoSuchMethodException {
        // 与用户操作共用的接口（如列表）：定时刷新的那一次请求由控制台带请求头声明
        siteResolves();
        MockHttpServletRequest request = console(user());
        request.addHeader(BackendInterceptor.BACKGROUND_HEADER, "1");

        assertTrue(interceptor.preHandle(request, new MockHttpServletResponse(),
                handlerOf(new MethodSecured(), "list")));
        verify(loginSessionService, never()).touch(any(), any());
    }

    @Test
    void aFailedTouchDoesNotFailTheRequest() throws NoSuchMethodException {
        siteResolves();
        org.mockito.Mockito.doThrow(new org.springframework.dao.QueryTimeoutException("db busy"))
                .when(loginSessionService).touch(any(), any());

        assertTrue(interceptor.preHandle(console(user()), new MockHttpServletResponse(),
                handlerOf(new MethodSecured(), "list")));
    }

    @Test
    void annotationAnywhereInTheTypeHierarchyCounts() throws NoSuchMethodException {
        assertFalse(BackendInterceptor.isSecured(handlerOf(new Unsecured(), "list")));
        assertTrue(BackendInterceptor.isSecured(handlerOf(new MethodSecured(), "list")));
        assertTrue(BackendInterceptor.isSecured(handlerOf(new ClassSecured(), "list")));
        assertTrue(BackendInterceptor.isSecured(handlerOf(new InheritedSecured(), "list")));
        assertTrue(BackendInterceptor.isSecured(handlerOf(new InterfaceSecured(), "list")));
    }

    @Test
    void nonControllerHandlersAreOutOfScope() throws NoSuchMethodException {
        assertTrue(BackendInterceptor.isSecured(new ResourceHttpRequestHandler()));
        assertTrue(BackendInterceptor.isSecured(handlerOf(new NotAController(), "list")));
    }

    // ---- 版本门：留在 core 的接口只对未解锁的商业权限码开放时，全部功能权限 * 也调用不了 ----

    private static void setTier(int tier) throws ReflectiveOperationException {
        java.lang.reflect.Field field = Commercial.class.getDeclaredField("tier");
        field.setAccessible(true);
        field.setInt(null, tier);
    }

    @Test
    void aHandlerNamingOnlyTierLockedAuthoritiesIsLockedBelowThatTier() throws ReflectiveOperationException {
        int saved = Commercial.getTier();
        try {
            setTier(1);
            // 标准版的权限码，基础版里锁住；同一表达式里再有别的标准版权限码也一样
            assertTrue(BackendInterceptor.isTierLocked(handlerOf(new TierLocked(), "greyOnly")));
            assertTrue(BackendInterceptor.isTierLocked(handlerOf(new TierLocked(), "twoLocked")));
            // 有一个各版本共用的权限码就不算锁住；backend、只写 * 的维护接口、没有注解的处理器都不在此列
            assertFalse(BackendInterceptor.isTierLocked(handlerOf(new TierLocked(), "mixed")));
            assertFalse(BackendInterceptor.isTierLocked(handlerOf(new TierLocked(), "allOnly")));
            assertFalse(BackendInterceptor.isTierLocked(handlerOf(new MethodSecured(), "list")));
            assertFalse(BackendInterceptor.isTierLocked(handlerOf(new Unsecured(), "list")));
            assertFalse(BackendInterceptor.isTierLocked(new ResourceHttpRequestHandler()));
            // 基础版的权限码在基础版里已解锁
            assertFalse(BackendInterceptor.isTierLocked(handlerOf(new TierLocked(), "tierOne")));
            // 类上的注解同样算
            assertTrue(BackendInterceptor.isTierLocked(handlerOf(new TierLockedClass(), "list")));
            setTier(2);
            assertFalse(BackendInterceptor.isTierLocked(handlerOf(new TierLocked(), "greyOnly")));
            assertFalse(BackendInterceptor.isTierLocked(handlerOf(new TierLockedClass(), "list")));
        } finally {
            setTier(saved);
        }
    }

    /** 曾经：ID 为 1 的超级管理员和开启了“全部功能权限”的角色凭 * 直接调用接口，能用上当前版本不包含的功能 */
    @Test
    void theAllAuthorityDoesNotOpenATierLockedHandler() throws ReflectiveOperationException {
        int saved = Commercial.getTier();
        try {
            setTier(1);
            HandlerMethod handler = handlerOf(new TierLocked(), "greyOnly");

            assertThrows(Http403Exception.class, () -> interceptor.preHandle(
                    console(user()), new MockHttpServletResponse(), handler));
            verifyNoInteractions(siteService);
        } finally {
            setTier(saved);
        }
    }

    @RestController
    public static class TierLocked {
        @GetMapping("grey")
        @PreAuthorize("hasAnyAuthority('config:grey:update','*')")
        public void greyOnly() {
        }

        @GetMapping("two")
        @PreAuthorize("hasAnyAuthority('config:ai:update','siteSettings:ai:update','*')")
        public void twoLocked() {
        }

        @GetMapping("mixed")
        @PreAuthorize("hasAnyAuthority('theme:list','pageRegion:show','*')")
        public void mixed() {
        }

        @GetMapping("all")
        @PreAuthorize("hasAnyAuthority('*')")
        public void allOnly() {
        }

        @GetMapping("t1")
        @PreAuthorize("hasAnyAuthority('importData:show','*')")
        public void tierOne() {
        }
    }

    @RestController
    @PreAuthorize("hasAnyAuthority('config:grey:update','*')")
    public static class TierLockedClass {
        @GetMapping("list")
        public void list() {
        }
    }

    @RestController
    public static class Sensitive {
        @GetMapping("password")
        @PreAuthorize("hasAnyAuthority('user:password','*')")
        @RecentLogin
        public void resetPassword() {
        }
    }

    @RestController
    @PreAuthorize("hasAnyAuthority('backend','*')")
    @RecentLogin
    public static class SensitiveClass {
        @GetMapping("list")
        public void list() {
        }
    }

    @RestController
    public static class Polled {
        @GetMapping("unread-count")
        @PreAuthorize("hasAnyAuthority('backend','*')")
        @BackgroundRequest
        public void unreadCount() {
        }
    }

    @RestController
    @PreAuthorize("hasAnyAuthority('backend','*')")
    @BackgroundRequest
    public static class PolledClass {
        @GetMapping("list")
        public void list() {
        }
    }

    private static HandlerMethod handlerOf(Object bean, String name) throws NoSuchMethodException {
        Method method = bean.getClass().getMethod(name);
        return new HandlerMethod(bean, method);
    }

    @RestController
    public static class Unsecured {
        @GetMapping("list")
        public void list() {
        }
    }

    @RestController
    public static class MethodSecured {
        @GetMapping("list")
        @PreAuthorize("hasAnyAuthority('backend','*')")
        public void list() {
        }
    }

    @RestController
    @PreAuthorize("hasAnyAuthority('backend','*')")
    public static class ClassSecured {
        @GetMapping("list")
        public void list() {
        }
    }

    @RestController
    public static class InheritedSecured extends MethodSecured {
    }

    /** 注解声明在接口方法上，实现类覆盖时未重复书写：Spring Security 照样生效，这里也必须算作已声明 */
    public interface SecuredContract {
        @GetMapping("list")
        @PreAuthorize("hasAnyAuthority('backend','*')")
        void list();
    }

    @RestController
    public static class InterfaceSecured implements SecuredContract {
        @Override
        public void list() {
        }
    }

    /** 框架自动应答 OPTIONS 的 HttpOptionsHandler 一类：有处理方法、不是控制器 */
    public static class NotAController {
        public void list() {
        }
    }
}
