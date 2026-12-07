package com.ujcms.cms.core.security;

import com.nimbusds.jwt.JWTClaimsSet;
import com.ujcms.cms.core.domain.User;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 插槽预览令牌服务（Phase 7 / §11.2 / §7.0）。控制台预览面板以 iframe 渲染前台时，控制台的会话 Cookie 只随
 * {@code /api} 的请求发送，前台页面的请求不带它；故由已登录的管理员（{@code /api/backend}）签发一枚<b>短时</b>的
 * 预览令牌，作为 {@code ?_preview=draft&_ptoken=} 传入。
 * {@link PreviewAuthFilter} 在前台过滤链校验它并置 {@code SecurityContext}，使
 * {@code FrontendInterceptor} / {@code SlotController} 的既有草稿门禁不改一行即可通过。
 *
 * <p>以 HMAC-SM3 签名，用途密钥与其它短期凭据不同（{@link TokenSigner}），也不是应用的访问令牌：{@code /api} 的
 * 接口不接受它；5 分钟默认 TTL 限定泄漏（Referer / 日志）窗口；令牌只授予前台只读渲染的草稿可见性，不参与任何授权。
 *
 * @author PONY
 */
@Service
public class PreviewTokenService {
    /**
     * 可预览的权限码（任持其一）：与签发端点 {@code CompositionController#previewToken} 的 {@code @PreAuthorize} 同一组。
     */
    public static final List<String> PREVIEW_PERMISSIONS = List.of("pageRegion:show", "theme:list", "*");
    /** 用途：预览。 */
    public static final String PURPOSE = "slot-preview";

    private final TokenSigner tokenSigner;
    private final long ttlSeconds;

    public PreviewTokenService(TokenSigner tokenSigner,
                               @Value("${ujcms.composition.preview-token-ttl-seconds:300}") long ttlSeconds) {
        this.tokenSigner = tokenSigner;
        this.ttlSeconds = ttlSeconds;
    }

    /**
     * 为指定管理员签发预览令牌。
     *
     * @param username 管理员用户名（令牌 subject）
     * @return 令牌值 + 有效期（秒）
     */
    public Token mint(String username) {
        return new Token(tokenSigner.sign(PURPOSE, username, ttlSeconds, Map.of()), ttlSeconds);
    }

    /**
     * 校验预览令牌（签名 + 过期）。以 HMAC-SM3 签名，用途密钥与其它短期凭据不同（{@link TokenSigner}），
     * 别的凭据在这里验签不过。
     *
     * @param token 令牌值
     * @return 通过则返回 subject（用户名）；否则 {@code null}
     */
    @Nullable
    public String verify(@Nullable String token) {
        JWTClaimsSet claims = tokenSigner.verify(PURPOSE, token);
        return claims == null ? null : claims.getSubject();
    }

    /**
     * 用户能否预览（草稿预览、主题预览）：持有 {@link #PREVIEW_PERMISSIONS} 之一。前台会话登录的会员、没有这些权限的
     * 管理员都不能；凭预览令牌进来的身份按令牌主人<b>此刻</b>的权限再判一次，签发后被收回权限的令牌随即失效。
     * 权限取自 {@link User#getAuthorities()}，当前版本未解锁的权限码不算。
     */
    public static boolean canPreview(User user) {
        return user.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .anyMatch(PREVIEW_PERMISSIONS::contains);
    }

    /** 预览令牌签发结果（{@code token} 令牌值，{@code expiresIn} 有效期秒）。 */
    public record Token(String token, long expiresIn) {
    }
}
