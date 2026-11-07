package cn.enlev.ainb.module.qlzg.service.param;

import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamSnapshotChangeReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamSnapshotDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.calculation.QlzgCalculationMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamSnapshotMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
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
        Set<String> declaredKeys = declaredParamKeys(subject);
        Map<String, QlzgParamConfirmItem> byKey = validateItems(items, declaredKeys, subject);
        validateRequiredKeysConfirmed(requiredKeys, byKey);

        List<Long> snapshotIds = new ArrayList<>(items.size());
        for (QlzgParamConfirmItem item : items) {
            if (!item.confirmed()) {
                // 🔴 未确认且不在必需清单里 = 本次测算用不到它（例如收益法的资本化率
                //    出现在比较法的确认页上）。不冻：冻一条没确认的值进口径，
                //    比不冻更坏 —— 它在档案里与确认过的行长得一模一样
                continue;
            }
            snapshotIds.add(freezeOne(item, command, tenantId, loginUserId, frozenAt));
        }
        log.info("[freeze][测算({}) 标的({}) 冻结 {} 条口径，提交 {} 条]",
                command.calculationId(), command.subjectId(), snapshotIds.size(), items.size());
        return snapshotIds;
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
     */
    private Long freezeOne(QlzgParamConfirmItem item, FreezeCommand command, Long tenantId,
                           Long loginUserId, LocalDateTime frozenAt) {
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
        // 🔴 未改动时冻【库里】的那一份值，不是调用方传上来的那一份：
        //    0.06 与 0.0600 是 equals 不等、compareTo 相等的两个值，
        //    而 D5 比的是 JSON 序列化哈希，标度差一位就红
        BigDecimal valueNum = modified ? item.valueNum() : param.getValueNum();
        String valueStr = truncate(modified ? item.valueStr() : param.getValueStr(), FROZEN_STR_MAX);
        Map<String, Object> valueJson = modified ? item.valueJson() : param.getValueJson();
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
        snapshot.setSourceType(param.getSourceType());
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

    // ========== 文本 ==========

    /**
     * 品类 {@code param_schema}（{@code scope=PARAM}）声明过的键集合
     */
    private Set<String> declaredParamKeys(QlzgSubjectDO subject) {
        QlzgProjectDO project = projectService.validateProjectExists(subject.getProjectId());
        String categoryCode = project.getCategoryCode();
        if (!StringUtils.hasText(categoryCode)) {
            throw invalidParamException("标的「" + subjectLabel(subject) + "」所属项目还没有品类码，"
                    + "于是没有 param_schema 可以校验参数键");
        }
        return categoryService.getParamSchemaItems(categoryCode, QlzgParamScopeEnum.PARAM).stream()
                .map(QlzgParamSchemaItem::getKey)
                .collect(Collectors.toSet());
    }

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

    private static String describeValue(BigDecimal valueNum, String valueStr, Map<String, Object> valueJson) {
        if (valueNum != null) {
            return valueNum.toPlainString();
        }
        if (valueStr != null) {
            return valueStr;
        }
        return valueJson == null ? "（空）" : valueJson.toString();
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
