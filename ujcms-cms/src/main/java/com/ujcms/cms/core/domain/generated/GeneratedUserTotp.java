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
 * 用户动态口令表的字段。与表 {@code ujcms_user_totp} 的列一一对应，按列的顺序排列。
 *
 * @author PONY
 */
@Data
public class GeneratedUserTotp implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 数据库表名
     */
    public static final String TABLE_NAME = "user_totp";

    /**
     * 用户ID
     */
    @NotNull
    @Schema(description="用户ID")
    private Long id = 0L;

    /**
     * 密钥(Base32，SM4加密保存)
     */
    @Length(max = 255)
    @NotNull
    @Schema(description="密钥(Base32，SM4加密保存)")
    private String secret = "";

    /**
     * 登记完成时间(为空表示尚未确认)
     */
    @Nullable
    @Schema(description="登记完成时间(为空表示尚未确认)")
    private OffsetDateTime confirmed;

    /**
     * 最近一次核对通过的时间步(防止口令重复使用)
     */
    @NotNull
    @Schema(description="最近一次核对通过的时间步(防止口令重复使用)")
    private Long lastStep = 0L;

    /**
     * 密钥生成时间
     */
    @NotNull
    @Schema(description="密钥生成时间")
    private OffsetDateTime created = OffsetDateTime.now();
}
