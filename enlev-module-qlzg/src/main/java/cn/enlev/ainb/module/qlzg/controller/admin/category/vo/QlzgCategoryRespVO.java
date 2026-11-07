package cn.enlev.ainb.module.qlzg.controller.admin.category.vo;

import cn.enlev.ainb.module.qlzg.service.category.QlzgMaterialChecklistItem;
import cn.enlev.ainb.module.qlzg.service.category.QlzgMethodCodes;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 评估品类详情 Response VO
 *
 * <h3>🔴 五要素里只出三个，另两个刻意不出</h3>
 * 出：{@code paramSchema}（I1 的标的属性表单要用）、{@code materialChecklist}（I1 的缺件清单要用）、
 * {@code methodCodes}（I1 的方法提示要用）、{@code standardCodes}（详情页要显示依据）。
 * 不出：{@code sectionSchema}（章节子树）与 {@code caseRecallLayers} / {@code caseScoreWeights}。
 *
 * <p>不出的理由不是「还没写」，是<b>它们的消费方还不存在</b>：
 * {@code sectionSchema} 只有 I4 的报告模板设计器读得懂，
 * {@code caseRecallLayers} 只有 I2 的案例召回读得懂。
 * 提前把它们塞进响应体，前端就会照着渲染一个<b>只能看不能改、改了也没人读</b>的面板，
 * 而用户在上面花的时间是纯浪费 —— 更糟的是他会以为改了会生效。
 *
 * <h3>🔴 出的是解析后的对象，不是原始 JSON 字符串</h3>
 * 让前端 {@code JSON.parse} 一份数据库里的 JSON，等于把 schema 的键名约定
 * （{@code default_strategy} 还是 {@code defaultStrategy}？{@code item_code} 还是 {@code code}？）
 * 复制一份到前端。脚本 06 处置 3 记着这件事：同一个键在方案里有三个名字。
 * 解析放后端一处，前端拿到的一律是 camelCase。
 *
 * <h3>🔴 {@code paramSchema} 出全部三个 scope，不过滤</h3>
 * 前端按 {@code scope} 自己分派：标的属性表单取 {@code SUBJECT_ATTR}，
 * I3 的参数录入取 {@code PARAM}，I4 的报告字段取 {@code REPORT_FIELD}。
 * 拆成三个接口会让「打开一个品类详情」变成三次请求，
 * 而这三份数据来自同一列、同一次解析。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估品类详情 Response VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgCategoryRespVO extends QlzgCategorySimpleRespVO {

    @Schema(description = "状态：0 停用 / 1 启用", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Integer status;

    @Schema(description = "是否平台预置品类（tenant_id = 0）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "true")
    private Boolean platform;

    @Schema(description = "① 准则包：准则码列表", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<String> standardCodes;

    @Schema(description = "③ 方法集", requiredMode = Schema.RequiredMode.REQUIRED)
    private QlzgMethodCodes methodCodes;

    @Schema(description = "④ 参数 schema，含 SUBJECT_ATTR / PARAM / REPORT_FIELD 三类",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<QlzgParamSchemaItem> paramSchema;

    @Schema(description = "必备资料清单，缺件检测的依据", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<QlzgMaterialChecklistItem> materialChecklist;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

}
