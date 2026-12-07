package com.ujcms.cms.core.web.api;

import com.ujcms.cms.core.domain.Dict;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.service.DictService;
import com.ujcms.cms.core.web.directive.DictListDirective;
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
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * 字典前台 接口
 *
 * @author PONY
 */
@Tag(name = "字典接口", description = "字典条目的列表，用于栏目页的筛选条件、表单的下拉框和单选框、把键值显示成名称。对应模板标签 `DictList`。")
@RestController
@RequestMapping({API + "/dict", FRONTEND_API + "/dict"})
public class DictController {
    private final SiteResolver siteResolver;
    private final DictService dictService;

    public DictController(SiteResolver siteResolver, DictService dictService) {
        this.siteResolver = siteResolver;
        this.dictService = dictService;
    }

    /**
     * 字典列表。
     */
    @Operation(summary = "字典列表_DictList", description = """
            取一个或几个字典类型里的条目（名称 `name`、键值 `value`、备注 `remark`）。常见用途：
            栏目页按自定义字段筛选文章的筛选条件，表单的下拉框、单选框、复选框，以及把内容里保存的键值显示成名称。
            默认主题的栏目页（新闻、产品、视频、下载、文库）为文章模型里每个绑定了字典的字段生成一行筛选条件，
            投稿页、表单提交页用它生成选项，页头的语言切换器用它显示语言名称，都是用 `DictList` 标签写的。

            匿名可以调用。返回条目数组，按字典管理里的顺序排列（`order,id`）。

            - 必须写 `type`（字典类型的别名）或 `typeId`（字典类型的 ID），都不写时返回 400，提示 `Params typeId or type is required.`。
              两个都写时以 `typeId` 为准。都可以写多个，用英文逗号分隔，条目合在一个列表里。
            - 别名找不到字典类型时返回空数组 `[]`。
            - 只能取到本站私有和全局共享的字典；别的站点的本站私有字典，按 ID 也取不到。本站私有的字典类型与全局共享的同别名时，按别名取到的是本站的。
            - 只返回启用的条目。
            - 站点：写 `siteId` 时取这个站点（不存在时返回 404）；不写时按请求的域名取站点，取不到时用默认站点。
              子目录站点与主站同一个域名，取它的本站私有字典要写 `siteId`。
            - 不写 `limit` 时最多返回 1000 条。

            条目的维护和系统字典见[字典管理](https://docs.ujcms.com/content/dict.html#八、在模板和接口里读取)的“在模板和接口里读取”一节；
            按字典字段筛选文章见[模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#七、按自定义字段筛选文章)的
            “按自定义字段筛选文章”一节。

            ## 标签使用示例

            `DictList` 标签按 `type` 或 `typeId` 取条目，交给循环变量。参数与本接口相同（没有 `siteId`，取所在页面站点能用的字典）。

            ### 表单里的下拉框

            演示数据的字典“表单_性别”（别名 `form_gender`）：

            ```freemarker
            <select name="gender">
              <option value="">请选择</option>
              [@DictList type='form_gender'; dicts]
              [#list dicts as dict]
              <option value="${dict.value}">${dict.name}</option>
              [/#list]
              [/@DictList]
            </select>
            ```

            ### 栏目页的筛选条：一个字典字段

            视频栏目的文章模型里有绑定字典“视频_地区”（别名 `video_area`）的字段，代码 `area`，键值存在 `areaKey` 下。
            点选的键值作为地址参数 `areaKey` 传回页面，当前选中的高亮。`addParam(地址, 动态地址, 参数名, 值)` 在当前地址上替换这个参数、
            去掉页码，值为空时去掉这个参数：

            ```freemarker
            <div class="filter">
              <a href="${addParam(channel.url, channel.dynamicUrl, 'areaKey')}"[#if !Params.areaKey??] class="active"[/#if]>全部地区</a>
              [@DictList type='video_area'; dicts]
              [#list dicts as dict]
              <a href="${addParam(channel.url, channel.dynamicUrl, 'areaKey', dict.value)}"[#if (Params.areaKey!'') == dict.value] class="active"[/#if]>${dict.name}</a>
              [/#list]
              [/@DictList]
            </div>
            [@ArticlePage channelId=channel.id Q_={'EQ_@articleExt-mainsJson$areaKey': Params.areaKey!}; pagedList]
              [#list pagedList.content as bean]<a href="${bean.url}">${bean.title}</a>[/#list]
              [#include '../snippets/page.html'/]
            [/@ArticlePage]
            ```

            ### 栏目页的筛选条：模型里全部字典字段

            默认主题栏目页的写法（有简化）：遍历文章模型里的单选、多选、下拉字段，每个字段一行，选项用 `typeId=field.dictTypeId` 取：

            ```freemarker
            [#assign customsQueryMap = {}/]
            [#list channel.articleModel.fieldList?filter(field -> ['radio', 'checkbox', 'select', 'multipleSelect']?seq_contains(field.type)) as field]
              [#assign param = field.code + 'Key'/]
              <div class="filter">
                <a href="${addParam(channel.url, channel.dynamicUrl, param)}"[#if !Params[param]??] class="active"[/#if]>全部${field.name}</a>
                [@DictList typeId=field.dictTypeId; dicts]
                [#list dicts as dict]
                <a href="${addParam(channel.url, channel.dynamicUrl, param, dict.value)}"[#if (Params[param]!'') == dict.value] class="active"[/#if]>${dict.name}</a>
                [/#list]
                [/@DictList]
              </div>
              [#assign customsQueryMap = customsQueryMap + {'ArrayEQ_@articleExt-mainsJson$' + param + (field.dataType != 'string')?string('_Int', ''): Params[param]!}/]
            [/#list]
            [@ArticlePage channelId=channel.id Q_=customsQueryMap; pagedList]
              [#list pagedList.content as bean]<a href="${bean.url}">${bean.title}</a>[/#list]
              [#include '../snippets/page.html'/]
            [/@ArticlePage]
            ```

            ### 把键值显示成名称

            先把条目做成“键值 → 名称”的哈希，再按键值查，查不到时显示键值本身。例如显示当前的筛选条件：

            ```freemarker
            [#assign areaNames = {}/]
            [@DictList type='video_area'; dicts]
            [#list dicts as d][#assign areaNames = areaNames + {(d.value)!'': d.name}/][/#list]
            [/@DictList]
            [#if Params.areaKey?has_content]<p>当前筛选：${areaNames[Params.areaKey]!Params.areaKey}</p>[/#if]
            ```

            内容的 `customs['代码']` 里保存的是选择时的名称，字典里改了名称不会跟着变；要显示字典当前的名称，同样按 `customs['代码Key']` 查这个哈希。

            ### 标签特有的参数 / 与接口的区别

            - `isEnabled`：是否启用。不写时只取启用的条目；`all` 取全部，`false` 只取停用的。接口不认这个参数，只返回启用的。
            - 标签里 `type`、`typeId` 都不写时页面出错；接口返回 400。
            - 标签没有 `siteId` 参数，总是取所在页面站点能用的字典。
            """)
    @Parameter(in = ParameterIn.QUERY, name = "siteId", description = "站点ID。写了时取这个站点能用的字典，站点不存在时返回 404。不写时按请求的域名确定站点，取不到时为默认站点；子目录站点与主站同一域名，要写它的站点ID",
            schema = @Schema(type = "string", format = "int64"))
    @Parameter(in = ParameterIn.QUERY, name = "typeId", description = "字典类型ID，多个用英文逗号分隔。与 `type` 必须写一个，都写时以它为准",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "type", description = "字典类型的别名，多个用英文逗号分隔，如：`video_area`、`sys_site_lang`。找不到时返回空列表",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "orderBy", description = "排序。默认 `order,id`（字典管理里的顺序）。如：`value`",
            schema = @Schema(type = "string"))
    @Parameter(in = ParameterIn.QUERY, name = "offset", description = "跳过前面多少条，从 0 算起。默认 `0`",
            schema = @Schema(type = "integer", format = "int32"))
    @Parameter(in = ParameterIn.QUERY, name = "limit", description = "最多取多少条。默认 `1000`，最大 `1000`",
            schema = @Schema(type = "integer", format = "int32"))
    @GetMapping
    public List<Dict> list(@RequestParam(required = false) Long siteId, HttpServletRequest request) {
        // 公开接口无站点拦截器：按 siteId 或 Host 解析站点，可见范围 = 本站 ∪ 全局
        Site site = siteResolver.resolve(request, siteId);
        Map<String, String> params = new HashMap<>(QueryUtils.getParams(request.getQueryString()));
        if (StringUtils.isBlank(params.get("typeId")) && StringUtils.isBlank(params.get("type"))) {
            throw new Http400Exception("Params typeId or type is required.");
        }
        QueryParser.validatePublicOrderBy(params.get(Directives.ORDER_BY));
        // 前台接口只允许获取启用的数据
        params.put("isEnabled", "true");
        return DictListDirective.query(params, site.getId(), dictService);
    }

}
