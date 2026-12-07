package com.ujcms.cms.ext.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.component.CaptchaGuard;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.cms.core.web.support.ValidUtils;
import com.ujcms.cms.ext.domain.MessageBoard;
import com.ujcms.cms.ext.domain.MessageBoardType;
import com.ujcms.cms.ext.service.MessageBoardService;
import com.ujcms.cms.ext.service.MessageBoardTypeService;
import com.ujcms.cms.ext.service.args.MessageBoardArgs;
import com.ujcms.cms.ext.web.directive.MessageBoardListDirective;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.Entities;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Servlets;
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
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;
import static com.ujcms.common.db.MyBatis.springPage;

/**
 * 留言 Controller
 *
 * @author PONY
 */
@Tag(name = "留言接口", description = "留言板的留言列表、单条留言和提交留言。对应模板标签 `MessageBoardList`、`MessageBoardPage`；留言类型见“留言类型接口”。")
@RestController
@RequestMapping({API + "/message-board", FRONTEND_API + "/message-board"})
public class MessageBoardController {
    private final CaptchaGuard captchaGuard;
    private final MessageBoardService service;
    private final MessageBoardTypeService typeService;
    private final SiteResolver siteResolver;
    private final Props props;

    public MessageBoardController(CaptchaGuard captchaGuard, MessageBoardService service,
                                  MessageBoardTypeService typeService, SiteResolver siteResolver, Props props) {
        this.captchaGuard = captchaGuard;
        this.service = service;
        this.typeService = typeService;
        this.siteResolver = siteResolver;
        this.props = props;
    }

    private <T> T query(HttpServletRequest request, BiFunction<MessageBoardArgs, Map<String, String>, T> handle) {
        Site site = siteResolver.resolve(request);
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        MessageBoardArgs args = MessageBoardArgs.of(QueryUtils.getPublicQueryMap(params));
        MessageBoardListDirective.assemble(args, params, site.getId());
        // 前台接口只允许获取已审核且公开的数据
        args.status(Collections.singleton(MessageBoard.STATUS_AUDITED));
        args.isOpen(true);
        return handle.apply(args, params);
    }

