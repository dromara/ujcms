package com.ujcms.cms.core.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.component.ArticleAccessGuard;
import com.ujcms.cms.core.component.LangAlternateService;
import com.ujcms.cms.core.component.ViewCountService;
import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.Channel;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.SiteBuffer;
import com.ujcms.cms.core.service.ArticleService;
import com.ujcms.cms.core.service.ChannelService;
import com.ujcms.cms.core.service.SiteBufferService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.service.args.SiteArgs;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.web.directive.SiteListDirective;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.Views;
import com.ujcms.common.web.exception.Http404Exception;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 站点前台 接口
 *
 * @author PONY
 */
@Tag(name = "站点接口", description = "站点列表、单个站点、当前站点、当前页面的语言备选，以及站点访问量的计数与读取。对应模板标签 `SiteList`、`Site`、`LangSiteList`。")
@RestController
@RequestMapping({API + "/site", FRONTEND_API + "/site"})
public class SiteController {
    private final SiteResolver siteResolver;
    private final SiteBufferService bufferService;
    private final ViewCountService viewCountService;
    private final LangAlternateService langAlternateService;
    private final ChannelService channelService;
    private final ArticleService articleService;
    private final ArticleAccessGuard articleAccessGuard;
    private final SiteService service;

    public SiteController(SiteResolver siteResolver, SiteBufferService bufferService,
                          ViewCountService viewCountService, LangAlternateService langAlternateService,
                          ChannelService channelService, ArticleService articleService,
                          ArticleAccessGuard articleAccessGuard, SiteService service) {
        this.siteResolver = siteResolver;
        this.bufferService = bufferService;
        this.viewCountService = viewCountService;
        this.langAlternateService = langAlternateService;
        this.channelService = channelService;
        this.articleService = articleService;
        this.articleAccessGuard = articleAccessGuard;
        this.service = service;
    }

