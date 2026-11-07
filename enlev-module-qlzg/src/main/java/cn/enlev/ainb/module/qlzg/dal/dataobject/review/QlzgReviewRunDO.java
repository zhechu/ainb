package cn.enlev.ainb.module.qlzg.dal.dataobject.review;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewRunStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleSeverityEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 单条规则的执行明细 —— {@code qlzg_review_run}
 *
 * <h3>🔴 一次复核运行会产出<b>每一条参与判定的规则</b>一行，不只是命中的那些</h3>
 * 「没命中」也是一条必须留下的事实：30 年后调出档案问「R13 当时判过没有」，
 * 答案不能是「查不到行，所以大概判过」。
 * 于是 {@code total_rules}（运行头上）与本表的行数在正常路径下相等 ——
 * 而 OFF 档下两者都是 0（{@code recordSkipped} 一行都不写），
 * 这正是测试 #34① 用 Mockito 断言「求值次数为 0」的库侧对应物。
 *
 * <h3>🔴 {@code severity} 存的是<b>快照</b>，不是对规则行的引用</h3>
 * 规则后来改了严重度，这次运行的明细仍要能自解释 ——
 * 问「这条当时为什么没拦住」，答案必须是<b>当时</b>的严重度。
 * 同理 {@code rule_code} 是<b>裸 varchar</b>（不是外键）：
 * 规则行可以被停用、被机构改名，而历史命中记录必须仍读得懂。
 *
 * <p>🔴 而「快照」这个语义正是本列<b>可空</b>的理由（脚本 25）：
 * 快照的对象可能压根不存在（{@code NO_RULES} 那一行），此时写任何值都是编的。
 * 详见 {@link #severity} 字段上的注释 —— 那里记着两种 {@code NULL} 的来源，
 * 以及为什么 {@link #blocksFinalizeNow()} 的 {@code level != null} 不是防御性判空
 *
 * <h3>🔴 {@code hit_detail} 必须含判定用到的原始数值<b>与阈值</b></h3>
 * D6 验收项的原话是「每条 BLOCK 都能点开看到判定依据」。
 * 只写「不合规」而不写「实际 0.35、阈值 0.20」，评估师无法自查、技术负责人无法复核，
 * 而<b>无法复核的豁免等于没有豁免</b> —— §11.9.1 纪律 4 要求
 * 技术负责人逐条豁免时写理由，他写不出理由如果看不见数字。
 *
 * <p>🔴 它存原文 {@code String}（{@code json} 列），不挂 {@code JacksonTypeHandler}：
 * 每条规则的明细形状<b>互不相同</b>（R06 存两个数值与一个容差、R21 存命中的停用词、
 * R33 存距离比），任何一个类型化类都只能声明其中几种，
 * 而未声明的键会在整行更新时被静默写没。
 *
 * <h3>🔴 {@code waived} / {@code waived_by} / {@code waive_reason} 三列必须<b>同时</b>非空才算豁免</h3>
 * 见 {@link #waivedProperly()}，守卫是测试 #10。
 * 只判 {@code waived = 1} 的后果是：一次漏填理由的豁免在库里有标记、
 * 界面上显示成「已豁免」、闸 C 也放行，而 30 年后<b>没有人能回答为什么放行</b>。
 *
 * <h3>🔴 索引 {@code idx_review_severity(review_id, severity, hit)} 是闸 C 的主查询路径</h3>
 * {@code blockCountUnwaived} 每次定稿都要算一次。
 * ⚠️ 「未豁免」那半个条件（三列同时非空）<b>不在索引里</b>，
 * 所以 SQL 的形状是「按索引取 BLOCK 且 hit=1 的行，再在内存里剔掉已豁免的」——
 * 不要为了「让 SQL 一句话搞定」把 {@code waived} 拼进 WHERE：
 * 那一列不在索引里，会让 MySQL 放弃这个索引改走全表扫。
 *
 * @author 走进新时代
 */
@TableName("qlzg_review_run")
@KeySequence("qlzg_review_run_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgReviewRunDO extends TenantBaseDO {

    /**
     * {@code hit} / {@code waived} 的真值（两列都是 {@code tinyint} 不是 {@code bit}，
     * 所以字段是 {@code Integer}）
     */
    public static final int FLAG_TRUE = 1;

    private Long id;

    /**
     * 所属复核运行，→ {@code qlzg_review.id}，{@code NOT NULL}
     */
    private Long reviewId;

    /**
     * 规则码 R01…R48（裸 varchar 引用，见类注释第二条）
     */
    private String ruleCode;

    /**
     * 严重度<b>快照</b> BLOCK / WARN / INFO，🔴 <b>可空</b>（脚本 25 改的）。取值走 {@link #severity()}
     *
     * <p>🔴 {@code NULL} 的意思是「这一行没有严重度可记」，只有两种来源，
     * 都不是坏数据：① {@code rule_code = NO_RULES} 那一行（规则集为空时
     * {@code QlzgReviewEngine#emptyRuleSetVerdict} 造的，它<b>不属于任何规则</b>，
     * 给它编一个档位等于为一条不存在的规则写下一句假快照）；
     * ② 规则行自己的 {@code severity} 列是空串（{@code QlzgRuleRunner} 里那段注释
     * <b>明确拒绝</b>替它回落一个档位：回落 BLOCK 会凭空多拦一道闸，
     * 回落 INFO 会让一条本该拦人的规则静默变成提示）。
     *
     * <p>⚠️ 于是 {@link #blocksFinalizeNow()} 里那句 {@code level != null} <b>不是</b>防御性判空，
     * 它是这两条路径的落点：{@code NULL} 的行不计入闸 C 的 BLOCK 数。
     * 而「不计入」不是漏洞 —— 这样的行必然是 {@code error} 行（{@code hit = 0}），
     * 必然带着 {@code run_status = FAILED}，由排在 BLOCK 计数<b>之前</b>的那道独立闸拦下
     * （{@link cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleOutcome} 类注释
     * 「{@code hit = 0} 在 {@code error} 上不是漏洞」那一段）
     */
    private String severity;

    /**
     * 是否命中，{@code tinyint NOT NULL DEFAULT 0}
     *
     * <p>🔴 未命中也落行（见类注释第一条）
     */
    private Integer hit;

    /**
     * 判定明细，{@code json}，🔴 存原文 {@code String}（见类注释第三条）
     */
    private String hitDetail;

    /**
     * 命中的章节码（可空）
     *
     * <p>🔴 该不该填由规则的 {@code target_kind} 决定，
     * 见 {@link cn.enlev.ainb.module.qlzg.enums.QlzgRuleTargetKindEnum#requiresAnchor()}
     */
    private String sectionCode;

    /**
     * 命中的字段键（可空），口径同 {@link #sectionCode}
     */
    private String fieldKey;

    /**
     * 命中信息（可空）：由规则的 {@code message_template} 对着<b>同一份 env</b> 渲染而来
     *
     * <p>🔴 渲染不出来的占位符<b>原样留着</b>，不要替换成空串（脚本 07 处置 6）
     */
    private String message;

    /**
     * 修改建议（可空），由 {@code suggestion_template} 渲染，口径同 {@link #message}
     */
    private String suggestion;

    /**
     * 🔴 本条规则<b>求值失败</b>的原因（可空，{@code varchar 1000}）：
     * 缺失的事实名，或表达式运行期异常的原文
     *
     * <p>{@code NULL} = 正常求值完成（无论命中与否）。非空 = 这一条炸了，
     * 而整个运行头（{@code qlzg_review.run_status}）随之置 {@code FAILED}、
     * {@code passed} 置 NULL —— 见 {@link QlzgReviewRunStatusEnum}。
     *
     * <p>🔴 错误信息落在<b>明细行</b>而不只落在运行头，理由是运行头只说
     * 「这次不完整」，不说<b>哪一条</b>不完整：一次运行最多 48 行明细，
     * 让人在里面找那一行炸的等于没给信息。
     *
     * <p>🔴 前端把这一条显示成<b>灰色问号 {@code UNKNOWN}</b>，绝不是绿色对勾。
     * 理由只有一句，但它是这次复核引擎设计里最贵的纪律：
     * <b>一条查不到事实的规则判成通过，比它判成命中危险得多 ——
     * 命中会被人看见，通过会被归档 30 年。</b>
     *
     * <p>⚠️ 它存<b>原文</b>而不是错误码：aviator 抛的
     * {@code ExpressionRuntimeException} 文案里已经带着变量名
     * （{@code Could not find variable sections.missingRequiredCount}），
     * 那正是排查的人要看的东西，编一个码把它换掉是净损失。
     */
    private String errorMsg;

    /**
     * 是否被技术负责人豁免，{@code tinyint NOT NULL DEFAULT 0}
     *
     * <p>🔴 单独看它<b>不算数</b>，判定一律走 {@link #waivedProperly()}
     */
    private Integer waived;

    /**
     * 豁免人（可空）
     *
     * <p>🔴 只有技术负责人能豁免 BLOCK（§11.9.1 纪律 4）。
     * 权限点校验在 Service 层，本列只存结果 ——
     * 存这一列而不是每次去查角色，是因为角色会变，而「当时是谁放行的」不能变。
     */
    private Long waivedBy;

    /**
     * 豁免理由（可空，{@code varchar 500}）
     *
     * <p>🔴 必填规格与 {@code qlzg_review_waiver.reason} 一致：非空白、≥ 10 字。
     * 不接受口头 / 线下审批代替（§11.9.2.7 第 5 条）——
     * 「理由为空即抛异常」是那条纪律在代码里的形状
     */
    private String waiveReason;

    /**
     * 类型化取严重度快照
     *
     * <p>🔴 走 {@link QlzgRuleSeverityEnum#ofStrict}，理由与
     * {@code QlzgReviewRuleDO#severity()} 是同一条：本列<b>可空</b>（脚本 25），
     * {@code null} 是 error 行的合法取值，于是「读不出档位」本来就有一个既有答案，
     * 而错字该落到同一个答案上，不该被 {@code of(...)} 猜成 BLOCK。
     *
     * <p>⚠️ 这一列上的后果与规则那一列<b>方向相反</b>，所以更要改：
     * {@code QlzgReviewRunServiceImpl} 判「能不能豁免」用的就是本方法
     * （{@code BLOCK != row.severity()} 则拒），一个写坏的 severity 被猜成 BLOCK
     * 之后，那一行就能<b>被当成合法的 BLOCK 豁免掉</b> —— 档案里于是留下一行
     * 「技术负责人放行了一条拦截」，而它放行的是一个错字
     */
    public QlzgRuleSeverityEnum severity() {
        return QlzgRuleSeverityEnum.ofStrict(severity);
    }

    /**
     * 这一条命中了没有
     */
    public boolean wasHit() {
        return Integer.valueOf(FLAG_TRUE).equals(hit);
    }

    /**
     * 🔴 这一条<b>压根没求值成功</b>
     *
     * <p>判据只看 {@link #errorMsg} 非空白，<b>不看</b> {@code hit}。
     * 炸掉的那一条 {@code hit} 写 0 —— 因为我们<b>不知道</b>它会不会命中，
     * 而写 1 等于替它编一个结论（还是最坏的那个方向：一条没跑过的 BLOCK 被记成命中，
     * 技术负责人会去豁免一个不存在的问题）。
     *
     * <p>🔴 于是本方法为真时 {@link #blocksFinalizeNow()} 必然为假，
     * 这<b>不是漏洞</b>：拦下这份报告的是运行头那道独立的闸
     * （{@code qlzg_review.run_status = FAILED}，见 {@link QlzgReviewRunStatusEnum}），
     * 而不是逐条 BLOCK 计数。两道闸各拦一件事，
     * 少了运行头那一道的话「复核炸了」会因为 {@code block_count = 0} 而被当成「复核通过」。
     */
    public boolean errored() {
        return errorMsg != null && !errorMsg.isBlank();
    }

    /**
     * 🔴 这一条是不是<b>已经被合法豁免</b>了
     *
     * <p>判据是三列同时非空：{@code waived = 1} 且 {@code waivedBy != null}
     * 且 {@code waiveReason} 非空白。缺任何一项都<b>不算</b>豁免，
     * 于是它仍然计进 {@code blockCountUnwaived}、仍然拦定稿。
     *
     * <p>🔴 这个方向是刻意的：判据宽松（只看 {@code waived}）的后果是
     * 「一次漏填理由的点击」永久放行一条 BLOCK，而档案里看不出是谁放行的、为什么放行；
     * 判据严格的后果顶多是「技术负责人被要求把理由补上」，
     * 而那正是 §11.9.1 纪律 4 想要的行为。
     *
     * <p>⚠️ 它<b>不</b>校验严重度：WARN / INFO 的行也可以被豁免
     * （评估师用「已知悉」把它从清单上划掉），只是那些行本来就不拦人。
     */
    public boolean waivedProperly() {
        return Integer.valueOf(FLAG_TRUE).equals(waived)
                && waivedBy != null
                && waiveReason != null
                && !waiveReason.isBlank();
    }

    /**
     * 这一条<b>现在还在拦</b>定稿吗
     *
     * <p>🔴 闸 C 的判据就这一句，写成方法是为了让「命中 + 未豁免 + 是 BLOCK」
     * 三个条件在代码里只出现一次。散落三处的话，
     * 漏掉 {@code wasHit()} 的后果是「没命中的 BLOCK 规则也在拦人」——
     * 而一次运行里 48 条规则大多数是没命中的，报告将永远定不了稿，
     * 报错却说「还有 30 条 BLOCK 未清零」，排查方向整个跑偏。
     */
    public boolean blocksFinalizeNow() {
        QlzgRuleSeverityEnum level = severity();
        return wasHit() && level != null && level.blocksFinalize() && !waivedProperly();
    }

}