    /**
     * 留言列表。
     */
    @Operation(summary = "留言列表_MessageBoardList", description = """
            取一组留言，用于首页的最新留言、已回复的留言等。默认主题的留言板 `/message-board`（`sys_message_board.html`）用
            `MessageBoardPage` 标签分页。

            匿名可以调用。返回留言数组，没有符合条件的留言时为空数组 `[]`。

            - 只返回已审核并且公开（`open` 为 `true`）的留言。访客自己不公开的留言接口也不返回，模板里用标签可以列给他本人，见下文。
            - 不写 `siteId` 时取当前站点的留言；`isAllSite=true` 且不写 `siteId` 时取所有站点的。
            - 默认按留言时间倒序（`created_desc,id_desc`），`orderBy` 可以改变顺序，`Q_` 条件可以按其它字段筛选，写法见
              [模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#五、排序-orderby)的“排序：orderBy”一节。
              不写 `limit` 时最多返回 1000 条。
            - 每条留言带留言类型 `type`（`id`、`name`）、留言人 `user` 和回复人 `replyUser`（`id`、`username`、`nickname`），
              以及回复内容 `replyText`、回复日期 `replyDate`、是否已回复 `replied`。
            - 不返回联系人、电话、邮箱、地址和 IP。匿名提交的留言 `userId` 为 `"0"`，留言时填的称呼在 `nickname` 里。
            - 留言内容 `text` 是访客写的纯文本，输出时要转义；回复内容 `replyText` 是保存时已清理过的 HTML，可以按原样输出。
            - 列表不检查站点是否开启了留言。

            ## 标签使用示例

            `MessageBoardList` 标签的参数与本接口相同，取到的留言列表交给循环变量。标签另有 `status` 参数，并且会把当前会员自己不公开的留言
            列给他本人，见本节末尾。

            ### 首页：最新回复的留言

            留言的详情页是 `/message-board/{留言ID}`：

            ```freemarker
            [@MessageBoardList isReplied='true' limit='5'; list]
            <ul>
              [#list list as bean]
              <li>
                <a href="${dy}/message-board/${bean.id?c}">${bean.title}</a>
                <span>${format(bean.created, 'yyyy-MM-dd')}</span>
              </li>
              [/#list]
            </ul>
            [/@MessageBoardList]
            ```

            ### 留言和官方回复

            留言内容用 `bbcode()` 转成 HTML（转义特殊字符、保留换行），回复内容已是 HTML，两者都放在 `[#noescape]` 里输出。
            匿名留言显示留言时填的称呼，会员显示昵称，没有昵称显示用户名：

            ```freemarker
            [@MessageBoardList isReplied='true' limit='10'; list]
            [#list list as bean]
            <article>
              <h3><span>${bean.type.name}</span> ${bean.title}</h3>
              <p>
                [#if bean.userId == 0]${bean.nickname?has_content?then(bean.nickname, '匿名网友')}[#else]${bean.user.nickname?has_content?then(bean.user.nickname, bean.user.username)}[/#if]
                ${format(bean.created, 'yyyy-MM-dd')}
              </p>
              <div>[#noescape]${bbcode(bean.text!'')}[/#noescape]</div>
              [#if bean.replyText?has_content]
              <div class="reply">
                <p>官方回复 ${format(bean.replyDate, 'yyyy-MM-dd')}</p>
                [#noescape]${bean.replyText}[/#noescape]
              </div>
              [/#if]
            </article>
            [/#list]
            [/@MessageBoardList]
            ```

            ### 我的留言，含不公开、待审核的

            `userId` 写当前登录会员自己的ID时，标签把他不公开的留言也列出来；`status='0,1'` 再加上还没审核的：

            ```freemarker
            [#if user??]
            [@MessageBoardList userId=user.id status='0,1' limit='20'; list]
            [#list list as bean]
            <p>
              <a href="${dy}/message-board/${bean.id?c}">${bean.title}</a>
              [#if bean.status == 1]<span>待审核</span>[/#if]
              [#if !bean.open]<span>不公开</span>[/#if]
              [#if bean.replied]<span>已回复</span>[#else]<span>未回复</span>[/#if]
            </p>
            [/#list]
            [/@MessageBoardList]
            [/#if]
            ```

            ### 推荐的留言

            控制台里给留言打开“是否推荐”，用 `isRecommended` 挑出来：

            ```freemarker
            [@MessageBoardList isRecommended='true' limit='5'; list]
              [#list list as bean]
              <a href="${dy}/message-board/${bean.id?c}">${bean.title}</a>
              [/#list]
            [/@MessageBoardList]
            ```

            ### 标签与接口的区别

            - `status`：留言状态，`0` 已审核、`1` 未审核、`2` 已屏蔽，可以写多个，如 `status='0,1'`。默认 `0`。接口只返回已审核的，不接受这个参数。
              不要在公开的列表上取未审核、已屏蔽的留言。
            - 不公开的留言：`userId` 是当前登录会员自己的ID时，标签把他不公开的留言也列出来（默认主题留言板的“我的留言”）；
              其余情况只取公开的。`userId` 来自地址参数时，访客改成别人的ID也只能看到公开的。接口一律只返回公开的。
            - 其余参数（`siteId`、`isAllSite`、`typeId`、`userId`、`isReplied`、`isRecommended`、`orderBy`、`offset`、`limit`、`Q_` 条件）与接口相同。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "typeId", description = "留言类型ID。只取这个类型的留言",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "userId", description = "留言用户ID。只取这位用户的留言（公开的）。匿名留言的用户ID为 `0`",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "isReplied", description = "是否已回复。`true` 只取已回复的，`false` 只取未回复的。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isRecommended", description = "是否推荐（控制台里留言的“是否推荐”标记）。`true` 只取推荐的，`false` 只取不推荐的。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isAllSite", description = "是否取所有站点的留言。`true` 且不写 `siteId` 时取所有站点的。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `created_desc,id_desc`（留言时间倒序）。如：`replyDate_desc`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public List<MessageBoard> list(HttpServletRequest request) {
        return query(request, (args, params) -> {
            int offset = Directives.getOffset(params);
            int limit = Directives.getLimit(params);
            return service.selectList(args, offset, limit);
        });
    }

    /**
     * 留言分页。
     */
    @Operation(summary = "留言分页_MessageBoardPage", description = """
            分页取留言，规则与“留言列表”接口相同：只返回已审核并且公开的留言，默认按留言时间倒序，不返回联系方式和 IP。
            前后端分离的留言板用它做列表和翻页。默认主题的留言板 `/message-board`（`sys_message_board.html`）用 `MessageBoardPage` 标签，
            可按“已回复 / 未回复”、类别和“我的留言”筛选。

            匿名可以调用。返回分页对象：`content` 是留言数组，`page.totalElements` 是总条数（字符串）。`pageSize` 默认 `10`，最大 `1000`。

            ## 标签使用示例

            `MessageBoardPage` 标签的参数与本接口相同，另有 `status`，循环变量是分页对象；不写 `page`、`pageSize` 时取页面的页码和每页条数。
            标签与接口的区别同“留言列表”接口：`status` 默认 `0`，`userId` 是当前会员自己时也列出他不公开的留言。

            ### 留言板：筛选和翻页

            默认主题 `sys_message_board.html` 的写法（简化）。筛选条件来自地址参数，空字符串等于不写：

            ```freemarker
            [#assign mbUrl = dy + '/message-board'/]
            [#assign isReplied = Params.isReplied!''/]
            [#assign typeIdParam = Params.typeId!''/]
            [#assign userIdParam = Params.userId!''/]
            <p>
              <a href="${addParam(mbUrl, mbUrl, 'isReplied')}">全部留言</a>
              <a href="${addParam(mbUrl, mbUrl, 'isReplied', 'true')}">已回复</a>
              <a href="${addParam(mbUrl, mbUrl, 'isReplied', 'false')}">未回复</a>
              [#if user??]<a href="${addParam(mbUrl, mbUrl, 'userId', user.id?c)}">我的留言</a>[/#if]
            </p>
            [@MessageBoardPage typeId=typeIdParam userId=userIdParam isReplied=isReplied; pagedList]
            [#if pagedList.totalElements == 0]
            <p>暂无留言</p>
            [#else]
            <ul>
              [#list pagedList.content as bean]
              <li>
                <span>${bean.type.name}</span>
                <a href="${mbUrl}/${bean.id?c}">[#if bean.title?has_content]${bean.title}[#else]${substring(bean.text, 100, '...')}[/#if]</a>
                [#if !bean.open]<span>不公开</span>[/#if]
                [#if bean.replied]<span>已回复</span>[#else]<span>未回复</span>[/#if]
                <p>${substring(bean.text, 400, '...')}</p>
                <span>[#if bean.userId == 0]${bean.nickname?has_content?then(bean.nickname, '匿名网友')}[#else]${bean.user.nickname?has_content?then(bean.user.nickname, bean.user.username)}[/#if]</span>
                <span>${format(bean.created, 'yyyy-MM-dd')}</span>
              </li>
              [/#list]
            </ul>
            [#include '../snippets/page.html'/]
            [/#if]
            [/@MessageBoardPage]
            ```

            ### 某个类别的留言，每页 20 条

            ```freemarker
            [@MessageBoardTypeList; typeList]
            [#if typeList?size gt 0]
            [@MessageBoardPage typeId=typeList[0].id pageSize='20'; pagedList]
              <h2>${typeList[0].name}</h2>
              [#list pagedList.content as bean]
              <p><a href="${dy}/message-board/${bean.id?c}">${bean.title}</a></p>
              [/#list]
              [#include '../snippets/page.html'/]
            [/@MessageBoardPage]
            [/#if]
            [/@MessageBoardTypeList]
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "typeId", description = "留言类型ID。只取这个类型的留言",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "userId", description = "留言用户ID。只取这位用户的留言（公开的）。匿名留言的用户ID为 `0`",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "isReplied", description = "是否已回复。`true` 只取已回复的，`false` 只取未回复的。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isRecommended", description = "是否推荐（控制台里留言的“是否推荐”标记）。`true` 只取推荐的，`false` 只取不推荐的。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isAllSite", description = "是否取所有站点的留言。`true` 且不写 `siteId` 时取所有站点的。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `created_desc,id_desc`（留言时间倒序）。如：`replyDate_desc`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页条数。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/page")
    public Page<MessageBoard> page(HttpServletRequest request) {
        return query(request, (args, params) -> {
            int page = Directives.getPage(params);
            int pageSize = Directives.getPageSize(params);
            return springPage(service.selectPage(args, page, pageSize));
        });
    }

    /**
     * 按 ID 获取留言。
     */
    @Operation(summary = "留言对象。按 ID 取一条已审核且公开的留言", description = """
            按 ID 取一条留言，返回的字段与列表里的留言相同：留言类型、标题、内容、留言人、回复内容、回复人、回复日期，
            不含联系人、电话、邮箱、地址和 IP。前后端分离的留言详情页用它；默认主题的详情页 `/message-board/{id}`
            （`sys_message_board_item.html`）在模板里直接用页面变量 `messageBoard`。没有对应的模板标签。

            匿名可以调用：

            - 留言不存在、还没审核或者不公开时返回 404。不公开的留言留言人自己也取不到；默认主题的详情页允许留言人本人打开。
            - 站点关闭了留言时返回 403。

            ## 注意事项

            - 留言内容 `text` 是纯文本，前端显示时要先转义 `<`、`>`、`&`，再把换行换成换行标签，不能直接当 HTML 插入页面；
              模板里用 `bbcode()` 做这件事，见“留言列表”接口的示例。
            - 回复内容 `replyText` 是工作人员在编辑器里写的 HTML，保存时已清理掉脚本等不安全的内容，可以按 HTML 显示。
            - 匿名提交的留言 `userId` 为 `"0"`，前台显示留言时填的称呼 `nickname`，没填时显示“匿名网友”；会员显示 `user.nickname`，没有昵称时显示 `user.username`。
              回复人 `replyUser` 是答复这条留言的工作人员。
            """)
    @ApiResponses(value = {@ApiResponse(description = "留言对象")})
    @JsonView(Views.List.class)
    @GetMapping("/{id:\\d+}")
    public MessageBoard show(@Parameter(description = "留言ID") @PathVariable Long id) {
        MessageBoard bean = service.select(id);
        // 前台接口只允许获取已审核且公开的数据
        if (bean == null || !bean.isDisplayable()) {
            throw new Http404Exception(MessageBoard.NOT_FOUND + id);
        }
        if (!bean.getSite().getMessageBoard().isEnabled()) {
            throw new Http403Exception("MessageBoard is not enabled.");
        }
        return bean;
    }

    /**
     * 提交留言。
     */
    @Operation(summary = "提交留言。访客在留言板提交一条留言", description = """
            访客在留言板提交一条留言，工作人员在控制台审核、答复后公开。默认主题的“我要留言”页（`/message-board/create`，
            `sys_message_board_form.html`）用它提交，成功后提示“留言成功，等待管理员审核”并回到留言列表。

            请求体：

            | 字段 | 说明 |
            |---|---|
            | `typeId` | 留言类型ID，必填，必须是本站的留言类型，用“留言类型列表”接口或 `MessageBoardTypeList` 标签取 |
            | `title` | 留言标题，必填，最多 150 字 |
            | `text` | 留言内容，必填，纯文本，最多 2000 字 |
            | `nickname` | 称呼，最多 30 字。匿名留言在前台显示它 |
            | `contact` | 联系人，最多 30 字 |
            | `phone`、`email` | 电话、邮箱，各最多 50 字 |
            | `address` | 联系地址，最多 150 字 |
            | `open` | 是否公开，默认 `true`。为 `false` 时这条留言不出现在前台的列表里，只有留言人自己登录后能看到 |
            | `siteId` | 站点ID。不写时按访问的域名确定；子目录站点要写 |
            | `captcha`、`captchaToken`、`website` | 人机验证的答案、令牌和蜜罐字段，同“发表评论”接口，场景为 `messageBoard` |

            联系人、电话、邮箱、地址只给工作人员看，公开接口和默认主题的页面都不显示。其它字段（`status`、`replyText`、`recommended` 等）被忽略。
            默认主题的表单与接口的要求相同：类别、标题、内容必填，内容最多 2000 字。

            站点不要求登录时匿名可以调用。主题模板里经 `${api}`（即 `/frontend`）提交要带 CSRF 令牌，没带返回 403；
            小程序、App 用 `/api` 和访问令牌，不需要 CSRF 令牌。依次检查：

            1. 标题或内容为空、字段超过长度返回 400。写了不存在的 `siteId` 返回 404。
            2. 站点关闭了留言（**配置 → 站点设置** 的 **留言设置**，模板里是 `site.messageBoard.enabled`）返回 403。
            3. 站点要求登录（`site.messageBoard.loginRequired`，默认要求）而访客没有登录时返回 401。不要求登录时，匿名留言记在匿名用户（ID 为 `0`）名下。
            4. `typeId` 不存在返回 404，是其它站点的类型返回 400。
            5. 人机验证没通过时返回 HTTP 200，响应体的 `status` 为 `-1`，`message` 为“图片验证码不正确”或“请完成人机验证后再提交”。
               同一 IP 一小时内通过验证的留言未达到“免验证提交次数”（默认 3）时，提交后台计算的结果即可；做法见
               [发表评论](https://docs.ujcms.com/api-docs/post-comment.html)接口和[前台验证码](https://docs.ujcms.com/theme/captcha.html#二、在表单里使用)的“在表单里使用”一节。
               前几项不通过的请求不检查人机验证，不消耗验证题目。

            成功返回 HTTP 200，响应体的 `status` 为 `0`。新留言一律是“未审核”（留言没有“是否需要审核”的开关），工作人员审核通过后才出现在前台；
            标题、内容命中敏感词不改变处理，也不提示。留言的答复和状态变化都不通知留言人。
            见[评论与留言](https://docs.ujcms.com/interaction/comment.html#_2-2-访客怎么留言)的“访客怎么留言”一节。

            ## 接口调用示例

            ### 主题模板里

            默认主题 `sys_message_board_form.html` 的做法（不用 Alpine.js 的写法）。`captcha.js`、`theme.js` 已由默认主题的
            `snippets/js.html` 加载；`window.request` 在 `status` 为 `-1` 时抛出错误，错误信息就是 `message`。

            ```freemarker
            [@MessageBoardTypeList; typeList]
            <form id="messageForm">
              [#list typeList as type]
              <label><input type="radio" name="typeId" value="${type.id?c}"[#if type?is_first] checked[/#if] required> ${type.name}</label>
              [/#list]
              <input type="text" name="title" maxlength="150" required placeholder="留言标题">
              <textarea name="text" maxlength="2000" required placeholder="留言内容"></textarea>
              <input type="text" name="contact" maxlength="30" placeholder="联系人">
              <input type="tel" name="phone" maxlength="50" placeholder="联系电话">
              <div id="messageCaptcha" data-captcha></div>
              <input type="text" name="website" tabindex="-1" autocomplete="off" aria-hidden="true"
                     style="position:absolute;left:-9999px;width:1px;height:1px;opacity:0">
              <button type="submit">确认提交</button>
            </form>
            [/@MessageBoardTypeList]
            <script nonce="${csp_nonce!''}">
              document.addEventListener('DOMContentLoaded', () => {
                const form = document.getElementById('messageForm');
                const cap = window.UjcmsCaptcha.mount('#messageCaptcha', { api: '${api}', scope: 'messageBoard', popup: true });
                form.addEventListener('submit', async (event) => {
                  event.preventDefault();
                  try {
                    const answer = await cap.answer();
                    await window.fetchCsrf();
                    await window.request('POST', '${api}/message-board', {
                      siteId: '${site.id?c}',
                      typeId: form.elements.typeId.value,
                      title: form.elements.title.value,
                      text: form.elements.text.value,
                      contact: form.elements.contact.value || null,
                      phone: form.elements.phone.value || null,
                      captcha: answer.captcha,
                      captchaToken: answer.captchaToken,
                      website: form.elements.website.value,
                    });
                    window.displaySuccess('留言成功，等待管理员审核');
                    window.location.href = '${dy}/message-board';
                  } catch (e) {
                    window.displayAlert(e.message || '提交失败');
                    cap.refresh();
                  }
                });
              });
            </script>
            ```

            站点要求登录时，未登录的访客打开默认主题的“我要留言”页会转到登录页。

            ### 小程序、App

            用 `/api/message-board` 和访问令牌，不需要 CSRF 令牌。人机验证的取法见“发表评论”接口：

            ```js
            const data = await fetch('https://www.example.com/api/message-board', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + accessToken },
              body: JSON.stringify({
                siteId: '1',
                typeId: '1876543210987650101',
                title: '周末能否延长开放时间',
                text: '希望周末的开放时间能延长到晚上八点。',
                contact: '林女士',
                phone: '13800000000',
                open: true,
                captcha: answer.captcha,
                captchaToken: answer.captchaToken,
              }),
            }).then(response => response.json());
            if (data.status === 0) {
              showToast('留言成功，等待管理员审核');
            } else {
              showToast(data.message);
            }
            ```
            """)
    @PostMapping
    public ResponseEntity<Responses.Body> create(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "留言。只读取 `typeId`、`title`、`text`、"
                    + "`nickname`、`contact`、`phone`、`email`、`address`、`open`、`siteId` 和人机验证的 `captcha`、"
                    + "`captchaToken`、`website`，其它字段被忽略")
            @RequestBody @Valid MessageBoardParams params,
            HttpServletRequest request) {
        // 标题、内容必填，内容的长度上限与默认主题的表单相同：接口不比页面宽松，绕过页面提交的请求同样挡住
        if (StringUtils.isBlank(params.getTitle()) || StringUtils.isBlank(params.getText())) {
            throw new Http400Exception("MessageBoard title and text are required.");
        }
        if (params.getText().length() > TEXT_MAX_LENGTH) {
            throw new Http400Exception("MessageBoard text cannot exceed " + TEXT_MAX_LENGTH + " characters.");
        }
        Site site = siteResolver.resolve(request, params.getSiteId());
        if (!site.getMessageBoard().isEnabled()) {
            throw new Http403Exception("MessageBoard is not enabled.");
        }
        User user = Contexts.findCurrentUser();
        Long userId;
        if (user == null) {
            if (site.getMessageBoard().isLoginRequired()) {
                throw new Http401Exception("MessageBoard login required.");
            }
            userId = User.ANONYMOUS_ID;
        } else {
            userId = user.getId();
        }
        // 留言类型须属于提交站点：跨站点 typeId 会让本站留言行引用他站类型，使类型所属站点删除时外键受阻
        MessageBoardType type = Optional.ofNullable(typeService.select(params.getTypeId()))
                .orElseThrow(() -> new Http404Exception("MessageBoardType not found. ID: " + params.getTypeId()));
        ValidUtils.dataInSite(type.getSiteId(), site.getId());
        // 人机验证放在请求体的各项检查之后：写错了的请求不消耗验证题目和每小时的验证次数
        String captchaError = captchaGuard.verify(request, CaptchaGuard.SCOPE_MESSAGE_BOARD, params.captchaToken,
                params.captcha, params.website);
        if (captchaError != null) {
            return Responses.failure(request, captchaError);
        }
        MessageBoard messageBoard = new MessageBoard();
        Entities.copy(params, messageBoard,
                "userId", "replyUserId", "replyText", "created", "replyDate",
                "ip", "replied", "recommended", "status");
        messageBoard.setSiteId(site.getId());
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        service.insert(messageBoard, userId, ip);
        return Responses.ok();
    }

    /**
     * 留言内容的长度上限（字符数），与默认主题“我要留言”表单的输入框相同
     */
    static final int TEXT_MAX_LENGTH = 2000;

    @Schema(name = "MessageBoardController.MessageBoardParams", description = "留言参数")
    public static class MessageBoardParams extends MessageBoard {
        private static final long serialVersionUID = 1L;
        @Schema(description = "人机验证的答案：可见题是访客的答案，工作量证明题是算出的 nonce")
        public String captcha;
        @Schema(description = "人机验证的令牌：出题接口返回的 `token`")
        public String captchaToken;
        @Schema(description = "蜜罐字段：表单里访客看不见的输入框的值，照原样提交，正常为空。有值时判为验证码不正确")
        public String website;
    }
}
