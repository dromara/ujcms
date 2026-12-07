package com.ujcms.cms.ext.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.ext.domain.ViewHistory;
import com.ujcms.cms.ext.service.ViewHistoryService;
import com.ujcms.cms.ext.service.args.ViewHistoryArgs;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;
import static com.ujcms.common.db.MyBatis.springPage;

/**
 * 浏览历史 Controller（见 docs/spec/membership/view-history.md §5）。
 * <p>
 * userId 强制取自安全上下文。记录仅由服务端浏览监听器写入，无创建接口。
 *
 * @author PONY
 */
@Tag(name = "浏览历史接口", description = "会员最近浏览过的文章（会员中心的“最近浏览”）：列表、分页、删除一条和清空。没有模板标签；记录由文章页的浏览计数自动写入，没有添加记录的接口。")
@RestController
@RequestMapping({API + "/view-history", FRONTEND_API + "/view-history"})
public class ViewHistoryController {
    private final ViewHistoryService service;

    public ViewHistoryController(ViewHistoryService service) {
        this.service = service;
    }

    @Operation(summary = "浏览历史列表。需登录。当前登录用户最近浏览的文章", description = """
            一次取当前登录用户最近浏览过的文章，最后浏览的在前。要显示总数、分页加载，用“浏览历史分页”接口。

            需要登录：未登录返回 401。只能取自己的记录。返回数组，没有记录时为空数组 `[]`。不写 `limit` 时最多返回 1000 条，
            实际上每人最多只保留约 200 条。浏览历史不分站点：在任何站点浏览的文章都在里面。

            记录怎样产生、保留多少、每条的字段，见[浏览历史分页](https://docs.ujcms.com/api-docs/get-view-history-page.html)接口。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public List<ViewHistory> list(HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        int offset = Directives.getOffset(params);
        int limit = Directives.getLimit(params);
        return service.selectList(ViewHistoryArgs.of().userId(user.getId()), offset, limit);
    }

    @Operation(summary = "浏览历史分页。需登录。按页取当前登录用户最近浏览的文章", description = """
            按页取当前登录用户最近浏览过的文章，最后浏览的在前。默认主题会员中心的“最近浏览”页（`/settings/history`）每页 10 条，
            每条有 **删除记录**，上方有 **清空浏览记录**。

            需要登录：未登录返回 401。返回分页对象。`page` 从 1 算起，默认 `1`；`pageSize` 默认 `10`，最大 `1000`。

            **记录怎样产生**：没有添加记录的接口。登录的访客打开文章页时，页面调用
            [文章浏览计数](https://docs.ujcms.com/api-docs/get-article-view-id.html)接口，系统同时记下这篇文章：

            - 只记登录后的浏览，游客的浏览不记；只记访客读得到的文章（已发布、有浏览权限）。
            - 自己做的模板没有调用文章浏览计数接口时，不会有记录；前后端分离的前端也要在文章页调用它（带上访问令牌）。
            - 每篇文章只占一条，再次浏览时更新最后浏览的时间；同一篇文章 30 分钟内重复浏览不更新。
            - 每人保留最近约 200 条，更早的自动删除。

            每条记录的字段：

            | 字段 | 说明 |
            |---|---|
            | `article` | 浏览的文章，含 `id`、`title`、`url`、`image`（标题图）、`publishDate` |
            | `articleId` | 文章ID。删除记录时用它，不用记录的ID |
            | `site` | 文章所在的站点，含 `id`、`name`、`url` |
            | `updated` | 最后一次浏览的时间，列表按它排序 |
            | `created` | 第一次浏览的时间 |
            | `user`、`userId` | 自己 |
            | `id` | 记录ID |

            文章被彻底删除时，它的浏览记录随之删除。

            ## 接口调用示例

            ### 主题模板

            ```freemarker
            <ul id="history"></ul>
            <script nonce="${csp_nonce!''}">
              async function loadHistory(page) {
                const data = await window.request('GET', '${api}/view-history/page?page=' + page + '&pageSize=10');
                const list = document.getElementById('history');
                if (page === 1) list.innerHTML = '';
                data.content.forEach(bean => {
                  const a = document.createElement('a');
                  a.href = bean.article.url;
                  a.textContent = bean.article.title;
                  const time = document.createElement('span');
                  time.textContent = ' ' + window.formatDateTime(bean.updated);
                  const li = document.createElement('li');
                  li.append(a, time);
                  list.appendChild(li);
                });
              }
              loadHistory(1);
            </script>
            ```

            `window.formatDateTime()` 是默认主题 `assets/js/theme.js` 里格式化时间的函数，自己的主题换成自己的写法。

            ### 小程序、App

            ```js
            const res = await fetch('https://www.example.com/api/view-history/page?page=1&pageSize=20', {
              headers: { Authorization: 'Bearer ' + accessToken },
            });
            const data = await res.json();
            data.content.forEach(bean => console.log(bean.article.title, bean.updated));
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少条。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/page")
    public Page<ViewHistory> page(HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        int page = Directives.getPage(params);
        int pageSize = Directives.getPageSize(params);
        return springPage(service.selectPage(ViewHistoryArgs.of().userId(user.getId()), page, pageSize));
    }

    @Operation(summary = "删除浏览记录。需登录。删除一篇文章的浏览记录", description = """
            从当前登录用户的浏览历史里删除一篇文章，对应默认主题“最近浏览”页每条的 **删除记录**。按文章ID删除，不是按记录ID。

            需要登录：未登录返回 401。参数 `articleId` 在地址里，缺少时返回 400。只删除自己的记录；没有这篇文章的记录时什么也不做，不报错。
            成功时返回 `status` 为 `0` 的响应对象。

            同一篇文章 30 分钟内只记一次：删除时距上次记下它不到 30 分钟的，这段时间里再浏览不会重新记下，过后再浏览才重新出现。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function removeHistory(articleId) {
                try {
                  await window.fetchCsrf();
                  await window.request('DELETE', '${api}/view-history?articleId=' + encodeURIComponent(articleId));
                  window.displaySuccess('已删除该记录！');
                } catch (e) { window.displayAlert(e.message || '删除失败'); }
              }
            </script>
            ```

            ```js
            await fetch('https://www.example.com/api/view-history?articleId=1876543210987654321', {
              method: 'DELETE',
              headers: { Authorization: 'Bearer ' + accessToken },
            });
            ```
            """)
    @DeleteMapping
    public ResponseEntity<Responses.Body> remove(@Parameter(description = "文章ID。必填") @RequestParam Long articleId) {
        User user = Contexts.getCurrentUser();
        ViewHistory bean = service.findByArticleIdAndUserId(articleId, user.getId());
        if (bean != null) {
            service.delete(bean.getId());
        }
        return Responses.ok();
    }

    @Operation(summary = "清空浏览历史。需登录。删除自己的全部浏览记录", description = """
            删除当前登录用户的全部浏览记录，对应默认主题“最近浏览”页的 **清空浏览记录**。删除后不能恢复。

            需要登录：未登录返回 401。不需要参数。没有记录时也返回成功（`status` 为 `0` 的响应对象）。
            同一篇文章 30 分钟内只记一次：清空前不到 30 分钟浏览过的文章，这段时间里再浏览不会重新记下。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function clearHistory() {
                if (!confirm('确定清空全部浏览记录？此操作不可恢复。')) return;
                try {
                  await window.fetchCsrf();
                  await window.request('DELETE', '${api}/view-history/clear');
                  window.displaySuccess('已清空浏览记录！');
                } catch (e) { window.displayAlert(e.message || '清空失败'); }
              }
            </script>
            ```
            """)
    @DeleteMapping("/clear")
    public ResponseEntity<Responses.Body> clear() {
        User user = Contexts.getCurrentUser();
        service.deleteByUserId(user.getId());
        return Responses.ok();
    }
}
