package com.ujcms.cms.core.support;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ujcms.cms.core.domain.Site;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 只作用于 HTTP 响应的 Jackson 注解（由 Spring 的 ObjectMapper 登记，见启动类；接口文档的模型解析也登记，见 {@code SwaggerConfig}）。设置块以 JSON 存库时用的是
 * {@link Constants#MAPPER}，不经这里：凭据要照常存库，只是不能经接口原样读回。
 */
public final class HttpJsonMixins {
    private HttpJsonMixins() {
    }

    /**
     * 百度推送接口地址带着站点的推送令牌：接口只收不回（公开的 {@code /api/site} 也会输出 GEO 设置），
     * 控制台据 {@code baiduPushUrlSet} 显示“已设置，留空表示不修改”
     */
    public abstract static class SiteGeo {
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        abstract String getBaiduPushUrl();

        /**
         * 类上标了 {@code @JsonIgnore}（不存库），这里改为只在响应里输出
         */
        @JsonIgnore(false)
        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        @Schema(description = "是否已设置百度推送接口地址。地址本身含推送令牌，不在响应中返回")
        abstract boolean isBaiduPushUrlSet();
    }

    /**
     * 登记到给 HTTP 用的 ObjectMapper
     */
    public static void register(ObjectMapper mapper) {
        mapper.addMixIn(Site.Geo.class, SiteGeo.class);
    }
}
