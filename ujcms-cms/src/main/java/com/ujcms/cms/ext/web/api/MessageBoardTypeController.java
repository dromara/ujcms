package com.ujcms.cms.ext.web.api;

import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.cms.ext.domain.MessageBoardType;
import com.ujcms.cms.ext.service.MessageBoardTypeService;
import com.ujcms.cms.ext.service.args.MessageBoardTypeArgs;
import com.ujcms.cms.ext.web.directive.MessageBoardTypeListDirective;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.Views;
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
import java.util.function.BiFunction;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 留言类型 Controller
 *
 * @author PONY
 */
@Tag(name = "留言类型接口", description = "留言板的留言类型（如“咨询”“建议”），用于留言表单的类别和留言板的类别筛选。对应模板标签 `MessageBoardTypeList`。")
@RestController
@RequestMapping({API + "/message-board-type", FRONTEND_API + "/message-board-type"})
public class MessageBoardTypeController {
    private final MessageBoardTypeService service;
    private final SiteResolver siteResolver;

    public MessageBoardTypeController(MessageBoardTypeService service, SiteResolver siteResolver) {
        this.service = service;
        this.siteResolver = siteResolver;
    }

    private <T> T query(HttpServletRequest request, BiFunction<MessageBoardTypeArgs, Map<String, String>, T> handle) {
        Site site = siteResolver.resolve(request);
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        MessageBoardTypeArgs args = MessageBoardTypeArgs.of(QueryUtils.getPublicQueryMap(params));
        MessageBoardTypeListDirective.assemble(args, params, site.getId());
        return handle.apply(args, params);
    }

    /**
     * 留言类型列表。
     */
    @Operation(summary = "留言类型列表_MessageBoardTypeList", description = """
            取站点的留言类型，用于留言表单的“留言类别”和留言板的类别筛选。默认主题的留言板 `/message-board` 和“我要留言”页
            `/message-board/create` 都用 `MessageBoardTypeList` 标签。

            匿名可以调用。返回留言类型数组，每项有 `id`、`name`（名称）、`description`（描述）、`order`；没有留言类型时为空数组 `[]`。

            - 不写 `siteId` 时取当前站点的类型。
            - 按类型管理里的顺序排列（`order,id`），`orderBy` 可以改变顺序。不写 `limit` 时最多返回 1000 个。
            - 不检查站点是否开启了留言。
            - 安装时创建的初始站点自带“咨询”“建议”两个类型；之后新建的站点没有类型，要先在 **互动 → 留言管理** 的 **类型管理** 里建好，
              否则访客无法提交留言，见[评论与留言](https://docs.ujcms.com/interaction/comment.html#_2-4-留言类型)的“留言类型”一节。

            ## 标签使用示例

            `MessageBoardTypeList` 标签的参数与本接口相同，取到的留言类型列表交给循环变量。

            ### 留言表单的类别

            默认选中第一个类型；一个类型也没有时不输出表单：

            ```freemarker
            [@MessageBoardTypeList; typeList]
            [#if typeList?size gt 0]
            <fieldset>
              <legend>留言类别</legend>
              [#list typeList as type]
              <label><input type="radio" name="typeId" value="${type.id?c}"[#if type?is_first] checked[/#if] required> ${type.name}</label>
              [/#list]
            </fieldset>
            [#else]
            <p>暂未开放留言。</p>
            [/#if]
            [/@MessageBoardTypeList]
            ```

            ### 留言板的类别筛选

            默认主题 `sys_message_board.html` 的写法：当前类别来自地址参数 `typeId`，`addParam` 生成带筛选参数的链接。

            ```freemarker
            [#assign mbUrl = dy + '/message-board'/]
            [#assign typeIdParam = Params.typeId!''/]
            [@MessageBoardTypeList; typeList]
            [#if typeList?size gt 0]
            <div>
              [#if typeIdParam == '']
              <span class="active">全部类别</span>
              [#else]
              <a href="${addParam(mbUrl, mbUrl, 'typeId')}">全部类别</a>
              [/#if]
              [#list typeList as type]
                [#if typeIdParam == type.id?c]
                <span class="active">${type.name}</span>
                [#else]
                <a href="${addParam(mbUrl, mbUrl, 'typeId', type.id?c)}">${type.name}</a>
                [/#if]
              [/#list]
            </div>
            [/#if]
            [/@MessageBoardTypeList]
            ```

            ### 下拉框

            ```freemarker
            <select name="typeId" required>
              [@MessageBoardTypeList; typeList]
              [#list typeList as type]
              <option value="${type.id?c}">${type.name}</option>
              [/#list]
              [/@MessageBoardTypeList]
            </select>
            ```

            标签与接口的参数、默认值和返回的数据相同。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。不写时为当前站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `order,id`（类型管理里的顺序）。如：`order_desc`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @JsonView(Views.List.class)
    @GetMapping
    public List<MessageBoardType> list(HttpServletRequest request) {
        return query(request, (args, params) -> {
            int offset = Directives.getOffset(params);
            int limit = Directives.getLimit(params);
            return service.selectList(args, offset, limit);
        });
    }

}
