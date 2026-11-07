package cn.enlev.ainb.module.qlzg.controller.admin.calculation;

import cn.enlev.ainb.framework.apilog.core.annotation.ApiAccessLog;
import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalcResultDetermineReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalcResultRespVO;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgCalcSheetExporter;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcResultService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;

import static cn.enlev.ainb.framework.apilog.core.enums.OperateTypeEnum.EXPORT;
import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * 结果确定 Controller —— §11.4.3「多方法综合」
 *
 * <h3>🔴 权限点只有两个：{@code qlzg:calc-result:create} 与 {@code qlzg:calc-result:query}</h3>
 * 与 {@code QlzgCalculationController} 同一条口径，<b>刻意没有</b> {@code update} 与 {@code delete}：
 * <ul>
 * <li>没有 update —— 改判是<b>新写一行</b>，不是原地改。
 *     一个能改 {@code final_value} 的端点存在的当天，
 *     「报告上那个数是哪一版综合出来的」就没有答案了：
 *     {@code qlzg_report_field} 记的是 {@code calc_result_id}，
 *     原地改会让一份<b>已经导出</b>的报告与它引用的依据行不再一致，
 *     而两处都不报错（《资产评估法》第二十九条要求旧版本永久保留）；</li>
 * <li>没有 delete —— 「你先按算术平均综合了一版、复核打回来改成加权」
 *     这个<b>改判过程本身</b>是审计对象。能删掉前一版的系统回答不了
 *     「为什么改了」这句话。作废走<b>项目</b>那一层（{@code voidProject}）。</li>
 * </ul>
 *
 * <h3>🔴 {@code /preview} 不是「锦上添花」，它是改判写新行这个设计的必要配套</h3>
 * 没有它的话，评估师每调一次权重就得存一行才能看见结果 ——
 * 一个标的下会攒出十几行「试出来的」结果确定，
 * 而 {@link #getLatestBySubjectId} 取的是 {@code id} 最大的那一行，
 * 也就是<b>最后一次试的</b>那个值。
 * 于是「当前结论」变成了「最后一次手滑」。
 *
 * <h3>⚠️ I3-g 建按钮菜单时的义务</h3>
 * {@code qlzg:calc-result:create} 要授给「评估师」角色，
 * 且<b>同一族里先建页面菜单、后建按钮</b>（AGENTS.md 的铁律：
 * 谁先来谁当承载行的代表，而 {@code PermissionScanRunner} 建的行没有 {@code menu_id}，
 * {@code GrantDecisionService} 会把它挡在导航集合外 ——
 * 表现是非超管的左侧菜单里没这一项，而授权照授、URL 敲进去页面照常打开）。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 测算结果确定")
@RestController
@RequestMapping("/qlzg/calc-result")
@Validated
@QlzgModuleGate(QlzgModuleEnum.CALC)
public class QlzgCalcResultController {

    @Resource
    private QlzgCalcResultService calcResultService;
    @Resource
    private QlzgCalcSheetExporter calcSheetExporter;

    /**
     * 存一版结果确定（也就是「改判」）
     *
     * <p>⚠️ 返回的是<b>编号</b>而不是那个 RespVO：
     * 前端拿到编号之后要再调一次 {@link #getCalcResult}。
     * 直接返回装配好的对象也做得到（{@code assemble} 手里就有全部材料），
     * 但那样 {@code /determine} 与 {@code /preview} 的返回形状就不同了，
     * 而两者<b>共用同一段装配</b> —— 返回体一旦分叉，
     * 「预览看到的」与「存下来的」就有了两条渲染路径，
     * 而这两条路径漂开的表现是「预览对、存完少一个字段」，全程 HTTP 200。
     */
    @PostMapping("/determine")
    @Operation(summary = "存一版结果确定", description = "返回结果确定编号；改判就是再存一版，旧行永久保留")
    @PreAuthorize("@ss.hasPermission('qlzg:calc-result:create')")
    public CommonResult<Long> determine(@Valid @RequestBody QlzgCalcResultDetermineReqVO reqVO) {
        return success(calcResultService.determine(reqVO));
    }

    /**
     * 预览：跑完全一样的校验与计算，<b>不写库</b>
     *
     * <p>🔴 返回体与 {@link #getCalcResult} <b>是同一个类</b>，
     * 判据是 {@code id == null}（{@code createTime} 也是 null）。
     * 理由写在 {@code QlzgCalcResultRespVO} 的类注释里：
     * 分成两个 VO 的话是 18 个字段的两份拷贝，
     * 而漂开的表现是「预览对、存下来的行少一个字段」。
     *
     * <p>🔴 权限点是 {@code query} 不是 {@code create}：预览不产生任何一行，
     * 而它要跑的是<b>全部</b>校验 —— 一个只能存不能试的界面，
     * 评估师第一次看到「取舍理由少于 50 字」这句话的时机是他已经点过存之后。
     */
    @PostMapping("/preview")
    @Operation(summary = "预览结果确定（不写库）",
            description = "校验与计算和 /determine 完全一致；返回体里 id 为 null 就是「这是预览」的判据")
    @PreAuthorize("@ss.hasPermission('qlzg:calc-result:query')")
    public CommonResult<QlzgCalcResultRespVO> preview(
            @Valid @RequestBody QlzgCalcResultDetermineReqVO reqVO) {
        return success(calcResultService.preview(reqVO));
    }

    @GetMapping("/get")
    @Operation(summary = "取一条结果确定")
    @Parameter(name = "id", description = "结果确定编号", required = true, example = "256")
    @PreAuthorize("@ss.hasPermission('qlzg:calc-result:query')")
    public CommonResult<QlzgCalcResultRespVO> getCalcResult(@RequestParam("id") Long id) {
        return success(calcResultService.getCalcResultRespVO(id));
    }

    /**
     * 一个标的下的<b>全部</b>结果确定行，最新在前
     *
     * <p>🔴 返回<b>列表</b>而不是只返回当前生效那一行：
     * 一个标的可以有多行（先按算术平均综合了一版，复核打回来改成加权，又存一版），
     * 而改判过程本身是审计对象。只给最新一行的话「为什么改了」无处可查。
     */
    @GetMapping("/list-by-subject")
    @Operation(summary = "一个标的下的全部结果确定行（含被改判掉的旧版）")
    @Parameter(name = "subjectId", description = "标的编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:calc-result:query')")
    public CommonResult<List<QlzgCalcResultRespVO>> getCalcResultListBySubject(
            @RequestParam("subjectId") Long subjectId) {
        return success(calcResultService.getCalcResultRespListBySubjectId(subjectId));
    }

    /**
     * 一个标的<b>当前生效</b>的那一行 —— 报告结论取的就是它
     *
     * <p>🔴 判据是 {@code id} 最大，<b>不是</b> {@code update_time} 最新，
     * 理由见 {@code QlzgCalcResultMapper#selectLatestBySubjectId}。
     *
     * <p>⚠️ 返回 {@code null} 有两种可能：「还没做结果确定」与
     * 「这个标的不需要结果确定」。本接口<b>不区分</b>——
     * 区分它要读项目的业务类型，那是 I4 成文时的判断，
     * 在这里替它做等于把口径钉死在一个只读的查询接口上。
     */
    @GetMapping("/get-latest")
    @Operation(summary = "一个标的当前生效的结果确定行")
    @Parameter(name = "subjectId", description = "标的编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:calc-result:query')")
    public CommonResult<QlzgCalcResultRespVO> getLatestBySubjectId(
            @RequestParam("subjectId") Long subjectId) {
        return success(calcResultService.getLatestCalcResultRespVOBySubjectId(subjectId));
    }

    /**
     * 导出计算成果表（§11.4.4）：测算过程表 + 案例对比表 + 参数依据表，三个 sheet 之间是真公式
     *
     * <p>🔴 权限点是 {@code query} 而<b>不是</b>新造的 {@code :export}：
     * 新权限串没有对应的按钮菜单时，{@code PermissionScanRunner} 只建出一条
     * {@code menu_id = NULL} 的承载行，而 {@code GrantDecisionService} 一句
     * {@code if (r.getMenuId() == null) continue;} 把它挡在导航集合外，
     * 加上 {@code default_effect = DENY} —— 结果是<b>所有非超管静默失去导出能力</b>，
     * 全程 HTTP 200 无异常（AGENTS.md 已记这个坑）。{@code :export} 归 I29-e 一起做。
     *
     * <p>🔴 <b>不需要</b>调 {@code DesensitizeUtils}，这一条是查过的、不是漏掉的：
     * 本端点的数据路径（{@code QlzgCalcResultRespVO} / {@code QlzgCalculationDetailRespVO} /
     * {@code QlzgParamDO} / {@code QlzgProvenanceDO}）上<b>一个</b>
     * {@code @IdCardDesensitize} / {@code @MobileDesensitize} 都没有 ——
     * 委托方的身份证号与电话不在这张表里。
     * ⚠️ 所以<b>哪天往这张表上加一个委托方字段，就必须同时加那一句脱敏</b>：
     * Excel 导出不经过 Jackson，而 {@code @JsonSerialize} 那道脱敏只在序列化那一刻生效。
     *
     * <p>🔴 <b>不限流、也不截断</b>，与四个宿主的台账导出不同：那四个导的是「全库有多少行」，
     * 上界是 {@code MAX_EXPORT_ROWS}；本端点导的是<b>一次综合</b>，
     * 行数是「参与测算数 ×（步骤 + 案例 + 冻结参数）」，四项各自都有业务上界
     * （方法 4 个、步骤十几条、终选案例几条、冻结参数几十条），
     * 所以它<b>结构上</b>就不可能大 —— 加一个用不到的截断开关只会让人以为它会截断。
     *
     * <p>⚠️ 但每导一次现在都会<b>多一行 {@code infra_file} 与一份字节</b>：
     * 导出件要登记下来才有「平台记录」，那是 D1② 的判据（理由与代价见
     * {@code QlzgCalcSheetExporter#register}）。<b>仍然不加限流</b> ——
     * 限流器的 JSON 错误体会在前端正收 blob 的时候到达，用户拿到的是
     * 「一个扩展名为 xlsx、打开是乱码的文件」，比一个清楚的报错更难排查
     * （与四个台账导出同一条取舍）。这一份成果表是 17 KB 量级
     * （单测夹具那份 17494 字节），而 {@code StorageSnapshotJob} 会如实把它计进 GB·月 ——
     * 所以滥用会在<b>账单上现形</b>，不是静默地吃掉磁盘。
     */
    @GetMapping("/export-calc-sheet")
    @Operation(summary = "导出计算成果表（三个 sheet，含活公式与溯源批注）",
            description = "以【结果确定编号】为锚：一个标的可以有多行（改判是新增一行），"
                    + "以标的为锚的话「导出当前结论」会在改判之后悄悄换掉内容，而文件名看不出来")
    @Parameter(name = "id", description = "结果确定编号", required = true, example = "256")
    @PreAuthorize("@ss.hasPermission('qlzg:calc-result:query')")
    @ApiAccessLog(operateType = EXPORT)
    public void exportCalcSheet(@RequestParam("id") Long id, HttpServletResponse response)
            throws IOException {
        calcSheetExporter.write(id, response);
    }

}
