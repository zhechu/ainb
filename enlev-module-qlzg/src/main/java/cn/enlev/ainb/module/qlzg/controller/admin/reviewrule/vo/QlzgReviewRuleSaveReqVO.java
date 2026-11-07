package cn.enlev.ainb.module.qlzg.controller.admin.reviewrule.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理后台 - 复核规则定义新增 / 修改 Request VO
 *
 * <h3>🔴 本 VO <b>没有</b> {@code enabled}、{@code tenantId}、{@code platform} 三个字段</h3>
 * <ul>
 *   <li>{@code enabled}：§11.9.2.7 第 1 条<b>不设单条规则的开关</b>。
 *       「这条规则老是误报」的出路是命中之后<b>逐条豁免</b>并写 {@code waive_reason}
 *       （那是要留 30 年、且要署名的），不是把它关掉 ——
 *       关掉之后它在档案里与「从来没存在过」长得一模一样。
 *       平台那 20 条出厂就是 {@code enabled = 0} 的，原因也不是「平台不想跑」，
 *       而是<b>它们读的事实在本版本没有数据源</b>，放开就等于让整次复核 FAILED。</li>
 *   <li>{@code tenantId}：归属由服务端从登录上下文取。
 *       收下来的话就等于允许「替别的机构立一条规则」，
 *       而 {@code law_domain} 那列会把机构内部制度说成法定要求。</li>
 *   <li>{@code platform}：那是 {@code tenant_id = 0} 的推论，不是一个可以提交的属性。</li>
 * </ul>
 *
 * <h3>🔴 长度上限写在注解上、内容合法性写在 Service 里，这个分工是刻意的</h3>
 * 长度是<b>列宽</b>这一件事，与业务无关，注解放行不了也误伤不了；
 * 而「严重度不得超过法域上限」「事实必须算得出来」「占位符必须解析得出来」
 * 都要读别的行或别的常量才能判，注解写不了。
 * ⚠️ 与 {@code QlzgReviewRunWaiveReqVO}「一个注解都不加」的做法<b>不同而结论一致</b>：
 * 那一个 VO 之所以把字数也收进 Service，是因为它要保证「授权在前、输入在后」，
 * 而豁免的授权判据（不得是本项目承办评估师）是<b>改不动</b>的身份；
 * 这里的授权判据只有一个权限点，403 一眼就懂，不存在「先退一次字数、再撞一堵改不动的墙」。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 复核规则定义新增 / 修改 Request VO")
@Data
public class QlzgReviewRuleSaveReqVO {

    @Schema(description = "编号，修改时必填。🔴 平台预置行（tenant_id = 0）一律拒绝修改", example = "1024")
    private Long id;

    @Schema(description = "规则码。大写字母开头，只含大写字母/数字/下划线/连字符，2–16 个字符。"
                    + "🔴 全局唯一（含平台预置与本机构已删除的行），且创建后不可修改",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "ORG-01")
    @NotBlank(message = "规则码不能为空")
    @Size(max = 16, message = "规则码不能超过 16 个字符")
    private String ruleCode;

    @Schema(description = "规则名称。🔴 工作台上给人看的就是这一列，不是规则码",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "本所规定：编号必须按本所制度来")
    @NotBlank(message = "规则名称不能为空")
    @Size(max = 128, message = "规则名称不能超过 128 个字符")
    private String ruleName;

    @Schema(description = "规则说明", example = "本所制度第 3.2 条：报告编号须含年份与序号")
    @Size(max = 500, message = "规则说明不能超过 500 个字符")
    private String description;

    @Schema(description = "法域。🔴 机构自建规则只能是 ORG_INTERNAL——"
                    + "传别的值会被拒绝（REVIEW_RULE_LAW_DOMAIN_FORCED），"
                    + "因为那等于让一家机构的内部习惯在 30 年档案里自称法定要求",
            example = "ORG_INTERNAL")
    @Size(max = 24, message = "法域不能超过 24 个字符")
    private String lawDomain;

    @Schema(description = "准则条款依据。ORG_INTERNAL 可以不填；填了也不做外键校验"
                    + "（机构内部制度引的是自己的文件，不在 qlzg_standard_clause 里）",
            example = "本所《报告编制管理办法》第 3.2 条")
    @Size(max = 128, message = "准则条款依据不能超过 128 个字符")
    private String clauseRef;

    @Schema(description = "严重度：BLOCK / WARN / INFO。🔴 不得超过法域上限"
                    + "（EXPERT_GUIDE 的上限是 WARN；ORG_INTERNAL 可以到 BLOCK）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "WARN")
    @NotBlank(message = "严重度不能为空")
    @Size(max = 8, message = "严重度不能超过 8 个字符")
    private String severity;

    @Schema(description = "判定表达式（aviator）。🔴 不能为空：一条 enabled=1 却没有表达式的规则"
                    + "会在运行时炸成 error 行，进而让整次复核 FAILED、这个机构的每一份报告都定不了稿",
            requiredMode = Schema.RequiredMode.REQUIRED,
            example = "string.contains(report.reportNo, p.requiredPrefix)")
    private String expr;

    @Schema(description = "阈值参数的 JSON 原文，必须是一个对象（不是数组、不是标量）。"
                    + "🔴 键名要与 expr 里写的 p.xxx 对得上；"
                    + "banPhrases / compoundPhrases 这两个键由 Java 读而不是 expr 读，"
                    + "它们必须是非空的字符串数组",
            example = "{\"requiredPrefix\": \"启凌估字\"}")
    private String exprParams;

    @Schema(description = "判定目标：FIELD / SECTION / CALC / REPORT。不传按 REPORT。"
                    + "🔴 它要与 expr 引用的事实对得上：写成 SECTION 却不引用任何 sections.* 的话，"
                    + "命中行推不出章节锚点，工作台上的「定位」按钮就是不可点的",
            example = "REPORT")
    @Size(max = 16, message = "判定目标不能超过 16 个字符")
    private String targetKind;

    @Schema(description = "命中信息模板。🔴 里面每一个 ${...} 都必须解析得出来（事实名或 p. 参数名），"
                    + "否则保存被拒——运行期刻意把解析不出来的占位符原样留着，"
                    + "于是一条 BLOCK 命中会印出「建筑面积 ${fields.building_area.rendered} 与…」这种半成品",
            example = "报告编号「${report.reportNo}」不含本所要求的前缀「${p.requiredPrefix}」")
    @Size(max = 1000, message = "命中信息模板不能超过 1000 个字符")
    private String messageTemplate;

    @Schema(description = "修改建议模板，口径同命中信息模板",
            example = "按本所《报告编制管理办法》第 3.2 条重编报告号")
    @Size(max = 1000, message = "修改建议模板不能超过 1000 个字符")
    private String suggestionTemplate;

    @Schema(description = "执行顺序，越小越先。不传按 0。🔴 它不影响判定结论，只影响工作台上的排列",
            example = "1000")
    private Integer sort;

}
