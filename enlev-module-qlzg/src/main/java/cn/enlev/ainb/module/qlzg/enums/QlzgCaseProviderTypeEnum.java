package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 数据源的性质：{@code qlzg_case_source.source_type}
 *
 * <h3>🔴 它与 {@link QlzgCaseSourceTypeEnum} 是<b>两个</b>枚举，不能合并</h3>
 * 那一侧描述「这一行案例是怎么进来的」（{@code API} / {@code DISCLOSURE} / {@code MANUAL} / {@code IMPORT}），
 * 本枚举描述「这个数据源本身是什么性质的机构」。取值集合不同：本枚举有
 * {@link #GOVERNMENT}（政府发布，如自然资源局的成交公示平台）而没有 {@code IMPORT} ——
 * 「批量导入」是一种<b>录入动作</b>，不是一种数据源性质；一次导入 200 条司法拍卖成交，
 * 它挂的数据源是 {@code PUBLIC_DISCLOSURE}，录入动作才是 {@code IMPORT}。
 *
 * <p>合并成一个枚举的后果是<b>静默</b>的：{@code GOVERNMENT} 会被当成合法的
 * {@code qlzg_case.source_type} 写进案例行，而那一行既没有 {@code source_id} 也没有署名文本，
 * R47 的披露生成拿不到出处，报告里那句「来源为 XXX」就成了空话。
 * 反过来 {@code IMPORT} 会变成一个可建的数据源类型，于是
 * 「这批案例来自『导入』」成了一个无法核验的署名 —— 它没回答「数据是谁给的」。
 *
 * <h3>🔴 {@link #attributionRequired} 只对 {@link #THIRD_PARTY_API} 是真的强制</h3>
 * 第三方数据授权合同里几乎总有一条署名要求（如
 * {@code Source: DealStats, ⟨year⟩ (Portland, OR: BVR, LLC)}），漏了就是违约，
 * 由闸 G-10 与 R47 一起守。政府发布与公开披露通常要求的是「注明出处链接」，
 * 走 {@code origin_url_pattern}。人工录入没有署名方，署名文本描述的是录入人。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgCaseProviderTypeEnum {

    /**
     * 第三方数据接口（付费订阅的数据库，挂 {@code api_interface_id}）
     *
     * <p>🔴 这一类的 {@code attribution_required} 是<b>合同义务</b>，不是元数据。
     * 报告附件里必须自动带出署名文本 —— 「自动」是关键：
     * 靠评估师记得手写，第一次交付就会漏，而漏的后果是违约，不是不好看。
     */
    THIRD_PARTY_API("THIRD_PARTY_API", "第三方数据接口"),

    /**
     * 公开披露（司法拍卖公告、产权交易所挂牌、政府成交公示）
     *
     * <p>可核验是它的全部价值：任何人拿到 {@code origin_url} 都能自己去看一眼。
     * 这也是为什么 R47 对这一类只要求「附原始来源直链」而不要求额外披露文本。
     */
    PUBLIC_DISCLOSURE("PUBLIC_DISCLOSURE", "公开披露"),

    /**
     * 人工搜集（机构自己积累的案例库，没有外部数据提供方）
     *
     * <p>🔴 与 {@link QlzgCaseSourceTypeEnum#MANUAL} 的区别：这里是<b>数据源登记</b>，
     * 说的是「本机构有一个叫『XX 机构自建案例库』的数据源，其内容靠人工搜集」；
     * 那里是<b>案例行标记</b>，说的是「这一行是刚刚有人手敲进来的」。
     * 一次批量导入可以挂在本数据源下，此时案例行的 {@code source_type} 是 {@code IMPORT}。
     */
    MANUAL("MANUAL", "人工搜集"),

    /**
     * 政府发布（自然资源局、住建局的官方成交 / 基准地价公示平台）
     *
     * <p>🔴 单独立一个值而不并进 {@link #PUBLIC_DISCLOSURE}：政府发布的口径是
     * <b>基准地价 / 标定地价</b>那一套行政定价，与市场成交价不是同一个量纲，
     * 混在一起会让召回层把一条政府公示价当成市场案例参与打分，
     * 而它打分打得很高（时点近、辖区精确、面积口径规范）——
     * 表现是「比较法的结果总是偏向政府公示价」，没有一条错误。
     */
    GOVERNMENT("GOVERNMENT", "政府发布"),
    ;

    private final String type;
    private final String description;

    public static QlzgCaseProviderTypeEnum of(String type) {
        for (QlzgCaseProviderTypeEnum item : values()) {
            if (item.type.equals(type)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 这个数据源能不能被案例行直接引用
     *
     * <p>🔴 {@link #MANUAL} 返回 {@code false}：它登记的是「机构自建库」这个容器，
     * 而容器里的每一行案例都是<b>别的</b>来源类型（人工录入 / 批量导入 / 甚至抄来的公开披露）。
     * 让案例行的 {@code source_type} 直接取 {@code MANUAL} 而 {@code source_id} 又指向这个数据源，
     * 等于同一件事说了两遍且两遍含义不同 —— 下一个人读到 {@code source_type=MANUAL, source_id=7}
     * 无法判断 7 是「出处」还是「容器」。
     */
    public static boolean referenceableByCaseRow(String type) {
        return THIRD_PARTY_API.type.equals(type)
                || PUBLIC_DISCLOSURE.type.equals(type)
                || GOVERNMENT.type.equals(type);
    }

}
