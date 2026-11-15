package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseAdjustmentRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseAdjustmentSaveBatchReqVO;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseAdjustmentService;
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
 * 因素级修正明细 Controller —— 报告「可比因素比较及修正表」那张网格的读写口
 *
 * <h3>🔴 只有两个端点：{@code /list-by-subject} 与 {@code /save-batch}</h3>
 * 没有 {@code /get}、没有单行 {@code /create} / {@code /update}、<b>没有 {@code /delete}</b>。
 * 理由不是「少写几个」，而是<b>每多一条路径就多一种漂法</b>：
 * <ul>
 *   <li><b>没有 {@code /get}</b>：一格的全部字段 {@code /list-by-subject} 已经带回来了
 *       （212 行、每行十来列，没有任何字段要额外查库才拼得出来）。
 *       照 {@code QlzgCaseSourceController} 那条注释：「详情比列表多一个字段」这种漂移
 *       在只读数据上最难发现，两边都返回 200，差别只在某个框是空的。</li>
 *   <li><b>没有单行写</b>：见 {@link QlzgCaseAdjustmentSaveBatchReqVO} 的类注释 ——
 *       逐格 PUT 的失效形状是「中途失败留下半张网格，而评估师无法知道哪些格子已落库」。</li>
 *   <li><b>没有 delete</b>：⚠️ 这条<b>不</b>靠 {@code @PreAuthorize} 兜，而是靠<b>端点不存在</b>
 *       （照 {@code QlzgParamSnapshotController} 的同一条纪律：
 *       「一个授不出去的删除接口仍然是一个删除接口，而授权树是会变的」）。
 *       因素明细是纸上那张因素表的<b>唯一</b>数据源，删掉一格，
 *       报告的因素表就少一行、而类别合计照 {@code param_schema} 的声明项集补 100 ——
 *       纸与算式都对，只是那一行消失了，全程 200 无异常。
 *       要「清空一格」请提交 {@code coefficient = null}（含义是清空，聚合按无差异补 100）。</li>
 * </ul>
 *
 * <h3>🔴 权限复用 {@code qlzg:subject:query} / {@code qlzg:subject:update}，不新开权限串</h3>
 * 不新开的原因是本仓已经栽过的那个坑：一个<b>没有对应按钮菜单</b>的新权限串，
 * {@code PermissionScanRunner} 只建出一条 {@code menu_id = NULL} 的承载行，
 * 而 {@code GrantDecisionService#listAllowedMenuIdsInternal} 一句
 * {@code if (r.getMenuId() == null) continue;} 把它挡在授权树之外 ——
 * 结果是<b>所有非超管静默失去这个能力</b>，全程 200 无异常，
 * 而超管自己试一切正常，所以这个坑在开发机上永远看不见。
 *
 * <p>为什么是 {@code subject} 族而不是 {@code case} 族或 {@code param} 族：
 * <ul>
 *   <li>本网格的 53 个因素项在 {@code param_schema} 里是
 *       <b>{@code scope = SUBJECT_ATTR}</b> —— 它就是标的属性录入面在「逐案比较」这个方向上的延伸
 *       （对象取值那一列<b>就是</b>一个标的属性，只是每个案例旁边还要配一个系数）。
 *       能改标的属性的人本来就该能填这张网格，两件事在机构里是同一个人做的；</li>
 *   <li>{@code qlzg_subject} 属 <b>CORE</b>（不可关），所以这两个串在<b>任何</b>部署形态下都存在。
 *       ⚠️ 这一条不是顺带的好处：若挂 {@code qlzg:calculation:create}，
 *       那么在「有案例库、没测算」（{@code CALC requires CASE} 的<b>反向</b>组合，是合法形态）下
 *       本 Controller 还活着、而它要的那个权限串所属的整个模块没装配 ——
 *       授权树上一项与当前形态无关的东西成了硬前提；</li>
 *   <li>不挂 {@code qlzg:param-snapshot:update}（那个是「伸手进一份已出稿报告的档案里」的高权限动作）：
 *       🔴 本网格<b>结构上碰不到</b>已归档的行 —— 标的一旦有成文报告，
 *       冻过的每一格都被 Service 的标的级闸永久锁死，与权限无关。
 *       既然那道闸已经比权限串更硬，再挂一个高权限串只会把<b>正常的录入步骤</b>一起锁掉
 *       （评估师填不满网格，而那是测算的前置）。</li>
 * </ul>
 *
 * <h3>🔴 挂 {@code @QlzgModuleGate(CASE)}，而<b>表</b>归 CORE</h3>
 * 两者刻意不同组，理由写在 {@code QlzgModuleEnum#CORE} 的注释里。
 * 关掉 {@code case} 之后本 Controller 与 Service 都不装配（录入页打不开，
 * 因为没有案例库就没有可比案例可修正），而表还在 ——
 * 那是良性的：碰它的那个 CORE Bean（{@code QlzgParamSnapshotServiceImpl}）
 * 在没有任何因素明细时逐字退回旧行为。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 因素级修正明细")
@RestController
@RequestMapping("/qlzg/case-adjustment")
@Validated
@QlzgModuleGate(QlzgModuleEnum.CASE)
public class QlzgCaseAdjustmentController {

    @Resource
    private QlzgCaseAdjustmentService caseAdjustmentService;

    @GetMapping("/list-by-subject")
    @Operation(summary = "获得一个标的的全部因素明细",
            description = "一次取回整个网格（住宅品类 212 行：53 项因素 × 对象自身 + 3 个案例）。"
                    + "🔴 返回顺序是 (case_id, factor_key) 升序，【不是】报告上的显示顺序 —— "
                    + "显示顺序由品类 param_schema 的 factor_group / factor_sort 决定，前端按那份声明重排。"
                    + "🔴 本端点【不】按 param_schema 补齐缺行、也【不】剔除孤儿行：录入页要看到的正是"
                    + "「库里实际有什么」，补齐了就看不出哪一格没填，剔除了品类改版遗留的孤儿行"
                    + "就再也没有界面能发现它（而它会凭空改掉类别合计）。"
                    + "🔴 editable 由服务端算，前端不要自己判 frozenAt != null —— "
                    + "「冻了还能不能改」的答案在标的上（名下有没有成文报告），前端手里没有这份数据")
    @Parameter(name = "subjectId", description = "标的编号", required = true, example = "900")
    @PreAuthorize("@ss.hasPermission('qlzg:subject:query')")
    public CommonResult<List<QlzgCaseAdjustmentRespVO>> getAdjustmentListBySubjectId(
            @RequestParam("subjectId") Long subjectId) {
        return success(caseAdjustmentService.getAdjustmentRespListBySubjectId(subjectId));
    }

    @PostMapping("/save-batch")
    @Operation(summary = "批量保存整个因素网格",
            description = "有则更新、无则插入，一个事务，全批校验通过才写。"
                    + "🔴 只报第一个错误（本网格的错误几乎都是同一个原因，报 212 条同样的话没有信息量）。"
                    + "🔴 内容没变的格子一律跳过，不写也不报错 —— 这不是性能优化，是冻结闸能用的前提："
                    + "整网格提交时若「提交了就算改了」，标的一旦有成文报告，任何一次保存都会撞上冻结闸，"
                    + "网格变成只读而界面看不出原因。"
                    + "🔴 只 upsert，从不删除：提交里没出现的行原样保留（评估师换掉一批可比案例是常事，"
                    + "旧行抹掉之后换回来要重填 53 格）。"
                    + "🔴 格子的身份是 (subjectId, caseId, factorKey)，【没有 id 字段】—— "
                    + "带 id 的话校验过的 factorKey 与真正被改的那一行可能不是同一格")
    @PreAuthorize("@ss.hasPermission('qlzg:subject:update')")
    public CommonResult<Integer> saveAdjustmentBatch(
            @Valid @RequestBody QlzgCaseAdjustmentSaveBatchReqVO reqVO) {
        return success(caseAdjustmentService.saveBatch(reqVO));
    }

}
