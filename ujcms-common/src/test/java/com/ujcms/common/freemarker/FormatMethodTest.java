package com.ujcms.common.freemarker;

import freemarker.ext.jakarta.servlet.FreemarkerServlet;
import freemarker.template.Configuration;
import freemarker.template.Template;
import no.api.freemarker.java8.Java8ObjectWrapper;
import org.junit.jupiter.api.Test;

import java.io.StringWriter;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code format()} 的语言取模板环境的 locale。前台动态渲染把数据模型里的 {@code Request} 置空（防模板注入），
 * 不能再从它取请求的语言；Spring 按请求的语言载入模板，模板环境的 locale 就是访问者的语言。
 */
class FormatMethodTest {
    private static String render(String source, Locale templateLocale) throws Exception {
        Configuration configuration = new Configuration(Configuration.VERSION_2_3_32);
        configuration.setObjectWrapper(new Java8ObjectWrapper(Configuration.VERSION_2_3_32));
        configuration.setTagSyntax(Configuration.SQUARE_BRACKET_TAG_SYNTAX);
        configuration.setLocale(Locale.SIMPLIFIED_CHINESE);
        Template template = new Template("t", source, configuration);
        // 与 Spring 的 FreeMarkerView 相同：按请求的语言载入的模板带着这个 locale
        template.setLocale(templateLocale);
        Map<String, Object> model = new HashMap<>();
        model.put("format", new FormatMethod());
        model.put("d", LocalDateTime.of(2026, 11, 21, 9, 5));
        // 与 HardenedFreeMarkerView 相同：Request 是空的
        model.put(FreemarkerServlet.KEY_REQUEST, Collections.emptyMap());
        StringWriter out = new StringWriter();
        template.process(model, out);
        return out.toString();
    }

    @Test
    void namesFollowTheTemplateLocaleEvenWithoutTheRequest() throws Exception {
        assertEquals("November", render("${format(d, 'MMMM')}", Locale.US));
        assertEquals("十一月", render("${format(d, 'MMMM')}", Locale.SIMPLIFIED_CHINESE));
        assertEquals("Nov 21, 2026, 9:05:00 AM", render("${format(d, 'MEDIUM')}", Locale.US).replace(' ', ' '));
    }

    @Test
    void aSettingInTheTemplateWins() throws Exception {
        assertEquals("November", render("[#setting locale='en_US']${format(d, 'MMMM')}", Locale.SIMPLIFIED_CHINESE));
    }

    @Test
    void numericPatternsDoNotDependOnTheLocale() throws Exception {
        assertEquals("2026-11-21 09:05", render("${format(d, 'yyyy-MM-dd HH:mm')}", Locale.US));
        assertEquals("2026-11-21 09:05", render("${format(d, 'yyyy-MM-dd HH:mm')}", Locale.SIMPLIFIED_CHINESE));
    }
}
