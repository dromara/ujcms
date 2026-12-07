package com.ujcms.cms.ext.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.component.ArticleAccessGuard;
import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.Channel;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.ArticleService;
import com.ujcms.cms.core.service.ChannelService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.ext.domain.Follow;
import com.ujcms.cms.ext.service.FollowService;
import com.ujcms.cms.ext.service.args.FollowArgs;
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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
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
 * 关注 Controller
 *
 * @author PONY
 */
@Tag(name = "关注接口", description = "关注文章、栏目和用户：我的关注、我的粉丝、是否已关注、与某个用户的关注关系、粉丝数与关注数，以及关注和取消关注。没有模板标签；关注后会收到相应的通知，见“通知接口”。")
@RestController
@RequestMapping({API + "/follow", FRONTEND_API + "/follow"})
public class FollowController {
    private final ArticleService articleService;
    private final ArticleAccessGuard articleAccessGuard;
    private final ChannelService channelService;
    private final UserService userService;
    private final FollowService service;

    public FollowController(ArticleService articleService, ArticleAccessGuard articleAccessGuard,
                            ChannelService channelService, UserService userService, FollowService service) {
        this.articleService = articleService;
        this.articleAccessGuard = articleAccessGuard;
        this.channelService = channelService;
        this.userService = userService;
        this.service = service;
    }

    /**
     * 校验文章ID、栏目ID、被关注用户ID三个参数有且仅有一个
     */
    private static void validateTargetParams(@Nullable Long articleId, @Nullable Long channelId,
                                             @Nullable Long toUserId) {
        int count = 0;
        if (articleId != null) {
            count++;
        }
        if (channelId != null) {
            count++;
        }
        if (toUserId != null) {
            count++;
        }
        if (count != 1) {
            throw new Http400Exception("Exactly one of 'articleId', 'channelId' and 'toUserId' is required");
        }
    }

