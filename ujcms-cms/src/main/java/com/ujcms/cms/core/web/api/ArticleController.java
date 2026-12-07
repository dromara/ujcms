package com.ujcms.cms.core.web.api;

import static com.ujcms.cms.core.support.Constants.validPage;
import static com.ujcms.cms.core.support.Constants.validPageSize;
import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;
import static com.ujcms.common.db.MyBatis.springPage;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.component.ArticleAccessGuard;
import com.ujcms.cms.core.component.BrowsePermission;
import com.ujcms.cms.core.component.IpInteractionCounterService;
import com.ujcms.cms.core.component.ViewCountService;
import com.ujcms.cms.core.domain.Action;
import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.ArticleBuffer;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.domain.generated.GeneratedUser;
import com.ujcms.cms.core.lucene.ArticleLucene;
import com.ujcms.cms.core.lucene.ArticleLuceneArgs;
import com.ujcms.cms.core.lucene.domain.EsArticle;
import com.ujcms.cms.core.service.ActionService;
import com.ujcms.cms.core.service.ArticleBufferService;
import com.ujcms.cms.core.service.ArticleRelatedService;
import com.ujcms.cms.core.service.ArticleService;
import com.ujcms.cms.core.service.ChannelService;
import com.ujcms.cms.core.service.args.ArticleArgs;
import com.ujcms.cms.core.support.Constants;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.support.Utils;
import com.ujcms.cms.core.web.directive.ArticleListDirective;
import com.ujcms.cms.core.web.directive.ArticleNextDirective;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.common.query.OffsetLimitRequest;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.Servlets;
import com.ujcms.common.web.Views;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http404Exception;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.extensions.Extension;
import io.swagger.v3.oas.annotations.extensions.ExtensionProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 文章前台 接口
 *
 * @author PONY
 */
@Tag(name = "文章接口", description = "文章的列表、分页、单篇文章、上一篇与下一篇、相关文章、专题里的文章，以及文章页用到的浏览计数、统计数据、顶踩和附件下载签名。对应模板标签 `ArticleList`、`ArticlePage`、`Article`、`ArticlePrev`、`ArticleNext`、`ArticleRelatedList`、`ArticleTopicList`。")
@RestController
@RequestMapping({API + "/article", FRONTEND_API + "/article"})
public class ArticleController {
    private final SiteResolver siteResolver;
    private final ActionService actionService;
    private final ChannelService channelService;
    private final ArticleService articleService;
    private final ArticleBufferService bufferService;
    private final ViewCountService viewCountService;
    private final Props props;
    private final IpInteractionCounterService interactionCounter;
    private final ArticleRelatedService relatedService;
    private final ArticleAccessGuard accessGuard;
    private final ArticleLucene articleLucene;
    private final BrowsePermission browsePermission;

    public ArticleController(SiteResolver siteResolver, ActionService actionService,
                             ChannelService channelService, ArticleService articleService,
                             ArticleBufferService bufferService, ViewCountService viewCountService, Props props,
                             IpInteractionCounterService interactionCounter,
                             ArticleRelatedService relatedService, ArticleAccessGuard accessGuard,
                             ArticleLucene articleLucene, BrowsePermission browsePermission) {
        this.siteResolver = siteResolver;
        this.actionService = actionService;
        this.channelService = channelService;
        this.articleService = articleService;
        this.bufferService = bufferService;
        this.viewCountService = viewCountService;
        this.props = props;
        this.interactionCounter = interactionCounter;
        this.relatedService = relatedService;
        this.accessGuard = accessGuard;
        this.articleLucene = articleLucene;
        this.browsePermission = browsePermission;
    }

    /**
     * 列表接口没有传 {@code limit} 时返回的条数。以前是 1000：匿名的一次请求就能让服务端读出一千篇文章
     */
    static final int DEFAULT_LIMIT = 20;
    /**
     * 关键词（{@code q} / {@code text}）经全文检索命中的文章数上限，其余条件再在这些文章里筛选
     */
    static final int SEARCH_MAX = 500;

    private <T> T query(HttpServletRequest request, BiFunction<ArticleArgs, Map<String, String>, T> handle) {
        Site site = siteResolver.resolve(request);
        Map<String, String> params = new HashMap<>(QueryUtils.getParams(request.getQueryString()));
        // 关键词不交给数据库做 LIKE '%…%'：正文是大字段、没有索引，每个匿名请求都是对全站正文的一次全表扫描，
        // 十来个并发就能占满连接池。改由全文索引取出命中的文章，其余条件在这些文章里筛选
        // （docs/spec/article-management/plan.md Phase 2.5）。模板标签不受影响
        String q = StringUtils.trimToNull(params.remove(ArticleListDirective.Q));
        String text = StringUtils.trimToNull(params.remove(ArticleListDirective.TEXT));
        ArticleArgs args = ArticleArgs.of(QueryUtils.getPublicQueryMap(params));
        ArticleListDirective.assemble(args, params, site.getId(), channelService);
        // 前台接口只允许获取已发布、已归档的数据
        List<Short> status = ArticleListDirective.publicStatus(params);
        args.status(status);
        // 只列访问者能浏览的栏目里的文章（前台浏览权限）
        browsePermission.restrict(args);
        if (q != null || text != null) {
            args.inIds(searchIds(q, text, params, site.getId(), status));
        }
        return handle.apply(args, params);
    }

    /**
     * 全文检索命中的文章ID，至多 {@link #SEARCH_MAX} 篇。{@code q} 查标题与正文，{@code text} 只查正文。
     * 站点范围与列表接口一致：{@code siteId}，没有则当前站点；{@code isAllSite} 时不限站点
     */
    private List<Long> searchIds(@Nullable String q, @Nullable String text, Map<String, String> params,
                                 Long defaultSiteId, List<Short> status) {
        ArticleLuceneArgs searchArgs = new ArticleLuceneArgs();
        if (q != null) {
            searchArgs.setTitle(q);
            searchArgs.setBody(q);
        } else {
            searchArgs.setBody(text);
        }
        Long siteId = Directives.getLong(params, ArticleListDirective.SITE_ID);
        if (siteId == null && !Directives.getBoolean(params, ArticleListDirective.IS_ALL_SITE, false)) {
            siteId = defaultSiteId;
        }
        searchArgs.setSiteId(siteId);
        searchArgs.setIncludeSubSite(Directives.getBoolean(params, ArticleListDirective.IS_INCLUDE_SUB_SITE, false));
        searchArgs.setStatus(status.stream().map(Short::intValue).toList());
        // 命中数有上限：在检索时就排除没有权限的栏目，不让它们占掉名额
        browsePermission.restrict(searchArgs);
        // 只取ID：不生成高亮，否则几百条命中的标题和正文都要重新分词；总数由随后的文章列表数，这里不数
        searchArgs.setHighlight(false);
        searchArgs.setCountTotal(false);
        List<Long> ids = articleLucene.findAll(searchArgs, null, new OffsetLimitRequest(0, SEARCH_MAX))
                .map(EsArticle::getId).getContent();
        // 没有命中：给一个不存在的ID，结果为空（空集合会被当作“没有这个条件”）
        return ids.isEmpty() ? List.of(-1L) : ids;
    }

