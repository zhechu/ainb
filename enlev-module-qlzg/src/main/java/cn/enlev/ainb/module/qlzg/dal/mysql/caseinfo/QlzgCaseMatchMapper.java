package cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseMatchDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * 案例匹配记录 Mapper
 *
 * <h3>🔴 本表 {@code tenant_id} 恒为当前租户，读方法<b>不</b>关拦截</h3>
 * 与 {@code QlzgCaseMapper} 相反：匹配记录是<b>某次测算</b>的私有快照，
 * 不存在「平台共享的匹配记录」这种东西 —— 谁选定了哪几条案例，
 * 是那个项目、那个评估师的执业判断，不是可复用的资产。
 * 所以正常的租户拦截就是对的口径，<b>不需要</b>混合条件。
 *
 * <p>🔴 这一点必须写下来，否则下一个人会看到隔壁 {@code QlzgCaseMapper} 里
 * 满屏的 {@code TenantUtils.executeIgnore} 与 {@code OR tenant_id IS NULL}，
 * 以为本 Mapper 漏了，「顺手补齐」—— 补上的后果是
 * A 机构能看到 B 机构某个项目选了哪几条案例、淘汰了哪几条、淘汰理由是什么。
 * 那份淘汰理由里常常写着对同行的判断（「该案例来源为中介口头报价，不予采用」）。
 *
 * <h3>🔴 写路径在 I3-c 打开，且<b>只有一个</b>写入方</h3>
 * {@code calculation_id} 是 {@code NOT NULL} 且引用 {@code qlzg_calculation}
 * （脚本 04 建）。I2 期那张表还没有 Service，所以 I2 的召回与打分一律以<b>预览</b>形态交付、
 * <b>不落库</b>，本 Mapper 里也刻意一个写方法都不加（加了就会被调用，
 * 而调用方手里没有真的 {@code calculationId}，只能填假值 ——
 * 那会在 I3 上线时变成一批无法归属的孤儿行，而它们<b>看起来是正常数据</b>）。
 *
 * <p>I3-c 起写入方是 {@code QlzgCalculationServiceImpl#writeCaseMatches}，
 * 它用的是继承来的 {@code insert}，本接口<b>仍然不加</b>自定义写方法：
 * 终选行的全部字段都来自那次召回的候选，没有任何一条 UPDATE
 * （{@code sort} 冻的是当时的名次，改口径之后重算是<b>新写一批行</b>，
 * 见 {@code QlzgCalculationService} 类注释里「重算写新行」那一段）。
 * 🔴 所以本表是<b>追加式</b>的：谁要在这里加一个 {@code updateSelected(...)}，
 * 先回答「一份已经出过的报告里的『案例一』被换掉了，档案上怎么看得出来」。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgCaseMatchMapper extends BaseMapperX<QlzgCaseMatchDO> {

    /**
     * 取一次测算下某个标的的全部候选，按 {@code sort} 升序
     *
     * <p>🔴 <b>不过滤 {@code selected}</b>。终选面板要的是「全部候选 + 哪几条被选中」，
     * R48 要的是「{@code selected = 1} 的条数」。两个需求都真实存在，
     * 所以由调用方自己过滤。加一个 {@code onlySelected} 参数的话，
     * 迟早有人把 {@code true} 的结果喂给终选面板，
     * 于是评估师看到的是「只有我选中的 3 条」——
     * 而未选中的那 5 条<b>必须</b>可见，否则他无法补写淘汰理由
     * （{@link QlzgCaseMatchDO#getRejectedReason()} 是 HITL 第 ② 闸）。
     *
     * <p>🔴 {@code subjectId} 传 {@code null} 表示不按标的过滤
     * （看整个测算的全部候选）。这一支是刻意保留的：
     * 一项目多标的时，「三个标的各自召回了什么」这个总览是复核环节要看的。
     *
     * @param calculationId 测算编号，<b>必填</b>
     * @param subjectId     标的编号，可空
     */
    default List<QlzgCaseMatchDO> selectListByCalculationId(Long calculationId, Long subjectId) {
        return selectList(new LambdaQueryWrapperX<QlzgCaseMatchDO>()
                .eq(QlzgCaseMatchDO::getCalculationId, calculationId)
                .eq(subjectId != null, QlzgCaseMatchDO::getSubjectId, subjectId)
                // 🔴 按 sort 而不是按 score 排：权重表是可改的，
                //    改了之后重新按 score 排会让一份已出报告的「案例一/二/三」悄悄换人，
                //    而报告正文是按名次引用的。sort 冻住的是当时的顺序
                .orderByAsc(QlzgCaseMatchDO::getSort)
                .orderByAsc(QlzgCaseMatchDO::getId));
    }

    /**
     * 🔴 R48 的判定输入：这个标的下被终选的案例有几条
     *
     * <p>R48（BLOCK）：选了比较法但 {@code count(selected = 1) < 3} → 二选一才放行：
     * ① 触发 R26 三段受限披露；② 改用收益法 / 成本法并让 R02 重新判定。
     * 🔴 <b>绝不允许「凑两条就出稿」</b>。
     *
     * <p>🔴 数的是 {@code selected = 1} 的行，<b>不是</b>候选行：
     * 召回出 8 条不代表有 8 个可比案例 —— 那是候选，不是选择。
     * 数候选行的后果是 R48 永远不触发，而它不触发的表现是
     * 「报告里只有两条可比案例，却按三条以上的口径写的」，
     * 这句话在质询现场是要出事的。
     *
     * <p>🔴 按 {@code subjectId} 数，<b>不是</b>按 {@code calculationId} 数：
     * 三个标的各选 1 条不等于选够了 3 条。
     *
     * @return 条数；参数任一为空时返回 0（规则侧把 0 当成「未选够」，
     *         这是安全的方向 —— 它触发 BLOCK 而不是放行）
     */
    default Long countSelected(Long calculationId, Long subjectId) {
        if (calculationId == null || subjectId == null) {
            return 0L;
        }
        return selectCount(new LambdaQueryWrapperX<QlzgCaseMatchDO>()
                .eq(QlzgCaseMatchDO::getCalculationId, calculationId)
                .eq(QlzgCaseMatchDO::getSubjectId, subjectId)
                .eq(QlzgCaseMatchDO::getSelected, QlzgCaseMatchDO.SELECTED_YES));
    }

    /**
     * 某条案例被多少次测算的召回结果引用 —— 删案例前的引用检查
     *
     * <p>🔴 数的是<b>全部</b>候选行，不是 {@code selected = 1} 的行。
     * 与 {@link #countSelected} 的口径<b>刻意不同</b>，而这不是笔误：
     * R48 问的是「有几条被评估师采纳了」（未采纳的不构成报告的取价依据），
     * 而删除检查问的是「有几行快照指着它」—— 一条<b>被淘汰</b>的案例
     * 同样在 {@code score_detail} 里留了逐项得分，同样是应对质询的证据
     * （「你为什么没用隔壁那条更近的？」的答案就存在那一行里）。
     * 只数 {@code selected = 1} 的话，删掉一条被淘汰的案例不会报错，
     * 而那份「为什么没用它」的解释就跟着没了。
     *
     * <p>🔴 本方法<b>不</b>关租户拦截，与本 Mapper 的其余读方法一致。
     * 这里恰好也是对的口径：能被删的只有本机构私有库的行
     * （共享行在 {@code QlzgCaseServiceImpl#deleteCase} 里先被
     * {@code CASE_SHARED_ROW_IMMUTABLE} 拦掉），
     * 而一条私有案例只可能出现在本机构自己的召回结果里 ——
     * 别家机构的召回看不见它（{@code QlzgCaseMapper#applyVisibility}）。
     * 所以「本租户范围内的引用数」就是「全部引用数」。
     *
     * <p>🔴 I2-b 阶段本表还没有写入路径，这个计数恒为 0；I3-c 起终选会写行，
     * 于是它<b>开始真的会拦下删除</b>。理由见 {@code CASE_REFERENCED_BY_MATCH} 的注释：
     * 不能因为当时恒不触发就不写，等写路径打开时，
     * 删除路径上不会有任何东西提醒这里少了一道检查。
     *
     * @return 引用条数；{@code caseId} 为空时返回 0
     */
    default Long countByCaseId(Long caseId) {
        if (caseId == null) {
            return 0L;
        }
        return selectCount(new LambdaQueryWrapperX<QlzgCaseMatchDO>()
                .eq(QlzgCaseMatchDO::getCaseId, caseId));
    }

}
