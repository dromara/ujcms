package com.ujcms.cms.ext.web.api;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;
import static com.ujcms.common.db.MyBatis.springPage;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;

import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.generated.GeneratedUser;
import com.ujcms.cms.core.component.IpInteractionCounterService;
import com.ujcms.cms.core.service.ActionService;
import com.ujcms.cms.core.support.Constants;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.cms.ext.domain.Vote;
import com.ujcms.cms.ext.domain.generated.GeneratedVoteOption;
import com.ujcms.cms.ext.service.VoteService;
import com.ujcms.cms.ext.service.args.VoteArgs;
import com.ujcms.cms.ext.web.directive.VoteListDirective;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Servlets;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http404Exception;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * 投票前台 接口
 *
 * @author PONY
 */
@Tag(name = "投票接口", description = "投票的列表、单个投票（含选项和得票数）与提交投票。对应模板标签 `VoteList`、`VotePage`、`Vote`。")
@RestController
@RequestMapping({API + "/vote", FRONTEND_API + "/vote"})
public class VoteController {
    private final SiteResolver siteResolver;
    private final ActionService actionService;
    private final VoteService service;
    private final Props props;
    private final IpInteractionCounterService interactionCounter;

    public VoteController(SiteResolver siteResolver, ActionService actionService, VoteService service, Props props,
                          IpInteractionCounterService interactionCounter) {
        this.siteResolver = siteResolver;
        this.actionService = actionService;
        this.service = service;
        this.props = props;
        this.interactionCounter = interactionCounter;
    }

    private <T> T query(HttpServletRequest request, BiFunction<VoteArgs, Map<String, String>, T> handle) {
        Site site = siteResolver.resolve(request);
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        VoteArgs args = VoteArgs.of(QueryUtils.getPublicQueryMap(params));
        VoteListDirective.assemble(args, params, site.getId());
        return handle.apply(args, params);
    }

