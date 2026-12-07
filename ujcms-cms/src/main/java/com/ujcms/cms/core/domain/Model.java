package com.ujcms.cms.core.domain;

import static com.ujcms.cms.core.domain.support.EntityConstants.SCOPE_GLOBAL;
import static com.ujcms.cms.core.support.Constants.MAPPER;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.cms.core.security.HtmlSanitizeService;
import com.ujcms.cms.core.security.PolicyTier;
import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonView;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.ujcms.cms.core.domain.generated.GeneratedModel;
import com.ujcms.cms.core.support.Constants;
import io.swagger.v3.oas.annotations.media.Schema;
import com.ujcms.common.web.HtmlParserUtils;
import com.ujcms.common.web.Views;

/**
 * 模型实体类
 *
 * @author PONY
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties("handler")
public class Model extends GeneratedModel {

    /**
     * 是否全局共享
     */
    @JsonIgnore
    public boolean isGlobal() {
        return getScope() == SCOPE_GLOBAL;
    }

    /**
     * 计数器、滑块的值。保存时（{@code strict}）：有精度的按精度四舍五入存为小数，没有精度（或为 0）的须为整数，
     * 不是数字、要整数却有小数的报 400。读取时原样取出：库里已有的值（如先存了小数、后来清空了精度）照常可读
     */
    private static void assembleNumber(Map<String, Object> assembled, Field field, String name,
                                       @Nullable Object value, boolean strict) {
        if (!(value instanceof Number) && !(value instanceof String)) {
            return;
        }
        if (value instanceof String string && string.isBlank()) {
            return;
        }
        String label = StringUtils.defaultIfBlank(field.getName(), name);
        BigDecimal number;
        try {
            number = value instanceof BigDecimal decimal ? decimal : new BigDecimal(value.toString().trim());
        } catch (NumberFormatException e) {
            if (strict) {
                throw new Http400Exception("error.model.fieldNumberInvalid", label);
            }
            return;
        }
        Integer precision = field.getPrecision();
        if (precision != null && precision > 0) {
            assembled.put(name, strict ? number.setScale(precision, RoundingMode.HALF_UP) : number);
            return;
        }
        try {
            assembled.put(name, number.longValueExact());
        } catch (ArithmeticException e) {
            if (strict) {
                throw new Http400Exception("error.model.fieldIntegerRequired", label);
            }
            assembled.put(name, number);
        }
    }

    private static void assembleList(Map<String, Object> assembled, String dataType,
                                     String name, Object value, String nameKey, Object valueKey) {
        if (value instanceof List) {
            List<?> list = (List<?>) value;
            assembled.put(name, list.stream().filter(Objects::nonNull).map(Object::toString)
                    .toList());
        }
        if (valueKey instanceof List) {
            List<?> listKey = (List<?>) valueKey;
            assembled.put(nameKey, listKey.stream().filter(Objects::nonNull).map(val -> dictKey(dataType, val))
                    .toList());
        }
    }

    /**
     * 字典键：数字型字典转成 Long。转不了的（字段改绑到数字型字典之前存下的字符串键）按原样保留，
     * 不在读取时抛异常——否则这一个值让读取该对象的页面、接口全部出错
     */
    private static Object dictKey(String dataType, Object value) {
        if (DATA_TYPE_NUMBER.equals(dataType)) {
            try {
                return Long.valueOf(value.toString().trim());
            } catch (NumberFormatException e) {
                return value.toString();
            }
        }
        return value.toString();
    }

    private static void assembleSelect(Map<String, Object> assembled, String dataType,
                                       String name, Object value, String nameKey, Object valueKey) {
        if (value instanceof String string) {
            assembled.put(name, string);
        }
        if (valueKey instanceof String || valueKey instanceof Number) {
            assembled.put(nameKey, dictKey(dataType, valueKey));
        }
    }

    private static void assembleDate(Map<String, Object> assembled, String name, Object value) {
        if (value instanceof OffsetDateTime) {
            assembled.put(name, value);
        } else if (value instanceof String string) {
            if (!string.isBlank()) {
                assembled.put(name, parseDate(string.trim()));
            }
        } else if (value instanceof Number number) {
            assembled.put(name, OffsetDateTime.ofInstant(
                    Instant.ofEpochSecond(number.longValue()), ZoneId.systemDefault()));
        }
    }

    /**
     * 解析日期字段的字符串值：带时区的完整时间（控制台的日期选择器），以及前台表单 {@code <input type="date">} 的
     * {@code 2026-11-18}、{@code <input type="datetime-local">} 的 {@code 2026-11-18T09:30}（按服务器时区）
     */
    static OffsetDateTime parseDate(String text) {
        try {
            if (text.length() <= DATE_ONLY_LENGTH) {
                return LocalDate.parse(text).atStartOfDay(ZoneId.systemDefault()).toOffsetDateTime();
            }
            TemporalAccessor parsed = DateTimeFormatter.ISO_DATE_TIME.parseBest(text, OffsetDateTime::from,
                    LocalDateTime::from);
            if (parsed instanceof OffsetDateTime offsetDateTime) {
                return offsetDateTime;
            }
            return ((LocalDateTime) parsed).atZone(ZoneId.systemDefault()).toOffsetDateTime();
        } catch (DateTimeParseException e) {
            throw new Http400Exception("Invalid date value: " + text);
        }
    }

    /**
     * {@code yyyy-MM-dd} 的长度
     */
    private static final int DATE_ONLY_LENGTH = 10;

    private static void assembleBoolean(Map<String, Object> assembled, String name, Object value) {
        if (value instanceof Boolean bool) {
            assembled.put(name, bool);
        } else if (value instanceof String string) {
            assembled.put(name, Boolean.valueOf(string));
        } else if (value instanceof Number number) {
            assembled.put(name, Boolean.valueOf(number.longValue() != 0));
        }
    }

    /**
     * 读取自定义字段的值：按字段类型转换，库里已有的值照常可读
     */
    public Map<String, Object> assembleMap(Map<String, Object> map) {
        return assembleMap(map, false);
    }

    /**
     * @param strict 保存时为 {@code true}：数字按字段的精度校验、取舍
     */
    private Map<String, Object> assembleMap(Map<String, Object> map, boolean strict) {
        Map<String, Model.Field> fieldMap = getFieldMap();
        Map<String, Object> assembled = new HashMap<>(16);
        for (Map.Entry<String, Model.Field> entry : fieldMap.entrySet()) {
            String name = entry.getKey();
            String nameKey = name + KEY_SUFFIX;
            Model.Field field = entry.getValue();
            String type = field.getType();
            String dataType = field.getDataType();
            Object value = map.get(name);
            Object valueKey = map.get(nameKey);
            switch (type) {
                case Model.TYPE_NUMBER,Model.TYPE_SLIDER:
                    assembleNumber(assembled, field, name, value, strict);
                    break;
                case Model.TYPE_DATE:
                    assembleDate(assembled, name, value);
                    break;
                case Model.TYPE_SWITCH:
                    assembleBoolean(assembled, name, value);
                    break;
                case Model.TYPE_CHECKBOX,Model.TYPE_MULTIPLE_SELECT:
                    assembleList(assembled, dataType, name, value, nameKey, valueKey);
                    break;
                case Model.TYPE_RADIO,Model.TYPE_SELECT:
                    assembleSelect(assembled, dataType, name, value, nameKey, valueKey);
                    break;
                default:
                    // 剩余数据都是必须是字符串
                    if (value != null) {
                        assembled.put(name, value.toString());
                    }
            }
        }
        return assembled;
    }

    public Map<String, Object> assembleMap(@Nullable String json) {
        if (StringUtils.isBlank(json)) {
            return Collections.emptyMap();
        }
        try {
            return assembleMap(MAPPER.readValue(json, new TypeReference<Map<String, Object>>() {
            }));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
    }

    public Map<String, Object> sanitizeMap(Map<String, Object> map, HtmlSanitizeService sanitizeService) {
        Map<String, Object> assembledMap = assembleMap(map, true);
        for (Field field : getFieldList()) {
            if (TYPE_RICH_EDITOR.equals(field.getType())) {
                String code = field.getCode();
                Object obj = assembledMap.get(code);
                if (obj instanceof String string) {
                    // 按字段配置的策略层级清理；未配置时回退到 RICH（保持旧的宽松默认）。
                    assembledMap.put(code, sanitizeService.sanitize(string, PolicyTier.fromCode(field.getPolicy())));
                }
            }
        }
        return assembledMap;
    }

    public List<String> getUrlsFromMap(Map<String, Object> map) {
        List<String> list = new ArrayList<>();
        for (Field field : getFieldList()) {
            Object obj = map.get(field.getCode());
            if (obj instanceof String string) {
                switch (field.getType()) {
                    case Model.TYPE_RICH_EDITOR,Model.TYPE_MARKDOWN_EDITOR:
                        list.addAll(HtmlParserUtils.getUrls(string));
                        break;
                    case Model.TYPE_IMAGE_UPLOAD,Model.TYPE_VIDEO_UPLOAD,Model.TYPE_AUDIO_UPLOAD,Model.TYPE_FILE_UPLOAD:
                        list.add(string);
                        break;
                    default:
                }
            }
        }
        return list;
    }

    /**
     * 把自定义字段值拆回两个 JSON 列。桶为空时也写 {@code null}：清掉最后一个值（或把字段改为大字段）后，
     * 旧列值不能残留——否则下次读取时它又回来了
     */
    public void disassembleMap(Map<String, Object> map, Consumer<@Nullable String> mainsConsumer,
                              Consumer<@Nullable String> clobsConsumer) {
        Map<String, Object> mainsMap = new HashMap<>(map.size());
        Map<String, Object> clobsMap = new HashMap<>(map.size());
        for (Field field : getFieldList()) {
            String code = field.getCode();
            String codeKey = code + KEY_SUFFIX;
            Object value = map.get(code);
            Object valueKey = map.get(codeKey);
            if (value == null) {
                continue;
            }
            if (field.isClob()) {
                clobsMap.put(code, value);
                if (valueKey != null) {
                    clobsMap.put(codeKey, valueKey);
                }
            } else {
                mainsMap.put(code, value);
                if (valueKey != null) {
                    mainsMap.put(codeKey, valueKey);
                }
            }
        }
        try {
            mainsConsumer.accept(mainsMap.isEmpty() ? null : MAPPER.writeValueAsString(mainsMap));
            clobsConsumer.accept(clobsMap.isEmpty() ? null : MAPPER.writeValueAsString(clobsMap));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 只读：由 customs 解析而来，没有 setter。不标只读的话，请求体里带着它（栏目详情原样回传时，其栏目模型、文章模型下就有）
     * Jackson 会把 getter 当 setter，往这里返回的不可变列表里添加元素，整个请求以 JSON 解析错误告终
     */
    @Schema(description = "字段定义列表（从 customs JSON 解析）")
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public List<Field> getFieldList() {
        String customs = getCustoms();
        if (StringUtils.isBlank(customs)) {
            return Collections.emptyList();
        }
        try {
            return Constants.MAPPER.readValue(customs, new TypeReference<List<Model.Field>>() {
            });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    @JsonIgnore
    public Map<String, Field> getFieldMap() {
        return getFieldList().stream().collect(Collectors.toMap(Field::getCode, field -> field));
    }

    public interface CustomHandle {
        /**
         * 处理自定义字段
         *
         * @param name  字段名称
         * @param value 字段值
         * @param field 字段属性
         */
        void execute(String name, String value, Model.Field field);
    }

    public static final class Field {
        /**
         * 字段代码：模板和接口里读取字段用的名字，即 `customs` 中的键，如 `price`。选项类字段的键值另存在“代码 + Key”下，如 `typeKey`
         */
        private String code = "";
        /**
         * 字段名称：编辑页上显示的标签
         */
        private String name = "";
        /**
         * 字段类型：`text` 单行文本、`textarea` 多行文本、`number` 计数器、`slider` 滑块、`date` 日期选择器、`color` 颜色选择器、
         * `radio` 单选框组、`checkbox` 多选框组、`select` 下拉单选、`multipleSelect` 下拉多选、`switch` 开关、
         * `imageUpload` 图片上传、`videoUpload` 视频上传、`audioUpload` 音频上传、`fileUpload` 文件上传、`richEditor` 富文本编辑器
         */
        private String type = "";
        /**
         * 数据类型：`string` 字符串、`number` 整型。计数器、滑块为 `number`；选项类字段随所绑定的字典类型，为 `number` 时键值（`代码Key`）是数字
         */
        private String dataType = DATA_TYPE_STRING;
        private String luceneField = "";
        /**
         * 是否大字段：值单独存放，适合长文本，富文本编辑器字段新加时默认开启。模板标签和公开接口不能按大字段筛选、排序
         */
        private boolean clob = false;
        /**
         * 列表中显示：控制台的文章列表、表单列表是否默认显示这一列。只对文章模型和表单模型有效
         */
        private boolean showInList = false;
        /** 必填：控制台编辑器按它校验；文章批量导入对可导入的字段同样要求 */
        private boolean required = false;
        /**
         * 精度：计数器字段保存的小数位数，0～4。大于 0 时按这个位数的小数保存；为空或 0 时只能是整数
         */
        @Nullable
        private Integer precision;
        /**
         * 字典类型ID：单选框组、多选框组、下拉单选、下拉多选的选项取自这个字典类型；其它类型为空
         */
        @Nullable
        private Long dictTypeId;
        /** HTML 清理策略层级（见 {@link PolicyTier}，不区分大小写）。仅对富文本字段有效，为空时默认 RICH。 */
        @Schema(description = "HTML 过滤策略，只对富文本编辑器字段有效，保存时按它清理 HTML：`rich` 富文本（最宽松）、"
                + "`basic` 基础（只保留基本格式、链接和图片）、`strict` 严格（只保留基本格式和 nofollow 链接），不区分大小写。"
                + "为空或无法识别时按 `rich`")
        @Nullable
        private String policy;

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getType() {
            return type;
        }

        public void setType(String type) {
            this.type = type;
        }

        @Nullable
        public Integer getPrecision() {
            return precision;
        }

        public void setPrecision(@Nullable Integer precision) {
            this.precision = precision;
        }

        @Nullable
        public Long getDictTypeId() {
            return dictTypeId;
        }

        public void setDictTypeId(@Nullable Long dictTypeId) {
            this.dictTypeId = dictTypeId;
        }

        public String getDataType() {
            return dataType;
        }

        public void setDataType(String dataType) {
            this.dataType = dataType;
        }

        /**
         * Lucene 索引字段名（内部检索实现细节）。仅在详情/后台视图暴露，匿名公开的
         * {@code /api/model} 列表与详情（{@code @JsonView(Views.List)}）不返回。
         */
        @Schema(description = "全文检索的索引字段名。保留属性，目前不使用，值为空字符串；模型列表与模型详情接口不返回")
        @JsonView(Views.Whole.class)
        public String getLuceneField() {
            return luceneField;
        }

        public void setLuceneField(String luceneField) {
            this.luceneField = luceneField;
        }

        public boolean isClob() {
            return clob;
        }

        public void setClob(boolean clob) {
            this.clob = clob;
        }

        public boolean isShowInList() {
            return showInList;
        }

        public void setShowInList(boolean showInList) {
            this.showInList = showInList;
        }

        public boolean isRequired() {
            return required;
        }

        public void setRequired(boolean required) {
            this.required = required;
        }

        @Nullable
        public String getPolicy() {
            return policy;
        }

        public void setPolicy(@Nullable String policy) {
            this.policy = policy;
        }
    }

    public static final String KEY_SUFFIX = "Key";

    public static final String TYPE_TEXT = "text";
    public static final String TYPE_TEXTAREA = "textarea";
    public static final String TYPE_NUMBER = "number";
    public static final String TYPE_DATE = "date";
    public static final String TYPE_COLOR = "color";
    public static final String TYPE_SLIDER = "slider";
    public static final String TYPE_RADIO = "radio";
    public static final String TYPE_CHECKBOX = "checkbox";
    public static final String TYPE_SELECT = "select";
    public static final String TYPE_MULTIPLE_SELECT = "multipleSelect";
    public static final String TYPE_CASCADER = "cascader";
    public static final String TYPE_SWITCH = "switch";
    public static final String TYPE_IMAGE_UPLOAD = "imageUpload";
    public static final String TYPE_VIDEO_UPLOAD = "videoUpload";
    public static final String TYPE_AUDIO_UPLOAD = "audioUpload";
    public static final String TYPE_FILE_UPLOAD = "fileUpload";
    // 语义命名，与具体编辑器实现解耦（不要用 "tinyEditor" 等实现名）。值必须与控制台自定义字段类型字符串
    // 一致，否则 sanitizeMap / getUrlsFromMap 匹配不到任何字段，富文本自定义字段将既不被过滤也不参与附件引用计数。
    public static final String TYPE_RICH_EDITOR = "richEditor";
    public static final String TYPE_MARKDOWN_EDITOR = "markdownEditor";

    public static final String DATA_TYPE_STRING = "string";
    public static final String DATA_TYPE_NUMBER = "number";
    public static final String DATA_TYPE_DATETIME = "datetime";
    public static final String DATA_TYPE_BOOLEAN = "boolean";

    /**
     * 自定义字段类型全集（控制台字段面板所提供的；{@code cascader}、{@code markdownEditor} 为历史/预留类型，
     * 已存数据仍须可读）。服务端据此校验保存的字段定义，与种子导出 {@code SeedExportFieldRules.MODEL_RULES} 同口径
     */
    public static final Set<String> FIELD_TYPES = Set.of(TYPE_TEXT, TYPE_TEXTAREA, TYPE_NUMBER, TYPE_DATE,
            TYPE_COLOR, TYPE_SLIDER, TYPE_RADIO, TYPE_CHECKBOX, TYPE_SELECT, TYPE_MULTIPLE_SELECT, TYPE_CASCADER,
            TYPE_SWITCH, TYPE_IMAGE_UPLOAD, TYPE_VIDEO_UPLOAD, TYPE_AUDIO_UPLOAD, TYPE_FILE_UPLOAD,
            TYPE_RICH_EDITOR, TYPE_MARKDOWN_EDITOR);

    /**
     * 全局设置模型（固定 ID 1）、用户模型（固定 ID 2）：模型类型与行一一对应，服务端按 ID 取用，
     * 控制台不提供新增，删除接口拒绝
     */
    public static final String MODEL_TYPE_GLOBAL = "global";
    public static final String MODEL_TYPE_SITE = "site";
    public static final Long CONFIG_MODEL_ID = 1L;
    public static final Long USER_MODEL_ID = 2L;
    /**
     * 表单模型类型（{@code FormType.MODEL_TYPE} 位于 ext 包；core 不反向依赖，此处以字面量对齐）
     */
    private static final String FORM_MODEL_TYPE = "form";
    /**
     * 模型类型全集（article/channel/topic/blockItem/form/user/site/global）
     */
    public static final Set<String> MODEL_TYPES = Set.of(Article.MODEL_TYPE, Channel.MODEL_TYPE, Topic.MODEL_TYPE,
            Block.MODEL_TYPE, FORM_MODEL_TYPE, User.MODEL_TYPE, MODEL_TYPE_SITE, MODEL_TYPE_GLOBAL);
    /**
     * 单例模型类型：每种只有一个系统行
     */
    public static final Set<String> SINGLETON_MODEL_TYPES = Set.of(MODEL_TYPE_GLOBAL, User.MODEL_TYPE);
    public static final Set<Long> SYSTEM_MODEL_IDS = Set.of(CONFIG_MODEL_ID, USER_MODEL_ID);

    public static final String NOT_FOUND = "Model not found. ID: ";
}