package com.ujcms.cms.core.service;

import com.github.pagehelper.Page;
import com.github.pagehelper.page.PageMethod;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.LoginSession;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.domain.generated.GeneratedLoginSession;
import com.ujcms.cms.core.listener.UserDeleteListener;
import com.ujcms.cms.core.mapper.LoginSessionMapper;
import com.ujcms.cms.core.security.LoginTokens;
import com.ujcms.cms.core.service.args.LoginSessionArgs;
import com.ujcms.cms.core.support.SecurityProperties;
import com.ujcms.common.db.identifier.SnowflakeSequence;
import com.ujcms.common.query.QueryInfo;
import com.ujcms.common.query.QueryParser;
import com.ujcms.common.security.jwt.JwtProperties;
import com.ujcms.common.web.exception.LogicException;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 登录会话 Service（docs/spec/login-session/plan.md）。
 * <p>
 * 每一次登录在这里开一个会话，每个带凭据的请求在这里取出会话、判断是否仍然有效；闲置超时、到期、退出、
 * 强制下线、刷新令牌换代都是对会话这一行的修改。时间一律截到整秒：库里的 {@code datetime} 没有小数秒，
 * 带小数秒写入再读出的值会与内存里的不相等。
 *
 * @author PONY
 */
@Service
public class LoginSessionService implements UserDeleteListener {
    /**
     * 已结束的会话保留的天数，供会话列表和排查使用，之后由定时任务删除
     */
    static final int RETAIN_DAYS = 30;
    /**
     * 最后访问时间最多隔多久写一次库，秒。闲置超时很短时取闲置时长的十分之一
     */
    static final long TOUCH_INTERVAL_SECONDS = 60;
    private static final int USER_AGENT_MAX = 255;

    private final LoginSessionMapper mapper;
    private final SnowflakeSequence snowflakeSequence;
    private final SecurityProperties securityProperties;
    private final JwtProperties jwtProperties;
    private final ConfigService configService;

    public LoginSessionService(LoginSessionMapper mapper, SnowflakeSequence snowflakeSequence,
                               SecurityProperties securityProperties, JwtProperties jwtProperties,
                               ConfigService configService) {
        this.mapper = mapper;
        this.snowflakeSequence = snowflakeSequence;
        this.securityProperties = securityProperties;
        this.jwtProperties = jwtProperties;
        this.configService = configService;
    }

    // region 开始会话

    /**
     * 开一个控制台会话。凭据是随机数，会话里只存它的摘要；返回值里的凭据只在这一刻存在，要立即写进 Cookie
     *
     * @param method 登录方式，见 {@link LoginSession#METHOD_PASSWORD}
     */
    @Transactional(rollbackFor = Exception.class)
    public Opened openConsole(User user, String method, String ip, @Nullable String userAgent) {
        OffsetDateTime now = now();
        String secret = LoginTokens.newSecret();
        LoginSession bean = newSession(user, LoginSession.TYPE_CONSOLE, method, ip, userAgent, now);
        bean.setTokenHash(LoginTokens.hash(secret));
        // 0：闲置时长随 ujcms.security.console-idle-minutes，改了配置对已登录的会话也生效
        bean.setIdleMinutes(0);
        bean.setIdleExpires(now.plusSeconds(idleSeconds(bean)));
        bean.setExpires(now.plusHours(Math.max(1, securityProperties.getConsoleMaxHours())));
        makeRoom(user.getId(), LoginSession.TYPE_CONSOLE, now);
        mapper.insert(bean);
        return new Opened(bean, secret);
    }

