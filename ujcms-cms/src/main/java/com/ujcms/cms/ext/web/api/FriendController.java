package com.ujcms.cms.ext.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.ext.domain.Friend;
import com.ujcms.cms.ext.service.FriendService;
import com.ujcms.cms.ext.service.args.FriendArgs;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Views;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http404Exception;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;
import static com.ujcms.common.db.MyBatis.springPage;

/**
 * 好友 Controller
 *
 * @author PONY
 */
@Tag(name = "好友接口", description = "用户之间的好友关系：好友列表、收到和发出的好友申请、与某个用户的好友关系，以及申请、通过、拒绝和删除好友。没有模板标签；两个会员之间互为好友才能发私信。")
@RestController
@RequestMapping({API + "/friend", FRONTEND_API + "/friend"})
public class FriendController {
    private final UserService userService;
    private final FriendService service;

    public FriendController(UserService userService, FriendService service) {
        this.userService = userService;
        this.service = service;
    }

    private static String toValue(Friend.Relation relation) {
        return relation.name().toLowerCase(Locale.ROOT);
    }

    /**
     * 校验申请、通过、解除好友的目标用户，返回目标用户对象
     */
    private User validateTarget(User currentUser, Long targetId) {
        if (User.ANONYMOUS_ID.equals(targetId)) {
            throw new Http400Exception("Cannot befriend anonymous user");
        }
        if (currentUser.getId().equals(targetId)) {
            throw new Http400Exception("Cannot befriend yourself");
        }
        User target = userService.select(targetId);
        if (target == null) {
            throw new Http404Exception(User.NOT_FOUND + targetId);
        }
        if (target.isCancelled()) {
            throw new Http400Exception("User is cancelled. ID: " + targetId);
        }
        return target;
    }

