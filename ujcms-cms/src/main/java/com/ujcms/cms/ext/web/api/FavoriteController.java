package com.ujcms.cms.ext.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.component.ArticleAccessGuard;
import com.ujcms.cms.core.domain.Article;
import com.ujcms.cms.core.domain.ArticleBuffer;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.ArticleBufferService;
import com.ujcms.cms.core.service.ArticleService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.ext.domain.Favorite;
import com.ujcms.cms.ext.domain.FavoriteGroup;
import com.ujcms.cms.ext.service.FavoriteGroupService;
import com.ujcms.cms.ext.service.FavoriteService;
import com.ujcms.cms.ext.service.args.FavoriteArgs;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Views;
import com.ujcms.common.web.exception.Http404Exception;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;
import static com.ujcms.common.db.MyBatis.springPage;

/**
 * 收藏 Controller
 *
 * @author PONY
 */
@Tag(name = "收藏接口", description = "会员收藏文章：我的收藏、是否已收藏、收藏、移到收藏夹和取消收藏。没有模板标签；收藏夹的新建、改名、删除见“收藏夹接口”。")
@RestController
@RequestMapping({API + "/favorite", FRONTEND_API + "/favorite"})
public class FavoriteController {
    private final ArticleService articleService;
    private final ArticleAccessGuard articleAccessGuard;
    private final ArticleBufferService bufferService;
    private final FavoriteService service;
    private final FavoriteGroupService groupService;

    public FavoriteController(ArticleService articleService, ArticleAccessGuard articleAccessGuard,
                              ArticleBufferService bufferService, FavoriteService service,
                              FavoriteGroupService groupService) {
        this.articleService = articleService;
        this.articleAccessGuard = articleAccessGuard;
        this.bufferService = bufferService;
        this.service = service;
        this.groupService = groupService;
    }

    /**
     * 组装当前用户的收藏查询条件。groupId 为 {@code null} 查询全部，为 {@code 0} 查询未分组
     */
    private static FavoriteArgs assembleArgs(Long userId, @Nullable Long groupId) {
        FavoriteArgs args = FavoriteArgs.of().userId(userId);
        if (groupId != null) {
            if (groupId == 0L) {
                args.groupIdIsNull();
            } else {
                args.groupId(groupId);
            }
        }
        return args;
    }

    /**
     * 校验收藏夹属于当前用户，并返回收藏夹ID。收藏夹不存在或不属于当前用户，抛出 404 异常
     */
    @Nullable
    private Long validateGroupId(@Nullable Long groupId, Long userId) {
        if (groupId == null) {
            return null;
        }
        FavoriteGroup group = groupService.select(groupId);
        if (group == null || !group.getUserId().equals(userId)) {
            throw new Http404Exception(FavoriteGroup.NOT_FOUND + groupId);
        }
        return groupId;
    }

