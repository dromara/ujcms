package com.ujcms.cms.ext.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.Attachment;
import com.ujcms.cms.core.component.ArticleAccessGuard;
import com.ujcms.cms.core.component.BrowsePermission;
import com.ujcms.cms.core.component.CaptchaGuard;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.ArticleService;
import com.ujcms.cms.core.service.AttachmentService;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.cms.ext.domain.Comment;
import com.ujcms.cms.ext.service.CommentService;
import com.ujcms.cms.ext.service.args.CommentArgs;
import com.ujcms.cms.ext.web.directive.CommentListDirective;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.Entities;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Servlets;
import com.ujcms.common.web.Uploads;
import com.ujcms.common.web.Views;
import com.ujcms.common.web.exception.Http400Exception;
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
import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;
import static com.ujcms.common.db.MyBatis.springPage;

/**
 * 评论 Controller
 *
 * @author PONY
 */
@Tag(name = "评论接口", description = "文章评论的列表、单条评论、发表与删除，以及会员自己的评论。对应模板标签 `CommentList`、`CommentPage`。")
@RestController
@RequestMapping({API + "/comment", FRONTEND_API + "/comment"})
public class CommentController {
    private final CaptchaGuard captchaGuard;
    private final ArticleService articleService;
    private final AttachmentService attachmentService;
    private final ConfigService configService;
    private final CommentService service;
    private final SiteResolver siteResolver;
    private final ArticleAccessGuard articleAccessGuard;
    private final BrowsePermission browsePermission;
    private final Props props;

    public CommentController(CaptchaGuard captchaGuard, ArticleService articleService,
                             AttachmentService attachmentService, ConfigService configService,
                             CommentService service, SiteResolver siteResolver,
                             ArticleAccessGuard articleAccessGuard, BrowsePermission browsePermission, Props props) {
        this.captchaGuard = captchaGuard;
        this.articleService = articleService;
        this.attachmentService = attachmentService;
        this.configService = configService;
        this.service = service;
        this.siteResolver = siteResolver;
        this.articleAccessGuard = articleAccessGuard;
        this.browsePermission = browsePermission;
        this.props = props;
    }

    private <T> T query(HttpServletRequest request, BiFunction<CommentArgs, Map<String, String>, T> handle) {
        Site site = siteResolver.resolve(request);
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        CommentArgs args = CommentArgs.of(QueryUtils.getPublicQueryMap(params));
        CommentListDirective.assemble(args, params, site.getId());
        // 前台接口只允许获取已审核数据
        args.status(Collections.singleton(Comment.STATUS_AUDITED));
        // 只列访问者读得到的文章下的评论：栏目没有浏览权限、文章未发布的，评论连同文章标题都不外露
        args.articleReadableBy(browsePermission.browseGroupId());
        return handle.apply(args, params);
    }