    /**
     * 开一个应用会话（小程序、App、前后端分离网站）
     *
     * @param browser 是否浏览器里的网站。是：闲置时长等于访问令牌的有效期；否：{@code jwt.refreshAuthExpires} 天
     */
    @Transactional(rollbackFor = Exception.class)
    public LoginSession openApp(User user, String method, boolean browser, String ip, @Nullable String userAgent) {
        OffsetDateTime now = now();
        LoginSession bean = newSession(user, LoginSession.TYPE_APP, method, ip, userAgent, now);
        bean.setSalt(LoginTokens.newSalt());
        bean.setGeneration(0);
        // 登录接口返回的这一对令牌还没有被用过：登录的响应丢了，客户端没有刷新令牌可重试，只能重新登录
        bean.setAcknowledged(true);
        int idleMinutes = browser
                ? Math.max(1, jwtProperties.getExpires())
                : Math.max(1, jwtProperties.getRefreshAuthExpires()) * 24 * 60;
        bean.setIdleMinutes(idleMinutes);
        OffsetDateTime expires = now.plusDays(Math.max(1, jwtProperties.getRefreshExpires()));
        bean.setExpires(expires);
        bean.setIdleExpires(min(now.plusMinutes(idleMinutes), expires));
        makeRoom(user.getId(), LoginSession.TYPE_APP, now);
        mapper.insert(bean);
        return bean;
    }

    /**
     * 这个账号还能不能再开一个这种类型的会话（安全设置的“同时登录数”，D10）。不限制、或设置为“结束最早的登录”时总是可以；
     * 设置为“拒绝新的登录”而已达上限时不行。登录流程在记登录成功之前先问这里，拒绝时给出明确的提示
     */
    public boolean admits(Long userId, short type) {
        Config.Security security = configService.getUnique().getSecurity();
        int limit = security.getSessionLimit();
        return limit <= 0 || security.isSessionLimitReplace()
                || mapper.selectLiveByUserId(userId, type, now()).size() < limit;
    }

    /**
     * 安全设置的“同时登录数”。0 为不限制
     */
    public int sessionLimit() {
        return configService.getUnique().getSecurity().getSessionLimit();
    }

    /**
     * 开新会话之前按“同时登录数”腾出位置：设置为“结束最早的登录”时，把最早的几个会话结束掉；
     * 设置为“拒绝新的登录”而已达上限时拒绝（调用方应当先用 {@link #admits} 问过，这里是并发时的最后一道）
     */
    private void makeRoom(Long userId, short type, OffsetDateTime now) {
        Config.Security security = configService.getUnique().getSecurity();
        int limit = security.getSessionLimit();
        if (limit <= 0) {
            return;
        }
        List<LoginSession> live = mapper.selectLiveByUserId(userId, type, now);
        if (live.size() < limit) {
            return;
        }
        if (!security.isSessionLimitReplace()) {
            throw new LogicException("error.sessionLimitReached", String.valueOf(limit));
        }
        // 按登录时间从早到晚：结束到只剩 limit - 1 个，给新会话留一个位置
        for (int i = 0; i <= live.size() - limit; i++) {
            mapper.end(live.get(i).getId(), now, LoginSession.END_REPLACED);
        }
    }

    private LoginSession newSession(User user, short type, String method, String ip, @Nullable String userAgent,
                                    OffsetDateTime now) {
        LoginSession bean = new LoginSession();
        bean.setId(snowflakeSequence.nextId());
        bean.setUserId(user.getId());
        bean.setType(type);
        bean.setMethod(method);
        bean.setCreated(now);
        bean.setAuthTime(now);
        bean.setLastAccess(now);
        bean.setIp(ip);
        bean.setLastIp(ip);
        bean.setUserAgent(cleanUserAgent(userAgent));
        return bean;
    }

    // endregion

    // region 取会话、记访问

    @Nullable
    public LoginSession select(Long id) {
        return mapper.select(id);
    }

    /**
     * 取会话，并把已经过了期限却还没有标记结束的会话标记为结束。调用方用 {@link LoginSession#isDead} 判断能否使用
     *
     * @return 会话。不存在时返回 {@code null}
     */
    @Transactional(rollbackFor = Exception.class)
    @Nullable
    public LoginSession selectChecked(Long id) {
        LoginSession bean = mapper.select(id);
        if (bean == null || bean.getEnded() != null) {
            return bean;
        }
        OffsetDateTime now = now();
        short reason = bean.deadReason(now);
        if (reason != LoginSession.END_NONE) {
            mapper.end(bean.getId(), now, reason);
            bean.setEnded(now);
            bean.setEndReason(reason);
        }
        return bean;
    }

