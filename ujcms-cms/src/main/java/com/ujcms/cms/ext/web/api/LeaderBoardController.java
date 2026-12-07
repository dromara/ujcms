package com.ujcms.cms.ext.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.cms.ext.domain.LeaderBoard;
import com.ujcms.cms.ext.service.LeaderBoardService;
import com.ujcms.cms.ext.service.args.LeaderBoardArgs;
import com.ujcms.cms.ext.web.directive.LeaderBoardListDirective;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.Views;
import com.ujcms.common.web.exception.Http400Exception;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Page;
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
 * 文章排行榜 Controller
 *
 * @author PONY
 */
@Tag(name = "文章排行榜接口", description = "按文章数量排行的栏目、组织和用户排行榜。对应模板标签 `LeaderBoardList`、`LeaderBoardPage`。")
@RestController
@RequestMapping({API + "/leader-board", FRONTEND_API + "/leader-board"})
public class LeaderBoardController {
    private final LeaderBoardService service;
    private final SiteService siteService;
    private final SiteResolver siteResolver;

    public LeaderBoardController(LeaderBoardService service, SiteService siteService, SiteResolver siteResolver) {
        this.service = service;
        this.siteService = siteService;
        this.siteResolver = siteResolver;
    }

    private static final List<String> TYPES = List.of(LeaderBoardListDirective.TYPE_CHANNEL,
            LeaderBoardListDirective.TYPE_ORG, LeaderBoardListDirective.TYPE_USER);

    /**
     * 排行的对象。不写时与标签相同，为栏目排行；写错了是调用方的错误（400），不是服务器错误
     */
    private static String validType(@Nullable String type) {
        if (StringUtils.isBlank(type)) {
            return LeaderBoardListDirective.TYPE_CHANNEL;
        }
        if (!TYPES.contains(type)) {
            throw new Http400Exception("Type not support: " + type);
        }
        return type;
    }

    private <T> T query(HttpServletRequest request, BiFunction<LeaderBoardArgs, Map<String, String>, T> handle) {
        Site site = siteResolver.resolve(request);
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        LeaderBoardArgs args = LeaderBoardArgs.of();
        LeaderBoardListDirective.assemble(args, params, site.getId());
        return handle.apply(args, params);
    }

