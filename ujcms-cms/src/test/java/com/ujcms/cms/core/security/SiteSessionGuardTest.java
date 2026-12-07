package com.ujcms.cms.core.security;

import com.ujcms.cms.core.domain.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 前台网站的会话与账号的登录代次（docs/spec/login-session/plan.md D6）：登录时记下代次，代次加一（改密、结束全部登录）之后
 * 此前建立的会话在下一个请求失效；还没记代次的会话在第一次比对时记上；没有服务器会话的请求（凭预览令牌的）不比对。
 */
class SiteSessionGuardTest {
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final User alice = new User();

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void signedIn(int epoch) {
        alice.setTokenVersion(epoch);
        request.setSession(new MockHttpSession());
        SiteSessionGuard.bind(request, alice);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("alice", null));
    }

    @Test
    void aSessionStaysValidWhileTheEpochIsUnchanged() {
        signedIn(4);

        assertTrue(SiteSessionGuard.isCurrent(request, alice));
        assertEquals(4, request.getSession().getAttribute(SiteSessionGuard.EPOCH_ATTRIBUTE));
    }

    @Test
    void aSessionFromBeforeAPasswordChangeIsInvalidated() {
        signedIn(4);
        MockHttpSession session = (MockHttpSession) request.getSession();
        // 口令改过：登录代次加一
        alice.setTokenVersion(5);

        assertFalse(SiteSessionGuard.isCurrent(request, alice));
        assertTrue(session.isInvalid());
        assertNull(SecurityContextHolder.getContext().getAuthentication(), "这个请求也不再带着登录状态");
    }

    @Test
    void aSessionWithoutAnEpochIsBoundOnFirstSight() {
        // “记住我”自动登录的那个请求、升级之前建立的会话：还没有记过代次
        alice.setTokenVersion(4);
        request.setSession(new MockHttpSession());

        assertTrue(SiteSessionGuard.isCurrent(request, alice));
        assertEquals(4, request.getSession().getAttribute(SiteSessionGuard.EPOCH_ATTRIBUTE));

        alice.setTokenVersion(5);
        assertFalse(SiteSessionGuard.isCurrent(request, alice));
    }

    /**
     * 会话里的登录状态只有用户名。原账号改了用户名或注销之后，那个用户名被别人注册：按用户名取到的是新账号，
     * 两个账号的登录代次又都是 0——原账号留下的会话不能成为新账号的登录
     */
    @Test
    void aSessionDoesNotPassToWhoeverTakesTheUsernameLater() {
        alice.setId(7L);
        signedIn(0);
        MockHttpSession session = (MockHttpSession) request.getSession();
        User newcomer = new User();
        newcomer.setId(99L);
        newcomer.setUsername("alice");
        newcomer.setTokenVersion(0);

        assertFalse(SiteSessionGuard.isCurrent(request, newcomer));
        assertTrue(session.isInvalid());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void aSessionWithoutAnAccountIsBoundOnFirstSight() {
        // 升级之前建立的会话、“记住我”自动登录的那个请求：还没有记过账号
        alice.setId(7L);
        alice.setTokenVersion(4);
        request.setSession(new MockHttpSession());

        assertTrue(SiteSessionGuard.isCurrent(request, alice));
        assertEquals(7L, request.getSession().getAttribute(SiteSessionGuard.USER_ATTRIBUTE));

        User newcomer = new User();
        newcomer.setId(99L);
        newcomer.setTokenVersion(4);
        assertFalse(SiteSessionGuard.isCurrent(request, newcomer));
    }

    @Test
    void aRequestWithoutAServerSessionIsNotChecked() {
        // 凭预览令牌的请求：每个请求各自带令牌，没有会话
        alice.setTokenVersion(4);

        assertTrue(SiteSessionGuard.isCurrent(request, alice));
        assertNull(request.getSession(false), "比对不应当顺手建一个会话");
    }

    @Test
    void bindingNeverCreatesASession() {
        SiteSessionGuard.bind(request, alice);

        assertNull(request.getSession(false));
    }
}
