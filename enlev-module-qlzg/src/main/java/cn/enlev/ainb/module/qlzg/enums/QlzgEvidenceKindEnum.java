package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 案例佐证材料的类型：{@code qlzg_case.evidence_kind}
 *
 * <h3>🔴 这五个值必须与 {@code CASE_EVIDENCE_REQUIRED} 的文案一字不差</h3>
 * 那条错误码的文案是「手动录入的案例必须上传证据附件
 * （截图 / 合同 / 中介证明 / 拍卖成交确认书 / 历史报告之一）」，
 * 五个括号里的词就是本枚举的五个 {@code description}。
 * 文案与枚举是同一份事实的两处拷贝：改了一边不改另一边，
 * 用户按错误提示上传了一份「评估委托书」，系统照样说不合法，
 * 而他看不出自己哪里错了（界面上是下拉框，下拉框里没有那一项）。
 *
 * <h3>🔴 为什么是「五选一」而不是「必须是最强的那种」</h3>
 * 实务里能拿到的证据强弱差别极大：司法拍卖有成交确认书（最强），
 * 中介口头报价只有一张聊天截图（最弱）。平台<b>不</b>按强度拒绝录入 ——
 * 拒绝的后果是评估师把弱证据的案例记在自己电脑的 Excel 里，
 * 那才是真的失控。处置是分级：证据类型进 {@code score_detail} 的
 * 「来源可信度」项（§11.2.4 里 {@code source_type=API|DISCLOSURE} 加 8 分那一条的同类），
 * 且 R47 生成的披露文本里<b>明写</b>证据类型 ——
 * 「来源：人工录入，佐证类型：截图」与「佐证类型：拍卖成交确认书」
 * 在报告里读起来完全不同，这就是分级的落点。
 *
 * <h3>🔴 {@link #HISTORY_REPORT} 有一个自指的坑</h3>
 * 用自己以前做过的报告当案例证据，是把「我上次这么估的」当成「市场这么成交的」。
 * 它合法（历史报告确实是可核验的书面材料），但它的 {@code transaction_price}
 * 往往是<b>评估值</b>而不是<b>成交价</b>，两者可以差 20%。
 * 所以选这一类时前端要把「成交价」标签改成「成交价 / 评估值」并要求在
 * {@code remark} 里写明取的是哪一个 —— 不改标签的话，评估师会照着字段名填评估值，
 * 而这条案例随后进入召回、参与打分、被比较法引用，全程没有一处能发现。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgEvidenceKindEnum {

    /** 截图（挂牌页、聊天记录、中介 App 页面）—— 最弱，但最常见 */
    SCREENSHOT("SCREENSHOT", "截图"),

    /** 合同（买卖合同、成交合同） */
    CONTRACT("CONTRACT", "合同"),

    /** 中介证明（中介机构出具的成交证明 / 盖章的报价单） */
    AGENT_CERT("AGENT_CERT", "中介证明"),

    /** 拍卖成交确认书（司法拍卖，最强的一类） */
    AUCTION_RECORD("AUCTION_RECORD", "拍卖成交确认书"),

    /** 历史报告（本机构或他机构的既有评估报告，见类注释里那个自指的坑） */
    HISTORY_REPORT("HISTORY_REPORT", "历史报告"),
    ;

    private final String type;
    private final String description;

    public static QlzgEvidenceKindEnum of(String type) {
        for (QlzgEvidenceKindEnum item : values()) {
            if (item.type.equals(type)) {
                return item;
            }
        }
        return null;
    }

}
