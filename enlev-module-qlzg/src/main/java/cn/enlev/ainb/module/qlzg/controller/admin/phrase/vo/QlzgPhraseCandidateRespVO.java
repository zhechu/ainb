package cn.enlev.ainb.module.qlzg.controller.admin.phrase.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 管理后台 - 话术候选 Response VO（报告编辑器右栏的一条）
 *
 * <h3>🔴 {@code because} 与 {@code scoreDetail} <b>两份都要</b>，这不是体验加分项</h3>
 * §11.6.2 的实现纪律②要求候选列表能回答「为什么它排第一」。
 * 只给分不给理由的排序评估师不会信，而他不信的结果是<b>自己搜</b> ——
 * 那 {@code qlzg_phrase} 这张表就白建了（它是 M0 唯一能替代「AI 写段落」的东西）。
 * <ul>
 * <li>{@code because} 是<b>给人读</b>的一句话，直接显示在条目下面；</li>
 * <li>{@code scoreDetail} 是<b>给机器复算</b>的逐项明细，
 *     展开之后能看到六项各加了多少分、哪一个触发条件没命中以及为什么。</li>
 * </ul>
 *
 * <h3>🔴 {@code scoreDetail.missed} 那一段是排障入口，别在前端藏掉</h3>
 * 它记的是「这条要求 {@code right_type=划拨}，而当前标的是出让」。
 * 没有它的话，「划拨土地使用权限制」排在第 9 位，评估师看到的是一串数字，
 * 而他真正要知道的是<b>为什么它没排上来</b> ——
 * 那往往意味着标的属性漏填了，而漏填的属性还会让 R01–R30 里的另一条规则误判。
 *
 * <h3>🔴 {@code score} 是 {@code BigDecimal}，序列化出来是数字不是字符串</h3>
 * 前端<b>不要</b>对它做浮点运算或 {@code toFixed}：
 * 分数在服务端按 {@code BigDecimal} 定标到 4 位、对数项走 {@code StrictMath}，
 * 为的就是「同一份报告打开两次，候选顺序位级一致」。
 * 前端一转 double，两条相差 0.0001 的话术就可能换位置 ——
 * 而顺序变了意味着评估师点到的<b>不是</b>他上次记住的那一条。
 * 要显示就原样显示这个数。
 */
@Schema(description = "管理后台 - 话术候选 Response VO")
@Data
public class QlzgPhraseCandidateRespVO {

    @Schema(description = "话术编号", example = "1024")
    private Long id;

    @Schema(description = "话术名称", example = "划拨土地使用权限制")
    private String phraseName;

    @Schema(description = "话术正文（原文，占位符未替换）。插入时才替换，见 /render",
            example = "本次评估对象为坐落于{location}的房地产。")
    private String content;

    @Schema(description = "引用的准则条款号", example = "〔2018〕35 号 第二十条")
    private String clauseRef;

    @Schema(description = "挂在哪个章节，空 = 通用", example = "S11")
    private String sectionCode;

    @Schema(description = "是否平台公共话术", example = "true")
    private Boolean platform;

    @Schema(description = "命中次数（被插入过几份报告）", example = "37")
    private Integer usageCount;

    @Schema(description = "总分，4 位定标。前端不要做浮点运算，理由见类注释", example = "25.0939")
    private BigDecimal score;

    @Schema(description = "命中的触发键个数（原始值，半命中时也如实记着）", example = "2")
    private Integer hitKeys;

    @Schema(description = "触发条件是否全部命中。为假时命中键不加分，理由见 QlzgPhraseScoring 类注释",
            example = "true")
    private Boolean triggered;

    @Schema(description = "给人读的一句话：「因为：权利类型=划拨 · 目的=抵押 · 本机构用过 37 次」",
            example = "因为：权利类型=划拨 · 本机构用过 37 次")
    private String because;

    @Schema(description = "给人读的理由清单，与 because 同源")
    private List<String> reasons;

    @Schema(description = "给机器复算的明细：items 六项逐项分数 + triggered + hit_keys "
            + "+ condition_count + matched + missed + total")
    private Map<String, Object> scoreDetail;

}
