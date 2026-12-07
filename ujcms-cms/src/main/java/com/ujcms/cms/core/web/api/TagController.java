package com.ujcms.cms.core.web.api;

import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.Tag;
import com.ujcms.cms.core.service.TagService;
import com.ujcms.cms.core.service.args.TagArgs;
import com.ujcms.cms.core.web.directive.TagListDirective;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.exception.Http404Exception;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;
import static com.ujcms.common.db.MyBatis.springPage;

/**
 * Tag前台 接口
 *
 * @author PONY
 */
@io.swagger.v3.oas.annotations.tags.Tag(name = "Tag接口", description = "文章的 Tag（标签）：Tag 列表、Tag 分页和单个 Tag，用于标签云和标签页。对应模板标签 `TagList`、`TagPage`。")
@RestController
@RequestMapping({API + "/tag", FRONTEND_API + "/tag"})
public class TagController {
    private final SiteResolver siteResolver;
    private final TagService service;

    public TagController(SiteResolver siteResolver, TagService service) {
        this.siteResolver = siteResolver;
        this.service = service;
    }

    private <T> T query(HttpServletRequest request, BiFunction<TagArgs, Map<String, String>, T> handle) {
        Site site = siteResolver.resolve(request);
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        TagArgs args = TagArgs.of(QueryUtils.getPublicQueryMap(params));
        TagListDirective.assemble(args, params, site.getId());
        return handle.apply(args, params);
    }

