package cn.enlev.ainb.module.qlzg.controller.admin.calculation;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationDetailRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationRunReqVO;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalculationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * 测算 Controller
 *
 * <h3>🔴 权限点只有两个：{@code qlzg:calculation:create} 与 {@code qlzg:calculation:query}</h3>
 * <b>刻意没有</b> {@code update} 与 {@code delete}：
 * <ul>
 * <li>没有 update —— 一次测算<b>不可改</b>。重算是<b>新写一行</b>
 *     （{@code QlzgCalculationService} 类注释），
 *     而 {@code STALE} 也<b>没有</b>接口能改回 {@code SUCCESS}。
 *     开一个 {@code /update} 端点的当天，R11 就从一条 BLOCK 规则
 *     变成一个可以绕过的建议；</li>
 * <li>没有 delete —— 「你算过三次，为什么只给我看成功那一次」是真实的质询问题。
 *     一份能删掉失败测算的系统，回答不了这句话。
 *     作废走<b>项目</b>那一层（{@code voidProject}），不走测算行。</li>
 * </ul>
 * 🔴 也就没有 {@code qlzg:calculation:confirm}：参数确认与案例终选都在
 * {@code /run} 这一个事务里，与测算同一个权限族
 * （理由写在 {@code QlzgParamController} 的类注释里）。
 *
 * <h3>⚠️ I3-g 建按钮菜单时的义务</h3>
 * {@code qlzg:calculation:create} 与 {@code qlzg:param:query} <b>都要</b>授给「评估师」角色：
 * 测算页要读参数确认闸的预览，只给了前者而没给后者的话，
 * 那一页会白一块（403 的表现是「页面少了一块」，用户会理解成系统坏了）。
 * 同一族里<b>先建页面菜单、后建按钮</b>（AGENTS.md 的铁律）。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 测算")
@RestController
@RequestMapping("/qlzg/calculation")
@Validated
@QlzgModuleGate(QlzgModuleEnum.CALC)
public class QlzgCalculationController {

    @Resource
    private QlzgCalculationService calculationService;

    /**
     * 🔴 这一个端点<b>同时</b>是参数确认闸提交与案例终选提交
     *
     * <p>三件事必须在同一个事务里，理由写在 {@code QlzgCalculationRunReqVO} 的类注释里。
     * 一句话版本：拆成三个接口会留下「有测算行、没有冻结口径」的中间态，
     * 而那一行 {@code status=SUCCESS}，看起来是一次跑完了的测算。
     *
     * <p>⚠️ 返回的是<b>测算编号</b>而不是结果值：
     * 结果可能是 {@code FAILED}（缺输入、案例全不可用），而失败<b>不抛异常</b> ——
     * 它是一条要入库的审计记录。前端拿到编号之后<b>必须</b>再调一次
     * {@link #getCalculationDetail}，按 {@code status} 决定显示结果还是显示失败原因。
     * 直接在返回体里塞一个 {@code resultValue} 的话，
     * 前端会把 {@code null} 显示成 0 或者空白，而两种都比一句「缺什么」更难懂。
     */
    @PostMapping("/run")
    @Operation(summary = "发起一次测算（含参数确认与案例终选）",
            description = "返回测算编号；失败也返回编号（status=FAILED），要再查详情才知道原因")
    @PreAuthorize("@ss.hasPermission('qlzg:calculation:create')")
    public CommonResult<Long> runCalculation(@Valid @RequestBody QlzgCalculationRunReqVO reqVO) {
        return success(calculationService.runCalculation(reqVO));
    }

    @GetMapping("/get")
    @Operation(summary = "取一条测算")
    @Parameter(name = "id", description = "测算编号", required = true, example = "4096")
    @PreAuthorize("@ss.hasPermission('qlzg:calculation:query')")
    public CommonResult<QlzgCalculationRespVO> getCalculation(@RequestParam("id") Long id) {
        return success(calculationService.getCalculationRespVO(id));
    }

    /**
     * 「结果确定」页的清单
     *
     * <p>🔴 <b>不过滤状态</b>：{@code FAILED} 与 {@code STALE} 的行都在清单里，
     * 理由见 {@code QlzgCalculationMapper#selectListBySubjectId} 的注释
     * （R11 判的是 {@code calc.staleCount == 0}，过滤掉之后它恒为空真，
     * 而一条恒为空的 BLOCK 规则比没有规则更坏）。
     */
    @GetMapping("/list-by-subject")
    @Operation(summary = "一个标的下跑过的全部测算（含失败与已过期的）")
    @Parameter(name = "subjectId", description = "标的编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:calculation:query')")
    public CommonResult<List<QlzgCalculationRespVO>> getCalculationListBySubject(
            @RequestParam("subjectId") Long subjectId) {
        return success(calculationService.getCalculationRespListBySubjectId(subjectId));
    }

    @GetMapping("/get-detail")
    @Operation(summary = "测算详情：测算 + 冻结口径 + 案例终选 + 算式步骤")
    @Parameter(name = "id", description = "测算编号", required = true, example = "4096")
    @PreAuthorize("@ss.hasPermission('qlzg:calculation:query')")
    public CommonResult<QlzgCalculationDetailRespVO> getCalculationDetail(
            @RequestParam("id") Long id) {
        return success(calculationService.getCalculationDetail(id));
    }

}
