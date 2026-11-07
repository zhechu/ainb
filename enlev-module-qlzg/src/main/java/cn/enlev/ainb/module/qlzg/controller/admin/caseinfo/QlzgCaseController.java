package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo;

import cn.enlev.ainb.framework.apilog.core.annotation.ApiAccessLog;
import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.common.util.collection.CollectionUtils;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.framework.excel.core.util.ExcelUtils;
import cn.enlev.ainb.framework.ratelimiter.core.annotation.RateLimiter;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl.UserRateLimiterKeyResolver;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseEvidenceUploadRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseImportConfigRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseImportExecuteRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseImportPreviewRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseImportProgressRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCasePageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseRecallRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseSourceDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseImportColumn;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgEvidenceKindEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRecallDispositionEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseDisclosureBuilder;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseImportService;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallFacts;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallResult;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallService;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseService;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseSourceService;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static cn.enlev.ainb.framework.apilog.core.enums.OperateTypeEnum.EXPORT;
import static cn.enlev.ainb.framework.apilog.core.enums.OperateTypeEnum.IMPORT;
import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.MAX_EXPORT_ROWS;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.applyExportPaging;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.buildFilename;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.date;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.dateTime;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.yesNo;

/**
 * 可比案例 Controller —— §11.2.2 三屏 30 秒通道
 *
 * <h3>🔴 金额一律以【元】为单位进出，「≈ xxx 万元」由前端派生</h3>
 * 完整的三条理由见 {@link QlzgCaseSaveReqVO} 的类注释。这里只补一句
 * <b>为什么响应体上不给 {@code transactionPriceWan}</b>：给了就是同一个单位约定的
 * 第二份拷贝，而它漂移时不报错 —— 表现是列表页显示「380.51 万元」、
 * 详情页显示「380.5123 万元」，两个都对不上库里的数，而排查的人只会怀疑其中一个。
 *
 * <h3>🔴 {@code /export-excel} 与导入模板是<b>同一份列清单</b>，且导出走 {@code toRespVOList}</h3>
 * 导入的每一列都要能导出来核对，否则「导进去的和导出来的不是一回事」这件事没人能发现。
 * 列清单只有 {@link QlzgCaseImportColumn} 一份（模板下载、台账导出、导入解析三处共用），
 * 而<b>取数与拼名字</b>只有 {@link #toRespVOList} 一份 —— 与 {@code /page}、{@code /get}
 * 完全同一个方法。各写一份的表现是「界面上数据源有名字、导出来是一串 id」，
 * 而所长会把那一份直接发给客户。
 *
 * <p>🔴 导出的单元格<b>刻意留空而不是写「—」</b>（{@code QlzgExtColumnExporter.ABSENT_CELL}）：
 * 「—」的意思专指「这个扩展字段那会儿还不存在」，而 {@code qlzg_case} 没有 {@code ext_json}
 * （所以这个宿主的导出<b>不</b>走 {@code QlzgExtColumnExporter#write}）。更要紧的是
 * 「导出 → 改两行 → 再导入」是设计内的动作，一格「—」会让解析器报
 * 「建筑面积无法识别成数字」，而用户明明什么都没改。
 *
 * <h3>🔴 六个导入 / 导出端点的权限点<b>全是已有的</b>，没有新造 {@code :export} / {@code :import}</h3>
 * 理由不在这里、但记在这里以免下次被「补上」：{@code sys_resource} 的承载行由
 * {@code PermissionScanRunner} 按 {@code @PreAuthorize} 的权限串自动建，而它手里只有权限串、
 * 没有 {@code menu_id}；{@code GrantDecisionService#listAllowedMenuIdsInternal} 一句
 * {@code if (r.getMenuId() == null) continue;} 就把这种行挡在导航集合外，
 * 而 {@code default_effect = DENY} —— 结果是<b>所有非超管静默失去</b>导出与导入能力，
 * 全程 200 无异常。另：导入用 {@code :create} 而不是 {@code :query}，
 * 因为它<b>写库</b>，一个只能看的人不该能灌 20000 行进来。
 *
 * <h3>🔴 {@code disclosure-preview} 是屏 3 的必需件，不是一个「顺手加的预览」</h3>
 * §1.4 配套 ① 要求披露文本由<b>平台生成</b>、评估师只做确认。
 * 没有这个接口，屏 3 就只能显示一段前端自己拼的文本 —— 而前端的模板与后端的模板
 * 是两份拷贝，漂移之后评估师确认的是 A 文本、报告里进的是 B 文本，
 * R47 判「含平台生成的这段文本」时判的是 B，于是<b>确认过的那一段从来没进过报告</b>。
 * 两侧都调 {@link QlzgCaseDisclosureBuilder}，漂移在结构上不可能发生。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 可比案例")
@RestController
@RequestMapping("/qlzg/case")
@Validated
@QlzgModuleGate(QlzgModuleEnum.CASE)
public class QlzgCaseController {

    @Resource
    private QlzgCaseService caseService;

    @Resource
    private QlzgCaseSourceService caseSourceService;

    @Resource
    private QlzgCaseRecallService recallService;

    @Resource
    private QlzgCaseImportService caseImportService;

    @Resource
    private AdminUserApi adminUserApi;

    @PostMapping("/create")
    @Operation(summary = "创建可比案例",
            description = "🔴 金额单位是【元】。sourceType 留空即按 MANUAL 处理，"
                    + "传别的值一律拒绝——R47 的来源披露只对人工录入生效，"
                    + "把一条手敲的案例标成 API 会让它同时躲开 R47 与闸 G-10，而两道闸都不亮")
    @PreAuthorize("@ss.hasPermission('qlzg:case:create')")
    public CommonResult<Long> createCase(@Valid @RequestBody QlzgCaseSaveReqVO reqVO) {
        return success(caseService.createCase(reqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "更新可比案例",
            description = "🔴 语义是整行替换：入参为空的列会被写成 NULL，不是「传什么改什么」。"
                    + "六列改不了——tenant_id / source_type / source_id / entered_by / entered_at / is_verified")
    @PreAuthorize("@ss.hasPermission('qlzg:case:update')")
    public CommonResult<Boolean> updateCase(@Valid @RequestBody QlzgCaseSaveReqVO reqVO) {
        caseService.updateCase(reqVO);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除可比案例",
            description = "平台共享库的行删不了；已被某次测算的召回结果引用时也删不了（改用修改）")
    @Parameter(name = "id", description = "编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:case:delete')")
    public CommonResult<Boolean> deleteCase(@RequestParam("id") Long id) {
        caseService.deleteCase(id);
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "获得可比案例",
            description = "🔴 平台共享库的案例也取得到（这正是共享库的意义），"
                    + "但 editable 会是 false，tenantScopeDescription 给出置灰的理由")
    @Parameter(name = "id", description = "编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:case:query')")
    public CommonResult<QlzgCaseRespVO> getCase(@RequestParam("id") Long id) {
        return success(toRespVOList(List.of(caseService.validateCaseExists(id))).get(0));
    }

    @GetMapping("/page")
    @Operation(summary = "获得可比案例分页",
            description = "🔴 默认跨私有库与共享库，tenantScope 只是在两者之间再收窄，不是可见性开关："
                    + "传 PRIVATE 也看不到别的机构的私有案例。"
                    + "排序是成交日期降序 + id 降序，与召回候选集同一条口径")
    @PreAuthorize("@ss.hasPermission('qlzg:case:query')")
    public CommonResult<PageResult<QlzgCaseRespVO>> getCasePage(@Valid QlzgCasePageReqVO reqVO) {
        PageResult<QlzgCaseDO> pageResult = caseService.getCasePage(reqVO);
        return success(new PageResult<>(toRespVOList(pageResult.getList()), pageResult.getTotal()));
    }

    @GetMapping("/community-name-suggestions")
    @Operation(summary = "小区名自动补全",
            description = "🔴 补全源是本机构 + 共享库里【已出现过】的小区名，不是外部字典："
                    + "中国小区名没有权威字典，用字典补全会让评估师选中一个库里没有的写法，"
                    + "于是「同小区 +40 分」永远加不上。补全不强制，留空只丢 40 分，"
                    + "选错会让 R03 放过一个真的写错的地名")
    @Parameter(name = "keyword", description = "已输入的前缀，空则返回空列表", example = "万科")
    @PreAuthorize("@ss.hasPermission('qlzg:case:query')")
    public CommonResult<List<String>> suggestCommunityNames(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "limit", required = false) Integer limit) {
        return success(caseService.suggestCommunityNames(keyword, limit));
    }

    @PostMapping("/disclosure-preview")
    @Operation(summary = "预览 R47 的来源披露文本（§11.2.2 屏 3）",
            description = "🔴 保存之前就让评估师看到这段文本并确认，而不是等成稿时由 R47 报一个 BLOCK："
                    + "事后才告诉他「你选的案例缺披露」，他手上已经有一份写好的报告要改。"
                    + "sourceType 不是 MANUAL 时返回 null（那一类的出处走闸 G-10 的署名文本）")
    @PreAuthorize("@ss.hasPermission('qlzg:case:query')")
    public CommonResult<String> previewDisclosure(@Valid @RequestBody QlzgCaseSaveReqVO reqVO) {
        return success(caseService.buildDisclosureText(reqVO, currentNickname()));
    }

    /**
     * 🔴 屏 2 与导入向导都要它：两个入口填的是<b>同一个</b>字段
     * {@code evidenceFileId}，而 {@code CASE_EVIDENCE_REQUIRED} 与
     * {@code CASE_IMPORT_EVIDENCE_REQUIRED} 是两条不同的错误码 ——
     * 少了这个端点，两条都填不上，且界面上看不出差别（都是「保存被拒」）。
     *
     * <p>⚠️ 权限点是 {@code qlzg:case:create} 而不是 {@code :query}：它在写存储。
     * 与 {@code /import-execute} 同一个口径 —— 本控制器<b>刻意没有</b>
     * {@code :import} / {@code :export} / {@code :upload} 这些新权限串，
     * 理由写在类注释里（新权限串没有对应按钮菜单时，非超管会静默失去能力）。
     */
    @PostMapping("/upload-evidence")
    @Operation(summary = "上传一份佐证材料，返回文件编号（§11.2.2 屏 2）",
            description = "🔴 返回的 fileId 就是 QlzgCaseSaveReqVO.evidenceFileId 与"
                    + "导入向导「来源说明文件」要填的值。"
                    + "不要改用 POST /infra/file/upload：那个只返回 URL 字符串，拿不到编号；"
                    + "也不要走 presign + /infra/file/create：那条路落不下 biz_type，"
                    + "存储账单里「案例佐证」会永远是 0 且不报错。"
                    + "单份上限 10 MB（刻意小于 Spring 的 16 MB，好让报错带 qlzg 错误码）")
    @PreAuthorize("@ss.hasPermission('qlzg:case:create')")
    // 🔴 过堆入口（IoUtil.readBytes），与 /infra/file/upload 同一条理由要限流：
    //    体量由 multipart 的 16 MB 兜住，但<b>次数</b>没人管的话并发几十次就能把堆吃光。
    //    count 与 /infra/file/upload 一致（120/分钟/人）：屏 2 一次录一条案例只传一份，
    //    120 足够「连着录 100 条」，而这个端点不该被当成通用上传口用
    @RateLimiter(count = 120, time = 1, timeUnit = TimeUnit.MINUTES,
            keyResolver = UserRateLimiterKeyResolver.class)
    public CommonResult<QlzgCaseEvidenceUploadRespVO> uploadEvidence(
            @RequestParam("file") MultipartFile file) {
        return success(caseService.uploadEvidence(file));
    }

    @GetMapping("/recall-preview")
    @Operation(summary = "召回可比案例并打分排序（§11.2.1 / §11.2.4 / §11.2.5）",
            description = "🔴 入参只有 subjectId 一条路径：品类码取自项目、基准日取自项目，"
                    + "都不可覆盖——覆盖品类码等于让住宅项目召回商业案例，"
                    + "覆盖基准日会让同一批案例每次点开得分都不同（D5 破功）。"
                    + "🔴 这是预览，一个字都不写库：qlzg_case_match 由 I3 落测算时写。"
                    + "项目没有评估基准日时直接报 CASE_RECALL_BASE_DATE_REQUIRED，不回落成今天")
    @Parameter(name = "subjectId", description = "标的编号", required = true, example = "2048")
    @PreAuthorize("@ss.hasPermission('qlzg:case:query')")
    public CommonResult<QlzgCaseRecallRespVO> recallPreview(@RequestParam("subjectId") Long subjectId) {
        return success(toRecallRespVO(recallService.recallPreview(subjectId)));
    }

    // ==================== §11.2.3 Excel 批量导入 ====================

    @GetMapping("/get-import-config")
    @Operation(summary = "导入向导第一屏的配置",
            description = "🔴 返回列清单、可选的案例库类型 / 数据来源 / 佐证类型、四个上限，"
                    + "以及那段【必须】出现在第一屏的告知（notice）。前端不写死其中任何一项，"
                    + "也不改写 notice —— 它是合规要求的一部分（§1.4 配套 ①②），"
                    + "评估师在点「开始导入」之前唯一一次看到「这批案例一律未核实」的机会就是它")
    @PreAuthorize("@ss.hasPermission('qlzg:case:query')")
    public CommonResult<QlzgCaseImportConfigRespVO> getImportConfig() {
        return success(caseImportService.getImportConfig());
    }

    @GetMapping("/get-import-template")
    @Operation(summary = "下载导入模板",
            description = "🔴 表头文字【逐字】取自 QlzgCaseImportColumn，一个字符都不加："
                    + "解析侧按表头文字精确匹配，给必填列缀个「＊」会让【官方模板自己】"
                    + "报「表头缺少必需列」。「必填」靠底色与批注表达。"
                    + "第二个 sheet 是「填写说明」，它必须在数据 sheet 之后 —— 解析只看第一个 sheet")
    @Parameter(name = "caseKind", description = "案例库类型，必填。只用于校验与文件名，不改变列集合",
            required = true, example = "REAL_ESTATE_TRANSACTION")
    @PreAuthorize("@ss.hasPermission('qlzg:case:query')")
    public void getImportTemplate(@RequestParam("caseKind") String caseKind,
                                  HttpServletResponse response) throws IOException {
        caseImportService.writeTemplate(response, caseKind);
    }

    @PostMapping("/import-preview")
    @Operation(summary = "导入预检（第二屏）",
            description = "🔴 解析 + 三层校验，【一个字都不写库】。与 /import-execute 跑的是同一份代码，"
                    + "所以预检说「这一行没问题」而执行时失败，只可能来自查重与插入那两层"
                    + "（它们要读库，预检刻意不读）。"
                    + "⚠️ 最多解析 " + QlzgCaseImportService.MAX_PREVIEW_ROWS + " 行，"
                    + "rowsTruncated = true 不是错误，它说的是「后面的行没看，但口径是一样的」")
    @PreAuthorize("@ss.hasPermission('qlzg:case:query')")
    public CommonResult<QlzgCaseImportPreviewRespVO> importPreview(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "caseKind", required = false) String caseKind) {
        return success(caseImportService.preview(file, caseKind));
    }

    @PostMapping("/import-execute")
    @Operation(summary = "开始导入（第三屏）",
            description = "🔴 权限点是 qlzg:case:create 而不是 :query —— 它写库。"
                    + "≤ " + QlzgCaseImportService.ASYNC_THRESHOLD + " 行同步返回结果；"
                    + "超过则建 qlzg_task（type = IMPORT_CASE）并立刻返回 taskId，前端轮询"
                    + "（🔴 用轮询不用 SSE，§9.2 的明确要求）。"
                    + "🔴 importToken 由前端在【选中文件的那一刻】生成一次（一个 UUID 即可），"
                    + "在预检与执行两步里保持不变；每次请求都新生成的话，双击「开始导入」就是两次导入。"
                    + "⚠️ 行级失败不整批失败：200 条里错 3 条，其余 197 条照常入库")
    @PreAuthorize("@ss.hasPermission('qlzg:case:create')")
    @ApiAccessLog(operateType = IMPORT)
    public CommonResult<QlzgCaseImportExecuteRespVO> importExecute(
            @RequestParam("file") MultipartFile file,
            @RequestParam("caseKind") String caseKind,
            @RequestParam("sourceId") Long sourceId,
            @RequestParam("evidenceFileId") Long evidenceFileId,
            @RequestParam("evidenceKind") String evidenceKind,
            @RequestParam("importToken") String importToken) {
        return success(caseImportService.execute(new QlzgCaseImportService.ImportRequest(
                file, caseKind, sourceId, evidenceFileId, evidenceKind, importToken)));
    }

    @GetMapping("/import-progress")
    @Operation(summary = "轮询导入任务进度",
            description = "🔴 顺带做惰性失联回收：RUNNING 而心跳停在 2 分钟之前，就判成 FAILED 并落库。"
                    + "没有它的话，一次实例重启会让前端【永远】转圈。"
                    + "⚠️ 回收时已入库的那些行【留在库里】（导入没有事务），"
                    + "重新导入同一份文件时它们会被标为「跳过」而不是重复插入。"
                    + "🔴 result 只在终态才非空，轮询期间是 null")
    @Parameter(name = "taskId", description = "任务编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:case:query')")
    public CommonResult<QlzgCaseImportProgressRespVO> importProgress(
            @RequestParam("taskId") Long taskId) {
        return success(caseImportService.getImportProgress(taskId));
    }

    @GetMapping("/export-excel")
    @Operation(summary = "导出案例台账",
            description = "🔴 与 /page 同一份筛选条件、同一份装配代码（toRespVOList），"
                    + "且列清单与导入模板是同一份 —— 所以「导出 → 改两行 → 再导入」是安全的："
                    + "「编号」「来源类型」「是否已核实」「录入人」「录入时间」「归属」这六列"
                    + "会被解析器认识但【一律忽略】，并给一条说明为什么忽略的警告。"
                    + "🔴 导入一律新建、绝不按编号覆盖：允许覆盖的话，一个只有创建权限的人"
                    + "就能改掉别人录入的案例，而 entered_by / entered_at 是 R47 逐字引用的两列。"
                    + "全部最多 " + MAX_EXPORT_ROWS + " 条，超了在文件名与响应头上明确标出来")
    @PreAuthorize("@ss.hasPermission('qlzg:case:query')")
    @ApiAccessLog(operateType = EXPORT)
    public void exportCaseList(@Valid QlzgCasePageReqVO reqVO,
                               @RequestParam(value = "currentPage", defaultValue = "false")
                               boolean currentPage,
                               HttpServletResponse response) throws IOException {
        applyExportPaging(reqVO, currentPage);
        PageResult<QlzgCaseDO> pageResult = caseService.getCasePage(reqVO);
        List<QlzgCaseRespVO> rows = toRespVOList(pageResult.getList());
        Long total = pageResult.getTotal();
        boolean truncated = !currentPage && total != null && total > MAX_EXPORT_ROWS;
        if (truncated) {
            // 🔴 响应头必须在 ExcelUtils.write【之前】设：write 会往输出流里写字节，
            //    一旦写了响应就提交了，之后再 setHeader 一声不响地失效
            response.setHeader("X-Export-Truncated", "true");
            response.setHeader("X-Export-Max-Rows", String.valueOf(MAX_EXPORT_ROWS));
            response.setHeader("X-Export-Total", String.valueOf(total));
        }

        List<QlzgCaseImportColumn> columns = QlzgCaseImportColumn.all();
        List<List<String>> head = new ArrayList<>(columns.size());
        for (QlzgCaseImportColumn column : columns) {
            head.add(List.of(column.getHeader()));
        }
        List<List<Object>> data = new ArrayList<>(rows.size());
        for (QlzgCaseRespVO row : rows) {
            List<Object> line = new ArrayList<>(columns.size());
            for (QlzgCaseImportColumn column : columns) {
                line.add(cellOf(column, row));
            }
            data.add(line);
        }
        ExcelUtils.write(response,
                buildFilename("案例台账", currentPage, reqVO.getPageNo(), truncated),
                "案例台账", head, data);
    }

    /**
     * 一格的值。🔴 对 {@link QlzgCaseImportColumn} 做<b>穷尽</b> switch，不写 {@code default}
     *
     * <p>少一个 {@code default} 是刻意的：哪天有人往那个枚举里加一列而忘了这里，
     * 编译<b>当场</b>就红。写成 {@code default -> null} 的话，新加的那一列在台账导出里
     * 是一整列空白，而它在导入模板与解析里都正常 —— 于是「导出 → 改 → 再导入」
     * 会静默把那一列的值抹掉，且没有任何一处报错。
     *
     * <p>🔴 只读的六列取<b>描述文本</b>而不是代码（{@code sourceTypeDescription}、
     * {@code tenantScopeDescription}、{@code enteredByNickname}、是 / 否）：
     * 它们在导入时一律被忽略，所以这里唯一的读者是人。
     *
     * <p>🔴 可写的列取<b>原值</b>：它们要能被再导回来，所以日期走 ISO 文本
     * （解析器认 {@code 2026-03-15}）、金额走 {@code BigDecimal}（写出来是数字单元格，
     * 不是文本）。
     */
    private static Object cellOf(QlzgCaseImportColumn column, QlzgCaseRespVO row) {
        return switch (column) {
            // ---- 可写列：取原值，保证能再导回来 ----
            case CITY_CODE -> row.getCityCode();
            case DISTRICT_CODE -> row.getDistrictCode();
            case COMMUNITY_NAME -> row.getCommunityName();
            case ADDRESS -> row.getAddress();
            case PURPOSE -> row.getPurpose();
            case RIGHT_TYPE -> row.getRightType();
            case TRANSACTION_DATE -> date(row.getTransactionDate());
            case TRANSACTION_PRICE -> row.getTransactionPrice();
            case BUILDING_AREA -> row.getBuildingArea();
            case UNIT_PRICE -> row.getUnitPrice();
            case REAL_PRICE_RESTORED -> row.getRealPriceRestored();
            case RESTORE_REASON -> row.getRestoreReason();
            case FLOOR_INFO -> row.getFloorInfo();
            case ORIENTATION -> row.getOrientation();
            case DECORATION -> row.getDecoration();
            case BUILT_YEAR -> row.getBuiltYear();
            case STRUCTURE -> row.getStructure();
            case ORIGIN_URL -> row.getOriginUrl();
            case LNG -> locationPart(row.getLocation(), "lng");
            case LAT -> locationPart(row.getLocation(), "lat");
            case REMARK -> row.getRemark();
            // ---- 只读列：取描述文本，导入时一律忽略 ----
            case ID -> row.getId();
            case SOURCE_TYPE -> row.getSourceTypeDescription();
            case IS_VERIFIED -> yesNo(row.getIsVerified());
            case ENTERED_BY -> row.getEnteredByNickname();
            case ENTERED_AT -> dateTime(row.getEnteredAt());
            case TENANT_SCOPE -> row.getTenantScopeDescription();
        };
    }

    /**
     * 从 {@code location} 这个 {@code {lng, lat}} 里取一半
     *
     * <p>🔴 库里是一列 JSON，Excel 里是<b>两列</b>数（理由见
     * {@link QlzgCaseImportColumn#LNG} 的注释：让评估师手写一段 JSON 的话，
     * 引号与逗号有一半会是全角的）。所以这里要把它拆开。
     *
     * <p>🔴 返回的是 {@code BigDecimal} 而<b>不是字符串</b>：字符串会被写成<b>文本单元格</b>，
     * 于是这一列在一排数字里左对齐、Excel 给每一格挂一个「以文本形式存储的数字」的绿三角，
     * 而选中整列求和得到 {@code 0}。台账是要发给客户看的那份东西，
     * 同排的「建筑面积」「单价」都是数字单元格，没有理由这两列不是。
     *
     * <p>⚠️ 认 {@code Number} 而不是直接强转 {@code Double}：{@code location} 是一列 JSON，
     * 反序列化到 {@code Map<String, Object>} 时浮点数的具体类型取决于 Jackson 的配置
     * （默认 {@code Double}，开了 {@code USE_BIG_DECIMAL_FOR_FLOATS} 就是 {@code BigDecimal}）。
     * 过一遍 {@code BigDecimal.valueOf} 把两种都收成同一个类型，
     * 这一列的单元格类型就不会随配置漂。
     *
     * @return 没有坐标（或那一半是空的）时返回 {@code null} → Excel 里是空格子
     */
    private static Object locationPart(Map<String, Object> location, String key) {
        if (location == null) {
            return null;
        }
        Object value = location.get(key);
        if (!(value instanceof Number number)) {
            return null;
        }
        return number instanceof BigDecimal decimal
                ? decimal
                : BigDecimal.valueOf(number.doubleValue());
    }

    // ==================== 装配 ====================

    /**
     * 🔴 详情、分页与<b>台账导出</b>共用这一个装配方法：两份装配一定会漂，而漂移<b>不报错</b>
     *
     * <p>四个展示字段要额外查（{@code sourceName} / {@code enteredByNickname}），
     * 所以这里是<b>先批量取、再逐行拼</b>，不是在循环里逐行查 ——
     * 一页 20 行就是 40 次查询，而 §15.4 的性能验收是「1 万条量级 ≤ 800 ms」。
     *
     * <p>🔴 {@code disclosureText} 在这里生成，<b>不</b>存库：
     * 模板 I4 要搬进 {@code qlzg_phrase}（机构可调措辞），存库的话模板一改，
     * 库里躺着的就是旧版文本，而 R47 判的是<b>成稿时重新生成</b>的那一份 ——
     * 两者对不上，判据是「含」也救不了（旧文本里的坐落可能已经被这次编辑改掉了）。
     * 每次读都重新生成，报告里那段与详情页那段就永远是同一句话。
     */
    private List<QlzgCaseRespVO> toRespVOList(List<QlzgCaseDO> list) {
        if (list == null || list.isEmpty()) {
            return new ArrayList<>();
        }
        Map<Long, QlzgCaseSourceDO> sourceMap = loadSourceMap(list);
        Map<Long, AdminUserRespDTO> userMap = loadUserMap(list);

        List<QlzgCaseRespVO> result = new ArrayList<>(list.size());
        for (QlzgCaseDO row : list) {
            QlzgCaseRespVO respVO = BeanUtils.toBean(row, QlzgCaseRespVO.class);
            QlzgCaseSourceTypeEnum sourceType = QlzgCaseSourceTypeEnum.of(row.getSourceType());
            respVO.setSourceTypeDescription(
                    sourceType != null ? sourceType.getDescription() : row.getSourceType());
            QlzgEvidenceKindEnum evidenceKind = QlzgEvidenceKindEnum.of(row.getEvidenceKind());
            respVO.setEvidenceKindDescription(evidenceKind != null
                    ? evidenceKind.getDescription() : row.getEvidenceKind());
            QlzgCaseSourceDO source = row.getSourceId() != null ? sourceMap.get(row.getSourceId()) : null;
            respVO.setSourceName(source != null ? source.getSourceName() : null);

            String nickname = null;
            if (row.getEnteredBy() != null) {
                AdminUserRespDTO user = userMap.get(row.getEnteredBy());
                nickname = user != null ? user.getNickname() : null;
            }
            respVO.setEnteredByNickname(nickname);

            // 🔴 库里是 tinyint、响应体上是 Boolean，显式转一次而不是靠 BeanUtils 的类型转换：
            //    转换失败时它会把字段留成 null，而前端 {@code v-if="row.isVerified"}
            //    对 null 与 false 的反应是一样的 —— 于是「核实状态」这一栏静默显示成未核实
            respVO.setIsVerified(QlzgCaseDO.VERIFIED_YES.equals(row.getIsVerified()));
            respVO.setTenantScope(row.scope());
            respVO.setTenantScopeDescription(row.shared() ? "平台共享库" : "本机构私有库");
            respVO.setEditable(!row.shared());
            respVO.setDisclosureText(QlzgCaseDisclosureBuilder.build(row, nickname));
            result.add(respVO);
        }
        return result;
    }

    /**
     * 召回预览的装配
     *
     * <p>🔴 逐字段显式赋值，<b>不</b>用 {@code BeanUtils.toBean(result, QlzgCaseRecallRespVO.class)}：
     * 领域对象上的 {@code layers} / {@code candidates} 与 VO 上的同名属性是
     * <b>不同的类型</b>（{@code List<LayerStatus>} vs {@code List<Layer>}），
     * 而 hutool 的 {@code BeanCopier} 在集合属性上是按<b>原始类型</b>赋值的 ——
     * 泛型擦除之后两边都是 {@code List}，于是它会把这个引用直接塞过去。
     * 结果是 VO 的 {@code List<Layer>} 字段里躺着一堆 {@code LayerStatus}：
     * Jackson 照样能序列化（字段名一模一样），Swagger 文档也照样生成，
     * 而任何一处 {@code respVO.getLayers().get(0)} 的强转都会抛
     * {@code ClassCastException} —— 在<b>调用方</b>那里炸，不在装配这里。
     *
     * <p>🔴 案例展示字段一律走 {@link #toRespVOList}，这里只按名次把分数贴回去：
     * 那个方法的注释写着「详情、分页与将来的导出共用这一个装配方法，两份装配一定会漂」。
     * 召回若自己拼一份 {@code sourceName} / {@code disclosureText}，就成了第三份 ——
     * 漂移的表现是「台账里这条案例的佐证类型显示为『合同』，召回面板里同一条显示为空」，
     * 而两处代码各自看着都是对的。
     */
    private QlzgCaseRecallRespVO toRecallRespVO(QlzgCaseRecallResult result) {
        QlzgCaseRecallRespVO respVO = new QlzgCaseRecallRespVO();
        respVO.setSubjectId(result.getSubjectId());
        respVO.setSubjectName(result.getSubjectName());
        respVO.setProjectId(result.getProjectId());
        respVO.setProjectNo(result.getProjectNo());
        respVO.setProjectName(result.getProjectName());
        respVO.setCategoryCode(result.getCategoryCode());
        respVO.setCategoryName(result.getCategoryName());
        respVO.setCaseKind(result.getCaseKind());
        respVO.setCaseKindName(result.getCaseKindName());
        respVO.setBaseDate(result.getBaseDate());
        respVO.setRawCandidateCount(result.getRawCandidateCount());
        respVO.setDedupedCount(result.getDedupedCount());
        respVO.setCandidateCount(result.getCandidateCount());
        respVO.setCandidateLimit(result.getCandidateLimit());
        respVO.setTruncated(result.getTruncated());
        respVO.setTotalMax(result.getTotalMax());
        respVO.setDispositionCode(result.getDispositionCode());
        QlzgRecallDispositionEnum disposition = QlzgRecallDispositionEnum.of(result.getDispositionCode());
        respVO.setDispositionDescription(disposition != null ? disposition.getDescription() : null);
        respVO.setDispositionText(result.getDispositionText());
        respVO.setComparisonMethodAllowed(result.getComparisonMethodAllowed());
        respVO.setComparisonMethodBlockReason(result.getComparisonMethodBlockReason());
        respVO.setProcedureLimitedRequired(result.getProcedureLimitedRequired());
        respVO.setReviewRuleCode(result.getReviewRuleCode());
        respVO.setLayers(BeanUtils.toBean(result.getLayers(), QlzgCaseRecallRespVO.Layer.class));
        respVO.setMissingFacts(result.getMissingFacts());
        respVO.setCandidates(toCandidateList(result.getCandidates()));
        return respVO;
    }

    private List<QlzgCaseRecallRespVO.Candidate> toCandidateList(
            List<QlzgCaseRecallResult.ScoredCandidate> scored) {
        if (scored == null || scored.isEmpty()) {
            return new ArrayList<>();
        }
        List<QlzgCaseDO> rows = CollectionUtils.convertList(scored,
                QlzgCaseRecallResult.ScoredCandidate::getCaseRow);
        // 🔴 两个列表都是名次顺序，按下标一一对应
        List<QlzgCaseRespVO> caseVOs = toRespVOList(rows);
        List<QlzgCaseRecallRespVO.Candidate> candidates = new ArrayList<>(scored.size());
        for (int index = 0; index < scored.size(); index++) {
            QlzgCaseRecallResult.ScoredCandidate item = scored.get(index);
            QlzgCaseDO row = item.getCaseRow();
            QlzgCaseRecallRespVO.Candidate candidate = new QlzgCaseRecallRespVO.Candidate();
            candidate.setRank(item.getRank());
            candidate.setScore(item.getScore());
            candidate.setScoreDetail(item.getScoreDetail());
            candidate.setRecallLayerHits(item.getRecallLayerHits());
            candidate.setEffectiveTransactionPrice(QlzgCaseRecallFacts.effectiveTransactionPrice(row));
            candidate.setEffectiveUnitPrice(QlzgCaseRecallFacts.effectiveUnitPrice(row));
            candidate.setPriceRestored(row.getRealPriceRestored() != null);
            candidate.setDealDateDiffDays(item.getDealDateDiffDays());
            // ⚠️ 服务层保证 getReviewWarnings() 恒非 null（没有警示时是空列表），
            //    所以这里不需要判空。BeanUtils.toBean 对 null 入参返回 null，
            //    真漏了的话响应体里会少一个字段而不是报错 —— 那正是它必须非 null 的原因
            candidate.setReviewWarnings(BeanUtils.toBean(item.getReviewWarnings(),
                    QlzgCaseRecallRespVO.ReviewWarning.class));
            candidate.setCaseInfo(caseVOs.get(index));
            candidates.add(candidate);
        }
        return candidates;
    }

    /**
     * 批量取数据源名。🔴 走 {@code QlzgCaseSourceService#getCaseSourceMap}，
     * 它内部过滤的是<b>可见列表</b>（平台预置 + 本机构）——
     * 直接用 {@code caseSourceMapper.selectById} 的话平台预置行取不到，
     * 表现是「案例详情里数据源名称空白，数据源管理页里却看得见」
     */
    private Map<Long, QlzgCaseSourceDO> loadSourceMap(List<QlzgCaseDO> list) {
        Set<Long> sourceIds = new HashSet<>();
        for (QlzgCaseDO row : list) {
            if (row.getSourceId() != null) {
                sourceIds.add(row.getSourceId());
            }
        }
        return sourceIds.isEmpty() ? Map.of() : caseSourceService.getCaseSourceMap(sourceIds);
    }

    private Map<Long, AdminUserRespDTO> loadUserMap(List<QlzgCaseDO> list) {
        Set<Long> userIds = new HashSet<>();
        for (QlzgCaseDO row : list) {
            if (row.getEnteredBy() != null) {
                userIds.add(row.getEnteredBy());
            }
        }
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return CollectionUtils.convertMap(adminUserApi.getUserList(userIds), AdminUserRespDTO::getId);
    }

    /**
     * 当前登录用户的昵称，给披露预览用
     *
     * <p>🔴 取不到就传 {@code null}，让生成器兜底成「（录入人未记录）」而不是抛：
     * 屏 3 的预览不该因为一次用户查询失败就把评估师挡在保存按钮外面，
     * 而兜底文案本身就是可见的 —— 他会在预览里看到「（录入人未记录）」，
     * 那比一个报错更能说明「这里少了一个人名」。
     * 真正的入库路径上 {@code CASE_ENTER_CONTEXT_MISSING} 会硬拦，两边不矛盾：
     * 预览是给人看的，入库是要署名的。
     */
    private String currentNickname() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        if (userId == null) {
            return null;
        }
        AdminUserRespDTO user = adminUserApi.getUser(userId);
        return user != null ? user.getNickname() : null;
    }

}
