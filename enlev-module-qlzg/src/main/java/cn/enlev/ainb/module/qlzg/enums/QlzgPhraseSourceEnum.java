package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 话术的来源：{@code qlzg_phrase.source}
 *
 * <h3>🔴 {@link #FROM_AI_EDITED} 是 M2 反哺 M0 的<b>唯一</b>通道</h3>
 * §11.6.2 的设计原则 #12（私有数据优先）：M2 生成的段落被评估师<b>改好</b>之后，
 * 一键沉淀为机构话术，下次 M0 就能直接用。
 * 🔴 这是「越用越便宜」的机制 —— 用得越久，长尾段落越少，
 * 需要调 LLM 的比例越低。与 {@code qlzg_account_mapping.mapping_source=HISTORY}
 * 是同一个正反馈形状。
 *
 * <h3>🔴 关键词是「<b>改好</b>」，不是「生成」</h3>
 * AI 原样生成的段落<b>不</b>进话术库。理由与闸 A 同源：
 * 一条没人看过的 AI 段落进了话术库，它就从「一次性的、要标红确认的内容」
 * 变成「M0 下不标红的、可复用的<b>依据</b>」——
 * 而 {@code source_type=PHRASE} 是不标红的（只有 AI 与 DEFAULT 标红）。
 * 🔴 那条通道会让 AI 的文字绕过 R16 进入此后每一份报告。
 * 所以沉淀动作必须由人触发，且触发人写进 {@code creator}。
 *
 * <h3>🔴 打分公式不在本枚举上</h3>
 * {@code (source = FROM_AI_EDITED ? 2 : 0)} 这一项连同其余四项
 * 全部集中在 I4-c 的打分器里。拆到枚举上的后果是「一个公式五个地方」，
 * 改权重时漏一处，而排序不会报错，只会悄悄变。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgPhraseSourceEnum {

    /**
     * 人工编写。🔴 I4 的 56 条种子全部是这一档，且全部带 {@code clause_ref}
     */
    MANUAL("MANUAL", "人工编写"),

    /**
     * 从 AI 生成结果改写沉淀而来，见类注释
     */
    FROM_AI_EDITED("FROM_AI_EDITED", "AI 改写沉淀"),
    ;

    private final String source;
    private final String description;

    public static QlzgPhraseSourceEnum of(String source) {
        for (QlzgPhraseSourceEnum item : values()) {
            if (item.source.equals(source)) {
                return item;
            }
        }
        return null;
    }

}
