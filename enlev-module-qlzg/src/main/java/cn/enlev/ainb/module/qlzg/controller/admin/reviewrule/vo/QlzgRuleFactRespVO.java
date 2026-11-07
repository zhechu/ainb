package cn.enlev.ainb.module.qlzg.controller.admin.reviewrule.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 管理后台 - 规则可用事实 Response VO
 *
 * <p>事实词表（{@code QlzgRuleFactKeys.all()}）的一行。给规则配置页的「可用事实」选择器用。
 *
 * <h3>🔴 为什么要把词表整个交出去，而不是让人去读脚本 07</h3>
 * {@code expr} 是自由文本，写错一个事实名的后果<b>不是</b>报错：
 * {@code QlzgRuleFactKeys.of(key)} 对不认识的键返回 {@code null}、从不抛，
 * 于是那条规则在运行时取不到值 → aviator 抛 → 一行 {@code error} → 整次运行 {@code FAILED}
 * → 这个机构的<b>每一份</b>报告都定不了稿。
 * 而配置页上那条规则看着完全正常。
 *
 * <p>保存期校验（{@code REVIEW_RULE_FACT_UNAVAILABLE}）拦得住「词表里没有」与
 * 「有但本版本算不出来」两种，但它是在<b>点保存之后</b>才响的。
 * 把词表连同 {@link #note} 一起摆在选择器里，是让配置的人<b>根本不必猜</b>：
 * {@code note} 写的就是数据源（哪张表哪一列），
 * 而 {@link #available} 为 {@code false} 的那些行会显示成灰色并写明「谁在哪个迭代供上它」——
 * 那 20 条平台规则之所以出厂就是 {@code enabled = 0}，原因正是这一列。
 *
 * <h3>⚠️ {@link #note} 是<b>用户文案</b>，原样显示，不许再加工</h3>
 * 它由 {@code QlzgUserFacingTextGuardTest} 守着不带 {@code 🔴} / {@code <b>} 这类源码标记。
 * 前端直接渲染纯文本即可（要强调就用「」或【】，词表里本来就是这么写的）。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 规则可用事实 Response VO")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class QlzgRuleFactRespVO {

    @Schema(description = "事实名，即 expr 里写的点号路径。🔴 章节类的第二段是 env 码不是真码："
                    + "库里存 S07-1，expr 里只能写 sections.S07_1（aviator 解析不了连字符）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "sections.missingRequiredCount")
    private String key;

    @Schema(description = "所属根，16 个之一（15 个事实根 + p）。给选择器分组用",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "sections")
    private String root;

    @Schema(description = "值类型：COUNT 计数 / BOOL 布尔 / TEXT 文本 / NUMBER 参与算术的数 / DATE 日期 / LIST 字符串数组。"
                    + "写 expr 时的比较运算符由它决定——COUNT 与 NUMBER 可以和数字比，TEXT 只能调 string 函数",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "COUNT")
    private String kind;

    @Schema(description = "本版本算不算得出来。🔴 false 时引用它的规则一律拒绝保存"
                    + "（REVIEW_RULE_FACT_UNAVAILABLE），因为放行等于让整次复核 FAILED",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean available;

    @Schema(description = "数据源说明（available=true）或「谁在哪个迭代供上它」（available=false）。"
                    + "🔴 这是用户文案，原样显示",
            requiredMode = Schema.RequiredMode.REQUIRED,
            example = "QlzgSectionSchema.flatten() 里 required=true 的节点 与 qlzg_report_section 的树做差集")
    private String note;

}
