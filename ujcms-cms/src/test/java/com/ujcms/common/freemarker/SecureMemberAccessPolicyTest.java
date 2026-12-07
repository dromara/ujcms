package com.ujcms.common.freemarker;

import org.apache.catalina.WebResourceSet;
import org.apache.catalina.core.StandardContext;
import org.apache.catalina.session.StandardManager;
import org.apache.catalina.webresources.StandardRoot;
import freemarker.template.Configuration;
import freemarker.template.Template;
import freemarker.template.TemplateException;
import no.api.freemarker.java8.Java8ObjectWrapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.expression.spel.standard.SpelExpressionParser;

import java.io.File;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link SecureMemberAccessPolicy} 回归测试。
 *
 * <p>复现 CNVD 通报的 FreeMarker 模板注入(SSTI)提权为 RCE 的核心利用环节，验证加固策略将其阻断，
 * 同时不影响普通领域对象的 getter 访问。
 *
 * @author PONY
 */
class SecureMemberAccessPolicyTest {

    private static Configuration configuration(boolean secure) {
        Configuration cfg = new Configuration(Configuration.VERSION_2_3_31);
        Java8ObjectWrapper wrapper = new Java8ObjectWrapper(Configuration.VERSION_2_3_31);
        if (secure) {
            wrapper.setMemberAccessPolicy(new SecureMemberAccessPolicy(Configuration.VERSION_2_3_31));
        }
        cfg.setObjectWrapper(wrapper);
        cfg.setLogTemplateExceptions(false);
        return cfg;
    }

    private static String process(Configuration cfg, String tpl, Map<String, Object> model) throws Exception {
        Template template = new Template("test", new StringReader(tpl), cfg);
        StringWriter out = new StringWriter();
        template.process(model, out);
        return out.toString();
    }

    /** 普通 POJO 的 getter 不应被策略拦截。 */
    @Test
    void allowsNormalBeanGetter() throws Exception {
        Map<String, Object> model = new HashMap<>();
        model.put("bean", new SampleBean());
        assertEquals("ok", process(configuration(true), "${bean.name}", model));
    }

    /** 模板常见写法 {@code obj.class.simpleName}（如登录页按异常类型提示）不应被拦截。 */
    @Test
    void allowsClassNameGetters() throws Exception {
        Map<String, Object> model = new HashMap<>();
        model.put("bean", new SampleBean());
        assertEquals("SampleBean", process(configuration(true), "${bean.class.simpleName}", model));
        assertEquals(SampleBean.class.getName(), process(configuration(true), "${bean.class.name}", model));
    }

    /** {@code java.lang.Class} 上除纯名称方法外的成员（如 classLoader、methods）仍被禁止。 */
    @Test
    void blocksClassCapabilityMembers() {
        Map<String, Object> model = new HashMap<>();
        model.put("bean", new SampleBean());
        assertThrows(TemplateException.class,
                () -> process(configuration(true), "${bean.class.classLoader}", model));
        assertThrows(TemplateException.class,
                () -> process(configuration(true), "${bean.class.methods[0]}", model));
    }

    /** 不启用策略时，SpEL 解析器的 parseExpression/getValue 可被调用——即漏洞利用链可达。 */
    @Test
    void spelReachableWithoutPolicy() throws Exception {
        Map<String, Object> model = new HashMap<>();
        model.put("p", new SpelExpressionParser());
        assertEquals("2", process(configuration(false), "${p.parseExpression('1+1').value?c}", model));
    }

    /** 启用策略后，SpEL 解析器的全部成员被禁止，利用链在 parseExpression 处被阻断。 */
    @Test
    void blocksSpelExpressionParser() {
        Map<String, Object> model = new HashMap<>();
        model.put("p", new SpelExpressionParser());
        assertThrows(TemplateException.class,
                () -> process(configuration(true), "${p.parseExpression('1+1').value?c}", model));
    }

    /** 启用策略后，Spring 容器的 getBean/containsBean 被禁止，无法借容器取得任意 Bean。 */
    @Test
    void blocksApplicationContextAccess() {
        Map<String, Object> model = new HashMap<>();
        model.put("ctx", new StaticApplicationContext());
        assertThrows(TemplateException.class,
                () -> process(configuration(true), "${ctx.containsBean('x')?c}", model));
    }

    /**
     * Servlet 容器自己的对象整个不可用。ServletContext 的属性里有 Tomcat 的资源根（{@code org.apache.catalina.resources}）：
     * 能读 WEB-INF 下的配置文件，{@code getContext()} 再往上是整个 {@code StandardContext}（停掉应用、会话管理器、类加载器）
     */
    @Test
    void blocksServletContainerObjects() {
        Map<String, Object> model = new HashMap<>();
        StandardContext context = new StandardContext();
        context.setName("canary");
        model.put("root", new StandardRoot(context));
        model.put("context", context);
        model.put("manager", new StandardManager());

        for (String expression : new String[]{"root.context", "root.getResource('/WEB-INF/classes/application.yaml')",
                "root.allowLinking?c", "context.name", "context.stop()", "context.realPath", "context.loader",
                "manager.listSessionIds()", "manager.activeSessions"}) {
            assertThrows(TemplateException.class,
                    () -> process(configuration(true), "${" + expression + "}", model), expression);
        }
    }

    /** 不在容器包里、但继承容器类型或实现容器接口的类（Spring Boot 的 TomcatEmbeddedContext、代理类）同样算。 */
    @Test
    void aSubtypeOfAContainerTypeInAnotherPackageIsBlockedToo() {
        StandardContext subclass = new StandardContext() {
        };
        Object proxy = Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{WebResourceSet.class},
                (target, method, args) -> null);

        assertTrue(SecureMemberAccessPolicy.isInBlacklistedPackage(subclass.getClass()));
        assertTrue(SecureMemberAccessPolicy.isInBlacklistedPackage(proxy.getClass()));
        assertFalse(SecureMemberAccessPolicy.isInBlacklistedPackage(SampleBean.class));
        assertFalse(SecureMemberAccessPolicy.isInBlacklistedPackage(String.class));

        Map<String, Object> model = new HashMap<>();
        model.put("context", subclass);
        assertThrows(TemplateException.class, () -> process(configuration(true), "${context.name}", model));
    }

    /** 文件系统的对象：列目录、删除、改名都是普通方法调用。 */
    @Test
    void blocksFileSystemObjects() {
        Map<String, Object> model = new HashMap<>();
        File dir = new File(System.getProperty("java.io.tmpdir"));
        model.put("dir", dir);
        model.put("path", dir.toPath());

        for (String expression : new String[]{"dir.absolutePath", "dir.list()?size", "dir.delete()?c",
                "dir.parentFile", "path.fileName", "path.toFile()", "path.fileSystem"}) {
            assertThrows(TemplateException.class,
                    () -> process(configuration(true), "${" + expression + "}", model), expression);
        }
    }

    public static class SampleBean {
        public String getName() {
            return "ok";
        }
    }
}
