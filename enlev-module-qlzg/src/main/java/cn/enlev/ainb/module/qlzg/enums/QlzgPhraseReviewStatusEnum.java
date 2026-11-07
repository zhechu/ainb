package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 话术的质量闸：{@code qlzg_phrase.review_status}
 *
 * <h3>🔴 只有 {@link #APPROVED} 进候选，但 {@link #DRAFT} <b>不过滤掉</b>，是沉底</h3>
 * 打分公式（§11.6.2）的最后一项是
 * {@code - (review_status ≠ APPROVED ? 1000 : 0)}。
 * 🔴 减 1000 而不是 {@code WHERE review_status = 'APPROVED'}，
 * 理由写在规格原话里：「未审核话术直接沉底，不是过滤掉 ——
 * <b>让管理员看得见积压</b>」。
 * 过滤掉的话，话术库里躺着 200 条没人审的草稿，界面上一个都看不见，
 * 于是「积压」这件事永远不进入任何人的视野，而那 200 条正是
 * M0 覆盖率上不去的原因（§11.6.6 承认长尾约 10–20%）。
 *
 * <h3>🔴 审核流在 I26，MVP 期 {@link #APPROVED} 由技术负责人在话术库页直接点</h3>
 * 所以 {@code reviewed_by} / {@code reviewed_at} 两列 MVP 就要写 ——
 * 一份法定报告里的段落来自哪条话术、那条话术谁批的，
 * 是质询现场会问的链条，事后补不上。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgPhraseReviewStatusEnum {

    /**
     * 草稿。🔴 沉底不过滤，见类注释
     */
    DRAFT("DRAFT", "待审核"),

    /**
     * 已审核通过。唯一进候选的一档（{@code PHRASE_NOT_APPROVED}）
     */
    APPROVED("APPROVED", "已通过"),

    /**
     * 已驳回。🔴 与 {@link #DRAFT} 同样沉底，但语义不同：
     * DRAFT 是「还没人看」，REJECTED 是「看过了，不行」。
     * 合成一档的话，管理员分不清「积压」与「废稿」，
     * 而前者要催审、后者要删
     */
    REJECTED("REJECTED", "已驳回"),
    ;

    private final String status;
    private final String description;

    public static QlzgPhraseReviewStatusEnum of(String status) {
        for (QlzgPhraseReviewStatusEnum item : values()) {
            if (item.status.equals(status)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 能不能作为候选写进报告
     */
    public boolean usable() {
        return this == APPROVED;
    }

}
