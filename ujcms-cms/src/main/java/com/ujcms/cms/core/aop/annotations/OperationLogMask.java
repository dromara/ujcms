package com.ujcms.cms.core.aop.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 操作日志里要脱敏的字段。标在请求体的类型上（实体类、参数类），列出字段名；记录请求体时，这些名字的字段不论在哪一层，
 * 值都只留首尾几位（{@link com.ujcms.cms.core.security.PiiMasker#mask}）。
 * <p>
 * 数据库里加密保存的个人信息（手机号、邮箱、证件号、联系地址等）都要列在这里：否则库里是密文，操作日志里却留着明文
 * （{@code OperationLogMaskGuardTest} 按 Mapper 里登记加密的列核对）。名字以 {@code password} 结尾的字段不必列出，
 * 一律整个遮盖。
 *
 * @author PONY
 */
@Target({ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Inherited
public @interface OperationLogMask {
    /**
     * 要脱敏的字段名
     */
    String[] value();
}
