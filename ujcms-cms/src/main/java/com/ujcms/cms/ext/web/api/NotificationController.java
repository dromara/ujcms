package com.ujcms.cms.ext.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.ext.domain.Notification;
import com.ujcms.cms.ext.service.NotificationService;
import com.ujcms.cms.ext.service.args.NotificationArgs;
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
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.Nullable;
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
 * 通知 Controller
 *
 * @author PONY
 */
@Tag(name = "通知接口", description = "当前登录用户收到的站内通知：列表、分页、未读数、标为已读和删除。通知由评论、关注、好友、投稿等事件自动发出，没有模板标签，会员中心的通知页用 JavaScript 调用这些接口。")
@RestController
@RequestMapping({API + "/notification", FRONTEND_API + "/notification"})
public class NotificationController {
    private final NotificationService service;

    public NotificationController(NotificationService service) {
        this.service = service;
    }

    /**
     * 单次标记已读/删除的最大通知ID数量。与每页最大条数一致，防止超大 IN 列表
     */
    private static final int MAX_IDS = 1000;

    /**
     * 组装当前用户的通知查询条件。{@code userId} 强制为当前用户，不接受任意查询参数
     */
    private static NotificationArgs assembleArgs(Long userId, @Nullable Short type, @Nullable Boolean isRead) {
        return NotificationArgs.of().userId(userId).type(type).isRead(isRead);
    }

