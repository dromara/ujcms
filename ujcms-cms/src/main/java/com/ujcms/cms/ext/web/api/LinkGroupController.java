package com.ujcms.cms.ext.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.cms.ext.domain.LinkGroup;
import com.ujcms.cms.ext.service.LinkGroupService;
import com.ujcms.cms.ext.service.args.LinkGroupArgs;
import com.ujcms.cms.ext.web.directive.LinkGroupListDirective;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 链接组 Controller
 *
 * @author PONY
 */
@Tag(name = "链接组接口", description = "链接组的列表：按主题声明的展示位（如页脚的“友情链接”）取一组链接组，再按组取其中的链接。对应模板标签 `LinkGroupList`。")
@RestController
@RequestMapping({API + "/link-group", FRONTEND_API + "/link-group"})
public class LinkGroupController {
    private final LinkGroupService service;
    private final SiteResolver siteResolver;

    public LinkGroupController(LinkGroupService service, SiteResolver siteResolver) {
        this.service = service;
        this.siteResolver = siteResolver;
    }

    private <T> T query(HttpServletRequest request, BiFunction<LinkGroupArgs, Map<String, String>, T> handle) {
        Site site = siteResolver.resolve(request);
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        LinkGroupArgs args = LinkGroupArgs.of(QueryUtils.getPublicQueryMap(params));
        LinkGroupListDirective.assemble(args, params, site.getId());
        return handle.apply(args, params);
    }

    /**
     * 链接组列表。
     */
    @Operation(summary = "链接组列表_LinkGroupList", description = """
            取站点的链接组，通常按展示位取：主题在 `theme.manifest.json` 的 `linkSlots` 里声明自己会输出的展示位（默认主题是
            页脚上方“友情链接”一栏的 `footer-links`），运营在链接管理里给链接组选展示位，模板按展示位取出链接组逐组输出。
            组里的链接用“链接列表”接口或 `LinkList` 标签按 `groupId` 取。

            匿名可以调用。返回链接组数组，按链接管理左侧的顺序排列（`order,id`）；没有符合条件的链接组时为空数组 `[]`。

            - `slot` 按展示位名称完全相等筛选，不写时取站点全部链接组。
            - 链接组没有启用开关，组里一个启用的链接也没有时同样会列出；要跳过这样的组，按组取链接后判断是否为空。
            - 常用字段：`id`、`name`、`alias`、`type`（`1` 文字链接，`2` 图片链接）、`imageWidth`、`imageHeight`（图片链接组的 Logo 尺寸）、
              `description`、`slot`。
            - `Q_` 条件可以按其它字段筛选，`orderBy` 可以改变顺序。不写 `limit` 时最多取 1000 个。

            展示位的声明和链接组的管理见[链接管理](https://docs.ujcms.com/content/link.html#四、在主题中使用)的“在主题中使用”一节。

            ## 标签使用示例

            `LinkGroupList` 标签的参数与本接口相同，取到的链接组列表交给循环变量。

            ### 页脚的友情链接：没有可显示的链接时整栏不输出

            默认主题 `snippets/footer.html` 的做法：先把各组的内容捕获到变量里，组里没有链接时不输出这一组，捕获的内容为空时整栏不输出。
            捕获时已经按页面的 `[#escape]` 转义过，输出时放在 `[#noescape]` 里：

            ```freemarker
            [@LinkGroupList slot='footer-links'; linkGroups]
            [#assign bandBody][#list linkGroups as group]
              [@LinkList groupId=group.id; links]
              [#if links?size gt 0]
              <div class="link-group">
                <span>${group.name}</span>
                [#list links as link][@A bean=link title=link.description!/][/#list]
              </div>
              [/#if]
              [/@LinkList]
            [/#list][/#assign]
            [#if bandBody?trim?has_content]
            <div class="friend-links">
              <strong>友情链接</strong>
              [#noescape]${bandBody}[/#noescape]
            </div>
            [/#if]
            [/@LinkGroupList]
            ```

            ### 页脚多列导航：每个链接组一列

            ```freemarker
            [@LinkGroupList slot='footer-links'; linkGroups]
            <div class="footer-columns">
              [#list linkGroups as group]
              <div class="column">
                <h4>${group.name}</h4>
                <ul>
                  [@LinkList groupId=group.id; links]
                  [#list links as link]<li>[@A bean=link/]</li>[/#list]
                  [/@LinkList]
                </ul>
              </div>
              [/#list]
            </div>
            [/@LinkGroupList]
            ```

            ### 图片链接组按设置的尺寸显示 Logo

            ```freemarker
            [@LinkGroupList slot='footer-links'; linkGroups]
            [#list linkGroups?filter(g -> g.type == 2) as group]
              [@LinkList groupId=group.id; links]
              [#list links as link]
                [@A bean=link]<img src="${link.logo!}" alt="${link.name}" width="${group.imageWidth?c}" height="${group.imageHeight?c}">[/@A]
              [/#list]
              [/@LinkList]
            [/#list]
            [/@LinkGroupList]
            ```

            ### 链接汇总页：全部链接组

            不写 `slot` 取站点的全部链接组，包括没有选展示位的：

            ```freemarker
            [@LinkGroupList; linkGroups]
            [#list linkGroups as group]
            <section>
              <h2>${group.name}</h2>
              [#if group.description?has_content]<p>${group.description}</p>[/#if]
              [@LinkList groupId=group.id; links]
              [#list links as link][@A bean=link/][#sep] · [/#sep][/#list]
              [/@LinkList]
            </section>
            [/#list]
            [/@LinkGroupList]
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "slot", description = "展示位名称，即主题 `theme.manifest.json` 的 `linkSlots` 里声明的 `name`，如：`footer-links`。不写时取全部链接组",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `order,id`（链接管理里的顺序）。如：`order_desc`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public List<LinkGroup> list(HttpServletRequest request) {
        return query(request, (args, params) -> {
            int offset = Directives.getOffset(params);
            int limit = Directives.getLimit(params);
            return service.selectList(args, offset, limit);
        });
    }

}