    /**
     * 记一次访问，把闲置到期时间往后推。离上一次写库不到一分钟（闲置时长很短时是它的十分之一）且 IP 没变的不写库
     */
    @Transactional(rollbackFor = Exception.class)
    public void touch(LoginSession bean, String ip) {
        OffsetDateTime now = now();
        long idleSeconds = idleSeconds(bean);
        OffsetDateTime idleExpires = min(now.plusSeconds(idleSeconds), bean.getExpires());
        long interval = Math.max(1, Math.min(TOUCH_INTERVAL_SECONDS, idleSeconds / 10));
        boolean moved = Duration.between(bean.getIdleExpires(), idleExpires).getSeconds() >= interval;
        if (!moved && ip.equals(bean.getLastIp())) {
            return;
        }
        mapper.touch(bean.getId(), now, idleExpires, ip);
        bean.setLastAccess(now);
        bean.setIdleExpires(idleExpires);
        bean.setLastIp(ip);
    }

    /**
     * 会话的闲置时长，秒。控制台会话随配置
     */
    long idleSeconds(LoginSession bean) {
        int minutes = bean.getIdleMinutes() > 0
                ? bean.getIdleMinutes() : Math.max(1, securityProperties.getConsoleIdleMinutes());
        return minutes * 60L;
    }

    /**
     * 记下“刚刚验证过口令”（敏感操作的再次验证，D9）
     */
    @Transactional(rollbackFor = Exception.class)
    public void confirm(LoginSession bean) {
        OffsetDateTime now = now();
        mapper.updateAuthTime(bean.getId(), now);
        bean.setAuthTime(now);
    }

    /**
     * 是否在再次验证的窗口之内。窗口设为 0 时不要求再次验证
     */
    public boolean isRecentlyAuthenticated(LoginSession bean) {
        int minutes = securityProperties.getConfirmWindowMinutes();
        return minutes <= 0 || now().isBefore(bean.getAuthTime().plusMinutes(minutes));
    }

    // endregion

    // region 应用令牌的换代

    /**
     * 当前代次的访问令牌被用了一次：标记这一代已被客户端收到。此后上一代的刷新令牌再提交即视为被盗用
     */
    @Transactional(rollbackFor = Exception.class)
    public void acknowledge(LoginSession bean, int generation) {
        if (Boolean.TRUE.equals(bean.getAcknowledged()) || generation != bean.getGeneration()) {
            return;
        }
        mapper.acknowledge(bean.getId(), generation);
        bean.setAcknowledged(true);
    }

