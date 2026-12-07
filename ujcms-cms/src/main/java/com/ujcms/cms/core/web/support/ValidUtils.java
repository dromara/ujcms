package com.ujcms.cms.core.web.support;

import com.ujcms.cms.core.domain.User;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http403Exception;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;
import org.springframework.security.core.GrantedAuthority;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.Set;

/**
 * 校验工具类
 *
 * @author PONY
 */
public final class ValidUtils {
    /**
     * 校验数据的 站点ID 是否和当前 站点ID 一致
     *
     * @param dataSiteId    数据站点ID
     * @param currentSiteId 当前站点ID
     */
    public static void dataInSite(@Nullable Long dataSiteId, Long currentSiteId) {
        if (dataSiteId != null && !dataSiteId.equals(currentSiteId)) {
            throw new Http400Exception(String.format("data site id '%d' not in current site id '%d'", dataSiteId, currentSiteId));
        }
    }

    /**
     * 校验是否有全局数据管理权限
     *
     * @param isGlobal            是否全局数据
     * @param hasGlobalPermission 是否有全局数据权限
     */
    public static void globalPermission(boolean isGlobal, boolean hasGlobalPermission) {
        if (isGlobal && !hasGlobalPermission) {
            throw new Http403Exception("global data forbidden");
        }
    }

    /**
     * 校验用户等级是否低于数据等级
     *
     * @param origRank 数据原等级
     * @param newRank  数据新等级
     * @param userRank 用户等级
     */
    public static void rankPermission(Short origRank, Short newRank, Short userRank) {
        short rank = origRank > newRank ? newRank : origRank;
        if (userRank > rank) {
            throw new Http403Exception(String.format("user rank(%d) below then data rank(%d)", userRank, rank));
        }
    }

    /**
     * 要求当前用户持有某个权限码（或超级权限 {@code *}）。给方法上 {@code @PreAuthorize} 之外、按参数才需要的权限用：
     * 批量新建用户时给了角色，须另有“权限设置”的权限
     */
    public static void requireAuthority(User user, String permission) {
        boolean granted = user.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .anyMatch(authority -> permission.equals(authority) || "*".equals(authority));
        if (!granted) {
            throw new Http403Exception("Permission denied: " + permission);
        }
    }

    /**
     * 按实体上声明的校验注解（{@code @Length}、{@code @NotNull} 等）检查几个属性，不通过时返回 400。
     * 给请求体是实体本身、没有整体加 {@code @Valid} 的写接口用：整体校验会连带检查由服务器填写的属性，这里只查请求能写的那几个。
     * <p>
     * 给了原值时只检查与原值不同的属性：以前存进去、超出现在上限的数据，不改它就不妨碍保存别的属性
     *
     * @param bean       请求中的值
     * @param orig       原值；新增时为 {@code null}，检查全部属性
     * @param properties 属性名
     */
    public static <T> void properties(T bean, @Nullable T orig, String... properties) {
        BeanWrapper beanWrapper = PropertyAccessorFactory.forBeanPropertyAccess(bean);
        BeanWrapper origWrapper = orig != null ? PropertyAccessorFactory.forBeanPropertyAccess(orig) : null;
        for (String property : properties) {
            if (origWrapper != null && Objects.equals(beanWrapper.getPropertyValue(property),
                    origWrapper.getPropertyValue(property))) {
                continue;
            }
            Set<ConstraintViolation<T>> violations = ValidatorHolder.VALIDATOR.validateProperty(bean, property);
            if (!violations.isEmpty()) {
                throw new Http400Exception(property + ": " + violations.iterator().next().getMessage());
            }
        }
    }

    /**
     * 用到时才创建校验器。提示文字只代入注解的参数（如长度上限），不需要表达式语言的实现
     */
    private static final class ValidatorHolder {
        private static final Validator VALIDATOR = Validation.byDefaultProvider().configure()
                .messageInterpolator(new ParameterMessageInterpolator())
                .buildValidatorFactory().getValidator();
    }

    private ValidUtils() {
    }
}
