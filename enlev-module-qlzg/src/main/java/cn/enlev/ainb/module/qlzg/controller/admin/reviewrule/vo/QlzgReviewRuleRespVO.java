package cn.enlev.ainb.module.qlzg.controller.admin.reviewrule.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 管理后台 - 复核规则定义 Response VO
 *
 * <h3>🔴 {@code exprParams} 是<b>原文字符串</b>，不是解析后的 {@code Map}</h3>
 * 与 {@code QlzgFieldDefRespVO} 刻意把 DO 的 {@code optionsJson} 换成 VO 的 {@code options}
 * （{@code Map}）<b>相反</b>。两侧不同名的那套做法在这里不适用，理由是这一列的读者是<b>人</b>：
 * 配置页上它是一个 JSON 文本框，技术负责人要照着原文改一个阈值。
 * 解析成 {@code Map} 再回传会带来两处损失 ——
 * ① 键序变了（{@code LinkedHashMap} 保序，但 {@code JsonUtils} 反序列化不保证），
 * 于是「打开表单→什么都不改→点保存」会产生一次<b>假的</b>内容变更，
 * 而 {@code rule_set_version} 是内容指纹、它对这种变更<b>照实响应</b>，
 * 档案里就多出一个谁也没做过的规则变更点；
 * ② 数字会被重新格式化（{@code 0.20} → {@code 0.2}），同上。
 *
 * <p>⚠️ 原文里的坏 JSON <b>不</b>在读出时降级：那一列是 {@code json} 类型，
 * MySQL 自己就不让坏 JSON 进去，所以能读出来的一定是合法的。
 * 与 {@code qlzg_field_def.validate_json}（{@code text} 列，可能被手工改坏）不同。
 *
 * <h3>🔴 {@code enabled} 只读，没有任何端点能改它</h3>
 * 理由全文见 {@code QlzgReviewRuleService} 的类注释（§11.9.2.7 第 1 条：不设单条规则的开关）。
 * 这一列仍然要发出去，因为配置页要用它回答「为什么这 20 条是灰的」——
 * 而答案在 {@link #referencedFacts} 与事实词表的 {@code available} 里。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 复核规则定义 Response VO")
@Data
public class QlzgReviewRuleRespVO {

    @Schema(description = "编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long id;

    @Schema(description = "规则码，全局唯一（uk_rule_code 不含 tenant_id 也不含 deleted）。🔴 创建后不可修改",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "R12")
    private String ruleCode;

    @Schema(description = "规则名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "工期与评估基准日的自洽")
    private String ruleName;

    @Schema(description = "规则说明", example = "开工日期晚于评估基准日的，属于事实矛盾")
    private String description;

    @Schema(description = "法域码，6 个之一，见 QlzgLawDomainEnum",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "STANDARD")
    private String lawDomain;

    @Schema(description = "法域中文名", requiredMode = Schema.RequiredMode.REQUIRED, example = "中评协执业准则")
    private String lawDomainName;

    @Schema(description = "本行法域允许的严重度上限。🔴 EXPERT_GUIDE 的上限是 WARN——"
                    + "专家指引是建议性的，拿它 BLOCK 住一份报告等于把建议当法律。"
                    + "配置页用它把不该出现的档位直接置灰，而不是等人点保存再报错",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "BLOCK")
    private String severityCeiling;

    @Schema(description = "准则条款依据，→ qlzg_standard_clause。ORG_INTERNAL 可以为空"
                    + "（机构内部制度没有外部条款可引）",
            example = "中评协〔2018〕35号 第十四条")
    private String clauseRef;

    @Schema(description = "严重度码：BLOCK / WARN / INFO", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "BLOCK")
    private String severity;

    @Schema(description = "严重度中文名", requiredMode = Schema.RequiredMode.REQUIRED, example = "阻断")
    private String severityName;

    @Schema(description = "判定表达式（aviator）。🔴 不得引用 ext. 路径；"
                    + "引用的每一个事实都必须在词表里且本版本算得出来",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "project.daysBetweenStartAndBase <= p.maxDays")
    private String expr;

    @Schema(description = "阈值参数的 JSON 原文，形状是一个对象。🔴 原样回传，不解析——"
                    + "理由见本 VO 类注释第一段",
            example = "{\"maxDays\": 30}")
    private String exprParams;

    @Schema(description = "判定目标：FIELD / SECTION / CALC / REPORT。"
                    + "它决定命中行落在哪个锚点上，而锚点决定工作台上「定位」按钮能不能点",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "REPORT")
    private String targetKind;

    @Schema(description = "判定目标中文名", requiredMode = Schema.RequiredMode.REQUIRED, example = "报告")
    private String targetKindName;

    @Schema(description = "命中信息模板，${...} 里可以引用事实与 p. 参数。"
                    + "🔴 里面每一个占位符都必须解析得出来，否则保存被拒——"
                    + "运行期刻意不拦这件事（一个文案笔误不该升级成整次复核 FAILED），所以保存期是它唯一的闸",
            example = "工期 ${project.daysBetweenStartAndBase} 天，超过上限 ${p.maxDays} 天")
    private String messageTemplate;

    @Schema(description = "修改建议模板，口径同 messageTemplate",
            example = "核对施工合同与开工令，确认开工日期是否录入有误")
    private String suggestionTemplate;

    @Schema(description = "是否启用：1 跑、0 不跑（非 0 一律当跑，见 QlzgReviewRuleDO#runsNow）。"
                    + "🔴 只读，没有端点能改它",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Integer enabled;

    @Schema(description = "本条 expr 与两个模板引用到的事实名（不含 p. 参数）。"
                    + "配置页用它回答「这条规则为什么是灰的」——把这里列出的名字拿去和事实词表的 "
                    + "available 一比就知道了",
            example = "[\"project.daysBetweenStartAndBase\"]")
    private List<String> referencedFacts;

    @Schema(description = "执行顺序，越小越先", requiredMode = Schema.RequiredMode.REQUIRED, example = "10")
    private Integer sort;

    @Schema(description = "是否平台预置（tenant_id = 0）。🔴 true 时本行只读："
                    + "改不了、也删不掉，理由见 REVIEW_RULE_PLATFORM_IMMUTABLE",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean platform;

    @Schema(description = "创建时间", requiredMode = Schema.RequiredMode.REQUIRED)
    private LocalDateTime createTime;

}
