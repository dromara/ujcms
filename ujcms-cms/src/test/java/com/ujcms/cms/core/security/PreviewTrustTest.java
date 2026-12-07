package com.ujcms.cms.core.security;

import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.LoginSessionService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 在前台预览没有发布的内容只认控制台担保的身份（docs/spec/security-review-2026-11/plan.md D10）：
 * 登录会话、预览令牌、控制台“前台预览”带过来的会话。前台登录页、“记住我”、第三方登录建立的会话不算——
 * 它们不经过双因子验证，后台账号凭它们在前台只是一名会员。
 */
class PreviewTrustTest {
    private static final long CONSOLE_SESSION = 9001L;

    private final LoginSessionService loginSessionService = mock(LoginSessionService.class);
    private final PreviewTrust trust = new PreviewTrust(loginSessionService);
    private final User alice = new User();
    private final User bob = new User();

    @BeforeEach
    void setUp() {
        alice.setId(7L);
        alice.setUsername("alice");
        bob.setId(8L);
        bob.setUsername("bob");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    /** 前台登录页登录后的请求：有会话，记着登录的账号，没有控制台来历 */
    private MockHttpServletRequest formLogin(User user) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/article/1");
        request.getSession(true);
        SiteSessionGuard.bind(request, user);
        return request;
    }

    @Test
    void aSessionOpenedOnTheSiteLoginPageIsNotVouchedFor() {
        MockHttpServletRequest request = formLogin(alice);

        assertFalse(trust.covers(request, alice));
        // 没有控制台来历，不必查登录会话
        verify(loginSessionService, never()).isLiveConsole(CONSOLE_SESSION, 7L);
    }

    @Test
    void anAnonymousOrSessionlessRequestIsNotVouchedFor() {
        assertFalse(trust.covers(new MockHttpServletRequest("GET", "/"), alice));
    }

    @Test
    void aSessionBroughtOverByTheConsoleIsVouchedForWhileThatConsoleLoginLives() {
        MockHttpServletRequest request = formLogin(alice);
        SiteSessionGuard.bindConsole(request, CONSOLE_SESSION);

        when(loginSessionService.isLiveConsole(CONSOLE_SESSION, 7L)).thenReturn(true);
        assertTrue(trust.covers(request, alice));

        // 控制台退出、超时、被强制下线：带到前台的预览权随之结束，前台会话本身还在
        when(loginSessionService.isLiveConsole(CONSOLE_SESSION, 7L)).thenReturn(false);
        assertFalse(trust.covers(request, alice));
    }

    /**
     * 换会话编号时会话属性原样保留。控制台带来的会话上再从前台登录页登录（同一个账号或别的账号），是一次新的登录，
     * 上一次留下的控制台来历不能跟着过来
     */
    @Test
    void aLaterSignInOnTheSameSessionDropsTheConsoleOrigin() {
        MockHttpServletRequest request = formLogin(alice);
        SiteSessionGuard.bindConsole(request, CONSOLE_SESSION);
        when(loginSessionService.isLiveConsole(CONSOLE_SESSION, 7L)).thenReturn(true);
        when(loginSessionService.isLiveConsole(CONSOLE_SESSION, 8L)).thenReturn(true);

        SiteSessionGuard.bind(request, bob);
        assertFalse(trust.covers(request, bob));

        SiteSessionGuard.bind(request, alice);
        assertFalse(trust.covers(request, alice));
    }

    @Test
    void theConsoleOriginCountsOnlyForTheAccountTheSessionBelongsTo() {
        MockHttpServletRequest request = formLogin(alice);
        SiteSessionGuard.bindConsole(request, CONSOLE_SESSION);
        when(loginSessionService.isLiveConsole(CONSOLE_SESSION, 8L)).thenReturn(true);

        assertFalse(trust.covers(request, bob));
    }

    @Test
    void aLoginSessionOnTheApiChannelIsVouchedFor() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/article/1");
        LoginSessions.set(request, new LoginSession(), alice);

        assertTrue(trust.covers(request, alice));
    }

    /**
     * 预览令牌是控制台签发的。后台账号已经在前台登录页登录时，过滤器不换身份，只把令牌的主人记在请求上：
     * 令牌是当前用户自己的才算数，别人的令牌不能给这个会话加权限
     */
    @Test
    void aPreviewTokenVouchesForItsOwnerOnly() throws Exception {
        PreviewTokenService tokenService = mock(PreviewTokenService.class);
        when(tokenService.verify("token-of-alice")).thenReturn("alice");
        MockHttpServletRequest request = formLogin(alice);
        request.setParameter("_preview", "draft");
        request.setParameter("_ptoken", "token-of-alice");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("alice", null, Collections.emptyList()));

        new PreviewAuthFilter(tokenService).doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

        assertTrue(trust.covers(request, alice));
        assertFalse(trust.covers(request, bob));
    }
}