    @Operation(summary = "关注列表。需登录。当前登录用户关注的文章、栏目和用户", description = """
            一次取当前登录用户关注的文章、栏目和用户，最近关注的在前，可以用 `type` 只取一类。要显示总数、分页加载，用“关注分页”接口。

            需要登录：未登录返回 401。只能取自己的关注。返回数组，没有关注时为空数组 `[]`。不写 `limit` 时最多返回 1000 条。
            关注不分站点：在任何站点关注的都在里面。

            每条关注的字段见[关注分页](https://docs.ujcms.com/api-docs/get-follow-page.html)接口。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "type", description = "关注的类型，只能写一个值。`1` 文章、`2` 栏目、`3` 用户。不写取全部",
            schema = @Schema(type = "integer", format = "int16"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public List<Follow> list(@RequestParam(required = false) Short type, HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        // userId 强制为当前用户，不接受任意查询参数
        FollowArgs args = FollowArgs.of().userId(user.getId()).type(type);
        int offset = Directives.getOffset(params);
        int limit = Directives.getLimit(params);
        return service.selectList(args, offset, limit);
    }

    @Operation(summary = "关注分页。需登录。按页取当前登录用户的关注", description = """
            按页取当前登录用户关注的文章、栏目和用户，最近关注的在前。默认主题会员中心“我的关注”页（`/settings/follow`）分
            **文章**、**栏目**、**用户** 三个页签，分别用 `type=1`、`2`、`3` 取，每页 10 条，每行有 **取消关注**；
            第四个页签 **粉丝** 用“粉丝分页”接口。概览页的关注数也来自这个接口（`pageSize=1`，读 `page.totalElements`）。

            需要登录：未登录返回 401。返回分页对象。`page` 从 1 算起，默认 `1`；`pageSize` 默认 `10`，最大 `1000`。

            每条关注的字段：

            | 字段 | 说明 |
            |---|---|
            | `type` | 类型：`1` 文章、`2` 栏目、`3` 用户 |
            | `article` | 关注的文章，含 `id`、`title`、`url`、`image`、`publishDate`。只有 `type` 为 `1` 时有 |
            | `channel` | 关注的栏目，含 `id`、`name`、`url`。只有 `type` 为 `2` 时有 |
            | `toUser` | 关注的用户，含 `id`、`username`、`nickname`、`avatar`、`smallAvatar`。只有 `type` 为 `3` 时有 |
            | `articleId`、`channelId`、`toUserId` | 关注对象的ID，与上面三项对应 |
            | `user`、`userId` | 自己 |
            | `siteId` | 文章、栏目所在的站点。关注用户时没有 |
            | `created` | 关注的时间 |

            文章被彻底删除、栏目被删除时，对它们的关注随之删除。

            ## 接口调用示例

            ### 主题模板：关注的栏目，带取消关注

            ```freemarker
            <ul id="followedChannels"></ul>
            <script nonce="${csp_nonce!''}">
              async function loadFollowedChannels() {
                const data = await window.request('GET', '${api}/follow/page?type=2&page=1&pageSize=10');
                const list = document.getElementById('followedChannels');
                list.innerHTML = '';
                data.content.forEach(bean => {
                  const li = document.createElement('li');
                  const a = document.createElement('a');
                  a.href = bean.channel.url;
                  a.textContent = bean.channel.name;
                  const button = document.createElement('button');
                  button.textContent = '取消关注';
                  button.addEventListener('click', async () => {
                    await window.fetchCsrf();
                    await window.request('DELETE', '${api}/follow?channelId=' + encodeURIComponent(bean.channel.id));
                    loadFollowedChannels();
                  });
                  li.append(a, button);
                  list.appendChild(li);
                });
              }
              loadFollowedChannels();
            </script>
            ```

            ### 小程序、App

            ```js
            const res = await fetch('https://www.example.com/api/follow/page?type=1&page=1&pageSize=20', {
              headers: { Authorization: 'Bearer ' + accessToken },
            });
            const data = await res.json();
            data.content.forEach(bean => console.log(bean.article.title, bean.article.url));
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "type", description = "关注的类型，只能写一个值。`1` 文章、`2` 栏目、`3` 用户。不写取全部",
            schema = @Schema(type = "integer", format = "int16"))
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少条。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/page")
    public Page<Follow> page(@RequestParam(required = false) Short type, HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        FollowArgs args = FollowArgs.of().userId(user.getId()).type(type);
        int page = Directives.getPage(params);
        int pageSize = Directives.getPageSize(params);
        return springPage(service.selectPage(args, page, pageSize));
    }

    @Operation(summary = "粉丝分页。需登录。按页取关注了自己的用户", description = """
            按页取关注了当前登录用户的人（粉丝），最近关注的在前。默认主题“我的关注”页的 **粉丝** 页签用它，每页 10 个；
            粉丝没有取消按钮，要回关就到对方的个人主页点 **关注**，或者调用“关注”接口传 `toUserId`。

            需要登录：未登录返回 401。只能取自己的粉丝。返回分页对象，每一项是一条关注记录：`user`（含 `id`、`username`、`nickname`、
            `avatar`、`smallAvatar`）、`userId` 是**粉丝**，`toUser`、`toUserId` 是自己，`type` 为 `3`，`created` 是他关注的时间。
            `page` 从 1 算起，默认 `1`；`pageSize` 默认 `10`，最大 `1000`。

            只要粉丝数用“粉丝数与关注数”接口，它不需要登录。

            ## 接口调用示例

            ```freemarker
            <ul id="followers"></ul>
            <script nonce="${csp_nonce!''}">
              window.request('GET', '${api}/follow/followers/page?page=1&pageSize=10').then(data => {
                const list = document.getElementById('followers');
                data.content.forEach(bean => {
                  const a = document.createElement('a');
                  a.href = '${def}/users/' + bean.user.id;
                  a.textContent = bean.user.nickname || bean.user.username;
                  const li = document.createElement('li');
                  li.appendChild(a);
                  list.appendChild(li);
                });
              });
            </script>
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少个。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/followers/page")
    public Page<Follow> followerPage(HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        // toUserId 强制为当前用户，反向查询关注我的行
        FollowArgs args = FollowArgs.of().toUserId(user.getId()).type(Follow.TYPE_USER);
        int page = Directives.getPage(params);
        int pageSize = Directives.getPageSize(params);
        return springPage(service.selectPage(args, page, pageSize));
    }

    @Operation(summary = "粉丝列表。需登录。关注了自己的用户", description = """
            一次取关注了当前登录用户的人（粉丝），最近关注的在前。要显示总数、分页加载，用“粉丝分页”接口。

            需要登录：未登录返回 401。返回数组，没有粉丝时为空数组 `[]`。不写 `limit` 时最多返回 1000 个。
            每一项里 `user`、`userId` 是**粉丝**，`toUser`、`toUserId` 是自己，其它字段见“粉丝分页”接口。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少个，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少个。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/followers")
    public List<Follow> followers(HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        FollowArgs args = FollowArgs.of().toUserId(user.getId()).type(Follow.TYPE_USER);
        int offset = Directives.getOffset(params);
        int limit = Directives.getLimit(params);
        return service.selectList(args, offset, limit);
    }

    @Operation(summary = "是否已关注文章或栏目。关注按钮用，未登录时为 false", description = """
            查当前登录用户是否已经关注了某篇文章或某个栏目，用来显示 **关注** 还是 **已关注**。默认主题的文章页（标题下方的 **关注**）
            和栏目页（面包屑旁的 **关注栏目**）打开时调用。关注用户用“关注关系”接口。

            匿名可以调用：未登录时返回 `false`，不返回 401。文章页、栏目页可能是按游客生成的静态页，模板里拿不到访客，
            所以要在浏览器里调用。`articleId`、`channelId` 必须写一个且只能写一个，否则返回 400（未登录时同样检查）。

            返回 JSON 布尔值 `true` 或 `false`。文章、栏目不存在时返回 `false`。

            ## 接口调用示例

            ### 文章页的关注按钮

            ```freemarker
            <button type="button" id="followArticle">关注</button>
            <script nonce="${csp_nonce!''}">
              const followButton = document.getElementById('followArticle');
              let followed = false;
              function showFollow() { followButton.textContent = followed ? '已关注' : '关注'; }
              window.request('GET', '${api}/follow/exists?articleId=${article.id?c}')
                .then(result => { followed = result === true; showFollow(); })
                .catch(() => {});
              followButton.addEventListener('click', async () => {
                if (!(await window.currentMember())) { window.displayAlert('请登录后关注！'); return; }
                try {
                  await window.fetchCsrf();
                  if (followed) await window.request('DELETE', '${api}/follow?articleId=${article.id?c}');
                  else await window.request('POST', '${api}/follow', { articleId: '${article.id?c}' });
                  followed = !followed;
                  showFollow();
                } catch (e) { window.displayAlert(e.message || '操作失败'); }
              });
            </script>
            ```

            栏目页把 `articleId=${article.id?c}` 换成 `channelId=${channel.id?c}`，请求体换成 `{ channelId: '${channel.id?c}' }`。
            """)
    @GetMapping("/exists")
    public boolean exists(@Parameter(description = "文章ID。与 `channelId` 写且只写一个") @RequestParam(required = false) Long articleId,
                          @Parameter(description = "栏目ID。与 `articleId` 写且只写一个") @RequestParam(required = false) Long channelId) {
        validateTargetParams(articleId, channelId, null);
        User user = Contexts.findCurrentUser();
        if (user == null) {
            return false;
        }
        if (articleId != null) {
            return service.findByArticleIdAndUserId(articleId, user.getId()) != null;
        }
        return service.findByChannelIdAndUserId(channelId, user.getId()) != null;
    }

    @Operation(summary = "关注关系。个人主页的关注按钮用，未登录时为 none", description = """
            查当前登录用户是否关注了某个用户，用来决定个人主页上显示 **关注** 还是 **已关注**。默认主题的个人主页
            （`/users/{用户ID}`，模板 `mem_user`）打开时调用，关注、取消关注后再调用一次刷新按钮。

            匿名可以调用：未登录时返回 `none`，不返回 401。缺少 `toUserId` 时返回 400；用户不存在时返回 `none`。

            返回值是**纯文本**，不是 JSON，没有引号。用 `response.text()` 读取；默认主题的 `window.request()` 解析 JSON 失败时直接返回文本，
            可以照常使用。

            | 返回值 | 含义 |
            |---|---|
            | `none` | 没有关注；未登录 |
            | `following` | 已关注 |
            | `self` | 对方就是自己，不显示关注按钮 |

            只表示自己是否关注对方，不表示对方是否关注了自己。对方是否是自己的粉丝，查“粉丝分页”接口。

            ## 接口调用示例

            `targetUser` 是个人主页的主人：

            ```freemarker
            <button type="button" id="followUser" hidden></button>
            <script nonce="${csp_nonce!''}">
              const followUserButton = document.getElementById('followUser');
              let relation = '';
              async function loadRelation() {
                relation = await window.request('GET', '${api}/follow/relation?toUserId=${targetUser.id?c}');
                followUserButton.textContent = relation === 'following' ? '已关注' : '关注';
                followUserButton.hidden = relation === 'self';
              }
              followUserButton.addEventListener('click', async () => {
                if (!(await window.currentMember())) { window.displayAlert('请登录后操作！'); return; }
                try {
                  await window.fetchCsrf();
                  if (relation === 'following') {
                    await window.request('DELETE', '${api}/follow?toUserId=${targetUser.id?c}');
                  } else {
                    await window.request('POST', '${api}/follow', { toUserId: '${targetUser.id?c}' });
                  }
                  loadRelation();
                } catch (e) { window.displayAlert(e.message || '操作失败'); }
              });
              loadRelation().catch(() => {});
            </script>
            ```
            """)
    @GetMapping("/relation")
    public String relation(@Parameter(description = "对方的用户ID。必填") @RequestParam Long toUserId) {
        User user = Contexts.findCurrentUser();
        if (user == null) {
            return FollowService.RELATION_NONE;
        }
        return service.relation(user.getId(), toUserId);
    }

    @Operation(summary = "粉丝数与关注数。个人主页显示用", description = """
            取一个用户的粉丝数和关注数，默认主题个人主页的名字下方显示“粉丝 N · 关注 N”。

            匿名可以调用，任何用户的都能取。返回 `{"followers": "12", "following": "3"}`：

            - `followers`：粉丝数，关注了这个用户的人数；
            - `following`：关注数，这个用户关注的**用户**数，不含他关注的文章、栏目。

            两个数都是字符串，要计算时用 `Number()` 转换。用户不存在时都是 `"0"`。缺少 `userId` 时返回 400。

            ## 接口调用示例

            ```freemarker
            <span id="userStat"></span>
            <script nonce="${csp_nonce!''}">
              window.request('GET', '${api}/follow/user-stat?userId=${targetUser.id?c}')
                .then(stat => {
                  document.getElementById('userStat').textContent = '粉丝 ' + stat.followers + ' · 关注 ' + stat.following;
                })
                .catch(() => {});
            </script>
            ```
            """)
    @GetMapping("/user-stat")
    public UserStat userStat(@Parameter(description = "用户ID。必填") @RequestParam Long userId) {
        return new UserStat(service.countFollowers(userId), service.countFollowing(userId));
    }

    @Operation(summary = "关注。需登录。关注一篇文章、一个栏目或一个用户", description = """
            关注一篇文章、一个栏目或一个用户。默认主题文章页的 **关注**、栏目页的 **关注栏目**、个人主页的 **关注** 调用它。
            关注之后会收到通知：

            | 关注对象 | 之后收到的通知 |
            |---|---|
            | 文章 | 这篇文章有新评论审核通过（关注文章新评论） |
            | 栏目 | 这个栏目里有文章第一次发布（关注栏目新文章）。只看栏目本身，不含下级栏目 |
            | 用户 | 他创建的文章第一次发布（关注用户新文章）。被关注的人立即收到一条“新粉丝”通知 |

            需要登录：未登录返回 401。请求体是下面三项之一，写且只写一项，否则返回 400：

            - `{"articleId": "文章ID"}`
            - `{"channelId": "栏目ID"}`
            - `{"toUserId": "用户ID"}`

            错误与特殊情况：

            - 文章、栏目、用户不存在：404。
            - 文章要读得到，规则与打开文章页相同：未发布（草稿、待审核、已下线、回收站里）的返回 404，
              没有文章所在栏目的浏览权限时返回 403。
            - 关注自己、匿名用户（`"0"`）：400。
            - 已经关注过：直接返回成功，不重复记录，被关注的人也不会再收到“新粉丝”通知。

            栏目只检查是否存在，不检查浏览权限；用户不检查是否已注销。关注不分站点，可以关注任何站点的文章、栏目。
            成功时返回 `status` 为 `0` 的响应对象。通知的规则见[私信与通知](https://docs.ujcms.com/interaction/message-notification.html#_2-2-通知类型)的“通知类型”一节。

            ## 接口调用示例

            ### 栏目页的关注栏目

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function followChannel() {
                if (!(await window.currentMember())) { window.displayAlert('请登录后关注！'); return; }
                try {
                  await window.fetchCsrf();
                  await window.request('POST', '${api}/follow', { channelId: '${channel.id?c}' });
                  window.displaySuccess('关注成功！');
                } catch (e) { window.displayAlert(e.message || '操作失败'); }
              }
            </script>
            ```

            文章页、个人主页的写法见“是否已关注文章或栏目”“关注关系”接口的示例。

            ### 小程序、App

            ```js
            await fetch('https://www.example.com/api/follow', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + accessToken },
              body: JSON.stringify({ toUserId: '1876543210987654321' }),
            });
            ```
            """)
    @PostMapping
    public ResponseEntity<Responses.Body> create(@RequestBody @Valid FollowParams params) {
        User user = Contexts.getCurrentUser();
        validateTargetParams(params.getArticleId(), params.getChannelId(), params.getToUserId());
        Follow bean = new Follow();
        if (params.getArticleId() != null) {
            Article article = articleService.select(params.getArticleId());
            if (article == null) {
                throw new Http404Exception(Article.NOT_FOUND + params.getArticleId());
            }
            // 与阅读文章同一道判定：读不到的文章不能关注，否则“我的关注”会列出它的标题
            articleAccessGuard.check(article, user, false);
            if (service.findByArticleIdAndUserId(article.getId(), user.getId()) != null) {
                return Responses.ok();
            }
            bean.setType(Follow.TYPE_ARTICLE);
            bean.setArticleId(article.getId());
            // 站点ID取自关注目标，而非当前请求解析的站点
            bean.setSiteId(article.getSiteId());
        } else if (params.getChannelId() != null) {
            Channel channel = channelService.select(params.getChannelId());
            if (channel == null) {
                throw new Http404Exception(Channel.NOT_FOUND + params.getChannelId());
            }
            if (service.findByChannelIdAndUserId(channel.getId(), user.getId()) != null) {
                return Responses.ok();
            }
            bean.setType(Follow.TYPE_CHANNEL);
            bean.setChannelId(channel.getId());
            bean.setSiteId(channel.getSiteId());
        } else {
            Long toUserId = params.getToUserId();
            if (User.ANONYMOUS_ID.equals(toUserId)) {
                throw new Http400Exception("Cannot follow anonymous user");
            }
            if (user.getId().equals(toUserId)) {
                throw new Http400Exception("Cannot follow yourself");
            }
            User toUser = userService.select(toUserId);
            if (toUser == null) {
                throw new Http404Exception(User.NOT_FOUND + toUserId);
            }
            if (service.findByToUserIdAndUserId(toUserId, user.getId()) != null) {
                return Responses.ok();
            }
            bean.setType(Follow.TYPE_USER);
            bean.setToUserId(toUserId);
            // 用户关注与站点无关，siteId 保持 null
        }
        try {
            service.insert(bean, user.getId());
        } catch (DuplicateKeyException e) {
            // 并发重复关注。唯一索引兜底，事务已回滚，视为已关注即可
        }
        return Responses.ok();
    }

    @Operation(summary = "取消关注。需登录。取消关注文章、栏目或用户", description = """
            取消关注一篇文章、一个栏目或一个用户。默认主题文章页、栏目页、个人主页的 **已关注** 按钮，以及“我的关注”页的
            **取消关注** 调用它。

            需要登录：未登录返回 401。参数在地址里：`articleId`、`channelId`、`toUserId` 写且只写一个，否则返回 400。
            没有关注时什么也不做，不报错。取消关注不通知对方。成功时返回 `status` 为 `0` 的响应对象。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function unfollowArticle() {
                try {
                  await window.fetchCsrf();
                  await window.request('DELETE', '${api}/follow?articleId=${article.id?c}');
                  window.displaySuccess('已取消关注！');
                } catch (e) { window.displayAlert(e.message || '操作失败'); }
              }
            </script>
            ```

            ```js
            await fetch('https://www.example.com/api/follow?toUserId=1876543210987654321', {
              method: 'DELETE',
              headers: { Authorization: 'Bearer ' + accessToken },
            });
            ```
            """)
    @DeleteMapping
    public ResponseEntity<Responses.Body> remove(
            @Parameter(description = "文章ID。与 `channelId`、`toUserId` 写且只写一个") @RequestParam(required = false) Long articleId,
            @Parameter(description = "栏目ID。与 `articleId`、`toUserId` 写且只写一个") @RequestParam(required = false) Long channelId,
            @Parameter(description = "被关注的用户ID。与 `articleId`、`channelId` 写且只写一个") @RequestParam(required = false) Long toUserId) {
        User user = Contexts.getCurrentUser();
        validateTargetParams(articleId, channelId, toUserId);
        Follow bean;
        if (articleId != null) {
            bean = service.findByArticleIdAndUserId(articleId, user.getId());
        } else if (channelId != null) {
            bean = service.findByChannelIdAndUserId(channelId, user.getId());
        } else {
            bean = service.findByToUserIdAndUserId(toUserId, user.getId());
        }
        if (bean != null) {
            service.delete(bean.getId());
        }
        return Responses.ok();
    }

    @Schema(name = "FollowController.FollowParams", description = "关注参数")
    public static class FollowParams implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 文章ID。与栏目ID、被关注用户ID有且仅有一个
         */
        @Nullable
        @Schema(description = "文章ID。与栏目ID、被关注用户ID有且仅有一个")
        private Long articleId;

        /**
         * 栏目ID。与文章ID、被关注用户ID有且仅有一个
         */
        @Nullable
        @Schema(description = "栏目ID。与文章ID、被关注用户ID有且仅有一个")
        private Long channelId;

        /**
         * 被关注用户ID。与文章ID、栏目ID有且仅有一个
         */
        @Nullable
        @Schema(description = "被关注用户ID。与文章ID、栏目ID有且仅有一个")
        private Long toUserId;

        @Nullable
        public Long getArticleId() {
            return articleId;
        }

        public void setArticleId(@Nullable Long articleId) {
            this.articleId = articleId;
        }

        @Nullable
        public Long getChannelId() {
            return channelId;
        }

        public void setChannelId(@Nullable Long channelId) {
            this.channelId = channelId;
        }

        @Nullable
        public Long getToUserId() {
            return toUserId;
        }

        public void setToUserId(@Nullable Long toUserId) {
            this.toUserId = toUserId;
        }
    }

    /**
     * 用户关注统计（公开）
     *
     * @param followers 粉丝数
     * @param following 关注数
     */
    public record UserStat(@Schema(description = "粉丝数：关注这个用户的人数") long followers,
                           @Schema(description = "关注数：这个用户关注的用户数，不含关注的文章和栏目") long following) {
    }
}