    /**
     * 用刷新令牌换新令牌（D5）。
     * <ul>
     *   <li>提交的是当前这一代：换代，返回下一代。</li>
     *   <li>提交的是上一代，而当前这一代还没有被用过：上一次刷新的响应没有到达客户端，或者有两个请求同时在刷新，
     *       原样返回当前这一代，不换代。</li>
     *   <li>提交的是上一代，当前这一代已经被用过，但换代才过去 {@value #REFRESH_GRACE_SECONDS} 秒之内：同样原样返回。
     *       同一个客户端的几个请求差不多同时发出、带的都是旧令牌，走得快的那个已经换了代、用上了新令牌，走得慢的这时才来刷新；
     *       网关（前后端分离网站的服务端）转发多个标签页的请求时尤其常见。不留这点余地，正常使用的人会被无故踢下线。</li>
     *   <li>其它：这个刷新令牌已经作废却又被提交，说明令牌被复制过。结束会话。</li>
     * </ul>
     * 返回时 {@code bean} 的代次已是应当签发的那一代。
     */
    @Transactional(rollbackFor = Exception.class)
    public RefreshOutcome refresh(LoginSession bean, int presented, String ip) {
        OffsetDateTime now = now();
        int current = bean.getGeneration();
        if (presented == current) {
            OffsetDateTime idleExpires = min(now.plusSeconds(idleSeconds(bean)), bean.getExpires());
            if (mapper.rotate(bean.getId(), current, now, idleExpires, ip) == 1) {
                bean.setGeneration(current + 1);
                bean.setAcknowledged(false);
                bean.setRotated(now);
                bean.setLastAccess(now);
                bean.setIdleExpires(idleExpires);
                bean.setLastIp(ip);
                return RefreshOutcome.ROTATED;
            }
            // 同时刷新的另一个请求先换了代：按库里的最新状态再判断一次
            LoginSession latest = mapper.select(bean.getId());
            if (latest == null || latest.isDead(now)) {
                return RefreshOutcome.ENDED;
            }
            bean.setGeneration(latest.getGeneration());
            bean.setAcknowledged(latest.getAcknowledged());
            bean.setRotated(latest.getRotated());
            current = latest.getGeneration();
        }
        if (presented == current - 1 && (!Boolean.TRUE.equals(bean.getAcknowledged()) || justRotated(bean, now))) {
            return RefreshOutcome.REPEATED;
        }
        mapper.end(bean.getId(), now, LoginSession.END_REUSE);
        bean.setEnded(now);
        bean.setEndReason(LoginSession.END_REUSE);
        return RefreshOutcome.REUSED;
    }

    /**
     * 换代是不是刚刚发生的（{@value #REFRESH_GRACE_SECONDS} 秒之内）
     */
    private static boolean justRotated(LoginSession bean, OffsetDateTime now) {
        OffsetDateTime rotated = bean.getRotated();
        return rotated != null && now.isBefore(rotated.plusSeconds(REFRESH_GRACE_SECONDS));
    }

    /**
     * 换代之后的这段时间里，上一代的刷新令牌再次提交仍原样返回当前这一代。单位：秒。
     * 只需盖住同一个客户端在途的并发请求；放长了，被复制的刷新令牌要晚这么久才会被发现
     */
    static final int REFRESH_GRACE_SECONDS = 10;

    /**
     * 刷新的结果
     */
    public enum RefreshOutcome {
        /**
         * 换了代，签发新一代令牌
         */
        ROTATED,
        /**
         * 没有换代，再签发一次当前这一代（与上一次刷新返回的完全相同）
         */
        REPEATED,
        /**
         * 刷新令牌被重复使用，会话已结束
         */
        REUSED,
        /**
         * 会话在刷新的同时被结束了（如在另一处退出），不能再用
         */
        ENDED
    }

    // endregion

    // region 前台登录码

    /**
     * 为控制台会话取一个前台登录码：随机数，会话里只存摘要，只能用一次。同一个会话再取时，前一个作废
     *
     * @param ttlSeconds 有效期，秒
     * @return 登录码，形如 {@code <会话ID>.<随机数>}
     */
    @Transactional(rollbackFor = Exception.class)
    public String mintHandoff(LoginSession bean, long ttlSeconds) {
        String secret = LoginTokens.newSecret();
        mapper.updateHandoff(bean.getId(), LoginTokens.hash(secret), now().plusSeconds(ttlSeconds));
        return LoginTokens.consoleValue(bean.getId(), secret);
    }

    /**
     * 使用前台登录码。有效时作废它并返回签发它的控制台会话
     *
     * @return 控制台会话。登录码格式不对、不存在、已用过、已过期，或会话已结束时返回 {@code null}
     */
    @Transactional(rollbackFor = Exception.class)
    @Nullable
    public LoginSession consumeHandoff(@Nullable String code) {
        LoginTokens.ConsoleCredential credential = LoginTokens.parseConsole(code);
        if (credential == null) {
            return null;
        }
        OffsetDateTime now = now();
        if (mapper.consumeHandoff(credential.sessionId(), LoginTokens.hash(credential.secret()), now) != 1) {
            return null;
        }
        LoginSession bean = mapper.select(credential.sessionId());
        return bean == null || bean.isDead(now) ? null : bean;
    }

