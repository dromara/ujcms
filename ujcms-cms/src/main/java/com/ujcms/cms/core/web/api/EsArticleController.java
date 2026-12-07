package com.ujcms.cms.core.web.api;

import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.component.BrowsePermission;
import com.ujcms.cms.core.lucene.ArticleLucene;
import com.ujcms.cms.core.lucene.domain.EsArticle;
import com.ujcms.cms.core.web.directive.ArticleListDirective;
import com.ujcms.cms.core.web.directive.EsArticleListDirective;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.common.query.OffsetLimitRequest;
import com.ujcms.common.query.QueryUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 文章前台(全文检索) 接口
 *
 * @author PONY
 */
@Tag(name = "文章全文检索接口", description = "在全文索引里按关键词检索文章，按相关度排列，结果带高亮的标题和正文片段，用于站内搜索。对应模板标签 `EsArticleList`、`EsArticlePage`。")
@RestController
@RequestMapping({API + "/article/es", FRONTEND_API + "/article/es"})
public class EsArticleController {
    private final ArticleLucene articleLucene;
    private final SiteResolver siteResolver;
    private final BrowsePermission browsePermission;

    public EsArticleController(ArticleLucene articleLucene, SiteResolver siteResolver,
                               BrowsePermission browsePermission) {
        this.articleLucene = articleLucene;
        this.siteResolver = siteResolver;
        this.browsePermission = browsePermission;
    }

    private Page<EsArticle> query(Map<String, String> params, Long defaultSiteId, Pageable pageable) {
        Map<String, String> publicParams = new HashMap<>(params);
        // 前台接口只允许获取已发布、已归档的数据
        publicParams.put(ArticleListDirective.STATUS, ArticleListDirective.publicStatus(params).stream()
                .map(String::valueOf).collect(Collectors.joining(",")));
        // 前台接口不允许获取不允许搜索的栏目的文章
        publicParams.remove(EsArticleListDirective.IS_INCLUDE_DISABLED);
        return EsArticleListDirective.query(publicParams, defaultSiteId, pageable, articleLucene, browsePermission);
    }

