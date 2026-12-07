package com.ujcms.cms.core.support;

import com.ujcms.common.query.QueryException;
import com.ujcms.common.web.exception.Http404Exception;
import freemarker.template.Configuration;
import freemarker.template.SimpleHash;
import freemarker.template.Template;
import freemarker.template.TemplateException;
import freemarker.template.TemplateModelException;
import org.junit.jupiter.api.Test;

import org.springframework.mock.web.MockHttpServletResponse;

import java.time.format.DateTimeParseException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * 模板渲染中途的调用方错误答 4xx（D019）：标签参数转换失败、QueryException、404 等藏在 TemplateException 里面，按原因找出来
 */
class HardenedFreeMarkerViewClientErrorTest {

    @Test
    void aClientErrorIsFoundInsideTheTemplateException() {
        NumberFormatException number = new NumberFormatException("For input string: \"abc\"");
        TemplateModelException wrapped = new TemplateModelException("cannot convert",
                new IllegalStateException(new TemplateModelException("The 'Number' parameter cannot convert", number)));
        assertSame(number, HardenedFreeMarkerView.clientCause(wrapped));

        QueryException query = new QueryException("Cannot parse to OffsetDateTime: abc");
        assertSame(query, HardenedFreeMarkerView.clientCause(new TemplateModelException("x", query)));

        DateTimeParseException date = new DateTimeParseException("bad", "abc", 0);
        assertSame(date, HardenedFreeMarkerView.clientCause(new TemplateModelException("x", date)));

        Http404Exception missing = new Http404Exception("not found");
        assertSame(missing, HardenedFreeMarkerView.clientCause(new TemplateModelException("x", missing)));
    }

    @Test
    void serverErrorLetsTheErrorDispatchChooseItsContentType() throws Exception {
        Configuration config = new Configuration(Configuration.VERSION_2_3_34);
        Template template = new Template("test", "before ${missing} after", config);
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setContentType("text/html;charset=UTF-8");
        response.setHeader("X-Request-Id", "test-request");

        assertThrows(TemplateException.class, () -> new HardenedFreeMarkerView()
                .processTemplate(template, new SimpleHash(config.getObjectWrapper()), response));
        assertNull(response.getContentType());
        assertEquals("", response.getContentAsString());
        assertEquals("test-request", response.getHeader("X-Request-Id"));
    }

    @Test
    void aServerErrorStaysAServerError() {
        assertNull(HardenedFreeMarkerView.clientCause(new TemplateModelException("x", new IllegalStateException("boom"))));
        assertNull(HardenedFreeMarkerView.clientCause(new TemplateModelException("plain")));
    }
}
