package com.ujcms.cms.core.service;

import com.github.pagehelper.page.PageMethod;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.domain.UserTotp;
import com.ujcms.cms.core.listener.UserDeleteListener;
import com.ujcms.cms.core.mapper.UserTotpMapper;
import com.ujcms.cms.core.security.SecretReencryptor;
import com.ujcms.common.security.Totp;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 用户动态口令 Service：登记、核对、重置（docs/spec/two-factor-login/plan.md “TOTP”）。
 * <p>
 * 登记分两步：先生成密钥交给用户扫码（{@link #begin}），用户输对一次口令才算登记完成（{@link #check} 里完成）。
 * 没有确认的密钥不能用来登录，每次重新开始登记都换一个新的：已经给出去的二维码随之作废，
 * 不会出现“两个人扫了同一个二维码”而互不知情。
 * <p>
 * 核对通过的时间步记在库里，同一个口令、以及更早的口令不再接受；记录用的是带条件的更新，
 * 同时提交同一个口令的两个请求只有一个通过。
 * <p>
 * 这里的方法不计登录失败次数，也不判断谁可以调用：登录流程经 {@code LoginThrottle#verifyCode} 调用 {@link #check}。
 *
 * @author PONY
 */
@Service
public class UserTotpService implements UserDeleteListener, SecretReencryptor {
    private final UserTotpMapper mapper;

    public UserTotpService(UserTotpMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * 账号是否已经登记了动态口令
     */
    public boolean isEnrolled(Long userId) {
        UserTotp bean = mapper.select(userId);
        return bean != null && bean.isEnrolled();
    }

    /**
     * 这些用户里已经登记了动态口令的
     */
    public Set<Long> enrolledIds(Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(mapper.listEnrolledIds(List.copyOf(userIds)));
    }

    /**
     * 开始登记：生成一个新的密钥，等用户扫码后输入口令确认。此前没有确认的密钥作废
     *
     * @param issuer 验证器 App 里显示的签发者，通常是系统名称
     * @return 密钥和扫码用的地址；账号已经登记完成时返回 {@code null}（要换验证器，先由管理员重置）
     */
    @Nullable
    public Setup begin(User user, String issuer) {
        String secret = Totp.generateSecret();
        // 生成时间精确到秒：确认时用它指明是哪一个密钥，各种数据库保存时间的精度不同，带着小数秒比不出相等
        OffsetDateTime created = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        UserTotp bean = mapper.select(user.getId());
        if (bean == null) {
            bean = new UserTotp();
            bean.setId(user.getId());
            bean.setSecret(secret);
            bean.setCreated(created);
            try {
                mapper.insert(bean);
            } catch (DuplicateKeyException e) {
                // 同时开始的另一个请求先插入了：换成这个请求的密钥（那一行已经登记完成的话下面返回 null）
                if (mapper.replacePending(user.getId(), secret, created) == 0) {
                    return null;
                }
            }
        } else if (bean.isEnrolled() || mapper.replacePending(user.getId(), secret, created) == 0) {
            return null;
        }
        return new Setup(secret, Totp.uri(issuer, user.getUsername(), secret));
    }

    /**
     * 核对口令。已经登记的账号按登记的密钥核对；还没有确认的，这一次核对通过即登记完成
     *
     * @return 口令是否正确。没有开始登记、口令不对、口令所在的时间步已经用过，都返回 {@code false}
     */
    public boolean check(Long userId, @Nullable String code) {
        UserTotp bean = mapper.select(userId);
        if (bean == null) {
            return false;
        }
        long now = OffsetDateTime.now().toEpochSecond();
        Long step = Totp.match(bean.getSecret(), code, now, bean.getLastStep());
        if (step == null) {
            return false;
        }
        if (bean.isEnrolled()) {
            return mapper.advanceStep(userId, step) > 0;
        }
        return mapper.confirm(userId, bean.getCreated(), step, OffsetDateTime.now()) > 0;
    }

    /**
     * 重置：删除账号的密钥。双因子验证的方式是动态口令时，这个账号下一次登录控制台要重新登记
     *
     * @return 是否删除了数据。账号本来就没有登记时为 {@code false}
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean reset(Long userId) {
        return mapper.delete(userId) > 0;
    }

    @Override
    public void preUserDelete(Long userId) {
        mapper.delete(userId);
    }

    @Override
    public String reencryptName() {
        return "动态口令密钥";
    }

    /**
     * 更换 {@code ujcms.data-secret-key} 之后的重新加密（单批，独立事务）：读出时由当前或旧的密钥解开，再用当前密钥写回
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Batch reencryptBatch(long afterId, int size) {
        List<UserTotp> batch = PageMethod.offsetPage(0, size, false).doSelectPage(() -> mapper.listForReencrypt(afterId));
        long maxId = afterId;
        for (UserTotp bean : batch) {
            maxId = Math.max(maxId, bean.getId());
            mapper.updateEncrypted(bean);
        }
        return new Batch(batch.size(), maxId);
    }

    /**
     * 登记用的信息。只在开始登记时给用户看这一次
     *
     * @param secret 密钥（Base32），无法扫码时手工输入
     * @param uri    生成二维码的地址（{@code otpauth://totp/…}）
     */
    public record Setup(String secret, String uri) {
    }
}