    /**
     * Tag 列表。
     */
    @Operation(summary = "Tag列表_TagList", description = """
            取一组 Tag（文章的标签），用于侧栏的标签云、热门 Tag、Tag 输入框的候选等。默认主题侧栏的“标签云”组件就是用 `TagList` 标签写的，
            点击 Tag 进入标签页 `/tag/{Tag ID}`（子目录站点为 `/{子目录}/tag/{Tag ID}`）。

            匿名可以调用。返回 Tag 数组，没有符合条件的 Tag 时为空数组 `[]`。

            - 默认只取引用数（`refers`，用了这个 Tag 的文章篇数）大于 0 的 Tag；`isReferred=false` 只取引用数为 0 的，`isReferred=all` 不限。
            - 默认按引用数从多到少排列，引用数相同时后建的在前（`refers_desc,id_desc`）。`orderBy` 可以改变顺序，`Q_` 条件可以按其它字段筛选，
              写法见[模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#五、排序-orderby)的“排序：orderBy”一节。
            - `name` 按名称包含的文字查找，不是完全相等。
            - 默认取当前站点的 Tag；`siteId` 指定站点，`isAllSite=true` 且不写 `siteId` 时取全部站点的。
            - 不写 `limit` 时最多返回 1000 个 Tag。
            - 每个 Tag 还带着创建人 `user`（用户 ID、用户名，设置了昵称时还有昵称）和所属站点 `site`（ID 和名称），访客也能看到。

            标签管理和标签页见[标签管理](https://docs.ujcms.com/content/tag.html#四、前台标签页与模板标签)的“前台标签页与模板标签”一节。

            ## 标签使用示例

            `TagList` 标签的参数与本接口相同，取到的 Tag 列表交给循环变量。Tag 没有 `url`，标签页的地址用 `${dy}/tag/${bean.id?c}` 拼出。

            ### 热门 Tag

            引用最多的 20 个，Tag 后面显示引用数：

            ```freemarker
            [@TagList limit='20'; tagList]
            <div class="tags">
              [#list tagList as bean]
              <a href="${dy}/tag/${bean.id?c}">${bean.name}（${bean.refers}）</a>
              [/#list]
            </div>
            [/@TagList]
            ```

            ### 标签云：引用越多字号越大

            ```freemarker
            [@TagList limit='50'; tagList]
            [#list tagList as bean]
              [#if bean.refers gte 50][#assign sizeClass = 'text-lg'/]
              [#elseif bean.refers gte 10][#assign sizeClass = 'text-base'/]
              [#else][#assign sizeClass = 'text-sm'/]
              [/#if]
              <a href="${dy}/tag/${bean.id?c}" class="${sizeClass}">${bean.name}</a>
            [/#list]
            [/@TagList]
            ```

            ### 按名称查找

            名称里含有“新能源”的 Tag：

            ```freemarker
            [@TagList name='新能源' limit='10'; tagList]
            [#if tagList?size == 0]
              <p>没有相关的 Tag</p>
            [#else]
              [#list tagList as bean]<a href="${dy}/tag/${bean.id?c}">${bean.name}</a>[/#list]
            [/#if]
            [/@TagList]
            ```

            ### 最新的 Tag

            ```freemarker
            [@TagList orderBy='created_desc' limit='10'; tagList]
              [#list tagList as bean]<a href="${dy}/tag/${bean.id?c}">${bean.name}</a>[/#list]
            [/@TagList]
            ```

            ### 文章页：这篇文章的 Tag

            文章页不必用 `TagList` 标签：文章的 `tags` 就是它的 Tag 列表，顺序与编辑页里的一致。

            ```freemarker
            [#list article.tags as bean]
              <a href="${dy}/tag/${bean.id?c}">#${bean.name}</a>
            [/#list]
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "name", description = "名称包含的文字，如：`新能源`。不写不限",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "isReferred", description = "是否有文章引用。默认 `true`，只取引用数大于 0 的；`false` 只取引用数为 0 的；`all` 不限",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "isAllSite", description = "是否取全部站点的 Tag。`true` 且不写 `siteId` 时取全部站点的；默认 `false`，只取当前站点的",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `refers_desc,id_desc`（引用数多的在前）。如：`created_desc`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @GetMapping
    public List<Tag> list(HttpServletRequest request) {
        return query(request, (args, params) -> {
            int offset = Directives.getOffset(params);
            int limit = Directives.getLimit(params);
            return service.selectList(args, offset, limit);
        });
    }

    /**
     * Tag 分页。
     */
    @Operation(summary = "Tag分页_TagPage", description = """
            分页取 Tag，用于标签云页面（默认主题的 `/tag` 页，模板 `sys_tag`，每页 50 个）和 Tag 的搜索结果。
            筛选和排序与“Tag列表”接口相同：默认只取引用数大于 0 的 Tag，按引用数从多到少排列。

            匿名可以调用。返回分页对象：当前页的 Tag 在 `content` 里，另有总条数 `totalElements`、总页数 `totalPages` 等；
            页码超过总页数时 `content` 为空数组，总条数和总页数照常给出。`page` 从 1 算起，不写时为第 1 页；`pageSize` 不写时为 10，最大 1000。
            分页结构见[模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#四、分页对象)的“分页对象”一节。

            ## 标签使用示例

            `TagPage` 标签的参数与本接口相同，取到的分页对象交给循环变量，默认主题统一命名为 `pagedList`。
            不写 `page` 时用当前页面的页码（地址参数 `?page=2`），不写 `pageSize` 时为 10。一个页面只放一个分页标签。

            ### 标签云页面，带翻页

            默认主题 `sys_tag.html` 的写法（有简化），翻页条用 `snippets/page.html`：

            ```freemarker
            [@TagPage pageSize='50'; pagedList]
            [#if pagedList.content?size == 0]
              <p>暂无标签</p>
            [#else]
              <div class="tag-cloud">
                [#list pagedList.content as bean]
                <a href="${dy}/tag/${bean.id?c}">${bean.name} <span>${bean.refers}</span></a>
                [/#list]
              </div>
              [#include '../snippets/page.html'/]
            [/#if]
            [/@TagPage]
            ```

            ### 搜索 Tag

            地址参数 `q` 是访客输入的文字，`name` 按名称包含的文字查找：

            ```freemarker
            <form action="${dy}/tag" method="get">
              <input type="search" name="q" value="${Params.q!}" placeholder="搜索 Tag">
            </form>
            [@TagPage name=Params.q! pageSize='50'; pagedList]
              <p>共 ${pagedList.totalElements} 个</p>
              [#list pagedList.content as bean]
              <a href="${dy}/tag/${bean.id?c}">${bean.name}</a>
              [/#list]
              [#include '../snippets/page.html'/]
            [/@TagPage]
            ```

            ### 按名称排序、包括没有文章的 Tag

            ```freemarker
            [@TagPage isReferred='all' orderBy='name' pageSize='100'; pagedList]
              [#list pagedList.content as bean]
              <a href="${dy}/tag/${bean.id?c}">${bean.name}（${bean.refers}）</a>
              [/#list]
              [#include '../snippets/page.html'/]
            [/@TagPage]
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "name", description = "名称包含的文字，如：`新能源`。不写不限",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "isReferred", description = "是否有文章引用。默认 `true`，只取引用数大于 0 的；`false` 只取引用数为 0 的；`all` 不限",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "isAllSite", description = "是否取全部站点的 Tag。`true` 且不写 `siteId` 时取全部站点的；默认 `false`，只取当前站点的",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `refers_desc,id_desc`（引用数多的在前）。如：`created_desc`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少条。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @GetMapping("/page")
    public Page<Tag> page(HttpServletRequest request) {
        return query(request, (args, params) -> {
            int page = Directives.getPage(params);
            int pageSize = Directives.getPageSize(params);
            return springPage(service.selectPage(args, page, pageSize));
        });
    }

    /**
     * 按 ID 获取 Tag。
     */
    @Operation(summary = "Tag对象。按 ID 取一个 Tag", description = """
            按 ID 取一个 Tag：名称 `name`、描述 `description`、引用数 `refers`、创建时间 `created`、所属站点 `site`、创建人 `user`。
            前后端分离的站点做标签页（如 `/tag/123`）时，用它取 Tag 的名称和描述，再用文章分页接口的 `tagId` 参数
            （`GET /api/article/page?tagId=123`）取带这个 Tag 的文章。

            匿名可以调用。Tag 不存在时返回 404。不检查 Tag 属于哪个站点，也不看引用数。

            模板里没有对应的标签：标签页模板 `sys_tag_item` 里的 `tag` 就是当前的 Tag，带这个 Tag 的文章用 `ArticlePage` 标签的
            `tagId` 参数取，见[文章标签页](https://docs.ujcms.com/theme/tag-pages.html#五、标签的参数与属性)的“标签的参数与属性”一节：

            ```freemarker
            <h1>${tag.name}</h1>
            [#if tag.description?has_content]<p>${tag.description}</p>[/#if]
            [@ArticlePage tagId=tag.id orderBy='publishDate_desc,id_desc'; pagedList]
              [#list pagedList.content as bean]
              <a href="${bean.url}">${bean.title}</a>
              [/#list]
              [#include '../snippets/page.html'/]
            [/@ArticlePage]
            ```
            """)
    @ApiResponses(value = {@ApiResponse(description = "Tag对象")})
    @GetMapping("/{id:[\\d]+}")
    public Tag show(@Parameter(description = "Tag ID") @PathVariable Long id) {
        return Optional.ofNullable(service.select(id)).orElseThrow(() ->
                new Http404Exception(Tag.NOT_FOUND + id));
    }
}
