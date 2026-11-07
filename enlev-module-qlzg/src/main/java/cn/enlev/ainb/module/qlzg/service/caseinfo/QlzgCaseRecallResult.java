package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 一次召回预览的结果（服务层的领域对象，不是响应体）
 *
 * <h3>🔴 为什么刻意<b>不是</b> {@code QlzgCaseRecallRespVO}</h3>
 * 候选行要显示「数据源名称」与「录入人昵称」，那两次批量查询与
 * {@code disclosureText} 的生成都在 {@code QlzgCaseController#toRespVOList} 里，
 * 而那个方法的注释写着「详情、分页与将来的导出共用这一个装配方法：
 * 两份装配一定会漂，而漂移<b>不报错</b>」。
 * 召回若自己拼一份案例展示字段，就成了第三份装配 ——
 * 漂移的表现是「台账里这条案例的佐证类型显示为『合同』，
 * 召回面板里同一条显示为空」，而两处代码都各自看着是对的。
 *
 * <p>所以这里只带 {@link ScoredCandidate#caseRow} 这个 <b>DO</b>，
 * 由 Controller 拿它去过 {@code toRespVOList}，再把分数按名次贴回去。
 *
 * <h3>🔴 这是<b>预览</b>，一个字都不写库</h3>
 * {@code qlzg_case_match} 的行由 I3 的测算落库时写（它要带
 * {@code calculation_id} 与 {@code sort}，而这两个数在预览时还不存在）。
 * 预览就写库的后果是「评估师点开召回面板看了一眼、什么都没做」
 * 也会在匹配表里留下 200 行，而 {@code CASE_REFERENCED_BY_MATCH}
 * 会把这 200 条案例全部锁成不可删 —— 一次误点变成一片删不掉的案例。
 *
 * @author 走进新时代
 */
@Data
public class QlzgCaseRecallResult {

    // ==================== 上下文 ====================

    private Long subjectId;
    private String subjectName;
    private Long projectId;
    private String projectNo;
    private String projectName;
    private String categoryCode;

    /** {@code categoryCode} 的显示名，取自 {@code qlzg_category.category_name} */
    private String categoryName;

    /** 取自 {@code qlzg_category.case_kind}。🔴 不由调用方指定，见 {@code QlzgCaseRecallService} */
    private String caseKind;

    /**
     * {@code caseKind} 的显示名 = 共用这个 {@code case_kind} 的品类名连起来
     *
     * <p>🔴 它<b>不是</b>字典翻译，全仓没有 {@code case_kind} 的枚举或字典表。
     * 派生逻辑只有一份，在 {@code QlzgCategoryService#groupVisibleByCaseKind}；
     * 案例库类型下拉用的是同一个方法，所以两处显示的名字不会漂。
     */
    private String caseKindName;

    /** 🔴 取自 {@code qlzg_project.base_date}，为空时整个召回直接拒绝，见 {@code CASE_RECALL_BASE_DATE_REQUIRED} */
    private LocalDate baseDate;

    // ==================== 计数 ====================

    /** SQL 硬过滤之后拿到的候选数（去重<b>之前</b>） */
    private Integer rawCandidateCount;

    /** 按指纹去重丢掉的条数。🔴 为 0 是常态，不为 0 说明共享库与私有库里各有一份 */
    private Integer dedupedCount;

    /** 参与打分与排序的条数 = {@code rawCandidateCount - dedupedCount} */
    private Integer candidateCount;

    /**
     * 候选是否被 {@code RECALL_CANDIDATE_LIMIT} 截断
     *
     * <p>🔴 必须返回给前端：截断意味着「排在第 200 名之外、但可能比第 200 名更可比」
     * 的案例<b>没有参与打分</b>。不说的话，评估师看到的是一张完整的名单，
     * 而它其实是被切过一刀的 —— 与
     * {@code X-Export-Truncated}（AGENTS.md 里记的那个「导出成功但少半截」）同一种事故。
     *
     * <p>⚠️ 判据是 {@code rawCandidateCount >= limit}，不是 {@code == limit}：
     * SQL 里的 {@code LIMIT} 保证不会超过，但 {@code >=} 在有人日后改了
     * mapper 的 limit 语义时仍然成立，而 {@code ==} 会静默变成 false。
     */
    private Boolean truncated;

    private Integer candidateLimit;

    /**
     * 打分表的声明上限（逐项取最高档相加）
     *
     * <p>🔴 <b>不是</b> {@code qlzg_category.case_score_weights.total_max} 那个存着的数
     * （库里写的是 165，实际是 158），由 {@link QlzgCaseScorer#declaredTotalMax} 现算。
     */
    private BigDecimal totalMax;

    // ==================== 处置（§11.2.5） ====================

    /** {@code QlzgRecallDispositionEnum} 的 type */
    private String dispositionCode;

    /** 给人看的一句话，含具体条数 */
    private String dispositionText;

    /**
     * 比较法能不能选
     *
     * <p>🔴 两个理由都能让它变成 {@code false}，而 {@link #comparisonMethodBlockReason}
     * 说的是哪一个：① 召回 0 条（闸 B）；② 品类的 {@code method_codes.forbidden}
     * 里就有 {@code MARKET_COMPARISON}（特殊用途资产，§11.2.5 第四条）。
     * 合成一个布尔不给出处的话，评估师会去案例台账里翻 ——
     * 而第 ② 种情况下台账里有几百条案例，翻也翻不出个所以然。
     */
    private Boolean comparisonMethodAllowed;

    private String comparisonMethodBlockReason;

    /**
     * {@code qlzg_project.procedure_limited} 该不该置 1
     *
     * <p>🔴 这里只<b>报告</b>，不<b>写</b>：写它的是 I3 落测算的那一次，
     * 因为「限制程序」是对<b>项目</b>的一个状态变更，要能追溯是哪一次测算导致的。
     * 预览就写的话，评估师点开面板看一眼就把项目标成了受限，
     * 而他随后改用成本法、项目其实不该受限 —— 那句限制条件会一直挂在报告里。
     */
    private Boolean procedureLimitedRequired;

    /** {@code FEW} 档触发的复核规则码（R48），其余档为 {@code null} */
    private String reviewRuleCode;

    // ==================== 六层与缺失事实 ====================

    /** 六层的实际生效情况，按层号升序 */
    private List<LayerStatus> layers;

    /**
     * 标的侧缺的事实（<b>label</b> 清单，不是键名）
     *
     * <p>🔴 返回 label 而不是 {@code community_name} 这种键名：这份清单是要给评估师看的，
     * 而键名是给人看的第三套命名空间（见 {@link QlzgCaseRecallFacts} 的类注释）。
     * 显示「community_name 缺失」，评估师不知道那对应表单上哪一个框。
     *
     * <p>⚠️ 只列<b>打分表与召回层真的用到</b>的键，不是把标的属性表里所有空项都列出来 ——
     * 一份 20 条的清单和没有清单一样没用。
     */
    private List<String> missingFacts;

    /** 候选，已按名次排好（{@code rank} 从 1 开始） */
    private List<ScoredCandidate> candidates;

    /**
     * 一层召回在本次预览里的实际状态
     */
    @Data
    public static class LayerStatus {

        private Integer layer;

        /** 🔴 事实键，不是列名，见 {@link QlzgCaseRecallFacts} */
        private String field;

        private String op;
        private String opDescription;

        /** 配置里写的 {@code hard}。🔴 只是文档，前三层的硬过滤是写死的 SQL */
        private Boolean hard;

        /** 阈值：{@code ratio} / {@code months} / {@code meters} 三选一，等值层为 {@code null} */
        private BigDecimal threshold;

        /**
         * 这一层在本次召回里<b>真的起作用了</b>吗
         *
         * <p>🔴 硬层：标的填了这一项，所以 SQL 里那个 {@code =} 拼上了。
         * 标的没填用途时，{@code selectRecallCandidates} 会<b>跳过</b>用途过滤
         * （拼 {@code = NULL} 会召回 0 条并触发闸 B，那是把一个数据缺口
         * 伪装成一个业务结论），所以这一层没生效 —— 而它没生效这件事必须能被看见，
         * 否则评估师会以为名单上的案例都是「同用途」的。
         *
         * <p>🔴 软层：标的填了这一项且阈值配了，所以这一层能算分。
         * ⚠️ 软层 {@code applied=false} <b>不代表</b>候选被排除，
         * 只代表这一层没参与打分。
         */
        private Boolean applied;

        private String note;
    }

    /**
     * 一条打了分的候选
     */
    @Data
    public static class ScoredCandidate {

        /** 名次，从 1 开始。🔴 排序是确定性的，见 {@code QlzgCaseRecallServiceImpl} 的比较器 */
        private Integer rank;

        private BigDecimal score;

        /** {@code {items: [...], total_max: N}}，逐项含 {@code {item,label,tier,score,note,reason}} */
        private Map<String, Object> scoreDetail;

        /** 命中的召回层号，升序。🔴 软层没命中不代表这条案例不该出现 */
        private List<Integer> recallLayerHits;

        /**
         * 成交日与评估基准日相差的天数（绝对值），算不出来时为 {@code null}
         *
         * <p>🔴 由 {@code QlzgCaseScorer#dealDateDiffDays} 给出，与 {@code DATE_DIFF}
         * 打分项用的是<b>同一次算术</b>。两个数必须一致，否则界面上一处说「相差 400 天、
         * 时点差 0 分」、另一处说「相差 30 天、不触发 R32」，而两段代码各自看着都对。
         */
        private Long dealDateDiffDays;

        /**
         * 这条候选<b>一旦被选用</b>就会命中的复核规则警示
         *
         * <p>🔴 恒非 null，没有警示时是空列表 —— 见 {@link ReviewWarning} 的类注释。
         */
        private List<ReviewWarning> reviewWarnings;

        /** 🔴 原始 DO，展示字段由 Controller 的 {@code toRespVOList} 装配，见类注释 */
        private QlzgCaseDO caseRow;
    }

    /**
     * 一条「选了就会被复核打回」的预选警示
     *
     * <h3>🔴 这是<b>预选</b>警示，不是复核命中记录</h3>
     * 真正的命中记录（{@code qlzg_review_hit}）由 I5 的引擎在成稿复核时写，
     * 判据是<b>已终选</b>的那几条案例。而这里判的是<b>候选</b>：
     * 评估师还没勾，系统先告诉他「勾了会怎样」。
     * 两者的界与 {@link cn.enlev.ainb.module.qlzg.enums.QlzgRecallDispositionEnum} 类注释里
     * 「候选条数 vs 勾选条数」那条分界线是同一个道理 —— <b>在勾选之前</b>就说，
     * 才是评估师唯一还能改主意的时机。
     *
     * <h3>🔴 I2 里它只可能装 R32 一条</h3>
     * 同组的 R31 与 R33 刻意不做，因为它们会<b>恒为假</b>，而一段恒绿的检查比没有检查更坏：
     * <ul>
     *   <li>R31 读 {@code qlzg_provenance} 的 {@code origin_url} / {@code snapshot_file_id}，
     *       那张表 I6 才有写入方。⚠️ {@code qlzg_case.evidence_file_id} <b>不是</b>同一个东西，
     *       别拿它冒充 —— 冒充的结果是 R31 永远「通过」。</li>
     *   <li>R33 的 {@code cases.maxDistanceRatio} 要「标的所在商圈半径」，全仓没有这一列；
     *       另一半 {@code districtMismatchCount} 又恒为 0，因为召回第 1 层就是辖区硬过滤。</li>
     * </ul>
     * 用列表而不是一个 {@code r32Warning} 字段，是为了 I3/I5/I6 加进来时<b>不改形状</b>。
     */
    @Data
    public static class ReviewWarning {

        /** 规则码，例如 {@code R32}。🔴 与 {@code qlzg_review_rule.rule_code} 同一个口径 */
        private String ruleCode;

        /**
         * 给人看的一整句话，含<b>实际值与阈值</b>
         *
         * <p>🔴 必须带数：§11.9.1 纪律 3 要求 {@code hit_detail} 含原始数值与阈值，
         * 理由是「评估师看不到依据就不会信任规则引擎，转而要求关掉它」。
         * 预选警示是同一件事的前半段，没有理由降低标准。
         */
        private String text;
    }

}
