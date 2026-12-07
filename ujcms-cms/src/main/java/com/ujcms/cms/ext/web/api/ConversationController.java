package com.ujcms.cms.ext.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.ext.domain.Conversation;
import com.ujcms.cms.ext.service.ConversationService;
import com.ujcms.cms.ext.service.args.ConversationArgs;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Map;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;
import static com.ujcms.common.db.MyBatis.springPage;

/**
 * 私信会话 Controller
 *
 * @author PONY
 */
@Tag(name = "私信会话接口", description = "当前登录用户的私信会话：会话列表、未读私信数、把会话标为已读、删除会话。没有模板标签；会话里的私信记录和发私信见“私信接口”。")
@RestController
@RequestMapping({API + "/conversation", FRONTEND_API + "/conversation"})
public class ConversationController {
    private final ConversationService service;

    public ConversationController(ConversationService service) {
        this.service = service;
    }

    @Operation(summary = "会话列表。需登录。当前登录用户的私信会话", description = """
            一次取当前登录用户的若干个私信会话。一个会话是自己和一个用户之间的全部私信，按最后一条私信的时间倒序（最近联系的在前）。
            要显示总数、分页加载，用“会话分页”接口。

            需要登录：未登录返回 401。只能取自己的会话。返回会话数组，没有会话时为空数组 `[]`。不写 `limit` 时最多返回 1000 个。

            - 双方第一次发私信时各自建立一个会话；加了好友但从没发过私信的，没有会话。
            - 会话不分站点：在哪个站点发的私信都在同一个会话里。
            - 会话的字段见[会话分页](https://docs.ujcms.com/api-docs/get-conversation-page.html)接口。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少个，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少个。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public List<Conversation> list(HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        // userId 强制为当前用户，不接受任意查询参数
        ConversationArgs args = ConversationArgs.of().userId(user.getId());
        int offset = Directives.getOffset(params);
        int limit = Directives.getLimit(params);
        return service.selectList(args, offset, limit);
    }

    @Operation(summary = "会话分页。需登录。按页取当前登录用户的私信会话", description = """
            按页取当前登录用户的私信会话，最近联系的在前。默认主题会员中心的“我的私信”页（`/settings/message`）左侧的会话列表
            每次取 10 个，点 **加载更多** 取下一页；点一个会话后，用[私信记录分页](https://docs.ujcms.com/api-docs/get-message.html)接口取私信。

            需要登录：未登录返回 401。只能取自己的会话。返回分页对象：`content` 是本页的会话数组，`page.totalElements` 是会话总数
            （字符串）。`page` 从 1 算起，默认 `1`；`pageSize` 默认 `10`，最大 `1000`。

            每个会话的字段：

            | 字段 | 说明 |
            |---|---|
            | `id` | 会话ID |
            | `peerId` | 对方的用户ID。取私信记录、发私信、标为已读、删除会话都用它，不用会话ID |
            | `peer` | 对方，含 `id`、`username`、`nickname`、`avatar`、`smallAvatar` |
            | `unread` | 这个会话里自己未读的私信条数，数字 |
            | `lastText` | 最后一条私信的前 100 字，纯文本 |
            | `lastTime` | 最后一条私信的时间 |
            | `created` | 会话建立的时间 |

            同一对用户各有一个会话：自己删除会话不影响对方的，见“删除会话”接口。

            ## 接口调用示例

            ### 主题模板里的会话列表

            显示对方的名字、最后一条私信和未读数，点击打开与对方的私信：

            ```freemarker
            <ul id="conversations"></ul>
            <script nonce="${csp_nonce!''}">
              async function loadConversations(page) {
                const data = await window.request('GET', '${api}/conversation/page?page=' + page + '&pageSize=10');
                const list = document.getElementById('conversations');
                data.content.forEach(bean => {
                  const li = document.createElement('li');
                  const name = bean.peer ? (bean.peer.nickname || bean.peer.username) : '';
                  li.textContent = name + '：' + bean.lastText + (bean.unread > 0 ? '（' + bean.unread + ' 条未读）' : '');
                  li.addEventListener('click', () => openThread(bean.peerId));
                  list.appendChild(li);
                });
              }
              loadConversations(1);
            </script>
            ```

            `openThread` 取私信记录的写法见“私信记录分页”接口的示例。

            ### 小程序、App

            ```js
            const res = await fetch('https://www.example.com/api/conversation/page?page=1&pageSize=20', {
              headers: { Authorization: 'Bearer ' + accessToken },
            });
            const data = await res.json();
            for (const bean of data.content) {
              console.log(bean.peerId, bean.peer && bean.peer.nickname, bean.unread, bean.lastText);
            }
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少个。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/page")
    public Page<Conversation> page(HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        ConversationArgs args = ConversationArgs.of().userId(user.getId());
        int page = Directives.getPage(params);
        int pageSize = Directives.getPageSize(params);
        return springPage(service.selectPage(args, page, pageSize));
    }

    @Operation(summary = "未读私信数。页头的未读提示用，未登录时为 0", description = """
            取当前登录用户全部会话里未读私信的总条数（各会话 `unread` 之和，不是有未读的会话个数），用于页头头像上的红点、
            会员中心导航上的未读数。

            匿名可以调用：未登录时返回 `"0"`，不返回 401，页头可以在每个页面上调用，包括按游客生成的静态页。

            返回 JSON 字符串，如 `"5"`，用 `response.json()` 解析后再用 `Number()` 转成数字。

            **轮询建议**：没有推送，要自己定时查询。默认主题的页头（`templates/app/user.html`）和会员中心左侧导航
            （`snippets/mem_settings_left.html`）每 60 秒查询一次，与[未读通知数](https://docs.ujcms.com/api-docs/get-notification-unread-count.html)
            一起查；打开会话、把会话标为已读后派发 `unread-changed` 事件立即刷新。间隔不宜短于 30 秒。

            ## 接口调用示例

            页头同时显示私信和通知的未读数：

            ```freemarker
            <span id="totalUnread" hidden></span>
            <script nonce="${csp_nonce!''}">
              async function fetchCount(url) {
                try {
                  const res = await fetch(url, { credentials: 'include' });
                  return res.ok ? Number(await res.json()) || 0 : 0;
                } catch (e) { return 0; }
              }
              async function pollUnread() {
                const messages = await fetchCount('${api}/conversation/unread-count');
                const notifications = await fetchCount('${api}/notification/unread-count');
                const total = messages + notifications;
                const badge = document.getElementById('totalUnread');
                badge.textContent = total > 99 ? '99+' : String(total);
                badge.hidden = total === 0;
              }
              pollUnread();
              setInterval(pollUnread, 60000);
              window.addEventListener('unread-changed', pollUnread);
            </script>
            ```

            小程序、App：

            ```js
            const res = await fetch('https://www.example.com/api/conversation/unread-count', {
              headers: { Authorization: 'Bearer ' + accessToken },
            });
            const unread = Number(await res.json());
            ```
            """)
    @GetMapping("/unread-count")
    public long unreadCount() {
        User user = Contexts.findCurrentUser();
        if (user == null) {
            return 0;
        }
        return service.unreadTotal(user.getId());
    }

    @Operation(summary = "会话标为已读。需登录。把与某个用户的会话的未读数清零", description = """
            把自己与某个用户的会话里的私信全部标为已读：会话的 `unread` 清零，未读私信数相应减少。默认主题在打开一个会话、
            以及轮询取到新私信后调用，然后派发 `unread-changed` 事件刷新页头。取私信记录本身不会标为已读。

            需要登录：未登录返回 401。请求体 `{"peerId": "对方用户ID"}`，缺少 `peerId` 时返回 400。
            与对方没有会话时什么也不做，不报错；已经是已读的再调用也不报错。成功时返回 `status` 为 `0` 的响应对象。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function markThreadRead(peerId) {
                try {
                  await window.fetchCsrf();
                  await window.request('PUT', '${api}/conversation/read', { peerId: peerId });
                  window.dispatchEvent(new CustomEvent('unread-changed'));
                } catch (e) { /* 标记失败不影响阅读 */ }
              }
            </script>
            ```

            ```js
            await fetch('https://www.example.com/api/conversation/read', {
              method: 'PUT',
              headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + accessToken },
              body: JSON.stringify({ peerId: '1876543210987654321' }),
            });
            ```
            """)
    @PutMapping("/read")
    public ResponseEntity<Responses.Body> read(@RequestBody @Valid PeerParams params) {
        User user = Contexts.getCurrentUser();
        service.markRead(user.getId(), params.getPeerId());
        return Responses.ok();
    }

    @Operation(summary = "删除会话。需登录。删除自己一侧与某个用户的会话", description = """
            删除自己与某个用户的会话和其中的全部私信，对应默认主题“我的私信”页的 **删除会话**。

            - 只删自己这一侧：对方的会话和私信记录不受影响。
            - 删除后不能恢复。对方再发来私信时，会话重新建立，里面只有新的私信。
            - 不影响好友关系，也不影响以后互发私信。

            需要登录：未登录返回 401。缺少 `peerId` 时返回 400。与对方没有会话时什么也不做，不报错。
            成功时返回 `status` 为 `0` 的响应对象。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function removeConversation(peerId) {
                if (!confirm('确定删除该会话？仅删除自己一侧的记录，对方不受影响。')) return;
                try {
                  await window.fetchCsrf();
                  await window.request('DELETE', '${api}/conversation?peerId=' + encodeURIComponent(peerId));
                  window.displaySuccess('已删除会话！');
                } catch (e) { window.displayAlert(e.message || '删除失败'); }
              }
            </script>
            ```
            """)
    @DeleteMapping
    public ResponseEntity<Responses.Body> delete(@Parameter(description = "对方的用户ID") @RequestParam Long peerId) {
        User user = Contexts.getCurrentUser();
        service.deleteOwnSide(user.getId(), peerId);
        return Responses.ok();
    }

    @Schema(name = "ConversationController.PeerParams", description = "会话对方参数")
    public static class PeerParams implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 对方用户ID
         */
        @NotNull
        @Schema(description = "对方用户ID")
        private Long peerId;

        public Long getPeerId() {
            return peerId;
        }

        public void setPeerId(Long peerId) {
            this.peerId = peerId;
        }
    }
}
