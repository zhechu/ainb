package cn.enlev.ainb.module.qlzg.controller.admin.fielddef.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 管理后台 - 扩展字段定义 Response VO
 *
 * <h3>🔴 {@link #options} 与 {@link #validateRule} 出的是<b>解析后的对象</b>，不是 JSON 字符串</h3>
 * 与 {@code QlzgCategoryRespVO} 同一条口径：让前端 {@code JSON.parse} 一份库里的 JSON，
 * 等于把键名约定复制一份到前端。这两列的形状<b>本来就与前端已有的一份副本同源</b>
 * （{@code options} ↔ {@code infra_form_design.form_fields}、
 * {@code validateRule} ↔ {@code src/components/FormValidation/types.ts}），
 * 后端解析一次，两侧拿到的就是同一个对象，不必各自记住「键名到底是驼峰还是下划线」。
 *
 * <p>⚠️ 由此推出装配纪律：<b>不能用 {@code BeanUtils.toBean(DO, RespVO)}</b>，
 * 必须逐字段显式装配。理由见 {@code QlzgCategoryController#toRespVO} 那一段 ——
 * 同名字段一侧是 {@code String}、一侧是 {@code Map}，hutool 不会跳过而会试着转换，
 * 最坏的结果是一段按逗号切碎的字符串进了响应体，而<b>不报错</b>。
 * 这里两侧刻意<b>不同名</b>（DO 是 {@code optionsJson}），让误用连编译都过不去。
 *
 * <h3>🔴 这个 VO 上<b>没有</b> {@code ruleVisible}</h3>
 * 它恒为 0（{@code QlzgFieldDefDO#RULE_VISIBLE_NEVER}），出给前端是一个常量。
 * 而「这个字段不能被复核规则引用」这句话该由<b>规则编辑器</b>在用户挑字段时说出来 ——
 * 那里根本不列扩展字段（I5），比在字段列表里挂一个永远是 0 的锁形图标更容易被理解。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 扩展字段定义 Response VO")
@Data
public class QlzgFieldDefRespVO {

    @Schema(description = "编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long id;

    @Schema(description = "宿主实体类型，见 QlzgEntityTypeEnum", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "QLZG_PROJECT")
    private String entityType;

    @Schema(description = "字段标识，即 ext_json 里的 key。创建后不可修改",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "inner_risk_level")
    private String fieldKey;

    @Schema(description = "界面显示名", requiredMode = Schema.RequiredMode.REQUIRED, example = "内部风险等级")
    private String fieldLabel;

    @Schema(description = "控件类型", requiredMode = Schema.RequiredMode.REQUIRED, example = "select")
    private String widgetType;

    @Schema(description = "控件的显示名，取自控件契约。🔴 让前端不必为了显示一个名字去拉全部 63 个控件的契约",
            example = "下拉框")
    private String widgetLabel;

    @Schema(description = "是否必填", requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean required;

    @Schema(description = "控件的选项与 props，解析后的对象。库里是 JSON 原文", example = "{}")
    private Map<String, Object> options;

    @Schema(description = "服务端校验规则（CrossFieldRule 形状），解析后的对象。库里是 JSON 原文", example = "{}")
    private Map<String, Object> validateRule;

    @Schema(description = "表单与 Excel 导出的列顺序", requiredMode = Schema.RequiredMode.REQUIRED, example = "10")
    private Integer sort;

    @Schema(description = "渲染场景：FORM / DETAIL / BOTH", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "BOTH")
    private String scene;

    @Schema(description = "是否进 Excel 导出", requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean exportable;

    @Schema(description = "是否启用。🔴 false 不代表「可以删掉」：详情页仍显示历史值并标注（已停用字段）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean enabled;

    @Schema(description = "是否平台预置（tenant_id = 0）。true 时前端把整行设为只读，而不是隐藏编辑按钮",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean platform;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

}
