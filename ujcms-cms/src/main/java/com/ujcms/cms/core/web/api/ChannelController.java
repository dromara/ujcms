package com.ujcms.cms.core.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.component.ViewCountService;
import com.ujcms.cms.core.domain.Channel;
import com.ujcms.cms.core.domain.ChannelBuffer;
import com.ujcms.cms.core.domain.Group;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.ChannelBufferService;
import com.ujcms.cms.core.service.ChannelService;
import com.ujcms.cms.core.service.GroupService;
import com.ujcms.cms.core.service.args.ChannelArgs;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.web.directive.ChannelListDirective;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.Views;
import com.ujcms.common.web.exception.Http401Exception;
import com.ujcms.common.web.exception.Http403Exception;
import com.ujcms.common.web.exception.Http404Exception;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;
import static com.ujcms.cms.core.web.frontend.ChannelController.hasAccessPermission;

/**
 * 栏目前台 接口
 *
 * @author PONY
 */
@Tag(name = "栏目接口", description = "栏目的列表、单个栏目、栏目浏览计数与统计数据。对应模板标签 `ChannelList`、`Channel`。")
@RestController
@RequestMapping({API + "/channel", FRONTEND_API + "/channel"})
public class ChannelController {
    private final SiteResolver siteResolver;
    private final ChannelService channelService;
    private final ChannelBufferService bufferService;
    private final ViewCountService viewCountService;
    private final GroupService groupService;

    public ChannelController(SiteResolver siteResolver, ChannelService channelService,
                             ChannelBufferService bufferService, ViewCountService viewCountService,
                             GroupService groupService) {
        this.siteResolver = siteResolver;
        this.channelService = channelService;
        this.bufferService = bufferService;
        this.viewCountService = viewCountService;
        this.groupService = groupService;
    }