    @Operation(summary = "通知列表。需登录。当前登录用户的通知，最新的在前", description = """
            一次取当前登录用户收到的若干条通知，按发出的时间倒序（最新的在前）。只能取自己的通知：接口固定按当前用户查询，
            不接受其它用户的ID。会员中心的通知页要显示总条数、分页加载，用“通知分页”接口。

            需要登录：未登录返回 401。返回通知数组，没有通知时为空数组 `[]`。不写 `limit` 时最多返回 1000 条。

            通知的字段、各类型的含义和点击后跳转到哪里，见[通知分页](https://docs.ujcms.com/api-docs/get-notification-page.html)接口。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "type", description = "通知类型，只能写一个值。`1` 系统公告、`2` 评论回复、`3` @提及、`4` 关注文章新评论、`5` 关注栏目新文章、`6` 好友申请、`7` 好友通过、`8` 新粉丝、`9` 关注用户新文章、`10` 投稿审核。不写取全部类型。如：`6`",
            schema = @Schema(type = "integer", format = "int16"))
    @Parameter(in = ParameterIn.QUERY, name = "isRead", description = "是否已读。`true` 只取已读的，`false` 只取未读的。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public List<Notification> list(@RequestParam(required = false) Short type,
                                   @RequestParam(required = false) Boolean isRead, HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        NotificationArgs args = assembleArgs(user.getId(), type, isRead);
        int offset = Directives.getOffset(params);
        int limit = Directives.getLimit(params);
        return service.selectList(args, offset, limit);
    }

    @Operation(summary = "通知分页。需登录。按页取当前登录用户的通知", description = """
            按页取当前登录用户收到的通知，最新的在前，可以按类型、是否已读筛选。默认主题会员中心的“通知”页（`/settings/notification`）
            每页 10 条，上方切换“全部”“未读”（`isRead=false`）；概览页的“最新通知”卡片取第 1 页的 5 条。

            需要登录：未登录返回 401。只能取自己的通知。返回分页对象：`content` 是本页的通知数组，`page.totalElements` 是总条数
            （字符串，如 `"23"`）。`page` 从 1 算起，默认 `1`；`pageSize` 默认 `10`，最大 `1000`。

            取到通知不会把它标为已读，访客点开一条时调用“标为已读”接口。

            每条通知的主要字段（值为空的字段不出现）：

            | 字段 | 说明 |
            |---|---|
            | `id` | 通知ID，字符串 |
            | `type` | 类型，数字，见下表 |
            | `title` | 标题 |
            | `text` | 内容。只有系统公告、投稿退回有 |
            | `read` | 是否已读，`true` / `false` |
            | `sender` | 发送人，含 `id`、`username`、`nickname`、`avatar`。系统发出的没有这一项；`id` 为 `"0"` 时是匿名网友（匿名评论引起的通知） |
            | `article` | 关联的文章，含 `id`、`title`、`url`、`fullUrl` |
            | `channel` | 关联的栏目，含 `id`、`name`、`url`、`fullUrl`。只有关注栏目新文章有 |
            | `url` | 链接地址：系统公告里管理员填写的地址，好友申请、好友通过、新粉丝、投稿退回的站内地址 |
            | `created` | 发出的时间 |

            通知类型（`type`）：

            | 值 | 类型 | 什么时候发出 | 标题与关联的数据 |
            |---|---|---|---|
            | `1` | 系统公告 | 管理员在控制台 **用户 → 系统通知** 发送 | 管理员填写的标题、内容和链接地址 |
            | `2` | 评论回复 | 别人对自己的评论的回复第一次审核通过 | 回复的前 100 字；`article` |
            | `3` | @提及 | 评论里 @ 了自己的用户名，评论第一次审核通过 | 评论的前 100 字；`article` |
            | `4` | 关注文章新评论 | 关注的文章有评论第一次审核通过 | 评论的前 100 字；`article` |
            | `5` | 关注栏目新文章 | 关注的栏目里有文章第一次发布 | 文章标题；`article`、`channel`，`sender` 是文章的创建人 |
            | `6` | 好友申请 | 有人申请加自己为好友 | “请求加您为好友”；`sender` 是申请人，`url` 是会员中心的好友页 `/settings/friend` |
            | `7` | 好友通过 | 对方接受了自己的好友申请 | “同意了您的好友申请”；`sender` 是对方，`url` 同上 |
            | `8` | 新粉丝 | 有人关注了自己 | 关注者的昵称，没有昵称时为用户名；`url` 是他的个人主页 `/users/{用户ID}` |
            | `9` | 关注用户新文章 | 关注的用户创建的文章第一次发布 | 文章标题；`article`，`sender` 是文章的创建人 |
            | `10` | 投稿审核 | 自己的投稿发布或被退回 | 发布时为“《标题》已发布”，有 `article`；退回时为“《标题》未通过审核”，`text` 是退回原因，`url` 是会员中心的“我的投稿” |

            点击通知时跳转的地址，按 `article.url`、`channel.url`、`url` 的顺序取第一个有值的。`url` 可能是管理员填写的任意地址，
            打开前要检查它以 `http://`、`https://` 或 `/` 开头，默认主题就是这样做的。一条评论只给一个人发一种通知、
            文章只在第一次发布时通知等规则，见[私信与通知](https://docs.ujcms.com/interaction/message-notification.html#_2-2-通知类型)的“通知类型”一节。

            ## 接口调用示例

            ### 主题模板里分页加载

            用在会员中心的页面里（`/settings` 下的页面未登录时会转到登录页）。`unreadOnly` 改为 `true` 时只取未读的：

            ```freemarker
            <ul id="notifications"></ul>
            <button type="button" id="moreNotifications" hidden>加载更多</button>
            <script nonce="${csp_nonce!''}">
              const typeLabels = {1: '系统公告', 2: '评论回复', 3: '@提及', 4: '关注文章新评论', 5: '关注栏目新文章',
                6: '好友申请', 7: '好友通过', 8: '新粉丝', 9: '关注用户新文章', 10: '投稿审核'};
              const unreadOnly = false;
              let page = 1;
              async function loadNotifications() {
                let url = '${api}/notification/page?page=' + page + '&pageSize=10';
                if (unreadOnly) url += '&isRead=false';
                const data = await window.request('GET', url);
                const list = document.getElementById('notifications');
                data.content.forEach(bean => {
                  const li = document.createElement('li');
                  li.textContent = (bean.read ? '' : '（未读）') + (typeLabels[bean.type] || '通知') + '：' + bean.title;
                  list.appendChild(li);
                });
                document.getElementById('moreNotifications').hidden = page >= Number(data.page.totalPages);
                page++;
              }
              document.getElementById('moreNotifications').addEventListener('click', loadNotifications);
              loadNotifications();
            </script>
            ```

            标题、内容是纯文本，要像上面这样用 `textContent` 输出，不要拼进 HTML。

            ### 小程序、App 里取未读通知

            ```js
            const res = await fetch('https://www.example.com/api/notification/page?page=1&pageSize=20&isRead=false', {
              headers: { Authorization: 'Bearer ' + accessToken },
            });
            if (res.status === 401) {
              // 访问令牌无效或已过期：刷新令牌或重新登录
            }
            const data = await res.json();
            console.log('未读通知共', data.page.totalElements, '条');
            data.content.forEach(bean => console.log(bean.type, bean.title, bean.created));
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "type", description = "通知类型，只能写一个值。`1` 系统公告、`2` 评论回复、`3` @提及、`4` 关注文章新评论、`5` 关注栏目新文章、`6` 好友申请、`7` 好友通过、`8` 新粉丝、`9` 关注用户新文章、`10` 投稿审核。不写取全部类型。如：`6`",
            schema = @Schema(type = "integer", format = "int16"))
    @Parameter(in = ParameterIn.QUERY, name = "isRead", description = "是否已读。`true` 只取已读的，`false` 只取未读的。不写不限",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少条。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/page")
    public Page<Notification> page(@RequestParam(required = false) Short type,
                                   @RequestParam(required = false) Boolean isRead, HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        NotificationArgs args = assembleArgs(user.getId(), type, isRead);
        int page = Directives.getPage(params);
        int pageSize = Directives.getPageSize(params);
        return springPage(service.selectPage(args, page, pageSize));
    }

    @Operation(summary = "未读通知数。页头的未读提示用，未登录时为 0", description = """
            取当前登录用户全部未读通知的条数（不分类型），用于页头头像上的红点、会员中心导航上的未读数。

            匿名可以调用：未登录时返回 `"0"`，不返回 401。这样页头可以在每个页面上调用它，包括按游客生成的静态页，
            不必先判断访客是否登录。

            返回 JSON 字符串，如 `"3"`（长整数一律以字符串返回），用 `response.json()` 解析后再用 `Number()` 转成数字。

            **轮询建议**：没有推送，要自己定时查询。默认主题的页头（`templates/app/user.html`）和会员中心左侧导航
            （`snippets/mem_settings_left.html`）各自每 60 秒查询一次，并在页面把通知标为已读后派发 `unread-changed` 事件立即刷新。
            这个查询只是按用户统计一次，开销很小，但间隔不宜短于 30 秒；页面不可见时可以暂停。
            私信的未读数用[未读私信数](https://docs.ujcms.com/api-docs/get-conversation-unread-count.html)接口。

            ## 接口调用示例

            ### 页头的未读数

            ```freemarker
            <a href="${def}/settings/notification">通知 <span id="notifUnread" hidden></span></a>
            <script nonce="${csp_nonce!''}">
              async function pollNotifUnread() {
                try {
                  const res = await fetch('${api}/notification/unread-count', { credentials: 'include' });
                  if (!res.ok) return;
                  const count = Number(await res.json()) || 0;
                  const badge = document.getElementById('notifUnread');
                  badge.textContent = count > 99 ? '99+' : String(count);
                  badge.hidden = count === 0;
                } catch (e) { /* 网络错误时不显示 */ }
              }
              pollNotifUnread();
              setInterval(pollNotifUnread, 60000);
              window.addEventListener('unread-changed', pollNotifUnread);
            </script>
            ```

            ### 小程序、App

            ```js
            const res = await fetch('https://www.example.com/api/notification/unread-count', {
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
        return service.countUnread(user.getId());
    }

    @Operation(summary = "标为已读。需登录。把指定的通知标为已读", description = """
            把一条或多条通知标为已读。默认主题在访客点开一条未读通知时调用，然后派发 `unread-changed` 事件刷新页头的未读数，
            再跳转到通知的链接。

            需要登录：未登录返回 401。请求体 `{"ids": ["通知ID", …]}`：

            - `ids` 一次最多 1000 个，超过或缺少 `ids` 时返回 400；空数组 `[]` 什么也不做。
            - 只改自己的通知：别人的、不存在的通知ID直接忽略，不报错。已读的再标一次也不报错。

            成功时返回 `status` 为 `0` 的响应对象。把全部未读的一次标为已读用“全部标为已读”接口。

            ## 接口调用示例

            ### 主题模板里点开通知

            `bean` 是从“通知分页”接口取到的一条通知：

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function openNotification(bean) {
                if (!bean.read) {
                  await window.fetchCsrf();
                  await window.request('PUT', '${api}/notification/read', { ids: [bean.id] });
                  window.dispatchEvent(new CustomEvent('unread-changed'));
                }
                const link = (bean.article && bean.article.url) || (bean.channel && bean.channel.url) || bean.url;
                if (link && /^(https?:\\/\\/|\\/)/i.test(link)) window.location.href = link;
              }
            </script>
            ```

            ### 小程序、App

            ```js
            await fetch('https://www.example.com/api/notification/read', {
              method: 'PUT',
              headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + accessToken },
              body: JSON.stringify({ ids: ['1876543210987654321', '1876543210987654322'] }),
            });
            ```
            """)
    @PutMapping("/read")
    public ResponseEntity<Responses.Body> read(@RequestBody @Valid IdsParams params) {
        User user = Contexts.getCurrentUser();
        service.markRead(params.getIds(), user.getId());
        return Responses.ok();
    }

    @Operation(summary = "全部标为已读。需登录。把自己的全部未读通知标为已读", description = """
            把当前登录用户的全部未读通知一次标为已读，对应默认主题通知页的 **全部已读** 按钮。不需要请求体。

            需要登录：未登录返回 401。没有未读通知时也返回成功（`status` 为 `0` 的响应对象）。

            ## 接口调用示例

            ```freemarker
            <button type="button" id="readAll">全部已读</button>
            <script nonce="${csp_nonce!''}">
              document.getElementById('readAll').addEventListener('click', async () => {
                try {
                  await window.fetchCsrf();
                  await window.request('PUT', '${api}/notification/read-all');
                  window.displaySuccess('已全部标记为已读！');
                  window.dispatchEvent(new CustomEvent('unread-changed'));
                } catch (e) { window.displayAlert(e.message || '操作失败'); }
              });
            </script>
            ```
            """)
    @PutMapping("/read-all")
    public ResponseEntity<Responses.Body> readAll() {
        User user = Contexts.getCurrentUser();
        service.markAllRead(user.getId());
        return Responses.ok();
    }

    @Operation(summary = "删除通知。需登录。删除指定的通知", description = """
            删除一条或多条通知，已读、未读的都删除，删除后不能恢复。默认主题没有逐条删除的按钮，只有“清空已读”。

            需要登录：未登录返回 401。请求体与“标为已读”相同：`{"ids": ["通知ID", …]}`，一次最多 1000 个，超过或缺少 `ids` 时返回 400。
            只删除自己的通知，别人的、不存在的通知ID直接忽略，不报错。成功时返回 `status` 为 `0` 的响应对象。

            ## 接口调用示例

            请求体放在 `DELETE` 请求里：

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function deleteNotification(id) {
                await window.fetchCsrf();
                await window.request('DELETE', '${api}/notification', { ids: [id] });
              }
            </script>
            ```

            ```js
            await fetch('https://www.example.com/api/notification', {
              method: 'DELETE',
              headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + accessToken },
              body: JSON.stringify({ ids: ['1876543210987654321'] }),
            });
            ```
            """)
    @DeleteMapping
    public ResponseEntity<Responses.Body> delete(@RequestBody @Valid IdsParams params) {
        User user = Contexts.getCurrentUser();
        service.delete(params.getIds(), user.getId());
        return Responses.ok();
    }

    @Operation(summary = "清空已读通知。需登录。删除自己全部已读的通知", description = """
            删除当前登录用户全部已读的通知，未读的保留，对应默认主题通知页的 **清空已读** 按钮。删除后不能恢复。
            通知不会自动过期，只有这样清理，或者在相关的文章、栏目、用户被删除时随之删除。

            需要登录：未登录返回 401。没有已读通知时也返回成功（`status` 为 `0` 的响应对象）。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function clearRead() {
                if (!confirm('确定清空已读通知？')) return;
                try {
                  await window.fetchCsrf();
                  await window.request('DELETE', '${api}/notification/read');
                  window.displaySuccess('已清空已读通知！');
                } catch (e) { window.displayAlert(e.message || '操作失败'); }
              }
            </script>
            ```
            """)
    @DeleteMapping("/read")
    public ResponseEntity<Responses.Body> deleteRead() {
        User user = Contexts.getCurrentUser();
        service.deleteRead(user.getId());
        return Responses.ok();
    }

    @Schema(name = "NotificationController.IdsParams", description = "通知ID列表参数")
    public static class IdsParams implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 通知ID列表
         */
        @NotNull
        @Size(max = MAX_IDS)
        @Schema(description = "通知ID列表，单次最多 1000 个")
        private List<Long> ids;

        public List<Long> getIds() {
            return ids;
        }

        public void setIds(List<Long> ids) {
            this.ids = ids;
        }
    }
}
