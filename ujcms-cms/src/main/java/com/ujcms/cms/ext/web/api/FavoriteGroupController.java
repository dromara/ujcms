package com.ujcms.cms.ext.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.ext.domain.FavoriteGroup;
import com.ujcms.cms.ext.service.FavoriteGroupService;
import com.ujcms.cms.ext.service.args.FavoriteGroupArgs;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Views;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http404Exception;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.apache.commons.lang3.StringUtils;
import org.hibernate.validator.constraints.Length;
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

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 收藏夹 Controller
 *
 * @author PONY
 */
@Tag(name = "收藏夹接口", description = "会员给收藏分组用的收藏夹：列出、新建、改名和删除。没有模板标签；把收藏放进收藏夹、按收藏夹取收藏见“收藏接口”。")
@RestController
@RequestMapping({API + "/favorite-group", FRONTEND_API + "/favorite-group"})
public class FavoriteGroupController {
    private final FavoriteGroupService service;

    public FavoriteGroupController(FavoriteGroupService service) {
        this.service = service;
    }

    @Operation(summary = "收藏夹列表。需登录。当前登录用户的全部收藏夹", description = """
            取当前登录用户的全部收藏夹，按新建的先后排列（先建的在前），不分页。默认主题“我的收藏”页把它们排在 **全部**、**未分组** 后面作为页签，
            “换收藏夹”的下拉框也用这份列表。

            需要登录：未登录返回 401。只能取自己的收藏夹。返回数组，没有收藏夹时为空数组 `[]`。
            每个收藏夹有 `id`、`name`（名称）、`userId`、`created`（新建的时间），不含收藏的条数；
            要条数时用[收藏分页](https://docs.ujcms.com/api-docs/get-favorite-page.html)接口传 `groupId` 和 `pageSize=1`，读 `page.totalElements`。

            “未分组”不是一个收藏夹，不在这个列表里，按收藏夹取收藏时用 `groupId=0` 表示它。

            ## 接口调用示例

            ```freemarker
            <select id="groupSelect">
              <option value="">全部</option>
              <option value="0">未分组</option>
            </select>
            <script nonce="${csp_nonce!''}">
              window.request('GET', '${api}/favorite-group').then(groups => {
                const select = document.getElementById('groupSelect');
                (groups || []).forEach(group => select.add(new Option(group.name, group.id)));
              });
            </script>
            ```
            """)
    @JsonView(Views.List.class)
    @GetMapping
    public List<FavoriteGroup> list() {
        User user = Contexts.getCurrentUser();
        return service.selectList(FavoriteGroupArgs.of().userId(user.getId()));
    }

    @Operation(summary = "新建收藏夹。需登录。新建一个收藏夹", description = """
            为当前登录用户新建一个收藏夹，对应默认主题“我的收藏”页的 **新建收藏夹**。

            需要登录：未登录返回 401。请求体 `{"name": "名称"}`：

            - 名称去掉首尾空格后保存。为空或只有空格时返回 400；超过 100 个字符时返回 400。
            - 名称可以重复，收藏夹的个数不限。

            成功时返回 `status` 为 `0` 的响应对象，**不返回新收藏夹的ID**：要用新收藏夹时，再调用“收藏夹列表”接口取，
            它排在列表的最后。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function createGroup() {
                const name = prompt('收藏夹名称');
                if (!name || !name.trim()) return;
                try {
                  await window.fetchCsrf();
                  await window.request('POST', '${api}/favorite-group', { name: name.trim() });
                  const groups = await window.request('GET', '${api}/favorite-group');
                  const created = groups[groups.length - 1];
                  window.displaySuccess('已创建收藏夹：' + created.name);
                } catch (e) { window.displayAlert(e.message || '创建失败'); }
              }
            </script>
            ```

            ```js
            await fetch('https://www.example.com/api/favorite-group', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + accessToken },
              body: JSON.stringify({ name: '稍后阅读' }),
            });
            ```
            """)
    @PostMapping
    public ResponseEntity<Responses.Body> create(@RequestBody @Valid FavoriteGroupParams params) {
        User user = Contexts.getCurrentUser();
        if (StringUtils.isBlank(params.getName())) {
            throw new Http400Exception("FavoriteGroup name is required.");
        }
        FavoriteGroup bean = new FavoriteGroup();
        bean.setName(params.getName().trim());
        service.insert(bean, user.getId());
        return Responses.ok();
    }

