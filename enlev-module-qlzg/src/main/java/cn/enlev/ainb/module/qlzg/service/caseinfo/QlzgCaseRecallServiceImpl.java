package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRecallDispositionEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRecallLayerOpEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCaseRecallLayer;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCaseScoreWeights;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgMethodCodes;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_RECALL_BASE_DATE_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_RECALL_KIND_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CATEGORY_SCHEMA_INVALID;

/**
 * 召回 Service 实现
 *
 * <h3>🔴 排序比较器是三个键，缺一不可</h3>
 * {@code score DESC → transactionDate DESC（null 排最后）→ id ASC}。
 * 只用前两个键的话，同分且同成交日期的两条案例谁在前取决于
 * {@code List#sort} 的稳定性与它们进入列表的顺序 ——
 * 而进入列表的顺序又取决于 MySQL 当次的执行计划（{@code selectRecallCandidates}
 * 里那个 {@code ORDER BY} 只保证<b>截断到哪 200 条</b>是确定的，
 * 不保证去重之后的相对顺序还与我读到的一致）。
 * 加上唯一的 {@code id} 之后，任何输入都只有一个可能的输出，
 * D5「同输入两次跑结果一致」才<b>可判定</b>。
 *
 * <h3>🔴 指纹去重发生在<b>打分之前</b>，不是之后</h3>
 * 顺序反了的后果是：同一个成交被打了两次分、占了两个名次，
 * 于是「召回 5 条」其实是 3 条不同的成交 —— 而 §11.2.5 的三档界
 * （0 / 1–2 / ≥3）判的正是这个数。一个 2 条真实成交的项目会被判成 OK 档，
 * 不触发 R48，报告里那句「案例不足」的披露也就不会出现。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.CASE)
public class QlzgCaseRecallServiceImpl implements QlzgCaseRecallService {

    /** R48 的码。🔴 与脚本 07 灌进 {@code qlzg_review_rule} 的那一行必须一致 */
    private static final String REVIEW_RULE_CODE_R48 = "R48";

    /** R32 的码。🔴 与脚本 07 灌进 {@code qlzg_review_rule} 的那一行必须一致 */
    private static final String REVIEW_RULE_CODE_R32 = "R32";

    /**
     * R32「成交日与基准日之差 ≤ 阈值」的阈值，<b>平台默认值</b>
     *
     * <p>🔴 权威来源是脚本 07 里 R32 那一行的 {@code expr_params}：{@code {"maxDays": 365}}，
     * 不是这里。{@code QlzgSeedRulePinTest} 从磁盘解析脚本、断言两者相等。
     * 「1 年是行业惯例不是法律规定」，所以它按脚本 07 处置 3 归入<b>机构可调的专业阈值</b>；
     * I5 接通 {@code p.*} 解析之后，本常量与那条钉一起删掉。
     * 与 {@code QlzgRecallDispositionEnum#OK_MIN_COUNT} 是同一套纪律（「钉住」而不是「读取」），
     * 理由写在那个常量的 javadoc 里：现在<b>没有任何表存得下机构改过的值</b>，
     * 抢先去读 {@code tenant_id = 0} 的平台行等于开出第二条参数解析路径。
     *
     * <h3>🔴 为什么 R32 的判据落在召回面板，而不是 D4④ 说的导入行上</h3>
     * V5 §19.2.1 的 D4④（I2、自动）写的是「那 7 条里『成交日早于基准日 400 天』的
     * <b>导入成功但打 R32 标记</b>（导入不拦，复核拦）」。这一条在 I2 <b>不可能照字面做</b>：
     * <ul>
     *   <li>{@code QlzgCaseDO} 没有 {@code project_id}、也没有 {@code base_date} ——
     *       案例库是<b>库级</b>的（§10.1 例外一：{@code qlzg_case.tenant_id} 可空），
     *       一条案例不属于任何一个项目；</li>
     *   <li>导入接口不收任何项目上下文（只有 {@code recallPreview(subjectId)} 带项目），
     *       所以导入那一刻<b>不存在「基准日」可比</b>。</li>
     * </ul>
     * 于是改判到这里：召回面板同时拿得到 {@code baseDate}（取自项目）与每条候选的
     * {@code transactionDate}，而它恰好是评估师<b>决定要不要勾这条案例</b>的那个界面 ——
     * 在导入行上打一个没人会去看的标记，不如在勾选之前说一句「勾了会被复核打 WARN」。
     * 🔴 这个改判必须是有记录的（本注释 + 提交信息 + 计划文件三处都写），
     * 否则下一个人会以为 D4④ 被悄悄漏掉了。
     */
    public static final int R32_MAX_DAYS_DEFAULT = 365;

    /**
     * 名次比较器：{@code score DESC → transactionDate DESC（null 最后）→ id ASC}
     *
     * <p>🔴 {@code nullsLast} 而不是 {@code nullsFirst}：成交日期缺失的案例
     * 在「时点差」那一项已经拿了 0 分（{@code score_detail} 记 SKIP），
     * 若同分时还把它排在前面，评估师看到的第一名是一条<b>连成交日期都没有</b>的案例，
     * 而比较法引用案例是要写成交日期的。
     */
    private static final Comparator<QlzgCaseRecallResult.ScoredCandidate> CANDIDATE_ORDER =
            Comparator.comparing(QlzgCaseRecallResult.ScoredCandidate::getScore, Comparator.reverseOrder())
                    .thenComparing(QlzgCaseRecallServiceImpl::transactionDateOf,
                            Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(QlzgCaseRecallServiceImpl::idOf);

    @Resource
    private QlzgCaseMapper caseMapper;

    @Resource
    private QlzgSubjectService subjectService;

    @Resource
    private QlzgProjectService projectService;

    @Resource
    private QlzgCategoryService categoryService;

    @Override
    public QlzgCaseRecallResult recallPreview(Long subjectId) {
        QlzgSubjectDO subject = subjectService.validateSubjectExists(subjectId);
        QlzgProjectDO project = projectService.validateProjectExists(subject.getProjectId());
        LocalDate baseDate = project.getBaseDate();
        if (baseDate == null) {
            // 🔴 不回落成 LocalDate.now()：见 CASE_RECALL_BASE_DATE_REQUIRED 的注释
            throw exception(CASE_RECALL_BASE_DATE_REQUIRED, projectLabel(project));
        }
        String categoryCode = project.getCategoryCode();
        QlzgCategoryDO category = categoryService.getVisibleCategory(categoryCode);
        String caseKind = category.getCaseKind();
        if (!StringUtils.hasText(caseKind)) {
            throw exception(CASE_RECALL_KIND_REQUIRED);
        }

        List<QlzgCaseRecallLayer> layers = categoryService.getCaseRecallLayers(categoryCode);
        QlzgCaseScoreWeights weights = categoryService.getCaseScoreWeights(categoryCode);
        // 🔴 事实键的校验落在这里而不是品类的解析器里：
        //    正本清单在 QlzgCaseRecallFacts（service.caseinfo），
        //    品类 Service 是被依赖方，反向引用就成了包环
        validateFactKeys(categoryCode, layers, weights);

        QlzgCaseRecallFacts subjectFacts = QlzgCaseRecallFacts.ofSubject(subject.getAttrs());
        List<QlzgCaseDO> raw = caseMapper.selectRecallCandidates(
                TenantContextHolder.getRequiredTenantId(), caseKind,
                subjectFacts.text(QlzgCaseRecallFacts.CITY_CODE),
                subjectFacts.text(QlzgCaseRecallFacts.USAGE),
                subjectFacts.text(QlzgCaseRecallFacts.RIGHT_TYPE),
                QlzgCaseMapper.RECALL_CANDIDATE_LIMIT);
        List<QlzgCaseDO> deduped = dedupByFingerprint(raw);

        List<QlzgCaseRecallResult.ScoredCandidate> candidates = new ArrayList<>(deduped.size());
        for (QlzgCaseDO row : deduped) {
            QlzgCaseScorer.Scored scored = QlzgCaseScorer.score(subjectFacts, baseDate, row, weights);
            QlzgCaseRecallResult.ScoredCandidate candidate = new QlzgCaseRecallResult.ScoredCandidate();
            candidate.setScore(scored.score());
            candidate.setScoreDetail(scored.scoreDetail());
            candidate.setRecallLayerHits(
                    QlzgCaseScorer.recallLayerHits(subjectFacts, baseDate, row, layers));
            candidate.setDealDateDiffDays(scored.dealDateDiffDays());
            candidate.setReviewWarnings(buildReviewWarnings(scored.dealDateDiffDays()));
            candidate.setCaseRow(row);
            candidates.add(candidate);
        }
        candidates.sort(CANDIDATE_ORDER);
        for (int index = 0; index < candidates.size(); index++) {
            candidates.get(index).setRank(index + 1);
        }

        QlzgCaseRecallResult result = new QlzgCaseRecallResult();
        result.setSubjectId(subject.getId());
        result.setSubjectName(subject.getSubjectName());
        result.setProjectId(project.getId());
        result.setProjectNo(project.getProjectNo());
        result.setProjectName(project.getProjectName());
        result.setCategoryCode(categoryCode);
        result.setCategoryName(category.getCategoryName());
        result.setCaseKind(caseKind);
        result.setCaseKindName(categoryService.describeCaseKind(caseKind));
        result.setBaseDate(baseDate);
        result.setRawCandidateCount(raw.size());
        result.setDedupedCount(raw.size() - deduped.size());
        result.setCandidateCount(candidates.size());
        result.setCandidateLimit(QlzgCaseMapper.RECALL_CANDIDATE_LIMIT);
        result.setTruncated(raw.size() >= QlzgCaseMapper.RECALL_CANDIDATE_LIMIT);
        result.setTotalMax(QlzgCaseScorer.declaredTotalMax(weights));
        result.setLayers(buildLayerStatuses(layers, subjectFacts, baseDate));
        result.setMissingFacts(collectMissingFacts(layers, weights, subjectFacts));
        result.setCandidates(candidates);
        applyDisposition(result, candidates.size(), categoryCode);
        return result;
    }

    // ==================== 预选警示（R32） ====================

    /**
     * 造这条候选的复核预选警示
     *
     * <p>🔴 返回<b>空列表而不是 null</b>：前端拿到 null 就得为它写一次判空，
     * 而「没有警示」是一个正常状态、不是缺失状态。列表也便于 I3/I5/I6 往里加
     * R31/R33/R47 时不改响应体的形状。
     *
     * <p>🔴 {@code diffDays} 为 null 时<b>不挂警示</b>：那意味着项目没有基准日、
     * 或这条案例没有成交日期。打分器已经在 {@code scoreDetail} 里对这两种情形各给了一句
     * 「……没法算」，再挂一条同义的警示是噪音；而且 R32 那时也确实判不了 ——
     * 一句判不了的警告比没有警告更让人不信任规则引擎（§11.9.1 纪律 3 的反面）。
     *
     * @param diffDays 成交日与基准日相差的天数（绝对值），可为 null
     */
    private static List<QlzgCaseRecallResult.ReviewWarning> buildReviewWarnings(Long diffDays) {
        if (diffDays == null || diffDays <= R32_MAX_DAYS_DEFAULT) {
            return List.of();
        }
        QlzgCaseRecallResult.ReviewWarning warning = new QlzgCaseRecallResult.ReviewWarning();
        warning.setRuleCode(REVIEW_RULE_CODE_R32);
        // 🔴 阈值与天数都拼进去，不写死在文案里：§11.9.1 纪律 3 要求 hit_detail
        //    含【原始数值与阈值】，理由是「评估师看不到依据就不会信任规则引擎，
        //    转而要求关掉它」。预选警示是同一件事的前半段，没有理由降低标准。
        // ⚠️ 后半句照抄 R32 那一行的 fix_hint（脚本 07），不自创：评估师在召回面板看到的
        //    与成稿复核时看到的必须是同一句话，否则他会以为是两件事。
        //    🔴「优先换更近的案例」里那个「近」是【时间上】近（成交日更接近基准日），
        //    不是空间距离 —— 空间那条是 R33。fix_hint 原文就这么写，照抄不改，
        //    改了就成了两句话、也就有了两个版本。
        //    🔴 而这一句在【预选】阶段比在复核阶段更有用：此刻他正在几条候选里挑，
        //    「换一条」还做得到；等到成稿复核才说这句话，案例已经引用进正文了。
        warning.setText("成交日与评估基准日相差 " + diffDays + " 天，超过 " + REVIEW_RULE_CODE_R32
                + " 的阈值 " + R32_MAX_DAYS_DEFAULT + " 天：选用这条案例，复核会打 WARN。"
                + "优先换更近的案例；确需保留则做时点修正并在修正说明里写明修正依据与幅度");
        return List.of(warning);
    }

    // ==================== 指纹去重 ====================

    /**
     * 按指纹去重，保留更优的那一条
     *
     * <p>🔴 指纹为空的行<b>不参与去重</b>，原样保留：
     * 指纹由「小区名 + 坐落 + 成交日期 + 成交价」拼成（{@code CASE_DUPLICATE_FINGERPRINT}），
     * 缺任一项就没有指纹。把「没有指纹」当成「指纹相同」的话，
     * 所有缺小区名的案例会被合成一条 —— 而缺小区名恰恰是 §11.2.2 屏 1
     * 明确允许的录入形状（只填坐落地址也能存）。
     *
     * <p>⚠️ 用位置索引而不是 {@code List#indexOf} 定位要替换的那一行。
     * {@code QlzgCaseDO} 挂着 {@code @Data}，它的 {@code equals} 比<b>全部</b>字段 ——
     * 而 {@code fingerprint} 本身就是其中一个字段，所以「同指纹」的两行必然在别处不同，
     * {@code indexOf} <b>眼下</b>也找得对，只是 O(n)。
     *
     * <p>🔴 但它找得对是<b>巧合</b>，不是不变量：哪天有人给 {@code fingerprint} 挂上
     * {@code @EqualsAndHashCode.Exclude}（一个极其自然的动作 ——「指纹是派生值，
     * 不该参与相等性判断」），或者把这条路径改成走一个不含指纹的投影对象，
     * {@code indexOf} 就开始返回<b>前一条</b>的位置：被覆盖掉的是一条与本次去重
     * 毫不相干的案例，而两条同指纹的案例双双留下 —— 名次照排、条数照报，
     * 于是 {@code candidateCount} 含重复，三档界判的是错的数，R48 该触发时不触发。
     * 位置索引不经过 {@code equals}，对这类改动免疫。
     *
     * <p>📌 所以这件事<b>没有</b>单元测试能钉住（构造不出一个「今天就会错位」的输入），
     * 正本只能写在这里。{@code QlzgCaseRecallServiceImplTest} 钉的是可观测的结果：
     * 两组指纹交错时各自替换各自的槽位、留下的是哪一条。
     */
    private List<QlzgCaseDO> dedupByFingerprint(List<QlzgCaseDO> rows) {
        List<QlzgCaseDO> result = new ArrayList<>(rows.size());
        Map<String, Integer> positionByFingerprint = new HashMap<>(rows.size() * 2);
        for (QlzgCaseDO row : rows) {
            String fingerprint = row.getFingerprint();
            if (!StringUtils.hasText(fingerprint)) {
                result.add(row);
                continue;
            }
            Integer position = positionByFingerprint.get(fingerprint);
            if (position == null) {
                positionByFingerprint.put(fingerprint, result.size());
                result.add(row);
                continue;
            }
            if (prefer(row, result.get(position))) {
                result.set(position, row);
            }
        }
        return result;
    }

    /**
     * 两条同指纹的案例，留哪一条
     *
     * <p>🔴 三级择一，前两级都有明确的业务出处，第三级只为确定性：
     * <ol>
     *   <li><b>已核实优先</b> —— {@code CASE_SHARED_ROW_IMMUTABLE} 的文案写的就是
     *       「指纹相同时召回会去重并保留已核实的那条」。已核实意味着有人对着
     *       佐证材料核过一遍，而未核实的那条可能正是被核实推翻的那一版；</li>
     *   <li><b>私有优先</b> —— 机构在私有库里另录一条同指纹的案例，
     *       唯一的动机就是「共享库那条不对，我按我自己拿到的证据另录一条」。
     *       留共享那条等于把他的纠错动作静默丢弃，而界面上看不出任何差别
     *       （两条的小区名、坐落、成交日期、成交价<b>完全相同</b> —— 指纹相同就是这个意思），
     *       只有价格不同，而那正是他要纠的那个字段；</li>
     *   <li><b>编号小的优先</b> —— 前两级都打平时必须有一个确定的答案，
     *       否则留哪条取决于 SQL 返回顺序，D5 直接破功。</li>
     * </ol>
     */
    private static boolean prefer(QlzgCaseDO candidate, QlzgCaseDO current) {
        boolean candidateVerified = QlzgCaseDO.VERIFIED_YES.equals(candidate.getIsVerified());
        boolean currentVerified = QlzgCaseDO.VERIFIED_YES.equals(current.getIsVerified());
        if (candidateVerified != currentVerified) {
            return candidateVerified;
        }
        boolean candidateShared = candidate.shared();
        boolean currentShared = current.shared();
        if (candidateShared != currentShared) {
            return !candidateShared;
        }
        return candidate.getId() != null && current.getId() != null
                && candidate.getId() < current.getId();
    }

    // ==================== 六层的实际状态 ====================

    private List<QlzgCaseRecallResult.LayerStatus> buildLayerStatuses(
            List<QlzgCaseRecallLayer> layers, QlzgCaseRecallFacts subjectFacts, LocalDate baseDate) {
        List<QlzgCaseRecallResult.LayerStatus> statuses = new ArrayList<>(layers.size());
        for (QlzgCaseRecallLayer layer : layers) {
            QlzgRecallLayerOpEnum op = layer.opEnum();
            QlzgCaseRecallResult.LayerStatus status = new QlzgCaseRecallResult.LayerStatus();
            status.setLayer(layer.getLayer());
            status.setField(layer.getField());
            status.setOp(layer.getOp());
            status.setOpDescription(op != null ? op.getDescription() : null);
            status.setHard(layer.getHard());
            status.setThreshold(layer.threshold());
            status.setApplied(layerApplied(op, layer, subjectFacts, baseDate));
            status.setNote(layer.getNote());
            statuses.add(status);
        }
        return statuses;
    }

    /**
     * 这一层在本次召回里<b>真的起作用了</b>吗
     *
     * <p>🔴 硬层（{@code EQ}）的判据是「标的填了这一项」：
     * {@code selectRecallCandidates} 对空参数是<b>跳过</b>那个 {@code =}，
     * 不是拼一个 {@code = NULL}（后者会召回 0 条并触发闸 B，
     * 那是把一个数据缺口伪装成一个业务结论）。
     * 所以标的没填用途时，用途这一层没生效，而这件事必须能被看见 ——
     * 否则评估师会以为名单上的案例都是「同用途」的。
     *
     * <p>🔴 时点窗（{@code GE_MONTHS_BEFORE_BASE}）不看标的：
     * 它的 {@code field} 是 {@code transaction_date}，那是<b>案例侧</b>的事实，
     * 标的侧压根没有。它要的是基准日，而基准日为空时整个召回已经被拒了
     * （{@code CASE_RECALL_BASE_DATE_REQUIRED}），所以这里只判阈值配没配。
     */
    private static boolean layerApplied(QlzgRecallLayerOpEnum op, QlzgCaseRecallLayer layer,
                                        QlzgCaseRecallFacts subjectFacts, LocalDate baseDate) {
        if (op == null) {
            return false;
        }
        String field = layer.getField();
        return switch (op) {
            case EQ -> StringUtils.hasText(field) && subjectFacts.text(field) != null;
            case BETWEEN_RATIO -> subjectFacts.decimal(field) != null && layer.threshold() != null;
            case GE_MONTHS_BEFORE_BASE -> baseDate != null && layer.threshold() != null;
            case ST_DISTANCE_SPHERE -> subjectFacts.geo(field) != null && layer.threshold() != null;
        };
    }

    // ==================== 标的侧缺的事实 ====================

    /**
     * 打分表与召回层<b>真的用到</b>、而标的侧又没有的事实
     *
     * <p>🔴 只列用到的键：把标的属性表里所有空项都列出来，
     * 一份 20 条的清单和没有清单一样没用。
     *
     * <p>🔴 只列<b>标的侧有的</b>键（{@link QlzgCaseRecallFacts#subjectFactKeys()}）：
     * 成交日期 / 做低已还原 / 已核实 / 来源类型四个键只在案例侧存在，
     * 把它们列进来会得到一份评估师永远消不掉的清单。
     *
     * <p>⚠️ 文案优先取打分表里那一项的 {@code label}（机构自己的措辞），
     * 没有对应打分项时（例如召回层用到的 {@code city_code}）退回
     * {@link QlzgCaseRecallFacts#labelOf} 的内置名。
     * 🔴 顺序是<b>确定的</b>：按打分表的数组顺序，再按召回层的层号顺序 ——
     * 用 {@code HashSet} 的话这份清单每次刷新都可能换一个顺序，
     * 而评估师是按位置记「第一条要补什么」的。
     */
    private List<String> collectMissingFacts(List<QlzgCaseRecallLayer> layers,
                                             QlzgCaseScoreWeights weights,
                                             QlzgCaseRecallFacts subjectFacts) {
        List<String> subjectKeys = QlzgCaseRecallFacts.subjectFactKeys();
        Set<String> missing = new LinkedHashSet<>(8);
        Map<String, String> labelByField = new HashMap<>(16);
        for (QlzgCaseScoreWeights.Item item : weights.getItems()) {
            String field = item.getField();
            if (StringUtils.hasText(field) && StringUtils.hasText(item.getLabel())) {
                labelByField.putIfAbsent(field, item.getLabel());
            }
            addIfMissing(missing, field, subjectKeys, subjectFacts);
        }
        for (QlzgCaseRecallLayer layer : layers) {
            addIfMissing(missing, layer.getField(), subjectKeys, subjectFacts);
        }
        List<String> labels = new ArrayList<>(missing.size());
        for (String key : missing) {
            String label = labelByField.get(key);
            labels.add(StringUtils.hasText(label) ? label : QlzgCaseRecallFacts.labelOf(key));
        }
        return labels;
    }

    private static void addIfMissing(Set<String> missing, String field, List<String> subjectKeys,
                                     QlzgCaseRecallFacts subjectFacts) {
        if (!StringUtils.hasText(field) || !subjectKeys.contains(field)) {
            return;
        }
        if (!subjectFacts.has(field)) {
            missing.add(field);
        }
    }

    // ==================== 处置（§11.2.5） ====================

    private void applyDisposition(QlzgCaseRecallResult result, int candidateCount, String categoryCode) {
        QlzgRecallDispositionEnum disposition = QlzgRecallDispositionEnum.ofCount(candidateCount);
        result.setDispositionCode(disposition.getType());
        result.setProcedureLimitedRequired(disposition.procedureLimitedRequired());
        result.setReviewRuleCode(disposition == QlzgRecallDispositionEnum.FEW ? REVIEW_RULE_CODE_R48 : null);

        // 🔴 forbidden 优先于「召回 0 条」：品类禁用比较法时，
        //    再录 100 条案例也不会让比较法变成可选，
        //    而先说「0 条」会让评估师去案例台账里补案例 —— 补了也没用
        QlzgMethodCodes methodCodes = categoryService.getMethodCodes(categoryCode);
        boolean forbidden = methodCodes.isForbidden(QlzgMethodCodes.MARKET_COMPARISON);
        boolean allowed = disposition.comparisonMethodUsable() && !forbidden;
        result.setComparisonMethodAllowed(allowed);
        result.setComparisonMethodBlockReason(blockReason(forbidden, disposition));

        StringBuilder text = new StringBuilder(switch (disposition) {
            case NONE -> "召回 0 条可比案例：闸 B 拦下市场比较法。项目仍可改用成本法 / 收益法，"
                    + "但「为什么没用比较法」这句话必须写进报告的假设和限制条件";
            // 🔴 条数阈值取自 OK_MIN_COUNT，不写 3：这句话进 dispositionText、是给评估师看的，
            //    写死数字的后果是阈值一改、判定跟着改了而文案还在说旧的数，且不报错。
            // ⚠️ 「（BLOCK 级）」这三个字<b>是</b>写死的，因为 R48 的 severity 就是 BLOCK；
            //    钉住它的是 QlzgSeedRulePinTest（断言脚本 07 里 R48 那一行的 severity == BLOCK）。
            //    这里刻意不为了消掉这个字面量而去读库：理由与 R32_MAX_DAYS_DEFAULT 的
            //    「钉住而不是读取」是同一条，写在那个常量的 javadoc 里。
            case FEW -> "召回 " + candidateCount + " 条可比案例（不足 "
                    + QlzgRecallDispositionEnum.OK_MIN_COUNT + " 条）：比较法可用，"
                    + "但成稿时 " + REVIEW_RULE_CODE_R48 + "（BLOCK 级）会要求披露，"
                    + "并把项目标记为「限制程序」";
            case OK -> "召回 " + candidateCount + " 条可比案例";
        });
        if (forbidden) {
            text.append("。⚠️ 本品类把市场比较法列进了 method_codes.forbidden，")
                    .append("补再多案例也不会让它变成可选");
        }
        if (Boolean.TRUE.equals(result.getTruncated())) {
            text.append("。⚠️ 候选被截断在 ").append(result.getCandidateLimit())
                    .append(" 条：排在它之外、但可能更可比的案例没有参与打分，")
                    .append("请缩小辖区或补全标的属性后重试");
        }
        result.setDispositionText(text.toString());
    }

    private static String blockReason(boolean forbidden, QlzgRecallDispositionEnum disposition) {
        if (forbidden) {
            return "品类的 method_codes.forbidden 里有 MARKET_COMPARISON（特殊用途资产不给比较法）："
                    + "这与召回条数无关，补案例不会改变它";
        }
        if (!disposition.comparisonMethodUsable()) {
            return "召回 0 条可比案例，闸 B 拦下 MARKET_COMPARISON："
                    + "比较法要有案例才能做，改用成本法 / 收益法并在限制条件里说明";
        }
        return null;
    }

    // ==================== 事实键校验 ====================

    private void validateFactKeys(String categoryCode, List<QlzgCaseRecallLayer> layers,
                                  QlzgCaseScoreWeights weights) {
        List<String> known = QlzgCaseRecallFacts.knownFactKeys();
        for (QlzgCaseRecallLayer layer : layers) {
            if (!known.contains(layer.getField())) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                        "case_recall_layers（第 " + layer.getLayer() + " 层的 field「" + layer.getField()
                                + "」不是已知的事实键 " + known + "。事实键是第三个命名空间，"
                                + "既不是 qlzg_case 的列名也不全是标的属性的键名，"
                                + "两侧各自翻译，见 QlzgCaseRecallFacts 的类注释）");
            }
        }
        for (QlzgCaseScoreWeights.Item item : weights.getItems()) {
            if (!known.contains(item.getField())) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                        "case_score_weights（项「" + item.getCode() + "」的 field「" + item.getField()
                                + "」不是已知的事实键 " + known + "。写错键名不会报错，"
                                + "只会让这一项恒记 SKIP 并在明细里写「标的没填 X」——"
                                + "而那不是数据缺口，是引擎不认识这个键，补标的属性永远补不好）");
            }
        }
    }

    // ==================== 小工具 ====================

    private static LocalDate transactionDateOf(QlzgCaseRecallResult.ScoredCandidate candidate) {
        return candidate.getCaseRow().getTransactionDate();
    }

    private static Long idOf(QlzgCaseRecallResult.ScoredCandidate candidate) {
        return candidate.getCaseRow().getId();
    }

    /**
     * 项目在报错文案里的名字
     *
     * <p>⚠️ 优先项目名，退回项目编号：{@code project_name} 在立项时可以为空
     * （只有委托方与品类是必填），而一句「项目「null」还没有填评估基准日」
     * 会让评估师以为是系统坏了。
     */
    private static String projectLabel(QlzgProjectDO project) {
        return StringUtils.hasText(project.getProjectName())
                ? project.getProjectName() : project.getProjectNo();
    }

}
