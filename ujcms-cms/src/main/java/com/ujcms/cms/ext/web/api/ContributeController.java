package com.ujcms.cms.ext.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.component.CaptchaGuard;
import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.Channel;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.ChannelService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.cms.ext.service.ContributeService;
import com.ujcms.cms.ext.service.ContributeService.Content;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Views;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http403Exception;
import com.ujcms.common.web.exception.Http404Exception;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.Length;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;
import static com.ujcms.common.db.MyBatis.springPage;

/**
 * 会员投稿 Controller（docs/spec/member-contribute/plan.md）。
 * <p>
 * 会员写入面：本人投稿的增删改查（全部状态）与可投稿栏目。登录是门禁，归属全部在服务端按 {@code userId==member.id}
 * 强制，从不采信请求参数。站点由请求里的 {@code siteId} 解析（与留言、表单一致），栏目须属于该站点
 *
 * @author PONY
 */
@Tag(name = "会员投稿接口", description = "会员在前台向开放投稿的栏目投稿，以及查看、修改、删除自己的投稿。都需要登录，没有对应的模板标签。")
@RestController
@RequestMapping({API + "/contribute", FRONTEND_API + "/contribute"})
public class ContributeController {
    private final ContributeService service;
    private final ChannelService channelService;
    private final SiteResolver siteResolver;
    private final CaptchaGuard captchaGuard;

    public ContributeController(ContributeService service, ChannelService channelService,
                                SiteResolver siteResolver, CaptchaGuard captchaGuard) {
        this.service = service;
        this.channelService = channelService;
        this.siteResolver = siteResolver;
        this.captchaGuard = captchaGuard;
    }

    @Operation(summary = "可投稿栏目。需登录。当前用户在本站可以投稿的栏目", description = """
            新建投稿时列出可以选的栏目。默认主题的“我的投稿”页 `/settings/contribute` 用它决定是否显示“新建投稿”按钮，
            投稿表单的栏目下拉框列的也是这些栏目。

            需要登录：未登录返回 401。返回数组，每项是 `id`（栏目ID，字符串）、`name`（栏目名称）和 `depth`（层级，一级栏目为 `1`，
            可以用来缩进），按栏目树的顺序排列。站点没有开启投稿时返回空数组 `[]`。

            列出的栏目同时满足：

            - 站点在 **配置 → 站点设置** 的 **投稿设置** 页签里开启了投稿；
            - 栏目打开了“允许投稿”，且栏目类型是常规栏目；
            - 栏目没有设“投稿用户组”，或当前用户所在的用户组在其中。后台用户从前台投稿同样受这条限制。

            见[会员投稿](https://docs.ujcms.com/content/contribute.html#一、开启投稿)的“开启投稿”一节。

            投稿的完整流程：用本接口取栏目 → 有封面、插图时用
            [`POST /api/upload/contribute-image-upload`](https://docs.ujcms.com/api-docs/post-upload-contribute-image-upload.html) 上传图片 →
            用[投稿](https://docs.ujcms.com/api-docs/post-contribute.html)接口提交 → 用[我的投稿分页](https://docs.ujcms.com/api-docs/get-contribute-page.html)接口查看状态，
            已退回的修改后用[修改投稿](https://docs.ujcms.com/api-docs/put-contribute-id.html)接口重新提交。

            ## 接口调用示例

            ### 投稿表单的栏目下拉框

            ```freemarker
            <select id="contribute-channel"></select>
            <script nonce="${csp_nonce!''}">
              window.request('GET', '${api}/contribute/channels?siteId=${site.id?c}').then(function (channels) {
                const select = document.getElementById('contribute-channel');
                channels.forEach(function (channel) {
                  const option = document.createElement('option');
                  option.value = channel.id;
                  option.textContent = '-- '.repeat(channel.depth - 1) + channel.name;
                  select.appendChild(option);
                });
              }).catch(function () {});
            </script>
            ```

            ### App、小程序

            ```js
            const channels = await fetch('https://www.example.com/api/contribute/channels', {
              headers: { Authorization: 'Bearer ' + accessToken },
            }).then((response) => response.json());
            if (channels.length === 0) {
              // 站点没有开启投稿，或没有当前用户能投的栏目：不显示投稿入口
            }
            ```
            """)
    @GetMapping("/channels")
    public List<ChannelOption> channels(
            @Parameter(description = "站点ID。不写时按访问的域名确定站点；子目录站点要写") @RequestParam(required = false) Long siteId,
            HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Site site = siteResolver.resolve(request, siteId);
        return service.listChannels(site, user).stream()
                .map(channel -> new ChannelOption(channel.getId(), channel.getName(), channel.getDepth()))
                .toList();
    }