    /**
     * 这个控制台会话是否还在：存在、是控制台会话、属于这个用户、没有结束也没有过期限。前台凭它判断一个由控制台带过来的
     * 前台会话还能不能预览没有发布的内容（{@code PreviewTrust}）
     */
    public boolean isLiveConsole(Long id, Long userId) {
        LoginSession bean = mapper.select(id);
        return bean != null && bean.isConsole() && userId.equals(bean.getUserId()) && !bean.isDead(now());
    }

    // endregion

    // region 结束会话

    /**
     * 结束一个会话。已结束的保持原来的结束原因
     *
     * @return 是否由这一次调用结束
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean end(Long id, short reason) {
        return mapper.end(id, now(), reason) == 1;
    }

    /**
     * 结束一个用户的全部会话
     *
     * @return 结束的会话数
     */
    @Transactional(rollbackFor = Exception.class)
    public int endAll(Long userId, short reason) {
        return mapper.endByUserId(userId, null, now(), reason);
    }

    /**
     * 结束一个用户除指定会话以外的全部会话（“退出其它登录”）
     *
     * @return 结束的会话数
     */
    @Transactional(rollbackFor = Exception.class)
    public int endOthers(Long userId, Long exceptId) {
        return mapper.endByUserId(userId, exceptId, now(), LoginSession.END_LOGOUT);
    }

    /**
     * 一个用户仍然有效的会话，按登录时间从早到晚
     *
     * @param type 会话类型。为空时不限
     */
    public List<LoginSession> listLive(Long userId, @Nullable Short type) {
        return mapper.selectLiveByUserId(userId, type, now());
    }

    /**
     * 仍然有效的会话，分页，带用户（在线会话列表）
     */
    public Page<LoginSession> selectLivePage(LoginSessionArgs args, int page, int pageSize) {
        return PageMethod.startPage(page, pageSize).doSelectPage(() -> {
            QueryInfo queryInfo = QueryParser.parse(args.getQueryMap(), GeneratedLoginSession.TABLE_NAME,
                    "created_desc,id_desc");
            mapper.selectAll(queryInfo, now(), args.getOrgId());
        });
    }

    /**
     * 删除结束或到期超过 {@value #RETAIN_DAYS} 天的会话。由定时任务调用
     *
     * @return 删除的条数
     */
    @Transactional(rollbackFor = Exception.class)
    public int purge() {
        return mapper.deleteEndedBefore(now().minusDays(RETAIN_DAYS));
    }

    @Override
    public void preUserDelete(Long userId) {
        mapper.deleteByUserId(userId);
    }

    // endregion

    /**
     * 开会话的结果
     *
     * @param session 会话
     * @param secret  随机凭据。只在这里出现一次，库里没有
     */
    public record Opened(LoginSession session, String secret) {
    }

    static OffsetDateTime now() {
        return OffsetDateTime.now().withNano(0);
    }

    private static OffsetDateTime min(OffsetDateTime a, OffsetDateTime b) {
        return a.isBefore(b) ? a : b;
    }

    /**
     * 客户端标识只留可见的 ASCII 字符并截到列宽：这是别人提交的任意文本，按字节计长度的数据库里中文会超长
     */
    @Nullable
    static String cleanUserAgent(@Nullable String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return null;
        }
        StringBuilder sb = new StringBuilder(Math.min(userAgent.length(), USER_AGENT_MAX));
        for (int i = 0; i < userAgent.length() && sb.length() < USER_AGENT_MAX; i++) {
            char c = userAgent.charAt(i);
            sb.append(c >= 0x20 && c < 0x7F ? c : '?');
        }
        return sb.toString();
    }
}
