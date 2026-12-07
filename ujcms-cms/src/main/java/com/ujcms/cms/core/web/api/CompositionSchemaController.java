package com.ujcms.cms.core.web.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.ujcms.cms.core.composition.CompositionSchemas;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static com.ujcms.cms.core.support.UrlConstants.API;

/**
 * 已发布 JSON Schema 接口（§8.4）：一次返回全部 Schema（名称 → Schema）。各 Schema 的 {@code $id} 指向
 * www.ujcms.com，那里尚未发布这些文件，编辑器不能按 {@code $schema} 地址自动下载；主题作者从本接口取得后，
 * 在编辑器里按文件名配置映射。Spring 加载期与（未来的）Node CLI 使用同一组 Schema，无第二套校验规则可漂移。
 *
 * @author PONY
 */
@Tag(name = "JSON Schema 接口", description = "主题里各类 JSON 文件（主题清单、页面清单、组件定义、演示数据）的 JSON Schema，主题开发时用来在编辑器里提示和校验。")
@RestController
@RequestMapping(API + "/composition/schemas")
public class CompositionSchemaController {
    private final CompositionSchemas schemas;

    public CompositionSchemaController(CompositionSchemas schemas) {
        this.schemas = schemas;
    }

    @Operation(summary = "主题文件的 JSON Schema。系统校验主题时使用的全部 Schema", description = """
            一次返回系统当前使用的全部 JSON Schema。主题里的主题清单、页面清单、组件定义和 `seed/` 下的演示数据都是 JSON 文件，
            安装、更新主题和导入演示数据时，系统按这些 Schema 校验，不通过时不做任何改动。主题开发时把它们保存为本地文件，
            在编辑器里关联到对应的 JSON 文件，编写时就能得到提示和校验，见
            [主题检查与测试](https://docs.ujcms.com/theme/theme-testing.html#二、json-文件的结构校验)的“JSON 文件的结构校验”一节。

            匿名可以调用。返回一个对象：键是 Schema 的名称，值是 Schema 本身（JSON Schema 2020-12）。每个 Schema 的 `$id` 是
            `https://www.ujcms.com/schema/composition/<名称>.schema.json`，JSON 文件里 `$schema` 写的就是这个地址。

            | 名称 | 校验的文件 |
            |---|---|
            | `theme-manifest` | 主题清单 `theme.manifest.json` |
            | `layout-variants` | 主题清单里的布局变体目录 `layoutVariants` |
            | `page-manifest` | 页面清单 `pages/*.manifest.json` |
            | `shape` | 组件定义 `shapes/*.json` |
            | `seed-regions` | 区域种子 `seed/regions/*.regions.json` |
            | `seed-channels` | 栏目种子 `seed/content/channels.channels.json` |
            | `seed-articles` | 文章种子 `seed/content/articles/*.articles.json` |
            | `seed-topics` | 专题种子 `seed/content/topics/*.topics.json` |
            | `seed-blocks` | 区块种子 `seed/content/blocks/*.blocks.json` |
            | `seed-votes`、`seed-surveys`、`seed-forms` | 投票、调查问卷、自定义表单的种子 `seed/content/votes/*.votes.json` 等 |
            | `seed-models`、`seed-dicts`、`seed-link-groups` | 模型、字典、链接组的种子 `seed/content/models/*.models.json` 等 |
            | `page-region-layout` | 页面区域的结构（行、列、面板），系统保存区域编排时使用 |

            所用的系统版本较旧时，以这个接口返回的 Schema 为准：它与系统校验时用的完全相同。

            ## 接口调用示例

            把全部 Schema 保存到主题目录外的 `schemas/` 下，每个名称一个文件：

            ```bash
            mkdir -p schemas
            curl -s http://localhost:8080/api/composition/schemas -o schemas/all.json
            node -e "const all = require('./schemas/all.json'); for (const [name, schema] of Object.entries(all)) require('fs').writeFileSync('schemas/' + name + '.schema.json', JSON.stringify(schema, null, 2));"
            ```

            再在 VS Code 的 `settings.json` 里按文件名关联：

            ```json
            {
              "json.schemas": [
                { "fileMatch": ["theme.manifest.json"], "url": "./schemas/theme-manifest.schema.json" },
                { "fileMatch": ["pages/*.manifest.json"], "url": "./schemas/page-manifest.schema.json" },
                { "fileMatch": ["shapes/*.json"], "url": "./schemas/shape.schema.json" },
                { "fileMatch": ["seed/regions/*.regions.json"], "url": "./schemas/seed-regions.schema.json" }
              ]
            }
            ```
            """)
    @GetMapping
    public Map<String, JsonNode> schemas() {
        return schemas.getRawSchemas();
    }
}
