package com.ujcms.cms.core.domain.generated;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.io.Serial;
import java.io.Serializable;
import java.time.OffsetDateTime;
import lombok.Data;
import org.hibernate.validator.constraints.Length;
import org.jspecify.annotations.Nullable;

/**
 * 登录会话表的字段。与表 {@code ujcms_login_session} 的列一一对应，按列的顺序排列。
 *
 * @author PONY
 */
@Data
public class GeneratedLoginSession implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 数据库表名
     */
    public static final String TABLE_NAME = "login_session";

    /**
     * 登录会话ID
     */
    @NotNull
    @Schema(description="登录会话ID")
    private Long id = 0L;

    /**
     * 用户ID
     */
    @NotNull
    @Schema(description="用户ID")
    private Long userId = 0L;

    /**
     * 类型(1:控制台,2:应用)
     */
    @NotNull
    @Schema(description="类型(1:控制台,2:应用)")
    private Short type = 1;

    /**
     * 控制台会话凭据的SM3摘要
     */
    @Length(max = 64)
    @Nullable
    @Schema(description="控制台会话凭据的SM3摘要")
    private String tokenHash;

    /**
     * 应用令牌的盐
     */
    @Length(max = 32)
    @Nullable
    @Schema(description="应用令牌的盐")
    private String salt;

    /**
     * 刷新令牌的代次
     */
    @NotNull
    @Schema(description="刷新令牌的代次")
    private Integer generation = 0;

    /**
     * 当前代次的令牌是否已被使用(0:否,1:是)
     */
    @NotNull
    @Schema(description="当前代次的令牌是否已被使用(0:否,1:是)")
    private Boolean acknowledged = true;

    /**
     * 刷新令牌最近一次换代的时间
     */
    @Nullable
    @Schema(description="刷新令牌最近一次换代的时间")
    private OffsetDateTime rotated;

    /**
     * 登录时间
     */
    @NotNull
    @Schema(description="登录时间")
    private OffsetDateTime created = OffsetDateTime.now();

    /**
     * 最近一次验证口令的时间
     */
    @NotNull
    @Schema(description="最近一次验证口令的时间")
    private OffsetDateTime authTime = OffsetDateTime.now();

    /**
     * 最后访问时间
     */
    @NotNull
    @Schema(description="最后访问时间")
    private OffsetDateTime lastAccess = OffsetDateTime.now();

    /**
     * 闲置到期时间
     */
    @NotNull
    @Schema(description="闲置到期时间")
    private OffsetDateTime idleExpires = OffsetDateTime.now();

    /**
     * 闲置超时分钟数(0:按控制台的设置)
     */
    @NotNull
    @Schema(description="闲置超时分钟数(0:按控制台的设置)")
    private Integer idleMinutes = 0;

    /**
     * 到期时间
     */
    @NotNull
    @Schema(description="到期时间")
    private OffsetDateTime expires = OffsetDateTime.now();

    /**
     * 登录IP
     */
    @Length(max = 45)
    @NotNull
    @Schema(description="登录IP")
    private String ip = "";

    /**
     * 最后访问IP
     */
    @Length(max = 45)
    @NotNull
    @Schema(description="最后访问IP")
    private String lastIp = "";

    /**
     * 浏览器或客户端标识
     */
    @Length(max = 255)
    @Nullable
    @Schema(description="浏览器或客户端标识")
    private String userAgent;

    /**
     * 登录方式(password:口令,sms:口令加短信验证码,其它为外部登录的名称)
     */
    @Length(max = 30)
    @NotNull
    @Schema(description="登录方式(password:口令,sms:口令加短信验证码,其它为外部登录的名称)")
    private String method = "password";

    /**
     * 前台登录码的SM3摘要
     */
    @Length(max = 64)
    @Nullable
    @Schema(description="前台登录码的SM3摘要")
    private String handoffHash;

    /**
     * 前台登录码的到期时间
     */
    @Nullable
    @Schema(description="前台登录码的到期时间")
    private OffsetDateTime handoffExpires;

    /**
     * 结束时间
     */
    @Nullable
    @Schema(description="结束时间")
    private OffsetDateTime ended;

    /**
     * 结束原因(0:未结束,1:退出,2:闲置超时,3:到期,4:被新登录顶替,5:管理员强制下线,6:账号的全部登录被结束,7:刷新令牌被重复使用)
     */
    @NotNull
    @Schema(description="结束原因(0:未结束,1:退出,2:闲置超时,3:到期,4:被新登录顶替,5:管理员强制下线,6:账号的全部登录被结束,7:刷新令牌被重复使用)")
    private Short endReason = 0;
}