    @Operation(summary = "好友列表。需登录。当前登录用户的全部好友", description = """
            一次取当前登录用户的好友（对方已经通过的），最近加的在前。只含已通过的好友，待处理的申请用“收到的好友申请”“发出的好友申请”接口。
            默认主题文章页评论框的 **@** 按钮用它列出好友的用户名，供 @ 提及。

            需要登录：未登录返回 401。返回数组，没有好友时为空数组 `[]`。不写 `limit` 时最多返回 1000 个。

            每一项是一条好友关系：`friend` 是好友（含 `id`、`username`、`nickname`、`avatar`、`smallAvatar`），
            `friendId` 是好友的用户ID；`user`、`userId` 是自己；`status` 为 `0`（已通过）；`created` 是这条关系记录建立的时间。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少个，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少个。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public List<Friend> list(HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        // userId 强制为当前用户，不接受任意查询参数
        FriendArgs args = FriendArgs.of().userId(user.getId()).status(Friend.STATUS_ACCEPTED);
        int offset = Directives.getOffset(params);
        int limit = Directives.getLimit(params);
        return service.selectList(args, offset, limit);
    }

    @Operation(summary = "好友分页。需登录。按页取当前登录用户的好友", description = """
            按页取当前登录用户的好友，最近加的在前。默认主题会员中心“我的好友”页（`/settings/friend`）的 **好友** 页签每页 10 个，
            每行有 **发私信**、**删除好友**；概览页的好友数也来自这个接口：`pageSize=1` 只为读出 `page.totalElements`。

            需要登录：未登录返回 401。返回分页对象，`content` 里每一项的字段与“好友列表”相同：`friend` 是好友，`user` 是自己。
            `page` 从 1 算起，默认 `1`；`pageSize` 默认 `10`，最大 `1000`。`page.totalElements` 是好友总数（字符串）。

            ## 接口调用示例

            ### 主题模板里的好友列表

            ```freemarker
            <ul id="friends"></ul>
            <script nonce="${csp_nonce!''}">
              async function loadFriends(page) {
                const data = await window.request('GET', '${api}/friend/page?page=' + page + '&pageSize=10');
                const list = document.getElementById('friends');
                data.content.forEach(bean => {
                  const li = document.createElement('li');
                  const a = document.createElement('a');
                  a.href = '${def}/settings/message?peerId=' + bean.friend.id;
                  a.textContent = '给 ' + (bean.friend.nickname || bean.friend.username) + ' 发私信';
                  li.appendChild(a);
                  list.appendChild(li);
                });
              }
              loadFriends(1);
            </script>
            ```

            ### 只取好友数

            ```js
            const res = await fetch('https://www.example.com/api/friend/page?pageSize=1', {
              headers: { Authorization: 'Bearer ' + accessToken },
            });
            const data = await res.json();
            const friendCount = Number(data.page.totalElements);
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少个。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/page")
    public Page<Friend> page(HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        FriendArgs args = FriendArgs.of().userId(user.getId()).status(Friend.STATUS_ACCEPTED);
        int page = Directives.getPage(params);
        int pageSize = Directives.getPageSize(params);
        return springPage(service.selectPage(args, page, pageSize));
    }

    @Operation(summary = "收到的好友申请。需登录。别人发给自己、等待处理的申请", description = """
            按页取别人发给当前登录用户、还没有处理的好友申请，最新的在前。默认主题“我的好友”页的 **新的朋友** 页签用它，
            每行有 **接受**、**拒绝**。

            需要登录：未登录返回 401。返回分页对象。注意每一项里的方向与好友列表相反：`user`、`userId` 是**申请人**，
            `friend`、`friendId` 是自己，`status` 为 `1`（待通过），`created` 是申请的时间。
            `page` 从 1 算起，默认 `1`；`pageSize` 默认 `10`，最大 `1000`。

            接受时调用“通过好友申请”接口，拒绝时调用“解除好友关系”接口，`userId` 都写申请人的 `user.id`。
            拒绝不通知申请人。只要申请的条数，用“收到的好友申请数”接口。

            ## 接口调用示例

            ```freemarker
            <ul id="pendingRequests"></ul>
            <script nonce="${csp_nonce!''}">
              async function loadPending() {
                const data = await window.request('GET', '${api}/friend/pending?page=1&pageSize=10');
                const list = document.getElementById('pendingRequests');
                list.innerHTML = '';
                data.content.forEach(bean => {
                  const li = document.createElement('li');
                  li.textContent = (bean.user.nickname || bean.user.username) + ' 请求加您为好友 ';
                  const accept = document.createElement('button');
                  accept.textContent = '接受';
                  accept.addEventListener('click', () => answer('PUT', '${api}/friend/accept', { userId: bean.user.id }));
                  const reject = document.createElement('button');
                  reject.textContent = '拒绝';
                  reject.addEventListener('click', () => answer('DELETE', '${api}/friend?userId=' + encodeURIComponent(bean.user.id)));
                  li.append(accept, reject);
                  list.appendChild(li);
                });
              }
              async function answer(method, url, body) {
                try {
                  await window.fetchCsrf();
                  await window.request(method, url, body);
                  loadPending();
                } catch (e) { window.displayAlert(e.message || '操作失败'); }
              }
              loadPending();
            </script>
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少个。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/pending")
    public Page<Friend> pending(HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        // 待我处理：好友用户ID为我的待通过行，行所有者即申请人
        FriendArgs args = FriendArgs.of().friendId(user.getId()).status(Friend.STATUS_PENDING);
        int page = Directives.getPage(params);
        int pageSize = Directives.getPageSize(params);
        return springPage(service.selectPage(args, page, pageSize));
    }

    @Operation(summary = "收到的好友申请数。需登录。等待自己处理的申请条数", description = """
            取别人发给当前登录用户、还没有处理的好友申请条数，用于“新的朋友”旁边的数字。默认主题“我的好友”页打开时、
            接受或拒绝一个申请后各取一次。

            需要登录：未登录返回 401。这一点与“未读通知数”“未读私信数”不同，那两个未登录时返回 `"0"`，
            所以不要在游客也能看到的页头里调用它。新的好友申请同时会发一条“好友申请”通知，页头用未读通知数提示即可。

            返回 JSON 字符串，如 `"2"`，解析后用 `Number()` 转成数字。

            ## 接口调用示例

            ```freemarker
            <span id="pendingCount"></span>
            <script nonce="${csp_nonce!''}">
              window.request('GET', '${api}/friend/pending-count')
                .then(count => { document.getElementById('pendingCount').textContent = Number(count) || ''; })
                .catch(() => {});
            </script>
            ```
            """)
    @GetMapping("/pending-count")
    public long pendingCount() {
        User user = Contexts.getCurrentUser();
        return service.pendingCount(user.getId());
    }

    @Operation(summary = "发出的好友申请。需登录。自己发出、对方还没处理的申请", description = """
            按页取当前登录用户发出、对方还没有处理的好友申请，最新的在前。默认主题“我的好友”页的 **我发出的** 页签用它，
            每行有 **取消申请**。

            需要登录：未登录返回 401。返回分页对象，每一项里 `friend`、`friendId` 是**对方**，`user`、`userId` 是自己，
            `status` 为 `1`（待通过），`created` 是申请的时间。`page` 从 1 算起，默认 `1`；`pageSize` 默认 `10`，最大 `1000`。

            - 对方接受后，申请从这里消失，出现在好友列表里。
            - 对方拒绝后，申请同样消失，不另行通知，可以再次申请。
            - 取消申请：调用“解除好友关系”接口，`userId` 写对方的 `friend.id`。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function loadSent() {
                const data = await window.request('GET', '${api}/friend/sent?page=1&pageSize=10');
                return data.content.map(bean => ({ id: bean.friend.id, name: bean.friend.nickname || bean.friend.username }));
              }
              async function cancelRequest(userId) {
                await window.fetchCsrf();
                await window.request('DELETE', '${api}/friend?userId=' + encodeURIComponent(userId));
                window.displaySuccess('已取消申请！');
              }
            </script>
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少个。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/sent")
    public Page<Friend> sent(HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        FriendArgs args = FriendArgs.of().userId(user.getId()).status(Friend.STATUS_PENDING);
        int page = Directives.getPage(params);
        int pageSize = Directives.getPageSize(params);
        return springPage(service.selectPage(args, page, pageSize));
    }

    @Operation(summary = "好友关系。个人主页的加好友按钮用，未登录时为 none", description = """
            取当前登录用户与某个用户之间的好友关系，用来决定个人主页上显示 **加好友**、**已申请 · 取消**、**接受好友申请**
            还是 **已是好友 · 删除**。默认主题的个人主页（`/users/{用户ID}`，模板 `mem_user`）打开时调用。

            匿名可以调用：未登录时返回 `none`，不返回 401，按游客生成的静态页也能直接调用。缺少 `userId` 时返回 400。
            用户不存在时同样返回 `none`。

            返回值是**纯文本**，不是 JSON：响应体只有关系名本身，如 `accepted`，没有引号。用 `response.text()` 读取，
            不要用 `response.json()`；默认主题的 `window.request()` 解析 JSON 失败时直接返回文本，可以照常使用。

            | 返回值 | 含义 | 默认主题显示的按钮 |
            |---|---|---|
            | `none` | 没有关系，也没有待处理的申请；未登录 | **加好友** |
            | `pending_sent` | 自己已经申请，等待对方通过 | **已申请 · 取消** |
            | `pending_received` | 对方已经申请，等待自己通过 | **接受好友申请** |
            | `accepted` | 已是好友 | **已是好友 · 删除** |
            | `self` | 对方就是自己 | 不显示好友按钮 |

            ## 接口调用示例

            `targetUser` 是个人主页的主人：

            ```freemarker
            <button type="button" id="friendButton" hidden></button>
            <script nonce="${csp_nonce!''}">
              const labels = { none: '加好友', pending_sent: '已申请 · 取消', pending_received: '接受好友申请', accepted: '已是好友 · 删除' };
              window.request('GET', '${api}/friend/relation?userId=${targetUser.id?c}')
                .then(relation => {
                  const button = document.getElementById('friendButton');
                  button.textContent = labels[relation] || '';
                  button.hidden = !labels[relation];
                })
                .catch(() => {});
            </script>
            ```

            小程序、App：

            ```js
            const res = await fetch('https://www.example.com/api/friend/relation?userId=1876543210987654321', {
              headers: { Authorization: 'Bearer ' + accessToken },
            });
            const relation = await res.text();
            ```
            """)
    @GetMapping("/relation")
    public String relation(@Parameter(description = "对方的用户ID。必填") @RequestParam Long userId) {
        User user = Contexts.findCurrentUser();
        if (user == null) {
            return toValue(Friend.Relation.NONE);
        }
        return toValue(service.relation(user.getId(), userId));
    }

    @Operation(summary = "申请加好友。需登录。向某个用户发出好友申请", description = """
            向一个用户发出好友申请，对应个人主页的 **加好友**。对方会收到一条“好友申请”通知，在会员中心 **我的好友 › 新的朋友** 里处理。

            需要登录：未登录返回 401。请求体 `{"userId": "对方的用户ID"}`，缺少 `userId` 时返回 400。

            返回申请后的好友关系，纯文本（不是 JSON，没有引号），取值与“好友关系”接口相同：

            - `pending_sent`：申请已发出，等待对方通过。已经申请过的再申请一次，也返回它，不重复发通知、不重复计数。
            - `accepted`：已经是好友；或者对方早已向自己申请过，这时直接成为好友，对方收到一条“好友通过”通知。
              默认主题据此提示“对方也申请了您，已成为好友！”。

            错误：

            - 对方不存在：404。
            - 申请自己、匿名用户（`"0"`）、已注销的用户：400。
            - 超过每日上限：400，提示“每天最多发送 50 个好友申请，请明天再试”。

            **每日上限**：每人最多发出 50 个新申请。只有真正发出的新申请计数，重复申请、直接成为好友的不计。
            计数保存在缓存里，最后一次申请满 24 小时后清零，不是按自然日；没有使用 Redis 时保存在服务器内存里，重启后也清零。

            ## 接口调用示例

            ### 个人主页的加好友按钮

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function requestFriend() {
                if (!(await window.currentMember())) { window.displayAlert('请登录后操作！'); return; }
                try {
                  await window.fetchCsrf();
                  const relation = await window.request('POST', '${api}/friend', { userId: '${targetUser.id?c}' });
                  window.displaySuccess(relation === 'accepted' ? '对方也申请了您，已成为好友！' : '已发送好友申请！');
                } catch (e) {
                  // 400 时 message 是原因，如超过每日上限
                  window.displayAlert(e.message || '操作失败');
                }
              }
            </script>
            ```

            ### 小程序、App

            ```js
            const res = await fetch('https://www.example.com/api/friend', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + accessToken },
              body: JSON.stringify({ userId: '1876543210987654321' }),
            });
            if (res.ok) {
              const relation = await res.text();
            } else {
              const error = await res.json();
              console.log(error.message);
            }
            ```
            """)
    @PostMapping
    public String create(@RequestBody @Valid FriendParams params) {
        User user = Contexts.getCurrentUser();
        User target = validateTarget(user, params.getUserId());
        try {
            return toValue(service.request(user, target));
        } catch (DuplicateKeyException e) {
            // 并发重复申请。唯一索引兜底，事务已回滚，返回当前关系即可
            return toValue(service.relation(user.getId(), target.getId()));
        }
    }

    @Operation(summary = "通过好友申请。需登录。接受某个用户发来的好友申请", description = """
            接受一个用户发给自己的好友申请，双方成为好友，申请人收到一条“好友通过”通知。对应“我的好友”页 **新的朋友** 里的 **接受**，
            以及对方个人主页上的 **接受好友申请**。

            需要登录：未登录返回 401。请求体 `{"userId": "申请人的用户ID"}`，缺少 `userId` 时返回 400。

            - 对方没有向自己申请过：404。自己发给对方的申请不能由自己通过。
            - 已经是好友：直接返回成功，不重复通知。

            成功时返回 `status` 为 `0` 的响应对象。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function acceptFriend(userId) {
                try {
                  await window.fetchCsrf();
                  await window.request('PUT', '${api}/friend/accept', { userId: userId });
                  window.displaySuccess('已通过好友申请！');
                } catch (e) { window.displayAlert(e.message || '操作失败'); }
              }
            </script>
            ```

