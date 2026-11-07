package cn.enlev.ainb.module.qlzg.controller.admin.fielddef.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

/**
 * 管理后台 - 扩展字段定义新增 / 修改 Request VO
 *
 * <h3>🔴 这个 VO 上<b>没有</b> {@code ruleVisible}</h3>
 * 不是漏了。那一列恒为 0，是「扩展字段不许被复核规则读」这条铁律的载体
 * （理由见 {@code QlzgFieldDefDO} 的类注释第三条）。
 * 让它能从入参传进来，铁律就只剩前端那道拦截，而一个 {@code curl} 就能绕过 ——
 * 绕过之后的表现<b>不是报错</b>，是某条复核规则开始依赖一个机构随时可以改名、
 * 停用、换控件类型的字段，而那份报告要在 30 年后被调出来举证。
 *
 * <h3>🔴 字段名刻意与 DO 不同名：{@link #options} ↔ {@code optionsJson}、
 * {@link #validateRule} ↔ {@code validateJson}</h3>
 * DO 上是 JSON <b>原文字符串</b>（保真存，见 {@code QlzgFieldDefDO} 的类注释第二条），
 * VO 上是解析后的对象。不同名是为了让 {@code BeanUtils.toBean} <b>拷不过去</b> ——
 * 它底层是 hutool 的 {@code BeanUtil.toBean}，遇到类型不匹配不会跳过而是<b>试着转换</b>：
 * {@code String → Map} 会走一条谁也说不清的路径，最坏的结果是存进去一段
 * 按逗号切碎的字符串，而不是一个报错。装配一律显式写，见
 * {@code QlzgFieldDefController#toRespVO} 那一段注释。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 扩展字段定义新增 / 修改 Request VO")
@Data
public class QlzgFieldDefSaveReqVO {

    @Schema(description = "编号，修改时必填", example = "1024")
    private Long id;

    @Schema(description = "宿主实体类型，见 QlzgEntityTypeEnum。🔴 创建后不可修改",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "QLZG_PROJECT")
    @NotBlank(message = "宿主实体类型不能为空")
    private String entityType;

    @Schema(description = "字段标识，即 ext_json 里的 key。🔴 创建后不可修改；小写字母开头，后接小写字母/数字/下划线",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "inner_risk_level")
    @NotBlank(message = "字段标识不能为空")
    @Size(max = 64, message = "字段标识不能超过 64 个字符")
    private String fieldKey;

    @Schema(description = "界面显示名，可修改。服务端报错文案一律用这一列，不用字段标识",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "内部风险等级")
    @NotBlank(message = "字段显示名不能为空")
    @Size(max = 64, message = "字段显示名不能超过 64 个字符")
    private String fieldLabel;

    @Schema(description = "控件类型，必须是控件契约（contractVersion 2）里 supported=true 且 caps.field=true 的那一批；"
                    + "🔴 group（分组/子表）一律拒绝",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "select")
    @NotBlank(message = "控件类型不能为空")
    private String widgetType;

    @Schema(description = "是否必填。🔴 前端只做 UX，权威校验在服务端", example = "true")
    private Boolean required;

    @Schema(description = "控件的选项与 props，形状与 infra_form_design.form_fields 里的同名字段一致。"
                    + "传 null 或空对象表示清空", example = "{\"options\":[{\"label\":\"高\",\"value\":\"HIGH\"}]}")
    private Map<String, Object> options;

    @Schema(description = "服务端校验规则，形状是 CrossFieldRule（取 must 与 message），求值走 LogicRuleEvaluator。"
                    + "传 null 或空对象表示清空", example = "{\"must\":{\"relation\":\"AND\",\"items\":[]},\"message\":\"…\"}")
    private Map<String, Object> validateRule;

    @Schema(description = "表单与 Excel 导出的列顺序。新增时不传则排在最后", example = "10")
    private Integer sort;

    @Schema(description = "渲染场景：FORM 新增/编辑、DETAIL 详情、BOTH 两者。不传按 BOTH", example = "BOTH")
    private String scene;

    @Schema(description = "是否进 Excel 导出。🔴 导出是扩展字段唯一的批量出口：ext_json 不可索引，列表页不能按它筛选",
            example = "true")
    private Boolean exportable;

    @Schema(description = "是否启用。🔴 停用不物删，且停用后详情页仍显示历史值", example = "true")
    private Boolean enabled;

}
