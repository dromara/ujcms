package com.ujcms.cms.core.security;

import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.UserService;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 登录时升级口令存储格式：Spring Security 交来的已是新格式的存储值，原样保存，不能再算一次哈希。
 */
class UserDetailsServiceImplTest {
    @Test
    void anUpgradedHashIsStoredAsGiven() {
        UserService userService = mock(UserService.class);
        User user = new User();

        new UserDetailsServiceImpl(userService).updatePassword(user, "{pbkdf2}abc");

        verify(userService).updateEncodedPassword(user, "{pbkdf2}abc");
        verify(userService, never()).updatePassword(any(), any(), anyString());
    }
}
