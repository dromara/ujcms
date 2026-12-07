package com.ujcms.cms.core.web.api;

import com.ujcms.cms.core.domain.Model;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.service.ModelService;
import com.ujcms.cms.core.web.directive.ModelListDirective;
import com.ujcms.cms.core.web.support.Directives;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.fasterxml.jackson.annotation.JsonView;
import com.ujcms.common.query.QueryParser;
import com.ujcms.common.query.QueryUtils;
import com.ujcms.common.web.Views;
import com.ujcms.common.web.exception.Http404Exception;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 模型前台 接口
 *
 * @author PONY
 */
@Tag(name = "模型接口", description = "模型的列表和单个模型，用来读取自定义字段的定义（字段代码、名称、类型、绑定的字典），据此显示字段名称、生成表单或筛选条件。对应模板标签 `ModelList`、`Model`。")
@RestController
@RequestMapping({API + "/model", FRONTEND_API + "/model"})
public class ModelController {
    private final SiteResolver siteResolver;
    private final ModelService modelService;

    public ModelController(SiteResolver siteResolver, ModelService modelService) {
        this.siteResolver = siteResolver;
        this.modelService = modelService;
    }

    /**
     * 模型列表。
     */
    @Operation(summary = "模型列表_ModelList", description = """
            取站点能用的模型：本站私有的和全局共享的。模型决定文章、栏目、专题、区块项、表单、用户、站点设置有哪些自定义字段，
            前后端分离的站点可以据此显示字段名称、生成表单或筛选条件。模板里一般不需要它：栏目上已经有文章模型 `channel.articleModel`
            和栏目模型 `channel.channelModel`。

            匿名可以调用。返回模型数组，没有符合条件的模型时为空数组 `[]`。

            - `type` 按模型类型筛选：`article`（文章）、`channel`（栏目）、`topic`（专题）、`blockItem`（区块项）、`form`（表单）、
              `user`（用户）、`site`（站点设置）、`global`（全局设置）。不写时取全部类型。
            - 默认全局共享的模型在前、本站私有的在后，各自按模型管理里的顺序（`scope_desc,order,id`）。`orderBy` 可以改变顺序。
            - 不写 `limit` 时最多返回 1000 个模型。
            - 每个模型的 `fieldList` 是自定义字段的定义，顺序与模型管理里的一致：`code`（字段代码，内容的 `customs` 按它取值）、
              `name`（字段名称）、`type`（字段类型，如 `text`、`number`、`radio`、`select`、`checkbox`、`richEditor`、`imageUpload`）、
              `dataType`、`dictTypeId`（选项字段绑定的字典类型，用它取选项）、`required`（是否必填）等。
              `customs` 是同一份定义的原始 JSON 文本，`mains`、`asides` 是系统字段的设置。

            字段类型和各自保存的值见[模型管理](https://docs.ujcms.com/content/model.html#九、模板与接口)的“模板与接口”一节。

            ## 标签使用示例

            `ModelList` 标签的参数与本接口相同，取到的模型列表交给循环变量。

            ### 本站的文章模型

            ```freemarker
            [@ModelList type='article'; models]
            <ul>
              [#list models as model]
              <li>${model.name}（${model.fieldList?size} 个自定义字段）</li>
              [/#list]
            </ul>
            [/@ModelList]
            ```

            ### 按名称找到模型，列出它的字段

            ```freemarker
            [@ModelList type='article'; models]
            [#list models?filter(m -> m.name == '产品（手机）') as model]
              [#list model.fieldList as field]
              <span>${field.name}（${field.code}）</span>
              [/#list]
            [/#list]
            [/@ModelList]
            ```

            ### 其它站点的模型

            ```freemarker
            [@ModelList siteId=defaultSite.id type='form'; models]
              [#list models as model]${model.name}[#sep]、[/#sep][/#list]
            [/@ModelList]
            ```
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。取这个站点的本站私有模型和全局共享模型。不写时为当前站点",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "type", description = "模型类型：`article` `channel` `topic` `blockItem` `form` `user` `site` `global`。不写不限。如：`article`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `scope_desc,order,id`（全局共享的在前，各自按模型管理里的顺序）。如：`order`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @GetMapping
    @JsonView(Views.List.class)
    public List<Model> list(HttpServletRequest request) {
        Site site = siteResolver.resolve(request);
        Map<String, String> params = QueryUtils.getParams(request.getQueryString());
        QueryParser.validatePublicOrderBy(params.get(Directives.ORDER_BY));
        return ModelListDirective.query(params, site.getId(), modelService);
    }

    /**
     * 按 ID 获取模型。
     */
    @Operation(summary = "模型对象_Model", description = """
            按 ID 取一个模型，主要是它的自定义字段定义 `fieldList`（字段代码 `code`、名称 `name`、类型 `type`、
            绑定的字典类型 `dictTypeId`、是否必填 `required` 等，顺序与模型管理里的一致）。前后端分离的站点用它显示
            自定义字段的名称（“价格”“机身存储”），或者按字段生成投稿、表单的输入项；模型 ID 来自栏目的 `articleModelId`、
            `channelModelId`，区块的 `blockItemModelId` 等。字段的说明见“模型列表”接口。

            匿名可以调用。模型不存在时返回 404。不检查模型属于哪个站点。

            ## 标签使用示例

            `Model` 标签按 `id` 取一个模型交给循环变量，`id` 必须写。取不到时循环变量为空。
            栏目页、文章页里栏目的模型已经在 `channel.articleModel`、`channel.channelModel` 上，带着 `fieldList`，可以不用标签。

            ### 文章页：按模型列出全部自定义字段，名称作标签

            字段的值在 `article.customs` 里，按字段代码取。富文本和上传类字段另外排版，这里跳过；
            多选字段的值是列表，开关是 `true` / `false`，日期要用 `format` 输出：

            ```freemarker
            [@Model id=channel.articleModelId; model]
            [#if model??]
            <dl class="specs">
              [#list model.fieldList?filter(f -> !['richEditor', 'imageUpload', 'videoUpload', 'audioUpload', 'fileUpload']?seq_contains(f.type)) as field]
              [#assign value = article.customs[field.code]!/]
              [#if value?has_content || value?is_boolean]
              <dt>${field.name}</dt>
              <dd>[#if value?is_boolean]${value?then('是', '否')}[#elseif value?is_sequence]${value?join('，')}[#elseif field.type == 'date']${format(value, 'yyyy-MM-dd')}[#else]${value}[/#if]</dd>
              [/#if]
              [/#list]
            </dl>
            [/#if]
            [/@Model]
            ```

            ### 只显示某个字段的名称

            字段名称在模型管理里可以改，模板按代码找字段、显示当前的名称：

            ```freemarker
            [#list channel.articleModel.fieldList?filter(f -> f.code == 'price') as field]
              ${field.name}：￥${article.customs['price']!}
            [/#list]
            ```

            ### 按字段生成下拉框，选项来自字典

            选项字段带 `dictTypeId`，交给 `DictList` 标签取选项（默认主题投稿表单、表单提交页的做法）：

            ```freemarker
            [@Model id=channel.articleModelId; model]
            [#if model??]
            [#list model.fieldList?filter(f -> f.type == 'select' && f.dictTypeId??) as field]
            <label>${field.name}
              <select name="${field.code}Key"[#if field.required] required[/#if]>
                <option value="">请选择</option>
                [@DictList typeId=field.dictTypeId; dicts]
                [#list dicts as dict]<option value="${dict.value}">${dict.name}</option>[/#list]
                [/@DictList]
              </select>
            </label>
            [/#list]
            [/#if]
            [/@Model]
            ```
            """)
    @ApiResponses(value = {@ApiResponse(description = "模型对象")})
    @GetMapping("/{id:[\\d]+}")
    @JsonView(Views.List.class)
    public Model show(@Parameter(description = "模型ID") @PathVariable Long id) {
        return Optional.ofNullable(modelService.select(id))
                .orElseThrow(() -> new Http404Exception("Model not found. ID: " + id));
    }

}
