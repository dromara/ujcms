package com.ujcms.cms.ext.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.cms.ext.domain.Link;
import com.ujcms.cms.ext.service.LinkGroupService;
import com.ujcms.cms.ext.service.LinkService;
import com.ujcms.cms.ext.service.args.LinkArgs;
import com.ujcms.cms.ext.web.directive.LinkListDirective;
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
 * 链接 Controller
 *
 * @author PONY
 */
@Tag(name = "链接接口", description = "链接组里的链接：友情链接、合作单位、页脚的站内导航等文字或图片链接，可以直接指向本站的栏目和文章。对应模板标签 `LinkList`。")
@RestController
@RequestMapping({API + "/link", FRONTEND_API + "/link"})
public class LinkController {
    private final LinkService service;
    private final LinkGroupService groupService;
    private final SiteResolver siteResolver;

    public LinkController(LinkService service, LinkGroupService groupService,
                          SiteResolver siteResolver) {
        this.service = service;
        this.groupService = groupService;
        this.siteResolver = siteResolver;
    }

    private <T> T query(HttpServletRequest request, BiFunction<LinkArgs, Map<String, String>, T> handle) {
        Site site = siteResolver.resolve(request);
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        LinkArgs args = LinkArgs.of(QueryUtils.getPublicQueryMap(params));
        LinkListDirective.assemble(args, params, site.getId(), groupService);
        // 前台接口只允许获取启用的数据
        args.enabled(true);
        return handle.apply(args, params);
    }

    /**
     * 链接列表。
     */
    @Operation(summary = "链接列表_LinkList", description = """
            取链接组里的链接，用于友情链接、合作单位的 Logo 墙、页脚的站内导航等。默认主题页脚上方的“友情链接”一栏，
            就是先用 `LinkGroupList` 标签取展示位为 `footer-links` 的链接组，再用 `LinkList` 标签逐组取链接。

            匿名可以调用。返回链接数组，按链接管理里的顺序排列（`order,id`）；没有符合条件的链接时为空数组 `[]`。

            - `groupAlias`（链接组别名）或 `groupId` 指定链接组，两个都写时以 `groupId` 为准；都不写时取站点全部链接组的链接；
              别名不存在时返回空数组。
            - 只返回启用的链接。指向文章的链接，文章下线或进了回收站时不列出，文章重新发布后自动恢复。
              这一步在取出 `limit` 条之后进行，所以返回的条数可能少于 `limit`。
            - `url` 是前台应当使用的地址：指向栏目、文章的链接取栏目、文章当前的地址（改了别名也不断链），以 `/` 开头的链接地址
              已加上部署路径和站点子目录；`fullUrl` 再带上协议、域名和端口。`linkUrl` 是填写的原始地址，指向栏目、文章时为空，
              此时 `channel`（`id`、`name`、`url`）或 `article`（`id`、`title`、`url`）给出目标。
            - 每个链接带着所属链接组 `group`（`id`、`name`、`alias`、`type`），`type` 为 `1` 是文字链接组、`2` 是图片链接组。
            - `Q_` 条件可以按其它字段筛选，`orderBy` 可以改变顺序。不写 `limit` 时最多取 1000 条。

            链接和链接组的管理见[链接管理](https://docs.ujcms.com/content/link.html#四、在主题中使用)的“在主题中使用”一节。

            ## 标签使用示例

            `LinkList` 标签的参数与本接口相同，取到的链接列表交给循环变量。`[@A bean=link/]` 按链接的 **新窗口打开** 输出 `target`，
            `title` 不写时取链接名称。

            ### 按别名取一组链接

            演示数据的链接组“UJCMS 资源”（别名 `resources`）：

            ```freemarker
            [@LinkList groupAlias='resources' limit='10'; links]
            [#if links?size gt 0]
            <nav class="links">
              [#list links as link]
              [@A bean=link title=link.description!/]
              [/#list]
            </nav>
            [/#if]
            [/@LinkList]
            ```

            ### 图片链接：Logo 墙

            一个别名为 `partners` 的图片链接组，每个链接显示 Logo，没有 Logo 时显示名称：

            ```freemarker
            [@LinkList groupAlias='partners'; links]
            <div class="logo-wall">
              [#list links as link]
              [#if link.logo?has_content]
                [@A bean=link]<img src="${link.logo}" alt="${link.name}">[/@A]
              [#else]
                [@A bean=link/]
              [/#if]
              [/#list]
            </div>
            [/@LinkList]
            ```

            ### 按展示位取链接组，逐组取链接

            默认主题页脚的写法（有简化），链接组用 `LinkGroupList` 标签取：

            ```freemarker
            [@LinkGroupList slot='footer-links'; linkGroups]
            [#list linkGroups as group]
              [@LinkList groupId=group.id; links]
              [#if links?size gt 0]
              <div class="link-group">
                <h3>${group.name}</h3>
                [#list links as link]
                  [#if group.type == 2 && link.logo?has_content]
                    [@A bean=link]<img src="${link.logo}" alt="${link.name}">[/@A]
                  [#else]
                    [@A bean=link/]
                  [/#if]
                [/#list]
              </div>
              [/#if]
              [/@LinkList]
            [/#list]
            [/@LinkGroupList]
            ```

            ### 下拉框跳转

            ```freemarker
            <select id="friendLinks" aria-label="友情链接">
              <option value="">友情链接</option>
              [@LinkList groupAlias='resources'; links]
              [#list links as link]<option value="${link.url}">${link.name}</option>[/#list]
              [/@LinkList]
            </select>
            <script nonce="${csp_nonce!''}">
              document.getElementById('friendLinks').addEventListener('change', function () {
                if (this.value) window.open(this.value, '_blank');
              });
            </script>
            ```

            ### 标签特有的参数 / 与接口的区别

            - `isEnabled`：是否启用。不写时只取启用的链接；`all` 取全部，`false` 只取未启用的。接口不认这个参数，只返回启用的。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "groupId", description = "链接组ID。与 `groupAlias` 都写时以它为准；都不写时取全部链接组的链接",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "groupAlias", description = "链接组别名，如：`resources`。别名不存在时返回空列表",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `order,id`（链接管理里的顺序）。如：`name`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`。指向未公开文章的链接在取出后去掉，返回的条数可能更少",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public List<Link> list(HttpServletRequest request) {
        return query(request, (args, params) -> {
            int offset = Directives.getOffset(params);
            int limit = Directives.getLimit(params);
            // 指向未公开文章（下线、回收站）的链接不列出，也不带出那篇文章的标题
            return service.selectList(args, offset, limit).stream().filter(Link::isPubliclyVisible).toList();
        });
    }

}