    /**
     * 文章列表。
     */
    @Operation(summary = "文章列表_ArticleList", description = """
            取一组文章，用于首页的最新文章、侧栏的热门文章、图片新闻、文章页的“本栏目更多文章”等不翻页的列表。
            默认主题首页的“最新文章”、下载栏目页的下载排行、排行榜栏目页的浏览量排行都是用 `ArticleList` 标签写的；
            要翻页时用“文章分页”接口或 `ArticlePage` 标签。

            匿名可以调用。返回文章数组，没有符合条件的文章时为空数组 `[]`。

            - 只返回已发布的文章：`status=1` 取已归档的，`status=0,1` 两者都取，写其它状态不起作用。
            - 只返回访问者能浏览的栏目里的文章：不带访问令牌时按游客组，带了按会员所在的用户组，
              见[栏目浏览权限](https://docs.ujcms.com/users/access-control.html#六、模板与接口)的“模板与接口”一节。
            - 不写 `siteId` 时取当前站点的文章；`isAllSite=true` 不限站点，`isIncludeSubSite=true` 连同子站点。
            - `channel`（栏目别名）、`channelId` 按栏目筛选，默认包含各级子栏目的文章。两个都写时以 `channelId` 为准。
              `channel` 里的别名一个也找不到、或 `channelId` 不存在时返回空数组。
            - 默认按排列顺序 `order_desc` 排（文章管理里的顺序，后加的在前），不管置顶。`orderBy` 改变顺序，
              如 `sticky_desc,order_desc` 让置顶的文章排在前面、`publishDate_desc` 按发布日期、`@articleExt-views_desc` 按浏览量。
              以 `Q_` 开头的参数是查询条件，可以按其它字段和自定义字段筛选。写法见
              [模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#五、排序-orderby)的“排序：orderBy”一节
              和“[按自定义字段筛选文章](https://docs.ujcms.com/theme/tags-and-api-params.html#七、按自定义字段筛选文章)”一节。
              写了不存在的字段返回 400，提示 `Unknown query field: …`；按正文、用户、IP 等敏感字段筛选或排序返回 400，提示 `Query not allowed: …`。
            - `q`、`text` 用全文索引检索：`q` 匹配标题和正文，`text` 只匹配正文。先在索引里找出最多 500 篇命中的文章，
              其余条件和排序再在这些文章里进行，结果不按相关度排列，也不排除关闭了“允许搜索”的栏目。
              按相关度排列、带高亮的站内搜索用“全文检索文章分页”接口。`title` 按包含关系匹配标题，不用索引。
            - 不写 `limit` 时取 20 条，最多 1000 条。
            - 列表里的文章不含正文 `text`；`channel` 只有 `id`、`name`、`slug`、`url`、`paths` 等几项，`site` 只有 `id`、`name`、`url`。
              要取正文用“文章对象”接口。

            ## 标签使用示例

            `ArticleList` 标签的参数与本接口相同，取到的文章列表交给循环变量。标签与接口有几处不同，见本节最后。

            ### 首页的最新文章

            `channel='news'` 默认包含子栏目 `china`、`world` 的文章。默认主题首页把 `limit` 写成 `pageSize!10`，
            取站点设置里的“每页条数”。

            ```freemarker
            [@ArticleList channel='news' limit='10' orderBy='publishDate_desc'; list]
            <ul>
              [#list list as bean]
              <li>
                <a href="${bean.url}"[#if bean.targetBlank] target="_blank"[/#if]>${bean.title}</a>
                <span>${format(bean.publishDate, 'yyyy-MM-dd')}</span>
              </li>
              [/#list]
            </ul>
            [/@ArticleList]
            ```

            ### 图片新闻：只取有标题图的文章

            ```freemarker
            [@ArticleList channel='photo' isWithImage='true' limit='4' orderBy='publishDate_desc'; list]
            <div class="photo-grid">
              [#list list as bean]
              <a href="${bean.url}">
                <img src="${bean.image}" alt="${bean.title}" loading="lazy">
                <span>${substring(bean.title, 16, '...')}</span>
              </a>
              [/#list]
            </div>
            [/@ArticleList]
            ```

            ### 几个栏目合在一起，置顶的排在前面

            多个栏目的别名用英文逗号分隔。`sticky` 是置顶值（0–999），大于 0 的是置顶文章。

            ```freemarker
            [@ArticleList channel='china,world' orderBy='sticky_desc,publishDate_desc' limit='8'; list]
            <ul>
              [#list list as bean]
              <li>
                [#if bean.sticky gt 0]<span class="badge">置顶</span>[/#if]
                <a href="${bean.url}">${bean.title}</a>
                <span>${bean.channel.name}</span>
              </li>
              [/#list]
            </ul>
            [/@ArticleList]
            ```

            ### 热门文章：按浏览量排行

            浏览量等统计数字在文章扩展表里，排序要写 `@articleExt-`。总浏览量是 `views`；日、周、月、季、年浏览量是 `dayViews`、
            `weekViews`、`monthViews`、`quarterViews`、`yearViews`，到期自动清零；下载次数是 `downloads`。

            ```freemarker
            [@ArticleList channel='news' orderBy='@articleExt-weekViews_desc' limit='10'; list]
            <ol>
              [#list list as bean]
              <li><a href="${bean.url}">${bean.title}</a> <span>${bean.weekViews}</span></li>
              [/#list]
            </ol>
            [/@ArticleList]
            ```

            ### 文章页：本栏目的其它文章

            `article` 是文章页上的当前文章，`excludeId` 把它排除在外。列表为空时整块不输出。

            ```freemarker
            [@ArticleList channelId=article.channelId excludeId=article.id limit='5' orderBy='publishDate_desc'; list]
            [#if list?size gt 0]
            <h3>本栏目更多文章</h3>
            <ul>
              [#list list as bean]
              <li><a href="${bean.url}">${bean.title}</a></li>
              [/#list]
            </ul>
            [/#if]
            [/@ArticleList]
            ```

            ### 一段时间内发布的文章

            取 2026 年上半年发布的文章。`endPublishDate` 只写日期时包含这一天，6 月 30 日当天发布的也在内。

            ```freemarker
            [@ArticleList channel='news' beginPublishDate='2026-01-01' endPublishDate='2026-06-30' orderBy='publishDate_desc' limit='20'; list]
              [#list list as bean]
              <a href="${bean.url}">${bean.title}</a> ${format(bean.publishDate, 'MM-dd')}
              [/#list]
            [/@ArticleList]
            ```

            ### 与接口的区别

            - `status` 按所写的取：`status='0,1'` 同时取已发布和已归档，写了草稿等其它状态也照取；不写或留空只取已发布的。
              不要把 `Params` 里的值传给 `status`。
            - 不写 `limit` 时最多取 1000 条（接口是 20 条），列表标签都应写上 `limit`。
            - `q`、`title`、`text` 在数据库里按包含关系匹配（`q` 匹配标题或正文，`text` 只匹配正文），不用全文索引，数据多时较慢。
            - `Q_` 条件和 `orderBy` 不受接口的敏感字段限制。条件名里有 `@`、`-` 时写成 `Q_={'条件名': '值'}`，
              或者在参数名里用 `$$`、`__` 分别代替 `@`、`-`。
            - 浏览权限与接口相同，生成静态页时按游客组取。
            - 标签取到的是完整的文章对象：正文 `text`、所在栏目 `channel` 的全部属性都可以用。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点（按访问的域名或子目录确定）",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "channel", description = "栏目别名，多个用英文逗号分隔，默认包含子栏目的文章。与 `channelId` 都写时以 `channelId` 为准；别名一个也找不到时没有文章。如：`china,world`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "channelId", description = "栏目ID，多个用英文逗号分隔，默认包含子栏目的文章（见 `isIncludeSubChannel`）",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "tagId", description = "TAG 的ID。只取打了这个 TAG 的文章",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "beginPublishDate", description = "发布日期的起点，含这一刻。如：`2026-01-01`、`2026-01-01 08:00:00`",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(in = ParameterIn.QUERY, name = "endPublishDate", description = "发布日期的终点。只写日期时包含这一天；写了时刻的不含这一刻。如：`2026-06-30`、`2026-07-01 00:00:00`",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(in = ParameterIn.QUERY, name = "isWithImage", description = "是否有标题图。`true` 只取有标题图的文章，`false` 只取没有的。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "q", description = "关键词，用全文索引匹配标题和正文。最多命中 500 篇，结果不按相关度排列。如：`图书馆`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "title", description = "标题里包含的文字，按包含关系匹配，不分词",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "text", description = "关键词，用全文索引只匹配正文，规则同 `q`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "excludeId", description = "不要的文章ID，多个用英文逗号分隔。常用来排除当前文章",
            schema = @Schema(type = "string", format = "int64 array"))
    @Parameter(in = ParameterIn.QUERY, name = "status", description = "文章状态：`0` 已发布，`1` 已归档，多个用英文逗号分隔，如：`0,1`。其它值不起作用。默认 `0`",
            schema = @Schema(type = "string", format = "int16 array"))
    @Parameter(in = ParameterIn.QUERY, name = "isIncludeSubChannel", description = "按栏目筛选时是否包含各级子栏目的文章。默认 `true`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isIncludeSubSite", description = "是否包含子站点的文章。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isAllSite", description = "是否取全部站点的文章。写了 `siteId` 时以 `siteId` 为准。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `order_desc`（文章管理里的排列顺序）。如：`sticky_desc,publishDate_desc`、`@articleExt-views_desc`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `20`，最大 `1000`；小于 1 或大于 1000 时按 1000",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public List<Article> list(HttpServletRequest request) {
        return query(request, (args, params) -> {
            int offset = Directives.getOffset(params);
            int limit = params.containsKey(Directives.LIMIT) ? Directives.getLimit(params) : DEFAULT_LIMIT;
            List<Article> list = articleService.selectList(args, offset, limit);
            // TAG、区块项整页各取一次，不逐篇懒加载
            articleService.attachListRelations(list);
            list.forEach(ArticleController::withPublicSource);
            return list;
        });
    }

    /**
     * 文章分页。
     */
    @Operation(summary = "文章分页_ArticlePage", description = """
            分页取文章，用于栏目页、TAG 页、会员主页等要翻页的文章列表。默认主题的各个栏目页（`channel`、`channel_video`、
            `channel_product`、`channel_download`、`channel_wenku`）和 TAG 页都是用 `ArticlePage` 标签写的。

            匿名可以调用。返回分页结果：`content` 是当前页的文章数组，`page` 里是 `size`、`number`（从 0 算起）、`totalElements`、
            `totalPages`，数值都是字符串，见[模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#接口返回的分页结构)的
            “接口返回的分页结构”一节。页码超过总页数时 `content` 为空数组，总条数和总页数照常给出。

            筛选、排序和权限的规则与“文章列表”接口相同：

            - 只返回已发布的文章，`status` 只接受 `0`（已发布）、`1`（已归档）；只返回访问者能浏览的栏目里的文章。
            - 不写 `siteId` 时取当前站点的文章。`channel`、`channelId` 按栏目筛选，默认包含子栏目；
              `channel` 里的别名一个也找不到时没有文章。
            - 默认按排列顺序 `order_desc` 排，不管置顶。栏目页要按栏目的“倒序排序”开关排、让置顶的文章在前，要写 `orderBy`，见下面的示例。
              `Q_` 条件和 `orderBy` 的写法见[模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#五、排序-orderby)的“排序：orderBy”一节。
            - `q`、`text` 用全文索引检索，最多命中 500 篇，所以这时总条数最多 500。
            - `page` 默认 1；`pageSize` 默认 10，最大 1000。
            - 列表里的文章不含正文 `text`。

            ## 标签使用示例

            `ArticlePage` 标签的参数与本接口相同，取到的分页对象交给循环变量，默认主题统一命名为 `pagedList`，
            当前页的文章在 `pagedList.content` 里。标签一般不写 `page`、`pageSize`：页码取当前页面的页码，每页条数在栏目页取栏目的“分页条数”，
            见[模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#三、分页-page-与-pagesize)的“分页：page 与 pageSize”一节。
            一个页面只放一个分页标签，其它列表用 `ArticleList`。

            ### 栏目页：按栏目的排序设置分页，带翻页条

            `channel` 是栏目页上的当前栏目。`channel.orderDesc` 是栏目的“倒序排序”开关，标签不会自动读它，要像这样拼进 `orderBy`，
            同时让置顶的文章排在最前面。`snippets/page.html` 是默认主题的翻页条，放在分页标签里面，循环变量要叫 `pagedList`。

            ```freemarker
            [@ArticlePage channelId=channel.id orderBy=channel.orderDesc?string('sticky_desc,order_desc','sticky_desc,order_asc'); pagedList]
              [#if pagedList.content?size == 0]
              <p>暂无文章</p>
              [#else]
              <ul>
                [#list pagedList.content as bean]
                <li>
                  [#if bean.image?has_content]<img src="${bean.image}" alt="${bean.title}" loading="lazy">[/#if]
                  <a href="${bean.url}">${bean.title}</a>
                  <p>${substring(bean.description, 60, '...')}</p>
                  <span>${format(bean.publishDate, 'yyyy-MM-dd')}</span>
                </li>
                [/#list]
              </ul>
              [/#if]
              [#include '../snippets/page.html'/]
            [/@ArticlePage]
            ```

            ### 自己写翻页链接

            全局变量 `page` 是当前页码，从 1 算起（`pagedList.number` 从 0 算起）。`paging(页码)` 按当前页面的地址规则生成第 N 页的地址，
            见[模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#翻页链接)的“翻页链接”一节。

            ```freemarker
            [@ArticlePage channelId=channel.id orderBy='publishDate_desc'; pagedList]
              <p>共 ${pagedList.totalElements} 篇，第 ${page} / ${pagedList.totalPages} 页</p>
              [#list pagedList.content as bean]
              <a href="${bean.url}">${bean.title}</a>
              [/#list]
              [#if pagedList.totalPages gt 1]
              <nav>
                [#if pagedList.hasPrevious()]<a href="${paging(page - 1)}">上一页</a>[/#if]
                [#if pagedList.hasNext()]<a href="${paging(page + 1)}">下一页</a>[/#if]
              </nav>
              [/#if]
            [/@ArticlePage]
            ```

            ### TAG 页：打了某个 TAG 的文章

            `tag` 是 TAG 页（`/tag/{ID}`）上的当前 TAG。文章自己的 TAG 在 `bean.tags` 里，链接写成 `${dy}/tag/${tag.id?c}`。

            ```freemarker
            [@ArticlePage tagId=tag.id orderBy='publishDate_desc,id_desc'; pagedList]
              [#list pagedList.content as bean]
              <a href="${bean.url}">${bean.title}</a>
              [/#list]
              [#include '../snippets/page.html'/]
            [/@ArticlePage]
            ```

            ### 按访客选的条件筛选（自定义字段）

            演示数据的相机栏目（别名 `camera`）的文章模型有绑定字典的单选字段“类型”（代码 `type`）。访客点选时把键值放在地址参数里，
            如 `?typeKey=2`，模板把它作为 `Q_` 条件的值；没有选时值为空，条件不起作用。条件名写死在模板里，不要用地址参数拼出条件名。
            自定义字段条件的写法见[模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#七、按自定义字段筛选文章)的
            “按自定义字段筛选文章”一节，默认主题的产品栏目页 `channel_product` 是一个完整的筛选页。

            ```freemarker
            [@ArticlePage channelId=channel.id Q_={'EQ_@articleExt-mainsJson$typeKey': Params.typeKey!''} orderBy='publishDate_desc'; pagedList]
              [#list pagedList.content as bean]
              <a href="${bean.url}">${bean.title}</a> ${bean.customs['price']!}
              [/#list]
              [#include '../snippets/page.html'/]
            [/@ArticlePage]
            ```

            ### 已归档的文章一起列出

            ```freemarker
            [@ArticlePage channel='news' status='0,1' orderBy='publishDate_desc'; pagedList]
              [#list pagedList.content as bean]
              <a href="${bean.url}">${bean.title}</a>[#if bean.status == 1]（已归档）[/#if]
              [/#list]
              [#include '../snippets/page.html'/]
            [/@ArticlePage]
            ```

            ### 与接口的区别

            - 不写 `page`、`pageSize` 时取所在页面的页码和每页条数（接口默认第 1 页、每页 10 条）。标签里写 `limit` 不起作用。
            - `status` 按所写的取；`q`、`title`、`text` 在数据库里按包含关系匹配，不用全文索引；`Q_` 条件和 `orderBy` 不受接口的敏感字段限制。
              详见 `ArticleList` 标签。
            - 浏览权限与接口相同，生成静态页时按游客组取。开启了静态化的站点，生成栏目页时按页面上最后执行的分页标签的总页数决定生成几页。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点（按访问的域名或子目录确定）",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "channel", description = "栏目别名，多个用英文逗号分隔，默认包含子栏目的文章。与 `channelId` 都写时以 `channelId` 为准；别名一个也找不到时没有文章。如：`news`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "channelId", description = "栏目ID，多个用英文逗号分隔，默认包含子栏目的文章（见 `isIncludeSubChannel`）",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "tagId", description = "TAG 的ID。只取打了这个 TAG 的文章",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "beginPublishDate", description = "发布日期的起点，含这一刻。如：`2026-01-01`、`2026-01-01 08:00:00`",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(in = ParameterIn.QUERY, name = "endPublishDate", description = "发布日期的终点。只写日期时包含这一天；写了时刻的不含这一刻。如：`2026-06-30`、`2026-07-01 00:00:00`",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(in = ParameterIn.QUERY, name = "isWithImage", description = "是否有标题图。`true` 只取有标题图的文章，`false` 只取没有的。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "q", description = "关键词，用全文索引匹配标题和正文。最多命中 500 篇，结果不按相关度排列。如：`图书馆`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "title", description = "标题里包含的文字，按包含关系匹配，不分词",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "text", description = "关键词，用全文索引只匹配正文，规则同 `q`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "excludeId", description = "不要的文章ID，多个用英文逗号分隔",
            schema = @Schema(type = "string", format = "int64 array"))
    @Parameter(in = ParameterIn.QUERY, name = "status", description = "文章状态：`0` 已发布，`1` 已归档，多个用英文逗号分隔，如：`0,1`。其它值不起作用。默认 `0`",
            schema = @Schema(type = "string", format = "int16 array"))
    @Parameter(in = ParameterIn.QUERY, name = "isIncludeSubChannel", description = "按栏目筛选时是否包含各级子栏目的文章。默认 `true`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isIncludeSubSite", description = "是否包含子站点的文章。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isAllSite", description = "是否取全部站点的文章。写了 `siteId` 时以 `siteId` 为准。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `order_desc`（文章管理里的排列顺序）。如：`sticky_desc,order_desc`、`publishDate_desc,id_desc`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少条。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/page")
    public Page<Article> page(HttpServletRequest request) {
        return query(request, (args, params) -> {
            int page = Directives.getPage(params);
            int pageSize = Directives.getPageSize(params);
            com.github.pagehelper.Page<Article> pagedList = articleService.selectPage(args, page, pageSize);
            articleService.attachListRelations(pagedList);
            pagedList.forEach(ArticleController::withPublicSource);
            return springPage(pagedList);
        });
    }

    @Operation(summary = "专题文章分页_ArticleTopicList", description = """
            分页取一个专题里的文章，用于专题页。默认主题的专题页（模板 `topic`）用 `ArticleTopicList` 标签列出专题的文章。

            匿名可以调用。返回分页结果，结构与“文章分页”接口相同：`content` 是当前页的文章数组（不含正文），`page` 里是页码信息。
            `topicId` 必填，不写时返回 400；专题不存在时返回空的一页。

            - 文章包括这个专题和它各级下级专题里的文章，同一篇只出现一次。
            - 顺序固定为专题里编排的顺序：先按专题“文章”页签里的顺序列本专题自己的文章，再列只在下级专题里的文章，
              见[专题管理](https://docs.ujcms.com/content/topic.html#专题页上显示哪些文章)的“专题页上显示哪些文章”一节。
              没有 `orderBy`，也没有其它筛选条件。
            - 只返回已发布、已归档的文章，并且只返回访问者能浏览的栏目里的文章。
            - `page` 默认 1；`pageSize` 默认 20，最大 1000，小于 1 时按 10。
            - 专题的维护和专题页需要标准版；这个接口在各版本中都可以调用。

            ## 标签使用示例

            `ArticleTopicList` 标签（标准版）的参数与本接口相同：`topicId` 必填，另有 `page`、`pageSize`。它的名称以 `List` 结尾，
            却是分页标签：循环变量是分页对象，文章在 `pagedList.content` 里。不写 `page`、`pageSize` 时，在专题页上取地址里的页码
            （`/topic/{别名}/2`）和专题的“分页条数”，其它页面见[模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#三、分页-page-与-pagesize)的
            “分页：page 与 pageSize”一节。缺少 `topicId` 时页面出错。

            ### 专题页的文章列表

            `topic` 是专题页上的当前专题。专题页模板只在标准版及以上渲染，可以直接使用这个标签。

            ```freemarker
            [@ArticleTopicList topicId=topic.id; pagedList]
              [#if pagedList.content?size == 0]
              <p>本专题暂无文章。</p>
              [#else]
              <ul>
                [#list pagedList.content as bean]
                <li><a href="${bean.url}">${bean.title}</a> ${format(bean.publishDate, 'yyyy-MM-dd')}</li>
                [/#list]
              </ul>
              [/#if]
              [#include '../snippets/page.html'/]
            [/@ArticleTopicList]
            ```

            ### 首页放一个专题的前几篇文章

            首页、栏目页和侧栏面板各版本都会渲染，用到这个标签要放在 `[#if config.commercialTier gte 2]` 里，否则社区版、基础版中
            整个页面会因为标签不存在而出错。`featured` 是演示数据里“编辑精选”专题的别名。写上 `page='1'`：首页的页码来自地址参数
            `?page=`，不写时首页翻到第 2 页，这里也跟着翻页。

            ```freemarker
            [#if config.commercialTier gte 2]
            [@Topic slug='featured'; featured]
            [#if featured??]
            <section>
              <h2><a href="${featured.url}">${featured.title}</a></h2>
              [@ArticleTopicList topicId=featured.id page='1' pageSize='5'; pagedList]
              <ul>
                [#list pagedList.content as bean]
                <li><a href="${bean.url}">${bean.title}</a></li>
                [/#list]
              </ul>
              [/@ArticleTopicList]
            </section>
            [/#if]
            [/@Topic]
            [/#if]
            ```

            ### 专题列表页：每个专题列出 3 篇

            在专题列表页（模板 `topics`，标准版）里与 `TopicList` 标签嵌套使用：

            ```freemarker
            [@TopicList limit='6'; topics]
              [#list topics as item]
              <h3><a href="${item.url}">${item.title}</a></h3>
              [@ArticleTopicList topicId=item.id page='1' pageSize='3'; pagedList]
              <ul>
                [#list pagedList.content as bean]
                <li><a href="${bean.url}">${bean.title}</a></li>
                [/#list]
              </ul>
              [/@ArticleTopicList]
              [/#list]
            [/@TopicList]
            ```
            """, extensions = @Extension(properties = @ExtensionProperty(name = "x-tier", value = "2", parseValue = true)))
    @Parameter(in = ParameterIn.QUERY, name = "topicId", description = "专题ID。必填",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少条。默认 `20`，最大 `1000`；小于 1 时按 10",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/by-topic")
    public Page<Article> byTopic(@RequestParam Long topicId,
                                 @RequestParam(defaultValue = "1") Integer page,
                                 @RequestParam(defaultValue = "20") Integer pageSize) {
        com.github.pagehelper.Page<Article> pagedList =
                articleService.selectPageByTopicId(topicId, validPage(page), validPageSize(pageSize),
                        browsePermission.browseGroupId());
        articleService.attachListRelations(pagedList);
        pagedList.forEach(ArticleController::withPublicSource);
        return springPage(pagedList);
    }

    @Operation(summary = "文章对象_Article", description = """
            按 ID 取一篇文章的完整数据：正文 `text`、摘要 `description`、标题图 `image`、图片集 `imageList`、附件集 `fileList`、
            自定义字段 `customs`、TAG `tags`、作者 `author`、编辑 `editor`、来源 `source`、所在栏目 `channel` 等。
            前后端分离的文章页用它取文章；按别名取用“文章对象BySlug”接口。

            匿名可以调用，规则与打开文章页相同：

            - 文章不存在，或不是已发布、已归档状态（草稿、待审核、待发布、已下线、回收站里的文章等）时返回 404，两种情况不作区分。
            - 访问者不能浏览文章所在的栏目时，游客返回 401，已登录的会员返回 403，
              见[栏目浏览权限](https://docs.ujcms.com/users/access-control.html#六、模板与接口)的“模板与接口”一节。
            - `preview=true` 供控制台的“前台预览”使用：须以后台用户的身份登录，文章在他的文章权限和数据权限之内，或者他是这篇文章当前的审核人，
              这时任何状态的文章都能取到；未登录返回 401，没有权限返回 403。登录须是用“[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)”接口
              取得的访问令牌，或控制台点“前台预览”带到前台的网站会话；在前台登录页（`/login`）登录、“记住我”、第三方登录建立的网站会话不行，
              返回 403“请从控制台打开预览”：前台的网站会话在前台只是一名会员（“记住我”、第三方登录也不做双因子验证），
              后台用户凭它们不能读没有发布的文章。

            返回的文章对象：

            - `text` 是 HTML 格式的正文，`plainText` 是去掉了标签的正文；`description` 是摘要，填了 SEO描述时就是它，没填时从正文截取。
            - `url` 是文章页的地址：设了转向链接时就是转向链接，站点开启了静态化时是静态页地址；`dynamicUrl` 始终是动态地址。
            - `channel` 只有 `id`、`name`、`slug`、`url`、`paths`、`articleModelId`、`nav`、`orderDesc` 几项，`site` 只有 `id`、`name`、`url`。
            - 自定义字段在 `customs` 里，按字段代码取；富文本类的字段值是 HTML。
            - `views`、`ups`、`downs` 等次数是读取时数据库里的数字。静态页、前后端分离的页面要显示最新的次数，用“文章统计数据”接口。
            - 附件集 `fileList` 每项有 `name`、`url`、`length`。默认主题用带签名的下载地址下载附件，同时累计下载次数，见“附件下载签名”接口。
            - `relatedList`、`channelList`、`topicList`、`incomingList` 在这个接口里始终是空数组；相关文章用“相关文章”接口取。
            - 日期是带时区的 ISO 8601 字符串，如 `2026-11-19T10:30:00+08:00`；ID 和 `views` 等长整数是字符串。

            ## 标签使用示例

            `Article` 标签按 `id` 取一篇文章交给循环变量，`id` 必填，没有其它参数。取不到时循环变量为空，要先判断。
            标签不检查文章的状态、站点和浏览权限：草稿、回收站里的文章、需要登录才能看的文章都能取到，不要用它把这类内容放到公开的页面上，
            也不要把 `Params` 里的值传给 `id`。

            文章页里已经有当前文章 `article`，前三个示例直接用它，不必再用标签去取。

            ### 文章页的标题、来源和正文

            正文是 HTML，原样输出要放在 `[#noescape]` 里。日期用 `format()` 输出。

            ```freemarker
            <h1>${article.title}</h1>
            [#if article.subtitle?has_content]<p class="subtitle">${article.subtitle}</p>[/#if]
            <p class="meta">
              ${format(article.publishDate, 'yyyy-MM-dd HH:mm')}
              [#if article.source?has_content]来源：${article.source}[/#if]
              [#if article.author?has_content]作者：${article.author}[/#if]
              [#if article.editor?has_content]编辑：${article.editor}[/#if]
            </p>
            [#if article.tags?size gt 0]
            <p class="tags">
              [#list article.tags as tag]<a href="${dy}/tag/${tag.id?c}">${tag.name}</a>[/#list]
            </p>
            [/#if]
            <div class="article-body">[#noescape]${article.text!}[/#noescape]</div>
            ```

            ### 视频和图片集

            ```freemarker
            [#if article.video?has_content]
            <video controls src="${article.video}"></video>
            [/#if]
            [#list article.imageList as image]
            <figure>
              <img src="${image.url}" alt="${image.description}">
              <figcaption>${image_index + 1}/${article.imageList?size} ${image.description}</figcaption>
            </figure>
            [/#list]
            ```

            ### 自定义字段

            下例是默认主题产品详情页的写法：`price` 是数字，`specifications` 是富文本，富文本要放在 `[#noescape]` 里。

            ```freemarker
            [#if (article.customs['price'])?has_content]
            <p>价格：￥${article.customs['price']}</p>
            [/#if]
            [#if (article.customs['specifications'])?has_content]
            <div class="specs">[#noescape]${article.customs['specifications']!}[/#noescape]</div>
            [/#if]
            ```

            ### 在首页放一篇指定的文章

            文章ID在控制台的文章列表里查。标签不管文章的状态，这里用 `status == 0` 只在文章已发布时显示：文章下线或删除后，这一块随之消失。

            ```freemarker
            [@Article id='1876543210987654321'; notice]
            [#if notice?? && notice.status == 0]
            <section class="notice">
              <h2><a href="${notice.url}">${notice.title}</a></h2>
              <p>${substring(notice.description, 80, '...')}</p>
            </section>
            [/#if]
            [/@Article]
            ```
            """)
    @ApiResponses(value = {@ApiResponse(description = "文章对象")})
    @GetMapping("/{id:[\\d]+}")
    public Article show(@Parameter(description = "文章ID") @PathVariable Long id,
                        @Parameter(description = "是否以控制台“前台预览”的方式读取。`true` 时须以后台用户登录（登录接口的访问令牌，或控制台“前台预览”带来的网站会话）、有这篇文章的权限，任何状态的文章都能取到。默认 `false`") @RequestParam(defaultValue = "false") boolean preview) {
        Article article = articleService.select(id);
        if (article == null) {
            throw new Http404Exception("Article not found. ID: " + id);
        }
        accessGuard.check(article, Contexts.findCurrentUser(), preview);
        return publicView(article);
    }

    /**
     * 文章详情里的“推送 / 扩展栏目”子行只给出已公开的：待审核、已下线的子行不属于前台
     */
    private static Article publicView(Article article) {
        article.setDestList(article.getDestList().stream().filter(Article::isNormal).toList());
        return withPublicSource(article);
    }

    /**
     * 源文章不是公开状态（草稿、待审核、已下线、已删除……）时不给出：子行公开不等于源文章公开
     */
    private static Article withPublicSource(Article article) {
        Article src = article.getSrc();
        if (src != null && !src.isNormal()) {
            article.setSrc(null);
        }
        return article;
    }

    /**
     * 相关文章：手选的优先，不足时自动补齐，与模板标签走同一读取路径。
     */
    @Operation(summary = "相关文章_ArticleRelatedList", description = """
            取一篇文章的相关文章：先列编辑在文章编辑页手选的文章（按编辑排的顺序），不足 `limit` 篇时按标题相似、共同标签、
            同栏目自动补齐；没有手选时全部是自动补齐的。前后端分离的文章页用它显示“相关新闻”；默认主题的四个文章模板用
            `ArticleRelatedList` 标签，各取 5 篇。

            匿名可以调用。先检查这篇文章本身，规则与“文章对象”接口相同：不存在或未公开时返回 404，访问者不能浏览它所在的栏目时
            游客返回 401、已登录的会员返回 403。返回文章数组（列表形式，不含正文），没有相关文章时为空数组 `[]`。

            - 手选的文章只列已发布、已归档的；自动补齐的只取本站已发布的文章，不重复手选的文章和本篇。两者都只保留访问者能浏览的栏目里的文章，
              所以同一篇文章，登录前后取到的可能不同。
            - `limit` 默认 5，小于 1 时按 1，大于 1000 时按 1000。`fill=false` 只返回手选的文章。`channelId` 让自动补齐只在这个栏目
              （含子栏目）里找。
            - 返回的数组不标出哪些是手选的；模板标签可以用第二个循环变量取手选的篇数。
            - “标题相似”依赖全文索引：关闭了“允许搜索”的栏目里的文章、还没写进索引的文章不会因为标题相似被补进来。

            手选和自动补齐的规则见[相关文章](https://docs.ujcms.com/content/related-articles.html#一、功能总览)的“功能总览”一节。

            ## 标签使用示例

            `ArticleRelatedList` 标签取同一份列表交给循环变量。`id`（文章ID）必填，`limit`、`channelId` 与接口相同，
            是否自动补齐的参数在标签里叫 `isFill`。第二个循环变量可以省略，是列表开头手选文章的篇数。

            ### 文章页的相关文章

            默认主题文章页的写法，没有相关文章时整块不输出：

            ```freemarker
            [@ArticleRelatedList id=article.id limit='5'; relatedList]
            [#if relatedList?size gt 0]
            <h5>相关新闻</h5>
            <ul>
              [#list relatedList as bean]
              <li><a href="${bean.url}">${bean.title}</a></li>
              [/#list]
            </ul>
            [/#if]
            [/@ArticleRelatedList]
            ```

            ### 标出编辑手选的文章

            `bean_index lt manualCount` 的几行是手选的：

            ```freemarker
            [@ArticleRelatedList id=article.id limit='5'; list, manualCount]
              [#list list as bean]
              <a href="${bean.url}">${bean.title}</a>[#if bean_index lt manualCount] 编辑推荐[/#if]
              [/#list]
            [/@ArticleRelatedList]
            ```

            ### 只在本栏目里补齐

            默认主题的文库详情页这样写，补齐的文章都来自本篇所在的栏目及其子栏目：

            ```freemarker
            [@ArticleRelatedList id=article.id channelId=article.channelId limit='5'; list]
              [#list list as bean]
              <a href="${bean.url}">${bean.title}</a>
              [/#list]
            [/@ArticleRelatedList]
            ```

            ### 只显示手选的文章

            ```freemarker
            [@ArticleRelatedList id=article.id isFill='false' limit='10'; list]
            [#if list?size gt 0]
            <ul>
              [#list list as bean]
              <li>
                [#if bean.image?has_content]<img src="${bean.image}" alt="${bean.title}">[/#if]
                <a href="${bean.url}">${bean.title}</a>
              </li>
              [/#list]
            </ul>
            [/#if]
            [/@ArticleRelatedList]
            ```

            ### 与接口的区别

            - 是否自动补齐的参数，标签里叫 `isFill`，接口里叫 `fill`。
            - 标签不检查 `id` 这篇文章本身的状态和浏览权限，文章不存在时循环变量是空列表；列出的文章同样按访问者的用户组过滤，
              生成静态页时按游客组。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少篇。默认 `5`，最大 `1000`；小于 1 时按 1",
            schema = @Schema(type = "integer"))
    @Parameter(in = ParameterIn.QUERY, name = "fill", description = "手选的不足 `limit` 篇时是否自动补齐。`false` 只返回手选的文章。默认 `true`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "channelId", description = "自动补齐时只在这个栏目（含子栏目）里找。不写时不限栏目",
            schema = @Schema(type = "string", format = "int64"))
    @ApiResponses(value = {@ApiResponse(description = "相关文章列表")})
    @JsonView(Views.List.class)
    @GetMapping("/{id:[\\d]+}/related")
    public List<Article> related(@Parameter(description = "文章ID") @PathVariable Long id,
                                 @RequestParam(defaultValue = "5") int limit,
                                 @RequestParam(defaultValue = "true") boolean fill,
                                 Long channelId) {
        Article article = articleService.select(id);
        if (article == null) {
            throw new Http404Exception("Article not found. ID: " + id);
        }
        accessGuard.check(article, Contexts.findCurrentUser(), false);
        int size = Math.min(Math.max(limit, 1), Constants.MAX_PAGE_SIZE);
        return relatedService.listForRender(article, size, fill, channelId, browsePermission.currentGroup()).list();
    }

    /**
     * 按别名取文章（无头客户端解析 {@code /article/{slug}} 形态；混合/数字形态先按 ID 取，未命中再调本接口）
     */
    @Operation(summary = "文章对象BySlug_Article", description = """
            按别名取一篇文章的完整数据，返回的内容和规则与“文章对象”接口相同：文章不存在或未公开时返回 404，
            没有浏览权限时游客返回 401、已登录的会员返回 403，`preview=true` 供控制台预览使用。
            别名在一个站点内唯一，不写 `siteId` 时在当前站点里找。别名只能由字母、数字、`-`、`_` 组成，含其它字符的地址返回 404。

            前后端分离的站点用别名做文章页的地址时（如 `/article/{别名}`），用它按地址里的别名取文章。文章链接形态是数字型（`{ID}`）
            或混合型（`{ID}-{别名}`）时，先按地址开头的 ID 用“文章对象”接口取，取不到再把整段当作别名用本接口取：别名可以是纯数字，
            也可以以数字开头。链接形态见[站点设置](https://docs.ujcms.com/content/site-settings.html#三、固定链接)的“固定链接”一节。

            ## 标签使用示例

            `Article` 标签只能按 `id` 取，没有别名参数。模板里按别名取一篇文章，用 `ArticleList` 标签加查询条件 `Q_EQ_slug`，
            取到的同样只有已发布的、访问者能浏览的文章：

            ```freemarker
            [@ArticleList Q_EQ_slug='company-profile' limit='1'; list]
              [#if list?size gt 0]
              [#assign bean = list[0]/]
              <a href="${bean.url}">${bean.title}</a>
              [/#if]
            [/@ArticleList]
            ```

            取其它站点里的文章时加上 `siteId`，如 `siteId=defaultSite.id`。
            """)
    @ApiResponses(value = {@ApiResponse(description = "文章对象")})
    @GetMapping("/slug/{slug:[\\w-]+}")
    public Article slug(@Parameter(description = "文章别名，如：`company-profile`") @PathVariable String slug,
                        @Parameter(description = "站点ID。不写时为当前站点（按访问的域名或子目录确定）") Long siteId,
                        @Parameter(description = "是否以控制台“前台预览”的方式读取，规则同“文章对象”接口。默认 `false`") @RequestParam(defaultValue = "false") boolean preview,
                        HttpServletRequest request) {
        if (siteId == null) {
            siteId = siteResolver.resolve(request).getId();
        }
        Article article = articleService.findBySiteIdAndSlug(siteId, slug);
        if (article == null) {
            throw new Http404Exception("Article not found. slug: " + slug);
        }
        accessGuard.check(article, Contexts.findCurrentUser(), preview);
        return publicView(article);
    }

    @Operation(summary = "下一篇文章_ArticleNext", description = """
            在同一栏目里取与本篇相邻的一篇文章，用于文章页的“上一条”“下一条”。默认主题的各个文章页用 `ArticleNext`、
            `ArticlePrev` 两个标签输出这两条。

            匿名可以调用。返回一篇文章（列表形式，不含正文）；没有相邻的文章，或者那篇文章访问者不能浏览时，返回 200 和空的响应体。

            - `id`、`order`、`channelId` 都要写，即本篇文章的 `id`、`order`（排列顺序）、`channelId`。缺少其中任何一个、或者不是数字时返回 400。
            - 只在这个栏目里找，不含子栏目；只比较排列顺序 `order`（相同时比较 ID），不看置顶和发布日期；只取已发布、已归档的文章。
            - `isDesc=true`（默认）时取 `order` 比本篇大的最近一篇，`isDesc=false` 时取比本篇小的最近一篇。
            - `isDesc` 写栏目的 `orderDesc`（栏目的“倒序排序”开关）时，取到的是在栏目的文章列表里排在本篇**前面**的一篇，
              默认主题把它显示为“上一条”；排在本篇后面的一篇用“上一篇文章”接口（`ArticlePrev`）取，显示为“下一条”。
              名称与在列表中的位置正好相反，写模板时要留意。

            ## 标签使用示例

            `ArticleNext` 标签的参数与本接口相同，取到的文章交给循环变量，没有时循环变量为空，要先判断。`ArticlePrev` 标签的写法相同，方向相反。

            ### 文章页的上一条、下一条

            默认主题文章页的写法。`article` 是当前文章，`isDesc` 取文章所在栏目的“倒序排序”开关，使上一条、下一条与栏目页的顺序一致。

            ```freemarker
            <ul>
              [@ArticleNext id=article.id order=article.order channelId=article.channelId isDesc=article.channel.orderDesc; nextItem]
              <li>上一条：[#if nextItem??]<a href="${nextItem.url}">${nextItem.title}</a>[#else]没有了[/#if]</li>
              [/@ArticleNext]
              [@ArticlePrev id=article.id order=article.order channelId=article.channelId isDesc=article.channel.orderDesc; prevItem]
              <li>下一条：[#if prevItem??]<a href="${prevItem.url}">${prevItem.title}</a>[#else]没有了[/#if]</li>
              [/@ArticlePrev]
            </ul>
            ```

            ### 两条都没有时整块不显示

            两个标签嵌套，就能同时用到两个循环变量：

            ```freemarker
            [@ArticleNext id=article.id order=article.order channelId=article.channelId isDesc=article.channel.orderDesc; nextItem]
            [@ArticlePrev id=article.id order=article.order channelId=article.channelId isDesc=article.channel.orderDesc; prevItem]
            [#if nextItem?? || prevItem??]
            <nav class="article-nav">
              [#if nextItem??]
              <a href="${nextItem.url}">
                [#if nextItem.image?has_content]<img src="${nextItem.image}" alt="${nextItem.title}">[/#if]
                <span>上一条：${nextItem.title}</span>
              </a>
              [/#if]
              [#if prevItem??]
              <a href="${prevItem.url}">
                [#if prevItem.image?has_content]<img src="${prevItem.image}" alt="${prevItem.title}">[/#if]
                <span>下一条：${prevItem.title}</span>
              </a>
              [/#if]
            </nav>
            [/#if]
            [/@ArticlePrev]
            [/@ArticleNext]
            ```

            ### 与接口的区别

            - 标签不检查浏览权限，取到的文章访问者不一定能看。默认主题传入的是本篇所在的栏目，访问者能看本篇，也就能看它们。
            - 缺少 `id`、`order`、`channelId` 时页面出错。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "id", description = "本篇文章的ID，即 `article.id`。必填",
            schema = @Schema(type = "string", format = "int64", requiredMode = Schema.RequiredMode.REQUIRED))
    @Parameter(in = ParameterIn.QUERY, name = "channelId", description = "本篇文章所在栏目的ID，即 `article.channelId`。只在这个栏目里找，不含子栏目。必填",
            schema = @Schema(type = "string", format = "int64", requiredMode = Schema.RequiredMode.REQUIRED))
    @Parameter(in = ParameterIn.QUERY, name = "order", description = "本篇文章的排列顺序，即 `article.order`。必填",
            schema = @Schema(type = "string", format = "int64", requiredMode = Schema.RequiredMode.REQUIRED))
    @Parameter(in = ParameterIn.QUERY, name = "isDesc", description = "栏目的文章列表是否按排列顺序从大到小排，一般写栏目的 `orderDesc`。`true` 取 `order` 比本篇大的一篇，`false` 取比本篇小的一篇。默认 `true`",
            schema = @Schema(type = "boolean"))
    @JsonView(Views.List.class)
    @GetMapping("/next")
    @Nullable
    public Article next(@RequestParam(defaultValue = "true") boolean isDesc, HttpServletRequest request) {
        Map<String, String> params = adjacentParams(request);
        return readable(ArticleNextDirective.query(params, isDesc ? articleService::findNext : articleService::findPrev));
    }

    /**
     * 上一篇、下一篇的参数：{@code id}、{@code order}、{@code channelId} 都要有。标签缺参数是模板写错了（页面出错），
     * 接口缺参数是调用方的错误，回答 400 而不是 500
     */
    private static Map<String, String> adjacentParams(HttpServletRequest request) {
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        for (String name : List.of(ArticleNextDirective.ID, ArticleNextDirective.ORDER, ArticleNextDirective.CHANNEL_ID)) {
            if (StringUtils.isBlank(params.get(name))) {
                throw new Http400Exception("Param '" + name + "' is required.");
            }
        }
        return params;
    }

    /**
     * 上一篇、下一篇只给访问者读得到的文章，且只给列表字段。以前这两个接口不查浏览权限、又返回完整对象：
     * 匿名请求拿栏目ID就能读出会员栏目里文章的全文（docs/spec/article-management/plan.md H6）
     */
    @Nullable
    private Article readable(@Nullable Article article) {
        return article != null && accessGuard.isReadable(article, Contexts.findCurrentUser())
                ? withPublicSource(article) : null;
    }

    @Operation(summary = "上一篇文章_ArticlePrev", description = """
            在同一栏目里取与本篇相邻的一篇文章，方向与“下一篇文章”接口相反。用于文章页的“上一条”“下一条”，默认主题的各个文章页用
            `ArticleNext`、`ArticlePrev` 两个标签输出这两条。

            匿名可以调用。返回一篇文章（列表形式，不含正文）；没有相邻的文章，或者那篇文章访问者不能浏览时，返回 200 和空的响应体。

            - `id`、`order`、`channelId` 都要写，即本篇文章的 `id`、`order`（排列顺序）、`channelId`。缺少其中任何一个、或者不是数字时返回 400。
            - 只在这个栏目里找，不含子栏目；只比较排列顺序 `order`（相同时比较 ID），不看置顶和发布日期；只取已发布、已归档的文章。
            - `isDesc=true`（默认）时取 `order` 比本篇小的最近一篇，`isDesc=false` 时取比本篇大的最近一篇。
            - `isDesc` 写栏目的 `orderDesc` 时，取到的是在栏目的文章列表里排在本篇**后面**的一篇，默认主题把它显示为“下一条”；
              排在前面的一篇用“下一篇文章”接口（`ArticleNext`）取。名称与在列表中的位置正好相反，写模板时要留意。

            ## 标签使用示例

            `ArticlePrev` 标签的参数与本接口相同，取到的文章交给循环变量，没有时循环变量为空，要先判断。标签不检查浏览权限，
            缺少 `id`、`order`、`channelId` 时页面出错。与 `ArticleNext` 一起使用的写法见“下一篇文章”接口。

            ### 文章页的“下一条”

            ```freemarker
            [@ArticlePrev id=article.id order=article.order channelId=article.channelId isDesc=article.channel.orderDesc; prevItem]
            <p>下一条：[#if prevItem??]<a href="${prevItem.url}">${prevItem.title}</a>[#else]没有了[/#if]</p>
            [/@ArticlePrev]
            ```

            ### 栏目页固定按从早到晚排列时

            栏目页的列表不读“倒序排序”开关、固定写成 `orderBy='order_asc'`（先加的在前）时，上一条、下一条也要固定写 `isDesc='false'`，
            否则方向与列表相反：

            ```freemarker
            [@ArticlePrev id=article.id order=article.order channelId=article.channelId isDesc='false'; prevItem]
              [#if prevItem??]<a href="${prevItem.url}">${prevItem.title}</a>[/#if]
            [/@ArticlePrev]
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "id", description = "本篇文章的ID，即 `article.id`。必填",
            schema = @Schema(type = "string", format = "int64", requiredMode = Schema.RequiredMode.REQUIRED))
    @Parameter(in = ParameterIn.QUERY, name = "channelId", description = "本篇文章所在栏目的ID，即 `article.channelId`。只在这个栏目里找，不含子栏目。必填",
            schema = @Schema(type = "string", format = "int64", requiredMode = Schema.RequiredMode.REQUIRED))
    @Parameter(in = ParameterIn.QUERY, name = "order", description = "本篇文章的排列顺序，即 `article.order`。必填",
            schema = @Schema(type = "string", format = "int64", requiredMode = Schema.RequiredMode.REQUIRED))
    @Parameter(in = ParameterIn.QUERY, name = "isDesc", description = "栏目的文章列表是否按排列顺序从大到小排，一般写栏目的 `orderDesc`。`true` 取 `order` 比本篇小的一篇，`false` 取比本篇大的一篇。默认 `true`",
            schema = @Schema(type = "boolean"))
    @JsonView(Views.List.class)
    @GetMapping("/prev")
    @Nullable
    public Article prev(@RequestParam(defaultValue = "true") boolean isDesc, HttpServletRequest request) {
        Map<String, String> params = adjacentParams(request);
        return readable(ArticleNextDirective.query(params, isDesc ? articleService::findPrev : articleService::findNext));
    }

    @Operation(summary = "文章浏览计数。文章页打开时调用，浏览次数加 1", description = """
            文章页每打开一次调用一次：这篇文章的总、日、周、月、季、年浏览次数加 1，所在栏目及各级上级栏目的浏览次数、站点的访问量也各加 1。
            返回文章的总浏览次数（`views`）。文章页生成了静态页、或被 CDN 缓存时，服务器不再渲染页面，浏览次数只能这样统计，
            默认主题的各个文章页都调用它。

            会员登录后调用时，这篇文章同时记入他在会员中心的“最近浏览”，“猜你喜欢”（基础版）也用这份记录；文章页不调用这个接口，就没有浏览记录。

            匿名可以调用。只对访问者读得到的文章计数：文章不存在、不是已发布或已归档状态、或者访问者不能浏览文章所在的栏目时，
            返回 `0`，不计数，也不记浏览记录。

            返回值是长整数，在 JSON 里是带引号的字符串，如 `"128"`。新增的次数先累积在内存里，大约每分钟写入数据库一次。
            返回值和模板里的 `article.views` 是已经写入数据库的次数，不含最近这一分钟。只读取次数、不计数用“文章统计数据”接口。
            规则见[访问统计与浏览量](https://docs.ujcms.com/seo/visit-statistics.html#_4-3-规则)的“规则”一节。

            ## 接口调用示例

            ### 文章页显示并累加浏览次数

            默认主题文章页的写法：

            ```freemarker
            浏览 <span id="articleViews">—</span> 次
            <script nonce="${csp_nonce!''}">
              fetch('${api}/article/view/${article.id?c}')
                .then(response => response.json())
                .then(views => { document.getElementById('articleViews').textContent = views; })
                .catch(() => {});
            </script>
            ```

            ### 前后端分离的文章页

            文章渲染后调用一次。带上访问令牌时，同时记入会员的“最近浏览”：

            ```js
            const headers = accessToken ? { Authorization: 'Bearer ' + accessToken } : {};
            const views = await fetch('/api/article/view/' + articleId, { headers }).then(r => r.json());
            document.getElementById('articleViews').textContent = views;
            ```

            ## 注意事项

            - 计数不去重：同一个访客刷新页面也会重复计数。
            - 这个接口已经给站点的访问量加了 1。页脚再调用站点的计数接口时会重复计数：默认主题在文章模板开头写
              `[#assign pageViewCounted = true/]`，页脚见到它就改用只读的站点统计接口，见
              [访问统计与浏览量](https://docs.ujcms.com/seo/visit-statistics.html#_4-2-在模板里使用)的“在模板里使用”一节。
            """)
    @GetMapping("/view/{id:[\\d]+}")
    public long view(@Parameter(description = "文章ID") @PathVariable Long id) {
        // 登录会员的浏览会触发浏览监听器（如浏览历史记录），匿名浏览仅计数
        // 只对访问者读得到的文章计数、记浏览历史：否则拿任意ID调用，草稿、别的站点的文章也会进到自己的浏览历史里
        User user = Contexts.findCurrentUser();
        Long userId = Optional.ofNullable(user).map(GeneratedUser::getId).orElse(null);
        return viewCountService.viewArticle(id, userId, article -> accessGuard.isReadable(article, user));
    }

    /**
     * 顶、踩、统计数据只对访问者读得到的文章开放
     */
    private boolean isReadable(Long id) {
        Article article = articleService.select(id);
        return article != null && accessGuard.isReadable(article, Contexts.findCurrentUser());
    }

    @Operation(summary = "顶文章。顶一次，返回新的顶次数", description = """
            文章页的“顶”按钮调用：这篇文章的顶次数加 1，返回加 1 之后的总次数。默认主题的文章页、下载详情页、文库详情页都有顶、踩按钮，
            当前的次数从“文章统计数据”接口的 `ups`、`downs` 读取。

            匿名可以调用，不需要登录。在主题里用 `${api}` 调用时要带 CSRF 令牌，没带或不对时返回 403；`/api/…` 不需要。

            返回整数：

            - 大于 0：顶成功，值是新的顶次数；
            - `-1`：这个访客已经顶或踩过这篇文章，或者超过了每分钟的互动次数限制，不计数；
            - `0`：文章不存在、未公开，或者访问者不能浏览文章所在的栏目，不计数。

            “同一个访客”按 IP 或浏览器标识 Cookie `ujcms-unique-visitor`（没有时这次请求设置它）判断，两者满足其一就算参与过。
            顶和踩合并计算，顶过就不能再踩；这个限制一直有效，与是否登录无关。多人共用一个出口 IP（如学校、单位）时，只有第一个人能顶或踩；
            程序前面有 Nginx、CDN 而没有设置 `ujcms.ip-proxy-depth` 时，所有访客的 IP 相同，每篇文章全站只能被顶或踩一次。
            每个 IP 每分钟的次数限制由配置项 `ujcms.interaction-max-per-minute` 设置，默认不限。
            见[访问统计与浏览量](https://docs.ujcms.com/seo/visit-statistics.html#_4-4-文章的顶和踩)的“文章的顶和踩”一节。

            ## 接口调用示例

            ### 文章页的顶按钮

            `window.fetchCsrf()`、`window.request()`、`window.displayAlert()` 来自默认主题的 `assets/js/theme.js`：
            前者取 CSRF 令牌，`request` 把令牌放进请求头，出错时抛出带 `status`、`message` 的错误。

            ```freemarker
            <button type="button" id="upButton">顶 <span id="articleUps">0</span></button>
            <script nonce="${csp_nonce!''}">
              document.getElementById('upButton').addEventListener('click', async () => {
                try {
                  await window.fetchCsrf();
                  const ups = await window.request('POST', '${api}/article/up/${article.id?c}');
                  if (ups <= 0) {
                    window.displayAlert('您已经参与过一次！');
                  } else {
                    document.getElementById('articleUps').textContent = ups;
                  }
                } catch (e) {
                  window.displayAlert(e.message || '操作失败');
                }
              });
            </script>
            ```

            ### 不用默认主题的函数

            自己取令牌，放进请求头 `X-CSRF-TOKEN`：

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function upArticle() {
                const csrf = await fetch('${api}/env/csrf', { credentials: 'include' }).then(r => r.json());
                const response = await fetch('${api}/article/up/${article.id?c}', {
                  method: 'POST',
                  credentials: 'include',
                  headers: { 'X-CSRF-TOKEN': csrf.token },
                });
                return response.json();
              }
            </script>
            ```

            ### 小程序、App

            用 `/api/…`，不需要 CSRF 令牌。小程序、App 一般不保存 Cookie，“同一个访客”只能按 IP 判断。

            ```js
            const ups = await fetch('/api/article/up/' + articleId, { method: 'POST' }).then(r => r.json());
            if (ups > 0) {
              showUps(ups);
            } else {
              showMessage('您已经参与过一次！');
            }
            ```
            """)
    @ApiResponses(value = {@ApiResponse(description = "顶之后的总次数。已经顶或踩过、超过次数限制时为 `-1`；文章不可见时为 `0`")})
    @PostMapping("/up/{id:[\\d]+}")
    public int up(@Parameter(description = "文章ID") @PathVariable Long id,
                  HttpServletRequest request, HttpServletResponse response) {
        if (!isReadable(id)) {
            return 0;
        }
        if (actionExist(id, Article.ACTION_OPTION_UP, request, response)) {
            return -1;
        }
        return bufferService.incrementUps(id);
    }

    @Operation(summary = "踩文章。踩一次，返回新的踩次数", description = """
            文章页的“踩”按钮调用：这篇文章的踩次数加 1，返回加 1 之后的总次数。规则与“顶文章”接口相同。

            匿名可以调用，不需要登录。在主题里用 `${api}` 调用时要带 CSRF 令牌，没带或不对时返回 403；`/api/…` 不需要。

            返回整数：

            - 大于 0：踩成功，值是新的踩次数；
            - `-1`：这个访客已经顶或踩过这篇文章，或者超过了每分钟的互动次数限制，不计数；
            - `0`：文章不存在、未公开，或者访问者不能浏览文章所在的栏目，不计数。

            顶和踩合并计算：同一个访客（同一个 IP 或同一个浏览器）对一篇文章只能顶或踩一次，踩过就不能再顶。
            见[访问统计与浏览量](https://docs.ujcms.com/seo/visit-statistics.html#_4-4-文章的顶和踩)的“文章的顶和踩”一节。

            ## 接口调用示例

            ### 文章页的踩按钮

            默认主题的写法，`window.fetchCsrf()`、`window.request()` 来自默认主题的 `assets/js/theme.js`：

            ```freemarker
            <button type="button" id="downButton">踩 <span id="articleDowns">0</span></button>
            <script nonce="${csp_nonce!''}">
              document.getElementById('downButton').addEventListener('click', async () => {
                try {
                  await window.fetchCsrf();
                  const downs = await window.request('POST', '${api}/article/down/${article.id?c}');
                  if (downs <= 0) {
                    window.displayAlert('您已经参与过一次！');
                  } else {
                    document.getElementById('articleDowns').textContent = downs;
                  }
                } catch (e) {
                  window.displayAlert(e.message || '操作失败');
                }
              });
            </script>
            ```

            ### 小程序、App

            ```js
            const downs = await fetch('/api/article/down/' + articleId, { method: 'POST' }).then(r => r.json());
            ```
            """)
    @ApiResponses(value = {@ApiResponse(description = "踩之后的总次数。已经顶或踩过、超过次数限制时为 `-1`；文章不可见时为 `0`")})
    @PostMapping("/down/{id:[\\d]+}")
    public int down(@Parameter(description = "文章ID") @PathVariable Long id,
                    HttpServletRequest request, HttpServletResponse response) {
        if (!isReadable(id)) {
            return 0;
        }
        if (actionExist(id, Article.ACTION_OPTION_DOWN, request, response)) {
            return -1;
        }
        return bufferService.incrementDowns(id);
    }

    private boolean actionExist(Long id, String option, HttpServletRequest request, HttpServletResponse response) {
        Site site = siteResolver.resolve(request);
        long cookie = Constants.retrieveIdentityCookie(request, response);
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        // 匿名互动 IP 限流（默认关闭）：超限时视为不可再操作（与“已操作”同样返回 true）
        if (interactionCounter.isExcessive(ip, props.getInteractionMaxPerMinute())) {
            return true;
        }
        Long userId = Optional.ofNullable(Contexts.findCurrentUser()).map(GeneratedUser::getId).orElse(null);
        if (actionService.existsBy(Article.ACTION_TYPE_UP_DOWN, id, null, null, null, ip, cookie)) {
            return true;
        }
        actionService.insert(new Action(Article.ACTION_TYPE_UP_DOWN, id,
                option, site.getId(), userId, ip, cookie));
        interactionCounter.updateCount(ip);
        return false;
    }

    @Operation(summary = "附件下载签名。取下载地址要带的时间和签名", description = """
            文章的附件（`file`）和附件集（`fileList`）通过带签名的地址下载：先调用本接口取签名，再拼成下载地址。
            默认主题的文章页、下载详情页在页面打开后用它生成下载链接。

            匿名可以调用。返回纯文本（不是 JSON）`time=…&key=…`：`time` 是当前时间的毫秒数，`key` 是签名，
            如 `time=1763520000000&key=3f9a0c…`。拼成的下载地址：

            - 附件：`/download-file/{文章ID}?time=…&key=…`；
            - 附件集里的第 N 个（从 0 算起）：`/download-file/{文章ID}/{N}?time=…&key=…`。

            下载地址是文章所在站点的前台地址，不是 `/api` 接口：模板里用 `${dy}` 开头，以子目录访问的站点要带上子目录，
            文章不属于这个站点时返回 404。

            - 本接口对任何文章ID都返回签名，不检查文章；下载时才检查：文章须对访问者可见，规则与打开文章页相同。
            - 签名 24 小时内有效，过期或不对时下载返回 403。不要把签名写进模板输出或静态页，要在页面打开时取。
            - 附件集里没有第 N 个、或者文件不存在时返回 404。每下载一次，文章的下载次数加 1。
            - 文件不在当前的附件存储点（外部地址，或者上传后改过存储点）时，直接跳转到文件的原地址。
            - 签名的密钥是配置项 `ujcms.download-secret`。没有配置时程序每次启动随机生成一个，重启前取到的签名随之失效；
              集群部署时各节点要配置相同的值。

            见[文章页模板](https://docs.ujcms.com/theme/article-templates.html#五、附件下载链接)的“附件下载链接”一节。

            ## 接口调用示例

            ### 附件集的下载链接

            默认主题文章页的写法：先输出没有地址的链接，取到签名后给每个链接补上地址。

            ```freemarker
            [#list article.fileList as file]
            <a class="article-download">${file.name}</a>
            [/#list]
            <script nonce="${csp_nonce!''}">
              fetch('${api}/article/download-params/${article.id?c}')
                .then(response => response.text())
                .then(sig => {
                  document.querySelectorAll('.article-download').forEach((el, i) => {
                    el.setAttribute('href', '${dy}/download-file/${article.id?c}/' + i + '?' + sig);
                  });
                });
            </script>
            ```

            ### 附件的“立即下载”

            默认主题下载详情页的写法：

            ```freemarker
            [#if article.file?has_content]
            <a id="articleDownload">立即下载（${article.fileSize!}）</a>
            <script nonce="${csp_nonce!''}">
              fetch('${api}/article/download-params/${article.id?c}')
                .then(response => response.text())
                .then(sig => {
                  document.getElementById('articleDownload').setAttribute('href', '${dy}/download-file/${article.id?c}?' + sig);
                });
            </script>
            [/#if]
            ```

            ### 前后端分离的页面

            `siteBase` 是文章所在站点的前台地址（程序的地址，以子目录访问的站点加上子目录）：

            ```js
            const sig = await fetch('/api/article/download-params/' + articleId).then(r => r.text());
            const href = siteBase + '/download-file/' + articleId + '/0?' + sig;
            ```
            """)
    @ApiResponses(value = {@ApiResponse(description = "纯文本：当前时间的毫秒数和签名。如：`time=1763520000000&key=3f9a0c…`")})
    @GetMapping("/download-params/{id:[\\d]+}")
    public String downloadParam(@Parameter(description = "文章ID") @PathVariable Long id) {
        long time = System.currentTimeMillis();
        String secret = props.getDownloadSecret();
        String key = Utils.getDownloadKey(id, time, secret);
        return "time=" + time + "&key=" + key;
    }

    @Operation(summary = "文章统计数据。读取浏览、顶踩等次数，不计数", description = """
            读取一篇文章的各项次数，不增加次数：

            - `views` 总浏览次数；`dayViews`、`weekViews`、`monthViews`、`quarterViews`、`yearViews` 日、周、月、季、年浏览次数，到期自动清零；
            - `comments` 评论次数、`downloads` 下载次数、`favorites` 收藏次数、`ups` 顶次数、`downs` 踩次数。

            默认主题的文章页用它显示顶、踩和收藏的次数：静态页和被缓存的页面里，这些数字不能在生成页面时写死，要在页面打开后取。

            匿名可以调用。文章不存在、未公开，或者访问者不能浏览文章所在的栏目时返回 404。`views`、`yearViews` 是长整数，
            在 JSON 里是字符串，其余是数字。浏览次数大约每分钟写入数据库一次，不含最近这一分钟新增的；顶、踩、下载次数是实时的。
            要统计一次浏览并取得浏览次数，用“文章浏览计数”接口。

            ## 接口调用示例

            ### 显示顶、踩次数

            ```freemarker
            顶 <span id="articleUps">0</span> 踩 <span id="articleDowns">0</span>
            <script nonce="${csp_nonce!''}">
              fetch('${api}/article/buffer/${article.id?c}')
                .then(response => response.ok ? response.json() : null)
                .then(buffer => {
                  if (!buffer) return;
                  document.getElementById('articleUps').textContent = buffer.ups;
                  document.getElementById('articleDowns').textContent = buffer.downs;
                })
                .catch(() => {});
            </script>
            ```

            ### 下载详情页显示下载次数

            ```freemarker
            下载 <span id="articleDownloads">${article.downloads}</span> 次
            <script nonce="${csp_nonce!''}">
              fetch('${api}/article/buffer/${article.id?c}')
                .then(response => response.ok ? response.json() : null)
                .then(buffer => { if (buffer) document.getElementById('articleDownloads').textContent = buffer.downloads; })
                .catch(() => {});
            </script>
            ```
            """)
    @GetMapping("/buffer/{id:[\\d]+}")
    public ArticleBuffer buffer(@Parameter(description = "文章ID") @PathVariable Long id) {
        ArticleBuffer buffer = isReadable(id) ? bufferService.select(id) : null;
        if (buffer == null) {
            throw new Http404Exception("ArticleBuffer not found. id=" + id);
        }
        return buffer;
    }
}
