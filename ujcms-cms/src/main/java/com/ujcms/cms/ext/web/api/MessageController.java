package com.ujcms.cms.ext.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.ext.domain.Conversation;
import com.ujcms.cms.ext.domain.Message;
import com.ujcms.cms.ext.service.ConversationService;
import com.ujcms.cms.ext.service.MessageService;
import com.ujcms.cms.ext.service.args.MessageArgs;
import com.ujcms.common.query.QueryUtils;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.Serial;
import java.io.Serializable;
import java.util.Map;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;
import static com.ujcms.common.db.MyBatis.springPage;

/**
 * 私信 Controller
 *
 * @author PONY
 */
@Tag(name = "私信接口", description = "当前登录用户与另一个用户之间的私信记录，以及发私信。没有模板标签；会话列表、未读私信数见“私信会话接口”。会员之间只有互为好友才能发私信。")
@RestController
@RequestMapping({API + "/message", FRONTEND_API + "/message"})
public class MessageController {
    private final UserService userService;
    private final ConversationService conversationService;
    private final MessageService service;

    public MessageController(UserService userService, ConversationService conversationService,
                             MessageService service) {
        this.userService = userService;
        this.conversationService = conversationService;
        this.service = service;
    }

    /**
     * 校验私信接收用户，返回接收用户对象
     */
    private User validateReceiver(User currentUser, Long receiverId) {
        if (User.ANONYMOUS_ID.equals(receiverId)) {
            throw new Http400Exception("Cannot message anonymous user");
        }
        if (currentUser.getId().equals(receiverId)) {
            throw new Http400Exception("Cannot message yourself");
        }
        User receiver = userService.select(receiverId);
        if (receiver == null) {
            throw new Http404Exception(User.NOT_FOUND + receiverId);
        }
        if (receiver.isCancelled()) {
            throw new Http400Exception("User is cancelled. ID: " + receiverId);
        }
        return receiver;
    }