            ```js
            await fetch('https://www.example.com/api/friend/accept', {
              method: 'PUT',
              headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + accessToken },
              body: JSON.stringify({ userId: '1876543210987654321' }),
            });
            ```
            """)
    @PutMapping("/accept")
    public ResponseEntity<Responses.Body> accept(@RequestBody @Valid FriendParams params) {
        User user = Contexts.getCurrentUser();
        boolean found;
        try {
            found = service.accept(user.getId(), params.getUserId());
        } catch (DuplicateKeyException e) {
            // 并发重复通过。唯一索引兜底，事务已回滚，视为已通过即可
            found = true;
        }
        if (!found) {
            throw new Http404Exception("Friend request not found. userId: " + params.getUserId());
        }
        return Responses.ok();
    }

    @Operation(summary = "解除好友关系。需登录。拒绝申请、取消申请或删除好友", description = """
            删除自己与某个用户之间的好友关系，不论处在哪个状态，一个接口完成三件事：

            - 对方发来的申请：拒绝（“新的朋友”里的 **拒绝**）；
            - 自己发出的申请：取消（“我发出的”里的 **取消申请**、个人主页的 **已申请 · 取消**）；
            - 已是好友：双方都删除（**删除好友**）。

            需要登录：未登录返回 401。缺少 `userId` 时返回 400。没有好友关系时什么也不做，不报错。
            不通知对方。成功时返回 `status` 为 `0` 的响应对象。

