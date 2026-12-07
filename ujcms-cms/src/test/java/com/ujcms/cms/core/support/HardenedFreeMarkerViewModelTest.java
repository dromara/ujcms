package com.ujcms.cms.core.support;

import com.ujcms.cms.core.security.TemplateMemberAccessPolicy;
import freemarker.template.Configuration;
import freemarker.template.SimpleHash;
import freemarker.template.Template;
import no.api.freemarker.java8.Java8ObjectWrapper;
import org.apache.catalina.core.StandardContext;
import org.apache.catalina.webresources.StandardRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockServletContext;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 前台页面的数据模型：变量先在控制器给的模型里找，再到请求属性、会话属性里找，<b>不</b>到 ServletContext 属性里找。
 * Spring 默认的模型找到最后会落到 ServletContext 属性上：{@code Application} 清空之后，
 * {@code .data_model["org.apache.catalina.resources"]} 照样取得到 Tomcat 的资源根（WEB-INF 下的配置文件、整个
 * StandardContext），Spring 容器也在那里。
 */
class HardenedFreeMarkerViewModelTest {
    private static final String TOMCAT_RESOURCES = "org.apache.catalina.resources";
    private static final String SPRING_ROOT = "org.springframework.web.context.WebApplicationContext.ROOT";

    private final Configuration configuration = new Configuration(Configuration.VERSION_2_3_31);
    private final MockServletContext servletContext = new MockServletContext();
    private final MockHttpServletRequest request = new MockHttpServletRequest(servletContext);
    private final HardenedFreeMarkerView view = new HardenedFreeMarkerView();

    @BeforeEach
    void setUp() {
        Java8ObjectWrapper wrapper = new Java8ObjectWrapper(Configuration.VERSION_2_3_31);
        wrapper.setMemberAccessPolicy(new TemplateMemberAccessPolicy());
        configuration.setObjectWrapper(wrapper);
        configuration.setTagSyntax(Configuration.SQUARE_BRACKET_TAG_SYNTAX);
        view.setConfiguration(configuration);
        view.setServletContext(servletContext);
        servletContext.setAttribute(TOMCAT_RESOURCES, new StandardRoot(new StandardContext()));
        servletContext.setAttribute(SPRING_ROOT, "the application context");
        servletContext.setAttribute("appSecret", "CONTEXT-CANARY");
    }

    private String render(String source, Map<String, Object> model) throws Exception {
        SimpleHash fmModel = view.buildTemplateModel(model, request, new MockHttpServletResponse());
        StringWriter out = new StringWriter();
        new Template("test", new StringReader(source), configuration).process(fmModel, out);
        return out.toString();
    }

    @Test
    void servletContextAttributesAreNotVariables() throws Exception {
        Map<String, Object> model = new HashMap<>();

        assertEquals("none", render("${appSecret!'none'}", model));
        assertEquals("none", render("${.data_model['" + TOMCAT_RESOURCES + "']!'none'}", model));
        assertEquals("none", render("${.data_model['" + SPRING_ROOT + "']!'none'}", model));
        assertEquals("none", render("${.globals['" + TOMCAT_RESOURCES + "']!'none'}", model));
        // Application 等作用域变量仍是空的
        assertEquals("none", render("${Application['" + TOMCAT_RESOURCES + "']!'none'}", model));
        assertEquals("none", render("${Application.appSecret!'none'}|${Session.x!'none'}|${Request.x!'none'}"
                + "|${RequestParameters.x!'none'}", model).split("\\|")[0]);
    }

    /** 模板要用的两处照旧：{@code _csrf} 等在请求属性里，登录失败的异常在会话属性里；控制器给的模型优先。 */
    @Test
    void requestAndSessionAttributesStayReachable() throws Exception {
        request.setAttribute("templateUrl", "/themes/1/default");
        request.setAttribute("shadowed", "from-request");
        MockHttpSession session = new MockHttpSession(servletContext);
        session.setAttribute("SPRING_SECURITY_LAST_EXCEPTION", "bad credentials");
        session.setAttribute("shadowed", "from-session");
        request.setSession(session);
        Map<String, Object> model = new HashMap<>();
        model.put("title", "from-model");

        assertEquals("/themes/1/default|bad credentials|from-request|from-model",
                render("${templateUrl}|${SPRING_SECURITY_LAST_EXCEPTION}|${shadowed}|${title}", model));

        model.put("shadowed", "from-model");
        assertEquals("from-model", render("${shadowed}", model));
    }

    /** 模型里与作用域变量同名的键不能把它们换回来。 */
    @Test
    void aModelAttributeCannotBringAScopeVariableBack() throws Exception {
        Map<String, Object> model = new HashMap<>();
        model.put("Application", Map.of("appSecret", "MODEL-CANARY"));

        assertEquals("none", render("${Application.appSecret!'none'}", model));
    }

    @Test
    void lookingUpAVariableNeverCreatesASession() throws Exception {
        assertEquals("none", render("${missing!'none'}", new HashMap<>()));

        assertNull(request.getSession(false));
    }
}