    /**
     * 站点列表。
     */
    @Operation(summary = "站点列表_SiteList", description = """
            取一组站点，用于站群导航、页脚的“相关网站”下拉框、某个站点的下级站点列表等。默认主题没有用到它。
            社区版、基础版只有安装时建立的一个站点，多站点需要商业版标准版，见
            [多站点](https://docs.ujcms.com/content/multisite.html#八、模板与接口)的“模板与接口”一节。

            匿名可以调用。返回站点数组，没有符合条件的站点时为空数组 `[]`。只返回开启的站点，已关闭的站点不列出。

            - 不写 `parentId` 时取顶层站点（没有上级站点的站点）；写了时取它的直接下级站点。
              `isIncludeChildren=true` 时改为取 `parentId` 站点自身和它的各级下级站点，不写 `parentId` 时即全部站点。
            - 默认按站点管理里的顺序排列（`order,id`），整棵树按这个顺序排出来就是先上级、后下级的树形顺序。
              `orderBy` 可以改变顺序，`Q_` 条件可以按其它字段筛选，写法见
              [模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#五、排序-orderby)的“排序：orderBy”一节。
            - 不写 `limit` 时最多返回 1000 个站点。
            - 列表不看组织：所有开启的站点都会列出，与控制台里谁能进入哪个站点无关。
            - `url` 是站点首页的地址，没有打开多域名时不带域名（如 `/`、`/product`）；`fullUrl` 始终带协议、域名和端口，
              链到其它域名的站点时用它。
            - `depth` 是站点的层级，顶层站点为 1。`hasChildren`（有没有下级站点）只在没有写 `isIncludeChildren=true` 时有值。

            ## 标签使用示例

            `SiteList` 标签的参数与本接口相同，取到的站点列表交给循环变量。

            ### 当前站点的下级站点

            ```freemarker
            [@SiteList parentId=site.id; subs]
            [#if subs?size gt 0]
            <ul>
              [#list subs as s]
              <li><a href="${s.fullUrl}" target="_blank">${s.name}</a></li>
              [/#list]
            </ul>
            [/#if]
            [/@SiteList]
            ```

            ### 站群导航：全部站点，按层级缩进，当前站点高亮

            ```freemarker
            [@SiteList isIncludeChildren='true'; sites]
            <ul class="site-tree">
              [#list sites as s]
              <li class="depth-${s.depth}">
                <a href="${s.fullUrl}"[#if s.id == site.id] aria-current="page"[/#if]>${s.name}</a>
              </li>
              [/#list]
            </ul>
            [/@SiteList]
            ```

            ### 页脚的“站群导航”下拉框

            选中后在新窗口打开所选站点，脚本放在带 nonce 的 `<script>` 里：

            ```freemarker
            <select id="siteNav" aria-label="站群导航">
              <option value="">站群导航</option>
              [@SiteList isIncludeChildren='true'; sites]
              [#list sites as s]
              [#if s.id != site.id]<option value="${s.fullUrl}">${s.name}</option>[/#if]
              [/#list]
              [/@SiteList]
            </select>
            <script nonce="${csp_nonce!''}">
              document.getElementById('siteNav').addEventListener('change', function () {
                if (this.value) window.open(this.value, '_blank');
              });
            </script>
            ```

            ### 带 LOGO 和简介的站点卡片

            ```freemarker
            [@SiteList parentId=site.id limit='8'; subs]
            <div class="site-cards">
              [#list subs as s]
              <a href="${s.fullUrl}" class="card">
                [#if s.logo?has_content]<img src="${s.logo}" alt="${s.name}">[/#if]
                <strong>${s.name}</strong>
                [#if s.description?has_content]<p>${s.description}</p>[/#if]
              </a>
              [/#list]
            </div>
            [/@SiteList]
            ```

            ### 标签特有的参数 / 与接口的区别

            - `status`：站点状态，`0` 开启、`1` 关闭，多个用英文逗号分隔（如 `status='0,1'` 取全部站点）。不写时只取开启的站点。
              接口不认这个参数，始终只返回开启的站点。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "parentId", description = "上级站点ID。不写时取顶层站点；写了且 `isIncludeChildren` 不为 `true` 时取它的直接下级站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "isIncludeChildren", description = "是否包含各级下级站点。`true` 时取 `parentId` 站点自身和它的全部下级站点，不写 `parentId` 时取全部站点；`false` 时只取直接下级。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `order,id`（站点管理里的顺序）。如：`order_desc`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @GetMapping
    @JsonView(Views.List.class)
    public List<Site> list(HttpServletRequest request) {
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        SiteArgs args = SiteArgs.of(QueryUtils.getPublicQueryMap(params));
        SiteListDirective.assemble(args, params);
        // 前台接口只允许获取正常状态的站点
        args.status(Collections.singletonList(Site.STATUS_NORMAL));
        return SiteListDirective.selectList(service, args, params);
    }

    /**
     * 当前站点。
     */
    @Operation(summary = "当前站点。按访问的域名和子目录确定的站点", description = """
            取“当前站点”的完整数据：名称、首页地址 `url` / `fullUrl`、LOGO、SEO 标题和关键词、语言 `lang` / `langTag`、
            站点自定义设置 `customs`，以及评论、留言、投稿、无障碍工具条等功能的站点设置（如 `comment`、`messageBoard`、
            `accessibility`）。前后端分离的站点、小程序启动时用它确定自己是哪个站点并取站点信息。
            模板里不需要它：每个页面都有全局变量 `site`，就是同样确定出来的当前站点。

            匿名可以调用。站点按下面的顺序确定：

            - 不写 `subDir`：取域名与请求的 Host 相同、子目录为空的站点；没有这样的站点时（如用服务器 IP、`localhost` 访问，
              或反向代理没有把 Host 传给程序），取 **配置 → 全局设置 › 基础设置** 里的 **默认站点**。
            - 写了 `subDir`：先取域名与 Host 相同、子目录为 `subDir` 的站点；没有时，如果全部站点里只有一个站点用这个子目录，取那个站点；
              都不成立时返回 404，提示“访问路径不存在（没有匹配的页面，也没有子目录为 … 的站点）”。
            - 确定的站点已关闭时返回 503，提示“站点被禁用：站点名称(ID:站点ID)”。

            接口地址 `/api/site/current` 里没有子目录，所以子目录站点（如 `https://www.example.com/en`）要用 `subDir=en` 指定，
            否则取到的是同一域名下子目录为空的站点。模板页面的地址带着子目录（如 `/en/channel/news`），系统按地址里的子目录确定 `site`，
            顺序相同，见[多语言站点](https://docs.ujcms.com/content/multilingual.html#系统如何根据请求定位站点)的“系统如何根据请求定位站点”一节。

            其它接口（栏目列表、区块项列表等）不写 `siteId` 时也是按 Host 取站点、取不到时用默认站点，但它们不认 `subDir`：
            要取子目录站点的数据，先用本接口取得站点 `id`，再作为 `siteId` 传给它们。

            ## 注意事项

            - 返回的是公开数据，任何人都能读取。不要在站点自定义设置里存放密码、密钥等不能公开的内容。
            - ID 类字段（`id`、`parentId`、`langParentId` 等）和长整数（`views`、`selfViews`）在 JSON 里是字符串。
            - 多域名的前后端分离站点，由服务器端代为调用时要把访客请求的 Host 原样转给程序，否则按代为调用时的 Host 确定站点，
              通常落到默认站点。
            """)
    @ApiResponses(value = {@ApiResponse(description = "站点对象")})
    @GetMapping("/current")
    public Site current(@Parameter(description = "站点子目录，如：`en`。不写时按请求的域名（Host）确定站点，取不到时为默认站点") String subDir,
                        HttpServletRequest request) {
        // multilingual P2：统一走解析器，API 客户端获得组合寻址行为，请求/响应契约不变
        return siteResolver.resolve(request, subDir);
    }

    /**
     * 当前页面的语言备选。
     */
    @Operation(summary = "当前页面的语言备选_LangSiteList。语言切换器和 hreflang 用的各语言版本地址", description = """
            多语言网站由几个站点组成，每种语言一个，用“语言组”关联。本接口取一个页面在语言组各站点里的对应地址，
            用于语言切换器和 `<link rel="alternate" hreflang>`。默认主题页头的语言切换器和 `<head>` 里的 `hreflang`
            都是用 `LangSiteList` 标签写的。标签和接口各版本都能用，但一个语言组至少有两个站点，要用上需要商业版标准版的多站点功能，
            见[多语言主题](https://docs.ujcms.com/theme/multilingual-theme.html#四、公开-api)的“公开 API”一节。

            匿名可以调用。返回数组，语言组里每个开启的站点一项，按站点管理里的顺序排列；当前站点也在其中。
            站点不属于任何语言组时只有当前站点一项。每项的字段：

            - `siteId`：站点 ID（字符串）；`name`：站点名称；`lang`：语言标签，如 `zh-CN`、`en`；
            - `url`：对应页面的站内地址，没有打开多域名时不带域名；`fullUrl`：带协议、域名和端口的完整地址，`hreflang` 用它；
            - `exact`：`true` 表示对应页面就是这个页面的另一种语言版本；`false` 表示找不到对应页面，退到了对方的栏目或首页；
            - `current`：是不是当前站点。当前站点那一项的地址就是这个页面自身，`exact` 为 `true`。

            页面与对应地址：

            - 都不写 `channel`、`articleId` 时按首页计算：对方站点的首页，`exact` 为 `true`。
            - 写 `channel`（栏目别名，不是栏目 ID）按栏目页计算：对方站点里别名相同的栏目，`exact` 为 `true`；没有时取最近一个
              在对方有同别名栏目的上级栏目，再没有取对方首页，`exact` 为 `false`。
            - 写 `articleId` 按文章页计算：已关联、已发布（或已归档）的译文，`exact` 为 `true`；没有这样的译文时按文章所在的栏目
              同上找栏目或首页，`exact` 为 `false`。
              两个都写时以 `articleId` 为准。
            - 站点按“当前站点”接口的规则确定：写了 `subDir` 按 Host 加子目录，否则按 Host，取不到时为默认站点。
              文章不属于这个站点、或这个站点里没有这个别名的栏目时返回 404；`subDir` 找不到站点时也返回 404。
            - 文章要访问者读得到，规则与打开文章页相同：未发布的文章返回 404；访问者没有文章所在栏目的浏览权限时，
              游客返回 401，已登录的会员返回 403。

            用于 SEO 的 `hreflang` 只能输出 `exact` 为 `true` 的项，并保留当前页面的自引用；`x-default` 取其中的第一项。
            计算规则见[多语言主题](https://docs.ujcms.com/theme/multilingual-theme.html#一、语言备选怎样计算)的“语言备选怎样计算”一节。

            ## 标签使用示例

            `LangSiteList` 标签把当前页面的语言备选列表交给循环变量。标签不需要写页面：它直接读取所在页面的 `article`（文章页）、
            `channel`（栏目页）和 `isHome`（首页），搜索、标签等其它页面按对方首页计算，`exact` 为 `false`。
            列表中每一项有 `lang`、`url`、`fullUrl`、`exact`、`current`，以及完整的站点对象 `site`（接口只给 `siteId`、`name`），
            可以取 `alt.site.name`、`alt.site.logo` 等。

            ### 语言切换器

            只有一个站点时不显示：

            ```freemarker
            [@LangSiteList; alternates]
            [#if alternates?size gt 1]
            <nav class="lang-switch" aria-label="Language">
              [#list alternates as alt]
              <a href="${alt.url}" hreflang="${alt.lang}" lang="${alt.lang}"[#if alt.current] aria-current="page"[/#if]>${alt.site.name}</a>
              [/#list]
            </nav>
            [/#if]
            [/@LangSiteList]
            ```

            ### 用字典“站点语言”显示语言名称

            默认主题页头的写法：从字典 `sys_site_lang` 读出语言名称（如“简体中文”“English”），查不到时显示语言标签。
            名称在 **配置 → 字典管理** 的“站点语言”里修改。

            ```freemarker
            [@LangSiteList; alternates]
            [#if alternates?size gt 1]
            [#assign langNames = {}/]
            [@DictList type='sys_site_lang' limit='100'; langs]
            [#list langs as d][#assign langNames = langNames + {(d.value)!'': d.name}/][/#list]
            [/@DictList]
            <ul class="lang-menu">
              [#list alternates as alt]
              <li><a href="${alt.url}" hreflang="${alt.lang}" lang="${alt.lang}"[#if alt.current] aria-current="true"[/#if]>${langNames[alt.lang]!alt.lang}</a></li>
              [/#list]
            </ul>
            [/#if]
            [/@LangSiteList]
            ```

            ### hreflang 与 x-default

            放在 `<head>` 里。`isExactOnly=true` 只留精确对应的项；至少两项时才输出，`x-default` 取第一项：

            ```freemarker
            [@LangSiteList isExactOnly=true; alternates]
            [#if alternates?size gt 1]
            [#list alternates as alt]
            <link rel="alternate" hreflang="${alt.lang}" href="${alt.fullUrl}">
            [/#list]
            <link rel="alternate" hreflang="x-default" href="${alternates[0].fullUrl}">
            [/#if]
            [/@LangSiteList]
            ```

            ### 只列其它语言

            `isIncludeSelf=false` 去掉当前站点，适合页头一行“English | 日本語”式的链接：

            ```freemarker
            [@LangSiteList isIncludeSelf=false; others]
            [#list others as alt]
            <a href="${alt.url}" hreflang="${alt.lang}" lang="${alt.lang}">${alt.site.name}</a>[#sep] | [/#sep]
            [/#list]
            [/@LangSiteList]
            ```

            ### 标签特有的参数 / 与接口的区别

            - `isExactOnly`：是否只取精确对应的项（`exact` 为 `true`）。默认 `false`；输出 `hreflang` 时必须写 `true`。
            - `isIncludeSelf`：是否包含当前站点那一项。默认 `true`。
            - `siteId`：按另一个站点计算语言备选，页面仍是所在页面。默认当前站点；站点不存在时为空列表。
            - 标签没有 `subDir`、`channel`、`articleId` 参数，页面取自所在页面的 `article`、`channel`、`isHome`，
              用 `[#assign]` 改这几个变量不起作用。接口没有 `isExactOnly`、`isIncludeSelf`，按 `exact`、`current` 自行过滤。

            ## 注意事项

            - 关闭的站点不出现在列表里。
            - 静态页里的切换器和 `hreflang` 是生成时的结果：关联译文、修改栏目别名后要重新生成静态页。
            - 多域名的前后端分离站点要把访客请求的 Host 原样转给程序；用子目录区分语言的，要写 `subDir`。
            """)
    @GetMapping("/langs")
    public List<LangAlternateResult> langs(@Parameter(description = "站点子目录，如：`en`。不写时按请求的域名（Host）确定站点，取不到时为默认站点") @Nullable String subDir,
                                           @Parameter(description = "栏目别名（不是栏目ID），如：`news`。写了时按这个栏目的栏目页计算；当前站点里没有这个别名的栏目时返回 404") @Nullable String channel,
                                           @Parameter(description = "文章ID。写了时按这篇文章的文章页计算，与 `channel` 都写时以它为准；文章不存在、不属于当前站点或未发布时返回 404，访问者不能浏览文章所在的栏目时返回 401 或 403") @Nullable Long articleId,
                                           HttpServletRequest request) {
        Site site = siteResolver.resolve(request, subDir);
        Article articleBean = null;
        Channel channelBean = null;
        if (articleId != null) {
            articleBean = articleService.select(articleId);
            if (articleBean == null || !site.getId().equals(articleBean.getSiteId())) {
                throw new Http404Exception(Article.NOT_FOUND + articleId);
            }
            // 与阅读文章同一道判定：读不到的文章，它的译文地址也不给
            articleAccessGuard.check(articleBean, Contexts.findCurrentUser(), false);
            articleBean.setSite(site);
        } else if (StringUtils.isNotBlank(channel)) {
            channelBean = channelService.findBySiteIdAndSlug(site.getId(), channel);
            if (channelBean == null) {
                throw new Http404Exception(Channel.NOT_FOUND + channel);
            }
            channelBean.setSite(site);
        }
        boolean isHome = articleBean == null && channelBean == null;
        // 瘦 DTO：本端点匿名高频，完整 Site JSON 过大
        return langAlternateService.listAlternates(site, channelBean, articleBean, isHome).stream()
                .map(alternate -> new LangAlternateResult(alternate.getSite().getId(), alternate.getSite().getName(),
                        alternate.getLang(), alternate.getUrl(), alternate.getFullUrl(),
                        alternate.isExact(), alternate.isCurrent()))
                .toList();
    }

    /**
     * 语言备选项响应
     */
    @Schema(name = "SiteController.LangAlternateResult", description = "语言备选项：语言组里的一个站点，以及当前页面在这个站点的对应地址")
    public record LangAlternateResult(
            @Schema(description = "站点ID") Long siteId,
            @Schema(description = "站点名称") String name,
            @Schema(description = "语言标签（BCP 47），如 `zh-CN`、`en`。`hreflang` 属性的值") String lang,
            @Schema(description = "对应页面的站内地址。没有打开多域名时不带域名，如 `/en/channel/news`") String url,
            @Schema(description = "对应页面的完整地址，带协议、域名和端口。`hreflang` 和跨域名链接用它") String fullUrl,
            @Schema(description = "是否精确对应。`true`：对应页面就是当前页面的另一种语言版本；`false`：找不到对应页面，退到了对方的栏目或首页。`hreflang` 只能输出为 `true` 的项") boolean exact,
            @Schema(description = "是否当前站点。当前站点那一项的地址就是当前页面自身") boolean current) {
    }

    /**
     * 按 ID 获取站点。
     */
    @Operation(summary = "站点对象_Site", description = """
            按 ID 取一个站点的完整数据，字段与“当前站点”接口相同：名称、首页地址 `url` / `fullUrl`、LOGO、SEO 信息、语言、
            自定义设置 `customs`、上级站点 `parent`、从顶层站点到它自己的层级 `paths` 等。前后端分离的站群要显示其它站点的信息时用它。

            匿名可以调用。站点不存在或已关闭时返回 404。

            ## 标签使用示例

            `Site` 标签按 `id` 取一个站点交给循环变量，`id` 必须写。取不到时循环变量为空，要先判断。
            与接口不同，标签也能取到已关闭的站点，需要时用 `bean.enabled` 判断（开启时为 `true`）。
            当前站点、默认站点不必用标签去取，模板里有全局变量 `site`、`defaultSite`；当前站点的上级站点是 `site.parent`。

            ### 按 ID 链接到站群里的某个站点

            站点 ID 在 **系统 → 站点管理** 的列表里查看（ID 列默认隐藏，在工具栏的 **列设置** 里打开）：

            ```freemarker
            [@Site id='5'; s]
              [#if s?? && s.enabled]<a href="${s.fullUrl}" target="_blank">${s.name}</a>[/#if]
            [/@Site]
            ```

            ### 语言版本链接回主站点

            语言组里的语言版本站点有 `langParentId`（主站点的 ID），主站点和不属于语言组的站点没有：

            ```freemarker
            [#if site.langParentId??]
            [@Site id=site.langParentId; master]
              [#if master??]<a href="${master.fullUrl}" hreflang="${master.langTag}">${master.name}</a>[/#if]
            [/@Site]
            [/#if]
            ```

            ### 读取另一个站点的 LOGO 和自定义设置

            站点自定义设置在 `customs` 里，按字段代码取，如代码为 `phone` 的字段：

            ```freemarker
            [@Site id='5'; s]
            [#if s??]
              [#if s.logo?has_content]<img src="${s.logo}" alt="${s.name}">[/#if]
              <span>电话：${(s.customs['phone'])!}</span>
            [/#if]
            [/@Site]
            ```
            """)
    @ApiResponses(value = {@ApiResponse(description = "站点对象")})
    @GetMapping("/{id:[\\d]+}")
    public Site show(@Parameter(description = "站点ID") @PathVariable Long id) {
        Site site = service.select(id);
        // 前台接口只允许获取正常状态的站点
        if (site == null || !site.isEnabled()) {
            throw new Http404Exception("Site not found. ID: " + id);
        }
        return site;
    }

    /**
     * 站点浏览计数。
     */
    @Operation(summary = "站点浏览计数。页面打开时调用，站点访问量加 1", description = """
            页面每打开一次调用一次：站点的总访问量 `views`、今日访问量 `todayViews` 和本接口自己的计数 `selfViews` 各加 1，
            同时返回站点的各项计数。文章页、栏目页、专题页调用各自的浏览计数接口时已经给站点加了 1，
            其它页面（首页、搜索页、标签页、会员中心等）用本接口计数。页面生成了静态页、或被 CDN 缓存时，服务器不再渲染页面，
            访问量只能这样统计。默认主题的页脚在这些页面上调用它，并在页脚显示今日、昨日和总访问量。

            匿名可以调用。不去重，同一个访客刷新页面会重复计数。不检查站点是否开启。站点不存在时返回 200 和空的响应体，不计数。

            返回站点计数对象：

            - `views`：总访问量，文章、栏目、专题、站点四个计数接口计入的次数之和；
            - `todayViews`、`yesterdayViews`：今日、昨日的访问量，每天把今日的数字转为昨日、今日从 0 算起；
            - `maxViews`、`maxDate`：截至昨天的单日最高访问量及其日期；
            - `selfViews`：只经本接口计入的次数；
            - `id`：站点 ID。

            `id`、`views`、`selfViews` 在 JSON 里是带引号的字符串（如 `"views":"128"`），计算前先转成数字。
            新增的次数先累积在内存里，大约每分钟写入数据库一次；返回的是已经写入数据库的数字，不含最近这一分钟（包括这一次）。
            只读取、不计数用“站点统计数据”接口。计数规则见
            [访问统计与浏览量](https://docs.ujcms.com/seo/visit-statistics.html#四、文章、栏目和站点的浏览量)的“文章、栏目和站点的浏览量”一节。

            ## 接口调用示例

            ### 页脚显示访问量：本页没有计过数时计数，否则只读取

            默认主题 `snippets/footer.html` 的写法。文章页、栏目页、专题页的模板开头写了 `[#assign pageViewCounted = true/]`，
            页脚见到它就改用只读的 `buffer` 接口，其余页面调用本接口计数，避免一次打开给站点加 2：

            ```freemarker
            今日 <span id="siteTodayViews">-</span>，昨日 <span id="siteYesterdayViews">-</span>，总访问量 <span id="siteViews">-</span>
            <script nonce="${csp_nonce!''}">
              fetch('${api}/site/${(pageViewCounted!false)?then('buffer', 'view')}/${site.id?c}')
                .then(response => response.json())
                .then(d => {
                  document.getElementById('siteTodayViews').textContent = d.todayViews;
                  document.getElementById('siteYesterdayViews').textContent = d.yesterdayViews;
                  document.getElementById('siteViews').textContent = d.views;
                })
                .catch(() => {});
            </script>
            ```

            ### 只计数

            首页模板的末尾：

            ```freemarker
            <script nonce="${csp_nonce!''}">
              fetch('${api}/site/view/${site.id?c}').catch(() => {});
            </script>
            ```

            ### 前后端分离的站点

            页面在浏览器里打开后调用。服务器端渲染的页面可能被缓存，在服务器端调用会漏计：

            ```js
            const res = await fetch(`/api/site/view/${siteId}`);
            const buffer = await res.json();
            console.log(Number(buffer.views), buffer.todayViews);
            ```
            """)
    @ApiResponses(value = {@ApiResponse(description = "站点计数对象。站点不存在时为空的响应体")})
    @GetMapping("/view/{id:[\\d]+}")
    public SiteBuffer view(@Parameter(description = "站点ID") @PathVariable Long id) {
        return viewCountService.viewSite(id);
    }

    /**
     * 站点统计数据。
     */
    @Operation(summary = "站点统计数据。读取访问量，不计数", description = """
            读取站点的各项计数，不增加次数，返回的字段与“站点浏览计数”接口相同：总访问量 `views`、今日 `todayViews`、
            昨日 `yesterdayViews`、单日最高 `maxViews` 及其日期 `maxDate`、只经站点计数接口计入的 `selfViews`。
            页面已经调用文章、栏目或专题的浏览计数接口给站点加过 1、只需要显示访问量时用它；默认主题的文章页、栏目页、专题页就是这样。

            匿名可以调用。站点不存在时返回 404。`id`、`views`、`selfViews` 在 JSON 里是字符串。
            次数大约每分钟写入数据库一次，不含最近这一分钟新增的。

            ## 接口调用示例

            ```freemarker
            总访问量 <span id="siteViews">-</span>
            <script nonce="${csp_nonce!''}">
              fetch('${api}/site/buffer/${site.id?c}')
                .then(response => response.json())
                .then(d => { document.getElementById('siteViews').textContent = d.views; })
                .catch(() => {});
            </script>
            ```
            """)
    @ApiResponses(value = {@ApiResponse(description = "站点计数对象")})
    @GetMapping("/buffer/{id:[\\d]+}")
    public SiteBuffer buffer(@Parameter(description = "站点ID") @PathVariable Long id) {
        SiteBuffer buffer = bufferService.select(id);
        if (buffer == null) {
            throw new Http404Exception("SiteBuffer not found. id=" + id);
        }
        return buffer;
    }
}