    /**
     * 全文检索文章列表。
     */
    @Operation(summary = "全文检索文章列表_EsArticleList", description = """
            在全文索引里按关键词检索文章，不分页，取前若干篇，默认按相关度排列。用于按关键词取几篇文章的地方，如侧栏的“相关搜索”；
            站内搜索页要翻页，用“全文检索文章分页”接口或 `EsArticlePage` 标签。

            匿名可以调用。返回检索结果数组，没有命中时为空数组 `[]`。

            - 只返回已发布的文章：`status=1` 取已归档的，`status=0,1` 两者都取，写其它状态不起作用。
              始终不返回关闭了“允许搜索”的栏目里的文章，只在访问者能浏览的栏目里检索。
            - `q` 同时搜标题和正文（`isIncludeBody=false` 时只搜标题），标题里有关键词的排得更靠前。关键词按中文分词拆成几个词：
              `isOperatorAnd=false`（默认）时出现任一个词即可；`true` 时这些词要全部出现在标题里，或者全部出现在正文里。
              关键词里的引号、加号、减号等只当普通文字。不写 `q` 时不按关键词筛选，列出符合其余条件的文章。
              匹配规则见[全文检索](https://docs.ujcms.com/content/fulltext-search.html#匹配与排序)的“匹配与排序”一节。
            - 不写 `siteId` 时只搜当前站点。`channelId` 只接受栏目ID，全文检索没有按别名筛选的 `channel` 参数。
            - `endPublishDate` 只写日期时包含这一天，写了时刻的不含这一刻。
            - 默认按相关度排列。`orderBy` 只能按发布日期 `publishDate` 和自定义索引字段 `i1`–`i6`、`n1`–`n4`、`d1`–`d4` 排序，
              写其它字段返回 400，提示 `Full-text search cannot sort by '…'`。
            - 不写 `limit` 时最多返回 1000 篇，每篇都带全部正文 `body`，调用时要写上 `limit`。

            每篇结果是写入索引时保存的数据，不是完整的文章对象：

            - `id`、`title`、`url`、`image`（标题图）、`publishDate`、`status`；`description` 是文章的 SEO描述，没填时为空，
              与文章对象里从正文截取的摘要不同；
            - `channel` 有 `id`、`name`、`url` 和 `paths`（从一级栏目到本栏目的各级栏目），`site` 有 `id`、`name`、`url`；
            - `highlightTitle`、`highlightBody` 是带高亮的标题和正文片段，命中的词用 `<em>` 标签包住，片段里其余的文字已经转义；
              没有命中时为 `null`。正文片段的长度由 `fragmentSize` 决定；
            - `body` 是写入索引的全部正文（纯文本，含副标题、完整标题、SEO描述和图片集的名称、描述）；`score` 是相关度得分。

            `url`、栏目名称等是写入索引时的值：改了栏目名称、文章链接形态等设置之后要重建索引，
            见[全文检索](https://docs.ujcms.com/content/fulltext-search.html#什么时候需要重建)的“什么时候需要重建”一节。

            发布日期也可以参与评分（日期衰减）：`dateExpScale`（衰减半径，单位为天）大于 0 时，越新的文章日期得分越高。
            日期得分以 `dateExpBoost` 为满分，发布时间每过一个衰减半径，就乘一次衰减率 `dateExpDecay`，再与关键词的匹配得分相加；
            `dateExpOffset` 天以内发布的文章不衰减。如衰减半径 10、衰减率 0.5、`dateExpBoost` 为 3 时，今天发布的文章日期得分 3，
            10 天前的 1.5，20 天前的 0.75，30 天前的 0.375。默认主题的搜索页写 `dateExpScale='365'`，一年前发布的文章日期得分减半。

            ## 标签使用示例

            `EsArticleList` 标签的参数与本接口相同，取到的检索结果列表交给循环变量。

            ### 按关键词取几篇文章

            ```freemarker
            [@EsArticleList q='图书馆' limit='5'; list]
            <ul>
              [#list list as bean]
              <li><a href="${bean.url}">${bean.title}</a> ${format(bean.publishDate, 'yyyy-MM-dd')}</li>
              [/#list]
            </ul>
            [/@EsArticleList]
            ```

            ### 文章页：标题相近的文章

            用当前文章的标题只搜标题，并排除当前文章。文章页的相关文章一般用 `ArticleRelatedList` 标签，它先列编辑手选的文章。

            ```freemarker
            [@EsArticleList q=article.title isIncludeBody='false' excludeId=article.id limit='5'; list]
            [#if list?size gt 0]
            <h5>相关搜索</h5>
            <ul>
              [#list list as bean]
              <li><a href="${bean.url}">${bean.title}</a></li>
              [/#list]
            </ul>
            [/#if]
            [/@EsArticleList]
            ```

            ### 本栏目里的检索结果按发布日期排列

            ```freemarker
            [@EsArticleList q='招聘' channelId=channel.id orderBy='publishDate_desc' limit='10'; list]
              [#list list as bean]
              <a href="${bean.url}">${bean.title}</a>
              [/#list]
            [/@EsArticleList]
            ```

            ### 与接口的区别

            - `isIncludeDisabled='true'` 只在标签里有效：连同关闭了“允许搜索”的栏目里的文章一起检索。
            - `status` 按所写的取，接口只接受 `0`、`1`。
            - `orderBy` 写了不支持的字段时，所在页面无法显示。

            ## 注意事项

            - 自定义索引字段 `i1`–`i6`、`n1`–`n4`、`d1`–`d4` 以及 `k1`–`k8`、`s1`–`s6`、`b1`–`b4` 是留给二次开发的，
              程序自带的索引不写入它们。
            - 文章发布了却搜不到时，先确认文章是已发布状态、所在栏目开着“允许搜索”、访问者能浏览这个栏目，再重建索引，
              见[全文检索](https://docs.ujcms.com/content/fulltext-search.html#三、重建索引)的“重建索引”一节。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点（按访问的域名或子目录确定）",
            schema = @Schema(type = "string", format = "int64"))
    // 为保持全文检索的单纯性（即不需依赖其它 Service，不提供 channel 参数），以便将 ES 做成单独的服务
    @Parameter(in = ParameterIn.QUERY, name = "channelId", description = "栏目ID，多个用英文逗号分隔。只在这些栏目里检索，默认包含子栏目。全文检索没有按别名筛选的参数",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "beginPublishDate", description = "发布日期的起点，含这一刻。如：`2026-01-01`",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(in = ParameterIn.QUERY, name = "endPublishDate", description = "发布日期的终点。只写日期时含这一天，如：`2026-07-01`；写了时刻的不含这一刻，如：`2026-07-01 08:00:00`",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(in = ParameterIn.QUERY, name = "isWithImage", description = "是否有标题图。`true` 只取有标题图的文章，`false` 只取没有的。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "q", description = "关键词，匹配标题和正文（`isIncludeBody=false` 时只匹配标题）。不写时不按关键词筛选。如：`图书馆`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "isIncludeBody", description = "是否同时搜索正文。`false` 只搜标题。默认 `true`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isOperatorAnd", description = "关键词分出的几个词是否都要出现。`true` 要全部出现在标题里或全部出现在正文里，`false` 出现任一个即可。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "fragmentSize", description = "正文高亮片段 `highlightBody` 的长度（字数）。默认 `100`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "excludeId", description = "不要的文章ID，多个用英文逗号分隔。常用来排除当前文章",
            schema = @Schema(type = "string", format = "int64 array"))
    @Parameter(in = ParameterIn.QUERY, name = "status", description = "文章状态：`0` 已发布，`1` 已归档，多个用英文逗号分隔，如：`0,1`。其它值不起作用。默认 `0`",
            schema = @Schema(type = "string", format = "int16 array"))
    @Parameter(in = ParameterIn.QUERY, name = "isIncludeSubChannel", description = "按栏目检索时是否包含各级子栏目的文章。默认 `true`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isIncludeSubSite", description = "是否包含子站点的文章。默认 `false`",
            schema = @Schema(type = "boolean"))

    @Parameter(in = ParameterIn.QUERY, name = "dateExpScale", description = "日期衰减半径，单位：天。大于 0 时发布日期参与评分，越新得分越高；为 `0` 时不参与。默认 `0`。如：`365`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "dateExpOffset", description = "日期不衰减的天数：这些天以内发布的文章，日期得分都是满分。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "dateExpDecay", description = "日期衰减率：发布时间到达衰减半径时，日期得分降到满分的多少，大于 0、小于 1。默认 `0.5`",
            schema = @Schema(type = "number", format = "double"))
    @Parameter(in = ParameterIn.QUERY, name = "dateExpBoost", description = "日期得分的满分，即日期得分乘以的倍数。默认 `3`",
            schema = @Schema(type = "integer", format = "int32"))

    @Parameter(in = ParameterIn.QUERY, name = "isAllSite", description = "是否检索全部站点。写了 `siteId` 时以 `siteId` 为准。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。不写时按相关度。只能按 `publishDate` 和自定义索引字段 `i1`–`i6`、`n1`–`n4`、`d1`–`d4` 排序，加 `_desc` 为倒序，其它字段返回 400。如：`publishDate_desc`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`。只能取到排在前 10000 条里的结果，超出的为空",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`；小于 1 或大于 1000 时按 1000",
            schema = @Schema(type = "integer", format = "int32"))
    @GetMapping
    public List<EsArticle> list(HttpServletRequest request) {
        Site site = siteResolver.resolve(request);
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        int offset = Directives.getOffset(params);
        int limit = Directives.getLimit(params);
        Sort sort = Directives.getSort(params);
        Page<EsArticle> pagedList = query(params, site.getId(), OffsetLimitRequest.of(offset, limit, sort));
        return pagedList.getContent();
    }

    @Operation(summary = "全文检索文章分页_EsArticlePage", description = """
            站内搜索：在全文索引里按关键词检索文章，分页返回，结果带高亮的标题和正文片段。默认主题的搜索页 `/search`
            （模板 `sys_search`）用 `EsArticlePage` 标签写，页面上的“所属栏目”“时间范围”就是 `channelId`、`beginPublishDate`、`endPublishDate`。

            匿名可以调用。返回分页结果：`content` 是当前页的检索结果，`page` 里是 `size`、`number`（从 0 算起）、`totalElements`、
            `totalPages`，数值都是字符串。参数、匹配规则、排序和每篇结果的字段与“全文检索文章列表”接口相同，只是用 `page`、`pageSize` 分页：

            - `page` 默认 1；`pageSize` 默认 10，最大 1000。只能翻到排在前 10000 条里的结果，之后的页为空；要找的文章排在后面时，加条件缩小范围。
            - 只返回已发布的文章（`status` 只接受 `0`、`1`），不返回关闭了“允许搜索”的栏目里的文章，只在访问者能浏览的栏目里检索。
            - `q` 同时搜标题和正文，标题里有关键词的排得更靠前；`isOperatorAnd=true` 时分出的词要全部出现在标题里或全部出现在正文里。
              不写 `q` 时列出符合其余条件的文章。
            - 默认按相关度排列；`orderBy` 只能按 `publishDate` 和 `i1`–`i6`、`n1`–`n4`、`d1`–`d4`，写其它字段返回 400。
            - `highlightTitle`、`highlightBody` 里命中的词用 `<em>` 标签包住，其余文字已经转义；没有命中时为 `null`。
              `description` 是 SEO描述，没填时为空。
            - `dateExpScale` 等让发布日期参与评分，越新的文章越靠前，算法见“全文检索文章列表”接口。
            - 默认主题的搜索页写的是 `isOperatorAnd='true'`、`fragmentSize='200'`、`dateExpScale='365'`。

            搜索页的使用说明见[全文检索](https://docs.ujcms.com/content/fulltext-search.html#一、前台搜索)的“前台搜索”一节，
            搜索不到文章时的排查见同一篇的“[重建索引](https://docs.ujcms.com/content/fulltext-search.html#三、重建索引)”一节。

            ## 标签使用示例

            `EsArticlePage` 标签的参数与本接口相同，取到的分页对象交给循环变量，当前页的检索结果在 `pagedList.content` 里。
            不写 `page`、`pageSize` 时，页码取地址参数 `?page=`，每页条数取所在页面的，搜索页是 10 条。

            ### 搜索页：关键词来自地址参数，输出高亮

            默认主题搜索页的写法。没有输入关键词时只显示搜索框，不列结果。`highlightTitle`、`highlightBody` 只有 `<em>` 是标签，
            要放在 `[#noescape]` 里输出；没有命中时为空，这时退回到 `title` 和截取的 `body`，这两项是未转义的文字，要用 `?html` 转义。
            命中的词的样式自己写，如 `.result em { color: #c00; font-style: normal; }`。

            ```freemarker
            [#assign queryText = Params.q!''/]
            <form action="${dy}/search" method="get">
              <input type="text" name="q" value="${queryText}">
              <button type="submit">搜索</button>
            </form>
            [#if queryText != '']
            [@EsArticlePage q=queryText isOperatorAnd='true' fragmentSize='200' dateExpScale='365'; pagedList]
              <p>为您找到相关结果 ${pagedList.totalElements} 篇</p>
              [#if pagedList.totalElements == 0]
              <p>暂无搜索结果</p>
              [#else]
              <ul>
                [#list pagedList.content as bean]
                <li class="result">
                  <a href="${bean.url}">[#noescape]${bean.highlightTitle!((bean.title!'')?html)}[/#noescape]</a>
                  <p>[#noescape]${bean.highlightBody!((substring(bean.body, 200, '...')!'')?html)}[/#noescape]</p>
                  <span>[#list bean.channel.paths as c]${c.name}[#if c_has_next] &gt; [/#if][/#list]</span>
                  <span>${format(bean.publishDate, 'yyyy-MM-dd')}</span>
                </li>
                [/#list]
              </ul>
              [#include '../snippets/page.html'/]
              [/#if]
            [/@EsArticlePage]
            [/#if]
            ```

            ### 按栏目和时间范围筛选

            搜索表单里加上栏目下拉框（`name="channelId"`）和两个日期框（`name="beginPublishDate"`、`name="endPublishDate"`），
            把地址参数原样传给标签。参数为空时不起作用；`channelId` 包含子栏目；结束日期只写日期时包含这一天。
            栏目下拉框的写法见“栏目列表”接口的“搜索页的栏目下拉框”示例。

            ```freemarker
            [@EsArticlePage q=Params.q!'' channelId=Params.channelId!'' beginPublishDate=Params.beginPublishDate!'' endPublishDate=Params.endPublishDate!'' isOperatorAnd='true'; pagedList]
              [#list pagedList.content as bean]
              <a href="${bean.url}">${bean.title}</a> ${format(bean.publishDate, 'yyyy-MM-dd')}
              [/#list]
              [#include '../snippets/page.html'/]
            [/@EsArticlePage]
            ```

            ### 新发布的在前

            按发布日期排列，不按相关度：

            ```freemarker
            [@EsArticlePage q=Params.q!'' orderBy='publishDate_desc'; pagedList]
              [#list pagedList.content as bean]
              <a href="${bean.url}">${bean.title}</a>
              [/#list]
              [#include '../snippets/page.html'/]
            [/@EsArticlePage]
            ```

            ### 搜索全部站点

            ```freemarker
            [@EsArticlePage q=Params.q!'' isAllSite='true'; pagedList]
              [#list pagedList.content as bean]
              <a href="${bean.url}">${bean.title}</a> <span>${bean.site.name}</span>
              [/#list]
              [#include '../snippets/page.html'/]
            [/@EsArticlePage]
            ```

            ### 与接口的区别

            - `isIncludeDisabled='true'` 只在标签里有效：连同关闭了“允许搜索”的栏目里的文章一起检索。
            - `status` 按所写的取，接口只接受 `0`、`1`。
            - `orderBy` 写了不支持的字段时，所在页面无法显示。
            - 浏览权限与接口相同；搜索页是动态页面，按访问者的用户组检索。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点（按访问的域名或子目录确定）",
            schema = @Schema(type = "string", format = "int64"))
    // 为保持全文检索的单纯性（即不需依赖其它 Service，不提供 channel 参数），以便将 ES 做成单独的服务
    @Parameter(in = ParameterIn.QUERY, name = "channelId", description = "栏目ID，多个用英文逗号分隔。只在这些栏目里检索，默认包含子栏目。全文检索没有按别名筛选的参数",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "beginPublishDate", description = "发布日期的起点，含这一刻。如：`2026-01-01`",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(in = ParameterIn.QUERY, name = "endPublishDate", description = "发布日期的终点。只写日期时含这一天，如：`2026-07-01`；写了时刻的不含这一刻，如：`2026-07-01 08:00:00`",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(in = ParameterIn.QUERY, name = "isWithImage", description = "是否有标题图。`true` 只取有标题图的文章，`false` 只取没有的。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "q", description = "关键词，匹配标题和正文（`isIncludeBody=false` 时只匹配标题）。不写时不按关键词筛选。如：`图书馆`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "isIncludeBody", description = "是否同时搜索正文。`false` 只搜标题。默认 `true`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isOperatorAnd", description = "关键词分出的几个词是否都要出现。`true` 要全部出现在标题里或全部出现在正文里，`false` 出现任一个即可。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "fragmentSize", description = "正文高亮片段 `highlightBody` 的长度（字数）。默认 `100`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "excludeId", description = "不要的文章ID，多个用英文逗号分隔",
            schema = @Schema(type = "string", format = "int64 array"))
    @Parameter(in = ParameterIn.QUERY, name = "status", description = "文章状态：`0` 已发布，`1` 已归档，多个用英文逗号分隔，如：`0,1`。其它值不起作用。默认 `0`",
            schema = @Schema(type = "string", format = "int16 array"))
    @Parameter(in = ParameterIn.QUERY, name = "isIncludeSubChannel", description = "按栏目检索时是否包含各级子栏目的文章。默认 `true`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isIncludeSubSite", description = "是否包含子站点的文章。默认 `false`",
            schema = @Schema(type = "boolean"))

    @Parameter(in = ParameterIn.QUERY, name = "dateExpScale", description = "日期衰减半径，单位：天。大于 0 时发布日期参与评分，越新得分越高；为 `0` 时不参与。默认 `0`。如：`365`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "dateExpOffset", description = "日期不衰减的天数：这些天以内发布的文章，日期得分都是满分。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "dateExpDecay", description = "日期衰减率：发布时间到达衰减半径时，日期得分降到满分的多少，大于 0、小于 1。默认 `0.5`",
            schema = @Schema(type = "number", format = "double"))
    @Parameter(in = ParameterIn.QUERY, name = "dateExpBoost", description = "日期得分的满分，即日期得分乘以的倍数。默认 `3`",
            schema = @Schema(type = "integer", format = "int32"))

    @Parameter(in = ParameterIn.QUERY, name = "isAllSite", description = "是否检索全部站点。写了 `siteId` 时以 `siteId` 为准。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。不写时按相关度。只能按 `publishDate` 和自定义索引字段 `i1`–`i6`、`n1`–`n4`、`d1`–`d4` 排序，加 `_desc` 为倒序，其它字段返回 400。如：`publishDate_desc`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少条。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @GetMapping("/page")
    public Page<EsArticle> page(HttpServletRequest request) {
        Site site = siteResolver.resolve(request);
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        // spring-data 的 page 从 0 开始
        int page = Directives.getPage(params) - 1;
        int pageSize = Directives.getPageSize(params);
        Sort sort = Directives.getSort(params);
        return query(params, site.getId(), PageRequest.of(page, pageSize, sort));
    }
}
