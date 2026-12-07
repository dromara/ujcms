package com.ujcms.cms.core.support;

import com.ujcms.cms.core.web.support.ExceptionResolver;
import freemarker.core.Environment;
import freemarker.ext.jakarta.servlet.FreemarkerServlet;
import freemarker.template.ObjectWrapper;
import freemarker.template.SimpleHash;
import freemarker.template.Template;
import freemarker.template.TemplateException;
import freemarker.template.TemplateModel;
import freemarker.template.TemplateModelException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.jspecify.annotations.Nullable;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.view.freemarker.FreeMarkerView;

import java.io.IOException;
import java.io.StringWriter;
import java.util.Collections;
import java.util.Map;

/**
 * 加固版 {@link FreeMarkerView}：移除 Spring 默认注入模板的 Servlet 作用域变量
 * （{@code Application}、{@code Session}、{@code Request}、{@code RequestParameters}、{@code JspTaglibs}）。
 *
 * <p>这些变量会向模板暴露<strong>实时</strong>的 {@code ServletContext}、Spring 容器与 Tomcat
 * {@code InstanceManager} 引用，是模板注入（SSTI）提权为远程命令执行（RCE）的关键入口。静态化生成路径
 * （{@link Frontends#setDate}）已通过空 {@code Map} 屏蔽这些变量，此类使动态渲染路径与之保持一致。
 *
 * <p>数据模型也不用 Spring 默认的 {@code AllHttpScopesHashModel}：那个模型里找不到的变量会依次到请求属性、
 * 会话属性、<strong>ServletContext 属性</strong>里找，清空 {@code Application} 之后，
 * {@code .data_model["org.apache.catalina.resources"]} 照样取得到 Tomcat 的资源根（可读 {@code WEB-INF} 下的
 * 配置文件，再往上是整个 {@code StandardContext}）。这里的模型（{@link RequestScopesHashModel}）只到请求属性和
 * 会话属性里找——模板要用的 {@code _csrf}、登录失败的异常都在这两处，容器放在 ServletContext 里的对象模板用不着。
 *
 * <p>本类属纵深防御：即便经其它途径取得了敏感对象的引用，
 * {@link com.ujcms.common.freemarker.SecureMemberAccessPolicy} 仍会禁止其方法调用。
 *
 * <p>渲染先整页写入内存缓冲，再一次写出响应（docs/spec/template-error-disclosure D4）：模板中途出错时响应尚未
 * 提交，Tomcat 才能把它换成真正的 500 错误页；直接写响应则页面一过输出缓冲就以 200 发出半页，访客与开发者
 * 都看不到任何错误，且该半页还会按前台页的 Cache-Control 被浏览器缓存。同时在渲染环境上置
 * {@link TemplateErrorHandler#INLINE_DETAILS}——只有这条前台动态页面路径允许向操作员内联错误细节。
 *
 * @author PONY
 * @see Frontends#setDate
 * @see com.ujcms.common.freemarker.SecureMemberAccessPolicy
 * @see TemplateErrorHandler
 */
public class HardenedFreeMarkerView extends FreeMarkerView {
    /** 页面缓冲初始容量（字符）。默认主题的页面约 60 KB，一次扩容即可容纳。 */
    private static final int INITIAL_BUFFER = 32 * 1024;

    @Override
    protected SimpleHash buildTemplateModel(Map<String, Object> model, HttpServletRequest request,
                                            HttpServletResponse response) {
        SimpleHash fmModel = new RequestScopesHashModel(getObjectWrapper(), request);
        fmModel.putAll(model);
        Map<String, Object> empty = Collections.emptyMap();
        fmModel.put(FreemarkerServlet.KEY_APPLICATION, empty);
        fmModel.put(FreemarkerServlet.KEY_SESSION, empty);
        fmModel.put(FreemarkerServlet.KEY_REQUEST, empty);
        fmModel.put(FreemarkerServlet.KEY_REQUEST_PARAMETERS, empty);
        fmModel.put(FreemarkerServlet.KEY_JSP_TAGLIBS, empty);
        return fmModel;
    }

    @Override
    protected void processTemplate(Template template, SimpleHash model, HttpServletResponse response)
            throws IOException, TemplateException {
        StringWriter buffer = new StringWriter(INITIAL_BUFFER);
        Environment env = template.createProcessingEnvironment(model, buffer);
        env.setCustomAttribute(TemplateErrorHandler.INLINE_DETAILS, Boolean.TRUE);
        try {
            env.process();
        } catch (TemplateException e) {
            // 标签里抛出的调用方错误（地址里的栏目 ID、日期、Q_ 查询键写错了，找不到、业务拒绝等）答对应的 4xx，
            // 不是服务器错误。错误已由 TemplateErrorHandler 记下编号、进了“最近错误”
            Throwable cause = clientCause(e);
            if (cause == null) {
                // The error dispatch negotiates its own representation after this buffered render fails.
                response.setContentType(null);
                throw e;
            }
            HttpServletRequest request = currentRequest();
            Integer status = ExceptionResolver.clientStatus(cause);
            // 视图已把内容类型定为 text/html：不清掉的话，按 JSON 答复的错误页（非浏览器的请求）写不出来，又成了 500
            response.reset();
            response.sendError(status != null ? status : HttpServletResponse.SC_BAD_REQUEST,
                    request != null && cause instanceof Exception ex
                            ? ExceptionResolver.getMessage(ex, request) : cause.getMessage());
            return;
        }
        response.getWriter().write(buffer.toString());
    }

    /**
     * 模板的数据模型：先找控制器给的模型，再找请求属性、会话属性。不找 ServletContext 属性
     */
    static final class RequestScopesHashModel extends SimpleHash {
        private static final long serialVersionUID = 1L;

        private final transient HttpServletRequest request;

        RequestScopesHashModel(ObjectWrapper wrapper, HttpServletRequest request) {
            super(wrapper);
            this.request = request;
        }

        @Override
        @Nullable
        public TemplateModel get(String key) throws TemplateModelException {
            TemplateModel model = super.get(key);
            if (model != null) {
                return model;
            }
            Object value = request.getAttribute(key);
            if (value == null) {
                // 不为找一个变量建会话
                HttpSession session = request.getSession(false);
                if (session != null) {
                    value = session.getAttribute(key);
                }
            }
            return wrap(value);
        }
    }

    @Nullable
    static Throwable clientCause(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < 16; depth++) {
            if (ExceptionResolver.clientStatus(current) != null) {
                return current;
            }
            current = current.getCause();
        }
        return null;
    }

    @Nullable
    private static HttpServletRequest currentRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest() : null;
    }
}
