package com.ujcms.cms.core.security;

import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.common.security.AccountCancelledException;
import com.ujcms.common.security.AccountUnactivatedException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsPasswordService;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

/**
 * Spring Security UserDetailsService 的实现类
 *
 * @author PONY
 */
public class UserDetailsServiceImpl implements UserDetailsService, UserDetailsPasswordService {
    private final UserService userService;

    public UserDetailsServiceImpl(UserService userService) {
        this.userService = userService;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        User user = userService.selectByUsername(username);
        if (user == null) {
            throw new UsernameNotFoundException("Username not found: " + username);
        }
        if (user.isCancelled()) {
            throw new AccountCancelledException(String.format("User has been cancelled: %s(ID: %s)", username, user.getId()));
        }
        if (user.isUnactivated ()) {
            throw new AccountUnactivatedException(String.format("User not activated: %s(ID: %s)", username, user.getId()));
        }
        return user;
    }

    /**
     * 登录成功后升级口令的存储格式（如 {@code {bcrypt}}、不带标识的旧值改为 {@code {pbkdf2}}，
     * 迭代次数低于当前配置的按当前的次数重存），由 Spring Security 调用。
     * {@code newPassword} 已是新格式的存储值，原样保存：交给 {@link UserService#updatePassword} 会被再算一次哈希，
     * 存下的成了“哈希的哈希”，本人从此登录不了。
     */
    @Override
    public UserDetails updatePassword(UserDetails userDetails, String newPassword) {
        if (userDetails instanceof User user) {
            userService.updateEncodedPassword(user, newPassword);
            return userDetails;
        }
        throw new IllegalArgumentException("user not instanceof User:" + userDetails);
    }
}
