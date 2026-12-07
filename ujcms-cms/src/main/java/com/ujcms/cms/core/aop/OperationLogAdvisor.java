package com.ujcms.cms.core.aop;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.ujcms.cms.core.domain.OperationLog;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.OperationLogService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Constants;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.web.Servlets;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Role;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import com.ujcms.common.web.Responses;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpServletRequest;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.List;
import java.util.Optional;

/**
 * 操作日志通知器。使用 Spring 原生 AOP API 实现，不依赖 aspectjweaver（EPL-2.0 协议，与 GPL 协议不兼容）。
 * <p>
 * 须标注为 {@code ROLE_INFRASTRUCTURE}，否则 {@code InfrastructureAdvisorAutoProxyCreator} 不会应用本通知器。
 * <p>
 * 作为 {@code Advisor} Bean，本类会被自动代理基础设施通过 {@code findAdvisorBeans()} 提前实例化：当
 * {@code @EnableSpringDataWebSupport} 注册的 {@code projectingArgumentResolverBeanPostProcessor} 在 BPP
 * 注册阶段被创建并触发自动代理时，本通知器即被实例化。若其依赖（{@code UserService} 等）以普通方式注入，
 * 就会在 BPP 注册尚未完成时连锁初始化 Service → Mapper → 数据源 → Liquibase，触发大量
 * BeanPostProcessorChecker "not eligible for ... all BeanPostProcessors" 警告。因这些依赖仅在拦截器实际
 * 执行（请求期）才用到，故用 {@link Lazy} 延迟注入，使提前实例化只持有惰性代理，从而消除连锁过早初始化。
 *
 * @author PONY
 */
@Component
@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
public class OperationLogAdvisor extends DefaultPointcutAdvisor {
    private static final long serialVersionUID = 1L;

    public OperationLogAdvisor(@Lazy UserService userService, @Lazy OperationLogService service, @Lazy Props props) {
        super(AnnotationMatchingPointcut.forMethodAnnotation(com.ujcms.cms.core.aop.annotations.OperationLog.class),
                new OperationLogInterceptor(userService, service, props));
    }

    private static class OperationLogInterceptor implements MethodInterceptor {
        private final UserService userService;
        private final OperationLogService service;
        private final Props props;

        OperationLogInterceptor(UserService userService, OperationLogService service, Props props) {
            this.userService = userService;
            this.service = service;
            this.props = props;
        }

        @Override
        @Nullable
        public Object invoke(@NonNull MethodInvocation invocation) throws Throwable {
            Object result;
            try {
                result = invocation.proceed();
            } catch (Exception e) {
                // 异常堆栈记在它自己的字段（详情的“异常堆栈”），响应体只记异常的简短说明
                insertLog(invocation, e.getClass().getName() + ": " + e.getMessage(),
                        ExceptionUtils.getStackTrace(e), OperationLog.STATUS_FAILURE);
                throw e;
            }
            // 以 Responses.failure 返回的（HTTP 200，响应体 status 为 -1）同样是失败，日志状态如实记“失败”
            short status = isFailureBody(result) ? OperationLog.STATUS_FAILURE : OperationLog.STATUS_SUCCESS;
            insertLog(invocation, Constants.MAPPER.writeValueAsString(result), null, status);
            return result;
        }

        static boolean isFailureBody(@Nullable Object result) {
            return result instanceof ResponseEntity<?> entity && entity.getBody() instanceof Responses.Body body
                    && body.getStatus() == Responses.Body.FAILURE;
        }

        private void insertLog(MethodInvocation invocation, String responseEntity, @Nullable String exceptionStack,
                               short status) throws JsonProcessingException {
            OperationLog bean = operationLog(invocation);
            com.ujcms.cms.core.aop.annotations.OperationLog annotation = invocation.getMethod()
                    .getAnnotation(com.ujcms.cms.core.aop.annotations.OperationLog.class);
            // 请求体里脱敏掉的值，响应体和异常信息里同样不留（“手机号 138… 已存在”一类的提示会把它带回来）
            List<String> masked = maskRequestBody(bean, invocation, annotation);
            // 不记内容的操作，成功时也不记响应体（如发出的私信正文）；失败时的异常堆栈照记，便于排查
            boolean keepResponse = annotation == null || annotation.body() || status != OperationLog.STATUS_SUCCESS;
            bean.setResponseEntity(keepResponse ? OperationLogMasker.scrub(responseEntity, masked) : null);
            bean.setExceptionStack(OperationLogMasker.scrub(exceptionStack, masked));
            bean.setStatus(status);
            service.asyncInsert(bean, bean.getExt());
        }

        private OperationLog operationLog(MethodInvocation invocation) throws JsonProcessingException {
            ServletRequestAttributes attributes =
                    (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attributes == null) {
                throw new IllegalStateException("RequestAttributes not exist!");
            }
            HttpServletRequest request = attributes.getRequest();
            User user = Optional.ofNullable(Contexts.findCurrentUser()).orElse(userService.anonymous());

            Method method = invocation.getMethod();
            com.ujcms.cms.core.aop.annotations.OperationLog annotation =
                    method.getAnnotation(com.ujcms.cms.core.aop.annotations.OperationLog.class);

            OperationLog bean = new OperationLog();
            bean.setModule(annotation.module());
            bean.setName(annotation.module() + "." + annotation.operation());
            String deleteSiteName = "site.delete";
            // 删除站点时，必须把日志记录在默认站点上，否则会出现siteId不存在的错误
            if (deleteSiteName.equalsIgnoreCase(bean.getName())) {
                bean.setSiteId(Contexts.getCurrentSite().getConfig().getDefaultSiteId());
            } else {
                bean.setSiteId(Contexts.getCurrentSiteId());
            }
            bean.setType(annotation.type().getType());
            bean.setUserId(user.getId());

            bean.setRequestMethod(request.getMethod());
            bean.setIp(Servlets.getRemoteAddr(request, props.getIpProxyDepth()));
            bean.setAudit(user.isAuditObject());
            bean.setStatus(OperationLog.STATUS_SUCCESS);

            bean.setRequestUrl(request.getRequestURL().toString());
            return bean;
        }

        /**
         * 记下请求体：口令整个遮盖，加密保存的个人信息只留首尾几位（{@link OperationLogMasker}）。不记内容的操作不记请求体
         *
         * @return 被脱敏的原值
         */
        private static List<String> maskRequestBody(
                OperationLog bean, MethodInvocation invocation,
                @Nullable com.ujcms.cms.core.aop.annotations.OperationLog annotation) throws JsonProcessingException {
            if (annotation != null && !annotation.body()) {
                return List.of();
            }
            Object[] args = invocation.getArguments();
            Parameter[] params = invocation.getMethod().getParameters();
            for (int i = 0, len = params.length; i < len; i += 1) {
                if (params[i].isAnnotationPresent(RequestBody.class)) {
                    JsonNode tree = Constants.MAPPER.valueToTree(args[i]);
                    List<String> masked = OperationLogMasker.mask(tree, OperationLogMasker.maskedFields(args[i]));
                    bean.setRequestBody(Constants.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(tree));
                    return masked;
                }
            }
            return List.of();
        }
    }
}
