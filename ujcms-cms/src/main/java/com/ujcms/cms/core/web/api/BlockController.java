package com.ujcms.cms.core.web.api;

import com.ujcms.cms.core.domain.Block;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.service.BlockService;
import com.ujcms.cms.core.web.directive.BlockListDirective;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.common.query.QueryParser;
import com.ujcms.common.query.QueryUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 区块前台 接口
 *
 * @author PONY
 */
@Tag(name = "区块接口", description = "区块的列表：按区块分类取一组区块，读取它们的公开标题、“更多”链接和区块项模型。区块里的内容（区块项）用“区块项接口”取。对应模板标签 `BlockList`。")
@RestController
@RequestMapping({API + "/block", FRONTEND_API + "/block"})
public class BlockController {
    private final SiteResolver siteResolver;
    private final BlockService service;

    public BlockController(SiteResolver siteResolver, BlockService service) {
        this.siteResolver = siteResolver;
        this.service = service;
    }

    /**
     * 区块列表。
     */
    @Operation(summary = "区块列表_BlockList", description = """
            取一组区块（区块本身，不是其中的内容）：名称 `name`、别名 `alias`、区块分类 `category`、公开标题 `title`、
            更多链接 `moreUrl`、区块项模型 `blockItemModel`（`id`、`name` 和字段列表 `fieldList`）。
            用于一个页面上有几个结构相同的区块、按分类一次取出逐个输出的场景，如“合作伙伴”分类下的几个推荐位，
            或者给区块输出标题栏和“更多”链接。区块里的内容用“区块项列表”接口或 `BlockItemList` 标签取。默认主题没有用到它。

            匿名可以调用。返回区块数组，没有符合条件的区块时为空数组 `[]`。

            - 取站点能用的区块：本站私有的和全局共享的。`category` 按区块分类完全相等筛选，不写时取全部区块。
            - 不看区块的 **是否启用**，停用的区块也会列出。区块的启用开关只管后台能否继续往里添加区块项。
            - 默认与区块管理左侧的顺序相同：全局共享的在前、本站私有的在后，各自按拖动的顺序（`scope_desc,order,id`）。
            - 不写 `limit` 时最多返回 1000 个区块。

            区块和区块项的管理见[区块管理](https://docs.ujcms.com/content/block.html#八、在模板和页面里使用)的“在模板和页面里使用”一节。

            ## 标签使用示例

            `BlockList` 标签的参数与本接口相同，取到的区块列表交给循环变量。

            ### 按分类逐个输出区块和其中的区块项

            ```freemarker
            [@BlockList category='合作伙伴'; blocks]
            [#list blocks as block]
            <section>
              <h3>${block.title?has_content?then(block.title, block.name)}</h3>
              [@BlockItemList blockId=block.id limit='10'; items]
              [#list items as item]
              <a href="${item.url}"[#if item.targetBlank] target="_blank"[/#if]>${item.title}</a>
              [/#list]
              [/@BlockItemList]
            </section>
            [/#list]
            [/@BlockList]
            ```

            ### 区块的标题栏和“更多”链接

            按别名取区块项的同时，用分类取出区块本身，显示它的公开标题和更多链接。例如给区块“首页焦点”（别名 `focus`）
            设置了区块分类 `focus`：

            ```freemarker
            [@BlockList category='focus' limit='1'; focusBlocks]
            [#if focusBlocks?size gt 0]
            [#assign focusBlock = focusBlocks[0]/]
            <div class="block-header">
              [#if focusBlock.title?has_content]<h2>${focusBlock.title}</h2>[/#if]
              [#if focusBlock.moreUrl?has_content]<a href="${focusBlock.moreUrl}">查看全部</a>[/#if]
            </div>
            [/#if]
            [/@BlockList]
            ```

            ### 跳过空的区块

            ```freemarker
            [@BlockList category='广告位'; blocks]
            [#list blocks as block]
              [@BlockItemList blockId=block.id limit='1'; items]
              [#if items?size gt 0]
              [#assign ad = items[0]/]
              <a href="${ad.url}" class="ad"[#if ad.targetBlank] target="_blank"[/#if]><img src="${ad.image!}" alt="${ad.title}"></a>
              [/#if]
              [/@BlockItemList]
            [/#list]
            [/@BlockList]
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。取这个站点的本站私有区块和全局共享区块。不写时为当前站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "category", description = "区块分类，完全相等才算。不写时取全部区块。如：`合作伙伴`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `scope_desc,order,id`（全局共享的在前，各自按区块管理里的顺序）。如：`order,id`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @GetMapping
    public List<Block> list(HttpServletRequest request) {
        Site site = siteResolver.resolve(request);
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        // 公开接口的排序字段与查询条件同一道限制：不能按用户、配置等表的字段，或口令、密钥一类字段排序来探测它们的值
        QueryParser.validatePublicOrderBy(params.get(Directives.ORDER_BY));
        return BlockListDirective.query(params, site.getId(), service);
    }
}
