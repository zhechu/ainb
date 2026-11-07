package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 案例的来源类型：{@code qlzg_case.source_type}
 *
 * <h3>🔴 手动录入是<b>一等公民</b>，不是「脏数据」的委婉说法</h3>
 * 方案 §1.4 把这件事从「兜底方案」提升成 MVP 的核心卖点，理由是一条市场事实：
 * 中小评估机构<b>本来就没有数据库订阅</b>。评估师找案例的实际动作是上贝壳 / 链家 / 安居客
 * 看挂牌、上阿里拍卖 / 京东拍卖看司法成交、找同行要、翻自己以前做过的报告，
 * 找到之后手动敲进 Excel，再手敲进 Word 报告。
 * 所以本平台的价值主张不是「我帮你找案例」，而是
 * <b>「你继续用你熟悉的方式找案例，但录入之后的所有事平台全包了」</b>。
 * 把 {@link #MANUAL} 做成一个需要解释的例外，等于把卖点做成了污点。
 *
 * <h3>🔴 它与 {@link QlzgCaseProviderTypeEnum} 是<b>两个</b>枚举，取值集合不同，不能合并</h3>
 * 本枚举描述「<b>这一行案例</b>是怎么进来的」（4 个值），
 * {@code QlzgCaseProviderTypeEnum} 描述「<b>这个数据源</b>是什么性质的机构」（4 个值，含 GOVERNMENT）。
 * 两者的 {@code MANUAL} 语义也不一样：本枚举的 {@code MANUAL} 意味着
 * {@code source_id} 为 NULL（不挂数据源），而 {@code qlzg_case_source} 里那一行的
 * {@code MANUAL} 只是登记「这批数据是人工搜集的」。
 * 合并成一个枚举的后果是<b>静默</b>的：{@code GOVERNMENT} 会被当成合法的案例来源写进
 * {@code qlzg_case.source_type}，而那一行没有 {@code source_id}、没有署名文本，
 * R47 的披露生成拿不到出处，报告里那句「来源为 XXX」就成了空话。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgCaseSourceTypeEnum {

    /** 第三方数据接口（挂 {@code qlzg_case_source.api_interface_id}） */
    API("API", "数据接口"),

    /** 公开披露（司法拍卖公告、政府成交公示这类可核验的公开来源） */
    DISCLOSURE("DISCLOSURE", "公开披露"),

    /**
     * 🔴 人工录入（§1.4 的一等公民）
     *
     * <p>三个字段因此变成必填 / 必空，由 {@code QlzgCaseServiceImpl} 校验：
     * {@code evidence_file_id} 必填（无证据不允许保存，{@code CASE_EVIDENCE_REQUIRED}）、
     * {@code entered_by} / {@code entered_at} 必填（{@code CASE_ENTERED_BY_REQUIRED}）、
     * {@code confidence} 必须为空（人工录入<b>没有算法置信度这个概念</b>，
     * 给它填一个数是伪造了一个不存在的度量）、{@code source_id} 必须为空。
     *
     * <p>🔴 且被选用时触发 <b>R47（BLOCK）</b>：报告「特别事项说明」节必须含平台生成的
     * 披露文本。披露由平台生成、评估师确认，<b>不让他自己写</b> ——
     * 自己写的披露往往把关键信息（「来源其实是中介口头报价」）藏掉。
     */
    MANUAL("MANUAL", "人工录入"),

    /**
     * Excel 批量导入（§11.2.3）
     *
     * <p>🔴 与 {@link #MANUAL} <b>不等效</b>，而这一点必须让评估师看见：
     * 批量导入无法逐条附证据，处置是整批共用一份「来源说明文件」
     * （{@code qlzg_case_source} 的一行 + 一个 {@code evidence_file_id}），
     * 且 {@code is_verified} 一律 {@code false}。
     * 所以导入向导的第一屏必须写明这件事 —— 不能让评估师以为
     * 一次导 200 条与逐条录 200 条在报告里是一回事。
     */
    IMPORT("IMPORT", "批量导入"),
    ;

    private final String type;
    private final String description;

    public static QlzgCaseSourceTypeEnum of(String type) {
        for (QlzgCaseSourceTypeEnum item : values()) {
            if (item.type.equals(type)) {
                return item;
            }
        }
        return null;
    }

    /** 是不是「需要证据 + 录入人」的那两类（人工录入与批量导入） */
    public static boolean needsProvenance(String type) {
        return MANUAL.type.equals(type) || IMPORT.type.equals(type);
    }

}
