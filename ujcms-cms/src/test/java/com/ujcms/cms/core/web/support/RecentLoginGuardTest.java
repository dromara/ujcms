package com.ujcms.cms.core.web.support;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 敏感操作清单（docs/spec/login-session/plan.md D9）：哪些后台操作要求在再次验证的窗口之内验证过口令。
 * <p>
 * 这些是能把“借用一次已登录的会话”变成长期控制的操作——给别人重置口令、分配角色和权限、建出带口令和角色的账号、
 * 改换验证码的通道和存储点、在网站目录里放文件、生成密钥。只有带了某些内容才敏感的接口（修改用户时改了邮箱、手机号码，
 * 给没有口令的账号设置第一个口令）不标注解，在处理方法里调用 {@code RecentLogins#require}。清单在这里写死：去掉一个 {@link RecentLogin}，或者给不相干的操作加上，都要改这份清单，
 * 也就是要有人明确地做这个决定。新增一个同类的操作（能授出权限、能在网站域名下放脚本）时加上注解并列在这里。
 * 商业模块里的在 {@code CommercialRecentLoginGuardTest}。
 */
class RecentLoginGuardTest {
    private static final String BASE_PACKAGE = "com.ujcms.cms";

    private static final Set<String> EXPECTED = Set.of(
            // 给别人重置口令、分配角色和权限
            "UserController#updatePassword",
            // 重置别人的动态口令：与重置密码一样是替别人重设登录凭据
            "UserController#resetTotp",
            "UserController#updatePermission",
            "UserController#batchUpdateRoles",
            "RoleController#updatePermission",
            // 批量录入：一次建出带着指定口令和角色的账号，与“重置口令 + 分配角色”是同一件事
            "UserController#batchCreate",
            // 验证码走的通道（短信、邮件）：改成自己的服务商账号、自己的邮件服务器，别人找回口令和双因子登录的验证码就到了自己手里
            "GlobalSettingsController#updateSms",
            "GlobalSettingsController#updateEmail",
            // 存储点：模板从哪里读、文件往哪里写
            "GlobalSettingsController#updateUploadStorage",
            "GlobalSettingsController#updateHtmlStorage",
            "GlobalSettingsController#updateTemplateStorage",
            "GlobalSettingsController#updatePackageStorage",
            // 生成密钥
            "HomepageController#generatedKey",
            // 在网站目录里放文件、改文件：HTML 文件
            "WebFileHtmlController#create",
            "WebFileHtmlController#copy",
            "WebFileHtmlController#move",
            "WebFileHtmlController#upload",
            "WebFileHtmlController#uploadZip",
            "WebFileHtmlController#update",
            "WebFileHtmlController#rename",
            // 模板文件
            "WebFileTemplateController#create",
            "WebFileTemplateController#copy",
            "WebFileTemplateController#move",
            "WebFileTemplateController#upload",
            "WebFileTemplateController#uploadZip",
            "WebFileTemplateController#update",
            "WebFileTemplateController#rename",
            "WebFileTemplateController#restoreHistory",
            // 上传目录的文件
            "WebFileUploadController#create",
            "WebFileUploadController#copy",
            "WebFileUploadController#move",
            "WebFileUploadController#upload",
            "WebFileUploadController#uploadZip",
            "WebFileUploadController#update",
            "WebFileUploadController#rename");

    @Test
    void theSensitiveOperationsAreExactlyTheListedOnes() throws ClassNotFoundException {
        assertEquals(new TreeSet<>(EXPECTED), annotated(BASE_PACKAGE, ".commercial."));
    }

    /**
     * 包下标了 {@link RecentLogin} 的处理方法，写成 {@code 类名#方法名}
     *
     * @param excluded 类名里含有这一段的不算（另有测试负责）。为空时不排除
     */
    static Set<String> annotated(String basePackage, String excluded) throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Controller.class));
        Set<String> found = new TreeSet<>();
        for (BeanDefinition definition : scanner.findCandidateComponents(basePackage)) {
            Class<?> type = Class.forName(definition.getBeanClassName());
            // 测试类里用作样例的控制器不算
            if (type.getName().contains("Test$") || (!excluded.isEmpty() && type.getName().contains(excluded))) {
                continue;
            }
            boolean onType = AnnotatedElementUtils.hasAnnotation(type, RecentLogin.class);
            Map<Method, RequestMapping> handlers = MethodIntrospector.selectMethods(type,
                    (MethodIntrospector.MetadataLookup<RequestMapping>) method ->
                            AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class));
            for (Method method : handlers.keySet()) {
                if (onType || AnnotatedElementUtils.hasAnnotation(method, RecentLogin.class)) {
                    found.add(type.getSimpleName() + "#" + method.getName());
                }
            }
        }
        return found;
    }
}
