package cn.enlev.ainb.module.qlzg.controller.admin.param;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamSnapshotChangeReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamSnapshotRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamSnapshotDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.service.param.QlzgParamSnapshotService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * 口径冻结快照 Controller —— <b>只有两个端点，这是刻意的</b>
 *
 * <h3>🔴🔴 没有 create，没有 delete</h3>
 * <ul>
 *   <li><b>没有 create</b>：冻结发生在<b>创建测算的同一个事务里</b>
 *       （{@code QlzgParamSnapshotService#freeze}，由 I3-c 的
 *       {@code QlzgCalculationService} 调）。开一个「单独冻一条」的端点，
 *       造出来的是 {@code calculation_id IS NULL} 的快照行 ——
 *       一次<b>没人负责的确认</b>：它既不构成任何一份报告的口径，
 *       又占着 {@code (subject, param_key)} 这个语义位置，
 *       于是「这个标的当前确认过的口径是哪一套」会有两个答案。
 *       而评估师确认两次（第一次没接着测算）是完全正常的操作，
 *       所以这个歧义<b>一定会</b>在生产上出现。</li>
 *   <li><b>没有 delete</b>：一张已冻结的快照是<b>档案</b>。删掉它，
 *       那份报告里的数就再也解释不了 —— 而《资产评估法》第 29 条要的正是「能解释」。
 *       口径错了的处置是 {@link #changeFrozenValue}（留痕 + {@code change_count}+1 +
 *       把绑定的测算标成 {@code STALE}），不是删掉重来。</li>
 * </ul>
 *
 * <p>⚠️ 「没有 delete」这条<b>不</b>靠 {@code @PreAuthorize} 兜，
 * 而是靠<b>端点不存在</b>：一个授不出去的删除接口仍然是一个删除接口，
 * 而授权树是会变的（管理员手滑、角色合并、超管直连）。
 *
 * <h3>🔴 变更用 {@code qlzg:param-snapshot:update}，<b>不</b>复用 {@code qlzg:param:update}</h3>
 * 两者是不同的动作、通常也是不同的人：改参数库是<b>机构的方法学维护</b>，
 * 改一条已冻结的口径是<b>伸手进一份已经出稿的报告的档案里</b>，
 * 而它连带把那次测算标成 {@code STALE}（R11）。
 * 合成一个权限点的话，「能录一条资本化率」就自动等于
 * 「能改掉去年那份报告冻结的资本化率」—— 而这两件事在机构里往往不是一个人做。
 *
 * <p>⚠️ I3-g 建按钮菜单时，{@code qlzg:param-snapshot:update} 这个串需要
 * <b>一个自己的按钮</b>；在那之前它是一条 {@code menu_id = NULL} 的承载行，
 * 非超管授不到（本仓已栽过一次，见 {@code QlzgClientController} 那批导出权限点的处置）。
 *
 * <h3>🔴 读取用 {@code qlzg:param:query}，不另开一个 {@code param-snapshot:query}</h3>
 * 这一份清单的消费方是<b>测算详情页</b>（I3-g）、<b>报告成文</b>（I4）与
 * <b>复核面板</b>（I5），它们的角色拿的是 {@code qlzg:calculation:*} /
 * {@code qlzg:report:*} / {@code qlzg:review:*}。挂在一个第四族的
 * {@code param-snapshot:query} 上，结果与 {@code QlzgCategoryController} 注释里
 * 那条一模一样：页面打得开、这一块是空的、外加一条没有权限的红条，
 * 用户会以为是数据丢了。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 口径冻结快照")
@RestController
@RequestMapping("/qlzg/param-snapshot")
@Validated
public class QlzgParamSnapshotController {

    @Resource
    private QlzgParamSnapshotService snapshotService;

    @GetMapping("/list-by-calculation")
    @Operation(summary = "获得一次测算冻结的全部口径",
            description = "只读。R36 的判据读的就是这一份，所以取值一律来自快照行自己，不 join 活的参数库")
    @Parameter(name = "calculationId", description = "测算编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('qlzg:param:query')")
    public CommonResult<List<QlzgParamSnapshotRespVO>> getSnapshotListByCalculationId(
            @RequestParam("calculationId") Long calculationId) {
        List<QlzgParamSnapshotDO> list = snapshotService.getSnapshotListByCalculationId(calculationId);
        List<QlzgParamSnapshotRespVO> respList = new ArrayList<>(list.size());
        list.forEach(row -> respList.add(toRespVO(row)));
        return success(respList);
    }

    /**
     * 🔴 返回值是<b>改完的那一行</b>，而它<b>不一定被改过</b>
     *
     * <p>值没变时 Service 记一条 INFO 并<b>原样返回</b>库里那一行
     * （{@code changeCount} 不动、测算不被标 STALE）。
     * 所以前端<b>不能</b>拿「接口返回成功」当「已变更」的证据 ——
     * 要判就比 {@code changeCount}。
     *
     * <p>⚠️ 这一条不是偷懒：不加它的话，评估师点开表单、什么都没动、点保存，
     * {@code change_count} 就 +1、测算就被标 STALE、R35 就判 BLOCK，
     * 而他会得到一句「你改了口径请写理由」—— 可是他没改。
     * 这种误报的代价是用户学会<b>随手编一个理由</b>填进去，
     * 而一个编出来的理由比没有理由更坏（它在档案里看着像真的）。
     */
    @PutMapping("/change-value")
    @Operation(summary = "变更一条已冻结的口径",
            description = "change_reason 必填；change_count 服务端 +1；绑定的测算会被标成 STALE（R11）。"
                    + "只能改值、不能改值的类型（数值改数值、文本改文本）")
    @PreAuthorize("@ss.hasPermission('qlzg:param-snapshot:update')")
    public CommonResult<QlzgParamSnapshotRespVO> changeFrozenValue(
            @Valid @RequestBody QlzgParamSnapshotChangeReqVO reqVO) {
        return success(toRespVO(snapshotService.changeFrozenValue(reqVO)));
    }

    /**
     * 🔴 逐字段装配，理由与 {@code QlzgParamController#toRespVO} 同一条：
     * {@code changed} 与 {@code sourceTypeDescription} 是推出来的，DO 上没有。
     *
     * <p>⚠️ 这里<b>刻意不</b>去 join {@code qlzg_param} 补 {@code paramName} / {@code unit} ——
     * 见 {@link QlzgParamSnapshotRespVO} 的类注释：那是「快照 + 活表各取一半」，
     * 而它是本模块唯一一种<b>没有任何测试会红</b>的错。
     */
    private QlzgParamSnapshotRespVO toRespVO(QlzgParamSnapshotDO snapshot) {
        QlzgParamSnapshotRespVO respVO = new QlzgParamSnapshotRespVO();
        respVO.setId(snapshot.getId());
        respVO.setReportId(snapshot.getReportId());
        respVO.setCalculationId(snapshot.getCalculationId());
        respVO.setParamId(snapshot.getParamId());
        respVO.setParamKey(snapshot.getParamKey());
        respVO.setFrozenValueNum(snapshot.getFrozenValueNum());
        respVO.setFrozenValueStr(snapshot.getFrozenValueStr());
        respVO.setFrozenValueJson(snapshot.getFrozenValueJson());
        respVO.setSourceType(snapshot.getSourceType());
        QlzgParamSourceTypeEnum sourceType = QlzgParamSourceTypeEnum.of(snapshot.getSourceType());
        respVO.setSourceTypeDescription(sourceType == null ? null : sourceType.getDescription());
        respVO.setBasis(snapshot.getBasis());
        respVO.setFrozenAt(snapshot.getFrozenAt());
        respVO.setFrozenBy(snapshot.getFrozenBy());
        respVO.setChangeReason(snapshot.getChangeReason());
        respVO.setChangeCount(snapshot.getChangeCount());
        respVO.setChanged(snapshot.getChangeCount() != null && snapshot.getChangeCount() > 0);
        respVO.setProvenanceId(snapshot.getProvenanceId());
        return respVO;
    }

}