    @Operation(summary = "收藏列表。需登录。当前登录用户收藏的文章", description = """
            一次取当前登录用户收藏的文章，最近收藏的在前，可以只取某个收藏夹里的或未分组的。要显示总数、分页加载，用“收藏分页”接口。

            需要登录：未登录返回 401。只能取自己的收藏。返回数组，没有收藏时为空数组 `[]`。不写 `limit` 时最多返回 1000 条。
            收藏不分站点：在任何站点收藏的文章都在里面。

            每条收藏的字段见[收藏分页](https://docs.ujcms.com/api-docs/get-favorite-page.html)接口。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "groupId", description = "收藏夹ID。不写取全部收藏；`0` 只取未分组的；写别人的收藏夹ID时取不到任何收藏",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public List<Favorite> list(@RequestParam(required = false) Long groupId, HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        FavoriteArgs args = assembleArgs(user.getId(), groupId);
        int offset = Directives.getOffset(params);
        int limit = Directives.getLimit(params);
        return service.selectList(args, offset, limit);
    }

    @Operation(summary = "收藏分页。需登录。按页取当前登录用户收藏的文章", description = """
            按页取当前登录用户收藏的文章，最近收藏的在前。默认主题会员中心“我的收藏”页（`/settings/favorite`）每页 10 条，
            上方切换 **全部**（不写 `groupId`）、**未分组**（`groupId=0`）和各个收藏夹；每条可以换收藏夹或 **取消收藏**。
            概览页的收藏数也来自这个接口（`pageSize=1`，读 `page.totalElements`）。

            需要登录：未登录返回 401。返回分页对象。`page` 从 1 算起，默认 `1`；`pageSize` 默认 `10`，最大 `1000`。

            每条收藏的字段：

            | 字段 | 说明 |
            |---|---|
            | `article` | 收藏的文章，含 `id`、`title`、`url`、`image`（标题图）、`publishDate` |
            | `articleId` | 文章ID。取消收藏、换收藏夹都用它，不用收藏ID |
            | `groupId` | 所在的收藏夹ID。未分组时没有这一项 |
            | `site` | 文章所在的站点，含 `id`、`name`、`url` |
            | `user`、`userId` | 自己 |
            | `created` | 收藏的时间 |
            | `id` | 收藏ID |

            文章被彻底删除时，对它的收藏随之删除；文章下线后收藏还在，`article.url` 打开后可能看不到文章。

            ## 接口调用示例

            ### 主题模板：某个收藏夹里的收藏

            `groupId` 来自“收藏夹列表”接口，写 `'0'` 取未分组的：

            ```freemarker
            <ul id="favorites"></ul>
            <script nonce="${csp_nonce!''}">
              async function loadFavorites(groupId, page) {
                let url = '${api}/favorite/page?page=' + page + '&pageSize=10';
                if (groupId !== null) url += '&groupId=' + encodeURIComponent(groupId);
                const data = await window.request('GET', url);
                const list = document.getElementById('favorites');
                if (page === 1) list.innerHTML = '';
                data.content.forEach(bean => {
                  const a = document.createElement('a');
                  a.href = bean.article.url;
                  a.textContent = bean.article.title;
                  const li = document.createElement('li');
                  li.appendChild(a);
                  list.appendChild(li);
                });
                return Number(data.page.totalElements);
              }
              loadFavorites(null, 1);
            </script>
            ```

            ### 小程序、App

            ```js
            const res = await fetch('https://www.example.com/api/favorite/page?page=1&pageSize=20', {
              headers: { Authorization: 'Bearer ' + accessToken },
            });
            const data = await res.json();
            data.content.forEach(bean => console.log(bean.article.title, bean.groupId || '未分组'));
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "groupId", description = "收藏夹ID。不写取全部收藏；`0` 只取未分组的；写别人的收藏夹ID时取不到任何收藏",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "page", description = "第几页，从 1 算起。默认 `1`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "pageSize", description = "每页多少条。默认 `10`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping("/page")
    public Page<Favorite> page(@RequestParam(required = false) Long groupId, HttpServletRequest request) {
        User user = Contexts.getCurrentUser();
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        FavoriteArgs args = assembleArgs(user.getId(), groupId);
        int page = Directives.getPage(params);
        int pageSize = Directives.getPageSize(params);
        return springPage(service.selectPage(args, page, pageSize));
    }

    @Operation(summary = "是否已收藏文章。收藏按钮用，未登录时为 false", description = """
            查当前登录用户是否已经收藏了某篇文章，用来显示 **收藏** 还是 **已收藏**。默认主题的文章页打开时调用。

            匿名可以调用：未登录时返回 `false`，不返回 401。文章页可能是按游客生成的静态页，模板里拿不到访客，所以要在浏览器里调用。
            缺少 `articleId` 时返回 400；文章不存在时返回 `false`。

            返回 JSON 布尔值 `true` 或 `false`。

            ## 接口调用示例

            文章页的收藏按钮，显示收藏人数。`article.favorites` 是生成页面时的收藏次数，收藏、取消收藏后用接口返回的次数更新：

            ```freemarker
            <button type="button" id="favoriteButton">收藏 <span id="favoriteCount">${article.favorites?c}</span></button>
            <script nonce="${csp_nonce!''}">
              let favorited = false;
              const favoriteButton = document.getElementById('favoriteButton');
              function showFavorite() { favoriteButton.classList.toggle('active', favorited); }
              window.request('GET', '${api}/favorite/exists?articleId=${article.id?c}')
                .then(result => { favorited = result === true; showFavorite(); })
                .catch(() => {});
              favoriteButton.addEventListener('click', async () => {
                if (!(await window.currentMember())) { window.displayAlert('请登录后收藏！'); return; }
                try {
                  await window.fetchCsrf();
                  const total = favorited
                    ? await window.request('DELETE', '${api}/favorite?articleId=${article.id?c}')
                    : await window.request('POST', '${api}/favorite', { articleId: '${article.id?c}' });
                  favorited = !favorited;
                  showFavorite();
                  document.getElementById('favoriteCount').textContent = String(total);
                  window.displaySuccess(favorited ? '收藏成功！' : '已取消收藏！');
                } catch (e) { window.displayAlert(e.message || '操作失败'); }
              });
            </script>
            ```
            """)
    @GetMapping("/exists")
    public boolean exists(@Parameter(description = "文章ID。必填") @RequestParam Long articleId) {
        User user = Contexts.findCurrentUser();
        if (user == null) {
            return false;
        }
        return service.findByArticleIdAndUserId(articleId, user.getId()) != null;
    }

    @Operation(summary = "收藏文章。需登录。收藏一篇文章，返回收藏次数", description = """
            收藏一篇文章，可以同时放进一个收藏夹。默认主题文章页的 **收藏** 按钮调用它，新收藏放在“未分组”。

            需要登录：未登录返回 401。请求体 `{"articleId": "文章ID", "groupId": "收藏夹ID"}`，`groupId` 可以不写（未分组）。

            - 文章不存在：404。文章要读得到，规则与打开文章页相同：未发布（草稿、待审核、已下线、回收站里）的返回 404，
              没有文章所在栏目的浏览权限时返回 403。
            - `groupId` 不存在或不是自己的收藏夹：404。
            - 已经收藏过：不报错，不重复计数，也不改变它所在的收藏夹（`groupId` 被忽略）。换收藏夹用“移动收藏”接口。

            返回这篇文章现在的总收藏次数，是 JSON 数字（如 `12`），不是字符串，可以直接更新页面上的收藏人数。
            同一个数也在文章的 `favorites` 里（模板里的 `article.favorites`、文章统计接口 `/api/article/buffer/{id}` 返回的 `favorites`），
            收藏后立即生效。

            ## 接口调用示例

            文章页的收藏、取消收藏按钮见“是否已收藏文章”接口的示例。

            ### 收藏到指定的收藏夹

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function favoriteTo(groupId) {
                await window.fetchCsrf();
                const total = await window.request('POST', '${api}/favorite', { articleId: '${article.id?c}', groupId: groupId });
                window.displaySuccess('收藏成功！共 ' + total + ' 人收藏');
              }
            </script>
            ```

            ### 小程序、App

            ```js
            const res = await fetch('https://www.example.com/api/favorite', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + accessToken },
              body: JSON.stringify({ articleId: '1876543210987654321' }),
            });
            const total = await res.json();
            ```
            """)
    @ApiResponses(value = {@ApiResponse(description = "文章现在的总收藏次数（数字）")})
    @PostMapping
    public int create(@RequestBody @Valid FavoriteParams params) {
        User user = Contexts.getCurrentUser();
        Article article = articleService.select(params.getArticleId());
        if (article == null) {
            throw new Http404Exception(Article.NOT_FOUND + params.getArticleId());
        }
        // 与阅读文章同一道判定：读不到的文章不能收藏，否则“我的收藏”会列出它的标题
        articleAccessGuard.check(article, user, false);
        if (service.findByArticleIdAndUserId(article.getId(), user.getId()) == null) {
            Favorite bean = new Favorite();
            bean.setSiteId(article.getSiteId());
            bean.setArticleId(article.getId());
            bean.setGroupId(validateGroupId(params.getGroupId(), user.getId()));
            try {
                service.insert(bean, user.getId());
            } catch (DuplicateKeyException e) {
                // 并发重复收藏。唯一索引兜底，事务已回滚，视为已收藏即可
            }
        }
        return getFavorites(article.getId());
    }

    @Operation(summary = "移动收藏。需登录。把一条收藏放进收藏夹或移出", description = """
            把一条收藏放进另一个收藏夹，或者移回“未分组”。默认主题“我的收藏”页每条右侧的下拉框调用它。

            需要登录：未登录返回 401。请求体 `{"articleId": "文章ID", "groupId": "收藏夹ID"}`：

            - 按文章ID找自己的收藏，没有收藏这篇文章时返回 404。
            - `groupId` 不写或为 `null` 时移回未分组；不存在或不是自己的收藏夹时返回 404。

            成功时返回 `status` 为 `0` 的响应对象。

            ## 接口调用示例

            `bean` 是从“收藏分页”接口取到的一条收藏，`groupId` 为 `null` 时移回未分组：

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function moveFavorite(bean, groupId) {
                try {
                  await window.fetchCsrf();
                  await window.request('PUT', '${api}/favorite', { articleId: bean.article.id, groupId: groupId });
                  window.displaySuccess('移动成功！');
                } catch (e) { window.displayAlert(e.message || '移动失败'); }
              }
            </script>
            ```
            """)
    @PutMapping
    public ResponseEntity<Responses.Body> move(@RequestBody @Valid FavoriteParams params) {
        User user = Contexts.getCurrentUser();
        Favorite bean = service.findByArticleIdAndUserId(params.getArticleId(), user.getId());
        if (bean == null) {
            throw new Http404Exception(Favorite.NOT_FOUND + "articleId=" + params.getArticleId());
        }
        service.updateGroupId(bean.getId(), validateGroupId(params.getGroupId(), user.getId()));
        return Responses.ok();
    }

    @Operation(summary = "取消收藏。需登录。取消收藏一篇文章，返回收藏次数", description = """
            取消收藏一篇文章。默认主题文章页的 **已收藏** 按钮和“我的收藏”页的 **取消收藏** 调用它。

            需要登录：未登录返回 401。参数 `articleId` 在地址里，缺少时返回 400。没有收藏这篇文章时什么也不做，不报错。

            返回这篇文章现在的总收藏次数，JSON 数字（如 `11`）；文章不存在时返回 `0`。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function removeFavorite(articleId) {
                try {
                  await window.fetchCsrf();
                  await window.request('DELETE', '${api}/favorite?articleId=' + encodeURIComponent(articleId));
                  window.displaySuccess('已取消收藏！');
                } catch (e) { window.displayAlert(e.message || '操作失败'); }
              }
            </script>
            ```

            ```js
            const res = await fetch('https://www.example.com/api/favorite?articleId=1876543210987654321', {
              method: 'DELETE',
              headers: { Authorization: 'Bearer ' + accessToken },
            });
            const total = await res.json();
            ```
            """)
    @ApiResponses(value = {@ApiResponse(description = "文章现在的总收藏次数（数字）")})
    @DeleteMapping
    public int remove(@Parameter(description = "文章ID。必填") @RequestParam Long articleId) {
        User user = Contexts.getCurrentUser();
        Favorite bean = service.findByArticleIdAndUserId(articleId, user.getId());
        if (bean != null) {
            service.delete(bean.getId());
        }
        return getFavorites(articleId);
    }

    private int getFavorites(Long articleId) {
        return Optional.ofNullable(bufferService.select(articleId)).map(ArticleBuffer::getFavorites).orElse(0);
    }

    @Schema(name = "FavoriteController.FavoriteParams", description = "收藏参数")
    public static class FavoriteParams implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 文章ID
         */
        @NotNull
        @Schema(description = "文章ID")
        private Long articleId = 0L;

        /**
         * 收藏夹ID。不传或传 {@code null} 为不属于任何收藏夹
         */
        @Nullable
        @Schema(description = "收藏夹ID。不传为不属于任何收藏夹")
        private Long groupId;

        public Long getArticleId() {
            return articleId;
        }

        public void setArticleId(Long articleId) {
            this.articleId = articleId;
        }

        @Nullable
        public Long getGroupId() {
            return groupId;
        }

        public void setGroupId(@Nullable Long groupId) {
            this.groupId = groupId;
        }
    }
}