    /**
     * 栏目列表。
     */
    @Operation(summary = "栏目列表_ChannelList", description = """
            取一组栏目，用于导航菜单、栏目页的子栏目或同级栏目、侧栏的栏目树、搜索页的栏目下拉框等。
            默认主题的页头导航、栏目页上方的栏目条和搜索页的栏目筛选都是用 `ChannelList` 标签写的。

            匿名可以调用。返回栏目数组，没有符合条件的栏目时为空数组 `[]`。

            - 不写 `parentId`、`parent` 时取站点的一级栏目；写了上级栏目时取它的直接子栏目。
              `isIncludeChildren=true` 时改为取上级栏目自身和它的全部后代栏目（子级、孙级……），不写上级栏目时即站点的全部栏目。
            - `parent` 是上级栏目的别名，找不到这个别名的栏目时返回空数组。`parentId` 和 `parent` 都写时以 `parentId` 为准。
            - 默认按栏目管理里的顺序排列（`order,id`）。整棵树按这个顺序排出来就是先上级、后下级的树形顺序。
              `orderBy` 可以改变顺序，`Q_` 条件可以按其它字段筛选，写法见
              [模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#五、排序-orderby)的“排序：orderBy”一节。
            - 不写 `limit` 时最多返回 1000 个栏目。
            - 列表不按浏览权限过滤：游客不能浏览的栏目也会列出，打开栏目页或取单个栏目时才检查权限，
              见[栏目浏览权限](https://docs.ujcms.com/users/access-control.html#六、模板与接口)的“模板与接口”一节。
            - 列表里的栏目是精简形式：`parent`、`children` 为 `null`，`paths`、`names` 只有栏目自己。
              要取上级、子栏目和完整的层级，用“栏目对象”接口或 `Channel` 标签。
            - `hasChildren`（有没有子栏目）只在按上级栏目取、且没有写 `isIncludeChildren=true` 时有值。

            ## 标签使用示例

            `ChannelList` 标签的参数与本接口相同，取到的栏目列表交给循环变量。

            ### 导航菜单：一级栏目，当前栏目高亮

            `channel` 是栏目页、文章页上的当前栏目，`channel.paths[0]` 是它所属的一级栏目。

            ```freemarker
            <nav>
              <a href="${site.url}">首页</a>
              [@ChannelList isNav='true'; navList]
              [#list navList as nav]
                [#assign active = channel?? && ((channel.paths[0].id)!0) == nav.id/]
                <a href="${nav.url}"[#if nav.targetBlank] target="_blank"[/#if][#if active] class="active"[/#if]>${nav.name}</a>
              [/#list]
              [/@ChannelList]
            </nav>
            ```

            ### 栏目页的栏目条：一级栏目列子栏目，子栏目列同级栏目

            ```freemarker
            [#assign parent = channel.parent!channel/]
            <ul>
              <li><a href="${parent.url}"[#if parent.id == channel.id] class="active"[/#if]>全部</a></li>
              [@ChannelList parentId=parent.id isNav='true'; list]
              [#list list as bean]
              <li><a href="${bean.url}"[#if bean.id == channel.id] class="active"[/#if]>${bean.name}</a></li>
              [/#list]
              [/@ChannelList]
            </ul>
            ```

            ### 按别名取某个栏目的子栏目

            ```freemarker
            [@ChannelList parent='news' limit='6'; list]
              [#list list as bean]
              <a href="${bean.url}">${bean.name}</a>
              [/#list]
            [/@ChannelList]
            ```

            ### 两级下拉菜单

            ```freemarker
            [@ChannelList isNav='true'; channels]
            <ul class="menu">
              [#list channels as parent]
              <li>
                <a href="${parent.url}">${parent.name}</a>
                [#if parent.hasChildren]
                [@ChannelList parentId=parent.id isNav='true'; subs]
                <ul class="submenu">
                  [#list subs as sub]
                  <li><a href="${sub.url}">${sub.name}</a></li>
                  [/#list]
                </ul>
                [/@ChannelList]
                [/#if]
              </li>
              [/#list]
            </ul>
            [/@ChannelList]
            ```

            ### 整个站点的栏目树（网站地图）

            `depth` 是栏目的层级，一级栏目为 1，可以用来缩进。

            ```freemarker
            [@ChannelList isIncludeChildren='true'; list]
            <ul class="sitemap">
              [#list list as bean]
              <li class="depth-${bean.depth}"><a href="${bean.url}">${bean.name}</a></li>
              [/#list]
            </ul>
            [/@ChannelList]
            ```

            ### 搜索页的栏目下拉框

            只列出允许搜索的栏目，选中项来自地址参数 `channelId`：

            ```freemarker
            <select name="channelId">
              <option value="">全部栏目</option>
              [@ChannelList isNav='true' isAllowSearch='true'; list]
              [#list list as item]
              <option value="${item.id?c}"[#if (Params.channelId!'') == item.id?c] selected[/#if]>${item.name}</option>
              [/#list]
              [/@ChannelList]
            </select>
            ```

            ### 其它站点的栏目

            ```freemarker
            [@ChannelList siteId=defaultSite.id isNav='true'; list]
              [#list list as bean]
              <a href="${bean.url}">${bean.name}</a>
              [/#list]
            [/@ChannelList]
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "parent", description = "上级栏目的别名，如：`news`。找不到这个别名的栏目时返回空列表",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "parentId", description = "上级栏目ID。与 `parent` 都写时以它为准。都不写时取一级栏目",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "isNav", description = "是否导航菜单（栏目的“导航菜单”开关）。`true` 只取导航菜单里的栏目，`false` 只取不在导航菜单里的。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isReal", description = "是否文章栏目。`true` 只取可以发文章的栏目，`false` 只取非文章栏目。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isAllowSearch", description = "是否允许搜索（栏目的“允许搜索”开关）。搜索页的栏目筛选写 `true`。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isIncludeChildren", description = "是否包含全部后代栏目。`true` 时取上级栏目自身和它的子级、孙级等全部栏目，不写上级栏目时取站点的全部栏目；`false` 时只取直接子栏目。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `order,id`（栏目管理里的顺序）。如：`order_desc`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public List<Channel> list(HttpServletRequest request) {
        Site site = siteResolver.resolve(request);
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        ChannelArgs args = ChannelArgs.of(QueryUtils.getPublicQueryMap(params));
        ChannelListDirective.assemble(args, params, site.getId(), channelService);
        return ChannelListDirective.selectList(channelService, args, params);
    }

    /**
     * 按 ID 获取栏目。
     */
    @Operation(summary = "栏目对象_Channel", description = """
            按 ID 取一个栏目的完整数据：上级栏目 `parent`、子栏目 `children`、从一级栏目到它自己的层级 `paths`（面包屑）、
            单页栏目的正文 `text`、自定义字段 `customs` 等。前后端分离的栏目页用它取栏目；按别名取用“栏目对象BySlug”接口。

            匿名可以调用，但要有这个栏目的浏览权限：游客没有权限时返回 401，已登录的会员所在的用户组没有权限时返回 403，
            与打开栏目页的规则相同，见[栏目浏览权限](https://docs.ujcms.com/users/access-control.html#六、模板与接口)的“模板与接口”一节。
            栏目不存在时返回 200 和空的响应体，不是 404。

            ## 标签使用示例

            `Channel` 标签按 `id` 或别名 `slug` 取一个栏目交给循环变量，`id`、`slug` 必须写一个。按别名取时可以写 `siteId`
            取其它站点的栏目，不写为当前站点。取不到时循环变量为空，要先判断。标签不检查浏览权限：
            不要用它把需要登录才能看的栏目内容放到公开的页面上。

            栏目页、文章页里已经有当前栏目 `channel`，不必再用标签去取。

            ### 按别名取栏目，输出名称和链接

            ```freemarker
            [@Channel slug='news'; bean]
              [#if bean??]<a href="${bean.url}">${bean.name}</a>[/#if]
            [/@Channel]
            ```

            ### 把单页栏目的正文放在首页

            单页栏目（如“关于我们”）的正文是 HTML，原样输出要放在 `[#noescape]` 里：

            ```freemarker
            [@Channel slug='about-us'; about]
            [#if about??]
            <section>
              <h2><a href="${about.url}">${about.name}</a></h2>
              [#noescape]${about.text!}[/#noescape]
            </section>
            [/#if]
            [/@Channel]
            ```

            ### 面包屑

            `paths` 是从一级栏目到当前栏目的列表：

            ```freemarker
            <nav class="breadcrumb">
              <a href="${site.url}">首页</a>
              [#list channel.paths as item]
              › <a href="${item.url}">${item.name}</a>
              [/#list]
            </nav>
            ```

            ### 子栏目

            单个栏目对象的 `children` 是它的子栏目列表；列表接口、`ChannelList` 标签里的栏目没有这一项，用 `hasChildren` 判断。

            ```freemarker
            [@Channel slug='news'; news]
            [#if news?? && news.children?size gt 0]
              [#list news.children as sub]
              <a href="${sub.url}">${sub.name}</a>
              [/#list]
            [/#if]
            [/@Channel]
            ```

            ### 栏目的自定义字段

            栏目模型里加的字段在 `customs` 里，按字段代码取，如代码为 `phone` 的字段：

            ```freemarker
            [@Channel slug='about-us'; bean]
              电话：${(bean.customs['phone'])!}
            [/@Channel]
            ```
            """)
    @ApiResponses(value = {@ApiResponse(description = "栏目对象")})
    @GetMapping("/{id:[\\d]+}")
    public Channel show(@Parameter(description = "栏目ID") @PathVariable Long id) {
        return validateAccess(channelService.select(id));
    }

    /**
     * 按别名获取栏目。
     */
    @Operation(summary = "栏目对象BySlug_Channel", description = """
            按别名取一个栏目的完整数据，返回的内容和权限规则与“栏目对象”接口相同：没有浏览权限时游客返回 401、
            已登录的会员返回 403，栏目不存在时返回 200 和空的响应体。别名在一个站点内唯一，不写 `siteId` 时在当前站点里找。

            前后端分离的站点用别名做栏目页的地址时（如 `/channel/news`），用它按地址里的别名取栏目。

            ## 标签使用示例

            模板里用 `Channel` 标签的 `slug` 参数：

            ```freemarker
            [@Channel slug='news'; bean]
              [#if bean??]<a href="${bean.url}">${bean.name}</a>[/#if]
            [/@Channel]
            ```

            取其它站点里的栏目：

            ```freemarker
            [@Channel slug='news' siteId=defaultSite.id; bean]
              [#if bean??]<a href="${bean.url}">${bean.name}</a>[/#if]
            [/@Channel]
            ```
            """)
    @ApiResponses(value = {@ApiResponse(description = "栏目对象")})
    @GetMapping("/slug/{slug}")
    public Channel slug(@Parameter(description = "栏目别名，如：`news`") @PathVariable String slug,
                         @Parameter(description = "站点ID。不写时为当前站点（按访问的域名或子目录确定）") Long siteId,
                         HttpServletRequest request) {
        if (siteId == null) {
            siteId = siteResolver.resolve(request).getId();
        }
        return validateAccess(channelService.findBySiteIdAndSlug(siteId, slug));
    }

    /**
     * 检查栏目浏览权限。与前台栏目页保持一致：未登录用户使用游客组权限
     */
    @Nullable
    private Channel validateAccess(@Nullable Channel channel) {
        if (channel == null) {
            return null;
        }
        User user = Contexts.findCurrentUser();
        if (user == null) {
            Group anonGroup = groupService.getAnonymous();
            if (!hasAccessPermission(anonGroup, channel.getSiteId(), channel.getId(), groupService)) {
                throw new Http401Exception();
            }
        } else if (!hasAccessPermission(user.getGroup(), channel.getSiteId(), channel.getId(), groupService)) {
            throw new Http403Exception("Channel access forbidden. ID: " + channel.getId());
        }
        return channel;
    }

    @Operation(summary = "栏目浏览计数。栏目页打开时调用，浏览次数加 1", description = """
            栏目页每打开一次调用一次：这个栏目的浏览次数和栏目页浏览次数加 1，所属站点和各级上级栏目的浏览次数也各加 1。
            返回栏目页浏览次数（`selfViews`）。栏目页生成了静态页、或被 CDN 缓存时，服务器不再渲染页面，浏览次数只能这样统计，
            默认主题的各个栏目页都在页面底部调用它。

            匿名可以调用，不检查浏览权限。栏目不存在时返回 `0`。

            新增的次数先累积在内存里，大约每分钟写入数据库一次。返回值和模板里的 `channel.views`、`channel.selfViews`
            是已经写入数据库的次数，不含最近这一分钟。只读取次数、不计数用“栏目统计数据”接口。

            ## 接口调用示例

            栏目页模板的末尾：

            ```freemarker
            <script nonce="${csp_nonce!''}">
              fetch('${api}/channel/view/${channel.id?c}').catch(() => {});
            </script>
            ```

            计数的同时显示栏目页的浏览次数：

            ```freemarker
            <span id="channelViews">${channel.selfViews}</span>
            <script nonce="${csp_nonce!''}">
              fetch('${api}/channel/view/${channel.id?c}')
                .then(response => response.json())
                .then(views => { document.getElementById('channelViews').textContent = views; })
                .catch(() => {});
            </script>
            ```
            """)
    @GetMapping("/view/{id:[\\d]+}")
    public long view(@Parameter(description = "栏目ID") @PathVariable Long id) {
        return viewCountService.viewChannel(id);
    }

    @Operation(summary = "栏目统计数据。读取浏览次数，不计数", description = """
            读取一个栏目的浏览次数：`views` 是栏目及其全部下级栏目、文章的总浏览次数，`selfViews` 只算栏目页本身。
            不增加次数。生成了静态页的栏目页要显示最新的次数时，用它在浏览器里取。

            匿名可以调用，浏览权限与“栏目对象”接口相同：游客没有权限时返回 401，已登录的会员没有权限时返回 403。
            栏目不存在时返回 404。次数大约每分钟写入数据库一次，不含最近这一分钟新增的。

            ## 接口调用示例

            ```freemarker
            浏览 <span id="channelViews"></span> 次
            <script nonce="${csp_nonce!''}">
              fetch('${api}/channel/buffer/${channel.id?c}')
                .then(response => response.json())
                .then(buffer => { document.getElementById('channelViews').textContent = buffer.views; })
                .catch(() => {});
            </script>
            ```
            """)
    @GetMapping("/buffer/{id:[\\d]+}")
    public ChannelBuffer buffer(@Parameter(description = "栏目ID") @PathVariable Long id) {
        // 与栏目对象一致：无浏览权限的栏目不返回统计数据
        ChannelBuffer buffer = validateAccess(channelService.select(id)) != null ? bufferService.select(id) : null;
        if (buffer == null) {
            throw new Http404Exception("ChannelBuffer not found. id=" + id);
        }
        return buffer;
    }
}
