package com.ujcms.common.freemarker;

import freemarker.ext.beans.ClassMemberAccessPolicy;
import freemarker.ext.beans.DefaultMemberAccessPolicy;
import freemarker.ext.beans.MemberAccessPolicy;
import freemarker.template.Version;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * FreeMarker 成员访问策略。在官方 {@link DefaultMemberAccessPolicy} 的基础上，额外禁止访问一批
 * “能力型”类型（如 {@code ServletContext}、Spring {@code ApplicationContext}、{@code ClassLoader}、
 * Tomcat {@code InstanceManager} 等）的<strong>全部</strong>成员，以及 Servlet 容器自己包里的一切类型。
 *
 * <p>用于防御模板注入（SSTI）提权为远程命令执行（RCE）。后台模板编辑功能允许管理员写入任意 FreeMarker
 * 模板，攻击者可借助 {@code Application}/{@code ServletContext} 取得 Spring 容器与 Tomcat
 * {@code InstanceManager} 的实时引用，进而绕过 {@code ?new}/{@code ?api} 限制实例化任意类执行命令，例如：
 * <pre>
 * [#assign ctx=Application["org.springframework.web.context.WebApplicationContext.ROOT"] /]
 * [#assign sc=ctx.getBean("pathResolver").getServletContext() /]
 * [#assign p=sc.getAttribute("org.apache.tomcat.InstanceManager")
 *         .newInstance("org.springframework.expression.spel.standard.SpelExpressionParser") /]
 * ${p.parseExpression("...").getValue()}
 * </pre>
 * 该利用链上的 {@code getBean}、{@code getServletContext}、{@code getAttribute}、{@code newInstance}、
 * {@code parseExpression}、{@code getValue} 都是普通方法调用，官方策略与 {@code allows_nothing} 均无法拦截。
 * 只要被访问对象是黑名单类型的实例（含子类型），即禁止其一切成员，即可在多个环节阻断该链条。
 *
 * <p>该策略覆盖所有渲染路径（动态渲染、静态化生成及未来新增路径），是阻断 RCE 的核心防线。
 *
 * @author PONY
 */
public class SecureMemberAccessPolicy implements MemberAccessPolicy {
    /**
     * 黑名单类型。只要被访问对象 {@code instanceof} 其中任一类型，即禁止其全部成员。
     * 通过类名加载，类在当前运行环境不存在时（不同 Servlet 容器、可选依赖未引入）自动跳过。
     */
    private static final String[] BLACKLISTED_TYPE_NAMES = {
            // 反射、类加载与进程执行（java.lang.Class 单独处理，见 CLASS_NAME_ONLY）
            "java.lang.ClassLoader",
            "java.lang.Runtime",
            "java.lang.Process",
            "java.lang.ProcessBuilder",
            "java.lang.System",
            "java.lang.Thread",
            "java.lang.ThreadGroup",
            "java.lang.reflect.AccessibleObject",
            "java.lang.reflect.Member",
            "java.lang.invoke.MethodHandle",
            "java.lang.invoke.MethodHandles",
            // 脚本引擎与 JNDI
            "javax.script.ScriptEngine",
            "javax.script.ScriptEngineManager",
            "javax.naming.Context",
            // Servlet 容器（可经此取得 ServletContext 属性，如 Tomcat InstanceManager）
            "jakarta.servlet.ServletContext",
            "jakarta.servlet.ServletRequest",
            "jakarta.servlet.ServletResponse",
            "jakarta.servlet.http.HttpSession",
            "org.apache.tomcat.InstanceManager",
            // 文件系统：拿到一个 File / Path（如 ServletContext 的临时目录属性）就能列目录、删文件、改名
            "java.io.File",
            "java.nio.file.Path",
            "java.nio.file.FileSystem",
            "java.nio.file.spi.FileSystemProvider",
            // Spring 容器与资源/表达式（可经此取得任意 Bean、读取资源、执行 SpEL）
            "org.springframework.beans.factory.BeanFactory",
            "org.springframework.context.ApplicationContext",
            "org.springframework.core.io.ResourceLoader",
            "org.springframework.core.io.Resource",
            "org.springframework.beans.factory.config.Scope",
            "org.springframework.expression.ExpressionParser",
            "org.springframework.expression.Expression",
            // 数据源（可经此取得数据库连接）
            "javax.sql.DataSource",
            "java.sql.Connection",
    };

    /**
     * 黑名单包：Servlet 容器自己的类型。类本身、它的任何一个父类或接口在这些包里，即禁止其全部成员。
     * 容器的对象不止 {@code InstanceManager} 一个有能力：资源根（{@code WebResourceRoot}）能读写应用目录下的任何文件，
     * {@code StandardContext} 能停掉应用、取到会话管理器（全部会话的 ID）、类加载器；逐个列类名列不全，按包拒绝。
     * 模板没有理由碰容器的对象。东方通 TongWeb 由 Tomcat 衍生，包名不同，一并列入。
     */
    private static final String[] BLACKLISTED_PACKAGE_PREFIXES = {
            "org.apache.catalina.",
            "org.apache.tomcat.",
            "org.apache.coyote.",
            "com.tongweb.",
    };

    /**
     * {@code java.lang.Class} 上允许访问的“纯名称”方法。仅返回字符串、不产生任何能力，
     * 用于兼容模板中常见的 {@code obj.class.simpleName} 写法（如登录页按异常类型提示）。
     * 其余成员（{@code newInstance}、{@code classLoader}、{@code methods}、{@code constructors} 等）仍全部禁止。
     */
    private static final Set<String> SAFE_CLASS_METHOD_NAMES = Set.of("getName", "getSimpleName", "getCanonicalName");

    /** {@code java.lang.Class} 专用策略：仅暴露纯名称方法，禁止字段与构造器。 */
    private static final ClassMemberAccessPolicy CLASS_NAME_ONLY = new ClassMemberAccessPolicy() {
        @Override
        public boolean isMethodExposed(Method method) {
            return method.getDeclaringClass() == Class.class && SAFE_CLASS_METHOD_NAMES.contains(method.getName());
        }

        @Override
        public boolean isConstructorExposed(Constructor<?> constructor) {
            return false;
        }

        @Override
        public boolean isFieldExposed(Field field) {
            return false;
        }
    };

    /** 拒绝目标对象一切成员访问的策略。 */
    private static final ClassMemberAccessPolicy DENY_ALL = new ClassMemberAccessPolicy() {
        @Override
        public boolean isMethodExposed(Method method) {
            return false;
        }

        @Override
        public boolean isConstructorExposed(Constructor<?> constructor) {
            return false;
        }

        @Override
        public boolean isFieldExposed(Field field) {
            return false;
        }
    };

    private final DefaultMemberAccessPolicy defaultPolicy;
    private final List<Class<?>> blacklist;

    public SecureMemberAccessPolicy(Version version) {
        this.defaultPolicy = DefaultMemberAccessPolicy.getInstance(version);
        List<Class<?>> classes = new ArrayList<>(BLACKLISTED_TYPE_NAMES.length);
        ClassLoader classLoader = SecureMemberAccessPolicy.class.getClassLoader();
        for (String name : BLACKLISTED_TYPE_NAMES) {
            try {
                classes.add(Class.forName(name, false, classLoader));
            } catch (ClassNotFoundException | LinkageError e) {
                // 该类型在当前运行环境不存在，无需拦截，跳过即可。
            }
        }
        this.blacklist = classes;
    }

    @Override
    public ClassMemberAccessPolicy forClass(Class<?> contextClass) {
        // java.lang.Class 为 final，直接比较即可：仅放行纯名称方法，其余成员一律禁止。
        if (contextClass == Class.class) {
            return CLASS_NAME_ONLY;
        }
        for (Class<?> blocked : blacklist) {
            if (blocked.isAssignableFrom(contextClass)) {
                return DENY_ALL;
            }
        }
        if (isInBlacklistedPackage(contextClass)) {
            return DENY_ALL;
        }
        // 非黑名单类型，沿用官方默认策略（仍会拦截 Runtime.exec、getClassLoader 等经典反射利用）。
        return defaultPolicy.forClass(contextClass);
    }

    /**
     * 类本身、父类或实现的接口（逐级向上）是否在黑名单包里。别的包里继承容器类型的类（如 Spring Boot 的
     * {@code TomcatEmbeddedContext}）、实现容器接口的代理类同样算
     */
    static boolean isInBlacklistedPackage(Class<?> type) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            String name = current.getName();
            for (String prefix : BLACKLISTED_PACKAGE_PREFIXES) {
                if (name.startsWith(prefix)) {
                    return true;
                }
            }
            for (Class<?> implemented : current.getInterfaces()) {
                if (isInBlacklistedPackage(implemented)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean isToStringAlwaysExposed() {
        return defaultPolicy.isToStringAlwaysExposed();
    }
}
