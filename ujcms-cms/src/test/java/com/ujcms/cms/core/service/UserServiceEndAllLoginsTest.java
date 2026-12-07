package com.ujcms.cms.core.service;

import com.ujcms.cms.core.component.ContentStatEvictor;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.domain.UserExt;
import com.ujcms.cms.core.mapper.UserExtMapper;
import com.ujcms.cms.core.mapper.UserMapper;
import com.ujcms.cms.core.mapper.UserOpenidMapper;
import com.ujcms.cms.core.mapper.UserOrgMapper;
import com.ujcms.cms.core.mapper.UserRoleMapper;
import com.ujcms.cms.core.support.StaticProps;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.rememberme.PersistentTokenRepository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 结束一个账号在各处的全部登录（docs/spec/login-session/plan.md D6）：控制台会话和应用会话逐个结束，登录代次加一
 * （此前建立的前台会话失效），“记住我”的令牌删除。修改或重置口令必然触发；只升级口令的存储格式不算改口令，不触发。
 */
class UserServiceEndAllLoginsTest {
    private final UserMapper mapper = mock(UserMapper.class);
    private final UserExtMapper extMapper = mock(UserExtMapper.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final LoginSessionService loginSessionService = mock(LoginSessionService.class);
    private final PersistentTokenRepository persistentTokenRepository = mock(PersistentTokenRepository.class);
    private final UserOpenidMapper openidMapper = mock(UserOpenidMapper.class);
    private final UserService service = new UserService(passwordEncoder, null, null, null, mapper, extMapper,
            openidMapper, null, null, null, null, null);
    private final User user = new User();

    @BeforeEach
    void setUp() {
        StaticProps.setDataSecretKey("0123456789abcdef");
        service.setLoginSessionService(loginSessionService);
        service.setPersistentTokenRepository(persistentTokenRepository);
        user.setId(7L);
        user.setUsername("alice");
        user.setPassword("old-hash");
        user.setTokenVersion(4);
        when(passwordEncoder.encode(anyString())).thenReturn("new-hash");
    }

    @AfterEach
    void tearDown() {
        StaticProps.setDataSecretKey(StaticProps.DEFAULT_DATA_SECRET_KEY);
    }

    @Test
    void endingAllLoginsCoversEveryCarrier() {
        service.endAllLogins(user);

        // 控制台会话和应用会话
        verify(loginSessionService).endAll(7L, LoginSession.END_ALL);
        // 前台网站的会话：登录代次在库里加一，内存里的用户对象随之更新
        verify(mapper).increaseTokenVersion(7L);
        assertEquals(5, user.getTokenVersion());
        // “记住我”
        verify(persistentTokenRepository).removeUserTokens("alice");
    }

    @Test
    void changingThePasswordEndsAllLogins() {
        service.updatePassword(user, new UserExt(), "Fresh2026");

        verify(loginSessionService).endAll(7L, LoginSession.END_ALL);
        verify(mapper).increaseTokenVersion(7L);
        verify(persistentTokenRepository).removeUserTokens("alice");
        assertEquals(5, user.getTokenVersion());
    }

    /**
     * 用户名正在改掉的账号：“记住我”的令牌记在原用户名之下，按原用户名删除——原用户名随后可以被别人注册
     */
    @Test
    void aRenamedAccountDropsTheRememberMeTokensOfItsOldName() {
        user.setUsername("alice2");

        service.endAllLogins(user, "alice");

        verify(loginSessionService).endAll(7L, LoginSession.END_ALL);
        verify(mapper).increaseTokenVersion(7L);
        verify(persistentTokenRepository).removeUserTokens("alice");
        verify(persistentTokenRepository, never()).removeUserTokens("alice2");
    }

    /**
     * 删除的账号：用户名随后可以被别人注册，“记住我”的令牌按它删除，否则原浏览器会自动登录成新注册的账号
     */
    @Test
    void deletingAnAccountDropsItsRememberMeTokens() {
        when(mapper.select(7L)).thenReturn(user);
        UserService deleting = new UserService(passwordEncoder, mock(AttachmentService.class), null, null, mapper,
                extMapper, openidMapper, mock(UserRoleMapper.class), mock(UserOrgMapper.class), null, null,
                mock(ContentStatEvictor.class));
        deleting.setPersistentTokenRepository(persistentTokenRepository);
        when(mapper.delete(7L)).thenReturn(1);

        assertEquals(1, deleting.delete(7L));

        verify(persistentTokenRepository).removeUserTokens("alice");
        verify(mapper).delete(7L);
    }

    @Test
    void deletingAMissingAccountTouchesNoTokens() {
        UserService deleting = new UserService(passwordEncoder, mock(AttachmentService.class), null, null, mapper,
                extMapper, openidMapper, mock(UserRoleMapper.class), mock(UserOrgMapper.class), null, null,
                mock(ContentStatEvictor.class));
        deleting.setPersistentTokenRepository(persistentTokenRepository);

        deleting.delete(8L);

        verify(persistentTokenRepository, never()).removeUserTokens(anyString());
    }

    @Test
    void cancellingAnAccountEndsItsLoginsUnderTheOldName() {
        UserService spied = spy(service);
        doNothing().when(spied).update(any(User.class), any(UserExt.class));
        ShortMessageService shortMessageService = mock(ShortMessageService.class);
        spied.setShortMessageService(shortMessageService);
        user.setExt(new UserExt());
        user.setMobile("13800138000");
        user.setEmail("alice@example.com");

        spied.cancel(user);

        // 验证码发送记录中的原手机号、邮箱脱敏（取的是抹除之前的值）
        verify(shortMessageService).maskReceivers("13800138000", "alice@example.com");

        // 用户名已经改成 cancelled_<id>，令牌是按原用户名删除的
        assertEquals(User.STATUS_CANCELLED, user.getStatus());
        verify(persistentTokenRepository).removeUserTokens("alice");
        verify(loginSessionService).endAll(7L, LoginSession.END_ALL);
        verify(mapper).increaseTokenVersion(7L);
        verify(openidMapper).deleteByUserId(7L);
    }

    /**
     * 停用（锁定、改回未激活）的账号：登录一并结束。停用期间这些登录本来就不被承认，但会话还在有效期内，
     * 不结束的话，恢复正常之后停用之前的登录又都活过来
     */
    @Test
    void lockingAnAccountEndsItsLoginsAndUnlockingDoesNot() {
        UserService spied = spy(service);
        doNothing().when(spied).update(any(User.class));

        spied.updateStatus(user, User.STATUS_LOCKED);

        assertEquals(User.STATUS_LOCKED, user.getStatus());
        verify(loginSessionService).endAll(7L, LoginSession.END_ALL);
        verify(persistentTokenRepository).removeUserTokens("alice");

        spied.updateStatus(user, User.STATUS_ENABLED);

        assertEquals(User.STATUS_ENABLED, user.getStatus());
        // 仍然只有锁定时的那一次
        verify(loginSessionService).endAll(7L, LoginSession.END_ALL);
        verify(mapper).increaseTokenVersion(7L);
    }

    /**
     * 登录时按新的参数重存口令：只写口令这一列，并且只在库里的值还是读出时的那个值时才写。迭代次数调高之后每个账号都会
     * 走一遍，整行回写会把读出之后别处改过的资料改回去；口令恰好在这一瞬间被改掉的，还会把旧口令写回去
     */
    @Test
    void upgradingTheStoredFormatWritesOnlyThePasswordColumnOverTheValueItRead() {
        when(mapper.updateEncodedPassword(7L, "old-hash", "re-encoded")).thenReturn(1);

        service.updateEncodedPassword(user, "re-encoded");

        assertEquals("re-encoded", user.getPassword());
        verify(mapper, never()).update(any(User.class));

        // 读出之后口令被别处改掉了：一行也没有更新，内存里的存储值不换
        user.setPassword("stale-hash");
        service.updateEncodedPassword(user, "re-encoded-again");

        assertEquals("stale-hash", user.getPassword());
        verify(mapper).updateEncodedPassword(7L, "stale-hash", "re-encoded-again");
    }

    @Test
    void upgradingTheStoredFormatIsNotAPasswordChange() {
        service.updateEncodedPassword(user, "re-encoded");

        verify(loginSessionService, never()).endAll(anyLong(), anyShort());
        verify(mapper, never()).increaseTokenVersion(anyLong());
        verify(persistentTokenRepository, never()).removeUserTokens(anyString());
        assertEquals(4, user.getTokenVersion());
    }
}
