package cn.enlev.ainb.module.qlzg.controller.admin.report;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.common.util.collection.CollectionUtils;
import cn.enlev.ainb.framework.ratelimiter.core.annotation.RateLimiter;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl.UserRateLimiterKeyResolver;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportComposeRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportCreateReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldBatchSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldBatchSaveRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldMaterialAttachReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldPendingRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFinalizeReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportPhraseInsertReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportSectionRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionDiffRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVoidReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportWordFileRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportComposeService;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportFieldService;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportService;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportVersionService;
import cn.enlev.ainb.module.system.api.user.AdminUserApi;
import cn.enlev.ainb.module.system.api.user.dto.AdminUserRespDTO;
import cn.hutool.core.util.StrUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * 评估报告 Controller —— §9.3 步骤 ⑦成文 / §11.6.1 立项成文（I4-d）
 * 与 §9.4 状态机（I4-e）的 HTTP 面
 *
 * <h3>🔴 本类<b>不带任何业务判据</b>，只做三件事：接参数、调 Service、把 record 抄成 VO</h3>
 * 与 {@code QlzgTemplateController} 同一条分层纪律：
 * 端点方法体里出现关于「能不能做」的 {@code if} 就是分层错了的信号 ——
 * 这里<b>一个都没有</b>：「能不能出稿」的判据在
 * {@code QlzgReportComposeServiceImpl#requireComposable}，
 * 「这一格能不能改」的判据在 {@code QlzgReportFieldServiceImpl}，
 * 「这一条边能不能走」的判据在 {@code QlzgReportStatusEnum#canTransitionTo}
 * 与 {@code QlzgReportServiceImpl#requireTransition}。
 * 每处都已经各写了一遍，Controller 里再写一遍的话，
 * 几份判据会在某一次改动之后不一致，而<b>不一致的那一份恰好是最先被读到的那一份</b>
 * （报错来自 Controller，评估师照着它改）。
 * ⚠️ 类末尾那几个私有装配方法里的 {@code if} 是<b>判空</b>，不是判据 ——
 * 它们回答「这一格有没有值」，不回答「这件事能不能做」。
 *
 * <h3>🔴 出稿（{@code /compose}）单独立一个权限点，不并在 {@code :update} 上</h3>
 * 一个机构里最常见的分工是「让实习生填字段、由项目负责人出稿」。
 * 并在 {@code :update} 上的话这个分工表达不出来，
 * 而它会以一个看不出来的方式出错：实习生点一下出稿，
 * 一份没人复核过的正文就成了 {@code word_file_id} 指着的那一版，
 * 下载链接照发、界面上没有任何提示 —— 定稿之前它<b>长得像一份成品</b>。
 * 🔴 与 {@code qlzg:template:publish}、{@code qlzg:param:confirm}、
 * {@code qlzg:calculation:confirm} 把不可撤销动作 / HITL 闸口单独立一个动作是同一条道理。
 *
 * <h3>🔴 定稿（I4-e 起在本类）：闸 C 在 Service 里，这里只挂一个 HTTP 面</h3>
 * §9.4 的状态机在 MVP 里只交付 {@code DRAFT ──闸C──► FINALIZED ──► 导出} 这一条主干，
 * 加上 {@code 任意状态 ──► VOIDED}。三条边各挂各的闸：定稿挂<b>两组闸</b>，
 * 退回修订挂版本快照，作废挂强制理由。
 * ⚠️ 这里刻意<b>不写条数</b>：I6-a 刚往闸 B 里加过一道（数值字段必须有溯源），
 * 写死「共八道」的地方在那次改动之后整整错了一个迭代 —— 而它错在
 * <b>Swagger 上给人看的那一段</b>，编译期与测试都发现不了。
 * 要数就数 {@code QlzgReportServiceImpl#finalizeReport} 里的 {@code throw}。
 * 🔴 <b>它们刻意是三个端点而不是一个 {@code PUT /status}</b>：纪律 3 说的
 * 「状态迁移的唯一入口是 Service 层的一个方法」指的是<b>一层</b>（Controller 不许自己
 * 改 {@code status} 列），不是<b>一个方法</b> —— 三条边收进一个
 * {@code transitionStatus(id, target)} 只会把分支从接口挪进实现，
 * 代价是多出一个「传错 {@code target} 字符串就是一次静默的非法迁移」的入口。
 * 🔴 定稿入口上的两组闸<b>降级口径完全相反</b>（I5-d 起）：
 * <ul>
 * <li><b>出稿期闸 B</b>（已成文 / 成文后没再改值 / 无残留占位符 /
 *     无取不到值的格子 / 每个数值字段都有溯源）<b>三档都拦</b> —— 那是产品自己的闸，
 *     没有哪一种内控配置应该允许交付一份印着 {@code {{building_area}}}
 *     或「【缺值】total_price」的法定报告，也没有哪一种配置应该允许交付一份
 *     <b>印着一个答不出出处的数字</b>的法定报告；</li>
 * <li><b>闸 C</b>（无未闭合红标 / 规则没炸 / 无未豁免 BLOCK / OFF 有留痕）
 *     <b>只有 ENFORCE 档拦</b>，规则引擎是 {@code QlzgReviewEngine}（R01–R48），
 *     落库与豁免结转在 {@code QlzgReviewGateServiceImpl}。</li>
 * </ul>
 * ⚠️ 「无未闭合红标」那一道是<b>随 I5-d 一起降级的</b>，此前无条件跑：
 * §16 那张表把「无未确认标红、无未豁免 BLOCK」写成<b>同一道闸的两半</b>
 * （「是四道闸里唯一可降级的一道」—— 那句是 V5 原文，它数的是<b>它自己那个年代</b>的闸，
 * 不要照着它去数现在的），只降 BLOCK 那半的话 ADVISORY 档照样定不了稿，
 * 而配置页上明明写着「不拦」。
 * 🔴 而 {@code GATE_C_BLOCKED} 在 I5 之前<b>刻意没有</b>假调用点 ——
 * 引擎不在的时候跑它等于恒判「0 个 BLOCK」，而「恒判通过」比没有这道闸更坏：
 * 落地那天会看起来像「新加了一道拦截」，而不是「补上一道本来就该有的」。
 * I5-d 把它加在了它自己该在的位置上。
 *
 * <h3>⚠️ 这六个权限点<b>现在只有超管用得了</b></h3>
 * {@code PermissionScanRunner} 会按 {@code @PreAuthorize} 扫出 {@code sys_resource} 行，
 * 但那些行的 {@code menu_id} 是 {@code NULL}（它手里只有权限串），
 * 于是 {@code GrantDecisionService#listAllowedMenuIdsInternal} 一句
 * {@code if (r.getMenuId() == null) continue;} 把它挡在导航集合外，
 * 而 {@code default_effect = DENY} —— 结果是<b>所有非超管静默失去这些能力</b>，
 * 全程 HTTP 200、后端日志干净。
 * 🔴 那一段的前车之鉴是 qlzg 四个宿主的导出权限点：新造 {@code :export} 而没有按钮菜单，
 * 于是「导出成功」按钮对所有非超管消失，没人报错。
 * 🔴 按钮菜单归 <b>I4-g</b> 一起做（走 Web「Web菜单」页，<b>不手写 INSERT</b>；
 * 且同一族里<b>先建页面菜单、后建按钮</b> —— 谁先来谁当承载行的代表，
 * 而承载行不是菜单、菜单管理里看不到它，资源树又是只读的，<b>建错了没有界面能改回去</b>）：
 * {@code qlzg:report:{query,create,update,compose,finalize,void}} 六个，一个都不能漏。
 *
 * <h3>🔴 {@code :finalize} 与 {@code :void} 为什么是<b>两个</b>权限点</h3>
 * 定稿与退回修订<b>共用</b> {@code :finalize}：它们是同一条边的两个方向，
 * 「能定稿的人就能把它退回修订」——分成两个点的话，一个能签发报告的人
 * 发现自己签发错了却退不回来，只能去求人，而求人的过程本身不留痕。
 * 作废<b>单独立点</b>：它不可逆（{@code canTransitionTo} 不给 VOIDED 任何出边），
 * 且它不是「改这份报告」而是「让这份报告不再是一份报告」——
 * 与 {@code qlzg:template:publish}、{@code qlzg:param:confirm} 把不可撤销动作
 * 单独立一个动作是同一条道理。
 *
 * <h3>🔴 出稿<b>不是</b>导出：{@code /compose} 产字节并落 {@code infra_file}，
 * {@code /word-url} 只发一个读地址</h3>
 * 合并成一个端点的话「再下载一次」会<b>重新渲染一遍</b>并换掉 {@code word_file_id} ——
 * 而重新渲染的结果不保证与上一次字节相同（占位符残留在库里是一个数，
 * 但 Word 里的字体度量、poi-tl 的表格重排都可能变），
 * 于是「我刚才看的那一版」在库里就不存在了，
 * 而 30 年后翻档案的人问的正是「当时交出去的是哪一份」。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 评估报告")
@RestController
@RequestMapping("/qlzg/report")
@Validated
public class QlzgReportController {

    @Resource
    private QlzgReportService reportService;
    @Resource
    private QlzgReportFieldService reportFieldService;
    @Resource
    private QlzgReportComposeService reportComposeService;
    @Resource
    private QlzgReportVersionService reportVersionService;
    /**
     * 🔴 只为了把编号翻成人名：{@code voided_by}（见 {@link #resolveVoiders}）
     * 与版本行上的 {@code creator}（见 {@link #fillFinalizers}）。
     * 两处都是<b>一次</b>批量取，不逐行查
     */
    @Resource
    private AdminUserApi adminUserApi;

    // ==================== 报告行 ====================

    @PostMapping("/create")
    @Operation(summary = "立项成文：建一份草稿报告",
            description = "发号 → 建 qlzg_report 行 → 按模板版本【冻结】的 section_schema "
                    + "实例化章节树 → 回填四张依据表的 report_id。"
                    + "🔴 reportNo / status / mode / reviewModeEffective 四项【不收】，"
                    + "理由逐条写在 QlzgReportCreateReqVO 的类注释里；"
                    + "一句话：让调用方填这四列等于让他自己决定「这份报告算不算 M0、算不算已定稿」。"
                    + "🔴 模板必须【已发布】且 placeholder_closure_status=PASSED —— "
                    + "没过闸 B 的模板渲出来会印着 {{x}}")
    @PreAuthorize("@ss.hasPermission('qlzg:report:create')")
    public CommonResult<Long> createReport(@Valid @RequestBody QlzgReportCreateReqVO reqVO) {
        return success(reportService.createReport(reqVO.getSubjectId(), reqVO.getTemplateId(),
                reqVO.getReportType(), reqVO.getTitle()));
    }

    @GetMapping("/get")
    @Operation(summary = "获得一份报告",
            description = "🔴 reportTypeDescription / statusDescription / editable 三项由服务端算好，"
                    + "前端不要再存一份「枚举码 → 中文」的字典 —— "
                    + "I3-g-5 已经交付过一次「品类名显示成裸枚举码」的界面")
    @Parameter(name = "id", description = "报告编号", required = true, example = "3072")
    @PreAuthorize("@ss.hasPermission('qlzg:report:query')")
    public CommonResult<QlzgReportRespVO> getReport(@RequestParam("id") Long id) {
        return success(toRespVO(reportService.getReport(id)));
    }

    @GetMapping("/list-by-project")
    @Operation(summary = "获得一个项目下的全部报告",
            description = "🔴 不分页、【含】草稿与作废：作废报告仍然是档案（§9.4 纪律 2，"
                    + "「为什么作废」本身就是审计对象），过滤掉它的话界面上就查不到"
                    + "「这个标的三年前出过一份被作废的报告」这件事。"
                    + "🔴 一个项目可以有多个标的、每个标的出技术报告 + 结果报告两份，"
                    + "所以「一个项目一份报告」是错的")
    @Parameter(name = "projectId", description = "项目编号", required = true, example = "1536")
    @PreAuthorize("@ss.hasPermission('qlzg:report:query')")
    public CommonResult<List<QlzgReportRespVO>> getReportListByProject(
            @RequestParam("projectId") Long projectId) {
        return success(toRespVOList(reportService.getReportsByProject(projectId)));
    }

    // ==================== 🔴 状态机（§9.4 纪律 3：Controller 只挂 HTTP 面） ====================

    @PutMapping("/finalize")
    @Operation(summary = "定稿：DRAFT → FINALIZED，并冻结这一版",
            description = "两组闸，按「评估师当场能改」的顺序报错。"
                    + "第一组【出稿期闸 B】三档都拦，依次是："
                    + "已成文（REPORT_WORD_FILE_MISSING）→ "
                    + "成文之后没再改过值（REPORT_COMPOSE_STALE）→ "
                    + "无残留占位符（REPORT_PLACEHOLDER_REMAINING）→ "
                    + "无取不到值的格子（REPORT_VALUE_MISSING）→ "
                    + "每个数值字段都答得出出处（REPORT_NUMERIC_FIELD_UNTRACED）。"
                    + "🔴 占位符与缺值刻意分成两道：前者的两个计数认花括号，"
                    + "而【缺值】/【未映射】刻意不带花括号，两者的修法一个是改模板、一个是填值。"
                    + "🔴 溯源那道刻意排在缺值【之后】：一格还没填值的时候它必然也没有溯源，"
                    + "先报溯源的话评估师会去「挂依据」，而那一格压根没有值可挂 —— 白跑一个来回。"
                    + "第二组【闸 C】只有 ENFORCE 档拦，依次是："
                    + "无未闭合的红标（GATE_C_REDLINE）→ "
                    + "规则跑完且没炸（REVIEW_RUN_FAILED）→ "
                    + "未豁免的 BLOCK 清零（GATE_C_BLOCKED），出路是复核工作台上逐条豁免再定稿一次 → "
                    + "复核档位是 OFF 时必须留得住「谁决定不跑」（REVIEW_OFF_UNTRACED）。"
                    + "🔴 REVIEW_RUN_FAILED 刻意排在 GATE_C_BLOCKED 之前："
                    + "一次炸掉的运行可以只有 0 条 BLOCK，于是「复核炸了」会被读成「复核通过」。"
                    + "🔴 出稿期闸 B 那一整组与复核档位【无关】：ADVISORY / OFF 档下 R10 不拦人，"
                    + "而出稿期的闸是产品自己的闸，不该跟着机构的内控配置一起松掉。"
                    + "🔴 GATE_C_REDLINE 随 I5-d 一起降级（此前无条件跑）：§16 那张表把"
                    + "「无未确认标红、无未豁免 BLOCK」写成【同一道闸的两半】"
                    + "（「是四道闸里唯一可降级的一道」—— 那句是 V5 原文，数的是它自己那个年代的闸），"
                    + "只降 GATE_C_BLOCKED 不降它的话，ADVISORY 档的机构照样定不了稿，"
                    + "而配置页上明明写着「不拦」。"
                    + "🔴 三档都会落一行 qlzg_review，且那批行在抛异常之前就已提交（REQUIRES_NEW）—— "
                    + "被拦下的那一次也要留下档案，否则黄条没有数据源、工作台列不出命中的规则，"
                    + "GATE_C_BLOCKED 那条出路就不存在。"
                    + "🔴 成功后写一行 qlzg_report_version 并返回它的编号：§9.4 纪律 1 说"
                    + "定稿之后的改动走新版本，所以【冻结点是定稿】，不是退回修订那一刻。"
                    + "🔴 changeSummary 只在第 2 版起必填（REPORT_CHANGE_SUMMARY_REQUIRED）—— "
                    + "第 1 版没有「变更」，强制它只会让所有人写「初始版本」，"
                    + "而一个所有人都写同一句话的格子等于没有格子")
    @PreAuthorize("@ss.hasPermission('qlzg:report:finalize')")
    public CommonResult<Long> finalizeReport(@Valid @RequestBody QlzgReportFinalizeReqVO reqVO) {
        return success(reportService.finalizeReport(reqVO));
    }

    @PutMapping("/reopen")
    @Operation(summary = "退回修订：FINALIZED → DRAFT，version_no +1",
            description = "🔴 这一条边是 REPORT_IMMUTABLE_AFTER_FINALIZED 那句"
                    + "「要修订请新建版本」的兑现点：没有它，一份定稿报告就是死路 —— "
                    + "界面说「改不了，请新建版本」，而系统里【没有】「新建版本」这个动作。"
                    + "🔴 finalized_at 与 current_version_id 都【刻意保留】："
                    + "前者是「第一次交付」的时刻（R28 的基准），清了它第二次定稿会写一个新时刻，"
                    + "恰好丢掉「第一版交出后、第二版前补的资料」这批最需要披露的东西；"
                    + "后者是评估师要对照着改的那一版，清了界面上就没有「我刚才定稿的是哪一版」的锚点。"
                    + "🔴 这里【不】再写一行版本快照：要冻结的东西在上一次定稿时已经冻结了，"
                    + "在这里再写一行只会得到一份与上一份字节相同的快照")
    @Parameter(name = "id", description = "报告编号", required = true, example = "3072")
    @PreAuthorize("@ss.hasPermission('qlzg:report:finalize')")
    public CommonResult<Boolean> reopenForRevision(@RequestParam("id") Long id) {
        reportService.reopenForRevision(id);
        return success(true);
    }

    @PutMapping("/void")
    @Operation(summary = "作废：任意状态 → VOIDED，保留全部痕迹",
            description = "🔴 voidReason 必填且落进 qlzg_report.void_reason 这一列，不只是日志："
                    + "R04 的唯一性判据【含】作废行，所以一个报告号被作废之后就永久消耗掉了，"
                    + "而「这个号为什么作废」在 30 年尺度上只有这一格答得出来（日志会滚掉）。"
                    + "🔴 作废【不是】删除：不物理删、也不逻辑删 —— 逻辑删会让它从每一个清单里消失，"
                    + "包括「本机构今年作废了几份」这个统计。"
                    + "🔴 不可逆：VOIDED 没有任何出边，撤销作废只能直接改库，那是运维动作不是产品功能。"
                    + "🔴 重复作废返回 ILLEGAL_REPORT_TRANSITION 而不是静默成功 —— "
                    + "第二次会覆盖 voided_at / voided_by，把《资产评估法》第二十六条的"
                    + "责任锚点挪走且不留痕（updater 只说「有人改过什么」，不说改的是哪一列）")
    @PreAuthorize("@ss.hasPermission('qlzg:report:void')")
    public CommonResult<Boolean> voidReport(@Valid @RequestBody QlzgReportVoidReqVO reqVO) {
        reportService.voidReport(reqVO);
        return success(true);
    }

    // ==================== 章节与字段（作业台） ====================

    @GetMapping("/section/list")
    @Operation(summary = "获得一份报告的章节清单",
            description = "🔴 返回【平铺】清单，顺序已经是文档顺序（sort, id 升序），"
                    + "前端按 parentId 自己拼树、【不要】再排一次 —— 按 level 排会把"
                    + "「三、评估对象概况」的子节提到它前面去。"
                    + "🔴 本端点【没有】正文字段：qlzg_report_section 表里就没有正文列，"
                    + "一节的散文住在 /field/list 那些行上")
    @Parameter(name = "reportId", description = "报告编号", required = true, example = "3072")
    @PreAuthorize("@ss.hasPermission('qlzg:report:query')")
    public CommonResult<List<QlzgReportSectionRespVO>> getSectionList(
            @RequestParam("reportId") Long reportId) {
        return success(reportService.getSectionList(reportId));
    }

    @GetMapping("/field/list")
    @Operation(summary = "获得一份报告的全部字段（作业台主查询）",
            description = "🔴 rendered / label / unit 三项由服务端算好，前端【不要】自己格式化 —— "
                    + "那一格里压着三条口径（scale、unit、storesFraction 的 ×100 再补 %），"
                    + "前端另写一份的话作业台与报告正文会在小数位上分岔，"
                    + "而没有任何一条复核规则读得到那一层。"
                    + "🔴 编辑框要绑【原值】（valueNum）而不是 rendered，"
                    + "否则 1,200,000.00 会被原样提交回来。"
                    + "🔴 isMarked 与 isConfirmed 必须各画一个标记：改值会把已确认打回未确认，"
                    + "合成一个「已通过」的话评估师改完值仍会看到绿灯")
    @Parameter(name = "reportId", description = "报告编号", required = true, example = "3072")
    @PreAuthorize("@ss.hasPermission('qlzg:report:query')")
    public CommonResult<List<QlzgReportFieldRespVO>> getFieldList(
            @RequestParam("reportId") Long reportId) {
        return success(reportFieldService.getFieldList(reportId));
    }

    @GetMapping("/field/pending-list")
    @Operation(summary = "获得一份报告的【待填格】清单（作业台「按模板补齐」）",
            description = "🔴 这一份清单在库里【没有行】：qlzg_report_field.source_type 是 NOT NULL 且无默认值，"
                    + "那一列刻意把字段行的诞生点钉在「值被确定下来的那一刻」，"
                    + "所以平台不为待填格预建空行 —— 一份刚建出来的报告 field/list 返回 0 行是正确状态。"
                    + "于是「还差哪几格」只能由本端点按【冻结】的 section_schema_snapshot 在读侧派生。"
                    + "🔴 前端【不要】自己按品类当前的章节树派生：那是第二份口径，"
                    + "品类改一个字就会多/少一格，而那一格存下去之后可能反查不到节、静默存成孤儿"
                    + "（Word 照出正文、复核看不见）。"
                    + "🔴 保存时把这里的 sectionId 原样带上，走的仍是服务端那一份派生。"
                    + "⚠️ 权限点沿用 qlzg:report:query：新造一个权限串的话，"
                    + "它没有对应的按钮菜单，PermissionScanRunner 只建出 menu_id 为 NULL 的承载行，"
                    + "而 default_effect = DENY —— 所有非超管会【静默】失去这个能力")
    @Parameter(name = "reportId", description = "报告编号", required = true, example = "3072")
    @PreAuthorize("@ss.hasPermission('qlzg:report:query')")
    public CommonResult<List<QlzgReportFieldPendingRespVO>> getPendingFieldList(
            @RequestParam("reportId") Long reportId) {
        return success(reportFieldService.getPendingFieldList(reportId));
    }

    @PostMapping("/field/save")
    @Operation(summary = "写一格的值（id 空 = 新建，非空 = 改已有那一格）",
            description = "🔴 校验顺序：报告可写 → 章节归属 → 字段键合法 → 枚举认得 → 【闸 A】→ 值形状 → 写库。"
                    + "闸 A（GATE_A_NUMERIC_LEAK）排在值形状之前是刻意的：先报「AI 不许产数字」，"
                    + "评估师一次就知道这一格根本不该由 AI 填，而不是照着「值形状不对」改完再撞一次。"
                    + "🔴 isMarked 由服务端按 source_type 落定，【不收】提交 —— "
                    + "收了就等于让调用方自己决定 R16 拦不拦")
    @PreAuthorize("@ss.hasPermission('qlzg:report:update')")
    public CommonResult<Long> saveFieldValue(@Valid @RequestBody QlzgReportFieldSaveReqVO reqVO) {
        return success(reportFieldService.saveFieldValue(reqVO));
    }

    @PostMapping("/field/save-batch")
    @Operation(summary = "一次写下一整批格子（约 90 格，逐格保存实测 22 格要 7.99 秒）",
            description = "🔴 它【不是】「把 N 次校验合成一次」：每一条都走完整的 /field/save 那条校验链，"
                    + "【闸 A】一格都不跳。为性能把闸 A 挪到批量之外，等于给 90 个格子开一个数值泄漏后门 —— "
                    + "而本仓没有任何一条复核规则能抓住 AI 编出来的数字。"
                    + "🔴 要么全写、要么一格不写，所以 succeeded 只有 total 与 0 两个取值，"
                    + "前端【不要】把它渲染成「成功 61 / 失败 29」那个进度条，那个形状不存在。"
                    + "🔴 被拒的格子在 failures 清单里，【不抛错】：HTTP 200、body 的 code 也是 0，"
                    + "所以判成败要读 failures 的长度，不能看 http_code 也不能只看 code。"
                    + "⚠️ 写入阶段（建溯源行）仍会抛，那时是整体回滚 + code != 0。"
                    + "🔴 外层 reportId 会【覆盖】每条 item 里的同名列 —— "
                    + "一条批量请求跨两份报告在结构上写不出来。"
                    + "⚠️ 权限点沿用 qlzg:report:update（与逐格保存同一个动作），理由同上：新造权限串"
                    + "会让所有非超管【静默】失去这个能力")
    @PreAuthorize("@ss.hasPermission('qlzg:report:update')")
    public CommonResult<QlzgReportFieldBatchSaveRespVO> saveFieldValueBatch(
            @Valid @RequestBody QlzgReportFieldBatchSaveReqVO reqVO) {
        return success(reportFieldService.saveFieldValueBatch(reqVO));
    }

    @PostMapping("/field/insert-phrase")
    @Operation(summary = "把一条话术插进报告",
            description = "渲染 → 写行（source_type=PHRASE）→ 命中 +1，三步在同一个事务里。"
                    + "🔴 前端在调本端点【之前】要先看 GET /qlzg/phrase/render 的 warnings —— "
                    + "渲染出来的正文可能带着「本案未做实地查勘」这类限定语，"
                    + "而插入之后再发现就得手工改回来。"
                    + "🔴 顺带把这一节的 content_mode 从 STATIC 推到 PHRASE / MIXED（只往前推），"
                    + "I26 靠它决定该往话术库补什么")
    @PreAuthorize("@ss.hasPermission('qlzg:report:update')")
    public CommonResult<Long> insertPhrase(@Valid @RequestBody QlzgReportPhraseInsertReqVO reqVO) {
        return success(reportFieldService.insertPhrase(reqVO));
    }

    @PutMapping("/field/confirm")
    @Operation(summary = "确认一个红标（R16 的解除动作）",
            description = "🔴 确认人与确认时间由服务端从登录上下文取，【不收】参数 —— "
                    + "收了就等于允许「把三年前张三的确认记到这一格上」，"
                    + "而 confirmed_by 是质询现场「这段是谁放行的」唯一的答案。"
                    + "🔴 没有标红的字段不能确认（REPORT_FIELD_NOT_MARKED）：那会写出一行 "
                    + "is_confirmed=1 AND is_marked=0，在统计「评估师认真看了多少红标」时是假分子")
    @Parameter(name = "id", description = "字段行编号", required = true, example = "9216")
    @PreAuthorize("@ss.hasPermission('qlzg:report:update')")
    public CommonResult<Boolean> confirmField(@RequestParam("id") Long id) {
        reportFieldService.confirmField(id);
        return success(true);
    }

    @PostMapping("/field/attach-material")
    @Operation(summary = "给一格字段挂上「资料原文」依据（MATERIAL 类溯源）",
            description = "🔴 这是一个【单独】的动作，不并进 /field/save："
                    + "「填值」与「指出这个值出自哪份资料的哪一段」在作业台上是两个时刻，"
                    + "并进 save 的话补一次出处就要重提整格的值，而那会连带触发"
                    + "「值变了 ⇒ 已成的 Word 不作数」与「值变了 ⇒ 之前的红标确认作废」—— "
                    + "只补一个出处的动作会把已经确认过的红标打回未确认。"
                    + "🔴 三个入参全是指针，一个字的证据内容都不收："
                    + "snapshot_text / locator / snapshot_file_id 六个证据列一律由服务端现取，"
                    + "让被举证的人自己写证据，§11.8.3「弹层内容 100% 来自 qlzg_provenance」就没了前提。"
                    + "🔴 幂等：同一段资料重复挂返回已有的那一行编号，不新写。"
                    + "🔴 paragraphNo 从 1 开始，序号取自 GET /qlzg/material/paragraphs —— "
                    + "前端【不许】自己切段，切分规则全平台只有一份实现"
                    + "（两套编号都合法、都不报错，只有三年后翻档案的人会发现指错了位置）")
    @PreAuthorize("@ss.hasPermission('qlzg:report:update')")
    public CommonResult<Long> attachMaterialProvenance(
            @Valid @RequestBody QlzgReportFieldMaterialAttachReqVO reqVO) {
        return success(reportFieldService.attachMaterialProvenance(reqVO));
    }

    // ==================== 🔴 版本与红标（§11.11.3） ====================

    @GetMapping("/version/list")
    @Operation(summary = "获得一份报告的全部版本（不含快照正文）",
            description = "🔴 降序，最新在前。一份报告还没有任何版本时返回【空清单】——"
                    + "草稿报告就是这个状态，它不是错误。"
                    + "🔴 不含 snapshot_json（清单走的是显式投影，那一列被排掉了）："
                    + "版本清单页要的是「第几版、什么时候、改了什么、文件是哪个」，"
                    + "把十几版几十 KB 的快照一起捞回来是白白的传输与反序列化。"
                    + "🔴 也不含 diff_from_prev：那一列在库里恒为 null，红标一律走 /version/diff 现算。"
                    + "🔴 diffable 为 false 时界面必须写「这是第一版，没有可比的上文」，"
                    + "【不能】写「本版没有变更」——两句话在复核人眼里是完全不同的结论，"
                    + "而后者会让他签一份压根没比对过的字")
    @Parameter(name = "reportId", description = "报告编号", required = true, example = "3072")
    @PreAuthorize("@ss.hasPermission('qlzg:report:query')")
    public CommonResult<List<QlzgReportVersionRespVO>> getVersionList(
            @RequestParam("reportId") Long reportId) {
        return success(fillFinalizers(reportVersionService.getVersionList(reportId)));
    }

    @GetMapping("/version/diff")
    @Operation(summary = "获得某一版与它上一版之间的红标",
            description = "🔴 只含【变了的】行，不变的行一条都不给：一份报告几百格，"
                    + "全给就等于没给。红标的价值在复核人的注意力分配——"
                    + "40 页逐字读要 40 分钟，看红标只要 3 分钟（§11.11.3）。"
                    + "🔴 值变了发 VALUE，【段落文字】变了发 PARAGRAPH："
                    + "qlzg_report_section 没有正文列，一节的散文住在 TEXT 类字段行上，"
                    + "所以 MVP 里「段落」就是 fieldKind=TEXT 那些格的 valueStr。"
                    + "🔴 来源变了【单独】发 SOURCE，即使值一个字没动："
                    + "「值从 120 万变成 130 万」与「值没变、来源从 CALC 变成 MANUAL」"
                    + "是两件严重程度完全不同的事，后者意味着有人手改了一个本该由测算给出的数。"
                    + "🔴 comparable 为 false 时【必须】把那句 reason 原样印出来，"
                    + "不能显示成「没有变化」——I6-b 之前定稿的版本快照里没冻章节，"
                    + "拿它当「段落没有变化」报出来是一份假的红标清单。"
                    + "🔴 templateVersionChanged 为 null 表示【不知道】（那一侧的快照没冻模板版本编号），"
                    + "不是 false：版式换了会让每一段正文都可能变")
    @Parameter(name = "reportId", description = "报告编号", required = true, example = "3072")
    @Parameter(name = "versionNo", description = "要看的那一版", required = true, example = "3")
    @PreAuthorize("@ss.hasPermission('qlzg:report:query')")
    public CommonResult<QlzgReportVersionDiffRespVO> getVersionDiff(
            @RequestParam("reportId") Long reportId,
            @RequestParam("versionNo") Integer versionNo) {
        return success(reportVersionService.getVersionDiff(reportId, versionNo));
    }

    // ==================== 成文 ====================

    @PostMapping("/compose")
    @Operation(summary = "出稿：按【冻结】的模板版本渲染一份 docx",
            description = "🔴 渲染的基准永远是 qlzg_report.template_version_id，不是模板的当前版本 —— "
                    + "用当前版本会静默重排一份在制报告的版式，不报错、仍然是一份合法的 Word。"
                    + "🔴 placeholderRemaining > 0 【仍然是成功】：那些格子在纸上印的是"
                    + "「【缺值】字段键」，界面上必须照实说出来，而不是等到定稿被拦才告诉评估师哪里空着。"
                    + "🔴 本端点【不改】状态。拦交付的那道闸是定稿（I4-e）。"
                    + "🔴 reserved 非空 = 模板里有公章位，界面要说「签章功能在 I30」，"
                    + "否则评估师会以为平台把公章吃了。"
                    + "⚠️ 重新出稿会把上一版 docx 变成孤儿文件（FileApi 没有删除），"
                    + "字节仍然计在 QLZG_REPORT 名下 —— 这笔债记在 I6")
    @Parameter(name = "id", description = "报告编号", required = true, example = "3072")
    @PreAuthorize("@ss.hasPermission('qlzg:report:compose')")
    public CommonResult<QlzgReportComposeRespVO> composeReport(@RequestParam("id") Long id) {
        return success(QlzgReportComposeRespVO.of(reportComposeService.compose(id)));
    }

    @GetMapping("/word-url")
    @Operation(summary = "获得已出稿那份 docx 的读地址",
            description = "🔴 与 /compose 分开，理由见类注释最后一段：合并的话「再下载一次」"
                    + "会重新渲染并换掉 word_file_id。"
                    + "🔴 finalized=false 时界面【必须】说清这是草稿 —— 草稿与定稿在纸上长得一模一样，"
                    + "而只有库里那一列能区分它们。"
                    + "🔴 本端点计一次量（QLZG_REPORT / DOWNLOAD / OUT，meterKind=INTENT）：计量按"
                    + "「点了一下」而不是按「字节真出去了」，因为预签名地址一旦发出就收不回来")
    @Parameter(name = "id", description = "报告编号", required = true, example = "3072")
    @PreAuthorize("@ss.hasPermission('qlzg:report:query')")
    // 🔴 限流：一个预签名地址换一次对象存储的 GET，而那份 docx 是几 MB 的字节。
    //    60 次/分钟对「一个人反复下载自己刚出稿的报告」绰绰有余，
    //    而对「写个循环把全机构的报告拖下来」是一道能拦住的墙。
    //    🔴 用 UserRateLimiterKeyResolver：四个解析器里只有 DefaultRateLimiterKeyResolver
    //    把方法参数算进 Key，用它的话「换报告编号」就等于「换一个 Key」，限流静默失效
    //    （I1 已经栽过一次，见 QlzgMaterialController 的同一段注释）。
    //    ⚠️ 这里刻意【不】用 Excel 那套「不限流」的处置：那条的理由是限流器的 JSON 错误体
    //    会在前端正收 blob 的时候到达，而本端点返回的是 JSON，报错能被正常显示。
    @RateLimiter(count = 60, time = 1, timeUnit = TimeUnit.MINUTES,
            keyResolver = UserRateLimiterKeyResolver.class)
    public CommonResult<QlzgReportWordFileRespVO> getWordFileUrl(@RequestParam("id") Long id) {
        return success(QlzgReportWordFileRespVO.of(reportComposeService.getWordFileUrl(id)));
    }

    // ==================== 装配（判空，不是判据） ====================

    /**
     * 一行报告的装配。🔴 {@code report} 为 {@code null} 时返回 {@code null}，
     * 与 {@code QlzgReportRespVO#of} 同一条口径 ——
     * {@code /get} 拿一个不存在的编号要得到的是「空」，不是 500
     */
    private QlzgReportRespVO toRespVO(QlzgReportDO report) {
        QlzgReportRespVO respVO = QlzgReportRespVO.of(report);
        if (respVO != null) {
            respVO.setVoidedByName(
                    nicknameOf(resolveVoiders(List.of(report)), report.getVoidedBy()));
        }
        return respVO;
    }

    private List<QlzgReportRespVO> toRespVOList(List<QlzgReportDO> list) {
        Map<Long, AdminUserRespDTO> userMap = resolveVoiders(list);
        List<QlzgReportRespVO> result = new ArrayList<>(list.size());
        for (QlzgReportDO report : list) {
            QlzgReportRespVO respVO = QlzgReportRespVO.of(report);
            respVO.setVoidedByName(nicknameOf(userMap, report.getVoidedBy()));
            result.add(respVO);
        }
        return result;
    }

    /**
     * 一次取回本页涉及的全部作废人
     *
     * <p>🔴 一个都没作废时<b>一次查询都不发</b>（返回空 Map）：
     * 这是本端点的常态路径 —— 一个项目下十几份报告通常全是草稿或定稿，
     * 而 {@code getUserList(空集合)} 在多数实现里仍然会发一条 {@code WHERE id IN ()}
     */
    private Map<Long, AdminUserRespDTO> resolveVoiders(List<QlzgReportDO> list) {
        Set<Long> userIds = new HashSet<>();
        for (QlzgReportDO report : list) {
            if (report.getVoidedBy() != null) {
                userIds.add(report.getVoidedBy());
            }
        }
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return CollectionUtils.convertMap(adminUserApi.getUserList(userIds), AdminUserRespDTO::getId);
    }

    /**
     * 🔴 查不到就返回 {@code null}，<b>不</b>回落到「未知用户」这类占位串
     *
     * <p>与 {@code QlzgProjectController#nicknameOf} 同一条处置：占位串会让前端
     * 显示出一个看着像人名的东西，而 {@code null} 逼前端写成「已离岗（2048）」——
     * 那一格是《资产评估法》第二十六条的责任锚点，
     * 显示成「未知用户」等于把「查不到」伪装成「查过了，没有这个人」
     */
    private static String nicknameOf(Map<Long, AdminUserRespDTO> userMap, Long userId) {
        if (userId == null) {
            return null;
        }
        AdminUserRespDTO user = userMap.get(userId);
        return user == null ? null : user.getNickname();
    }

    /**
     * 给版本清单补上「这一版是谁定的」
     *
     * <p>🔴 <b>一次</b>批量取，不逐行：一份报告十几版，逐行查就是十几次
     * {@code system_users} 往返（同一条纪律见 {@link #resolveVoiders}）。
     * 一个编号都没有时<b>一次查询都不发</b> —— 那是常态：
     * 定时任务与内部调用产生的行 {@code creator} 是空的。
     *
     * <p>🔴 两个版本端点<b>刻意复用</b> {@code qlzg:report:query}，不新造一个权限串：
     * 本 Controller 类注释里那段「新权限串没有对应的按钮菜单时，
     * 承载行的 {@code menu_id} 是 NULL，于是所有非超管静默失去这个能力、全程 HTTP 200」
     * 就是前车之鉴。「看这份报告的版本」与「看这份报告」在授权语义上是同一件事，
     * 分成两个点只会多出一个谁也不知道是什么的勾。
     */
    private List<QlzgReportVersionRespVO> fillFinalizers(List<QlzgReportVersionRespVO> list) {
        Set<Long> userIds = new HashSet<>();
        for (QlzgReportVersionRespVO vo : list) {
            Long userId = parseUserId(vo.getCreator());
            if (userId != null) {
                userIds.add(userId);
            }
        }
        if (userIds.isEmpty()) {
            return list;
        }
        Map<Long, AdminUserRespDTO> userMap =
                CollectionUtils.convertMap(adminUserApi.getUserList(userIds), AdminUserRespDTO::getId);
        for (QlzgReportVersionRespVO vo : list) {
            vo.setCreatorNickname(nicknameOf(userMap, parseUserId(vo.getCreator())));
        }
        return list;
    }

    /**
     * 🔴 {@code creator} 是 {@code BaseDO} 上的 <b>String</b>
     * （{@code DefaultDBFieldHandler} 在 INSERT 时填 {@code userId.toString()}），所以要解析。
     * 空的与非数字的脏值一律跳过 —— 它换不出人名，硬解析只会让整份清单 500
     *
     * <p>⚠️ 与 {@code QlzgProvenanceController#parseUserId} 是同一段，
     * 🔴 而<b>刻意不抽</b>公共工具：三行的重复换不来任何东西，
     * 抽出去就得给「解析不出来时怎么办」定一个全仓口径，
     * 而两个调用方要的恰好不一样 —— 那边给「用户 2048」（缺的东西要<b>可见</b>），
     * 这边给 {@code null}（逼前端写成「已离岗（2048）」，理由见 {@link #nicknameOf}）
     */
    private static Long parseUserId(String creator) {
        if (StrUtil.isBlank(creator)) {
            return null;
        }
        try {
            return Long.valueOf(creator.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

}
