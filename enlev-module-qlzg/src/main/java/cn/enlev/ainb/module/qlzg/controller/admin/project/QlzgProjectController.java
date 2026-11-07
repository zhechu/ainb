package cn.enlev.ainb.module.qlzg.controller.admin.project;

import cn.enlev.ainb.framework.apilog.core.annotation.ApiAccessLog;
import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.common.util.collection.CollectionUtils;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.module.qlzg.controller.admin.project.vo.QlzgProjectPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.project.vo.QlzgProjectRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.project.vo.QlzgProjectSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.project.vo.QlzgProjectVoidReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.project.vo.QlzgStatutoryNoticeRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.client.QlzgClientDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgEntityTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgProjectStatusEnum;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.Column;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.client.QlzgClientService;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewNoticeText;
import cn.enlev.ainb.module.system.api.user.AdminUserApi;
import cn.enlev.ainb.module.system.api.user.dto.AdminUserRespDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.enlev.ainb.framework.apilog.core.enums.OperateTypeEnum.EXPORT;
import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PROJECT_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.MAX_EXPORT_ROWS;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.applyExportPaging;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.column;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.date;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.dateTime;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.yesNo;

/**
 * 评估项目 Controller
 *
 * <h3>🔴 没有 {@code PUT /update-status} 这样的通用状态端点</h3>
 * 状态由业务动作推进（资料确认 → MATERIAL、开始测算 → VALUING …），
 * 由各自的 Service 调 {@code QlzgProjectService#updateProjectStatus}。
 * 开一个通用端点等于把状态机交给前端 —— 而 {@code ARCHIVED} 是 30 年档案的入口，
 * {@code REVIEWING} / {@code SIGNED} 属可被整块关掉的模块（§2.6 退化形态），
 * 前端能写状态就意味着部署形态这道约束在接口层不存在。
 *
 * <h3>🔴 作废是独立端点</h3>
 * 理由见 {@link QlzgProjectVoidReqVO} 的类注释：作废是终态且不可逆，
 * 与「改几个字段」不是一个量级的动作，混在 {@code /update} 里会让
 * 「误点保存」和「决定这一单不做了」在代码里长得一样。
 *
 * <h3>🔴 {@code /export-excel} 走的是 {@code /page} 同一个装配方法</h3>
 * 导出<b>不</b>另写一份取数与拼名字的代码，而是把分页结果丢给
 * {@link #toRespVOList}：导出与列表页看到的是同一份数据、同一批名称解析。
 * 各写一份的表现是「界面上委托方有名字，导出来是一串 id」，
 * 而所长会把那一份直接发给客户 —— 那种错误没有第二次机会。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 评估项目")
@RestController
@RequestMapping("/qlzg/project")
@Validated
public class QlzgProjectController {

    @Resource
    private QlzgProjectService projectService;

    @Resource
    private QlzgClientService clientService;

    @Resource
    private QlzgCategoryService categoryService;

    @Resource
    private AdminUserApi adminUserApi;

    @Resource
    private QlzgExtColumnExporter extColumnExporter;

    /**
     * 项目台账的<b>静态列</b>。扩展字段列由 {@link QlzgExtColumnExporter} 按
     * {@code qlzg_field_def.sort} 追加在这些之后，逐机构不同。
     *
     * <p>🔴 布尔一律走 {@code yesNo}、日期一律走 {@code date} / {@code dateTime}：
     * 静态列<b>不</b>经过导出器的 {@code renderCell}，那一个会把空值渲染成「—」，
     * 而「—」专指「这个扩展字段当时还不存在」。共用一个记号的话，
     * {@code isStatutory} 为 null 与为 false 在 R02 / G-02 那条线上就分不出来了 ——
     * null 是「立项时没问」、false 是「问过、不是」。
     *
     * <p>🔴 {@code feeAmount} 原样交出去（{@code BigDecimal} 是 {@code Number}），
     * 转成字符串之后 Excel 里的「按收费排序」就变成按字典序排（{@code "9000" > "18000"}），
     * 而所长导出就是为了排序和求和。
     *
     * <p>⚠️ 刻意<b>不含</b> {@code clientId} / {@code categoryCode} / {@code ownerUserId} /
     * {@code appraiserUserIds} / {@code contractFileId} / {@code ownerDeptId} / {@code voidedBy}：
     * 台账是给人看的，一列裸 id 对读表的人没有信息量，而对应的名字列都在。
     * 要按 id 对账走接口，不走 Excel。
     */
    private static final List<Column<QlzgProjectRespVO>> EXPORT_COLUMNS = List.of(
            column("项目编号", QlzgProjectRespVO::getProjectNo),
            column("项目名称", QlzgProjectRespVO::getProjectName),
            column("委托方", QlzgProjectRespVO::getClientName),
            column("品类", QlzgProjectRespVO::getCategoryName),
            column("评估目的", QlzgProjectRespVO::getPurpose),
            column("价值类型", QlzgProjectRespVO::getValueType),
            column("评估基准日", vo -> date(vo.getBaseDate())),
            column("报告日", vo -> date(vo.getReportDate())),
            column("项目状态", QlzgProjectRespVO::getStatusDescription),
            column("是否法定评估", vo -> yesNo(vo.getIsStatutory())),
            column("是否证券业务", vo -> yesNo(vo.getIsSecuritiesBusiness())),
            column("是否涉国资", vo -> yesNo(vo.getIsStateOwned())),
            column("程序是否受限", vo -> yesNo(vo.getProcedureLimited())),
            column("受限说明", QlzgProjectRespVO::getProcedureLimitReason),
            column("评估收费", QlzgProjectRespVO::getFeeAmount),
            column("项目负责人", QlzgProjectRespVO::getOwnerUserName),
            column("承办评估专业人员", vo -> renderAppraisers(vo.getAppraiserUsers())),
            column("复核档位", QlzgProjectRespVO::getReviewMode),
            column("作废理由", QlzgProjectRespVO::getVoidReason),
            column("作废时刻", vo -> dateTime(vo.getVoidedAt())),
            column("作废人", QlzgProjectRespVO::getVoidedByName),
            column("创建时间", vo -> dateTime(vo.getCreateTime()))
    );

    @PostMapping("/create")
    @Operation(summary = "立项",
            description = "🔴 项目编号由服务端发号器生成，不接受前端传入；初始状态恒为 INIT")
    @PreAuthorize("@ss.hasPermission('qlzg:project:create')")
    public CommonResult<Long> createProject(@Valid @RequestBody QlzgProjectSaveReqVO reqVO) {
        return success(projectService.createProject(reqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "更新项目",
            description = "🔴 不写项目编号与状态；已作废的项目抛 PROJECT_VOIDED；"
                    + "项目下已有标的或资料时不允许改品类")
    @PreAuthorize("@ss.hasPermission('qlzg:project:update')")
    public CommonResult<Boolean> updateProject(@Valid @RequestBody QlzgProjectSaveReqVO reqVO) {
        projectService.updateProject(reqVO);
        return success(true);
    }

    @PutMapping("/void")
    @Operation(summary = "作废项目",
            description = "🔴 终态且不可逆：作废后任何改动都抛 PROJECT_VOIDED，重复作废也是抛错而不是覆盖")
    @PreAuthorize("@ss.hasPermission('qlzg:project:update')")
    public CommonResult<Boolean> voidProject(@Valid @RequestBody QlzgProjectVoidReqVO reqVO) {
        projectService.voidProject(reqVO);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除项目",
            description = "🔴 只允许删空壳：项目下挂了标的或资料时抛 PROJECT_NOT_EMPTY_FOR_DELETE，"
                    + "请改用作废——删除是逻辑删除，资料行与它们的存储字节会留在库里但再没有入口能看到")
    @Parameter(name = "id", description = "编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:project:delete')")
    public CommonResult<Boolean> deleteProject(@RequestParam("id") Long id) {
        projectService.deleteProject(id);
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "获得项目")
    @Parameter(name = "id", description = "编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:project:query')")
    public CommonResult<QlzgProjectRespVO> getProject(@RequestParam("id") Long id) {
        QlzgProjectDO project = projectService.getProject(id);
        if (project == null) {
            throw exception(PROJECT_NOT_EXISTS);
        }
        return success(toRespVOList(List.of(project)).get(0));
    }

    /**
     * 法定评估业务的告知（D17 ⑦）
     *
     * <p>🔴 权限点是<b>三个已有的</b>，不新造 {@code qlzg:project:notice}：
     * 读它的人正是要建 / 要改项目的那个人，一个只挂在本端点上的新权限串
     * 会让 {@code PermissionScanRunner} 建出一条 {@code menu_id = NULL} 的承载行，
     * 而 {@code GrantDecisionService} 一句 {@code if (r.getMenuId() == null) continue;}
     * 会把它挡在导航集合外 —— 表现是<b>所有非超管静默拿不到告知文案</b>，
     * 全程 200 无异常（{@code ErrorCodeConstants} 里 {@code :export} 那一条的教训同源）
     *
     * <p>⚠️ {@code projectId} 可空 = 新建；非空 = 编辑。
     * 编辑一个<b>已经</b>声明为法定的项目时返回 {@code required = false}：
     * 知情确认在 {@code is_statutory} 从 0 变成 1 的那一刻已经写过了，
     * 此后每改一次委托方就要再勾一次，只会把勾选框训练成条件反射
     */
    @GetMapping("/statutory-notice")
    @Operation(summary = "获得「声明为法定评估业务」的告知",
            description = "🔴 required=false 时前端【不该】渲染警示区与勾选框。"
                    + "noticeText 由后端下发，前端逐字渲染（pre-wrap），不得改写 —— "
                    + "它要与落库的 ack_text 逐字相等，见 QlzgReviewNoticeText 的类注释")
    @Parameter(name = "projectId", description = "项目编号；留空表示新建", example = "1024")
    @PreAuthorize("@ss.hasAnyPermissions('qlzg:project:create', 'qlzg:project:update', "
            + "'qlzg:project:query')")
    public CommonResult<QlzgStatutoryNoticeRespVO> getStatutoryNotice(
            @RequestParam(value = "projectId", required = false) Long projectId) {
        boolean required = projectService.isStatutoryAckRequired(projectId);
        QlzgStatutoryNoticeRespVO respVO = new QlzgStatutoryNoticeRespVO();
        respVO.setRequired(required);
        // 🔴 文案取值点只有这一处，且只在 required 时给：
        //    不 required 却发一段文案下去，前端多渲染一块没人要看的红框，
        //    而用户会学会「这块东西可以无视」—— 那正是它真需要被看的时候的预演
        respVO.setNoticeText(required ? QlzgReviewNoticeText.DEGRADED_STATUTORY_ACK_TEXT : null);
        return success(respVO);
    }

    @GetMapping("/page")
    @Operation(summary = "获得项目分页")
    @PreAuthorize("@ss.hasPermission('qlzg:project:query')")
    public CommonResult<PageResult<QlzgProjectRespVO>> getProjectPage(@Valid QlzgProjectPageReqVO reqVO) {
        PageResult<QlzgProjectDO> pageResult = projectService.getProjectPage(reqVO);
        return success(new PageResult<>(toRespVOList(pageResult.getList()), pageResult.getTotal()));
    }

    @GetMapping("/export-excel")
    @Operation(summary = "导出项目台账",
            description = "🔴 与 /page 同一份筛选条件、同一份装配代码，所以「界面上筛出来的」"
                    + "与「导出来的」一定是同一批行。支持导当前页或全部；全部最多 "
                    + MAX_EXPORT_ROWS + " 条，超了会在文件名与响应头上明确标出来，而不是静默截断。"
                    + "⚠️ 扩展字段列由 qlzg_field_def 决定，逐机构不同（A 所 12 列、B 所 18 列），"
                    + "所以文件名里带机构与导出时刻")
    @PreAuthorize("@ss.hasPermission('qlzg:project:query')")
    @ApiAccessLog(operateType = EXPORT)
    public void exportProjectList(@Valid QlzgProjectPageReqVO reqVO,
                                  @RequestParam(value = "currentPage", defaultValue = "false")
                                  boolean currentPage,
                                  HttpServletResponse response) throws IOException {
        applyExportPaging(reqVO, currentPage);
        PageResult<QlzgProjectDO> pageResult = projectService.getProjectPage(reqVO);
        extColumnExporter.write(response, "项目台账",
                QlzgEntityTypeEnum.PROJECT.getType(), EXPORT_COLUMNS,
                toRespVOList(pageResult.getList()), pageResult.getTotal(),
                currentPage, reqVO.getPageNo(), QlzgProjectRespVO::getExt);
    }

    /**
     * 批量装配 RespVO：一次 {@code IN} 查询解决全部名称，不逐行查
     *
     * <p>🔴 详情页也走这个方法（{@code List.of(project)}）而不是单行版本：
     * 两份装配代码一定会漂移，而漂移的表现是「列表页有委托方名称、详情页没有」——
     * 那种不一致没人会当成 bug 报，只会被当成产品做得糙。
     *
     * <p>🔴 品类的解析刻意<b>先去重再逐个查</b>，不用 {@code IN}：
     * {@code qlzg_category.category_code} 的全局唯一键<b>不含 tenant_id</b>，
     * 而可见性判据是 {@code tenant_id IN (0, 当前租户)}（平台预置 + 机构自建），
     * 这条判据封在 {@code QlzgCategoryService#getVisibleCategory} 里。
     * 绕开它自己拼 {@code IN} 就等于把「哪些品类对当前机构可见」这条规则抄第二遍 ——
     * 而一页 20 行的品类通常只有 1–3 个不同值，去重之后这点查询次数不构成性能问题。
     */
    private List<QlzgProjectRespVO> toRespVOList(List<QlzgProjectDO> list) {
        if (list == null || list.isEmpty()) {
            return new ArrayList<>();
        }
        Map<Long, QlzgClientDO> clientMap = clientService.getClientMap(
                CollectionUtils.convertSet(list, QlzgProjectDO::getClientId));
        Map<String, String> categoryNameMap = resolveCategoryNames(list);
        Map<Long, AdminUserRespDTO> userMap = resolveUsers(list);

        List<QlzgProjectRespVO> result = new ArrayList<>(list.size());
        for (QlzgProjectDO project : list) {
            // 🔴 这里能用 BeanUtils.toBean 是因为 QlzgProjectDO 与 RespVO 的同名字段
            //    类型<b>完全一致</b>（含 List<Long> appraiserUserIds）。
            //    ⚠️ 别把它当成通用做法：hutool 的 BeanUtil 在类型不匹配时不是跳过而是<b>尝试转换</b>，
            //    把一个 String 的 JSON 列拷进一个 List 字段会按逗号切碎
            //    （样板见 QlzgCategoryController#toRespVO 的注释，那里就必须逐字段装配）。
            //    🔴 扩展字段是<b>唯一一处刻意不同名</b>的：DO 叫 extJson、VO 叫 ext，
            //    所以下面显式装配。同名的话这里会把<b>未经校验</b>的原始 Map 直接搬过去，
            //    而两边都是 Map<String, Object>，连类型转换都不做，一声不响
            QlzgProjectRespVO respVO = BeanUtils.toBean(project, QlzgProjectRespVO.class);
            QlzgClientDO client = clientMap.get(project.getClientId());
            respVO.setClientName(client != null ? client.getClientName() : null);
            respVO.setCategoryName(categoryNameMap.get(project.getCategoryCode()));
            QlzgProjectStatusEnum statusEnum = QlzgProjectStatusEnum.of(project.getStatus());
            respVO.setStatusDescription(statusEnum != null ? statusEnum.getDescription() : project.getStatus());
            respVO.setOwnerUserName(nicknameOf(userMap, project.getOwnerUserId()));
            respVO.setVoidedByName(nicknameOf(userMap, project.getVoidedBy()));
            respVO.setAppraiserUsers(toAppraisers(project.getAppraiserUserIds(), userMap));
            // 🔴 库里是 NULL 时补成 {}：前端按字段定义清单渲染扩展字段区块，
            //    拿到 null 要么整块不显示、要么每一处取值都得先判空 —— 两者都不报错
            respVO.setExt(project.getExtJson() != null ? project.getExtJson() : Map.of());
            result.add(respVO);
        }
        return result;
    }

    private Map<String, String> resolveCategoryNames(List<QlzgProjectDO> list) {
        Set<String> codes = new HashSet<>();
        for (QlzgProjectDO project : list) {
            if (project.getCategoryCode() != null) {
                codes.add(project.getCategoryCode());
            }
        }
        Map<String, String> result = new HashMap<>();
        for (String code : codes) {
            // 🔴 getVisibleCategory 查不到会抛 CATEGORY_NOT_EXISTS。这里<b>要</b>它抛：
            //    项目引用了一个当前机构看不见的品类，说明品类被删了或可见域变了，
            //    静默返回 null 会让列表页显示一个空品类名，而用户以为是自己看错了
            QlzgCategoryDO category = categoryService.getVisibleCategory(code);
            result.put(code, category.getCategoryName());
        }
        return result;
    }

    /**
     * 一次取回本页涉及的全部用户：负责人 + 承办人 + 作废人
     *
     * <p>🔴 三类人合成一次查询。分开查是三次往返，而它们查的是同一张表。
     */
    private Map<Long, AdminUserRespDTO> resolveUsers(List<QlzgProjectDO> list) {
        Set<Long> userIds = new HashSet<>();
        for (QlzgProjectDO project : list) {
            if (project.getOwnerUserId() != null) {
                userIds.add(project.getOwnerUserId());
            }
            if (project.getVoidedBy() != null) {
                userIds.add(project.getVoidedBy());
            }
            if (project.getAppraiserUserIds() != null) {
                project.getAppraiserUserIds().stream().filter(Objects::nonNull).forEach(userIds::add);
            }
        }
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return CollectionUtils.convertMap(adminUserApi.getUserList(userIds), AdminUserRespDTO::getId);
    }

    /**
     * 🔴 按 {@code appraiserUserIds} 的<b>原顺序</b>装配，顺序即报告署名顺序
     *
     * <p>查不到的用户仍然占一个位置（{@code nickname = null}），不跳过 ——
     * 跳过会让「第二署名离职了」表现为「署名顺序整体上移一位」，
     * 而报告上少一个人是不会报错的。
     */
    private List<QlzgProjectRespVO.Appraiser> toAppraisers(List<Long> appraiserUserIds,
                                                          Map<Long, AdminUserRespDTO> userMap) {
        if (appraiserUserIds == null || appraiserUserIds.isEmpty()) {
            return List.of();
        }
        List<QlzgProjectRespVO.Appraiser> result = new ArrayList<>(appraiserUserIds.size());
        for (Long userId : appraiserUserIds) {
            QlzgProjectRespVO.Appraiser appraiser = new QlzgProjectRespVO.Appraiser();
            appraiser.setUserId(userId);
            appraiser.setNickname(nicknameOf(userMap, userId));
            result.add(appraiser);
        }
        return result;
    }

    private String nicknameOf(Map<Long, AdminUserRespDTO> userMap, Long userId) {
        if (userId == null) {
            return null;
        }
        AdminUserRespDTO user = userMap.get(userId);
        return user != null ? user.getNickname() : null;
    }

    /**
     * 导出用的承办人渲染：有序姓名串，查不到的人<b>占位</b>成「已离岗（编号）」
     *
     * <p>🔴 顺序必须跟着 {@code appraiserUsers} 走 —— 那个列表的顺序就是报告署名顺序
     * （见 {@link QlzgProjectRespVO} 的类注释）。导出的这一格是<b>唯一</b>能在纸质台账上
     * 看到署名顺序的地方，排错了的表现是「第二署名和第三署名换了个位置」，
     * 而这个错不会报错。
     *
     * <p>🔴 查不到的人不跳过：跳过会让「第二署名离职了」表现成「署名整体上移一位」，
     * 与 {@link #toAppraisers} 是同一条约定。占位文字与
     * {@link QlzgProjectRespVO.Appraiser#getNickname()} 上写给前端的那一句保持一致 ——
     * 两端各写一份措辞的话，同一份数据在界面上和 Excel 里会不一样，而没人会当成 bug 报。
     *
     * <p>⚠️ 分隔符用「、」不用逗号：姓名里不会有顿号，而这一格是要给人读的，
     * 读的人不会拿它再拆回数组。
     */
    private static String renderAppraisers(List<QlzgProjectRespVO.Appraiser> appraisers) {
        if (appraisers == null || appraisers.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (QlzgProjectRespVO.Appraiser appraiser : appraisers) {
            if (sb.length() > 0) {
                sb.append('、');
            }
            sb.append(appraiser.getNickname() != null
                    ? appraiser.getNickname() : "已离岗（" + appraiser.getUserId() + "）");
        }
        return sb.toString();
    }

}