    /**
     * 评论列表。
     */
    @Operation(summary = "评论列表_CommentList", description = """
            取一组评论，用于文章页的评论区、首页的最新评论或推荐评论、会员主页的最近评论等。默认主题的会员主页（`/users/{id}`）
            在浏览器里用本接口取这位会员最近 5 条评论；文章页的评论区用“评论分页”接口。

            匿名可以调用。返回评论数组，没有符合条件的评论时为空数组 `[]`。

            - 只返回已审核的评论，并且只返回访问者读得到的文章下的评论：文章已发布或已归档，访问者有文章所在栏目的浏览权限。
            - 不写 `siteId` 时取当前站点的评论；`isAllSite=true` 且不写 `siteId` 时取所有站点的。
            - 默认按评论时间倒序（`created_desc,id_desc`），`orderBy` 可以改变顺序，`Q_` 条件可以按其它字段筛选，写法见
              [模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#五、排序-orderby)的“排序：orderBy”一节。
              不写 `limit` 时最多返回 1000 条。
            - 不写 `parentId` 时评论和回复一起返回。只取顶层评论时加条件 `Q_IsNull_parentId=`（值留空）；取某条评论的回复写 `parentId`。
              回复只有一层，见“发表评论”接口。
            - 每条评论带评论人 `user`（`id`、`username`、`nickname`）、所属文章 `article`（`id`、`title`、`url`）和图片地址 `images`，
              不含评论人的 IP。匿名评论的 `userId`、`user.id` 为 `"0"`，用户名为 `anonymous`，默认主题显示为“匿名网友”。
            - 评论内容 `text` 是访客写的纯文本，输出时要转义，不能当 HTML 插入页面。
            - 列表不检查站点是否开启了评论：关闭评论后，已有的评论照样返回。

            ## 标签使用示例

            `CommentList` 标签的参数与本接口相同，取到的评论列表交给循环变量。标签另有 `status` 参数，并且不按文章的发布状态和浏览权限过滤，
            见本节末尾。

            文章页常被生成为静态页或被 CDN 缓存，标签输出的评论在页面重新生成之前不会更新，默认主题因此在浏览器里调用“评论分页”接口加载评论。
            标签适合定期更新的首页、专题页等位置，或没有静态化的站点。

            ### 文章页：最新的 10 条评论

            文章页（`article.html`）里有当前文章 `article`。评论内容是纯文本，按转义输出，用样式保留换行：

            ```freemarker
            [@CommentList articleId=article.id limit='10'; list]
            [#if list?size == 0]
            <p>暂无评论</p>
            [#else]
            <ul>
              [#list list as bean]
              <li>
                <p>
                  [#if bean.userId == 0]匿名网友[#else]<a href="${def}/users/${bean.userId?c}">${bean.user.nickname?has_content?then(bean.user.nickname, bean.user.username)}</a>[/#if]
                  ${format(bean.created, 'yyyy-MM-dd HH:mm')}
                </p>
                <p style="white-space: pre-wrap">${bean.text}</p>
                [#list bean.images as url]<img src="${url}" alt="评论图片">[/#list]
              </li>
              [/#list]
            </ul>
            [/#if]
            [/@CommentList]
            ```

            ### 评论和它的回复

            先取顶层评论，再按每条评论的 ID 取它的回复，回复按时间正序：

            ```freemarker
            [@CommentList articleId=article.id Q_IsNull_parentId='' limit='20'; comments]
            [#list comments as bean]
            <div class="comment">
              <p>${bean.user.nickname?has_content?then(bean.user.nickname, bean.user.username)}：${bean.text}</p>
              [@CommentList parentId=bean.id orderBy='created,id'; replies]
              [#list replies as reply]
              <div class="reply">${reply.user.nickname?has_content?then(reply.user.nickname, reply.user.username)} 回复：${reply.text}</div>
              [/#list]
              [/@CommentList]
            </div>
            [/#list]
            [/@CommentList]
            ```

            ### 首页的推荐评论

            控制台里给评论打开“是否推荐”，用 `isRecommended` 挑出来，连同所属文章的标题：

            ```freemarker
            [@CommentList isRecommended='true' limit='5'; list]
              [#list list as bean]
              <p><a href="${bean.article.url}">${bean.article.title}</a>：${substring(bean.text, 60, '...')}</p>
              [/#list]
            [/@CommentList]
            ```

            ### 会员主页的最近评论

            会员主页（`mem_user.html`）里有被查看的会员 `targetUser`：

            ```freemarker
            [@CommentList userId=targetUser.id limit='5'; list]
            [#if list?size gt 0]
            <ul>
              [#list list as bean]
              <li><a href="${bean.article.url}">${bean.article.title}</a> ${format(bean.created, 'yyyy-MM-dd')}</li>
              [/#list]
            </ul>
            [/#if]
            [/@CommentList]
            ```

            ### 标签与接口的区别

            - `status`：评论状态，`0` 已审核、`1` 未审核、`2` 已屏蔽，可以写多个，如 `status='0,1'`。默认 `0`。接口只返回已审核的，不接受这个参数。
              前台模板一般不要改它。
            - 标签不按文章的发布状态和栏目浏览权限过滤：已下线的文章、需要登录才能看的栏目里的文章，它们的评论（连同文章标题）也会列出。
              按 `articleId` 取当前文章的评论不受影响；取全站评论放在公开的页面上时要注意这一点。
            - 其余参数（`siteId`、`isAllSite`、`articleId`、`userId`、`parentId`、`isRecommended`、`orderBy`、`offset`、`limit`、`Q_` 条件）与接口相同。

            ## 接口调用示例

            默认主题会员主页的“最近评论”在浏览器里取，用 `textContent` 写入，评论内容自然被转义：

            ```freemarker
            <ul id="recentComments"></ul>
            <script nonce="${csp_nonce!''}">
              fetch('${api}/comment?userId=${targetUser.id?c}&limit=5')
                .then(response => response.json())
                .then(list => {
                  list.forEach(bean => {
                    const li = document.createElement('li');
                    li.textContent = bean.article.title + '：' + bean.text;
                    document.getElementById('recentComments').append(li);
                  });
                })
                .catch(() => {});
            </script>
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "articleId", description = "文章ID。只取这篇文章的评论",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "userId", description = "评论用户ID。只取这位用户的评论。匿名评论的用户ID为 `0`",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "parentId", description = "上级评论ID。只取这条评论的回复。不写时评论和回复都取；只取顶层评论用条件 `Q_IsNull_parentId=`",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "isRecommended", description = "是否推荐（控制台里评论的“是否推荐”标记）。`true` 只取推荐的，`false` 只取不推荐的。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isAllSite", description = "是否取所有站点的评论。`true` 且不写 `siteId` 时取所有站点的。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `created_desc,id_desc`（评论时间倒序）。如：`created,id`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public List<Comment> list(HttpServletRequest request) {
        return query(request, (args, params) -> {
            int offset = Directives.getOffset(params);
            int limit = Directives.getLimit(params);
            return service.selectList(args, offset, limit);
        });
    }

    /**
     * 评论分页。
     */
    @Operation(summary = "评论分页_CommentPage", description = """
            分页取评论，规则与“评论列表”接口相同：只返回已审核的、访问者读得到的文章下的评论，默认按评论时间倒序，不含评论人的 IP。

            默认主题的文章页（`article.html`）在浏览器里用它加载评论：每次 10 条，标题旁显示总条数，点“加载更多”取下一页。
            文章页常被生成为静态页或被 CDN 缓存，在浏览器里加载可以保证评论是最新的。

            匿名可以调用。返回分页对象：`content` 是评论数组，`page.totalElements` 是总条数，`page.totalPages` 是总页数，都是字符串。
            `pageSize` 默认 `10`，最大 `1000`。

            ## 标签使用示例

            `CommentPage` 标签的参数与本接口相同，另有 `status`，循环变量是分页对象。标签与接口的区别同“评论列表”接口：
            `status` 默认 `0`，不按文章的发布状态和浏览权限过滤。不写 `page`、`pageSize` 时取页面的页码和每页条数。

            ### 文章页：评论条数和第一页

            文章正文也可以分页，评论这里写死 `page='1'`，以免跟着正文的页码翻页；要看更多评论，在浏览器里调用本接口：

            ```freemarker
            [@CommentPage articleId=article.id page='1' pageSize='10'; pagedList]
            <h2>评论（${pagedList.totalElements}）</h2>
            [#list pagedList.content as bean]
            <div>
              <p>[#if bean.userId == 0]匿名网友[#else]${bean.user.nickname?has_content?then(bean.user.nickname, bean.user.username)}[/#if]
                ${format(bean.created, 'yyyy-MM-dd HH:mm')}</p>
              <p style="white-space: pre-wrap">${bean.text}</p>
            </div>
            [/#list]
            [/@CommentPage]
            ```

            ### 全站评论列表页

            把下面的模板用作一个栏目的栏目模板（如 `channel_comments.html`），栏目页就是本站最新评论的列表，页码取栏目页地址里的页码：

            ```freemarker
            [@CommentPage pageSize='20'; pagedList]
            <ul>
              [#list pagedList.content as bean]
              <li>
                <a href="${bean.article.url}">${bean.article.title}</a>
                <p>${substring(bean.text, 200, '...')}</p>
                <span>${format(bean.created, 'yyyy-MM-dd')}</span>
              </li>
              [/#list]
            </ul>
            [#include '../snippets/page.html'/]
            [/@CommentPage]
            ```

            ## 接口调用示例

            文章页在浏览器里加载评论，点“加载更多”取下一页（默认主题 `article.html` 的做法，不用 Alpine.js 的写法）。
            用 `textContent` 写入，评论内容自然被转义：

            ```freemarker
            <h2>评论 <span id="commentTotal"></span></h2>
            <ul id="commentList"></ul>
            <button type="button" id="commentMore" hidden>加载更多</button>
            <script nonce="${csp_nonce!''}">
              (function () {
                let page = 0;
                async function load() {
                  const d = await fetch('${api}/comment/page?articleId=${article.id?c}&page=' + (page + 1) + '&pageSize=10')
                    .then(response => response.json());
                  page++;
                  document.getElementById('commentTotal').textContent = '(' + d.page.totalElements + ')';
                  d.content.forEach(bean => {
                    const li = document.createElement('li');
                    const name = bean.user.id === '0' ? '匿名网友' : (bean.user.nickname || bean.user.username);
                    li.textContent = name + '：' + bean.text;
                    document.getElementById('commentList').append(li);
                  });
                  document.getElementById('commentMore').hidden = page >= Number(d.page.totalPages);
                }
                document.getElementById('commentMore').addEventListener('click', () => load().catch(() => {}));
                load().catch(() => {});
              })();
            </script>
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "articleId", description = "文章ID。只取这篇文章的评论",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "userId", description = "评论用户ID。只取这位用户的评论。匿名评论的用户ID为 `0`",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "parentId", description = "上级评论ID。只取这条评论的回复。不写时评论和回复都取；只取顶层评论用条件 `Q_IsNull_parentId=`",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "isRecommended", description = "是否推荐（控制台里评论的“是否推荐”标记）。`true` 只取推荐的，`false` 只取不推荐的。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isAllSite", description = "是否取所有站点的评论。`true` 且不写 `siteId` 时取所有站点的。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `created_desc,id_desc`（评论时间倒序）。如：`created,id`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页条数。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/page")
    public Page<Comment> page(HttpServletRequest request) {
        return query(request, (args, params) -> {
            int page = Directives.getPage(params);
            int pageSize = Directives.getPageSize(params);
            return springPage(service.selectPage(args, page, pageSize));
        });
    }

    /**
     * 我的评论列表。
     */
    @Operation(summary = "我的评论列表。需登录。当前会员发表的全部评论，含待审核和已屏蔽的", description = """
            取当前登录会员自己发表的评论，含未审核、已屏蔽的，用于会员中心的“我的评论”、评论数统计等。
            默认主题的“我的评论”页（`/settings/comment`）用“我的评论分页”接口。没有对应的模板标签。

            需要登录：未登录返回 401。只能取自己的评论，不接受用户ID，也不接受 `orderBy` 和 `Q_` 条件。
            返回评论数组，没有评论时为空数组 `[]`。

            - 会员在各个站点发表的评论都在里面，不分站点。
            - 最新的在前（按评论ID倒序）。
            - `status` 筛选状态：`0` 已审核（前台显示，默认主题标为“已发布”）、`1` 未审核（“待审核”）、`2` 已屏蔽；不写时取全部状态。
            - 不写 `limit` 时最多返回 1000 条。
            - 每条评论带所属文章 `article`（`id`、`title`、`url`），不含 IP。

            ## 接口调用示例

            ### 主题模板里

            取自己还在等待审核的评论：

            ```freemarker
            <script nonce="${csp_nonce!''}">
              window.request('GET', '${api}/comment/my?status=1&limit=20')
                .then(list => {
                  list.forEach(bean => console.log(bean.article.title, bean.text));
                })
                .catch(e => window.displayAlert(e.message));
            </script>
            ```

            ### 小程序、App

            ```js
            const list = await fetch('https://www.example.com/api/comment/my?limit=20', {
              headers: { Authorization: 'Bearer ' + accessToken },
            }).then(response => response.json());
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "status", description = "评论状态。`0` 已审核，`1` 未审核，`2` 已屏蔽。不写时取全部状态",
            schema = @Schema(type = "integer", format = "int16"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/my")
    public List<Comment> myList(@RequestParam(required = false) Short status, HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        // userId 强制为当前用户，查询参数完全由服务端构造，绝不采信请求中的 Q_ / userId，防止越权读取他人评论
        CommentArgs args = CommentArgs.of().userId(user.getId());
        if (status != null) {
            args.status(Collections.singleton(status));
        }
        int offset = Directives.getOffset(params);
        int limit = Directives.getLimit(params);
        return service.selectList(args, offset, limit);
    }

    /**
     * 我的评论分页。
     */
    @Operation(summary = "我的评论分页。需登录。当前会员发表的全部评论，分页返回", description = """
            分页取当前登录会员自己的评论，规则与“我的评论列表”接口相同：含未审核、已屏蔽的，不分站点，最新的在前。
            默认主题会员中心的“我的评论”页（`/settings/comment`，`mem_settings_comment.html`）用它：每次 10 条，点“加载更多”取下一页，
            每条显示所属文章、状态和“删除”按钮；“概览”页用 `pageSize=1` 取 `page.totalElements` 作为评论数。

            需要登录：未登录返回 401。返回分页对象：`content` 是评论数组，`page.totalElements` 是总条数（字符串）。
            `pageSize` 默认 `10`，最大 `1000`。没有对应的模板标签。

            ## 接口调用示例

            ### 主题模板里

            会员中心里列出自己的评论和状态。删除用“删除我的评论”接口：

            ```freemarker
            <ul id="myComments"></ul>
            <script nonce="${csp_nonce!''}">
              const statusNames = { 0: '已发布', 1: '待审核', 2: '已屏蔽' };
              window.request('GET', '${api}/comment/my/page?page=1&pageSize=10')
                .then(d => {
                  d.content.forEach(bean => {
                    const li = document.createElement('li');
                    li.textContent = bean.article.title + '（' + statusNames[bean.status] + '）：' + bean.text;
                    document.getElementById('myComments').append(li);
                  });
                })
                .catch(e => window.displayAlert(e.message || '加载失败'));
            </script>
            ```

            只要评论数时：

            ```freemarker
            <span id="commentCount">—</span>
            <script nonce="${csp_nonce!''}">
              fetch('${api}/comment/my/page?pageSize=1', { credentials: 'include' })
                .then(response => response.json())
                .then(d => { document.getElementById('commentCount').textContent = d.page.totalElements; })
                .catch(() => {});
            </script>
            ```

            ### 小程序、App

            ```js
            const d = await fetch('https://www.example.com/api/comment/my/page?page=1&pageSize=10', {
              headers: { Authorization: 'Bearer ' + accessToken },
            }).then(response => response.json());
            console.log('共 ' + d.page.totalElements + ' 条评论');
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "status", description = "评论状态。`0` 已审核，`1` 未审核，`2` 已屏蔽。不写时取全部状态",
            schema = @Schema(type = "integer", format = "int16"))
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页条数。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/my/page")
    public Page<Comment> myPage(@RequestParam(required = false) Short status, HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        CommentArgs args = CommentArgs.of().userId(user.getId());
        if (status != null) {
            args.status(Collections.singleton(status));
        }
        int page = Directives.getPage(params);
        int pageSize = Directives.getPageSize(params);
        return springPage(service.selectPage(args, page, pageSize));
    }

    /**
     * 按 ID 获取评论。
     */
    @Operation(summary = "评论对象。按 ID 取一条已审核的评论", description = """
            按 ID 取一条评论，返回的字段与列表里的评论相同：评论人 `user`、所属文章 `article`、上级评论ID `parentId`、图片 `images` 等，
            不含 IP。可以用来显示被回复的那条评论、做单条评论的分享页。没有对应的模板标签。

            匿名可以调用：

            - 评论不存在、不是已审核的，或者所属的文章访问者读不到（未发布、没有栏目的浏览权限）时，一律返回 404。
            - 站点关闭了评论时返回 403。
            """)
    @ApiResponses(value = {@ApiResponse(description = "评论对象")})
    @JsonView(Views.List.class)
    @GetMapping("/{id:\\d+}")
    public Comment show(@Parameter(description = "评论ID") @PathVariable Long id) {
        Comment bean = service.select(id);
        if (bean == null || bean.getStatus() != Comment.STATUS_AUDITED) {
            throw new Http404Exception(Comment.NOT_FOUND + id);
        }
        // 文章读不到（未发布、栏目没有浏览权限）时，评论按不存在处理
        Article article = articleService.select(bean.getArticleId());
        if (article == null || !articleAccessGuard.isReadable(article, Contexts.findCurrentUser())) {
            throw new Http404Exception(Comment.NOT_FOUND + id);
        }
        if (!bean.getSite().getComment().isEnabled()) {
            throw new Http403Exception("Comment is not enabled.");
        }
        return bean;
    }

    /**
     * 发表评论。
     */
    @Operation(summary = "发表评论。在文章下发表评论，或回复一条评论", description = """
            在文章下发表一条评论；带 `parentId` 时是回复另一条评论。默认主题文章页（`article.html`）底部的评论框用它提交，
            见[评论与留言](https://docs.ujcms.com/interaction/comment.html#_1-2-访客怎么评论)的“访客怎么评论”一节。

            请求体：

            | 字段 | 说明 |
            |---|---|
            | `articleId` | 文章ID，必填 |
            | `text` | 评论内容，必填，纯文本，最多 2000 字 |
            | `parentId` | 被回复的评论ID，必须是同一篇文章的评论。回复只有一层：回复别人的回复时，归到那条顶层评论下 |
            | `images` | 图片地址数组，见下文“带图片的评论” |
            | `captcha`、`captchaToken` | 人机验证的答案和令牌，见下文 |
            | `website` | 蜜罐字段：表单里那个访客看不见的输入框的值，照原样提交（正常为空）。有值时判为验证码不正确 |

            ID 都写成字符串。其它字段（`status`、`userId`、`recommended` 等）被忽略。

            站点不要求登录时匿名可以调用。主题模板里经 `${api}`（即 `/frontend`）提交要带 CSRF 令牌，没带返回 403；
            小程序、App 用 `/api` 和访问令牌，不需要 CSRF 令牌。

            能否评论由文章和站点的评论设置（**配置 → 站点设置** 的 **评论设置**，模板里是 `site.comment`）决定，依次检查：

            1. 文章不存在返回 404。文章未发布返回 404；访客没有文章所在栏目的浏览权限时，游客返回 401，已登录的会员返回 403。
            2. 站点关闭了评论（`site.comment.enabled`）返回 403；文章不允许评论（`article.allowComment` 为 `false`）返回 403。
            3. 站点要求登录（`site.comment.loginRequired`，默认要求）而访客没有登录时返回 401。不要求登录时，
               匿名评论记在匿名用户（ID 为 `0`）名下。
            4. `text` 为空或超过 2000 字返回 400。`parentId` 不存在或不是这篇文章的评论返回 400。图片不符合要求返回 400 或 403，见下文。
            5. 人机验证没通过时返回 HTTP 200，响应体的 `status` 为 `-1`，`message` 是提示文字，见下文。前几项不通过的请求不检查人机验证，
               不消耗验证题目，也不计入“免验证提交次数”。

            成功返回 HTTP 200，响应体的 `status` 为 `0`，不带新评论的 ID 和状态：

            - 站点需要审核（`site.comment.auditRequired`，默认需要）时，新评论是“未审核”，审核通过后才出现在评论列表里。
              不需要审核时直接是“已审核”，立即显示，文章的评论次数加 1，被回复、被 @ 的会员和关注这篇文章的会员收到通知。
            - 内容命中敏感词的一律是“未审核”，即使站点不需要审核。接口照样返回成功，不提示命中了什么，
              见[评论与留言](https://docs.ujcms.com/interaction/comment.html#三、敏感词与验证码)的“敏感词与验证码”一节。
            - 提示“等待审核”还是刷新列表，按 `site.comment.auditRequired` 决定：模板里直接用它；前后端分离的网站从
              [当前站点](https://docs.ujcms.com/api-docs/get-site-current.html)接口返回的 `comment.auditRequired` 读取。

            **人机验证。** 评论是互动场景 `comment`：同一 IP 一小时内通过验证的评论未达到“免验证提交次数”（**配置 → 全局设置** 的
            **验证码**，默认 3）时，提交一道后台计算的工作量证明题即可，访客看不到验证码；达到后要求可见的验证（滑块、字符或第三方厂商）。
            可见的题在任何时候都有效。没通过时 `message` 为：

            - “图片验证码不正确”：答错、题目过期或已用过、蜜罐字段有值；
            - “请完成人机验证后再提交”：额度已用完，却提交了后台计算的结果。换一道可见的题再提交。

            每道题只能用一次，无论成败，下次提交前都要换一道题。主题里用系统的验证组件 `captcha.js`，这些情况它都会处理，
            见[前台验证码](https://docs.ujcms.com/theme/captcha.html#二、在表单里使用)的“在表单里使用”一节；计数规则见
            [验证码](https://docs.ujcms.com/ops/captcha.html#免验证提交次数怎样计数)的“免验证提交次数怎样计数”一节。

            **带图片的评论。** 站点打开了“是否开启图片”（`site.comment.imageEnabled`）时，登录会员可以带图片：先用
            [上传评论图片](https://docs.ujcms.com/api-docs/post-upload-image-upload.html)接口逐张上传（表单字段 `file`，以及文章所在站点的 `siteId`），
            把返回的 `url` 放进 `images`。

            - 站点没有开启图片返回 403；匿名评论带图片返回 403。
            - 张数超过 `site.comment.imageMaxCount`（最多 9）返回 400；图片不是这位会员自己上传的，或者类型不在允许的图片类型里，返回 400。

            ## 接口调用示例

            ### 主题模板里

            默认主题 `article.html` 的做法（不用 Alpine.js 的写法）。`captcha.js`、`theme.js` 已由默认主题的 `snippets/js.html` 加载；
            `window.request` 在 `status` 为 `-1` 时抛出错误，错误信息就是 `message`。

            ```freemarker
            [#if article.allowComment && site.comment.enabled]
            <form id="commentForm">
              <textarea name="text" maxlength="2000" required placeholder="发表评论"></textarea>
              <div id="commentCaptcha" data-captcha></div>
              <input type="text" name="website" tabindex="-1" autocomplete="off" aria-hidden="true"
                     style="position:absolute;left:-9999px;width:1px;height:1px;opacity:0">
              <button type="submit">发表评论</button>
            </form>
            <script nonce="${csp_nonce!''}">
              document.addEventListener('DOMContentLoaded', () => {
                const form = document.getElementById('commentForm');
                // 带 scope 时先问服务器要不要可见验证，不要就在后台计算；popup 表示需要时在点击提交后才弹出题目
                const cap = window.UjcmsCaptcha.mount('#commentCaptcha', { api: '${api}', scope: 'comment', popup: true });
                form.addEventListener('submit', async (event) => {
                  event.preventDefault();
                  try {
                    const answer = await cap.answer();
                    await window.fetchCsrf();
                    await window.request('POST', '${api}/comment', {
                      articleId: '${article.id?c}',
                      text: form.elements.text.value,
                      captcha: answer.captcha,
                      captchaToken: answer.captchaToken,
                      website: form.elements.website.value,
                    });
                    form.reset();
                    window.displaySuccess([#if site.comment.auditRequired]'评论成功，等待管理员审核！'[#else]'评论成功！'[/#if]);
                  } catch (e) {
                    window.displayAlert(e.message || '操作失败！');
                  } finally {
                    cap.refresh();
                  }
                });
              });
            </script>
            [/#if]
            ```

            站点要求登录时，默认主题对未登录的访客不显示表单，只显示“请登录后发表评论”。文章页可能是静态页，登录状态要在浏览器里判断
            （默认主题用 `window.currentMember()`），不能只靠模板变量 `user`。

            ### 回复与带图片的请求体

            ```json
            {
              "articleId": "1876543210987654321",
              "parentId": "1876543210987650001",
              "text": "同意楼上的看法，现场确实很热闹。",
              "images": ["/uploads/1/image/2026/11/a3f9c1e2.jpg"],
              "captcha": "38102",
              "captchaToken": "eyJhbGciOiJIUzI1NiJ9.eyJ0eXBlIjoicG93In0.x1",
              "website": ""
            }
            ```

            ### 小程序、App

            用 `/api/comment` 和访问令牌，不需要 CSRF 令牌。人机验证要自己做：先问这次要不要可见验证，不要就出一道工作量证明题在后台算，
            要就出一道字符题让用户输入。也可以每次都出字符题，可见的题在任何时候都有效。

            ```js
            const base = 'https://www.example.com/api';

            // 工作量证明：找一个 nonce，使 SHA-256(salt + ':' + nonce) 的前 difficulty 位为 0
            async function solvePow(salt, difficulty) {
              const encoder = new TextEncoder();
              for (let nonce = 0; ; nonce++) {
                const hash = new Uint8Array(await crypto.subtle.digest('SHA-256', encoder.encode(salt + ':' + nonce)));
                let bits = 0;
                for (const byte of hash) {
                  if (byte === 0) { bits += 8; continue; }
                  bits += Math.clz32(byte) - 24;
                  break;
                }
                if (bits >= difficulty) return String(nonce);
              }
            }

            async function getCaptchaAnswer() {
              const visible = await fetch(base + '/captcha/is-display?scope=comment').then(r => r.json());
              if (!visible) {
                const pow = await fetch(base + '/captcha?type=pow').then(r => r.json());
                return { captcha: await solvePow(pow.salt, pow.difficulty), captchaToken: pow.token };
              }
              const question = await fetch(base + '/captcha?type=char').then(r => r.json());
              const captcha = await askUserToType(question); // 显示题目图片，让用户输入图中的字符
              return { captcha, captchaToken: question.token };
            }

            const answer = await getCaptchaAnswer();
            const data = await fetch(base + '/comment', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + accessToken },
              body: JSON.stringify({
                articleId: '1876543210987654321',
                text: '写得很好，期待后续报道。',
                captcha: answer.captcha,
                captchaToken: answer.captchaToken,
              }),
            }).then(response => response.json());
            if (data.status !== 0) {
              showToast(data.message); // 人机验证没通过：换一道题重新提交
            }
            ```

            题目的字段见[获取验证码题目](https://docs.ujcms.com/api-docs/get-captcha.html)接口。工作量证明题的难度默认为 18，
            约要算 26 万次哈希，在较慢的设备上可能要几秒，计算时给用户一个提示。
            """)
    @PostMapping
    public ResponseEntity<Responses.Body> create(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "评论。只读取 `articleId`、`text`、`parentId`、"
                    + "`images` 和人机验证的 `captcha`、`captchaToken`、`website`，其它字段被忽略")
            @RequestBody @Valid CommentParams params,
            HttpServletRequest request) {
        Article article = articleService.select(params.getArticleId());
        if (article == null) {
            throw new Http404Exception(Article.NOT_FOUND + params.getArticleId());
        }
        // 与阅读文章同一道判定：未发布 404；栏目没有浏览权限时未登录 401、已登录 403
        articleAccessGuard.check(article, Contexts.findCurrentUser(), false);
        Site.Comment settings = article.getSite().getComment();
        if (!settings.isEnabled()) {
            throw new Http403Exception("Comment is not enabled.");
        }
        if (!Boolean.TRUE.equals(article.getAllowComment())) {
            throw new Http403Exception("Comment is not allowed.");
        }
        User user = Contexts.findCurrentUser();
        Long userId;
        if (user == null) {
            if (settings.isLoginRequired()) {
                throw new Http401Exception("Comment login required.");
            }
            userId = User.ANONYMOUS_ID;
        } else {
            userId = user.getId();
        }
        if (StringUtils.isBlank(params.getText())) {
            throw new Http400Exception("Comment text is required.");
        }
        // 长度上限与默认主题的评论框相同：接口不比页面宽松，绕过页面提交的请求同样挡住
        if (params.getText().length() > TEXT_MAX_LENGTH) {
            throw new Http400Exception("Comment text cannot exceed " + TEXT_MAX_LENGTH + " characters.");
        }
        Comment comment = new Comment();
        // 图片列表不参与拷贝，只能通过下方校验后显式设置
        Entities.copy(params, comment, "siteId", "userId", "created", "ip", "recommended", "status",
                "images", "imagesJson");
        comment.setSiteId(article.getSiteId());
        Long parentId = comment.getParentId();
        if (parentId != null) {
            Comment parent = service.select(parentId);
            if (parent == null || !parent.getArticleId().equals(article.getId())) {
                throw new Http400Exception("Parent comment invalid. ID: " + parentId);
            }
            // 只支持一级回复，回复的回复归入顶级评论
            if (parent.getParentId() != null) {
                comment.setParentId(parent.getParentId());
            }
        }
        if (!params.getImages().isEmpty()) {
            comment.setImages(validateImages(params.getImages(), settings, user));
        }
        // 人机验证放在请求体的各项检查之后：写错了的请求不消耗验证题目和每小时的验证次数
        String captchaError = captchaGuard.verify(request, CaptchaGuard.SCOPE_COMMENT, params.captchaToken,
                params.captcha, params.website);
        if (captchaError != null) {
            return Responses.failure(request, captchaError);
        }
        comment.setStatus(settings.isAuditRequired() ? Comment.STATUS_UNREVIEWED : Comment.STATUS_AUDITED);
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        service.insert(comment, userId, ip);
        return Responses.ok();
    }

    /**
     * 删除我的评论。
     */
    @Operation(summary = "删除我的评论。需登录。删除自己的一条评论和它下面的回复", description = """
            会员删除自己发表的一条评论，用于会员中心的“我的评论”。默认主题“我的评论”页（`/settings/comment`）每条评论旁的“删除”用它，
            点击后先确认“确定删除该评论？该评论下的回复也会一并删除，且不可恢复。”。

            需要登录：未登录返回 401。只能删除自己的评论：评论不存在或者不是自己的，一律返回 404，不透露评论是否存在。
            已审核、未审核、已屏蔽的都可以删。主题模板里经 `${api}` 调用要带 CSRF 令牌，没带返回 403。

            成功返回 HTTP 200，响应体的 `status` 为 `0`。删除不能恢复：

            - 这条评论下的回复（包括别人的回复）一并删除；
            - 文章的评论次数（`article.comments`）减去其中已审核的条数；
            - 评论里的图片不再记为被引用，可以在资源库里清理。

            ## 接口调用示例

            ### 主题模板里

            `id` 是评论ID，取自“我的评论分页”接口返回的 `bean.id`（字符串）：

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function removeComment(id) {
                if (!confirm('确定删除该评论？该评论下的回复也会一并删除，且不可恢复。')) return;
                try {
                  await window.fetchCsrf();
                  await window.request('DELETE', '${api}/comment/' + id);
                  window.displaySuccess('已删除！');
                } catch (e) {
                  window.displayAlert(e.message || '删除失败');
                }
              }
            </script>
            ```

            ### 小程序、App

            ```js
            const response = await fetch('https://www.example.com/api/comment/1876543210987654321', {
              method: 'DELETE',
              headers: { Authorization: 'Bearer ' + accessToken },
            });
            if (response.status === 404) {
              showToast('评论不存在或已删除');
            }
            ```
            """)
    @DeleteMapping("/{id:\\d+}")
    public ResponseEntity<Responses.Body> remove(@Parameter(description = "评论ID") @PathVariable Long id) {
        User user = Contexts.getCurrentUser();
        Comment bean = service.select(id);
        // 不存在或非本人评论一律返回 404，避免泄露评论是否存在
        if (bean == null || !bean.getUserId().equals(user.getId())) {
            throw new Http404Exception(Comment.NOT_FOUND + id);
        }
        // 复用唯一维护计数的删除路径：级联删除回复、addArticleComments(-count)、清理附件引用
        service.delete(id);
        return Responses.ok();
    }

    /**
     * 校验评论图片。图片URL必须是当前用户自己上传的图片附件，数量不得超过站点设置及硬上限
     */
    private List<String> validateImages(List<String> images, Site.Comment settings, @Nullable User user) {
        if (!settings.isImageEnabled()) {
            throw new Http403Exception("Comment image is not enabled.");
        }
        // 匿名评论不允许携带图片，图片归属校验必须有归属人
        if (user == null) {
            throw new Http403Exception("Comment image login required.");
        }
        List<String> list = images.stream().map(String::trim).filter(StringUtils::isNotEmpty).distinct().toList();
        int maxCount = Math.min(settings.getImageMaxCount(), IMAGES_LIMIT);
        if (list.size() > maxCount) {
            throw new Http400Exception("Comment images cannot exceed " + maxCount);
        }
        String imageTypes = configService.getUnique().getUpload().getImageTypes();
        for (String url : list) {
            Attachment attachment = attachmentService.findByUrl(url);
            if (attachment == null || !attachment.getUserId().equals(user.getId())) {
                throw new Http400Exception("Comment image invalid: " + url);
            }
            if (!Uploads.isValidType(imageTypes, FilenameUtils.getExtension(attachment.getPath()))) {
                throw new Http400Exception("Comment image type not allowed: " + url);
            }
        }
        return list;
    }

    /**
     * 单条评论图片数量硬上限，站点设置不得突破
     */
    private static final int IMAGES_LIMIT = 9;

    /**
     * 评论内容的长度上限（字符数），与默认主题文章页评论框的输入框相同
     */
    static final int TEXT_MAX_LENGTH = 2000;

    @Schema(name = "CommentController.CommentParams", description = "评论参数")
    public static class CommentParams extends Comment {
        private static final long serialVersionUID = 1L;
        @Schema(description = "人机验证的答案：可见题是访客的答案，工作量证明题是算出的 nonce")
        public String captcha;
        @Schema(description = "人机验证的令牌：出题接口返回的 `token`")
        public String captchaToken;
        @Schema(description = "蜜罐字段：表单里访客看不见的输入框的值，照原样提交，正常为空。有值时判为验证码不正确")
        public String website;
    }
}
