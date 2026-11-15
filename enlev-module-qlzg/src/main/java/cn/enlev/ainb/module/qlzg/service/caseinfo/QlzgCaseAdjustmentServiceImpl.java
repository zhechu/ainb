package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseAdjustmentRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseAdjustmentSaveBatchReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseAdjustmentDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.calculation.QlzgCalculationMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseAdjustmentMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgFactorAggregator;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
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
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_ADJUSTMENT_COEFFICIENT_OUT_OF_RANGE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_ADJUSTMENT_FACTOR_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_ADJUSTMENT_FROZEN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_ADJUSTMENT_GRID_FROZEN;

/**
 * 因素级修正明细 Service 实现
 *
 * <h3>🔴 五道校验，每一道都对着一个「全程 200 无异常」的失效形状</h3>
 * <ol>
 *   <li><b>因素键必须是品类声明过的因素项</b>（{@code CASE_ADJUSTMENT_FACTOR_UNKNOWN}）——
 *       否则写进去的是一行<b>孤儿</b>：它在库里完全合法、schema 里的项也完全合法，
 *       只是两边不再指同一件事。聚合按声明项集收，所以孤儿行不进算式；
 *       而<b>渲染</b>若按查到的行印，纸上就多出一行谁也解释不了的系数。
 *       实测后果见 {@code QlzgFactorAggregatorTest#orphanRowWouldSilentlyShiftTheTotal}
 *       （类别合计 102 → 132、修正系数 0.9804 → 0.7576，<b>评估值低约 23%</b>）。</li>
 *   <li><b>系数区间</b>（{@code CASE_ADJUSTMENT_COEFFICIENT_OUT_OF_RANGE}）——
 *       挡的是量纲错误：把「102」写成「10200」，或把小数制的「1.02」当 100 制填进来。
 *       🔴 这道校验<b>不能</b>省：聚合出系数之后，{@code param_schema.range [0.5, 2.0]}
 *       那道原有的区间校验拦的是<b>连乘积</b>，而单个因素的 10200 会让连乘积直接跑出
 *       R34 的 [0.6, 1.6]，报的却是「方法级修正过大」，排查方向跑到方法选择上去。</li>
 *   <li><b>系数小数位</b> —— 列是 {@code decimal(12,4)}，第 5 位起 MySQL 会<b>静默四舍五入</b>
 *       （不是报错，strict mode 也不管小数位）。于是评估师填的与库里存的、
 *       与纸上印的不是同一个数，而三个地方看起来都对。</li>
 *   <li><b>同一批里不许出现两格相同的位置</b> —— 唯一键是
 *       {@code (tenant_id, subject_id, case_id, factor_key)}，重复的话「哪一格生效」
 *       取决于遍历顺序，而 {@code List} 的顺序是<b>客户端给的</b>。</li>
 *   <li><b>冻结闸</b>（{@code CASE_ADJUSTMENT_FROZEN} / {@code CASE_ADJUSTMENT_GRID_FROZEN}）
 *       —— 见下面那一段，改一格与<b>新增一格</b>是同一件事。</li>
 * </ol>
 *
 * <h3>🔴 冻结闸是<b>标的级</b>的，不是测算级、也不是行级</h3>
 * 判据：{@code qlzg_report} 里这个标的名下<b>没有任何</b>非 DRAFT 报告（含 {@code VOIDED}）。
 * 有 → 每一行冻过的明细<b>永久</b>锁死；没有 → 允许解冻重填
 * （评估师跑完测算才发现填错、此时还没出报告，是真实且常见的顺序）。
 * 为什么不是更细的测算级判据，理由逐条写在
 * {@link QlzgCaseAdjustmentDO#getFrozenAt()} 的注释里，一句话版本：
 * 报告与测算的关联是<b>反向</b>的（{@code qlzg_calculation.report_id}），
 * 而回填是<b>义务</b>不是约束 —— 漏回填的测算在测算级判据下会被判成「没出过报告」，
 * 一行本该永久锁死的明细被放开。多锁的方向是安全的，少锁的方向不是。
 *
 * <p>🔴 <b>「标的级」意味着闸看的是整张网格的冻结态，不只是要改的那一行</b>，
 * 所以<b>新增一格</b>也要过闸（{@link FrozenGrid}）。三条理由，一条比一条硬：
 * <ol>
 *   <li><b>缺一行与「系数为空的一行」在算式上完全等价</b> ——
 *       {@code C_k = 100 + Σ(c_f − 100)}，补位的 {@code NO_DIFFERENCE}=100 偏离量是 0，
 *       与「这一项压根不在列表里」逐字相同（{@code QlzgFactorAggregatorTest}
 *       的 {@code paddingAndOmittingAreArithmeticallyEquivalent} 钉着这件事）。
 *       而 {@code QlzgParamSnapshotServiceImpl#rowIdsToFreeze} <b>已经</b>把
 *       「选中案例里系数为空的那些行」一起锁了，理由正是「事后再填会破坏档案与纸面相等」。
 *       插入路径不过闸，等于同一件事有了两个答案，而<b>哪个答案生效取决于客户端提交了哪几格</b> ——
 *       那是客户端行为，不是业务事实。</li>
 *   <li><b>纸上的因素表是从【实时行】渲的</b>（{@code QlzgReportTableAssembler} 读
 *       {@code selectListBySubjectId}），不是从冻结快照渲的。所以成文之后再插一行，
 *       重新 compose 出来的纸与归档里那份不再相等 —— 那正是冻结闸存在的理由本身。</li>
 *   <li><b>插入会移动实时合计，而冻结的系数与 STALE 标记原地不动</b>：
 *       {@code loadCoefficients} 冻结时把缺的声明项补成 100，事后补上一行（系数 ≠ 100）
 *       会让实时聚合值动，快照里的数一个不变。下游只能兜住一部分 ——
 *       {@code REPORT_COMPOSE_STALE} 是 <b>finalize</b> 时的闸、不是 compose 时的，
 *       而 {@code calc.staleCount == 0}（R11，BLOCK）读的是 {@code markStale} 写的那一列。</li>
 * </ol>
 * 🔴 闸<b>不按系数值细分</b>（不因为「补的是 100」就放行）：把空格补成 100 也是改动，
 * 更新那一支就是这么判的（{@link #unchanged} 里 {@code null} 与 {@code 100} 不等）。
 * 两边口径不一致的话，同一件事走哪一支取决于那一行<b>碰巧</b>在不在库里。
 *
 * <h3>🔴 内容<b>没变</b>的格子一律跳过，不写也不报错</h3>
 * 这一条不是性能优化，它是冻结闸能用的<b>前提</b>：接口是整网格提交的（212 格），
 * 若「提交了就算改了」，那么标的一旦有成文报告，<b>任何</b>一次保存都会撞上冻结闸 ——
 * 包括评估师只改了新增案例那 53 格、而旧案例那 159 格逐字未动的情形。
 * 于是网格变成只读的，而界面看不出原因。跳过未变的格子之后，
 * 冻结闸只拦<b>真的想改已归档那一格</b>的人，那才是它要拦的。
 *
 * <p>⚠️ 由此推出比较时必须用 {@code compareTo} 而不是 {@code equals}：
 * 列是 {@code decimal(12,4)}，读回来是 {@code 102.0000}，客户端回传的往往是 {@code 102} ——
 * {@code equals} 判它们不等（{@code BigDecimal#equals} 连 scale 一起比），
 * 于是每一次保存都「全批都变了」，上面那条前提当场失效，而它失效的形状正是刚才那个死锁。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.CASE)
public class QlzgCaseAdjustmentServiceImpl implements QlzgCaseAdjustmentService {

    /**
     * 系数区间的兜底下界（100 制）。品类没在 {@code param_schema} 上给因素项声明
     * {@code range} 时用它
     *
     * <p>🔴 它的用途<b>只有一个</b>：挡住量纲错误。所以刻意收得不宽也不窄 ——
     * 一个「因素」把价格推动到 −50% / +100% 以外，那已经不是因素修正而是另一类资产了
     * （那种情形该换方法，不该填一个 500）。
     * 而 {@code 10200}（多敲两个 0）与 {@code 1.02}（把小数制当 100 制）都在区间外 ✓。
     *
     * <p>⚠️ 与 {@code adj_*} 那五个<b>链步</b>项声明的 {@code range [0.5, 2.0]}
     * 是<b>两个尺度、两个层级</b>，别混：那一处管的是聚合出来的<b>修正系数</b>
     * （小数制，{@code 100 ÷ C_k}），由 {@code QlzgFactorAggregator} 校验；
     * 这一处管的是<b>单个因素的 100 制系数</b>。
     * 🔴 所以品类若给因素项声明 {@code range}，声明的必须是 100 制的数（如 {@code [90, 110]}）——
     * 照着隔壁 {@code adj_*} 项抄一个 {@code [0.5, 2.0]} 进来，
     * 每一个合法的 102 都会被这道闸拦下，而报错说的是「系数超出区间」。
     */
    private static final BigDecimal COEFFICIENT_MIN_FALLBACK = new BigDecimal("50");

    /** 系数区间的兜底上界，口径同 {@link #COEFFICIENT_MIN_FALLBACK} */
    private static final BigDecimal COEFFICIENT_MAX_FALLBACK = new BigDecimal("200");

    /** {@code qlzg_case_adjustment.coefficient} 的小数位（脚本 37 的 {@code decimal(12,4)}） */
    private static final int COEFFICIENT_MAX_SCALE = 4;

    /**
     * 一次批量最多提交多少格
     *
     * <p>🔴 上界不是防攻击，是<b>拦客户端写错了循环</b>：住宅品类一个标的是 212 格，
     * 就算品类扩到 200 项、案例终选到 8 个，也才 1800 格。
     * 超过这个数只有一种解释 —— 前端把<b>全部标的</b>的网格一次性提交上来了，
     * 而那会在一个事务里对别的标的的行加锁。让它当场报清楚，比让它慢慢写完要好。
     */
    private static final int MAX_ITEMS_PER_BATCH = 2000;

    /**
     * 格子索引键的分隔符。用 {@code \u0001} 而不是 {@code '_'} 或 {@code ':'}：
     * {@code factor_key} 本身就含下划线（{@code location_orientation}），
     * 而 {@code case_id} 是数字 —— 用一个不会出现在两者里的字符，
     * 拼出来的键才是<b>单射</b>的（{@code (1, "a_b")} 与 {@code (11, "a")} 不会撞）
     */
    private static final char CELL_SEPARATOR = '\u0001';

    @Resource
    private QlzgCaseAdjustmentMapper adjustmentMapper;

    /**
     * 🔴 只用来做<b>存在性</b>校验，不用来取展示字段
     *
     * <p>照 {@code QlzgCaseSourceServiceImpl} 的先例直接注入 Mapper 而不是
     * {@code QlzgCaseService}：后者要注入前者（挂案例时校验数据源），成环。
     */
    @Resource
    private QlzgCaseMapper caseMapper;

    /**
     * 冻结闸的判据来源：这个标的名下有没有非 DRAFT 报告
     *
     * <p>🔴 判据与 {@code QlzgFileRetentionChecker}（档案保留期锁）<b>同源</b>，
     * 两边都是 {@code status != DRAFT} 且都<b>含</b> {@code VOIDED}：
     * 作废的报告也是发出去过的纸，纸上的因素表必须永远等于当时聚合用的那批行。
     * 改一边不改另一边的话，会出现「文件删不掉、但因素明细改得动」这种
     * 半锁状态，而那比两边都不锁更难解释。
     */
    @Resource
    private QlzgReportMapper reportMapper;

    /**
     * 解冻之后把那次测算标成 STALE
     *
     * <p>🔴 注入的是 <b>Mapper</b> 不是 {@code QlzgCalculationService}：后者挂着
     * {@code @QlzgModuleGate(CALC)}，而 {@code CALC requires CASE} 只保证
     * 「有测算必有案例库」，<b>反过来的组合（有案例库、没测算）是合法的</b> ——
     * 注入 Service 会让本 Bean 在那种形态下构造失败，整个 CASE 模块跟着起不来。
     * Mapper 是无条件注册的，注入它不构成装配约束。
     *
     * <p>⚠️ 于是 {@code qlzg_calculation} 这张表在 CALC 关掉的形态下<b>不存在</b>，
     * 而本 Bean 还拿着它的 Mapper。这不构成半张表故障：{@code markStale} 的两条路径
     * （解冻改写一格、往<b>已冻过</b>的网格上新增一格）都以「这张网格里有行冻过」为前提，
     * 而冻它的 {@code QlzgParamSnapshotServiceImpl#stampFrozenAdjustments} 只由
     * {@code QlzgCalculationServiceImpl#runCalculation}（CALC 门控内）触发。
     * 🔴 所以这个前提<b>不能</b>松成「有行就要标脏」：松了之后 CALC 关掉的形态下
     * 一次普通的填格就会去 update 一张不存在的表，而报错是 SQL 异常、不是「模块未启用」。
     * 📌 同一个形状在 {@code QlzgParamSnapshotServiceImpl}（CORE，永在）里已经有了 ——
     * 它也注入 {@code QlzgCalculationMapper}。
     */
    @Resource
    private QlzgCalculationMapper calculationMapper;

    @Resource
    private QlzgSubjectService subjectService;

    @Resource
    private QlzgProjectService projectService;

    @Resource
    private QlzgCategoryService categoryService;

    @Override
    public List<QlzgCaseAdjustmentRespVO> getAdjustmentRespListBySubjectId(Long subjectId) {
        List<QlzgCaseAdjustmentDO> rows = adjustmentMapper.selectListBySubjectId(subjectId);
        if (rows.isEmpty()) {
            // 🔴 空网格直接返回：editable 恒为 true（没有行就没有冻过的行），
            //    省掉一次 qlzg_report 查询
            return Collections.emptyList();
        }
        boolean unlockable = reportMapper.selectComposedIdsBySubjectId(subjectId).isEmpty();
        List<QlzgCaseAdjustmentRespVO> result = new ArrayList<>(rows.size());
        for (QlzgCaseAdjustmentDO row : rows) {
            QlzgCaseAdjustmentRespVO respVO = BeanUtils.toBean(row, QlzgCaseAdjustmentRespVO.class);
            respVO.setSubjectSelf(QlzgCaseAdjustmentDO.SUBJECT_SELF.equals(row.getCaseId()));
            respVO.setEditable(row.getFrozenAt() == null || unlockable);
            result.add(respVO);
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int saveBatch(QlzgCaseAdjustmentSaveBatchReqVO reqVO) {
        List<QlzgCaseAdjustmentSaveBatchReqVO.Item> items = reqVO.getItems();
        if (items.size() > MAX_ITEMS_PER_BATCH) {
            throw invalidParamException("一次提交了 {} 格，超过上界 {} 格。"
                            + "本网格是【一个标的】的因素明细（住宅品类 212 格），"
                            + "这个量级只有一种解释：把多个标的的网格一起提交上来了 —— "
                            + "那会在一个事务里锁住别的标的的行，请按标的分开提交",
                    items.size(), MAX_ITEMS_PER_BATCH);
        }

        Long tenantId = TenantContextHolder.getRequiredTenantId();
        QlzgSubjectDO subject = subjectService.validateSubjectExists(reqVO.getSubjectId());
        String categoryCode = categoryCodeOf(subject);
        Map<String, QlzgParamSchemaItem> factorItems = factorItemsByKey(categoryCode);
        if (factorItems.isEmpty()) {
            throw invalidParamException("品类 {} 的 param_schema 里没有任何声明了 factor_group 的项 —— "
                            + "也就是说这个品类还没有因素修正模型，没有可填的网格。"
                            + "请先在品类上补齐因素项（住宅品类是 53 项）",
                    categoryCode);
        }

        // 🔴 一次读全，两处用：解析「有则更新、无则插入」要的现有行，
        //    以及冻结闸要的 frozen_at。分两次查的话两次结果可能不同（中间有人改了一格）
        List<QlzgCaseAdjustmentDO> existing = adjustmentMapper.selectListBySubjectId(subject.getId());
        Map<String, QlzgCaseAdjustmentDO> byCell = indexByCell(existing);
        validateNewCasesExist(tenantId, items, byCell);

        WritePlan plan = plan(items, subject, categoryCode, factorItems, byCell);
        return write(plan);
    }

    // ========== 第一趟：把整批校验完，攒出一份写入计划 ==========

    /**
     * 遍历整批，逐格校验并分拣成「插入 / 更新 / 解冻 / 标脏」四个清单
     *
     * <p>🔴 <b>一个错误就抛</b>，不收集全部：本网格的错误几乎都是同一个原因
     * （品类没配因素模型、整批都冻了、整个系数列量纲填错），
     * 报 212 条同样的话没有信息量。与 D-6 那个报告字段批量接口<b>刻意不同</b>
     * （那边 90 个格子各有各的错，收集全部更省时间）。
     *
     * <p>🔴 「插入 / 更新」这两支<b>都过冻结闸</b>，只是报的码不同
     * （新增报 {@code CASE_ADJUSTMENT_GRID_FROZEN}，改一格报 {@code CASE_ADJUSTMENT_FROZEN}）。
     * 分成两个码是因为文案要说的事不一样：改一格的报错点名<b>那一行</b>的冻结时间，
     * 而新增一格的报错点名<b>整张网格</b>的冻结时间 —— 新格子自己从来不在任何一次冻结里，
     * 拿行级文案去说它会读成「这一格冻过了」，而它压根不存在。
     * 三条「为什么新增也要过闸」的理由见类注释。
     *
     * @param byCell 库里现有的行，键见 {@link #cellKey}
     */
    private WritePlan plan(List<QlzgCaseAdjustmentSaveBatchReqVO.Item> items, QlzgSubjectDO subject,
                           String categoryCode, Map<String, QlzgParamSchemaItem> factorItems,
                           Map<String, QlzgCaseAdjustmentDO> byCell) {
        WritePlan plan = new WritePlan(new ArrayList<>(), new ArrayList<>(),
                new ArrayList<>(), new LinkedHashSet<>());
        Set<String> seen = new HashSet<>();
        // 🔴 从【已经在内存里】的现有行算整张网格的冻结态，零次额外查询。
        //    新增一格也要过闸，理由见类注释「标的级」那一段的三条
        FrozenGrid frozenGrid = frozenGridOf(byCell.values());
        // 🔴 惰性求值：整批没冻过时一次 qlzg_report 都不查
        Boolean unlockable = null;
        for (QlzgCaseAdjustmentSaveBatchReqVO.Item item : items) {
            QlzgParamSchemaItem factor = factorItems.get(item.getFactorKey());
            if (factor == null) {
                throw exception(CASE_ADJUSTMENT_FACTOR_UNKNOWN, item.getFactorKey(), categoryCode);
            }
            String cell = cellKey(item.getCaseId(), item.getFactorKey());
            if (!seen.add(cell)) {
                throw invalidParamException("同一批里出现了两格相同的位置（案例编号 {} × 因素「{}」）。"
                                + "这三列加上标的就是唯一键，重复的话「哪一格生效」取决于客户端给的顺序 —— "
                                + "请检查前端是不是把同一个案例的列渲染了两遍",
                        item.getCaseId(), factorLabel(factor));
            }
            validateCoefficient(factor, item);

            QlzgCaseAdjustmentDO write = toWriteRow(subject.getId(), item);
            QlzgCaseAdjustmentDO existingRow = byCell.get(cell);
            if (existingRow == null) {
                if (frozenGrid.locked()) {
                    if (unlockable == null) {
                        unlockable = reportMapper.selectComposedIdsBySubjectId(subject.getId()).isEmpty();
                    }
                    if (!unlockable) {
                        throw exception(CASE_ADJUSTMENT_GRID_FROZEN, item.getCaseId(),
                                factorLabel(factor), frozenGrid.firstFrozenAt());
                    }
                    // 🔴 标脏【全部】冻过的测算，不是某一个：新格子属于哪次测算的口径，
                    //    本类无从判断（快照记的是聚合结果，不记「这次收了哪些行」）。
                    //    多标是安全的方向 —— markStale 只翻 SUCCESS → STALE，
                    //    FAILED 与已经是 STALE 的行它一个都不动
                    plan.staleCalculationIds().addAll(frozenGrid.calculationIds());
                }
                plan.inserts().add(write);
                continue;
            }
            if (unchanged(existingRow, write)) {
                // 🔴 见类注释「内容没变的格子一律跳过」那一段：这一句是冻结闸能用的前提
                continue;
            }
            if (existingRow.getFrozenAt() != null) {
                if (unlockable == null) {
                    unlockable = reportMapper.selectComposedIdsBySubjectId(subject.getId()).isEmpty();
                }
                if (!unlockable) {
                    throw exception(CASE_ADJUSTMENT_FROZEN, existingRow.getFrozenAt());
                }
                // 🔴 先解冻再改，顺序不能反：updateContent 的 SET 清单里刻意没有
                //    frozen_at / calculation_id 两列（那是 markFrozen / clearFrozen 的专属），
                //    所以解冻只能由 clearFrozen 做
                plan.unlockIds().add(existingRow.getId());
                if (existingRow.getCalculationId() != null) {
                    plan.staleCalculationIds().add(existingRow.getCalculationId());
                }
            }
            write.setId(existingRow.getId());
            plan.updates().add(write);
        }
        return plan;
    }

    /**
     * 校验系数：小数位、区间，以及「估价对象自身那一列只能是 100 或空」
     *
     * <p>🔴 {@code coefficient == null} 一律<b>合法</b>（含义是清空，聚合按无差异补 100），
     * 所以三处判据都以 {@code != null} 开头。别把 null 当成 0 或 100 去走区间校验 ——
     * {@code 0} 会被区间拦下，报「系数超出区间」，而用户明明是<b>没填</b>。
     */
    private void validateCoefficient(QlzgParamSchemaItem factor,
                                     QlzgCaseAdjustmentSaveBatchReqVO.Item item) {
        BigDecimal coefficient = item.getCoefficient();
        if (coefficient == null) {
            return;
        }
        if (QlzgCaseAdjustmentDO.SUBJECT_SELF.equals(item.getCaseId())) {
            // 🔴 抛错而不是悄悄改成 100：这一列不进算式（loadCoefficients 跳过 case_id = 0），
            //    却【会】印在纸上「对象系数」那一栏。悄悄归正的话，库里存的是评估师没填过的数，
            //    而那份报告要归档 30 年 —— 归档里有别人替他写的数，比当场报错坏得多
            if (coefficient.compareTo(QlzgFactorAggregator.NO_DIFFERENCE) != 0) {
                throw invalidParamException("估价对象自身那一列的系数只能是 {}（自己与自己无差异）或留空，"
                                + "而这一格填的是 {}。这一列不进算式，只用于渲染因素表左边那两栏 —— "
                                + "填别的值会让纸上印着一个算式里没有的数",
                        QlzgFactorAggregator.NO_DIFFERENCE.toPlainString(), coefficient.toPlainString());
            }
            return;
        }
        // 🔴 stripTrailingZeros 之后再看 scale：102.00000 的值等于 102，不该被拦；
        //    102.123456 才是真的超出 decimal(12,4)
        int scale = coefficient.stripTrailingZeros().scale();
        if (scale > COEFFICIENT_MAX_SCALE) {
            throw invalidParamException("因素「{}」的系数 {} 有 {} 位小数，而 coefficient 列是 decimal(12,{})。"
                            + "第 {} 位起 MySQL 会【静默四舍五入】（strict mode 也不管小数位），"
                            + "于是评估师填的、库里存的、纸上印的是三个不同的数，而三处看起来都对。"
                            + "请先按 {} 位取整再提交",
                    factorLabel(factor), coefficient.toPlainString(), scale, COEFFICIENT_MAX_SCALE,
                    COEFFICIENT_MAX_SCALE + 1, COEFFICIENT_MAX_SCALE);
        }
        QlzgParamSchemaItem.Range range = factor.getRange();
        BigDecimal min = range != null && range.getMin() != null
                ? range.getMin() : COEFFICIENT_MIN_FALLBACK;
        BigDecimal max = range != null && range.getMax() != null
                ? range.getMax() : COEFFICIENT_MAX_FALLBACK;
        if (coefficient.compareTo(min) < 0 || coefficient.compareTo(max) > 0) {
            throw exception(CASE_ADJUSTMENT_COEFFICIENT_OUT_OF_RANGE,
                    factorLabel(factor), coefficient.toPlainString(),
                    min.toPlainString(), max.toPlainString());
        }
    }

    /**
     * 校验本次<b>新引入</b>的那些案例编号确实存在且本机构可见
     *
     * <p>🔴 只校<b>库里还没有任何行</b>的那些案例编号，这是刻意的：
     * 评估师先填好明细、之后有人在案例库把那条案例删掉，是<b>真实会发生</b>的顺序。
     * 若一律校验，那种情形下整张网格会变成<b>只读</b>（212 格里有 53 格属于已删案例，
     * 而本接口只 upsert 不删除，评估师连「把其余 159 格保存一下」都做不到）—— 
     * 那正是本类要消灭的死路形状。
     * 已落过行的案例不再校验，改动它现有的格子照样放行；只有<b>凭空新建</b>一批
     * 指向不存在案例的行才拦。
     *
     * <p>⚠️ 拦它的理由不是「脏数据难看」，而是那 53 行<b>谁也读不到</b>：
     * 聚合只收终选案例（{@code loadCoefficients}）、渲染只印终选案例，
     * 于是评估师填了一整列系数、界面显示已保存、而算式与纸上一个都没有它。
     * {@code buildFactorPlan} 那条 WARN 也帮不上忙 —— 它说的是「一条明细都没有」，
     * 而库里明明躺着 53 行。
     *
     * <p>🔴 用 {@code selectVisibleById} 而不是 {@code selectVisibleByIds}：
     * 后者「少一个 id 就少一行、不抛」（{@code QlzgCaseMapper} 的注释明说存在性校验不要用）。
     * 这里最多几个不同的案例编号，逐个查不贵。
     */
    private void validateNewCasesExist(Long tenantId, List<QlzgCaseAdjustmentSaveBatchReqVO.Item> items,
                                       Map<String, QlzgCaseAdjustmentDO> byCell) {
        Set<Long> alreadyRecorded = new HashSet<>();
        for (QlzgCaseAdjustmentDO row : byCell.values()) {
            alreadyRecorded.add(row.getCaseId());
        }
        // 🔴 LinkedHashSet：报错要说的是【第一个】不存在的案例，顺序得确定
        Set<Long> toCheck = new LinkedHashSet<>();
        for (QlzgCaseAdjustmentSaveBatchReqVO.Item item : items) {
            Long caseId = item.getCaseId();
            if (QlzgCaseAdjustmentDO.SUBJECT_SELF.equals(caseId) || alreadyRecorded.contains(caseId)) {
                continue;
            }
            toCheck.add(caseId);
        }
        for (Long caseId : toCheck) {
            if (caseMapper.selectVisibleById(tenantId, caseId) == null) {
                // 🔴 刻意不用 CASE_NOT_EXISTS：那条文案是「可比案例不存在」，不带编号，
                //    而一批 212 格里评估师看不出说的是哪一个
                throw invalidParamException("案例（编号 {}）不存在，或它属于别的机构 / 本机构看不见。"
                                + "因素明细只能挂在看得见的案例上：网格的列是从终选名单来的，"
                                + "而这个编号不在其中 —— 请刷新页面重新终选",
                        caseId);
            }
        }
    }

    // ========== 第二趟：按计划落库 ==========

    /**
     * @return 实际写入的行数（插入 + 更新），不含解锁与标脏那两个动作
     */
    private int write(WritePlan plan) {
        for (Long id : plan.unlockIds()) {
            adjustmentMapper.clearFrozen(id);
        }
        for (QlzgCaseAdjustmentDO row : plan.inserts()) {
            // 🔴 tenant_id / creator / create_time 一律不赋值：交给拦截器与框架填。
            //    手工赋 tenant_id = 0 就是造一行平台级明细，而因素明细是【某个机构对某个标的】
            //    的执业判断，不是可共享的平台资产（见 QlzgCaseAdjustmentMapper 的类注释）
            adjustmentMapper.insert(row);
        }
        for (QlzgCaseAdjustmentDO row : plan.updates()) {
            if (adjustmentMapper.updateContent(row) == 0) {
                // 🔴 读得到却改不动，只有一种解释：两次操作之间有人删了它
                //    （Mapper 的注释还列了另一种「不属于当前租户」，但本行是刚按
                //    租户过滤读回来的，所以那一种在这里不成立）
                throw invalidParamException("因素明细（编号 {}）在本次保存期间被删除了，"
                        + "这一格没写进去。整批已回滚，请刷新页面重新提交", row.getId());
            }
        }
        // 🔴 放在最后：前面任何一步抛异常都不该留下一次「测算被标脏、明细却没改」的状态。
        //    同一个事务里其实无所谓顺序，但写在最后能让人一眼看出它是【副作用】而不是【写入】
        for (Long calculationId : plan.staleCalculationIds()) {
            calculationMapper.markStale(calculationId);
        }
        int written = plan.inserts().size() + plan.updates().size();
        // 🔴 判据是「解冻【或】标脏」，不是「解冻」：新增一格也会标脏，而它<b>不</b>解冻任何行。
        //    只判解冻的话，那次标脏在日志里一个字都没有 —— 评估师在结果确定页看到
        //    那次测算变成了「待重算」，无从知道是谁、什么时候、为什么干的
        if (!plan.unlockIds().isEmpty() || !plan.staleCalculationIds().isEmpty()) {
            log.info("[saveBatch][解冻 {} 行、新增 {} 行、改写 {} 行因素明细，涉及 {} 次测算已标 STALE]",
                    plan.unlockIds().size(), plan.inserts().size(), plan.updates().size(),
                    plan.staleCalculationIds().size());
        }
        return written;
    }

    // ========== 装配 ==========

    /**
     * 标的所属项目的品类码
     *
     * <p>⚠️ 与 {@code QlzgParamSnapshotServiceImpl#categoryCodeOf} 是同一段逻辑的第二份拷贝。
     * 🔴 刻意不抽公共方法：两边都要在校验失败时说清「哪个标的、为什么没有品类码」，
     * 而抽出来之后要么把 {@code QlzgSubjectDO} 一起传进去（等于把两处的报错文案绑死成一句），
     * 要么抽成一个只会抛通用异常的 helper（评估师看不出是哪个标的）。
     * 六行、两处、语义相同但文案各自 —— 这种重复比一个错误的抽象便宜。
     */
    private String categoryCodeOf(QlzgSubjectDO subject) {
        QlzgProjectDO project = projectService.validateProjectExists(subject.getProjectId());
        String categoryCode = project.getCategoryCode();
        if (!StringUtils.hasText(categoryCode)) {
            throw invalidParamException("标的「" + subjectLabel(subject) + "」所属项目还没有品类码，"
                    + "于是没有 param_schema 可以校验因素键");
        }
        return categoryCode;
    }

    /**
     * 品类 {@code param_schema}（{@code scope=SUBJECT_ATTR}）里<b>声明了因素</b>的那些项
     *
     * <p>🔴 用 {@code factorItem()} 过滤，不是「全部 SUBJECT_ATTR 项」：
     * 后者还包含建筑面积、建成年代这类<b>客观属性</b>，它们不是可修正的因素，
     * 收进来的话「给建筑面积填一个 102」就合法了，而那个 102 不属于任何修正步
     * （{@code chain_param_key} 为空），聚合时被 {@code buildFactorPlan} 的
     * {@code grouped} 归到 {@code null} 键下 —— 一行谁也读不到的数据。
     */
    private Map<String, QlzgParamSchemaItem> factorItemsByKey(String categoryCode) {
        Map<String, QlzgParamSchemaItem> items = new LinkedHashMap<>();
        for (QlzgParamSchemaItem item : categoryService
                .getParamSchemaItems(categoryCode, QlzgParamScopeEnum.SUBJECT_ATTR)) {
            if (item.factorItem()) {
                items.putIfAbsent(item.getKey(), item);
            }
        }
        return items;
    }

    /** 库里的现有行按格子索引，键见 {@link #cellKey} */
    private static Map<String, QlzgCaseAdjustmentDO> indexByCell(List<QlzgCaseAdjustmentDO> rows) {
        Map<String, QlzgCaseAdjustmentDO> byCell = new LinkedHashMap<>(rows.size() * 2);
        for (QlzgCaseAdjustmentDO row : rows) {
            // 🔴 唯一键 uk_subject_case_factor 保证了一格至多一行，
            //    所以这里用 put 而不是 putIfAbsent：真撞上了（唯一键哪天被改松）
            //    就让后一行覆盖前一行，行为与 selectListBySubjectId 的
            //    「按 (case_id, factor_key, id) 升序」一致 —— 取 id 最大的那一行
            byCell.put(cellKey(row.getCaseId(), row.getFactorKey()), row);
        }
        return byCell;
    }

    private static String cellKey(Long caseId, String factorKey) {
        return caseId + String.valueOf(CELL_SEPARATOR) + factorKey;
    }

    /**
     * 从<b>已经在内存里</b>的那批现有行，算出整张网格的冻结态
     *
     * <p>🔴 一次遍历、零次查询：入参就是 {@link #indexByCell} 那批行的 values，
     * 而 {@code saveBatch} 本来就为「有则更新、无则插入」把它们全读回来了。
     * 再查一次 {@code qlzg_case_adjustment} 的代价不是 SQL，是<b>两次结果可能不同</b>
     * （中间有人冻了一次），于是闸判的网格与要写的网格不是同一张。
     *
     * <p>🔴 {@code firstFrozenAt} 取<b>最早</b>的那个，与
     * {@code QlzgCaseAdjustmentMapper#markFrozen} 的 {@code .isNull(frozenAt)} 同源：
     * 那一句让审计锚点只落在<b>第一次</b>冻结上，所以最早的时间戳就是「这张网格什么时候开始不可变的」。
     * 取最晚或取任意一行的话，报错里的时间会随遍历顺序漂，而 {@code byCell} 是
     * {@code LinkedHashMap}（按查询序）—— 漂是能漂的，只是不容易被人看出来。
     *
     * <p>⚠️ {@code calculationIds} <b>刻意收全</b>：同一张网格的不同行可以带着
     * <b>不同</b>的 {@code calculation_id}（第二次测算只冻了上一次没冻到的那些行），
     * 而新增一格影响的是「所有用过这张网格的口径」。见调用处那条注释。
     */
    private static FrozenGrid frozenGridOf(Collection<QlzgCaseAdjustmentDO> rows) {
        LocalDateTime firstFrozenAt = null;
        Set<Long> calculationIds = new LinkedHashSet<>();
        for (QlzgCaseAdjustmentDO row : rows) {
            if (row.getFrozenAt() == null) {
                continue;
            }
            if (firstFrozenAt == null || row.getFrozenAt().isBefore(firstFrozenAt)) {
                firstFrozenAt = row.getFrozenAt();
            }
            if (row.getCalculationId() != null) {
                calculationIds.add(row.getCalculationId());
            }
        }
        return new FrozenGrid(firstFrozenAt, calculationIds);
    }

    /**
     * VO 的一格 → 待写入的 DO
     *
     * <p>🔴 四个文本列一律<b>空白归一成 null</b>。不归一的话「没填」在库里会有两种形状
     * （{@code NULL} 与 {@code ''}），而 {@link #unchanged} 是按值比的 ——
     * 前端一次传 {@code null}、一次传 {@code ""}，同一格会被判成「改了」，
     * 于是解冻一次、写一次、把那次测算标脏一次，而库里其实什么都没变。
     */
    private static QlzgCaseAdjustmentDO toWriteRow(Long subjectId,
                                                   QlzgCaseAdjustmentSaveBatchReqVO.Item item) {
        QlzgCaseAdjustmentDO row = new QlzgCaseAdjustmentDO();
        row.setSubjectId(subjectId);
        row.setCaseId(item.getCaseId());
        row.setFactorKey(item.getFactorKey());
        row.setCoefficient(item.getCoefficient());
        row.setSubjectValue(normalizeText(item.getSubjectValue()));
        row.setCaseValue(normalizeText(item.getCaseValue()));
        row.setJudgementNote(normalizeText(item.getJudgementNote()));
        row.setRefTableCode(normalizeText(item.getRefTableCode()));
        return row;
    }

    /**
     * 这一格的内容与库里那一行<b>逐值相同</b>吗
     *
     * <p>🔴 只比 {@code updateContent} 的 SET 清单里那五列 —— 比的必须正是<b>会被写进去</b>的那些，
     * 多比一列（如 {@code frozenAt}）会让「内容没变但锁变了」被判成有变化，
     * 少比一列会让真的改动被跳过。
     *
     * <p>🔴 系数用 {@code compareTo}，理由见类注释（{@code 102.0000} vs {@code 102}）
     */
    private static boolean unchanged(QlzgCaseAdjustmentDO existingRow, QlzgCaseAdjustmentDO write) {
        return sameNumber(existingRow.getCoefficient(), write.getCoefficient())
                && Objects.equals(normalizeText(existingRow.getSubjectValue()), write.getSubjectValue())
                && Objects.equals(normalizeText(existingRow.getCaseValue()), write.getCaseValue())
                && Objects.equals(normalizeText(existingRow.getJudgementNote()), write.getJudgementNote())
                && Objects.equals(normalizeText(existingRow.getRefTableCode()), write.getRefTableCode());
    }

    private static boolean sameNumber(BigDecimal left, BigDecimal right) {
        if (left == null || right == null) {
            return left == null && right == null;
        }
        return left.compareTo(right) == 0;
    }

    private static String normalizeText(String value) {
        return StringUtils.hasText(value) ? value : null;
    }

    private static String factorLabel(QlzgParamSchemaItem factor) {
        return StringUtils.hasText(factor.getLabel()) ? factor.getLabel() : factor.getKey();
    }

    private static String subjectLabel(QlzgSubjectDO subject) {
        return StringUtils.hasText(subject.getSubjectName())
                ? subject.getSubjectName() : String.valueOf(subject.getId());
    }

    /**
     * 第一趟攒出来的写入计划
     *
     * <p>🔴 四个清单<b>分开</b>而不是合成一个「待执行动作」列表：
     * 第二趟的执行顺序是有意义的（解冻 → 插入 → 更新 → 标脏），
     * 而顺序若靠「装配时的先后」隐式表达，加一种新动作的人就得读懂整段装配才能插对位置。
     * 分开之后顺序写在 {@link #write} 里，一眼可见。
     *
     * @param unlockIds            要先 {@code clearFrozen} 的行号（冻结闸放行的那些）
     * @param staleCalculationIds  解冻之后要标 STALE 的测算编号，去重且保序
     */
    private record WritePlan(List<QlzgCaseAdjustmentDO> inserts,
                             List<QlzgCaseAdjustmentDO> updates,
                             List<Long> unlockIds,
                             Set<Long> staleCalculationIds) {
    }

    /**
     * 整张网格的冻结态，由 {@link #frozenGridOf} 从现有行算出
     *
     * <p>🔴 它是一个<b>派生值</b>，不是库里的一行：{@code qlzg_case_adjustment} 上
     * 没有「网格」这个实体，只有 212 个格子。所以「这张网格冻没冻」只能由格子推 ——
     * 而推出来的形状必须与冻结闸的判据（<b>标的级</b>）一致，见类注释。
     *
     * <p>🔴 {@link #locked()} 的判据是「有没有<b>任何一行</b>冻过」，
     * <b>不是</b>「要插的那一格所属的案例冻过」。少一格都不行：
     * {@code rowIdsToFreeze} 只冻<b>终选案例</b>的行，所以「新终选一个案例、往它那一列插 53 格」
     * 这个形状下，那 53 格所属的案例一行都没冻过，而网格早就冻了 ——
     * 按案例判就会放行，而放行的后果正是类注释里第 2 条（纸与档案不再相等）。
     *
     * @param firstFrozenAt   最早的 {@code frozen_at}；{@code null} 表示整张网格没冻过
     * @param calculationIds  冻过的那些行带着的测算编号，去重且保序。
     *                        🔴 <b>可以为空</b>，而 {@link #locked()} 仍然为真 ——
     *                        判锁的是 {@code frozen_at}，不是 {@code calculation_id}。
     *                        今天唯一的生产写入方
     *                        （{@code QlzgParamSnapshotServiceImpl#stampFrozenAdjustments}）
     *                        总是带着一个真编号，所以这一列<b>实际上</b>不会是空的；
     *                        但 {@code markFrozen} 的第三个参数是可空的、
     *                        而 {@code qlzg_case_adjustment.calculation_id} 也可空，
     *                        所以这里<b>不</b>把「锁着」与「有编号」绑成一个判据 ——
     *                        绑了的话，一旦哪天出现一行「冻了、没编号」，
     *                        整张网格会被判成没冻过，闸静默全开
     */
    private record FrozenGrid(LocalDateTime firstFrozenAt, Set<Long> calculationIds) {

        boolean locked() {
            return firstFrozenAt != null;
        }
    }

}