    @Operation(summary = "私信记录分页。需登录。与某个用户之间的私信，最新的在前", description = """
            按页取自己与某个用户之间的私信，按私信ID倒序，也就是按时间倒序（最新的在前）。默认主题“我的私信”页打开一个会话时取最近 20 条，
            显示时倒过来（旧的在上、新的在下）；点 **加载更早** 用 `beforeId` 取更早的；会话开着时每 30 秒用 `afterId` 取一次新私信。

            需要登录：未登录返回 401。缺少 `peerId` 时返回 400。只能取自己会话里的私信，取不到别人之间的私信。
            与对方没有会话（从没发过私信，或者自己已经删除了会话）时返回空的分页对象（`content` 为 `[]`，`page.totalElements` 为 `"0"`），
            不返回 404。`page` 从 1 算起，默认 `1`；`pageSize` 默认 `10`，最大 `1000`。

            取私信不会把会话标为已读，要调用[会话标为已读](https://docs.ujcms.com/api-docs/put-conversation-read.html)接口。

            每条私信的字段：

            | 字段 | 说明 |
            |---|---|
            | `id` | 私信ID。后发的比先发的大，`beforeId`、`afterId` 用它 |
            | `senderId` | 发送人的用户ID。等于 `peerId` 的是对方发来的，否则是自己发出的 |
            | `sender` | 发送人，含 `id`、`username`、`nickname`、`avatar` |
            | `text` | 内容，纯文本，保留换行。显示时要转义，不能当 HTML 输出 |
            | `created` | 发送的时间 |
            | `conversationId` | 所属会话（自己一侧）的ID |

            **游标翻页**：`beforeId`、`afterId` 与 `page=1` 一起用，不受翻阅期间新到私信的影响。

            - 加载更早：`beforeId` 写当前显示的最早一条的 `id`。返回的 `page.totalPages` 大于 1 时，说明还有更早的。
            - 取新私信：`afterId` 写当前显示的最新一条的 `id`。新私信超过 `pageSize` 条时只返回最新的那些，所以 `pageSize` 要写大一些，
              默认主题写 `100`。

            ## 接口调用示例

            ### 主题模板：打开会话、加载更早、轮询新私信

            ```freemarker
            <ul id="thread"></ul>
            <script nonce="${csp_nonce!''}">
              let peerId = null, earliestId = null, latestId = null;
              function render(messages, prepend) {
                const list = document.getElementById('thread');
                // 接口按时间倒序返回，显示时倒过来
                messages.slice().reverse().forEach((bean, i) => {
                  const li = document.createElement('li');
                  li.className = bean.senderId === peerId ? 'received' : 'sent';
                  li.textContent = bean.text;
                  if (prepend) list.insertBefore(li, list.children[i]); else list.appendChild(li);
                });
              }
              async function fetchMessages(extra, pageSize) {
                const data = await window.request('GET', '${api}/message?peerId=' + encodeURIComponent(peerId)
                  + extra + '&page=1&pageSize=' + pageSize);
                return data.content;
              }
              async function openThread(id) {
                peerId = String(id);
                document.getElementById('thread').innerHTML = '';
                const messages = await fetchMessages('', 20);
                if (messages.length === 0) return;
                latestId = messages[0].id;
                earliestId = messages[messages.length - 1].id;
                render(messages, false);
                await window.fetchCsrf();
                await window.request('PUT', '${api}/conversation/read', { peerId: peerId });
              }
              async function loadEarlier() {
                const messages = await fetchMessages('&beforeId=' + encodeURIComponent(earliestId), 20);
                if (messages.length === 0) return;
                earliestId = messages[messages.length - 1].id;
                render(messages, true);
              }
              async function pollNew() {
                if (!peerId || !latestId) return;
                const messages = await fetchMessages('&afterId=' + encodeURIComponent(latestId), 100);
                if (messages.length === 0) return;
                latestId = messages[0].id;
                render(messages, false);
              }
              setInterval(pollNew, 30000);
            </script>
            ```

            默认主题的“我的私信”页地址带 `?peerId=用户ID` 时直接打开与这个用户的会话，没有会话也能打开并发送第一条私信。

            ### 小程序、App

            ```js
            const peerId = '1876543210987654321';
            const res = await fetch('https://www.example.com/api/message?peerId=' + peerId + '&page=1&pageSize=20', {
              headers: { Authorization: 'Bearer ' + accessToken },
            });
            const data = await res.json();
            const messages = data.content.slice().reverse();
            messages.forEach(bean => console.log(bean.senderId === peerId ? '对方' : '我', bean.text));
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "peerId", description = "对方的用户ID。必填", required = true,
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "beforeId", description = "只取ID小于它的私信，即比它早的。加载更早的私信时写当前最早一条的ID",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "afterId", description = "只取ID大于它的私信，即比它新的。轮询新私信时写当前最新一条的ID",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少条。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public Page<Message> page(@RequestParam Long peerId, @RequestParam(required = false) Long beforeId,
                              @RequestParam(required = false) Long afterId, HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        // 私信记录只能通过本人的会话行获取，所有权在SQL层保证
        Conversation conversation = conversationService.findByUserIdAndPeerId(user.getId(), peerId);
        if (conversation == null) {
            return Page.empty();
        }
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        MessageArgs args = MessageArgs.of().conversationId(conversation.getId()).beforeId(beforeId).afterId(afterId);
        int page = Directives.getPage(params);
        int pageSize = Directives.getPageSize(params);
        return springPage(service.selectPage(args, page, pageSize));
    }

    @Operation(summary = "发私信。需登录。给另一个用户发一条私信", description = """
            给一个用户发一条私信。默认主题“我的私信”页底部的 **发送** 调用它；从好友列表或个人主页点 **发私信**
            会打开 `/settings/message?peerId=用户ID`，在那里发出第一条。

            需要登录：未登录返回 401。请求体 `{"userId": "接收人的用户ID", "text": "内容"}`。

            **谁能发给谁**：发送方或接收方任一方是管理员账号时都可以发；两个会员之间只有互为好友才能发，否则返回 403。
            以前有过私信、后来删除了好友的也不能再发。在前台注册（或用注册接口、第三方登录注册）的账号是会员，在控制台建的用户都是管理员账号。
            见[私信与通知](https://docs.ujcms.com/interaction/message-notification.html#_4-4-谁能给谁发私信)的“谁能给谁发私信”一节。

            其它错误：

            - 接收人不存在：404。
            - 发给自己、匿名用户（`"0"`）、已注销的用户：400。
            - `text` 去掉首尾的空格和换行后为空，或超过 1000 字：400。缺少 `userId`、`text`：400。

            内容按纯文本保存（去掉首尾空白，保留中间的换行），不经过敏感词检查，不需要验证码。

            发送成功后：

            - 双方第一次发私信时各自建立会话；对方的会话未读数加 1，双方会话的最后一条更新为这条的前 100 字。
            - 不另发通知，对方从[未读私信数](https://docs.ujcms.com/api-docs/get-conversation-unread-count.html)得知有新私信。
            - 返回发出的这条私信（自己一侧的副本），字段与“私信记录分页”里的相同，可以直接追加到对话里。

            ## 接口调用示例

            ### 主题模板

            ```freemarker
            <textarea id="replyText" maxlength="1000" placeholder="输入私信内容，最多1000字"></textarea>
            <button type="button" id="sendButton">发送</button>
            <script nonce="${csp_nonce!''}">
              document.getElementById('sendButton').addEventListener('click', async () => {
                const text = document.getElementById('replyText').value.trim();
                if (!text || !peerId) return;
                try {
                  await window.fetchCsrf();
                  const bean = await window.request('POST', '${api}/message', { userId: peerId, text: text });
                  latestId = bean.id;
                  document.getElementById('replyText').value = '';
                  render([bean], false);
                } catch (e) {
                  // 403：不是好友；400：内容为空或太长、对方已注销
                  window.displayAlert(e.status === 403 ? '只能给好友发私信' : (e.message || '发送失败'));
                }
              });
            </script>
            ```

            `peerId`、`latestId`、`render` 见“私信记录分页”接口的示例。

            ### 小程序、App

            ```js
            const res = await fetch('https://www.example.com/api/message', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + accessToken },
              body: JSON.stringify({ userId: '1876543210987654321', text: '你好，周末的活动还有名额吗？' }),
            });
            if (res.status === 403) {
              // 两个会员之间只有互为好友才能发私信
            } else if (res.ok) {
              const message = await res.json();
              console.log(message.id, message.created);
            } else {
              const error = await res.json();
              console.log(error.message);
            }
            ```
            """)
    @PostMapping
    public Message send(@RequestBody @Valid MessageParams params) {
        User user = Contexts.getCurrentUser();
        User receiver = validateReceiver(user, params.getUserId());
        try {
            return service.send(user, receiver, params.getText());
        } catch (DuplicateKeyException e) {
            // 并发首次互发触发会话唯一键兜底，事务已回滚，会话行已存在，重试一次即可
            return service.send(user, receiver, params.getText());
        }
    }

    @Schema(name = "MessageController.MessageParams", description = "私信发送参数")
    public static class MessageParams implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 接收用户ID
         */
        @NotNull
        @Schema(description = "接收用户ID")
        private Long userId;
        /**
         * 内容
         */
        @NotNull
        @Schema(description = "内容。去除首尾空白后不能为空，最长1000字")
        private String text;

        public Long getUserId() {
            return userId;
        }

        public void setUserId(Long userId) {
            this.userId = userId;
        }

        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }
    }
}