            删除好友后，原来的私信记录还在，但两个会员之间不能再发私信（任一方是管理员账号的除外）。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function removeFriend(userId) {
                if (!confirm('确定删除该好友？')) return;
                try {
                  await window.fetchCsrf();
                  await window.request('DELETE', '${api}/friend?userId=' + encodeURIComponent(userId));
                  window.displaySuccess('已删除好友！');
                } catch (e) { window.displayAlert(e.message || '操作失败'); }
              }
            </script>
            ```

            ```js
            await fetch('https://www.example.com/api/friend?userId=1876543210987654321', {
              method: 'DELETE',
              headers: { Authorization: 'Bearer ' + accessToken },
            });
            ```
            """)
    @DeleteMapping
    public ResponseEntity<Responses.Body> remove(@Parameter(description = "对方的用户ID。必填") @RequestParam Long userId) {
        User user = Contexts.getCurrentUser();
        service.removeRelation(user.getId(), userId);
        return Responses.ok();
    }

    @Schema(name = "FriendController.FriendParams", description = "好友参数")
    public static class FriendParams implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 对方用户ID
         */
        @NotNull
        @Schema(description = "对方用户ID")
        private Long userId;

        public Long getUserId() {
            return userId;
        }

        public void setUserId(Long userId) {
            this.userId = userId;
        }
    }
}
