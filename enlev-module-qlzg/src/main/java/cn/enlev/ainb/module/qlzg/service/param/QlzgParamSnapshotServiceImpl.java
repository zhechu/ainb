package cn.enlev.ainb.module.qlzg.service.param;

import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamSnapshotChangeReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseAdjustmentDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamSnapshotDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.calculation.QlzgCalculationMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseAdjustmentMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamSnapshotMapper;
import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers;
import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgFactorAggregator;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_ADJUSTMENT_AGGREGATE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_CONFIRM_ITEM_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_CONFIRM_MODIFY_REASON_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_CONFIRM_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_SNAPSHOT_CHANGE_REASON_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_SNAPSHOT_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_VALUE_REQUIRED;

/**
 * 口径冻结快照 Service 实现
 *
 * <h3>🔴 冻结时<b>不</b>重跑查参，一律按调用方给定的 {@code paramId} 取行</h3>
 * 「重跑一次四维回退、拿最新命中的那行」听起来更保险，实际是错的：
 * 评估师在确认页上看到的是<b>预览那一刻</b>命中的行，
 * 而参数库可能在这中间被人改过（新增一条更具体的机构内部参数）。
 * 重跑的话，冻进去的<b>不是他确认过的那一行</b> ——
 * 而「我确认过参数」这句主张的全部意义就在于确认的对象与冻结的对象是同一个。
 * 所以本类只按 {@code paramId} 取行，并校验它的 {@code param_key} 与提交上来的一致。
 *
 * <h3>🔴 溯源行<b>先</b>写、快照<b>后</b>写，顺序不能反</h3>
 * {@code qlzg_param_snapshot.provenance_id} 指着 {@code qlzg_provenance.id}，
 * 而本表<b>不提供</b>修改入口（{@code PROVENANCE_IMMUTABLE}）——
 * 所以「先写快照、再补溯源、回填 provenance_id」这条路<b>不存在</b>：
 * 回填是一次 UPDATE，而快照行的 {@code basis} / {@code frozen_value_*}
 * 同样不该有第二个写入方。
 * 顺序写反的唯一后果是 {@code provenance_id} 为 NULL，
 * 而它 NULL 是<b>合法</b>的（DDL 可空），于是这个错<b>不会报</b>：
 * 三年后翻档案，值与依据都在，就是追不到那条 {@code locator} 里的回退路径。
 *
 * <h3>🔴 本类<b>不</b>给 {@code qlzg_provenance.attribution} 赋值</h3>
 * 那一列的列注释把它绑在 {@code qlzg_case_source.attribution_required}
 * （案例数据源要求的署名文本 → 闸 G-10 / R47）上。
 * 参数的「发布机关」是 {@code qlzg_param.published_by}，语义不同 ——
 * 混填的后果是 I6 的溯源面板按 {@code attribution} 渲染署名时，
 * 一条 PARAM 行显示出一句谁也没要求过的署名文本。
 * {@code published_by} 写进 {@code snapshot_text}，那里是自由文本的自我证明。
 *
 * <h3>🔴 {@code adj_*} 那五行的值是<b>聚合出来的</b>，聚合就在本类里做</h3>
 * 见接口注释同名那一段。落在本类的三条实现纪律：
 * <ol>
 *   <li><b>聚合器是 {@code engine/valuation/QlzgFactorAggregator}</b>，不是这里再写一遍算式。
 *       它的输出直接进指纹，所以它被 {@code QlzgCalcPathDisciplineGuardTest} 管着
 *       （禁 {@code double}、禁浮点字面量、禁 {@code HashMap}、禁 {@code .setScale(数字)}）；
 *       本类在 {@code service/param}，<b>不在</b>那个扫描域里 ——
 *       算式写在这里就没人看着了；</li>
 *   <li><b>项集取自 {@code param_schema} 的声明，不取自查到的行</b>：缺项补
 *       {@link QlzgFactorAggregator#NO_DIFFERENCE}，孤儿行（{@code factor_key} 已不在
 *       schema 里的明细）因此进不来。后果被
 *       {@code QlzgFactorAggregatorTest#orphanRowWouldSilentlyShiftTheTotal} 钉着
 *       （类别合计 102 → 132、修正系数 0.9804 → 0.7576，评估值低约 23%，
 *       而两个值都在 {@code range [0.5, 2.0]} 之内，区间校验拦不住）；</li>
 *   <li>🔴 <b>没有因素明细时逐字退回旧行为</b>：{@code source_type} 仍抄参数库、
 *       {@code frozen_value_json} 仍为 null。收益法 / 成本法与全部存量参数走这一支，
 *       于是 {@code FrozenParam#canonicalValue()} 的字节不变、存量档案的指纹不漂。</li>
 * </ol>
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgParamSnapshotServiceImpl implements QlzgParamSnapshotService {

    /** {@code qlzg_param_snapshot.basis} 的列宽（脚本 15 补的列） */
    private static final int BASIS_MAX = 1000;
    /** {@code qlzg_param_snapshot.change_reason} 的列宽（脚本 03） */
    private static final int CHANGE_REASON_MAX = 500;
    /** {@code qlzg_param_snapshot.frozen_value_str} 的列宽（脚本 03） */
    private static final int FROZEN_STR_MAX = 500;

    @Resource
    private QlzgParamSnapshotMapper snapshotMapper;

    @Resource
    private QlzgParamMapper paramMapper;

    // 🔴 I6-a 起改走 QlzgProvenanceService，不再直接摸 Mapper：
    //    本类原先自己 new 一个 DO 就 insert，绕过了全部校验
    //    （locator 空不空、snapshot_text 空不空、置信度该不该有）。
    //    一条写路径一套校验 —— 而「PARAM 是第一个写入方」这件事
    //    正是它最该被校验的理由：后来那四个写入方是照着它抄的
    @Resource
    private QlzgProvenanceService provenanceService;

    @Resource
    private QlzgCalculationMapper calculationMapper;

    /**
     * 🔴 值<b>只读不写</b>：因素明细的写入口在 {@code QlzgCaseAdjustmentService}（录入页），
     * 本类只在冻结那一刻把它聚合进 {@code frozen_value_json}。
     * 一次冻结读一遍全标的的明细（住宅品类 212 行），不按案例、也不按修正步分次查 ——
     * 3 案例 × 5 步是 15 次往返，而分次查还会读到「半新半旧」的中间态
     *
     * <p>⚠️ 唯一的写入是 {@link #stampFrozenAdjustments}，而它写的是<b>锁</b>不是值
     * （{@code frozen_at} / {@code calculation_id} 两列）：
     * 「聚合出系数」与「锁死这批行」必须是同一次动作 ——
     * 少了后者，{@code frozen_at} 全仓没有写入方、恒为 NULL，
     * {@code QlzgCaseAdjustmentDO#getFrozenAt()} 那句「非空即不可变」永远不成立，
     * 录入侧的冻结闸恒开：评估师在报告定稿之后还能改纸上那张因素表里的任何一个数，
     * 改完全程 200 无异常，而归档的 {@code input_snapshot} 与纸面从此对不上。
     * 所以这条写入<b>不能</b>挪到录入侧（那时还不知道哪次测算会出报告），
     * 也不能挪进事务之外。
     */
    @Resource
    private QlzgCaseAdjustmentMapper caseAdjustmentMapper;

    @Resource
    private QlzgSubjectService subjectService;

    @Resource
    private QlzgProjectService projectService;

    @Resource
    private QlzgCategoryService categoryService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<Long> freeze(FreezeCommand command) {
        if (command == null) {
            throw invalidParamException("冻结指令不能为空");
        }
        if (command.calculationId() == null) {
            throw invalidParamException("冻结口径必须绑定一次测算：没有测算的快照是一次没人负责的确认");
        }
        if (command.subjectId() == null) {
            throw invalidParamException("冻结口径必须带标的编号：没有标的就取不到品类，"
                    + "于是无法校验提交上来的参数键还在不在清单里");
        }
        List<QlzgParamConfirmItem> items = command.items();
        if (items == null || items.isEmpty()) {
            throw invalidParamException("冻结口径至少要有一条参数");
        }
        Set<String> requiredKeys =
                command.requiredKeys() == null ? Collections.emptySet() : command.requiredKeys();
        if (requiredKeys.isEmpty()) {
            // 🔴 只 WARN 不拦：一个方法若真的一个参数都不需要，那是它自己的问题（I3-c 的方法实现），
            //    在这里抛异常会把「方法声明漏了必需键」变成「测算建不起来」，
            //    而前者是代码缺陷、后者是用户可见的故障，用后者掩盖前者查不出来
            log.warn("[freeze][测算({}) 的必需参数清单为空，参数确认闸本次不拦任何东西]", command.calculationId());
        }

        Long tenantId = TenantContextHolder.getRequiredTenantId();
        Long loginUserId = SecurityFrameworkUtils.getLoginUserId();
        // 🔴 一次冻结共用同一个 frozenAt：逐行取 now() 的话，同一次确认的几十条快照
        //    会带上几十个不同的时间戳，而它们本应是「同一个动作」。
        //    档案里「这次口径是什么时候确认的」会有几十个答案
        LocalDateTime frozenAt = LocalDateTime.now();

        QlzgSubjectDO subject = subjectService.validateSubjectExists(command.subjectId());
        String categoryCode = categoryCodeOf(subject);
        // 🔴 param_schema 读【两遍】而不是取 scope=null 的一遍：
        //    这一遍只要 scope=PARAM（参数键清单 + adj_* 的 scale/range），
        //    因素项是 scope=SUBJECT_ATTR，只在真的终选了案例时才读（见 buildFactorPlan）。
        //    收益法 / 成本法与全部存量单测因此不会多一次 JSON 解析
        Map<String, QlzgParamSchemaItem> paramItems = paramItemsByKey(categoryCode);
        Map<String, QlzgParamConfirmItem> byKey = validateItems(items, paramItems.keySet(), subject);
        validateRequiredKeysConfirmed(requiredKeys, byKey);
        FactorPlan factorPlan = buildFactorPlan(command, categoryCode, paramItems);

        List<Long> snapshotIds = new ArrayList<>(items.size());
        for (QlzgParamConfirmItem item : items) {
            if (!item.confirmed()) {
                // 🔴 未确认且不在必需清单里 = 本次测算用不到它（例如收益法的资本化率
                //    出现在比较法的确认页上）。不冻：冻一条没确认的值进口径，
                //    比不冻更坏 —— 它在档案里与确认过的行长得一模一样
                continue;
            }
            snapshotIds.add(freezeOne(item, command, tenantId, loginUserId, frozenAt, factorPlan));
        }
        stampFrozenAdjustments(factorPlan, frozenAt, command.calculationId());
        log.info("[freeze][测算({}) 标的({}) 冻结 {} 条口径，提交 {} 条，其中逐案聚合 {} 步]",
                command.calculationId(), command.subjectId(), snapshotIds.size(), items.size(),
                factorPlan.stepsByParamKey().size());
        return snapshotIds;
    }

    /**
     * 🔴 冻结成功后把因素明细锁上 —— 少这一步，{@code qlzg_case_adjustment.frozen_at}
     * 全仓<b>没有任何写入方</b>，于是它恒为 NULL、
     * {@code QlzgCaseAdjustmentDO#getFrozenAt()} 那句「非空即不可变」永远不成立，
     * 而录入侧的冻结闸判的正是它：<b>闸恒开</b>，
     * 评估师在报告定稿之后还能改纸上那张因素表里的任何一个数，
     * 改完全程 200 无异常，而归档的 {@code input_snapshot} 与纸面从此对不上。
     *
     * <p>⚠️ 放在<b>循环之后</b>：{@code freezeOne} 会抛（改了派生值、聚合非法……），
     * 而本方法是 {@code @Transactional} 的，抛了会一起回滚 ——
     * 顺序本身不影响正确性，放后面只是为了让「先有快照、再锁明细」这件事
     * 在读代码时与它发生的顺序一致
     */
    private void stampFrozenAdjustments(FactorPlan plan, LocalDateTime frozenAt, Long calculationId) {
        if (plan.isEmpty() || plan.rowIdsToFreeze().isEmpty()) {
            return;
        }
        int stamped = caseAdjustmentMapper.markFrozen(plan.rowIdsToFreeze(), frozenAt, calculationId);
        log.info("[freeze][测算({}) 锁定 {} 行因素明细（本次共 {} 行在范围内，其余早已冻过）]",
                calculationId, stamped, plan.rowIdsToFreeze().size());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public QlzgParamSnapshotDO changeFrozenValue(QlzgParamSnapshotChangeReqVO reqVO) {
        QlzgParamSnapshotDO snapshot = snapshotMapper.selectById(reqVO.getId());
        if (snapshot == null) {
            throw exception(PARAM_SNAPSHOT_NOT_EXISTS);
        }
        String changeReason = reqVO.getChangeReason();
        if (!StringUtils.hasText(changeReason)) {
            // 🔴 VO 上已经有 @NotBlank，这里是第二道：Service 之间的调用不经过 @Valid，
            //    而「不留痕的变更」正是 R35 要拦的那件事，不能只靠 HTTP 那一层
            throw exception(PARAM_SNAPSHOT_CHANGE_REASON_REQUIRED);
        }
        validateValueShapeUnchanged(snapshot, reqVO);

        BigDecimal valueNum = reqVO.getValueNum();
        String valueStr = reqVO.getValueStr();
        Map<String, Object> valueJson = reqVO.getValueJson();
        if (valueNum == null && valueStr == null && (valueJson == null || valueJson.isEmpty())) {
            throw exception(PARAM_VALUE_REQUIRED, snapshot.getParamKey());
        }
        if (!isValueChanged(snapshot, valueNum, valueStr, valueJson)) {
            // 🔴 值没变就当没发生：理由写在接口注释里（误报「你改了口径」的代价是用户学会编理由）
            log.info("[changeFrozenValue][快照({}) 参数({}) 提交的理由是「{}」，但值与库里一致，不计一次变更]",
                    snapshot.getId(), snapshot.getParamKey(), changeReason);
            return snapshot;
        }

        QlzgParamSnapshotDO updateObj = new QlzgParamSnapshotDO();
        updateObj.setId(snapshot.getId());
        updateObj.setFrozenValueNum(valueNum);
        updateObj.setFrozenValueStr(truncate(valueStr, FROZEN_STR_MAX));
        updateObj.setFrozenValueJson(valueJson);
        updateObj.setChangeReason(truncate(changeReason, CHANGE_REASON_MAX));
        updateObj.setChangeCount(currentChangeCount(snapshot) + 1);
        snapshotMapper.updateById(updateObj);

        int staled = calculationMapper.markStale(snapshot.getCalculationId());
        log.info("[changeFrozenValue][快照({}) 参数({}) 已改，变更次数 {} → {}，标记 STALE 的测算行数 {}]",
                snapshot.getId(), snapshot.getParamKey(), currentChangeCount(snapshot),
                updateObj.getChangeCount(), staled);
        return snapshotMapper.selectById(snapshot.getId());
    }

    @Override
    public List<QlzgParamSnapshotDO> getSnapshotListByCalculationId(Long calculationId) {
        return snapshotMapper.selectListByCalculationId(calculationId);
    }

    /**
     * 一次确认里的条目：键必须在清单里、不许重复
     *
     * @return 按 {@code paramKey} 索引的条目，<b>保持提交顺序</b>
     */
    private Map<String, QlzgParamConfirmItem> validateItems(List<QlzgParamConfirmItem> items,
                                                            Set<String> declaredKeys,
                                                            QlzgSubjectDO subject) {
        Map<String, QlzgParamConfirmItem> byKey = new LinkedHashMap<>();
        for (QlzgParamConfirmItem item : items) {
            if (item == null || !StringUtils.hasText(item.paramKey())) {
                throw invalidParamException("确认条目必须带参数键");
            }
            if (!declaredKeys.contains(item.paramKey())) {
                throw exception(PARAM_CONFIRM_ITEM_UNKNOWN, item.paramKey(), subjectLabel(subject));
            }
            if (byKey.putIfAbsent(item.paramKey(), item) != null) {
                // 🔴 重复键不给专门的错误码：它是<b>请求本身畸形</b>（同一个键出现两次），
                //    与「参数库没有这一条」那类业务问题不同源，
                //    而错误码是给评估师读的，畸形请求读它没有意义
                throw invalidParamException("参数键「" + item.paramKey() + "」在一次确认里出现了两次");
            }
        }
        return byKey;
    }

    /**
     * 必需键的闸：{@code confirmed=true} 且 {@code paramId} 非空，否则整次冻结回滚
     */
    private void validateRequiredKeysConfirmed(Set<String> requiredKeys,
                                               Map<String, QlzgParamConfirmItem> byKey) {
        if (requiredKeys.isEmpty()) {
            return;
        }
        // 🔴 TreeSet：必需键来自调用方的 Set，若是 HashSet 则遍历顺序不确定，
        //    于是「缺三个键时报哪三个、按什么顺序报」会随 JVM 变 ——
        //    而这句话是要写进档案与日志的
        List<String> missing = new TreeSet<>(requiredKeys).stream()
                .filter(key -> {
                    QlzgParamConfirmItem item = byKey.get(key);
                    return item == null || !item.confirmed() || item.paramId() == null;
                })
                .toList();
        if (!missing.isEmpty()) {
            throw exception(PARAM_CONFIRM_REQUIRED, String.join("、", missing));
        }
    }

    /**
     * 冻一条：先写溯源、再写快照，两步在同一个事务里
     *
     * @param factorPlan 因素聚合计划，见 {@link #buildFactorPlan}。
     *                   🔴 它<b>命中</b>当前键时，这一行的三个值列与 {@code source_type}
     *                   全部由聚合结果决定，参数库里那一行的 {@code value_num} 与
     *                   {@code source_type} <b>都不进快照</b>
     */
    private Long freezeOne(QlzgParamConfirmItem item, FreezeCommand command, Long tenantId,
                           Long loginUserId, LocalDateTime frozenAt, FactorPlan factorPlan) {
        QlzgParamDO param = paramMapper.selectVisibleById(tenantId, item.paramId());
        if (param == null) {
            // 🔴 刻意用 selectVisibleById 而不是 selectById：平台级参数的 tenant_id 是 NULL，
            //    走拦截器的 selectById 取不到它 —— 而四维回退最底层命中的恰恰是这一批行
            throw exception(PARAM_NOT_EXISTS);
        }
        if (!item.paramKey().equals(param.getParamKey())) {
            throw invalidParamException("参数键「" + item.paramKey() + "」与编号 " + item.paramId()
                    + " 指向的那一行（" + param.getParamKey() + "）不是同一个参数");
        }
        if (!QlzgParamDO.STATUS_ENABLED.equals(param.getStatus())) {
            throw invalidParamException("参数「" + item.paramKey() + "」已停用，不能进入口径快照。"
                    + "通常是确认页开着的时候有人停用了它，请重新打开确认页");
        }

        boolean modified = isModified(param, item);
        // 🔴 聚合【先】做，它决定这一行的值、来源类型与依据
        DerivedCoefficients derived = factorPlan.isEmpty()
                ? null : aggregate(item.paramKey(), factorPlan);
        if (derived != null && modified) {
            // 🔴 抛错而不是「收下理由、然后照旧用聚合值」：后者会让评估师以为
            //    他手填的那个数生效了，而纸面上印的还是那张 53 行的因素明细表 ——
            //    表上的数与算式用的数就此分叉，且两处在同一份报告里、看着像同一个数
            throw invalidParamException("参数「" + item.paramKey() + "」的值由 "
                    + derived.factorCount() + " 项因素系数逐案聚合得出（算式：类别合计 = Σ系数 − (项数 − 1) × 100，"
                    + "修正系数 = 100 ÷ 合计），不能在参数确认页直接改。"
                    + "要调整请去「因素明细」页改对应案例的系数");
        }

        // 🔴 未改动时冻【库里】的那一份值，不是调用方传上来的那一份：
        //    0.06 与 0.0600 是 equals 不等、compareTo 相等的两个值，
        //    而 D5 比的是 JSON 序列化哈希，标度差一位就红
        BigDecimal valueNum = modified ? item.valueNum() : param.getValueNum();
        String valueStr = truncate(modified ? item.valueStr() : param.getValueStr(), FROZEN_STR_MAX);
        Map<String, Object> valueJson = modified ? item.valueJson() : param.getValueJson();
        String sourceType = param.getSourceType();
        if (derived != null) {
            // 🔴🔴 三个值列与 source_type 一起换。source_type 这一处是全部差别所在：
            //    它是 MarketComparisonMethod 那个【响的】回退判据，
            //    照抄参数库的话判据恒假 → 取不到逐案系数就静默回落到代表值 →
            //    三个案例共用一个系数、比准价格接近但不等、报告照出、全程 200 无异常
            valueNum = QlzgFactorAggregator.representative(derived.perCase(), derived.scale());
            // 🔴 文本值一律置空：这一行现在是数值型的逐案系数，
            //    留着参数库里那个 str 会让「值的形状」在归档里自相矛盾
            valueStr = null;
            valueJson = derived.bySort();
            sourceType = QlzgParamSourceTypeEnum.FACTOR_DERIVED.getType();
        }
        if (valueNum == null && valueStr == null && (valueJson == null || valueJson.isEmpty())) {
            throw exception(PARAM_VALUE_REQUIRED, item.paramKey());
        }
        if (modified && !StringUtils.hasText(item.modifyReason())) {
            throw exception(PARAM_CONFIRM_MODIFY_REASON_REQUIRED,
                    item.paramKey(), describeValue(valueNum, valueStr, valueJson));
        }
        String basis = modified
                ? appendModifyReason(param.getBasis(), item.modifyReason())
                : truncate(param.getBasis(), BASIS_MAX);
        if (derived != null) {
            basis = truncate(appendDerivedNote(basis, derived), BASIS_MAX);
        }

        // 🔴 溯源行【先】写、快照【后】写，理由见类注释第二段。
        //    provenanceService.create 自己不开事务，它就在本方法所在的那个事务里
        Long provenanceId = provenanceService.create(
                QlzgProvenanceService.CreateCommand.builder()
                        .reportId(command.reportId())
                        .sourceType(QlzgProvenanceSourceTypeEnum.PARAM)
                        // 🔴 source_id 是【参数库那一行】而不是快照行，
                        //    两处理由：这一刻快照行还不存在（它就是下面那条 insert），
                        //    而 QlzgProvenanceMapper#selectIdsBySource 的注释明写
                        //    PARAM 的回填走 qlzg_param_snapshot.provenance_id、不走 (类型, 编号) 那条路
                        .sourceId(param.getId())
                        // 🔴 回退路径【原样】带过来，不在这里重拼，见 buildLocator 的注释
                        .locator(buildLocator(param, item.fallbackPath()))
                        .snapshotText(buildSnapshotText(param, valueNum, valueStr, valueJson, basis))
                        // 🔴 basis_file_id 就是「原文快照文件」：一条政府发布参数的 basis_file_id
                        //    指着上传的那份红头文件，正是溯源面板要能点开看的东西
                        .snapshotFileId(param.getBasisFileId())
                        .snapshotAt(frozenAt)
                        .build());

        QlzgParamSnapshotDO snapshot = new QlzgParamSnapshotDO();
        snapshot.setReportId(command.reportId());
        snapshot.setCalculationId(command.calculationId());
        snapshot.setParamId(param.getId());
        snapshot.setParamKey(param.getParamKey());
        snapshot.setFrozenValueNum(valueNum);
        snapshot.setFrozenValueStr(valueStr);
        snapshot.setFrozenValueJson(valueJson);
        snapshot.setSourceType(sourceType);
        snapshot.setBasis(basis);
        snapshot.setFrozenAt(frozenAt);
        snapshot.setFrozenBy(loginUserId);
        snapshot.setChangeCount(0);
        snapshot.setProvenanceId(provenanceId);
        snapshotMapper.insert(snapshot);
        return snapshot.getId();
    }

    // ========== 比对 ==========

    /**
     * 调用方传上来的值与参数库里那一行是否不同
     *
     * <p>🔴 数值用 {@code compareTo}，另外两个用 {@code Objects.equals}。
     * 数值这一处的差别是本方法存在的理由：{@code BigDecimal#equals} 连标度一起比，
     * 前端把 {@code 0.0600} 回传成 {@code 0.06} 是<b>什么都没改</b>，
     * 而 {@code equals} 会判成改了 → 要求写理由 → 用户学会编理由。
     *
     * <p>⚠️ 复合值（{@code valueJson}）用 {@code Map.equals}，它对<b>数字类型</b>敏感：
     * Jackson 解出来的 {@code 1} 是 {@code Integer}，库里 JSON 列解出来的可能是 {@code Long}。
     * 于是「没改」有极小概率被判成「改了」，方向是<b>安全</b>的那一侧
     * （多要一句理由，不会漏掉一次真偏离）。
     * 🔴 这条路径在 MVP 期是理论上的：脚本 06 灌的 12 个 {@code scope=PARAM} 键
     * 类型只有 DECIMAL / INT / STRING / ENUM，<b>没有一个是复合值</b>。
     */
    private static boolean isModified(QlzgParamDO param, QlzgParamConfirmItem item) {
        if (numericDiffers(param.getValueNum(), item.valueNum())) {
            return true;
        }
        if (!Objects.equals(param.getValueStr(), item.valueStr())) {
            return true;
        }
        return !Objects.equals(param.getValueJson(), item.valueJson());
    }

    /**
     * 已冻结的行与新值是否不同（{@link #isModified} 的快照版）
     *
     * <p>🔴 与 {@link #isModified} 是两套比较对象（一个是活表行、一个是快照行），
     * 但<b>判据必须一致</b>，所以数值那半共用 {@link #numericDiffers}。
     * 两边不一致的后果是「确认闸说没改、改口径页说改了」，
     * 而同一个值在两个界面上得到两个答案，用户不会怀疑界面，会怀疑数据。
     */
    private static boolean isValueChanged(QlzgParamSnapshotDO snapshot, BigDecimal valueNum,
                                          String valueStr, Map<String, Object> valueJson) {
        if (numericDiffers(snapshot.getFrozenValueNum(), valueNum)) {
            return true;
        }
        if (!Objects.equals(snapshot.getFrozenValueStr(), valueStr)) {
            return true;
        }
        return !Objects.equals(snapshot.getFrozenValueJson(), valueJson);
    }

    /**
     * 数值比较：{@code compareTo}，两个都为 null 视为相同
     *
     * <p>🔴 先判 null 再 {@code compareTo}：只有一个为 null 时
     * {@code a.compareTo(null)} 是 NPE，而 NPE 在这个位置的表现是「保存口径报系统异常」，
     * 排查方向会整个跑到数据库连接上去。
     */
    private static boolean numericDiffers(BigDecimal a, BigDecimal b) {
        if (a == null || b == null) {
            return a != b;
        }
        return a.compareTo(b) != 0;
    }

    /**
     * 「只能改值、不能改值的类型」—— 三个值列的非空形状必须与库里一致
     *
     * <p>🔴 这条规则同时挡住了「把某一列改成 NULL」：MP 的默认字段策略是 NOT_NULL，
     * {@code updateById} 会跳过所有 null 字段，所以那种请求<b>本来就会静默地什么都不做</b>。
     * 与其让它静默，不如说清楚为什么不行。
     */
    private static void validateValueShapeUnchanged(QlzgParamSnapshotDO snapshot,
                                                    QlzgParamSnapshotChangeReqVO reqVO) {
        List<String> added = new ArrayList<>(3);
        List<String> cleared = new ArrayList<>(3);
        collectShapeDiff("数值", snapshot.getFrozenValueNum() == null, reqVO.getValueNum() == null, added, cleared);
        collectShapeDiff("文本值", snapshot.getFrozenValueStr() == null, reqVO.getValueStr() == null, added, cleared);
        collectShapeDiff("复合值",
                snapshot.getFrozenValueJson() == null || snapshot.getFrozenValueJson().isEmpty(),
                reqVO.getValueJson() == null || reqVO.getValueJson().isEmpty(), added, cleared);
        if (added.isEmpty() && cleared.isEmpty()) {
            return;
        }
        StringBuilder sb = new StringBuilder("改口径只能改值，不能改值的类型：");
        if (!added.isEmpty()) {
            sb.append("这一行原本没有「").append(String.join("、", added)).append("」，本次却带上了；");
        }
        if (!cleared.isEmpty()) {
            sb.append("这一行原本有「").append(String.join("、", cleared))
                    .append("」，本次却把它清空了（清空在本仓做不到：字段策略是 NOT_NULL，null 会被跳过）；");
        }
        sb.append("要换一个口径请新建一条参数，不要改已冻结的这一条");
        throw invalidParamException(sb.toString());
    }

    private static void collectShapeDiff(String label, boolean oldAbsent, boolean newAbsent,
                                         List<String> added, List<String> cleared) {
        if (oldAbsent && !newAbsent) {
            added.add(label);
        } else if (!oldAbsent && newAbsent) {
            cleared.add(label);
        }
    }

    // ========== 品类口径 ==========

    /**
     * 标的所属项目的品类码
     */
    private String categoryCodeOf(QlzgSubjectDO subject) {
        QlzgProjectDO project = projectService.validateProjectExists(subject.getProjectId());
        String categoryCode = project.getCategoryCode();
        if (!StringUtils.hasText(categoryCode)) {
            throw invalidParamException("标的「" + subjectLabel(subject) + "」所属项目还没有品类码，"
                    + "于是没有 param_schema 可以校验参数键");
        }
        return categoryCode;
    }

    /**
     * 品类 {@code param_schema}（{@code scope=PARAM}）声明过的键 → 那一项
     *
     * <p>🔴 返回<b>项</b>而不是键集合：{@code adj_*} 那五项声明的 {@code scale} 与
     * {@code range} 正是聚合器的两个入参（精度与合法区间），
     * 只留键集合的话这两个值还得再解析一遍 schema 才拿得到
     */
    private Map<String, QlzgParamSchemaItem> paramItemsByKey(String categoryCode) {
        Map<String, QlzgParamSchemaItem> items = new LinkedHashMap<>();
        for (QlzgParamSchemaItem item : categoryService
                .getParamSchemaItems(categoryCode, QlzgParamScopeEnum.PARAM)) {
            items.putIfAbsent(item.getKey(), item);
        }
        return items;
    }

    // ========== 因素聚合 ==========

    /**
     * 装配「哪些参数键由因素明细聚合得出」与「每个终选案例的因素系数」
     *
     * <p>🔴 四个条件全部满足才走聚合，少一个就<b>逐字退回</b>今天的行为
     * （{@code source_type} 抄参数库、{@code frozen_value_json} 为 null）：
     * ① 终选了案例；② 品类声明了因素项；③ 那些因素项指向的 {@code adj_*} 键
     * 在 {@code scope=PARAM} 里存在；④ 终选的案例在 {@code qlzg_case_adjustment} 里有明细。
     * ①③④ 各自记一条 WARN —— 它们的失效方向都是「静默用一个标量当逐案系数」。
     */
    private FactorPlan buildFactorPlan(FreezeCommand command, String categoryCode,
                                       Map<String, QlzgParamSchemaItem> paramItems) {
        Map<Long, Integer> caseSortById = orderedCaseSorts(command.caseSortById());
        if (caseSortById.isEmpty()) {
            // 收益法 / 成本法：没有案例就没有逐案系数，这不是配置问题，不 WARN
            return FactorPlan.EMPTY;
        }
        List<QlzgParamSchemaItem> factorItems = categoryService
                .getParamSchemaItems(categoryCode, QlzgParamScopeEnum.SUBJECT_ATTR).stream()
                .filter(QlzgParamSchemaItem::factorItem)
                .toList();
        if (factorItems.isEmpty()) {
            // 品类还没配因素模型（脚本 36 之前的形状），同样是合法状态
            return FactorPlan.EMPTY;
        }
        // 🔴 按 chain_param_key 归组，不是按 factor_group：九个显示分组映射到五步修正链
        //    （区位四组都归 adj_location、LAND 与 BUILDING 都归 adj_physical），
        //    聚合一律按【步】做，见 FactorStep
        Map<String, List<QlzgParamSchemaItem>> grouped = new LinkedHashMap<>();
        for (QlzgParamSchemaItem item : factorItems) {
            grouped.computeIfAbsent(item.getChainParamKey(), key -> new ArrayList<>()).add(item);
        }
        Map<String, FactorStep> steps = new LinkedHashMap<>();
        grouped.forEach((chainKey, group) -> {
            QlzgParamSchemaItem chainItem = paramItems.get(chainKey);
            if (chainItem == null) {
                log.warn("[buildFactorPlan][品类({}) 有 {} 个因素项声明 chain_param_key=「{}」，"
                                + "而 scope=PARAM 里没有这一项 —— 聚合出来的系数没有任何键能装它，已跳过]",
                        categoryCode, group.size(), chainKey);
                return;
            }
            steps.put(chainKey, new FactorStep(chainItem, orderedFactorKeys(group)));
        });
        if (steps.isEmpty()) {
            return FactorPlan.EMPTY;
        }
        // 🔴 一次读全，两处用：聚合要的系数、以及冻结后要盖时间戳的行号。
        //    分两次查的话两次结果可能不同（中间有人改了一格），
        //    于是「冻进去的系数」与「锁死的那批行」不是同一批
        List<QlzgCaseAdjustmentDO> rows =
                caseAdjustmentMapper.selectListBySubjectId(command.subjectId());
        Map<Long, Map<String, BigDecimal>> coefficients =
                loadCoefficients(rows, caseSortById, command.calculationId());
        if (coefficients.isEmpty()) {
            log.warn("[buildFactorPlan][测算({}) 标的({}) 终选了 {} 个案例、品类声明了 {} 步因素修正，"
                            + "而 qlzg_case_adjustment 里一条明细都没有 —— 本次冻结退回参数库的标量值。"
                            + "后果是响的：这几个 adj_* 的 source_type 不会是 FACTOR_DERIVED，"
                            + "于是引擎不要求逐案系数，几个案例会共用参数库里那一个数]",
                    command.calculationId(), command.subjectId(), caseSortById.size(), steps.size());
            return FactorPlan.EMPTY;
        }
        return new FactorPlan(steps, caseSortById, coefficients, rowIdsToFreeze(rows, caseSortById));
    }

    /**
     * 冻结之后要<b>锁死</b>的那些明细行
     *
     * <p>🔴 收两类：① 被终选的案例的全部行（含系数为空的那些 ——
     * 空系数按「无差异 = 100」补进合计，而补出来的那个 100 一样印在纸上的因素表里，
     * 事后填上一个 102 就让档案与纸面不再相等）；② {@code case_id = 0} 的
     * <b>估价对象自身</b>那一列 —— 它不参与聚合（{@link #loadCoefficients} 会跳过它），
     * 但它是因素表最左边那两列，改了它纸就变了。
     *
     * <p>⚠️ <b>不</b>收没被终选的案例：那些行不进本次算式、也不上本次的纸，
     * 锁住它们的后果是「评估师换了一批可比案例，却改不动上一批的明细」。
     * 而它们若在下一次测算里被终选，那时自然会被那一次的冻结锁上
     */
    private static List<Long> rowIdsToFreeze(List<QlzgCaseAdjustmentDO> rows,
                                             Map<Long, Integer> caseSortById) {
        List<Long> ids = new ArrayList<>(rows.size());
        for (QlzgCaseAdjustmentDO row : rows) {
            if (row.getId() == null) {
                continue;
            }
            Long caseId = row.getCaseId();
            if (QlzgCaseAdjustmentDO.SUBJECT_SELF.equals(caseId) || caseSortById.containsKey(caseId)) {
                ids.add(row.getId());
            }
        }
        return ids;
    }

    /**
     * 把调用方给的 {@code caseId → 名次} 归一成<b>按名次升序</b>的 {@code LinkedHashMap}
     *
     * <p>🔴 归一而不是照收：名次为 null 的项被丢掉，于是引擎在
     * {@code requirePerCaseCoefficients} 上<b>响地</b>拦下
     * （{@code CALCULATION_CASE_COEFFICIENT_MISSING}），而不是把 {@code "null"}
     * 当成一个名次写进 {@code frozen_value_json} 的键里 —— 后者读回来解析不成整数，
     * 会被 {@code perCaseCoefficients} 跳过并记 WARN，绕一圈才到同一个地方
     *
     * <p>⚠️ 排序是为了「归档文本能对着纸面读」（案例一 / 二 / 三），
     * <b>不是</b>为了指纹：{@code QlzgCalcNumbers#canonicalJson} 自己按名次重排
     */
    private static Map<Long, Integer> orderedCaseSorts(Map<Long, Integer> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, Integer> ordered = new LinkedHashMap<>(source.size() * 2);
        source.entrySet().stream()
                .filter(entry -> entry.getKey() != null && entry.getValue() != null)
                .sorted(Map.Entry.comparingByValue())
                .forEach(entry -> ordered.put(entry.getKey(), entry.getValue()));
        return ordered;
    }

    /**
     * 一步修正链下<b>声明的</b>因素键，按（显示分组、组内序、键）升序
     *
     * <p>🔴 排序而不是照 schema 的声明顺序：合计是加法、可交换，所以顺序<b>不影响结果</b>，
     * 但它影响「报告的因素表印的行」与「聚合收的项」是不是同一个<b>有序</b>集合。
     * 而 {@code param_schema} 是机构可改的 JSON，声明顺序没有任何约束
     */
    private static List<String> orderedFactorKeys(List<QlzgParamSchemaItem> group) {
        return group.stream()
                .sorted(Comparator
                        .comparing(QlzgParamSchemaItem::getFactorGroup,
                                Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(QlzgParamSchemaItem::getFactorSort,
                                Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(QlzgParamSchemaItem::getKey,
                                Comparator.nullsFirst(Comparator.naturalOrder())))
                .map(QlzgParamSchemaItem::getKey)
                .toList();
    }

    /**
     * 一次冻结要用的因素系数：{@code caseId → (factorKey → 系数)}
     *
     * <p>🔴 入参是<b>已经查回来的</b>那批行，不在这里查库：调用方还要用同一批行
     * 算出「冻结后要锁死哪些行」（{@link #rowIdsToFreeze}），
     * 查两次的话两次结果可能不同（中间有人改了一格）
     *
     * <p>三种行被丢掉：
     * ① {@code case_id = 0} 的【估价对象自身】那一列 —— 它只有取值没有系数，
     * 收进来等于凭空多出一个案例；② 没被终选的案例；③ 系数为空的项
     * （由 {@link #aggregate} 按「无差异 = 100」补位）
     */
    private Map<Long, Map<String, BigDecimal>> loadCoefficients(List<QlzgCaseAdjustmentDO> rows,
                                                                Map<Long, Integer> caseSortById,
                                                                Long calculationId) {
        if (rows.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, Map<String, BigDecimal>> result = new LinkedHashMap<>();
        for (QlzgCaseAdjustmentDO row : rows) {
            Long caseId = row.getCaseId();
            if (QlzgCaseAdjustmentDO.SUBJECT_SELF.equals(caseId) || !caseSortById.containsKey(caseId)) {
                continue;
            }
            if (row.getCoefficient() == null) {
                continue;
            }
            result.computeIfAbsent(caseId, key -> new LinkedHashMap<>())
                    .put(row.getFactorKey(), row.getCoefficient());
        }
        for (Map.Entry<Long, Integer> slot : caseSortById.entrySet()) {
            if (!result.containsKey(slot.getKey())) {
                log.warn("[loadCoefficients][测算({}) 案例({})（名次 {}）在 qlzg_case_adjustment 里"
                                + "一条明细都没有，它的修正系数会按「全无差异」聚合成 1.0000 —— "
                                + "这与「录了全部项、每项都判无差异」在库里长得一模一样，只能靠这条 WARN 区分]",
                        calculationId, slot.getKey(), slot.getValue());
            }
        }
        return result;
    }

    /**
     * 聚合一步修正链：逐案算类别合计，再算修正系数
     *
     * @return 该键<b>不是</b>因素驱动的修正步时返回 {@code null}，走参数库那一支
     */
    private DerivedCoefficients aggregate(String paramKey, FactorPlan plan) {
        FactorStep step = plan.stepsByParamKey().get(paramKey);
        if (step == null) {
            return null;
        }
        Integer declaredScale = step.chainItem().getScale();
        if (declaredScale == null) {
            // 🔴 抛而不是兜一个默认精度：兜出来的系数是个看起来正常的数，
            //    而「这一步该保留几位小数」没有任何人决定过 ——
            //    于是手填路径与聚合路径给出不同的数，两处都「对」
            throw exception(CASE_ADJUSTMENT_AGGREGATE_INVALID, stepLabel(step), "-",
                    "品类没有为这一步声明 scale，聚合出来的系数该保留几位小数没有任何人决定过");
        }
        QlzgParamSchemaItem.Range range = step.chainItem().getRange();
        BigDecimal min = range == null ? null : range.getMin();
        BigDecimal max = range == null ? null : range.getMax();

        Map<String, Object> bySort = new LinkedHashMap<>(plan.caseSortById().size() * 2);
        List<BigDecimal> perCase = new ArrayList<>(plan.caseSortById().size());
        for (Map.Entry<Long, Integer> slot : plan.caseSortById().entrySet()) {
            Map<String, BigDecimal> caseCoefficients = plan.coefficientsByCaseId().get(slot.getKey());
            // 🔴 项集取自【声明】：缺项补 100（无差异），孤儿行因此进不来。
            //    补位与不补位在算术上等价（C_k = 100 + Σ(c_f − 100)，而 100 的偏离量是 0），
            //    补位的价值在【项集】上 —— 报告的因素表要印这一行
            List<BigDecimal> coefficients = new ArrayList<>(step.factorKeys().size());
            for (String factorKey : step.factorKeys()) {
                BigDecimal coefficient =
                        caseCoefficients == null ? null : caseCoefficients.get(factorKey);
                coefficients.add(coefficient == null ? QlzgFactorAggregator.NO_DIFFERENCE : coefficient);
            }
            BigDecimal total = QlzgFactorAggregator.categoryTotal(coefficients, stepLabel(step));
            BigDecimal coefficient = QlzgFactorAggregator.coefficient(
                    total, stepLabel(step), declaredScale, min, max);
            // 🔴 值存【字符串】：Jackson 从 json 列反序列化 0.9709 出来的是 Double，
            //    而计算路径禁 double（QlzgCalcPathDisciplineGuardTest）——
            //    存字符串之后引擎那侧只能走 new BigDecimal(text)
            bySort.put(String.valueOf(slot.getValue()), QlzgCalcNumbers.plain(coefficient));
            perCase.add(coefficient);
        }
        return new DerivedCoefficients(bySort, perCase, declaredScale, step.factorKeys().size());
    }

    /** 报错与依据文案里的类别名：品类声明的 label，没声明就退回键 */
    private static String stepLabel(FactorStep step) {
        return StringUtils.hasText(step.chainItem().getLabel())
                ? step.chainItem().getLabel() : step.chainItem().getKey();
    }

    /**
     * 在依据文本后面追加「这个数是聚合出来的」那一句
     *
     * <p>🔴 追加而不是替换（与 {@link #appendModifyReason} 同一条理由）：
     * {@code basis} 是 R25「取价依据」与 R36 读的地方，而聚合<b>不取代</b>依据 ——
     * 53 项系数各自的 {@code judgement_note} 才是依据，这一句只说明这个数怎么来的。
     *
     * <p>⚠️ 逐案的具体数值<b>不</b>写进 basis：它们已经在 {@code frozen_value_json}
     * 与 {@code snapshot_text} 里了。写三遍的话改一处就会与另两处不一致，
     * 而三处都在同一份档案里
     */
    private static String appendDerivedNote(String basis, DerivedCoefficients derived) {
        String head = StringUtils.hasText(basis) ? basis : "（参数库未填依据）";
        return head + "；【本值由 " + derived.factorCount() + " 项因素系数逐案聚合得出，"
                + "算式：类别合计 = Σ系数 − (项数 − 1) × 100，修正系数 = 100 ÷ 合计；"
                + "此处存的是各案例系数的算术平均（代表值），逐案值见 frozen_value_json】";
    }

    /**
     * 一次冻结的因素聚合计划
     *
     * @param stepsByParamKey      {@code adj_*} 键 → 那一步的聚合口径
     * @param caseSortById         终选案例 {@code caseId → 名次}，按名次升序
     * @param coefficientsByCaseId {@code caseId → (factorKey → 系数)}，只含终选的案例
     * @param rowIdsToFreeze       冻结成功后要盖时间戳的明细行号，见 {@link #rowIdsToFreeze}
     */
    private record FactorPlan(Map<String, FactorStep> stepsByParamKey,
                              Map<Long, Integer> caseSortById,
                              Map<Long, Map<String, BigDecimal>> coefficientsByCaseId,
                              List<Long> rowIdsToFreeze) {

        /** 没有因素模型（收益法 / 成本法 / 品类还没配 / 一条明细都没录）时的空计划 */
        static final FactorPlan EMPTY = new FactorPlan(
                Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(),
                Collections.emptyList());

        boolean isEmpty() {
            return stepsByParamKey.isEmpty();
        }
    }

    /**
     * 一步修正链的聚合口径
     *
     * @param chainItem  品类 {@code param_schema} 里那个 {@code adj_*} 项，
     *                   提供 {@code scale} 与 {@code range}
     *                   （🔴 阈值从品类读，不硬编码：机构改区间不该要发版）
     * @param factorKeys 这一步<b>声明的</b>因素键，已排序。
     *                   🔴 是<b>跨显示分组合并后</b>的项集：六个分组映射到五步修正链，
     *                   {@code LAND} 与 {@code BUILDING} 都归 {@code adj_physical}。
     *                   按分组各算一个合计的话，实物修正会被<b>施加两次</b>
     *                   （两个 ChainStep 各带一个系数），而连乘积仍在 R34 的
     *                   {@code [0.6, 1.6]} 之内 —— 不报错，只是评估值偏低约 4%
     */
    private record FactorStep(QlzgParamSchemaItem chainItem, List<String> factorKeys) {
    }

    /**
     * 一步修正链的聚合结果
     *
     * @param bySort      {@code 名次 → 该案例的修正系数}，值是<b>字符串</b>，见 {@link #aggregate}
     * @param perCase     同一批系数按名次升序的清单，用来求代表值
     * @param scale       品类声明的精度
     * @param factorCount 声明的因素项数，写进报错与依据文本
     */
    private record DerivedCoefficients(Map<String, Object> bySort, List<BigDecimal> perCase,
                                       int scale, int factorCount) {
    }

    // ========== 文本 ==========

    private static String subjectLabel(QlzgSubjectDO subject) {
        return StringUtils.hasText(subject.getSubjectName())
                ? subject.getSubjectName() : String.valueOf(subject.getId());
    }

    /**
     * {@code qlzg_provenance.locator}：参数库行的自我描述 + 客户端回传的回退路径
     *
     * <p>🔴 前半段<b>一律由服务端从冻进去的那一行拼</b>，不信任客户端：
     * 它是「用了哪一行参数」的可读版本，与 {@code source_id} 是同一个事实的两种表述，
     * 两者不一致的话三年后没人知道该信哪个。
     * 后半段（回退路径）只能由客户端带上来，理由写在 {@code QlzgParamConfirmItem#fallbackPath}。
     */
    private static String buildLocator(QlzgParamDO param, String fallbackPath) {
        StringBuilder sb = new StringBuilder(128);
        sb.append("参数库 #").append(param.getId())
                .append("：品类=").append(orNone(param.getCategoryCode()))
                .append(" 辖区=").append(orNone(param.getRegionCode()))
                .append(" 行业=").append(orNone(param.getIndustryCode()));
        if (StringUtils.hasText(param.getVersionNo())) {
            sb.append(" 版本=").append(param.getVersionNo());
        }
        if (StringUtils.hasText(fallbackPath)) {
            sb.append("；").append(fallbackPath);
        }
        return sb.toString();
    }

    /**
     * {@code qlzg_provenance.snapshot_text}：让这一行<b>不 join 任何表</b>就能自证
     *
     * <p>🔴 法第 29 条要求 15 / 30 年可读，而「指针会失效，快照不会」
     * （脚本 04 的表注释）。{@code source_id} 指着的那行参数将来会被停用、被改、
     * 甚至被逻辑删除，所以值、依据、发布机关、生效期都要落成文本。
     */
    private static String buildSnapshotText(QlzgParamDO param, BigDecimal valueNum, String valueStr,
                                            Map<String, Object> valueJson, String basis) {
        StringBuilder sb = new StringBuilder(256);
        sb.append(param.getParamName()).append("（").append(param.getParamKey()).append("）=")
                .append(describeValue(valueNum, valueStr, valueJson));
        if (StringUtils.hasText(param.getUnit())) {
            sb.append(' ').append(param.getUnit());
        }
        sb.append('\n').append("来源类型：").append(orNone(param.getSourceType()));
        if (StringUtils.hasText(param.getPublishedBy())) {
            sb.append('\n').append("发布机关：").append(param.getPublishedBy());
        }
        sb.append('\n').append("生效期：")
                .append(param.getEffectiveFrom() == null ? "不限起始" : param.getEffectiveFrom())
                .append(" 至 ").append(param.getEffectiveUntil());
        sb.append('\n').append("取值依据：").append(StringUtils.hasText(basis) ? basis : "（未填）");
        return sb.toString();
    }

    /**
     * 一个冻结值的可读形式
     *
     * <p>🔴 数值与复合值<b>同时</b>存在时两个都写：那是 FACTOR_DERIVED 那一行的形状
     * （num 是代表值、json 是逐案系数），而只印代表值的话归档文本会说
     * 「区位因素修正系数 = 0.9938」—— 一个在整条算式里<b>从来没被用过</b>的数。
     * 三年后翻档案的人拿它去对纸面上的 100/103、100/101、100/98，一个都对不上，
     * 而 {@code snapshot_text} 存在的全部理由就是「不 join 任何表也能自证」
     *
     * <p>⚠️ 逐案那段走 {@link QlzgCalcNumbers#canonicalJson}，不用 {@code Map#toString}：
     * 后者按 Map 的遍历顺序印，而 {@code frozen_value_json} 读回来的键序是 MySQL 重排过的
     */
    private static String describeValue(BigDecimal valueNum, String valueStr, Map<String, Object> valueJson) {
        String base;
        if (valueNum != null) {
            base = valueNum.toPlainString();
        } else if (valueStr != null) {
            base = valueStr;
        } else {
            base = valueJson == null || valueJson.isEmpty() ? "（空）" : valueJson.toString();
        }
        if (valueNum == null || valueJson == null || valueJson.isEmpty()) {
            return base;
        }
        String perCase = QlzgCalcNumbers.canonicalJson(perCaseOf(valueJson));
        return perCase == null ? base : base + "；逐案（名次 → 系数）=" + perCase;
    }

    /**
     * 复合值里的逐案系数：{@code "1" → "0.9709"} 解析成 {@code 1 → 0.9709}
     *
     * <p>🔴 认不出来的项<b>跳过</b>不抛：这个 Map 在「未改动」那一支来自库里、
     * 在「改动」那一支来自用户提交的请求体，形状不受本类控制，
     * 而这里只是在拼一段给人读的文本 —— 为一段文本把整次冻结回滚是本末倒置
     */
    private static Map<Integer, BigDecimal> perCaseOf(Map<String, Object> valueJson) {
        Map<Integer, BigDecimal> parsed = new LinkedHashMap<>(valueJson.size() * 2);
        valueJson.forEach((key, value) -> {
            Integer sort = parseSortKey(key);
            if (sort == null || value == null) {
                return;
            }
            try {
                parsed.put(sort, new BigDecimal(String.valueOf(value)));
            } catch (NumberFormatException ignored) {
                // 不是数值的项不进逐案那段文本，其余项照印
            }
        });
        return parsed;
    }

    /** 案例名次的解析；不是整数一律返回 {@code null}（🔴 不兜成 0，兜了就会与真实名次 0 混淆） */
    private static Integer parseSortKey(String text) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        try {
            return Integer.valueOf(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 把改动理由追加进依据文本
     *
     * <p>🔴 追加而不是替换：{@code basis} 是 R25「取价依据」与 R36 读的地方，
     * 替换掉的话「这一条原本的依据是什么」就没了，
     * 而一次偏离要能被解释，靠的正是「原依据 + 为什么偏离它」两句都在。
     *
     * <p>🔴 追加之后可能超出 1000 的列宽，所以<b>截断</b>并记 WARN。
     * 截断丢的是尾部的理由文本 —— 不理想，但比一条
     * {@code Data too long for column 'basis'} 让整个测算事务回滚好：
     * 后者会让评估师在确认页上点三次都失败，而原因是一句写得太长的依据。
     */
    private static String appendModifyReason(String libraryBasis, String modifyReason) {
        String head = StringUtils.hasText(libraryBasis) ? libraryBasis : "（参数库未填依据）";
        return truncate(head + "；【本次确认时的改动】" + modifyReason, BASIS_MAX);
    }

    /**
     * 截到列宽，超了记一条 WARN
     *
     * <p>🔴 静默截断会让「档案里的依据被砍掉了后半句」这件事没有任何痕迹，
     * 而它是<b>不可恢复</b>的（原文只存在于那一次请求里）。
     */
    private static String truncate(String text, int max) {
        if (text == null || text.length() <= max) {
            return text;
        }
        log.warn("[truncate][文本 {} 字，超出列宽 {}，已截断：{}]", text.length(), max, text.substring(0, 32));
        return text.substring(0, max);
    }

    private static String orNone(String text) {
        return StringUtils.hasText(text) ? text : "（不限）";
    }

    private static int currentChangeCount(QlzgParamSnapshotDO snapshot) {
        return snapshot.getChangeCount() == null ? 0 : snapshot.getChangeCount();
    }

}