    /**
     * 投票列表。
     */
    @Operation(summary = "投票列表_VoteList", description = """
            取一组投票，用于首页或侧栏的投票模块、投票列表。默认主题侧栏的“投票”组件没有指定投票时用 `VoteList limit='1'` 取最新的一个，
            投票列表页 `/vote`（`sys_vote.html`）用 `VotePage` 标签。

            匿名可以调用。返回投票数组，没有符合条件的投票时为空数组 `[]`。

            - 只返回启用的投票（`enabled` 为 `true`），停用的不列出。
            - 不写 `siteId` 时取当前站点的投票；`isAllSite=true` 且不写 `siteId` 时取所有站点的。
            - `isWithinDate=true` 只取在开始、结束日期之内的（没有设日期的算在其内），`false` 只取还没开始或已经结束的；不写时不限。
            - 默认按投票管理里的顺序（`order_desc,id_desc`），`orderBy` 可以改变顺序，写法见
              [模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#五、排序-orderby)的“排序：orderBy”一节。
              不写 `limit` 时最多返回 1000 个。
            - 每个投票带全部选项 `options`：选项ID `id`、标题 `title`、得票数 `count`、比例 `percent`（0–100，按全部选项得票数之和计算）。
              结果对所有人公开，没有隐藏得票数的设置。
            - `times` 是参与人次，`total` 是各选项得票数之和，多选投票的 `total` 会大于 `times`。
            - `status` 是当前状态：`0` 进行中、`1` 未启用、`2` 未开始、`3` 已结束。`mode` 是投票模式：`1` 独立访客、`2` 独立IP、
              `3` 独立用户（须登录）；`interval` 是可以再投的间隔天数，`0` 为只能投一次。见
              [投票与调查问卷](https://docs.ujcms.com/interaction/vote-survey.html#二、投票模式与间隔天数)的“投票模式与间隔天数”一节。

            ## 标签使用示例

            `VoteList` 标签的参数与本接口相同，取到的投票列表交给循环变量；标签同样只取启用的投票。提交投票的脚本见“提交投票”接口。

            ### 侧栏：最新的一个投票

            默认主题 `snippets/panels/Vote.html` 的写法（简化）：单选投票用单选按钮，多选投票用复选框，选项的值是选项ID。

            ```freemarker
            [@VoteList limit='1'; voteList]
            [#list voteList as bean]
            <form class="vote-form" data-vote-id="${bean.id?c}">
              <p><a href="${dy}/vote/${bean.id?c}">${bean.title}</a></p>
              [#list bean.options as option]
              <label>
                <input type="[#if bean.multiple]checkbox[#else]radio[/#if]" name="options" value="${option.id?c}"[#if !bean.multiple] required[/#if]>
                ${option.title}
              </label>
              [/#list]
              <button type="submit">提交</button>
              <a href="${dy}/vote/${bean.id?c}/result">查看结果</a>
            </form>
            [/#list]
            [/@VoteList]
            ```

            ### 进行中的投票

            ```freemarker
            [@VoteList isWithinDate='true' limit='5'; list]
            [#if list?size == 0]
            <p>暂无进行中的投票</p>
            [#else]
              [#list list as bean]
              <p><a href="${dy}/vote/${bean.id?c}">${bean.title}</a>（${bean.times} 人参与）</p>
              [/#list]
            [/#if]
            [/@VoteList]
            ```

            ### 显示得票数和比例

            ```freemarker
            [@VoteList limit='1'; list]
            [#list list as vote]
            <h3>${vote.title}</h3>
              [#list vote.options as option]
              <div>
                ${option.title}：${option.count} 票（${option.percent?string('0.0')}%）
                <div class="bar" style="width: ${option.percent?string('0.#')}%"></div>
              </div>
              [/#list]
            [/#list]
            [/@VoteList]
            ```

            ### 其它站点的投票

            ```freemarker
            [@VoteList siteId=defaultSite.id limit='3'; list]
              [#list list as bean]
              <a href="${dy}/vote/${bean.id?c}">${bean.title}</a>
              [/#list]
            [/@VoteList]
            ```

            标签与接口的参数、默认值和返回的数据相同。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "isWithinDate", description = "是否在投票期限内。`true` 只取在开始、结束日期之内的（没有设日期的算在其内），`false` 只取还没开始或已经结束的。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isAllSite", description = "是否取所有站点的投票。`true` 且不写 `siteId` 时取所有站点的。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `order_desc,id_desc`（投票管理里的顺序）。如：`created_desc`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @GetMapping
    public List<Vote> list(HttpServletRequest request) {
        return query(request, (args, params) -> {
            int offset = Directives.getOffset(params);
            int limit = Directives.getLimit(params);
            return service.selectList(args, offset, limit);
        });
    }

    /**
     * 投票分页。
     */
    @Operation(summary = "投票分页_VotePage", description = """
            分页取投票，规则与“投票列表”接口相同：只返回启用的投票，默认按投票管理里的顺序，每个投票带全部选项和得票数。
            默认主题的投票列表页 `/vote`（`sys_vote.html`）用 `VotePage` 标签，每页 10 条。

            匿名可以调用。返回分页对象：`content` 是投票数组，`page.totalElements` 是总条数（字符串）。`pageSize` 默认 `10`，最大 `1000`。

            ## 标签使用示例

            `VotePage` 标签的参数与本接口相同，循环变量是分页对象；不写 `page`、`pageSize` 时取页面的页码和每页条数。

            ### 投票列表页

            默认主题 `sys_vote.html` 的写法（简化），`status` 是投票的当前状态：

            ```freemarker
            [@VotePage; pagedList]
            [#if pagedList.totalElements == 0]
            <p>暂无投票</p>
            [#else]
            <ul>
              [#list pagedList.content as bean]
              <li>
                <a href="${dy}/vote/${bean.id?c}">${bean.title}</a>
                [#if bean.status == 0]<span>进行中</span>[#elseif bean.status == 2]<span>未开始</span>[#elseif bean.status == 3]<span>已结束</span>[/#if]
                <span>${bean.times} 票</span>
                <span>${format(bean.created, 'yyyy-MM-dd')}</span>
              </li>
              [/#list]
            </ul>
            [#include '../snippets/page.html'/]
            [/#if]
            [/@VotePage]
            ```

            ### 只列进行中的，每页 5 条

            ```freemarker
            [@VotePage isWithinDate='true' pageSize='5'; pagedList]
              [#list pagedList.content as bean]
              <p><a href="${dy}/vote/${bean.id?c}">${bean.title}</a></p>
              [/#list]
              [#include '../snippets/page.html'/]
            [/@VotePage]
            ```

            标签与接口的参数、默认值和返回的数据相同。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "isWithinDate", description = "是否在投票期限内。`true` 只取在开始、结束日期之内的（没有设日期的算在其内），`false` 只取还没开始或已经结束的。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "isAllSite", description = "是否取所有站点的投票。`true` 且不写 `siteId` 时取所有站点的。默认 `false`",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `order_desc,id_desc`（投票管理里的顺序）。如：`created_desc`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页条数。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @GetMapping("/page")
    public Page<Vote> page(HttpServletRequest request) {
        return query(request, (args, params) -> {
            int page = Directives.getPage(params);
            int pageSize = Directives.getPageSize(params);
            return springPage(service.selectPage(args, page, pageSize));
        });
    }

    /**
     * 按 ID 获取投票。
     */
    @Operation(summary = "投票对象_Vote", description = """
            按 ID 取一个投票，含全部选项 `options` 和每个选项的得票数 `count`、比例 `percent`（0–100）。前后端分离的投票页、
            结果页用它；返回的字段与列表里的投票相同，含义见“投票列表”接口。

            匿名可以调用。投票不存在或已停用时返回 404。还没开始、已经结束的照常返回，`status` 分别为 `2`、`3`，
            提交时才被拒绝。

            ## 标签使用示例

            `Vote` 标签按 `id` 取一个投票交给循环变量，`id` 必须写。标签不检查投票是否启用（接口检查），取不到时循环变量为空。
            投票页（`sys_vote_show.html`）、结果页（`sys_vote_result.html`）里已经有当前投票 `vote`，不必再用标签去取。

            ### 侧栏组件里指定的投票

            默认主题的“投票”组件（`snippets/panels/Vote.html`）在设置里选了投票时，投票ID在组件设置 `settings.vote.id` 里；
            没有选，或者选的投票已停用、已删除时，改取最新的一个：

            ```freemarker
            [#if (settings.vote.id)?has_content && !((settings.vote.deleted)!false)]
              [@Vote id=settings.vote.id; bean]
              [#if bean?? && bean.enabled]
                <a href="${dy}/vote/${bean.id?c}">${bean.title}</a>
              [#else]
                [@VoteList limit='1'; voteList]
                  [#list voteList as latest]<a href="${dy}/vote/${latest.id?c}">${latest.title}</a>[/#list]
                [/@VoteList]
              [/#if]
              [/@Vote]
            [#else]
              [@VoteList limit='1'; voteList]
                [#list voteList as latest]<a href="${dy}/vote/${latest.id?c}">${latest.title}</a>[/#list]
              [/@VoteList]
            [/#if]
            ```

            ### 投票页：状态和截止时间

            ```freemarker
            <h1>${vote.title}</h1>
            <p>
              [#if vote.status == 0]进行中[#elseif vote.status == 2]未开始[#elseif vote.status == 3]已结束[/#if]
              · ${vote.times} 人参与
              · 截止 [#if vote.endDate??]${format(vote.endDate, 'yyyy-MM-dd HH:mm')}[#else]不限[/#if]
            </p>
            [#if vote.description?has_content]<p>${vote.description}</p>[/#if]
            ```

            ### 结果页：票数和比例条

            ```freemarker
            [#list vote.options as option]
            <div>
              <span>${option_index + 1}. ${option.title}</span>
              <span>${option.count} 票 ${option.percent?string('0.0')}%</span>
              <div class="bar"><div style="width: ${option.percent?string('0.#')}%"></div></div>
            </div>
            [/#list]
            ```
            """)
    @ApiResponses(value = {@ApiResponse(description = "投票对象")})
    @GetMapping("/{id:[\\d]+}")
    public Vote show(@Parameter(description = "投票ID") @PathVariable Long id) {
        Vote vote = service.select(id);
        validateVote(id, vote);
        return vote;
    }

    public static void validateVote(Long id, Vote vote) {
        if (vote == null) {
            throw new Http404Exception("Vote not found. ID: " + id);
        }
        if (Boolean.FALSE.equals(vote.getEnabled())) {
            throw new Http404Exception("Vote not enabled. ID: " + id);
        }
    }

    /**
     * 提交投票。
     */
    @Operation(summary = "提交投票。为一个投票提交所选的选项", description = """
            为一个投票提交访客选中的选项。默认主题的投票页（`sys_vote_show.html`）和侧栏的“投票”组件用它提交：投票页提交成功后
            转到结果页 `/vote/{投票ID}/result`，侧栏只提示“投票成功”。

            请求体：`{"id": "投票ID", "options": ["选项ID", "选项ID"]}`。ID 写成字符串。`options` 也可以是一个选项ID，或逗号分隔的多个ID，
            重复的ID只算一次。单选投票只能有一个选项；多选投票每个选项各加一票，参与人次 `times` 加 1。

            匿名可以调用，投票模式为“独立用户”的除外。投票不使用人机验证。主题模板里经 `${api}`（即 `/frontend`）提交要带 CSRF 令牌，
            没带返回 403；小程序、App 用 `/api`，不需要 CSRF 令牌，要识别会员时带访问令牌。

            参数不对时返回 HTTP 400：投票不存在、缺少 `id` 或 `options`、`options` 为空、选项ID不是数字、选项不属于这个投票、
            单选投票提交了多个选项。其余情况都返回 HTTP 200，结果看响应体的 `status`：

            | `status` | `message` | 情形 |
            |---|---|---|
            | `0` | 无 | 成功 |
            | `1000` | 投票未启用 | 投票已停用 |
            | `1001` | 投票未开始 | 没到开始日期 |
            | `1002` | 投票已结束 | 过了结束日期 |
            | `1003` | 本投票需先登录 | 投票模式为“独立用户”，访客没有登录 |
            | `1004` | 您已经投过票了 | 按投票模式认定已经投过，并且没过间隔天数 |
            | `-1` | 操作过于频繁，请稍后再试 | 同一 IP 一分钟内成功的投票、问卷和文章顶踩次数达到配置项 `ujcms.interaction-max-per-minute`（默认 `0`，不限制） |

            `message` 按访客的语言给出，可以直接显示。被拒绝的提交不计入每分钟的次数。

            “同一个人”按投票模式 `mode` 认定：`1` 独立访客按 Cookie `ujcms-unique-visitor` 里的访客标识（浏览器里还没有时由本接口写入）、
            `2` 独立IP 按访客的 IP、`3` 独立用户按登录账号。间隔天数 `interval` 为 `0` 时只能投一次，大于 0 时距上次投票超过这么多天后可以再投。
            见[投票与调查问卷](https://docs.ujcms.com/interaction/vote-survey.html#二、投票模式与间隔天数)的“投票模式与间隔天数”一节
            和“[防止刷票](https://docs.ujcms.com/interaction/vote-survey.html#六、防止刷票)”一节。

            ## 接口调用示例

            ### 主题模板里

            投票页（`sys_vote_show.html`）里有当前投票 `vote`。`window.request` 在 `status` 为 `-1` 时抛出错误，
            `1000`–`1004` 照常返回，要自己判断：

            ```freemarker
            <form id="voteForm">
              [#list vote.options as option]
              <label>
                <input type="[#if vote.multiple]checkbox[#else]radio[/#if]" name="options" value="${option.id?c}">
                ${option.title}
              </label>
              [/#list]
              <button type="submit">提交</button>
            </form>
            <script nonce="${csp_nonce!''}">
              document.getElementById('voteForm').addEventListener('submit', async (event) => {
                event.preventDefault();
                const options = new FormData(event.target).getAll('options');
                if (options.length === 0) {
                  window.displayAlert('请选择至少一项');
                  return;
                }
                try {
                  await window.fetchCsrf();
                  const data = await window.request('POST', '${api}/vote/cast', { id: '${vote.id?c}', options: options });
                  if (data.status === 0) {
                    window.location.href = '${dy}/vote/${vote.id?c}/result';
                  } else {
                    window.displayAlert(data.message);
                  }
                } catch (e) {
                  window.displayAlert(e.message || '投票失败');
                }
              });
            </script>
            ```

            ### 小程序、App

            ```js
            const data = await fetch('https://www.example.com/api/vote/cast', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + accessToken },
              body: JSON.stringify({ id: '1876543210987654321', options: ['1876543210987654401', '1876543210987654402'] }),
            }).then(response => response.json());
            if (data.status !== 0) {
              showToast(data.message);
            }
            ```

            ## 注意事项

            - 独立访客模式按 Cookie 认人。小程序、App 的请求不会自动保存 Cookie 时，要把响应里的 `ujcms-unique-visitor` 存下来，
              以后的请求带上它；否则每次请求都被当成新的访客，同一个人可以反复投票。
            - 独立IP 模式和每分钟次数限制都按访客的 IP 计算。程序前面有 Nginx、CDN 时须让程序拿到真实 IP，
              见[Nginx 反向代理](https://docs.ujcms.com/ops/nginx.html#二、让程序拿到访客的真实-ip)的“让程序拿到访客的真实 IP”一节。
            - 选项的得票数和参与人次在提交后立即更新，结果页和投票接口返回的就是最新的数字。
            """)
    @ApiResponse(description = "HTTP 200。`status`：0 成功；1000 投票未启用；1001 投票未开始；1002 投票已结束；"
            + "1003 本投票需先登录；1004 已经投过票；-1 操作过于频繁。`message` 是提示文字")
    @PostMapping("/cast")
    public ResponseEntity<Responses.Body> cast(@RequestBody @Valid VoteParams params,
                                               HttpServletRequest request, HttpServletResponse response) {
        List<Long> optionIds = params.getOptionIds();
        Vote vote = service.select(params.id);
        if (vote == null) {
            throw new Http400Exception("Vote not found. id: " + params.id);
        }
        validateCast(vote, optionIds);
        switch (vote.getStatus()) {
            case Vote.STATUS_DISABLED:
                return Responses.status(1000, request, "error.vote.disabled", params.id);
            case Vote.STATUS_NOT_STARTED:
                return Responses.status(1001, request, "error.vote.notStarted", params.id);
            case Vote.STATUS_HAS_ENDED:
                return Responses.status(1002, request, "error.vote.hasEnded", params.id);
            default:
        }
        // 只能选择一个选项
        if (Boolean.FALSE.equals(vote.getMultiple()) && optionIds.size() > 1) {
            throw new Http400Exception("Only one option can be selected.");
        }
        // 站点取投票自己的站点：子目录站点没有自己的域名，按域名解析会落到主站，投票记录就记到了别的站点下
        Site site = siteResolver.resolve(request, vote.getSiteId());
        long cookie = Constants.retrieveIdentityCookie(request, response);
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        // 匿名互动 IP 限流（默认关闭，防脚本刷量）
        if (interactionCounter.isExcessive(ip, props.getInteractionMaxPerMinute())) {
            return Responses.failure(request, "error.interactionExcessive");
        }
        Long userId = Optional.ofNullable(Contexts.findCurrentUser()).map(GeneratedUser::getId).orElse(null);
        OffsetDateTime date = vote.getInterval() > 0 ? OffsetDateTime.now().minusDays(vote.getInterval()) : null;
        // 已经投过票
        boolean voted;
        switch (vote.getMode()) {
            case Vote.MODE_COOKIE:
                voted = actionService.existsBy(Vote.ACTION_TYPE, vote.getId(), null, date,
                        null, null, cookie);
                break;
            case Vote.MODE_IP:
                voted = actionService.existsBy(Vote.ACTION_TYPE, vote.getId(), null, date,
                        null, ip, null);
                break;
            case Vote.MODE_USER:
                if (userId == null) {
                    return Responses.status(1003, request, "error.vote.notLogin");
                }
                voted = actionService.existsBy(Vote.ACTION_TYPE, vote.getId(), null, date,
                        userId, null, null);
                break;
            default:
                throw new IllegalStateException("Vote mode not support: " + vote.getMode());
        }
        if (voted) {
            return Responses.status(1004, request, "error.vote.alreadyVoted");
        }
        service.cast(params.id, optionIds, site.getId(), userId, ip, cookie);
        interactionCounter.updateCount(ip);
        return Responses.ok();
    }

    private void validateCast(Vote vote, List<Long> optionIds) {
        if (optionIds == null || optionIds.isEmpty()) {
            throw new Http400Exception("'optionIds' can not be empty");
        }
        // 单选的投票只能投一项
        if (!Boolean.TRUE.equals(vote.getMultiple()) && optionIds.size() > 1) {
            throw new Http400Exception("Only one option can be chosen for this vote");
        }
        List<Long> voteOptionIds = vote.getOptions().stream().map(GeneratedVoteOption::getId)
                .toList();
        for (Long optionId : optionIds) {
            if (!voteOptionIds.contains(optionId)) {
                throw new Http400Exception("'optionId' does not belong vote. optionId: " + optionId);
            }
        }
    }

    @Schema(description = "投票参数")
    public static class VoteParams {
        @Schema(description = "投票ID")
        @NotNull
        private Long id;
        @Schema(description = "所选的选项ID。ID数组，如 `[\"1876543210987654401\"]`；也可以是单个ID，或逗号分隔的多个ID。"
                + "单选投票只能有一个，重复的ID只算一次")
        @NotNull
        private Object options;

        /**
         * 所选的选项ID：options 可以是ID数组（多选投票）、单个ID，或逗号分隔的多个ID。
         */
        @Schema(hidden = true)
        public List<Long> getOptionIds() {
            List<?> values;
            if (options instanceof Collection<?> collection) {
                values = new ArrayList<>(collection);
            } else if (options instanceof Object[] array) {
                values = Arrays.asList(array);
            } else if (options instanceof String string) {
                values = Arrays.asList(StringUtils.split(string, ','));
            } else if (options instanceof Number number) {
                values = List.of(number);
            } else {
                throw new Http400Exception("options must be an array, a string or a number: "
                        + (options == null ? "null" : options.getClass().getName()));
            }
            Set<Long> ids = new LinkedHashSet<>();
            for (Object value : values) {
                String text = StringUtils.trimToEmpty(value == null ? null : value.toString());
                if (!StringUtils.isNumeric(text)) {
                    throw new Http400Exception("Invalid option id: " + text);
                }
                ids.add(Long.valueOf(text));
            }
            return new ArrayList<>(ids);
        }

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public Object getOptions() {
            return options;
        }

        public void setOptions(Object options) {
            this.options = options;
        }
    }
}
