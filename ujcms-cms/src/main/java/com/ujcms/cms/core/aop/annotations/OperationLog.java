package com.ujcms.cms.core.aop.annotations;

import com.ujcms.cms.core.aop.enums.OperationType;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 操作日志注解
 *
 * @author PONY
 */
@Target({ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface OperationLog {
    /**
     * 模块
     */
    String module();

    /**
     * 操作
     */
    String operation();

    /**
     * 类型
     */
    OperationType type() default OperationType.OTHER;

    /**
     * 是否记录请求体和响应体。内容里有密钥或私人内容的（短信、邮件、存储点、验证码、第三方登录、AI 服务商、
     * 微信公众号的设置，带推送令牌的站点 GEO 设置，私信）设为 {@code false}：日志只记谁在什么时候做了这个操作、
     * 成功与否，不记内容。
     * <p>
     * 记录请求体的操作，其中的口令（名字以 {@code password} 结尾的字段，修改密码、重置密码、批量录入的初始密码）
     * 一律遮盖，请求体类型上 {@link OperationLogMask} 列出的个人信息只留首尾几位：这类操作仍要记下对谁做了什么
     */
    boolean body() default true;
}