    @Operation(summary = "文章排行榜列表_LeaderBoardList", description = """
            按文章数量排行：每个栏目、组织或用户有多少篇已发布的文章，从多到少排列。默认主题的“排行榜”栏目模板（`channel_leader_board`）
            用 `LeaderBoardList` 标签列出栏目、组织、用户三张排行，各取前 10。按浏览量排的文章排行不用这个接口，
            用“文章列表”接口加 `orderBy=@articleExt-views_desc`。

            匿名可以调用。返回数组，每项有 `id`、`name`、`count`（文章数）；没有数据时为空数组 `[]`。

            - `type` 是排行的对象，不写时为 `channel`：
              - `channel`：本站各栏目的文章数，只算直接在这个栏目里的文章，不含子栏目；`id`、`name` 是栏目的ID和名称。
              - `org`：本站所属组织及其各级下级组织的文章数（按文章的组织）；`name` 是组织名称。
              - `user`：这些组织里的用户各录入了多少篇文章（按文章的创建者）；`name` 是用户的昵称，没有昵称时为用户名。

              写了其它值时返回 400。
            - 组织排行和用户排行按组织圈定范围，不按站点：这些组织、用户在其它站点的文章也计入。`isAllSite=true` 时，
              栏目排行统计全部站点的栏目，组织、用户排行不限组织。
            - 只统计已发布的文章：草稿、待审核、已下线、已归档和回收站里的文章都不计入。
            - `period` 按发布日期限定时间：`day` 今天、`week` 本周（从星期日算起）、`month` 本月、`quarter` 本季、`year` 本年，
              `none` 或其它值不限。`begin`、`end` 自定义时间段，含 `begin`、不含 `end`；写了其中一个时 `period` 不起作用。
            - 没有文章的栏目、组织、用户不列出。不按浏览权限过滤：设了浏览权限的栏目也会列出。
            - 结果缓存 10 分钟，文章数的变化最多 10 分钟后才反映出来。
            - 不写 `limit` 时最多返回 1000 项。

            接口与站点有没有选用排行榜模板无关。默认主题的排行榜模板显示什么，见[主题管理](https://docs.ujcms.com/appearance/theme-manage.html#默认主题的栏目与文章模板)的“默认主题的栏目与文章模板”一节。

            ## 标签使用示例

            `LeaderBoardList` 标签的参数与本接口相同，取到的排行列表交给循环变量。标签不写 `type` 时为 `channel`，其余规则与接口相同。

            ### 栏目排行

            ```freemarker
            [@LeaderBoardList type='channel' limit='10'; list]
            <ol>
              [#list list as bean]
              <li>${bean.name} <span>${bean.count}</span></li>
              [/#list]
            </ol>
            [/@LeaderBoardList]
            ```

            ### 本月发文最多的组织

            ```freemarker
            [@LeaderBoardList type='org' period='month' limit='5'; list]
              [#list list as bean]
              <p>${bean_index + 1}. ${bean.name}：${bean.count} 篇</p>
              [/#list]
            [/@LeaderBoardList]
            ```

            ### 指定时间段

            统计 2026 年发布的文章。`end` 不含这一刻，写下一年的 1 月 1 日。

            ```freemarker
            [@LeaderBoardList type='channel' begin='2026-01-01' end='2027-01-01' limit='10'; list]
              [#list list as bean]
              <p>${bean.name}：${bean.count}</p>
              [/#list]
            [/@LeaderBoardList]
            ```

            ### 栏目排行加上栏目链接

            排行里只有栏目的 `id`、`name`，链接要再用 `Channel` 标签取：

            ```freemarker
            [@LeaderBoardList type='channel' period='year' limit='10'; list]
            <ol>
              [#list list as bean]
              [@Channel id=bean.id; item]
              <li>[#if item??]<a href="${item.url}">${bean.name}</a>[#else]${bean.name}[/#if] ${bean.count}</li>
              [/@Channel]
              [/#list]
            </ol>
            [/@LeaderBoardList]
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "type", description = "排行的对象：`channel` 栏目，`org` 组织，`user` 用户。默认 `channel`；写其它值时返回 400",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点。组织、用户排行按这个站点所属的组织圈定范围",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "period", description = "按发布日期限定时间：`none` 不限，`day` 今天，`week` 本周（从星期日起），`month` 本月，`quarter` 本季，`year` 本年；其它值按不限。写了 `begin` 或 `end` 时不起作用。默认 `none`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "begin", description = "发布日期的起点，含这一刻。如：`2026-01-01`",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(in = ParameterIn.QUERY, name = "end", description = "发布日期的终点，不含这一刻。如：`2027-01-01`",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(in = ParameterIn.QUERY, name = "isAllSite", description = "是否不限站点。`true` 时栏目排行统计全部站点的栏目，组织、用户排行不限组织。写了 `siteId` 时以 `siteId` 为准。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`；小于 1 或大于 1000 时按 1000",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public List<LeaderBoard> list(@Nullable String type, HttpServletRequest request) {
        return query(request, (args, params) -> {
            int offset = Directives.getOffset(params);
            int limit = Directives.getLimit(params);
            return LeaderBoardListDirective.fetchList(service, siteService, validType(type), args, offset, limit);
        });
    }

    @Operation(summary = "文章排行榜分页_LeaderBoardPage", description = """
            分页取文章数量排行，用于排行项较多、要翻页的排行榜页面。规则与“文章排行榜列表”接口相同：

            - `type`：`channel` 栏目（默认）、`org` 组织、`user` 用户，写其它值时返回 400；用户排行的 `name` 是昵称，没有昵称时为用户名。
            - 只统计已发布的文章。
            - `period`（`day`、`week`、`month`、`quarter`、`year`）或 `begin`、`end` 按发布日期限定时间。
            - 组织排行和用户排行按站点所属的组织圈定范围，不按站点。结果缓存 10 分钟。

            只是用 `page`、`pageSize` 分页：`page` 默认 1，`pageSize` 默认 10，最大 1000。

            匿名可以调用。返回分页结果：`content` 是当前页的排行，每项有 `id`、`name`、`count`；`page` 里是 `size`、`number`（从 0 算起）、
            `totalElements`、`totalPages`，数值都是字符串。

            ## 标签使用示例

            `LeaderBoardPage` 标签的参数与本接口相同，取到的分页对象交给循环变量，当前页的排行在 `pagedList.content` 里。
            标签不写 `type` 时为 `channel`；不写 `page`、`pageSize` 时取所在页面的页码和每页条数。

            ### 栏目排行，带名次和翻页条

            全局变量 `page` 是当前页码，名次要加上前面各页的条数：

            ```freemarker
            [@LeaderBoardPage type='channel' period='year'; pagedList]
            <table>
              <tr><th>名次</th><th>栏目</th><th>文章数</th></tr>
              [#list pagedList.content as bean]
              <tr>
                <td>${(page - 1) * pagedList.size + bean_index + 1}</td>
                <td>${bean.name}</td>
                <td>${bean.count}</td>
              </tr>
              [/#list]
            </table>
            [#include '../snippets/page.html'/]
            [/@LeaderBoardPage]
            ```

            ### 组织排行，每页 20 项

            ```freemarker
            [@LeaderBoardPage type='org' pageSize='20'; pagedList]
              [#if pagedList.content?size == 0]
              <p>暂无数据</p>
              [#else]
              [#list pagedList.content as bean]
              <p>${bean.name}：${bean.count} 篇</p>
              [/#list]
              [/#if]
              [#include '../snippets/page.html'/]
            [/@LeaderBoardPage]
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "type", description = "排行的对象：`channel` 栏目，`org` 组织，`user` 用户。默认 `channel`；写其它值时返回 400",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点。组织、用户排行按这个站点所属的组织圈定范围",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "period", description = "按发布日期限定时间：`none` 不限，`day` 今天，`week` 本周（从星期日起），`month` 本月，`quarter` 本季，`year` 本年；其它值按不限。写了 `begin` 或 `end` 时不起作用。默认 `none`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "begin", description = "发布日期的起点，含这一刻。如：`2026-01-01`",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(in = ParameterIn.QUERY, name = "end", description = "发布日期的终点，不含这一刻。如：`2027-01-01`",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(in = ParameterIn.QUERY, name = "isAllSite", description = "是否不限站点。`true` 时栏目排行统计全部站点的栏目，组织、用户排行不限组织。写了 `siteId` 时以 `siteId` 为准。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少条。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/page")
    public Page<LeaderBoard> page(@Nullable String type, HttpServletRequest request) {
        return query(request, (args, params) -> {
            int page = Directives.getPage(params);
            int pageSize = Directives.getPageSize(params);
            return LeaderBoardListDirective.fetchPage(service, siteService, validType(type), args, page, pageSize);
        });
    }
}