    @Operation(summary = "收藏夹改名。需登录。修改自己的收藏夹名称", description = """
            修改当前登录用户的一个收藏夹的名称，对应默认主题“我的收藏”页选中收藏夹后的 **重命名**。

            需要登录：未登录返回 401。请求体 `{"id": "收藏夹ID", "name": "新名称"}`：

            - 缺少 `id`，名称为空或超过 100 个字符：400。名称去掉首尾空格后保存。
            - 收藏夹不存在，或不是自己的：404。

            只改名称，不影响里面的收藏。成功时返回 `status` 为 `0` 的响应对象。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function renameGroup(group) {
                const name = prompt('收藏夹名称', group.name);
                if (!name || !name.trim()) return;
                try {
                  await window.fetchCsrf();
                  await window.request('PUT', '${api}/favorite-group', { id: group.id, name: name.trim() });
                  window.displaySuccess('修改成功！');
                } catch (e) { window.displayAlert(e.message || '修改失败'); }
              }
            </script>
            ```
            """)
    @PutMapping
    public ResponseEntity<Responses.Body> update(@RequestBody @Valid FavoriteGroupParams params) {
        User user = Contexts.getCurrentUser();
        Long id = params.getId();
        if (id == null) {
            throw new Http400Exception("FavoriteGroup id is required.");
        }
        if (StringUtils.isBlank(params.getName())) {
            throw new Http400Exception("FavoriteGroup name is required.");
        }
        FavoriteGroup bean = service.select(id);
        if (bean == null || !bean.getUserId().equals(user.getId())) {
            throw new Http404Exception(FavoriteGroup.NOT_FOUND + id);
        }
        bean.setName(params.getName().trim());
        service.update(bean);
        return Responses.ok();
    }

    @Operation(summary = "删除收藏夹。需登录。删除自己的收藏夹，收藏移到未分组", description = """
            删除当前登录用户的一个收藏夹，对应默认主题“我的收藏”页选中收藏夹后的 **删除收藏夹**。
            收藏夹里的收藏不会取消，全部移到“未分组”。

            需要登录：未登录返回 401。参数 `id` 在地址里，缺少时返回 400。收藏夹不存在，或不是自己的：404。
            成功时返回 `status` 为 `0` 的响应对象。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function deleteGroup(groupId) {
                if (!confirm('确定删除该收藏夹？收藏夹内的收藏将移至未分组。')) return;
                try {
                  await window.fetchCsrf();
                  await window.request('DELETE', '${api}/favorite-group?id=' + encodeURIComponent(groupId));
                  window.displaySuccess('删除成功！');
                } catch (e) { window.displayAlert(e.message || '删除失败'); }
              }
            </script>
            ```
            """)
    @DeleteMapping
    public ResponseEntity<Responses.Body> delete(@Parameter(description = "收藏夹ID。必填") @RequestParam Long id) {
        User user = Contexts.getCurrentUser();
        FavoriteGroup bean = service.select(id);
        if (bean == null || !bean.getUserId().equals(user.getId())) {
            throw new Http404Exception(FavoriteGroup.NOT_FOUND + id);
        }
        service.delete(id);
        return Responses.ok();
    }

    @Schema(name = "FavoriteGroupController.FavoriteGroupParams", description = "收藏夹参数")
    public static class FavoriteGroupParams implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 收藏夹ID。创建时不用传
         */
        @Nullable
        @Schema(description = "收藏夹ID。创建时不用传")
        private Long id;

        /**
         * 名称
         */
        @Length(max = 100)
        @NotNull
        @Schema(description = "名称")
        private String name = "";

        @Nullable
        public Long getId() {
            return id;
        }

        public void setId(@Nullable Long id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }
}
