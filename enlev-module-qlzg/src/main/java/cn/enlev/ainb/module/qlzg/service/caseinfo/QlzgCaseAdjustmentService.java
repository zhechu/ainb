package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseAdjustmentRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseAdjustmentSaveBatchReqVO;

import java.util.List;

/**
 * 因素级修正明细 Service —— 报告「可比因素比较及修正表」那张网格的录入侧
 *
 * <h3>🔴 本 Service 挂 {@code @QlzgModuleGate(CASE)}，而<b>表</b>归 CORE</h3>
 * 两者刻意不同组，理由写在 {@code QlzgModuleEnum#CORE} 的注释里，一句话版本：
 * 碰这张表的 Bean 有两个，其中 {@code QlzgParamSnapshotServiceImpl} 属 CORE 且不挂门控
 * （冻结时读它聚合、写它上锁），表跟着 CASE 走就会出现「Bean 在、表不在」，
 * 炸点是第一次写快照。反过来（表在、本 Bean 不在）是良性的。
 *
 * <h3>🔴 只有两个方法，都不是「单行 CRUD」</h3>
 * 读一次取回整个标的的网格（212 行），写一次提交整个网格。
 * 逐格接口的失效形状见 {@link QlzgCaseAdjustmentSaveBatchReqVO} 的类注释
 * （中途失败留下半张网格，而评估师无法知道哪些格子已经落库）。
 * 少一套单行接口也少一条读路径 —— 与 {@code QlzgCaseAdjustmentMapper}
 * 那条「读方法只有一个」的纪律是同一个理由：
 * 若同时存在按格查与按标的查两条路径，就会有人用前者做聚合、用后者做渲染，
 * 两边收的项集可能不同，于是纸上印的因素表与算式用的系数各说各话。
 *
 * @author 走进新时代
 */
public interface QlzgCaseAdjustmentService {

    /**
     * 取一个标的的<b>全部</b>因素明细（含估价对象自身那一列），已装配成网格用的 VO
     *
     * <p>🔴 返回顺序是 {@code (case_id, factor_key)} 升序，<b>不是</b>报告上的显示顺序。
     * 显示顺序由品类 {@code param_schema} 的 {@code factor_group} / {@code factor_sort} 决定，
     * 前端要按那份声明重排。理由与 Mapper 上那条注释相同：
     * 次序<b>只有一个来源</b>，本表刻意不冗余存一份。
     *
     * <p>⚠️ 本方法<b>不</b>按 {@code param_schema} 补齐缺行、也<b>不</b>剔除孤儿行 ——
     * 录入页要看到的正是「库里实际有什么」：
     * 补齐了，评估师看不出哪一格是自己没填的；剔除了，品类改版遗留的孤儿行
     * 就再也没有界面能发现它（而它会凭空改掉类别合计，实测评估值低约 23%）。
     * 🔴 补齐与剔除是<b>聚合方与渲染方</b>的义务，见
     * {@code QlzgCaseAdjustmentMapper#selectListBySubjectId} 的注释。
     *
     * @param subjectId 标的编号，必填
     */
    List<QlzgCaseAdjustmentRespVO> getAdjustmentRespListBySubjectId(Long subjectId);

    /**
     * 批量保存整个网格：<b>有则更新、无则插入</b>，一个事务，全批校验通过才写
     *
     * <p>🔴 校验是<b>两趟</b>的：第一趟把整批全过一遍（第一个错误就抛），
     * 第二趟才落库。合成一趟（边校验边写）的话，第 3 格报错时前 2 格已经写进去了 ——
     * 事务确实会回滚，但<b>报错文案</b>只能说「第 3 格不对」，
     * 评估师改完第 3 格再提交，又在第 7 格上报错。212 格的网格这样试错要试几十轮。
     * 先收全批的第一个错误至少保证「改一次就能往前走一格」，
     * 而两趟的代价只是把一次遍历拆成两次。
     *
     * <p>⚠️ 与 D-6 的报告字段批量接口<b>刻意不同</b>：那个要收集<b>全部</b>错误一次性返回
     * （90 个格子逐个试错更慢），而这个只报第一个 ——
     * 本网格的错误几乎都是<b>同一个原因</b>（品类没配因素模型、整批都冻了），
     * 报 212 条同样的话没有信息量。
     *
     * @return 实际写入的行数（插入 + 更新），不含解锁与标脏那两个动作
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException 见实现里的逐条判据
     */
    int saveBatch(QlzgCaseAdjustmentSaveBatchReqVO reqVO);

}
