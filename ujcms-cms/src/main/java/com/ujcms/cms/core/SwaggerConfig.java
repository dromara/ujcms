package com.ujcms.cms.core;

import com.ujcms.cms.core.support.HttpJsonMixins;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.models.GroupedOpenApi;
import org.springdoc.core.providers.ObjectMapperProvider;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.method.HandlerMethod;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SpringDoc Swagger 配置
 * <p>
 * <a href="https://github.com/springdoc/springdoc-openapi-demos/blob/master/springdoc-openapi-spring-boot-2-webmvc/src/main/java/org/springdoc/demo/app2/Application.java">springdoc-openapi Application.java</a>
 *
 * @author PONY
 */
@Configuration
public class SwaggerConfig {
    static {
        // JSON 里的 Long 一律输出为字符串（Application 注册的 ToStringSerializer：19 位的雪花 ID 超出 JavaScript 数字的精度），
        // 文档按实际输出写成 string / int64：照文档生成的客户端、手写的调用方才不会把 ID 当数字解析而丢掉精度
        SpringDocUtils.getConfig()
                .replaceWithSchema(Long.class, new StringSchema().format("int64"))
                .replaceWithSchema(long.class, new StringSchema().format("int64"))
                .replaceWithSchema(long[].class, new ArraySchema().items(new StringSchema().format("int64")));
    }

    /**
     * 只作用于 HTTP 响应的 Jackson 注解（如百度推送地址只收不回、只回 {@code baiduPushUrlSet}）登记在 Spring 的 ObjectMapper 上；
     * springdoc 解析模型用的是它自己的 ObjectMapper，这里同样登记，文档里的字段才与接口实际的输出一致。
     * 文档在第一次请求时才生成，登记在这之前
     */
    @Bean
    public SmartInitializingSingleton httpJsonMixinsForApiDocs(ObjectProvider<ObjectMapperProvider> objectMapperProvider) {
        // 关闭了接口文档（springdoc.api-docs.enabled: false）时没有这个 Bean，什么也不做
        return () -> objectMapperProvider.ifAvailable(provider -> HttpJsonMixins.register(provider.jsonMapper()));
    }

    /**
     * 文档定义
     */
    @Bean
    public OpenAPI openApi(@Value("${ujcms.version}") String version) {
        return new OpenAPI().info(new Info().title("UJCMS API").description("UJCMS 接口文档").version(version));
    }

    /**
     * 前台 API 分组：{@code /api/**} 下除后台接口外的全部接口，按路径而不是按包划定，
     * 商业版模块的前台接口因此自动在内（不对外的接口在控制器上标 {@code @Hidden}）。
     * <p>
     * 这份文档即对外发布的接口文档：{@code OpenApiSnapshotTest} 把它固化为仓库里的快照文件，
     * 接口有变动而快照未更新时构建失败。
     *
     * @param version 当前软件版本号
     */
    @Bean
    public GroupedOpenApi frontendGroup(@Value("${ujcms.version}") String version) {
        return GroupedOpenApi.builder().group("frontend").displayName("前台API")
                .addOpenApiCustomizer(openApi -> {
                    openApi.info(new Info().title("UJCMS 前台 API").version(version).description(readOverview()));
                    // 分组的先后与控制器的扫描顺序有关，每次可能不同；按名称排定，快照才稳定
                    if (openApi.getTags() != null) {
                        openApi.getTags().sort(Comparator.comparing(Tag::getName));
                    }
                    describePaging(openApi);
                })
                .packagesToScan("com.ujcms.cms")
                .pathsToMatch("/api/**")
                .pathsToExclude("/api/backend/**")
                .addOperationCustomizer(SwaggerConfig::describe)
                .build();
    }

    /**
     * 所需版本的扩展属性：1 基础版、2 标准版、3 高级版、4 旗舰版；社区版即可使用的接口不带该属性。
     */
    public static final String TIER_EXTENSION = "x-tier";
    /**
     * 商业版接口所在的包：{@code com.ujcms.cms.commercial.t2.web.api} → 2
     */
    private static final Pattern TIER_PACKAGE = Pattern.compile("\\.commercial\\.t([1-4])\\.");

