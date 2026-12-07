package com.ujcms.cms.core.composition;

import com.ujcms.cms.core.composition.fields.FieldDef;
import com.ujcms.cms.core.composition.fields.FieldTypeRegistry;
import com.ujcms.cms.core.composition.fields.FieldValueValidator;
import com.ujcms.common.web.exception.Http400Exception;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 面板设置的保存期管线（component-settings §3）：按组件声明的设置结构拒绝未声明键、逐值按类型校验
 * 并做保存期处理（{@code html} 字段 XSS 清理、引用字段的ID规范化——与卡片数据同一套字段管线）。
 * <p>
 * 构建器保存（{@link RegionService#saveDraft}）与种子导入（{@link ThemeSeedImporter}）共用：种子面板曾绕过它
 * 直接落库——{@code html} 设置不清理、未声明键和类型不符的值照存（此后构建器每次保存该区域都 400）、
 * 引用ID存成字符串（构建器保存存数值，同一内容被判为有变）。
 *
 * @author PONY
 */
public class PanelSettingsSanitizer {
    private final FieldValueValidator fieldValueValidator;

    public PanelSettingsSanitizer(FieldTypeRegistry fieldTypeRegistry) {
        this.fieldValueValidator = new FieldValueValidator(fieldTypeRegistry);
    }

    /**
     * 校验并处理待保存的面板设置。必填性刻意不在保存期强制（调色板落面板以空设置实例化，渲染期以缺省值补齐）。
     * 组件不可解析（§5.4 该轨道缺失）时无从校验：设置为空放行（旧面板重排重提交），非空拒绝——不落无法清洗的自由数据。
     *
     * @throws Http400Exception 有未声明的键或通不过类型校验的值；消息列出全部问题
     */
    public Map<String, Object> sanitize(@Nullable Shape shape, String shapeName, Map<String, Object> settings) {
        if (shape == null) {
            if (!settings.isEmpty()) {
                throw new Http400Exception("组件不可解析，无法校验设置: " + shapeName);
            }
            return settings;
        }
        Map<String, FieldDef> defs = shape.getSettings();
        List<String> errors = new ArrayList<>();
        Map<String, Object> result = new LinkedHashMap<>(settings.size());
        settings.forEach((name, value) -> {
            FieldDef def = defs.get(name);
            if (def == null) {
                errors.add(name + ": 设置未在组件中声明");
                return;
            }
            if (value == null || (value instanceof String str && str.isBlank())) {
                result.put(name, value);
                return;
            }
            List<String> valueErrors = fieldValueValidator.validateValue(value, def);
            if (!valueErrors.isEmpty()) {
                valueErrors.forEach(message -> errors.add(name + ": " + message));
                return;
            }
            result.put(name, fieldValueValidator.processValueOnSave(value, def));
        });
        if (!errors.isEmpty()) {
            throw new Http400Exception("面板设置非法: " + String.join("; ", errors));
        }
        return result;
    }

    /**
     * 库中设置值的保存期形态，用于和待保存的设置比较“内容有没有变”：本类上线前由种子导入的面板，引用ID是字符串，
     * 重新保存同一内容得到数值——按原样比较会把没动过的面板判为有变。只做保存期处理、不校验；
     * 处理不了的值（未声明的键、类型不符）原样保留，比较时自然不等。
     */
    public Map<String, Object> normalize(@Nullable Shape shape, Map<String, Object> settings) {
        if (shape == null) {
            return settings;
        }
        Map<String, FieldDef> defs = shape.getSettings();
        Map<String, Object> result = new LinkedHashMap<>(settings.size());
        settings.forEach((name, value) -> {
            FieldDef def = defs.get(name);
            Object normalized = value;
            if (def != null && value != null && !(value instanceof String str && str.isBlank())) {
                try {
                    if (fieldValueValidator.validateValue(value, def).isEmpty()) {
                        normalized = fieldValueValidator.processValueOnSave(value, def);
                    }
                } catch (RuntimeException e) {
                    normalized = value;
                }
            }
            result.put(name, normalized);
        });
        return result;
    }
}