    @Operation(summary = "我的投稿列表。需登录。当前用户在本站的投稿", description = """
            列出当前用户在本站的投稿，最新的在前。不分页，用 `offset`、`limit` 控制条数；要分页用
            [我的投稿分页](https://docs.ujcms.com/api-docs/get-contribute-page.html)接口（默认主题的“我的投稿”页用的是它）。

            需要登录：未登录返回 401。返回文章数组，没有投稿时为空数组 `[]`。

            - 只列出本人在这个站点、录入类型为“投稿”的文章，各种状态都有；本人删除的（已移入回收站）不列出。
            - 站点关闭投稿后，以前的投稿照常列出。
            - 每篇投稿是文章的精简形式，常用的有 `id`、`title`、`status`、`channel`（所在栏目，`channel.name` 是栏目名称）、`created`（提交时间）、
              `rejectReason`（退回原因，已退回时有值）、`processInstanceId`（进入了审核流程时有值）和 `url`（发布后的文章地址）。
              没有正文 `text`；要修改时用[我的投稿详情](https://docs.ujcms.com/api-docs/get-contribute-id.html)取完整内容。

            `status` 的取值，以及会员能不能修改、删除：

            | `status` | 状态 | 会员能否修改、删除 |
            |---|---|---|
            | `11` | 待审核 | `processInstanceId` 为空（没有进入审核流程）时可以 |
            | `12` | 审核中 | 不能 |
            | `22` | 已退回 | 可以，`rejectReason` 是退回原因 |
            | `5` | 待发布 | 不能，等上线日期到了自动发布 |
            | `0` | 已发布 | 不能，`url` 可以打开 |
            | `1` | 已归档 | 不能，`url` 可以打开 |
            | `21` | 已下线 | 不能 |
            | `10` | 草稿 | 不能（编辑从回收站恢复的投稿） |

            不能修改的投稿由编辑在控制台处理，见[会员投稿](https://docs.ujcms.com/content/contribute.html#_2-4-我的投稿)的“我的投稿”一节。

            ## 接口调用示例

            ### 提醒会员有被退回的投稿

            ```freemarker
            <script nonce="${csp_nonce!''}">
              window.request('GET', '${api}/contribute?siteId=${site.id?c}&status=22').then(function (list) {
                if (list.length > 0) {
                  window.displayAlert('有 ' + list.length + ' 篇投稿被退回，请修改后重新提交');
                }
              }).catch(function () {});
            </script>
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public List<Article> list(
            @Parameter(description = "站点ID。不写时按访问的域名确定站点；子目录站点要写") @RequestParam(required = false) Long siteId,
            @Parameter(description = "投稿状态。只取这个状态的投稿，如：`22`（已退回）。不写时取全部状态（本人删除的除外）")
            @RequestParam(required = false) Short status, HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Site site = siteResolver.resolve(request, siteId);
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        return service.myList(site, user, status, Directives.getOffset(params), Directives.getLimit(params));
    }

    @Operation(summary = "我的投稿分页。需登录。当前用户在本站的投稿", description = """
            分页列出当前用户在本站的投稿，最新的在前。默认主题的“我的投稿”页 `/settings/contribute`（模板 `mem_settings_contribute.html`）
            用它加载列表：每次 10 篇，点“加载更多”取下一页，标题旁显示投稿总数。

            需要登录：未登录返回 401。返回分页结果：`content` 是当页的投稿，`page` 里是 `number`（从 0 算起）、`size`、
            `totalElements`（投稿总数）、`totalPages`，数值都是字符串，见
            [模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#接口返回的分页结构)的“接口返回的分页结构”一节。

            列出的范围、每篇投稿的字段和 `status` 的取值，与[我的投稿列表](https://docs.ujcms.com/api-docs/get-contribute.html)接口相同：
            本人在本站的全部投稿，本人删除的不列出；已退回（`22`），以及待审核（`11`）且 `processInstanceId` 为空的，会员可以修改、删除。

            ## 接口调用示例

            ### 会员中心的“我的投稿”

            默认主题的写法，简化为不用 Alpine.js：

            ```freemarker
            <ul id="my-contributes"></ul>
            <button type="button" id="load-more" hidden>加载更多</button>
            <script nonce="${csp_nonce!''}">
              const statusNames = { 11: '待审核', 12: '审核中', 22: '已退回', 5: '待发布', 0: '已发布', 1: '已归档', 21: '已下线', 10: '草稿' };
              let page = 0;
              async function loadContributes() {
                const data = await window.request('GET', '${api}/contribute/page?siteId=${site.id?c}&pageSize=10&page=' + (page + 1));
                page = page + 1;
                const ul = document.getElementById('my-contributes');
                data.content.forEach(function (bean) {
                  const li = document.createElement('li');
                  li.textContent = bean.title + '（' + (statusNames[bean.status] || bean.status) + '）';
                  if (bean.status === 22 && bean.rejectReason) {
                    li.textContent += ' 退回原因：' + bean.rejectReason;
                  }
                  if (bean.status === 22 || (bean.status === 11 && !bean.processInstanceId)) {
                    const edit = document.createElement('a');
                    edit.href = '${dy}/settings/contribute/' + bean.id + '/edit';
                    edit.textContent = '编辑';
                    li.appendChild(edit);
                  }
                  ul.appendChild(li);
                });
                document.getElementById('load-more').hidden = page >= Number(data.page.totalPages);
              }
              document.getElementById('load-more').addEventListener('click', loadContributes);
              loadContributes().catch(function (e) { window.displayAlert(e.message || '加载失败'); });
            </script>
            ```

            ### App、小程序：投稿总数和已退回的篇数

            ```js
            const headers = { Authorization: 'Bearer ' + accessToken };
            const all = await fetch('https://www.example.com/api/contribute/page?pageSize=1', { headers }).then((r) => r.json());
            const rejected = await fetch('https://www.example.com/api/contribute/page?pageSize=1&status=22', { headers }).then((r) => r.json());
            console.log('投稿 ' + all.page.totalElements + ' 篇，其中已退回 ' + rejected.page.totalElements + ' 篇');
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少条。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/page")
    public Page<Article> page(
            @Parameter(description = "站点ID。不写时按访问的域名确定站点；子目录站点要写") @RequestParam(required = false) Long siteId,
            @Parameter(description = "投稿状态。只取这个状态的投稿，如：`22`（已退回）。不写时取全部状态（本人删除的除外）")
            @RequestParam(required = false) Short status, HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Site site = siteResolver.resolve(request, siteId);
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        return springPage(service.myPage(site, user, status, Directives.getPage(params),
                Directives.getPageSize(params)));
    }

    @Operation(summary = "我的投稿详情。需登录。取本人的一篇投稿用于修改", description = """
            取本人的一篇投稿的完整内容，用来填修改表单：标题 `title`、摘要 `seoDescription`、作者 `author`、封面 `image`、
            正文 `text`、标签 `tags`（每项有 `name`）、自定义字段 `customs`、所在栏目 `channel`，以及 `status`、`rejectReason`、
            `processInstanceId`。默认主题的修改页 `/settings/contribute/{id}/edit` 在服务器端取投稿，前后端分离的页面用这个接口。

            需要登录：未登录返回 401。投稿不存在、不是本人的、不是投稿、不在这个站点，或已被删除时，一律返回 404，不区分是哪种情况。

            任何状态的投稿都能取到。能不能修改看 `status`：已退回（`22`），以及待审核（`11`）且 `processInstanceId` 为空的可以修改，
            见[我的投稿列表](https://docs.ujcms.com/api-docs/get-contribute.html)接口。

            ## 接口调用示例

            取出投稿填进修改表单。“修改投稿”接口要的是标签名称的数组 `tagNames`，从 `tags` 里取：

            ```js
            const article = await fetch('https://www.example.com/api/contribute/1876543210987654321', {
              headers: { Authorization: 'Bearer ' + accessToken },
            }).then((response) => response.json());
            const editable = article.status === 22 || (article.status === 11 && !article.processInstanceId);
            const tagNames = article.tags.map((tag) => tag.name);
            if (article.status === 22) {
              showReason(article.rejectReason); // 显示退回原因
            }
            ```
            """)
    @JsonView(Views.Whole.class)
    @GetMapping("/{id:\\d+}")
    public Article show(@Parameter(description = "投稿的文章ID") @PathVariable Long id,
                        @Parameter(description = "站点ID。不写时按访问的域名确定站点；子目录站点要写")
                        @RequestParam(required = false) Long siteId,
                        HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Site site = siteResolver.resolve(request, siteId);
        Article article = service.getOwn(site, user, id);
        if (article == null) {
            throw new Http404Exception(Article.NOT_FOUND + id);
        }
        return article;
    }

    @Operation(summary = "投稿。需登录。向开放投稿的栏目提交一篇文章", description = """
            会员向一个栏目提交一篇投稿。投稿就是一篇文章：存进所选栏目，录入类型记为“投稿”，录入人是当前用户，状态一律为“待审核”，
            编辑在控制台审核后发布。默认主题的新建投稿页 `/settings/contribute/create`（模板 `mem_settings_contribute_form.html`）用它提交。

            需要登录：未登录返回 401。经 `/frontend`（模板里的 `${api}`）调用要带 CSRF 令牌。每次提交都要通过人机验证（场景 `contribute`）。

            投稿的完整流程：

            1. 用[可投稿栏目](https://docs.ujcms.com/api-docs/get-contribute-channels.html)接口取可以选的栏目；
            2. 有封面、正文插图时，先用 [`POST /api/upload/contribute-image-upload`](https://docs.ujcms.com/api-docs/post-upload-contribute-image-upload.html)
               上传，把返回的 `url` 填进 `image` 或正文的 `<img>`；
            3. 用本接口提交；
            4. 用[我的投稿分页](https://docs.ujcms.com/api-docs/get-contribute-page.html)接口查看状态，已退回的修改后用
               [修改投稿](https://docs.ujcms.com/api-docs/put-contribute-id.html)接口重新提交。

            请求体是 JSON：

            | 字段 | 说明 |
            |---|---|
            | `channelId` | 栏目ID，字符串。必须写，不写返回 400（`Channel id is required.`） |
            | `siteId` | 站点ID，字符串。不写时按访问的域名确定站点；子目录站点要写 |
            | `title` | 标题。必须写，最多 150 个字 |
            | `seoDescription` | 摘要，最多 1000 个字 |
            | `author` | 作者，最多 50 个字 |
            | `image` | 封面图片的地址，最长 255 个字符。须是当前用户上传的图片，站点的投稿设置要允许图片 |
            | `text` | 正文 HTML，最长 200000 个字符。服务器只保留基本格式、链接和图片，内联样式、脚本、iframe 等被清除 |
            | `tagNames` | 标签名称的数组，最多 20 个，每个最多 50 个字。只能用本站已有的标签 |
            | `customs` | 自定义字段，以字段代码为键，见下文 |
            | `captcha`、`captchaToken` | 人机验证的答案和题目令牌 |
            | `website` | 蜜罐字段，留空。有值的提交一律判为“图片验证码不正确” |

            `customs` 只接受栏目文章模型里简单类型的字段：单行文本、多行文本、数字、滑块、日期、颜色、开关、单选框组、多选框组、
            下拉单选、下拉多选。写法与自定义表单相同，选项字段写 `字段代码` 和 `字段代码Key` 两项。上传、富文本、Markdown、级联选择类型的字段
            不接受，提交了也不保存。每个文本值最多 10000 个字，数组最多 100 项，只能是文字、数字、布尔值，否则返回 400（““字段名”的值无效”）；
            模型里设为必填的字段没有值时返回 400（““字段名”为必填项”）。字段定义：用栏目的 `articleModelId` 调
            [`GET /api/model/{id}`](https://docs.ujcms.com/api-docs/get-model-id.html) 取 `fieldList`。

            成功时返回 HTTP 200，响应体的 `status` 为 `0`，`result` 是 `{"id": "投稿的文章ID", "status": 11}`：投稿一律为待审核（`11`），
            栏目设有审核流程时同时进入流程。标题、摘要和正文里的敏感词不会使提交失败，投稿照常进入待审核，由编辑把关。

            不能投稿时返回：

            | 情况 | 结果 |
            |---|---|
            | 站点没有开启投稿 | 404，“本站未开放投稿” |
            | 栏目不存在；栏目不在这个站点 | 404；400 |
            | 栏目不接受当前用户投稿：没有打开“允许投稿”、不是常规栏目，或用户组不在投稿用户组里 | 403，“该栏目不接受您的投稿” |
            | 人机验证没通过 | HTTP 200，`status` 为 `-1`，`message` 为“请完成人机验证后再提交”或“图片验证码不正确” |
            | 24 小时内的新投稿数达到站点的“每人每日投稿上限” | 400，“24 小时内最多投稿 N 篇，请稍后再试” |
            | 封面不是本人上传的图片、格式不在允许的图片类型里，或站点不允许图片 | 400，“图片无效：地址” |
            | 标签不是本站已有的 | 400，“标签“…”不是本站已有标签，请从已有标签中选择；新标签由编辑在审核时添加” |
            | 自定义字段缺值或值不对 | 400，见上文 |
            | 标题为空、各项超长 | 400 |

            每日投稿上限按本人在本站 24 小时内新提交的投稿计数，本人删除的也算，修改重提不算。站点的投稿设置见
            [会员投稿](https://docs.ujcms.com/content/contribute.html#_1-1-打开站点的投稿开关)的“打开站点的投稿开关”一节。

            ## 接口调用示例

            ### 主题里的投稿表单

            新建投稿模板里有所选的栏目 `channel`。默认主题的页面已经加载了 `captcha.js` 和 `theme.js`。下面用多行文本框代替默认主题的富文本编辑器：

            ```freemarker
            <form id="contribute-form">
              <input name="title" maxlength="150" required>
              <textarea name="text" required></textarea>
              <input name="tags" placeholder="多个标签用逗号隔开">
              <div id="contribute-captcha" data-captcha></div>
              <input type="text" name="website" tabindex="-1" autocomplete="off" aria-hidden="true"
                     style="position:absolute;left:-9999px;width:1px;height:1px;opacity:0">
              <button type="submit">提交审核</button>
            </form>
            <script nonce="${csp_nonce!''}">
              document.addEventListener('DOMContentLoaded', function () {
                const form = document.getElementById('contribute-form');
                const cap = window.UjcmsCaptcha.mount('#contribute-captcha', { api: '${api}', scope: 'contribute', popup: true });
                form.addEventListener('submit', async function (event) {
                  event.preventDefault();
                  try {
                    const answer = await cap.answer();
                    await window.fetchCsrf();
                    await window.request('POST', '${api}/contribute', {
                      siteId: '${site.id?c}',
                      channelId: '${channel.id?c}',
                      title: form.elements.title.value.trim(),
                      text: '<p>' + window.escapeHtml(form.elements.text.value) + '</p>',
                      tagNames: form.elements.tags.value.split(/[,，]+/).map(function (s) { return s.trim(); }).filter(Boolean),
                      customs: {},
                      captcha: answer.captcha,
                      captchaToken: answer.captchaToken,
                      website: form.elements.website.value,
                    });
                    window.displaySuccess('已提交，等待审核');
                    window.location.href = '${dy}/settings/contribute';
                  } catch (e) {
                    window.displayAlert(e.message || '提交失败');
                    cap.refresh();
                  }
                });
              });
            </script>
            ```

            `window.request` 在 HTTP 出错和 `status` 为 `-1`（人机验证没通过）时都抛出错误，`e.message` 是可以直接显示的原因。

            ### App、小程序

            ```js
            const response = await fetch('https://www.example.com/api/contribute', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + accessToken },
              body: JSON.stringify({
                channelId: '1876543210987654321',
                title: '社区志愿服务的一天',
                seoDescription: '记录周末在社区服务站的见闻。',
                author: '通讯员 小林',
                image: coverUrl, // 上传投稿图片返回的 url
                text: '<p>周六一早，服务站门口已经排起了队……</p>',
                tagNames: ['志愿服务'],
                customs: {},
                captcha: captcha.answer,
                captchaToken: captcha.token,
                website: '',
              }),
            });
            const body = await response.json();
            if (response.ok && body.status === 0) {
              console.log('投稿ID ' + body.result.id); // body.result.status 为 11（待审核）
            } else {
              alert(body.message);
            }
            ```
            """)
    @PostMapping
    public ResponseEntity<Responses.Body> create(@RequestBody @Valid ContributeParams params,
                                                 HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Site site = siteResolver.resolve(request, params.getSiteId());
        requireOpen(site);
        Long channelId = params.getChannelId();
        if (channelId == null) {
            throw new Http400Exception("Channel id is required.");
        }
        Channel channel = channelService.selectInSite(channelId, site.getId());
        if (!service.canContribute(site, user, channel)) {
            throw new Http403Exception("error.contribute.channelNotAllowed");
        }
        String captchaError = captchaGuard.verify(request, CaptchaGuard.SCOPE_CONTRIBUTE, params.getCaptchaToken(),
                params.getCaptcha(), params.getWebsite());
        if (captchaError != null) {
            return Responses.failure(request, captchaError);
        }
        Article article = service.submit(site, user, channel, params.toContent());
        return Responses.ok(new ContributeResult(article.getId(), article.getStatus()));
    }

    @Operation(summary = "修改投稿。需登录。修改本人的投稿并重新提交审核", description = """
            修改本人的一篇投稿并重新提交审核：保存后状态回到“待审核”（栏目设有审核流程时重新进入流程），退回原因随之清除。
            默认主题的修改页 `/settings/contribute/{id}/edit`（模板 `mem_settings_contribute_form.html`）用它保存。

            需要登录：未登录返回 401。经 `/frontend`（模板里的 `${api}`）调用要带 CSRF 令牌。每次保存都要通过人机验证（场景 `contribute`）。

            只有两种状态的投稿可以修改：已退回（`22`），以及待审核（`11`）且没有进入审核流程（`processInstanceId` 为空）。

            请求体与[投稿](https://docs.ujcms.com/api-docs/post-contribute.html)接口相同，规则也相同，不同的是：

            - `channelId` 不采用，投稿不能换栏目；
            - **按提交的内容整体替换**：标题、摘要、作者、封面、正文、标签和简单类型的自定义字段都换成这次提交的值，没写的项被清空，
              如不写 `image` 会去掉封面，不写 `tagNames` 会去掉标签。先用[我的投稿详情](https://docs.ujcms.com/api-docs/get-contribute-id.html)
              取出原来的内容，改完整体提交。编辑在控制台填的上传、富文本类自定义字段不受影响；
            - 封面与原来的相同时，不再检查是谁上传的（编辑审核时换过的封面不会被判为无效）；
            - 修改重提不计入每日投稿上限。

            成功时返回 HTTP 200，响应体的 `status` 为 `0`，`result` 是 `{"id": "投稿的文章ID", "status": 11}`。

            不能修改时返回：

            | 情况 | 结果 |
            |---|---|
            | 站点没有开启投稿 | 404，“本站未开放投稿” |
            | 人机验证没通过 | HTTP 200，`status` 为 `-1`，`message` 是原因 |
            | 投稿不存在、不是本人的，或已被删除 | 404 |
            | 状态不能修改 | 400，“投稿当前状态不可修改” |
            | 栏目已不接受当前用户投稿：关了“允许投稿”，或用户组不在投稿用户组里 | 403，“该栏目不接受您的投稿” |
            | 封面、标签、自定义字段、标题不对 | 400，与投稿接口相同 |

            ## 接口调用示例

            ### 主题里保存修改

            修改页模板里有当前投稿 `article`。表单里有标题、摘要、作者、封面地址、正文、标签和自定义字段的输入框，以及人机验证组件 `cap`
            （挂载方法见投稿接口的示例），提交时调用 `saveContribute(form, cap)`：

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function saveContribute(form, cap) {
                const answer = await cap.answer();
                await window.fetchCsrf();
                await window.request('PUT', '${api}/contribute/${article.id?c}', {
                  siteId: '${site.id?c}',
                  title: form.elements.title.value.trim(),
                  seoDescription: form.elements.seoDescription.value.trim(),
                  author: form.elements.author.value.trim(),
                  image: form.elements.image.value || null,
                  text: form.elements.text.value,
                  tagNames: form.elements.tags.value.split(/[,，]+/).map(function (s) { return s.trim(); }).filter(Boolean),
                  customs: window.collectModelCustoms(form),
                  captcha: answer.captcha,
                  captchaToken: answer.captchaToken,
                  website: form.elements.website.value,
                });
                window.displaySuccess('已提交，等待审核');
                window.location.href = '${dy}/settings/contribute';
              }
            </script>
            ```

            `window.collectModelCustoms(form)` 由默认主题的 `snippets/model_fields.html` 提供，把自定义字段的输入框收成 `customs`。

            ### App、小程序：取出、修改、整体提交

            ```js
            const url = 'https://www.example.com/api/contribute/1876543210987654321';
            const headers = { 'Content-Type': 'application/json', Authorization: 'Bearer ' + accessToken };
            const article = await fetch(url, { headers }).then((r) => r.json());
            const body = await fetch(url, {
              method: 'PUT',
              headers,
              body: JSON.stringify({
                title: article.title,
                seoDescription: article.seoDescription,
                author: article.author,
                image: article.image,
                text: article.text.replace('错字', '正字'),
                tagNames: article.tags.map((tag) => tag.name),
                customs: article.customs,
                captcha: captcha.answer,
                captchaToken: captcha.token,
                website: '',
              }),
            }).then((r) => r.json());
            if (body.status !== 0) {
              alert(body.message); // 如“投稿当前状态不可修改”
            }
            ```
            """)
    @PutMapping("/{id:\\d+}")
    public ResponseEntity<Responses.Body> update(@Parameter(description = "投稿的文章ID") @PathVariable Long id,
                                                 @RequestBody @Valid ContributeParams params,
                                                 HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Site site = siteResolver.resolve(request, params.getSiteId());
        requireOpen(site);
        String captchaError = captchaGuard.verify(request, CaptchaGuard.SCOPE_CONTRIBUTE, params.getCaptchaToken(),
                params.getCaptcha(), params.getWebsite());
        if (captchaError != null) {
            return Responses.failure(request, captchaError);
        }
        Article article = service.update(site, user, id, params.toContent());
        return Responses.ok(new ContributeResult(article.getId(), article.getStatus()));
    }

    @Operation(summary = "删除投稿。需登录。把本人的投稿移入回收站", description = """
            删除本人的一篇投稿。默认主题“我的投稿”页上的“删除”按钮调用它。

            需要登录：未登录返回 401。经 `/frontend`（模板里的 `${api}`）调用要带 CSRF 令牌。不需要人机验证；站点关闭投稿后也可以删除。

            - 只有可以修改的投稿能删除：已退回（`22`），以及待审核（`11`）且没有进入审核流程。其它状态返回 400（“投稿当前状态不可删除”）。
            - 投稿不存在、不是本人的，或已被删除时返回 404。
            - 删除不是彻底删除：投稿移入控制台文章管理的回收站（“已删除”），由编辑彻底删除或恢复；会员这边不再列出，也取不到。
              删除的投稿仍计入每日投稿上限。

            成功时返回 HTTP 200，响应体的 `status` 为 `0`。

            ## 接口调用示例

            默认主题的写法：

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function removeContribute(id, title) {
                if (!confirm('确定删除《' + title + '》？')) {
                  return;
                }
                try {
                  await window.fetchCsrf();
                  await window.request('DELETE', '${api}/contribute/' + id + '?siteId=${site.id?c}');
                  window.displaySuccess('已删除');
                } catch (e) {
                  window.displayAlert(e.message || '删除失败');
                }
              }
            </script>
            ```

            App、小程序：

            ```js
            const response = await fetch('https://www.example.com/api/contribute/1876543210987654321', {
              method: 'DELETE',
              headers: { Authorization: 'Bearer ' + accessToken },
            });
            if (!response.ok) {
              alert((await response.json()).message); // 如“投稿当前状态不可删除”
            }
            ```
            """)
    @DeleteMapping("/{id:\\d+}")
    public ResponseEntity<Responses.Body> remove(@Parameter(description = "投稿的文章ID") @PathVariable Long id,
                                                 @Parameter(description = "站点ID。不写时按访问的域名确定站点；子目录站点要写")
                                                 @RequestParam(required = false) Long siteId,
                                                 HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Site site = siteResolver.resolve(request, siteId);
        service.delete(site, user, id);
        return Responses.ok();
    }

    private void requireOpen(Site site) {
        if (!service.isOpen(site)) {
            throw new Http404Exception("error.contribute.disabled");
        }
    }

    /**
     * 可投稿栏目
     *
     * @param id    栏目ID
     * @param name  栏目名称
     * @param depth 栏目层级，一级栏目为 1，供表单缩进
     */
    public record ChannelOption(Long id, String name, Short depth) {
    }

    /**
     * 投稿结果
     *
     * @param id     文章ID
     * @param status 文章状态
     */
    public record ContributeResult(@Nullable Long id, @Nullable Short status) {
    }

    @Schema(name = "ContributeController.ContributeParams", description = "投稿参数")
    public static class ContributeParams implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "站点ID。子目录站点必传")
        @Nullable
        private Long siteId;
        @Schema(description = "栏目ID。新投稿必传，修改时忽略")
        @Nullable
        private Long channelId;
        @NotBlank
        @Length(max = 150)
        @Schema(description = "标题")
        private String title = "";
        @Length(max = 1000)
        @Schema(description = "摘要")
        @Nullable
        private String seoDescription;
        @Length(max = 50)
        @Schema(description = "作者")
        @Nullable
        private String author;
        @Length(max = 255)
        @Schema(description = "封面图片URL。须是本人上传的图片附件")
        @Nullable
        private String image;
        @Size(max = 200000)
        @Schema(description = "正文（HTML）")
        @Nullable
        private String text;
        @Size(max = 20)
        @Schema(description = "标签")
        private List<@Length(max = 50) String> tagNames = Collections.emptyList();
        @Schema(description = "自定义字段。只有简单类型的字段被采用")
        private Map<String, Object> customs = Collections.emptyMap();
        @Schema(description = "验证码")
        @Nullable
        private String captcha;
        @Schema(description = "验证码令牌")
        @Nullable
        private String captchaToken;
        @Schema(description = "蜜罐字段，须为空")
        @Nullable
        private String website;

        public Content toContent() {
            return new Content(title, seoDescription, author, image, text, tagNames, customs);
        }

        @Nullable
        public Long getSiteId() {
            return siteId;
        }

        public void setSiteId(@Nullable Long siteId) {
            this.siteId = siteId;
        }

        @Nullable
        public Long getChannelId() {
            return channelId;
        }

        public void setChannelId(@Nullable Long channelId) {
            this.channelId = channelId;
        }

        public String getTitle() {
            return title;
        }

        public void setTitle(String title) {
            this.title = title;
        }

        @Nullable
        public String getSeoDescription() {
            return seoDescription;
        }

        public void setSeoDescription(@Nullable String seoDescription) {
            this.seoDescription = seoDescription;
        }

        @Nullable
        public String getAuthor() {
            return author;
        }

        public void setAuthor(@Nullable String author) {
            this.author = author;
        }

        @Nullable
        public String getImage() {
            return image;
        }

        public void setImage(@Nullable String image) {
            this.image = image;
        }

        @Nullable
        public String getText() {
            return text;
        }

        public void setText(@Nullable String text) {
            this.text = text;
        }

        public List<String> getTagNames() {
            return tagNames;
        }

        public void setTagNames(List<String> tagNames) {
            this.tagNames = tagNames;
        }

        public Map<String, Object> getCustoms() {
            return customs;
        }

        public void setCustoms(Map<String, Object> customs) {
            this.customs = customs;
        }

        @Nullable
        public String getCaptcha() {
            return captcha;
        }

        public void setCaptcha(@Nullable String captcha) {
            this.captcha = captcha;
        }

        @Nullable
        public String getCaptchaToken() {
            return captchaToken;
        }

        public void setCaptchaToken(@Nullable String captchaToken) {
            this.captchaToken = captchaToken;
        }

        @Nullable
        public String getWebsite() {
            return website;
        }

        public void setWebsite(@Nullable String website) {
            this.website = website;
        }
    }
}
