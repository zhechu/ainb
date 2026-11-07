package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 召回条数的处置档（§11.2.5）
 *
 * <h3>🔴 三档的界是【候选条数】，不是【评估师勾选的条数】</h3>
 * 这一条是 I2-c 与 I3 的分界线，写错就没人能发现。
 * 召回面板给的是<b>候选</b>（打分排序后的前若干条），评估师随后勾几条进比较法；
 * R47 / R48 判的是<b>勾选</b>的那几条。
 * 用候选数判 R48 的后果是「召回出 12 条、评估师只勾了 2 条，系统不报 R48」——
 * 而《资产评估法》第二十六条要求的是「选择两种以上评估方法并综合分析」，
 * 只拿 2 条案例撑比较法正是 R48 要拦的那件事。
 * 反过来用勾选数判本枚举的后果是「召回 0 条时没法给出闸 B 的提示」——
 * 那时还没有任何勾选，而评估师最需要的恰恰是<b>在勾选之前</b>就知道
 * 「这个标的的市场不活跃，比较法这条路走不通，你得改用别的口径并写进限制条件」。
 *
 * <p>所以两个数都存在、都返回，各判各的闸，见
 * {@code QlzgCaseRecallRespVO#dispositionCode} 与 I3 的测算入参。
 *
 * <h3>🔴 {@link #FEW} 的处置是「允许，但强制披露 + 限制程序」，不是「不允许」</h3>
 * 1–2 条案例在三四线城市与市场不活跃的资产上是<b>常态</b>，不是异常。
 * 拒绝的后果是评估师把标的改成一个「有案例」的品类，或者干脆不用本平台 ——
 * 而 §11.2.5 的原文写的是「允许，但触发 R48（BLOCK 级）并置
 * {@code qlzg_project.procedure_limited = 1}」。
 * BLOCK 级复核规则的含义是「报告里必须有一段说清楚为什么只有两条」，
 * 不是「不许出报告」。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgRecallDispositionEnum {

    /**
     * 0 条 —— 闸 B 拦下 {@code MARKET_COMPARISON}
     *
     * <p>🔴 拦的是<b>方法</b>，不是<b>项目</b>。项目照样能继续跑成本法 / 收益法，
     * 而「为什么没用比较法」这句话必须进报告的限制条件（GB/T 50291 报告四性）。
     * 把 0 条做成「不能出报告」的话，一个真的没有市场的标的
     * （例如专用厂房、划拨地上的公益设施）就永远出不来报告，
     * 而它恰恰是最需要评估的那一类。
     */
    NONE("NONE", "没有召回到可比案例，比较法不可用"),

    /**
     * 1–2 条 —— 允许，但 R48（BLOCK）+ {@code procedure_limited = 1}
     *
     * <p>🔴 描述里<b>刻意不出现条数</b>：它是 {@code private final String}，
     * 编译期就冻住了，没法随 {@link #OK_MIN_COUNT} 一起变。
     * 而这句话会原样进 {@code QlzgCaseRecallRespVO#dispositionDescription}（经
     * {@code QlzgCaseController#toRecallRespVO}）给评估师看 ——
     * 一旦哪天阈值不再是 3，界面上就会印着一句与判定不符的话，
     * 而<b>没有任何测试会红</b>，因为它只是一段文案。
     * 要具体条数请看 {@code dispositionText}，那一句是运行时拼的。
     */
    FEW("FEW", "召回到的可比案例不足阈值，比较法可用但必须披露并限制程序"),

    /** ≥3 条 —— 正常 */
    OK("OK", "召回到的可比案例充足"),
    ;

    private final String type;
    private final String description;

    /**
     * §11.2.5 的三档界
     *
     * <p>🔴 两个常量而不是散在各处的 {@code < 3} / {@code <= 2} / {@code == 0}
     * 字面量 —— 那三种写法在同一个方法里同时出现时，
     * 改档位的人只会改到自己看见的那一处，而三处必须一起改。
     *
     * <h3>🔴 {@link #OK_MIN_COUNT} 是 R48 {@code expr_params.minCases} 的平台默认值副本</h3>
     * 权威来源是 {@code sql/mysql/update/2026-10-30-qlzg-07-seed-rules.sql} 里 R48 那一行的
     * {@code {"minCases": 3}}，不是这里。脚本 07 的「处置 3」把「召回条数 3」明确归为
     * <b>机构可调的专业阈值</b>（3 是行业惯例不是法条，与 R13 的「方法数 ≥ 2」不同）——
     * 也就是说这个数<b>本该</b>从库里解析出来，而不是编译进 jar。
     *
     * <p>⚠️ 现在还不解析，是因为<b>没有任何表存得下机构改过的值</b>：
     * {@code qlzg_review_rule.uk_rule_code} 是全局唯一的，所以租户永远不可能拥有自己的 R48 行；
     * {@code qlzg_org_review_config} 只有 {@code review_mode} 一档开关、<b>没有阈值列</b>。
     * 在 I2 就去读那个 {@code tenant_id = 0} 的平台行，等于开出<b>第二条</b>参数解析路径 ——
     * I5 会按脚本 07「处置 1」建 {@code p.*} 的正式解析（含机构覆盖），
     * 两条路径的回退顺序一旦不一致，漂移的方向恰好是「面板说充足、R48 说不足」，
     * 而两边都返回 200。
     *
     * <p>🔴 所以这里的纪律是<b>「钉住」而不是「读取」</b>：
     * {@code QlzgSeedRulePinTest} 从磁盘解析脚本 07，断言 R48 的 {@code minCases}
     * 与本常量相等。I5 接通参数解析之后，本常量与那条钉<b>一起删掉</b>。
     *
     * <p>⚠️ {@link #FEW_MIN_COUNT} <b>不钉</b>：NONE 与 FEW 的分界（0 条 / 1–2 条）来自
     * §11.2.5 的表，种子里没有对应参数（R48 的 {@code < minCases} 把 0 与 1–2 合成一档）。
     * 去钉一个不存在的约束，得到的是一个改文案就红的假守卫。
     */
    public static final int FEW_MIN_COUNT = 1;
    public static final int OK_MIN_COUNT = 3;

    public static QlzgRecallDispositionEnum ofCount(int candidateCount) {
        if (candidateCount < FEW_MIN_COUNT) {
            return NONE;
        }
        if (candidateCount < OK_MIN_COUNT) {
            return FEW;
        }
        return OK;
    }

    public static QlzgRecallDispositionEnum of(String type) {
        for (QlzgRecallDispositionEnum item : values()) {
            if (item.type.equals(type)) {
                return item;
            }
        }
        return null;
    }

    /** 这一档下比较法能不能选（闸 B 的判据） */
    public boolean comparisonMethodUsable() {
        return this != NONE;
    }

    /** 这一档下 {@code qlzg_project.procedure_limited} 该不该置 1 */
    public boolean procedureLimitedRequired() {
        return this == FEW;
    }

}
