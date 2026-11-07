package cn.enlev.ainb.module.qlzg.controller.admin.review;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewRunRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewRunWaiveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewWorkbenchRespVO;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewQueryService;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewRunService;
import cn.enlev.ainb.module.system.api.user.AdminUserApi;
import cn.enlev.ainb.module.system.api.user.dto.AdminUserRespDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * 复核工作台 Controller —— §11.9.2.6 第 2 条那个「常驻黄条」以及点开之后的处置页
 *
 * <h3>🔴 两个写端点是「被闸 C 拦下之后」的<b>唯一</b>出路</h3>
 * ENFORCE 档下 {@code GATE_C_BLOCKED} 拦下一份报告之后，评估师只有两条路：
 * 改数据让规则不再命中，或者请技术负责人<b>逐条</b>豁免再定稿一次。
 * 第二条路能不能走通，取决于 {@code QlzgReviewGateServiceImpl} 用 REQUIRES_NEW
 * 把<b>被拦下的那一次运行也提交了</b> —— 否则这里没有任何一行可以豁免，
 * 而报错正叫他「逐条处置」。一条没有出口的巷子。
 *
 * <h3>🔴 两个读端点<b>不挂</b> {@code @PreAuthorize}，只要登录</h3>
 * 报告页那条常驻黄条是给<b>承办评估师</b>看的（他要看清「为什么定不了稿」），
 * 而 {@code qlzg:review:waive} 只授给技术负责人。给读端点挂上豁免那个权限串的话，
 * 评估师点黄条上的链接得到的是 403（而本仓 403 的 HTTP 状态码是 200），
 * 于是一条写着「3 条 BLOCK 未清零，点此处置」的黄条指向一个死胡同。
 * ⚠️ 也<b>不要</b>为它新造一个 {@code qlzg:review:query} 权限串：
 * 一个没有按钮菜单的新串会在 {@code sys_resource} 里留下一行 {@code menu_id = NULL}，
 * {@code GrantDecisionService#listAllowedMenuIdsInternal} 一句
 * {@code if (r.getMenuId() == null) continue;} 把它挡在导航集合外，
 * 而 {@code default_effect = DENY} —— 结果是<b>所有非超管静默失去这两个读接口</b>，
 * 全程 HTTP 200、后端日志干净。与 {@code /qlzg/review/config/waiver/chain}
 * 是同一条纪律（那一个同样只要登录）。
 * 🔴 「读不加权限」不构成越权：两个读端点走 {@code QlzgReviewQueryService}，
 * 而它的三个 Mapper 全都开着租户拦截，跨机构的 {@code reportId} 只会读到 null。
 *
 * <h3>🔴 没有「批量豁免」，也不会有</h3>
 * §11.9.1 纪律 4 要求每一条 BLOCK 的放行都留下<b>是谁、为什么</b>。
 * 给一个「全部放行」按钮的话，那 12 条的理由必然是同一句话（用户会复制粘贴），
 * 而一份 30 年后要拿出来质询的档案里出现 12 行逐字相同的理由，
 * 等于我方自己证明了当年<b>没有</b>逐条看过。
 * 于是这里只有一个 {@code runId} 的入参，前端也<b>不要</b>循环调它 12 次 ——
 * 那与批量按钮在档案上的形状完全一样，只是多花了用户 12 次点击。
 *
 * <h3>🔴 没有「编辑理由」端点</h3>
 * {@code waive_reason} 是「他<b>当时</b>写的原文」，与 {@code qlzg_review_waiver.reason}
 * 同一条纪律。改一个字它就不再是原文，而我方在质询现场能说的只有「这是当时的原文」。
 * 「改写理由」的形状是<b>先撤销、再重新豁免</b>，三步在库里各留一行痕迹
 * （{@code QlzgReviewRunService} 类注释第二条）。
 *
 * <h3>🔴 {@code qlzg:review:waive} 的按钮菜单归 I5-g，<b>不要</b>手写 INSERT</h3>
 * 与 {@code qlzg:review:config} 完全同一个坑：{@code PermissionScanRunner}
 * 会照注解把权限串建进 {@code sys_resource}，但<b>不会</b>给它一个 {@code menu_id}，
 * 于是 {@code GrantDecisionService#listAllowedMenuIdsInternal} 一句
 * {@code if (r.getMenuId() == null) continue;} 把承载行挡在导航集合外，
 * 而 {@code default_effect = DENY}。表现是「授权照授、接口照过、
 * 复核工作台上那个『豁免』按钮对所有非超管消失」——
 * 全程 HTTP 200，后端日志干净，而<b>技术负责人</b>正是最不该被静默拒之门外的那个人：
 * 他是这道闸唯一的放行者。
 * 🔴 建菜单必须走 Web「Web菜单」页，且同一族里<b>先建页面菜单、后建按钮</b>。
 *
 * <p>⚠️ 权限点<b>不足以</b>代替 Service 里那道「承办评估师本人不得豁免」的校验，
 * 理由见 {@code QlzgReviewRunService} 类注释第三条。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 复核工作台（BLOCK 逐条豁免）")
@RestController
@RequestMapping("/qlzg/review/run")
@Validated
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.REVIEW)
public class QlzgReviewRunController {

    @Resource
    private QlzgReviewRunService qlzgReviewRunService;
    @Resource
    private QlzgReviewQueryService qlzgReviewQueryService;
    @Resource
    private AdminUserApi adminUserApi;

    @GetMapping("/latest")
    @Operation(summary = "报告页那条常驻黄条 / 灰条的数据（只要最新一次运行的运行头）",
            description = "🔴 与 /workbench 分开是为了【调用频率】：黄条在报告页上常驻，"
                    + "每打开一次报告就读一次，而报告页正是评估师边写边改时反复刷新的那一屏；"
                    + "让它去调 /workbench 的话，每次刷新都要取回 48 行明细"
                    + "连同每一行的 hit_detail（一段任意 JSON），而它要显示的只是"
                    + "「3 条 BLOCK 未清零」这一个整数。"
                    + "🔴 返回 null（不是空对象、也不是 0 条）表示【这份报告从来没被复核过】："
                    + "一份刚建出来还没点过定稿的 DRAFT 就是这样。"
                    + "此时前端【既不】显示黄条【也不】显示灰条 —— "
                    + "一条写着「0 条问题」的黄条会被读成「查过了，没问题」，而真相是一行都没查。"
                    + "🔴 它也不要与 OFF 档那条灰条混成一个空态：OFF 档下 latest 是【非空】的"
                    + "（闸 C 照样落一行 SKIPPED 运行头），所以灰条的判据是 runStatus == SKIPPED，"
                    + "不是 latest == null。"
                    + "🔴 blockCountUnwaived 在这里是【现算】出来的（不是 0）："
                    + "豁免只改明细行、不改运行头，于是这一列必须逐次重算，"
                    + "否则技术负责人豁免完 12 条、黄条上仍写着 12")
    @Parameter(name = "reportId", description = "报告编号，即 qlzg_report.id",
            required = true, example = "4096")
    public CommonResult<QlzgReviewRespVO> getLatestReview(@RequestParam("reportId") Long reportId) {
        return success(qlzgReviewQueryService.getLatestReview(reportId));
    }

    @GetMapping("/workbench")
    @Operation(summary = "一份报告的复核工作台（整屏一次取全）",
            description = "🔴 一次返回报告上下文 + 最新一次运行的明细清单 + 历次运行头，"
                    + "刻意【不】拆成三个请求：黄条上那句「3 条 BLOCK 未清零」"
                    + "必须等于明细里 blocksFinalizeNow = true 的行数，而这些行必须属于那一次运行。"
                    + "三个请求就是三个时刻，中间插进一次定稿的话，用户看到的是"
                    + "「黄条说 3 条、清单里 5 行」，而无从判断哪一边错了。"
                    + "🔴 workbenchVisible = false 时前端要【隐藏】入口，不是置灰："
                    + "OFF 档的含义是「这个功能不在」（§11.9.2.6 第 8 条），"
                    + "一个点进去永远空白的页面比没有入口更贵 —— 那是 §11.9.2.0 理由① 那笔持续成本。"
                    + "🔴 明细行里【没有】ruleName / lawDomain / clauseRef 三列，是刻意的："
                    + "一行明细是自解释的快照，而 rule_code 是一列裸 varchar，"
                    + "正是为了让后来的一次改名 / 停用 / 删除影响不到它。"
                    + "去 join 今天的规则行，等于用一次改名静默重写一份归档 30 年的档案标题，"
                    + "而版本记录里没有任何一行说明这件事。前端要显示规则名的话，"
                    + "从 /qlzg/review/rule/list 拿一份映射，并标明「按今天的规则名显示」。"
                    + "🔴 errored = true 的行要渲染成【灰色问号】，不是绿勾也不是红叉："
                    + "那一条规则压根没求出结果，我们不知道它过没过。"
                    + "🔴 runs 是【每条规则一行】，不只是命中的那些 —— "
                    + "前端不要把 hit = false 的行静默折叠掉，"
                    + "「48 条里有 45 条没命中」与「只查了 3 条」是两件不同的事")
    @Parameter(name = "reportId", description = "报告编号，即 qlzg_report.id",
            required = true, example = "4096")
    public CommonResult<QlzgReviewWorkbenchRespVO> getWorkbench(@RequestParam("reportId") Long reportId) {
        QlzgReviewWorkbenchRespVO respVO = qlzgReviewQueryService.getWorkbench(reportId);
        // 🔴 昵称在 Controller 补，不在 Service：waived_by / triggered_by 那两列是事实，
        //    昵称是展示用的、会随人员表漂移（与本模块其余 Controller 同一条分工）
        fillNicknames(respVO);
        return success(respVO);
    }

    @PutMapping("/waive")
    @Operation(summary = "豁免一条 BLOCK 命中，让它不再拦这一份报告的定稿",
            description = "🔴 只有【命中】且【BLOCK 级】且【尚未豁免】的行能豁免，"
                    + "三种情况各有自己的报错：REVIEW_RUN_NOT_HIT / REVIEW_RUN_WAIVE_NOT_BLOCK / "
                    + "REVIEW_RUN_ALREADY_WAIVED。未命中的行在工作台上是一条绿勾，"
                    + "它上面【没有】豁免按钮；WARN / INFO 本来就不拦定稿，"
                    + "给它们写一个 waived = 1 等于在档案里记一件没发生的事。"
                    + "🔴 承办评估师本人不得豁免自己那份报告上的命中（REVIEW_RUN_WAIVE_BY_APPRAISER，"
                    + "§11.9.1 纪律 4）：权限点拦不住这件事，因为一个人可以同时是技术负责人与承办评估师。"
                    + "这道校验排在字数校验【之前】——授权在前、输入在后，"
                    + "反过来的话他要往返两次才看到那句他改不动的话。"
                    + "🔴 waived_by 由服务端从登录上下文取，本端点【不收】这个入参："
                    + "那一列是责任落点，接受入参就等于允许替别人签一个字。"
                    + "🔴 豁免之后要【再定稿一次】才生效：本端点只改明细行，"
                    + "不动报告状态，也不改 qlzg_review.passed（那是上一次运行的历史事实）。"
                    + "🔴 三列（waived / waived_by / waive_reason）在同一条 UPDATE 里写，"
                    + "而 QlzgReviewRunDO#waivedProperly() 要求三者同时非空才算豁免")
    @PreAuthorize("@ss.hasPermission('qlzg:review:waive')")
    public CommonResult<Boolean> waiveBlock(@Valid @RequestBody QlzgReviewRunWaiveReqVO reqVO) {
        qlzgReviewRunService.waiveBlock(reqVO.getRunId(), reqVO.getReason());
        return success(true);
    }

    @PutMapping("/revoke-waiver")
    @Operation(summary = "撤销一次豁免，把那条 BLOCK 重新计回闸 C",
            description = "🔴 撤销【保留】waived_by 与 waive_reason，只把 waived 置回 0："
                    + "清空那两列等于销毁一段留痕，而撤销豁免恰恰是最该留下痕迹的动作之一。"
                    + "🔴 判据是 waived = 1，不是 waivedProperly()：一行 waived = 1 而理由是空的【坏行】"
                    + "按后者判「不算豁免」，于是它在界面上显示成已豁免、闸 C 却不认，"
                    + "而撤销正是修好它的唯一手段。"
                    + "🔴 本端点【不做】承办评估师那道校验：撤销是把闸收紧，"
                    + "与「放行自己做的东西」是相反方向的动作，拦它只会挡住一次合法的自我纠正。"
                    + "🔴 报告已 FINALIZED 时照样允许撤销，且不改报告状态：那一版已经交出去了，"
                    + "撤销不会把它收回来。出路是 reopenForRevision → 改 → 重新定稿，"
                    + "而重新定稿会重跑一次闸 C、此时那条 BLOCK 已经重新计入。"
                    + "🔴 两个人同时点撤销的话，一个成功、一个收到 REVIEW_RUN_NOT_WAIVED"
                    + "（revokeWaived 的 WHERE waived = 1 就是那个 CAS）")
    @Parameter(name = "runId", description = "复核明细编号，即 qlzg_review_run.id",
            required = true, example = "9216")
    @PreAuthorize("@ss.hasPermission('qlzg:review:waive')")
    public CommonResult<Boolean> revokeWaiver(@RequestParam("runId") Long runId) {
        qlzgReviewRunService.revokeWaiver(runId);
        return success(true);
    }

    // ==================== 昵称补齐 ====================

    /**
     * 🔴 一次 {@code getUserMap} 补完三处昵称（明细的豁免人 + 最新一次与历次的触发人），
     * <b>不</b>逐行查
     *
     * <p>⚠️ 只在 {@code /workbench} 上调用：{@code /latest} 那一个端点刻意<b>不补</b>，
     * 因为黄条上没有人名的位置，而它是报告页最热的一个请求
     * （{@code QlzgReviewRespVO#triggeredByNickname} 的 Schema 把这条钉住了）。
     */
    private void fillNicknames(QlzgReviewWorkbenchRespVO respVO) {
        Set<Long> userIds = new HashSet<>();
        List<QlzgReviewRunRespVO> runs = respVO.getRuns();
        if (runs != null) {
            for (QlzgReviewRunRespVO run : runs) {
                if (run.getWaivedBy() != null) {
                    userIds.add(run.getWaivedBy());
                }
            }
        }
        if (respVO.getLatest() != null && respVO.getLatest().getTriggeredBy() != null) {
            userIds.add(respVO.getLatest().getTriggeredBy());
        }
        List<QlzgReviewRespVO> history = respVO.getHistory();
        if (history != null) {
            for (QlzgReviewRespVO review : history) {
                if (review.getTriggeredBy() != null) {
                    userIds.add(review.getTriggeredBy());
                }
            }
        }
        if (userIds.isEmpty()) {
            return;
        }
        Map<Long, AdminUserRespDTO> users = adminUserApi.getUserMap(userIds);
        if (runs != null) {
            for (QlzgReviewRunRespVO run : runs) {
                run.setWaivedByNickname(nicknameOf(users, run.getWaivedBy()));
            }
        }
        if (respVO.getLatest() != null) {
            respVO.getLatest().setTriggeredByNickname(
                    nicknameOf(users, respVO.getLatest().getTriggeredBy()));
        }
        if (history != null) {
            for (QlzgReviewRespVO review : history) {
                review.setTriggeredByNickname(nicknameOf(users, review.getTriggeredBy()));
            }
        }
    }

    /**
     * 🔴 查不到用户时返回 {@code null}，<b>不</b>回填成 {@code String.valueOf(userId)}
     *
     * <p>用户查不到只有两种可能：那一行被硬删了，或者 {@code waived_by} 被写坏了。
     * 两种都该在界面上看得出来 —— 回填成工号的话，
     * 「9001」与一个真的叫「9001」的昵称在屏幕上逐字相同，
     * 而这一屏正是发现「这行留痕的责任人已经不在人员表里」的唯一场合。
     * 与 {@code QlzgReviewConfigController#nicknameOf} 逐字同一条纪律
     */
    private String nicknameOf(Map<Long, AdminUserRespDTO> users, Long userId) {
        if (userId == null) {
            return null;
        }
        AdminUserRespDTO user = users.get(userId);
        return user != null ? user.getNickname() : null;
    }

}
