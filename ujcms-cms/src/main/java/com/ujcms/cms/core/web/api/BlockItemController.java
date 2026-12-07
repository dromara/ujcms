package com.ujcms.cms.core.web.api;

import com.ujcms.cms.core.component.BrowsePermission;
import com.ujcms.cms.core.domain.BlockItem;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.service.BlockItemService;
import com.ujcms.cms.core.web.directive.BlockItemListDirective;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.common.query.QueryParser;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.exception.Http400Exception;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import org.apache.commons.lang3.StringUtils;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 区块项前台 接口
 *
 * @author PONY
 */
@Tag(name = "区块项接口", description = "区块项的列表：首页焦点图、推荐位、广告位里由编辑挑选、排序的内容。对应模板标签 `BlockItemList`。")
@RestController
@RequestMapping({API + "/block-item", FRONTEND_API + "/block-item"})
public class BlockItemController {
    private final SiteResolver siteResolver;
    private final BlockItemService service;
    private final BrowsePermission browsePermission;

    public BlockItemController(SiteResolver siteResolver, BlockItemService service,
                               BrowsePermission browsePermission) {
        this.siteResolver = siteResolver;
        this.service = service;
        this.browsePermission = browsePermission;
    }

    /**
     * 区块项列表。
     */
    @Operation(summary = "区块项列表_BlockItemList", description = """
            按区块取其中的区块项。区块是页面上由编辑挑选内容、排定顺序的位置（首页焦点图、头条推荐、广告位等），
            每个区块项有标题、副标题、描述、图片、手机图片、视频、链接，可以指向一篇文章（在文章管理里“推荐到”区块），
            也可以是与文章无关的自由链接（一张活动海报加一个外部链接）。首页大多由区块拼出来：
            默认主题首页的焦点轮播显示的就是区块“首页焦点”（别名 `focus`）的区块项。

            匿名可以调用。返回区块项数组，按区块管理里拖动的顺序排列（`order`）；没有符合条件的区块项时为空数组 `[]`。

            - 必须写 `block`（区块别名）或 `blockId`（区块 ID），两个都写时以 `blockId` 为准；都不写时返回 400。
              别名找不到区块时返回空数组。
            - 只返回同时满足这些条件的区块项：启用；处在发布开始、结束时间之内（留空表示不限）；指向文章的，文章是已发布或已归档状态，
              并且访问者（未登录时按游客）能浏览文章所在的栏目。文章下线、进回收站后，推荐它的区块项自动隐去。
            - 区块本身的 **是否启用** 不影响前台显示。
            - `url` 是前台应当使用的地址：指向文章时是文章的地址，否则是填写的 **URL链接**，以 `/` 开头的已加上部署路径和站点子目录；
              两者都没有时为空字符串。`linkUrl` 是填写的原值。
            - 指向文章的区块项，`article` 只有 `id` 和 `title`；标题、图片是推荐时保存的一份，修改文章不会改动它们。
            - 自定义字段（区块项模型里加的字段）在 `customs` 里，按字段代码取。
            - 默认只取当前站点的区块项；`siteId` 指定站点。全局共享的区块里每个站点有各自的区块项，`isAllSite=true` 且不写 `siteId` 时取全部站点的。
            - 总是按发布开始、结束时间筛选：还没开始和已经结束的区块项取不到。标签的 `isActive=false` 接口不认。
            - 不写 `limit` 时最多返回 1000 条。

            字段和显示规则见[区块管理](https://docs.ujcms.com/content/block.html#前台显示哪些区块项)的“前台显示哪些区块项”一节。

            ## 标签使用示例

            `BlockItemList` 标签的参数与本接口相同，取到的区块项列表交给循环变量。模板里区块项的 `article` 是完整的文章对象，
            可以取 `item.article.publishDate`、`item.article.channel.name` 等。

            ### 首页焦点图轮播

            区块“首页焦点”（别名 `focus`）的前 5 项，自动轮播，圆点切换（用 Alpine.js，与默认主题相同）。没有区块项时整块不输出：

            ```freemarker
            [@BlockItemList block='focus' limit='5'; focusList]
            [#if focusList?size gt 0]
            <div class="carousel" x-data="{ active: 0, count: ${focusList?size?c} }"
                 x-init="setInterval(() => active = (active + 1) % count, 5000)">
              [#list focusList as item]
              <a href="${item.url}"[#if item.targetBlank] target="_blank"[/#if] x-show="active === ${item_index?c}" class="slide">
                <img src="${item.image!}" alt="${item.title}"[#if item_index == 0] fetchpriority="high"[#else] loading="lazy"[/#if]>
                <p class="caption">${item.title}</p>
              </a>
              [/#list]
              <div class="dots">
                [#list focusList as item]
                <button type="button" @click="active = ${item_index?c}" :class="active === ${item_index?c} ? 'on' : ''" aria-label="第 ${(item_index + 1)?c} 张"></button>
                [/#list]
              </div>
            </div>
            [/#if]
            [/@BlockItemList]
            ```

            ### 头条推荐：标题列表带日期

            `[@A]` 按区块项的 **新窗口打开** 输出 `target`，`length` 截断过长的标题；指向文章的显示文章的发布日期：

            ```freemarker
            [@BlockItemList block='headline' limit='8'; items]
            <ul class="headlines">
              [#list items as item]
              <li>
                [@A bean=item length=30/]
                [#if item.article??]<span class="date">${format(item.article.publishDate, 'MM-dd')}</span>[/#if]
              </li>
              [/#list]
            </ul>
            [/@BlockItemList]
            ```

            ### 区分指向文章的项和自由链接

            ```freemarker
            [@BlockItemList block='focus'; items]
            [#list items as item]
            <div class="card">
              <a href="${item.url}"[#if item.targetBlank] target="_blank" rel="noopener"[/#if]>${item.title}</a>
              [#if item.article??]
                <span>${item.article.channel.name} · ${format(item.article.publishDate, 'yyyy-MM-dd')}</span>
              [#elseif (item.linkUrl!'')?starts_with('http')]
                <span>外部链接</span>
              [/#if]
              [#if item.subtitle?has_content]<p class="subtitle">${item.subtitle}</p>[/#if]
              [#if item.description?has_content]<p>${item.description}</p>[/#if]
            </div>
            [/#list]
            [/@BlockItemList]
            ```

            副标题、描述、手机图片、视频默认不在区块项的编辑表单里，要在区块项模型的系统字段里打开，见
            [区块管理](https://docs.ujcms.com/content/block.html#四、区块项模型)的“区块项模型”一节。

            ### 手机端换一张图

            ```freemarker
            [@BlockItemList block='focus' limit='1'; items]
            [#list items as item]
            <a href="${item.url}">
              <picture>
                [#if item.mobileImage?has_content]<source media="(max-width: 767px)" srcset="${item.mobileImage}">[/#if]
                <img src="${item.image!}" alt="${item.title}">
              </picture>
            </a>
            [/#list]
            [/@BlockItemList]
            ```

            ### 自定义字段：按钮文字和背景色

            区块绑定的区块项模型里加了单行文本 `buttonText` 和颜色选择器 `bgColor` 两个字段：

            ```freemarker
            [@BlockItemList block='promo' limit='3'; items]
            [#list items as item]
            <div class="promo" style="background-color: ${(item.customs['bgColor'])!'#f1f5f9'}">
              <h3>${item.title}</h3>
              <a href="${item.url}" class="button">${(item.customs['buttonText'])!'了解更多'}</a>
            </div>
            [/#list]
            [/@BlockItemList]
            ```

            ### 按区块 ID 取，和 BlockList 嵌套

            按别名取最常用，修改别名后模板要跟着改。按分类逐个输出区块时，用外层 `BlockList` 给出的 `block.id`：

            ```freemarker
            [@BlockList category='合作伙伴'; blocks]
            [#list blocks as block]
              [@BlockItemList blockId=block.id limit='10'; items]
              [#list items as item][@A bean=item/][/#list]
              [/@BlockItemList]
            [/#list]
            [/@BlockList]
            ```

            ### 标签特有的参数 / 与接口的区别

            - `isEnabled`：是否启用。不写时只取启用的区块项；`all` 取全部，`false` 只取停用的。接口不认这个参数，只返回启用的。
            - `isActive`：是否只取处在发布时间内的区块项。默认 `true`；`false` 不看发布开始、结束时间，可以用来做活动预告或往期列表。
              接口不认这个参数，只返回处在发布时间内的。
            - 不论参数怎么写，指向文章的区块项都只在文章已发布（或已归档）、访问者能浏览文章所在栏目时取出。
            - 标签里 `block`、`blockId` 都不写时页面出错。

            ## 注意事项

            - 开启了页面静态化时，修改区块项不会触发生成，到了发布开始、结束时间也不会，要手动生成首页等页面。
            - 可视化构建器（高级版）里的焦点轮播等面板也是取区块项，规则相同，但有最长 60 秒的缓存。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "block", description = "区块别名，如：`focus`。与 `blockId` 必须写一个，都不写时返回 400。找不到这个别名的区块时返回空列表",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "blockId", description = "区块ID。与 `block` 都写时以它为准",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "isAllSite", description = "是否取全部站点的区块项。`true` 且不写 `siteId` 时不限站点（如全局共享区块下各站点的区块项）；默认 `false`，只取当前站点的",
            schema = @Schema(type = "boolean"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `order`（区块管理里拖动的顺序）。如：`id_desc`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @GetMapping
    public List<BlockItem> list(HttpServletRequest request) {
        Site site = siteResolver.resolve(request);
        Map<String, String> params = new HashMap<>(QueryUtils.getParams(request.getQueryString()));
        QueryParser.validatePublicOrderBy(params.get(Directives.ORDER_BY));
        if (StringUtils.isBlank(params.get(BlockItemListDirective.BLOCK))
                && StringUtils.isBlank(params.get(BlockItemListDirective.BLOCK_ID))) {
            throw new Http400Exception("Params blockId or block is required.");
        }
        // 前台接口只取启用的、处在发布时间内的区块项：还没开始的可能是未公开的活动，已结束的已经下架
        params.put(BlockItemListDirective.IS_ENABLED, "true");
        params.put(BlockItemListDirective.IS_ACTIVE, "true");
        return BlockItemListDirective.query(params, site.getId(), service, browsePermission);
    }

}