    /**
     * 接口文档的概览（Markdown）：地址、登录、CSRF、数据格式、分页、错误等各接口共通的内容。
     * 文档站把它放在接口文档首页，离线的《接口与标签参考》放在概览一章。
     */
    private static final String OVERVIEW = "openapi/overview.zh.md";

    private static String readOverview() {
        try {
            return new ClassPathResource(OVERVIEW).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + OVERVIEW, e);
        }
    }

    /**
     * 分页结果（Spring Data 的 PagedModel、PageMetadata）不是本项目的类，字段没有注释可取，在这里写上说明
     */
    @SuppressWarnings("rawtypes")
    private static void describePaging(OpenAPI openApi) {
        if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) {
            return;
        }
        Map<String, Schema> schemas = openApi.getComponents().getSchemas();
        describeFields(schemas.get("PageMetadata"), Map.of(
                "number", "当前页的序号，从 0 算起（第 1 页为 0）",
                "size", "每页条数",
                "totalElements", "符合条件的总条数",
                "totalPages", "总页数。没有数据时为 0"));
        schemas.forEach((name, schema) -> {
            if (name.startsWith("PagedModel")) {
                describeFields(schema, Map.of("content", "当前页的数据", "page", "分页信息"));
            }
        });
    }

    @SuppressWarnings("rawtypes")
    private static void describeFields(@Nullable Schema<?> schema, Map<String, String> descriptions) {
        Map<String, Schema> properties = schema != null ? schema.getProperties() : null;
        if (properties == null) {
            return;
        }
        descriptions.forEach((name, text) -> {
            Schema field = properties.get(name);
            if (field != null) {
                field.setDescription(text);
            }
        });
    }

    private static Operation describe(Operation operation, HandlerMethod handlerMethod) {
        keepRawText(operation, handlerMethod);
        Matcher tier = TIER_PACKAGE.matcher(handlerMethod.getBeanType().getName());
        if (tier.find()) {
            operation.addExtension(TIER_EXTENSION, Integer.parseInt(tier.group(1)));
        }
        return operation;
    }

    /**
     * springdoc 把接口的 summary、description 当作配置项的占位符解析，而说明里的模板示例处处是 {@code ${…}}：
     * 解析不了的原样保留（{@code ${bean.url}}），带冒号的按“占位符:默认值”截成冒号后面的部分
     * （{@code ${format(x, 'HH:mm')}}），与系统属性同名的换成本机的值（{@code ${user.name}}），快照因机器而异。
     * 说明文字里不用占位符，一律取注解里的原文。分组和参数的说明同样会被解析，其中不写 {@code ${}}。
     */
    private static void keepRawText(Operation operation, HandlerMethod handlerMethod) {
        io.swagger.v3.oas.annotations.Operation annotation =
                handlerMethod.getMethodAnnotation(io.swagger.v3.oas.annotations.Operation.class);
        if (annotation == null) {
            return;
        }
        if (!annotation.summary().isEmpty()) {
            operation.setSummary(annotation.summary());
        }
        if (!annotation.description().isEmpty()) {
            operation.setDescription(annotation.description());
        }
    }


    // private static final String BEARER_AUTH = "bearerAuth";
    // /**
    //  * 后台 API 分组
    //  *
    //  * @param version 当前软件版本号
    //  */
    // @Bean
    // public GroupedOpenApi backendGroup(@Value("${ujcms.version}") String version) {
    //     return GroupedOpenApi.builder().group("backend").displayName("后台API")
    //             .addOpenApiCustomizer(openApi -> openApi.info(new Info().title("UJCMS 后台 API").version(version)))
    //             .packagesToScan("com.ujcms.cms.core.web.backendapi")
    //             .pathsToMatch("/api/backend/**")
    //             .addOpenApiCustomizer(openApi -> openApi.components(new Components()
    //                     .addSecuritySchemes(BEARER_AUTH, new SecurityScheme()
    //                             .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT"))))
    //             .addOperationCustomizer((operation, handlerMethod) -> {
    //                 operation.addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH));
    //                 return operation;
    //             })
    //             .build();
    // }
}
