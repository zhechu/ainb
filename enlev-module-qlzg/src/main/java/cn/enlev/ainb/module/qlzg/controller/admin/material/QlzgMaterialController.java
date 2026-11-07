package cn.enlev.ainb.module.qlzg.controller.admin.material;

import cn.enlev.ainb.framework.apilog.core.annotation.ApiAccessLog;
import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.common.util.collection.CollectionUtils;
import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.framework.ratelimiter.core.annotation.RateLimiter;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl.UserRateLimiterKeyResolver;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialBatchRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialCheckDigestReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialCheckDigestRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialClassifyReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialConfirmReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialConfirmRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialMissingRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialParagraphRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialPrepareReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialPrepareRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialReadUrlRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialTextRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialUpdateExtReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgEntityTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgExtractStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgMaterialCategoryEnum;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.Column;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgMaterialChecklistItem;
import cn.enlev.ainb.module.qlzg.service.material.QlzgMaterialService;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import cn.hutool.core.util.StrUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static cn.enlev.ainb.framework.apilog.core.enums.OperateTypeEnum.EXPORT;
import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.MAX_EXPORT_ROWS;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.applyExportPaging;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.column;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.dateTime;

/**
 * 评估资料 Controller
 *
 * <h3>🔴 一个拖拽区，不分「整包上传」与「单个上传」两个入口（三轮要求 2）</h3>
 * 两个入口的代价不是多一个按钮，是<b>多一条代码路径</b>：
 * 「整包」会走批次号 + 时间线 + 缺件检测，「单个」迟早被写成「不带批次号」——
 * 于是资料面板的时间线上少一批，而 {@code upload_batch_no} 为 NULL 的行
 * 在按批次分组的 SQL 里被归进一个「空批次」，既不报错也没人看。
 * 现在整包与单个走<b>同一条</b> {@code prepare → 直传/中转 → confirm} 路径，
 * 差别只是 {@code prepare} 的 {@code files} 数组长度是 20 还是 1。
 *
 * <p>🔴 同理，「从本地目录整包扫进来」（{@code LocalBridge/directory-scan} 及其
 * {@code webkitdirectory} 的 Web 降级版）也只改变前端<b>怎么凑出那个数组</b>，
 * 后端看到的仍然是同一个 {@code prepare} 请求。
 *
 * <h3>🔴 {@code upload_batch_no} 由服务端发出，没有任何端点接受它</h3>
 * 它是「委托方补了几次料」这件事的<b>证据</b>，而证据的编号不能由被取证的一方指定。
 * 接受前端传入的表现是：客户端重发一次 prepare 就复用同一个批次号，
 * 两批 20 份在时间线上合成一批 40 份 —— 而 {@code idx_project_batch} <b>不是唯一键</b>，
 * 数据库不会拦，缺件检测的计数照常，两边都不报错。
 * 定稿披露块（R28）正是靠 {@code create_time > finalized_at} 与批次号一起说话，
 * 批次号一旦可伪造，披露块就变成一段无法核对的文字。
 *
 * <h3>🔴 prepare 返回的是<b>逐文件</b>令牌，不是一个批次令牌</h3>
 * 一批 20 份里有 1 份直传失败（签名过期、桶策略变了、用户网断了），
 * 按批确认只能整批作废、20 份全重传；按份确认则那 1 份单独列出、单独重试，
 * 另外 19 份已经落库、已经在抽正文了（§13.7.5 第 2 条）。
 * {@code batchToken} 只用来在 Redis 里把这一批的进度攒起来，<b>不</b>用来消费。
 *
 * <h3>🔴 前端的三分支契约（照着 {@code QlzgMaterialPrepareRespVO.Item} 判）</h3>
 * <ol>
 *   <li>{@code reuseToken != null} —— <b>秒传命中</b>：这份字节库里已经有了，
 *       <b>不要上传</b>，直接拿 {@code reuseToken} 调 {@code /confirm}；</li>
 *   <li>{@code uploadUrl != null} —— <b>直传</b>（S3）：浏览器 {@code PUT} 字节到这个地址，
 *       成功后拿 {@code uploadToken} 调 {@code /confirm}；</li>
 *   <li>{@code uploadUrl == null} —— <b>中转</b>（DB / LOCAL / FTP / SFTP，私有化部署的常态）：
 *       拿 {@code uploadToken} + 字节一起 {@code POST} 到 {@code /upload-relay}，
 *       它的响应<b>就是</b> confirm 的响应，<b>不要再调一次 {@code /confirm}</b>。</li>
 * </ol>
 * 🔴 第 3 条最容易写错：中转路径上服务端已经落库了，前端再补一次 confirm
 * 会拿一个<b>已被消费</b>的令牌去撞 {@code MATERIAL_TOKEN_INVALID} ——
 * 用户看到的是「20 份传完了、弹出 20 个错误」，而资料其实都进来了。
 *
 * <h3>🔴 这里<b>没有</b> {@code PUT /update}</h3>
 * 一行 {@code qlzg_material} 是<b>证据记录</b>，不是可以随手改的业务数据。
 * 可变的只有三样：归类（{@code /classify}，那是「人对这份文件是什么的判断」，
 * 判断本来就会修正）、机构自定义的扩展字段（{@code /update-ext}，
 * 它<b>按定义</b>不参与任何判定与溯源，见 {@code QlzgClientDO#extJson}）与删除（{@code /delete}）。
 * 若开一个能改 {@code fileName} / {@code sha256} / {@code fileId} 的 update，
 * 归档清单（I6）与 {@code qlzg_provenance} 指的就是一个<b>已经不在</b>的文件，
 * 而这两处都不会报错 —— 溯源面板照常显示「不动产权证.pdf 第 12 段」，
 * 点开是另一份文件。要更正内容，正确的动作是删掉重传，得到一个<b>新的</b>资料编号。
 *
 * <h3>🔴 限流阈值的口径：{@code count} 是「一个用户一分钟能调多少次」</h3>
 * 四个解析器里只有 {@code DefaultRateLimiterKeyResolver} 把方法参数算进 Key，
 * 这里全部用 {@link UserRateLimiterKeyResolver} —— 因为这几个端点的参数
 * 是文件名、一次性令牌、{@code MultipartFile}，<b>每请求都不同</b>，
 * 折进 Key 的话桶数等于请求数，限流永远不触发且不报错。
 *
 * <p>阈值怎么定的：{@code QlzgMaterialPrepareReqVO.files} 的上限是 500，
 * 所以「一次合法的拖拽」= 1 次 prepare + 最多 500 次 confirm
 * （LOCAL 存储下还要 + 最多 500 次 upload-relay）。
 * confirm / upload-relay 的阈值必须<b>明显高于 500</b>，否则一次正常的整包上传会把自己限死 ——
 * 表现是「传到第 300 份开始报 429」，而用户完全不知道自己踩了限流。
 *
 * <p>⚠️ {@code /upload-relay} 真正的堆保护<b>不是</b>这个次数，
 * 是 {@code spring.servlet.multipart.max-file-size}（16 MB）—— 它由 Spring 在进入方法之前兜住。
 * 要收紧这条路，收 multipart 上限，不要收次数：次数收到 100 只会让整包上传失败，
 * 而堆该炸还是炸（100 × 16 MB 一样进堆）。
 *
 * <p>⚠️ {@code /prepare} 的 60 是<b>请求</b>上限，不是「能签多少个地址」：
 * 预签名是一次本地 HMAC，不出网，真正的成本是 N 次 Redis 写
 * （每个文件一个待确认令牌 + 一个批次会话 + 一次发号预留）。
 * 60 次/分钟对着「一个人一分钟能拖几次」是极宽松的。
 *
 * <p>🔴 纯读取端点（{@code /page}、{@code /get}、{@code /batch-list}、{@code /text}、
 * {@code /missing-items}、{@code /check-digest}、{@code /export-excel}）<b>不限流</b>，
 * 与项目 / 标的 Controller 一致。
 * 唯一例外是 {@code /read-url}：它每次调用都会<b>记一条下行计量</b>，
 * 不限流的话一个循环脚本能把机构的流量账单刷穿，而那是真金白银。
 *
 * <p>⚠️ {@code /export-excel} 在这一份名单里是<b>最需要盯的一个</b>：它是唯一一个会把
 * 「一整页放大到 2 万行」的读取。它的界由 {@code QlzgExtColumnExporter#MAX_EXPORT_ROWS}
 * 给出（与 {@code UserController} 同值），而<b>并发</b>没有界 —— 与 {@code UserController}
 * 保持一致，不给它单独加限流。理由不是「没想到」：限流超限时全局异常处理器会往响应里写
 * 一段 JSON，而前端此刻正在按 {@code blob} 收文件，收到的是<b>一个扩展名为 xlsx、
 * 打开是乱码的文件</b>，比一个明确的报错更难懂。要收并发就得先让前端能认这个错，
 * 那是另一件事。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 评估资料")
@RestController
@RequestMapping("/qlzg/material")
@Validated
public class QlzgMaterialController {

    @Resource
    private QlzgMaterialService materialService;

    @Resource
    private QlzgProjectService projectService;

    @Resource
    private QlzgSubjectService subjectService;

    @Resource
    private QlzgCategoryService categoryService;

    @Resource
    private QlzgExtColumnExporter extColumnExporter;

    /**
     * 资料台账的<b>静态列</b>，扩展字段列由导出器追加在其后。
     *
     * <p>⚠️ 刻意<b>不含</b> {@code sha256} / {@code mimeType} / {@code fileId} /
     * {@code projectId} / {@code subjectId} / {@code checklistItemCode} /
     * {@code classifyConfidence} / {@code classifySource} / {@code extractTerminal}：
     * 前四个是机器对账用的、人读不出来（要按 sha256 查重走 {@code /check-digest}），
     * 后几个是界面状态而非台账事实 —— {@code extractTerminal} 尤其不该出现在纸面上，
     * 它是 {@code extractStatus} 的投影，两列并存会让人以为它们是两件事。
     *
     * <p>🔴 {@code textContent} 不在这里，也<b>永远不该</b>在：那一列是 {@code mediumtext}
     * （一份 PDF 抽出来几十万字），DO 上标了 {@code select = false}，
     * 常规查询根本拿不到它。2 万行 × 几十万字进堆是必然的 OOM，
     * 而 OOM 的表现是「点导出之后整个后端没反应」，与资料本身无关，排查方向会跑偏。
     */
    private static final List<Column<QlzgMaterialRespVO>> EXPORT_COLUMNS = List.of(
            column("所属项目编号", QlzgMaterialRespVO::getProjectNo),
            column("所属标的名称", QlzgMaterialRespVO::getSubjectName),
            column("文件名", QlzgMaterialRespVO::getFileName),
            column("文件大小（字节）", QlzgMaterialRespVO::getFileSize),
            column("资料类别", QlzgMaterialRespVO::getCategoryDescription),
            column("清单项", QlzgMaterialRespVO::getChecklistItemName),
            column("抽取状态", QlzgMaterialRespVO::getExtractStatusDescription),
            column("抽取失败原因", QlzgMaterialRespVO::getExtractError),
            column("页数", QlzgMaterialRespVO::getPageCount),
            column("上传批次号", QlzgMaterialRespVO::getUploadBatchNo),
            column("上传端", QlzgMaterialRespVO::getUploaderClientType),
            column("查勘位置", vo -> renderSurveyLocation(vo.getSurveyLocation())),
            column("查勘时间", vo -> dateTime(vo.getSurveyTime())),
            column("备注", QlzgMaterialRespVO::getRemark),
            column("创建时间", vo -> dateTime(vo.getCreateTime()))
    );

    // ==================== 上传：prepare → 直传/中转 → confirm ====================

    @PostMapping("/prepare")
    @Operation(summary = "准备上传（一次拖拽调用一次）",
            description = "🔴 查重（秒传）+ 签发直传地址 + 服务端发批次号。"
                    + "批次号由服务端原子预留，不接受前端传入；"
                    + "返回的是逐文件令牌，20 份里 1 份失败不影响另外 19 份")
    @PreAuthorize("@ss.hasPermission('qlzg:material:create')")
    @RateLimiter(count = 60, time = 1, timeUnit = TimeUnit.MINUTES,
            keyResolver = UserRateLimiterKeyResolver.class)
    public CommonResult<QlzgMaterialPrepareRespVO> prepareUpload(
            @Valid @RequestBody QlzgMaterialPrepareReqVO reqVO) {
        return success(materialService.prepareUpload(reqVO));
    }

    @PostMapping("/confirm")
    @Operation(summary = "确认一份资料（每个文件调用一次）",
            description = "🔴 令牌一次性，用过即失效；重放会凭空多出资料行。"
                    + "落库之后立刻返回 materialId 与 extractStatus=PENDING，"
                    + "正文抽取在专用线程池里异步跑，不要在客户端等它")
    @PreAuthorize("@ss.hasPermission('qlzg:material:create')")
    @RateLimiter(count = 1200, time = 1, timeUnit = TimeUnit.MINUTES,
            keyResolver = UserRateLimiterKeyResolver.class)
    public CommonResult<QlzgMaterialConfirmRespVO> confirmUpload(
            @Valid @RequestBody QlzgMaterialConfirmReqVO reqVO) {
        return success(materialService.confirmUpload(reqVO));
    }

    @PostMapping("/upload-relay")
    @Operation(summary = "中转上传（非 S3 存储的降级实现）",
            description = "🔴 字节走服务端。DB / LOCAL / FTP / SFTP 四种存储上 "
                    + "presignPutUrl 物理上抛 UnsupportedOperationException，"
                    + "所以私有化部署天天走这条路，它不是异常分支。"
                    + "🔴 响应就是 confirm 的响应，前端不要再调一次 /confirm")
    @Parameter(name = "token", description = "prepare 发出的单项令牌", required = true)
    @PreAuthorize("@ss.hasPermission('qlzg:material:create')")
    @RateLimiter(count = 600, time = 1, timeUnit = TimeUnit.MINUTES,
            keyResolver = UserRateLimiterKeyResolver.class)
    public CommonResult<QlzgMaterialConfirmRespVO> uploadRelay(@RequestParam("token") String token,
                                                               @RequestParam("file") MultipartFile file) {
        return success(materialService.uploadRelay(token, file));
    }

    @PostMapping("/check-digest")
    @Operation(summary = "按 SHA256 查是否已有同一份字节（秒传预检）",
            description = "🔴 与 prepare 里的查重是同一条 SQL（走 idx_tenant_sha256）。"
                    + "给「先算摘要再决定要不要传」的客户端用（LocalBridge / desktop）；"
                    + "浏览器直传路径不需要它，prepare 已经查过了")
    @PreAuthorize("@ss.hasPermission('qlzg:material:create')")
    public CommonResult<QlzgMaterialCheckDigestRespVO> checkDigest(
            @Valid @RequestBody QlzgMaterialCheckDigestReqVO reqVO) {
        return success(materialService.checkDigest(reqVO));
    }

    // ==================== 归类 ====================

    @PutMapping("/classify")
    @Operation(summary = "人工归类（可批量）",
            description = "🔴 返回的是实际更新的行数，不是 true。"
                    + "勾了 20 份只改了 12 份说明有跨租户或已删除的行，"
                    + "把这个差额吞掉的话界面上是一次成功的批量归类")
    @PreAuthorize("@ss.hasPermission('qlzg:material:update')")
    public CommonResult<Integer> classifyMaterials(@Valid @RequestBody QlzgMaterialClassifyReqVO reqVO) {
        return success(materialService.classifyMaterials(reqVO));
    }

    // ==================== 扩展字段（I29） ====================

    @PutMapping("/update-ext")
    @Operation(summary = "改一份资料的扩展字段（整块覆盖）",
            description = "🔴 这是 qlzg_material 上唯一能改「机构自定义列」的入口，"
                    + "刻意不做成通用的 /update：一行资料是证据记录，"
                    + "而 ext_json 是它上面唯一与溯源、批次号、披露都无关的列。"
                    + "🔴 入参不带 ext（或带 null / {}）就是<b>清空</b>，"
                    + "与项目 / 标的 / 委托方三个整单保存接口的三态语义相反")
    @PreAuthorize("@ss.hasPermission('qlzg:material:update')")
    public CommonResult<Boolean> updateMaterialExt(@Valid @RequestBody QlzgMaterialUpdateExtReqVO reqVO) {
        materialService.updateMaterialExt(reqVO);
        return success(true);
    }

    // ==================== 抽取 ====================

    @PutMapping("/re-extract")
    @Operation(summary = "重新抽取正文",
            description = "🔴 只有 FAILED 与「卡死的非终态」能重抽。"
                    + "SUCCESS / SKIPPED_TOO_LARGE 会显式抛 MATERIAL_EXTRACT_NOT_RETRYABLE —— "
                    + "正文不是缓存，重抽会改变段落序号，而溯源定位指的就是段落序号")
    @Parameter(name = "id", description = "资料编号", required = true, example = "4096")
    @PreAuthorize("@ss.hasPermission('qlzg:material:update')")
    @RateLimiter(count = 60, time = 1, timeUnit = TimeUnit.MINUTES,
            keyResolver = UserRateLimiterKeyResolver.class)
    public CommonResult<Boolean> reExtract(@RequestParam("id") Long id) {
        materialService.reExtract(id);
        return success(true);
    }

    // ==================== 读取 ====================

    @GetMapping("/get")
    @Operation(summary = "获得资料")
    @Parameter(name = "id", description = "资料编号", required = true, example = "4096")
    @PreAuthorize("@ss.hasPermission('qlzg:material:query')")
    public CommonResult<QlzgMaterialRespVO> getMaterial(@RequestParam("id") Long id) {
        QlzgMaterialDO material = materialService.validateMaterialExists(id);
        return success(toRespVOList(List.of(material)).get(0));
    }

    @GetMapping("/page")
    @Operation(summary = "获得资料分页",
            description = "🔴 keyword 走 FULLTEXT + ngram 的布尔模式，"
                    + "布尔操作符已被剥掉（否则用户输入一个减号就变成「排除」语义，"
                    + "搜什么都是空结果且不报错）")
    @PreAuthorize("@ss.hasPermission('qlzg:material:query')")
    public CommonResult<PageResult<QlzgMaterialRespVO>> getMaterialPage(
            @Valid QlzgMaterialPageReqVO reqVO) {
        PageResult<QlzgMaterialDO> pageResult = materialService.getMaterialPage(reqVO);
        return success(new PageResult<>(toRespVOList(pageResult.getList()), pageResult.getTotal()));
    }

    @GetMapping("/export-excel")
    @Operation(summary = "导出资料台账",
            description = "🔴 与 /page 同一份筛选条件、同一份装配代码。不含正文（textContent）"
                    + "——那一列是 mediumtext，导 2 万行会 OOM，全文走 GET /qlzg/material/text。"
                    + "支持导当前页或全部；全部最多 " + MAX_EXPORT_ROWS + " 条，"
                    + "超了会在文件名与响应头上明确标出来，而不是静默截断")
    @PreAuthorize("@ss.hasPermission('qlzg:material:query')")
    @ApiAccessLog(operateType = EXPORT)
    public void exportMaterialList(@Valid QlzgMaterialPageReqVO reqVO,
                                   @RequestParam(value = "currentPage", defaultValue = "false")
                                   boolean currentPage,
                                   HttpServletResponse response) throws IOException {
        applyExportPaging(reqVO, currentPage);
        PageResult<QlzgMaterialDO> pageResult = materialService.getMaterialPage(reqVO);
        extColumnExporter.write(response, "资料台账",
                QlzgEntityTypeEnum.MATERIAL.getType(), EXPORT_COLUMNS,
                toRespVOList(pageResult.getList()), pageResult.getTotal(),
                currentPage, reqVO.getPageNo(), QlzgMaterialRespVO::getExt);
    }

    @GetMapping("/batch-list")
    @Operation(summary = "获得上传批次时间线（资料面板左侧那一列）",
            description = "🔴 由资料行按 upload_batch_no 分组算出来，没有批次表 —— "
                    + "另建一张就多出一个「批次份数与资料行数不一致」的状态，"
                    + "而那个状态没有任何机制会发现")
    @Parameter(name = "projectId", description = "项目编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:material:query')")
    public CommonResult<List<QlzgMaterialBatchRespVO>> getBatchList(@RequestParam("projectId") Long projectId) {
        return success(materialService.getBatchList(projectId));
    }

    @GetMapping("/text")
    @Operation(summary = "获得资料正文 + 段落数",
            description = "🔴 单独一个端点，不并进资料详情：text_content 是 mediumtext，"
                    + "并进详情的话列表页每翻一页都会把 20 份资料的全文拖过网络。"
                    + "⚠️ textContent 为 null 表示还没有正文（排队中 / 正在抽 / 太大跳过 / 失败），"
                    + "看 extractStatus；SUCCESS + 正文为空是扫描件的正常终态，不要标红")
    @Parameter(name = "id", description = "资料编号", required = true, example = "4096")
    @PreAuthorize("@ss.hasPermission('qlzg:material:query')")
    public CommonResult<QlzgMaterialTextRespVO> getMaterialText(@RequestParam("id") Long id) {
        return success(materialService.getMaterialText(id));
    }

    @GetMapping("/paragraphs")
    @Operation(summary = "获得资料的分段正文（溯源段落选择器）",
            description = "🔴 段落序号是 qlzg_provenance.locator 的落点，而切分规则全平台只有一份实现"
                    + "（QlzgTextParagraphs），所以这个端点返回的就是【要落库的那一份】切分结果："
                    + "序号与文字一起下发，前端不许自己 split —— 前端另切一套的话，"
                    + "选择器上显示的「第 12 段」与落库的 s12 会指向不同的文字，"
                    + "两个数都合法、都不报错，只有三年后翻档案的人会发现指错了位置。"
                    + "⚠️ paragraphs 为空有两种处置，看 extractTerminal："
                    + "false 是还在抽（等一下再来），true 是这份资料没有可检索正文（扫描件 / 太大跳过 / 失败）")
    @Parameter(name = "id", description = "资料编号", required = true, example = "4096")
    @PreAuthorize("@ss.hasPermission('qlzg:material:query')")
    public CommonResult<QlzgMaterialParagraphRespVO> getMaterialParagraphs(@RequestParam("id") Long id) {
        return success(materialService.getParagraphs(id));
    }

    @GetMapping("/read-url")
    @Operation(summary = "获得读取地址（并记一条下行计量）",
            description = "🔴 每次调用都会记一条 PREVIEW/OUT 的计量（INTENT 暂估），"
                    + "所以它必须是「点击那一刻」调，不能在列表渲染时预取 —— "
                    + "预取 20 个地址、用户只点 1 个，账单上就是 20 次下行。"
                    + "S3 返回带时效的直链（presigned=true），"
                    + "非 S3 返回服务端中转地址（presigned=false，expireSeconds 为 null）")
    @Parameter(name = "id", description = "资料编号", required = true, example = "4096")
    @PreAuthorize("@ss.hasPermission('qlzg:material:query')")
    @RateLimiter(count = 600, time = 1, timeUnit = TimeUnit.MINUTES,
            keyResolver = UserRateLimiterKeyResolver.class)
    public CommonResult<QlzgMaterialReadUrlRespVO> getReadUrl(@RequestParam("id") Long id) {
        return success(materialService.getReadUrl(id));
    }

    @GetMapping("/missing-items")
    @Operation(summary = "缺件检测（R17）",
            description = "🔴 集合差、查询期计算：清单应有的项码减去资料行已覆盖的项码。"
                    + "刻意不存 is_required / missing_flag 两列（V4 的做法）—— "
                    + "存下来的缺件状态会与资料行漂移，而漂移不报错，"
                    + "只会在报告交出去之后被客户发现少了一份材料")
    @Parameter(name = "projectId", description = "项目编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:material:query')")
    public CommonResult<QlzgMaterialMissingRespVO> getMissingItems(@RequestParam("projectId") Long projectId) {
        return success(materialService.getMissingItems(projectId));
    }

    // ==================== 删除 ====================

    @DeleteMapping("/delete")
    @Operation(summary = "删除资料",
            description = "🔴 只逻辑删除资料行：infra_file 那一份字节保留（真实占着存储、且已经计过费），"
                    + "计量行也保留（那是只追加的收费依据，删行等于账上有空洞，"
                    + "而空洞无法与「本来就没这笔」区分）。"
                    + "⚠️ 删掉一份已被报告引用的资料会让溯源指空，所以删之前要人工确认 —— "
                    + "I6 落地 qlzg_provenance 之后这一步会变成服务端强校验")
    @Parameter(name = "id", description = "资料编号", required = true, example = "4096")
    @PreAuthorize("@ss.hasPermission('qlzg:material:delete')")
    public CommonResult<Boolean> deleteMaterial(@RequestParam("id") Long id) {
        materialService.deleteMaterial(id);
        return success(true);
    }

    // ==================== 装配 ====================

    /**
     * 🔴 分页与详情共用这一个装配方法，刻意不写两份
     *
     * <p>两份装配会漂：详情页多返回一个 {@code checklistItemName}、
     * 列表页少一个 {@code categoryDescription}，这类差异<b>不报错</b>，
     * 只在用户把列表里的名字与详情里的名字对不上时才被发现。
     *
     * <p>{@code BeanUtils.toBean} 在这里是安全的：DO 与 VO 上所有同名字段类型完全一致
     * （包括 {@code surveyLocation} 两边都是 {@code Map<String, Object>}），
     * 而 {@code textContent} 只在 DO 上有、VO 上没有，所以不会被拷进列表响应。
     * 🔴 扩展字段是<b>唯一一处刻意不同名</b>的：DO 叫 {@code extJson}、VO 叫 {@code ext}，
     * 所以下面必须显式装配。理由见 {@code QlzgClientDO#extJson} ——
     * 同名会让 {@code BeanUtils} 把<b>未经校验</b>的原始 Map 直接搬过去，
     * 而两边都是 {@code Map<String, Object>}，hutool 连类型转换都不会做，一声不响。
     *
     * <p>🔴 三样展示字段都按<b>整页一次</b>批量取（项目、标的、品类清单），
     * 不在循环里逐个查 —— 20 行 × 3 次查询 = 60 趟数据库，而翻页是资料面板的常态动作。
     */
    private List<QlzgMaterialRespVO> toRespVOList(List<QlzgMaterialDO> list) {
        if (list == null || list.isEmpty()) {
            return new ArrayList<>();
        }
        Map<Long, QlzgProjectDO> projectMap = projectService.getProjectMap(
                CollectionUtils.convertSet(list, QlzgMaterialDO::getProjectId));
        Map<Long, QlzgSubjectDO> subjectMap = subjectService.getSubjectMap(
                CollectionUtils.convertSet(list, QlzgMaterialDO::getSubjectId));
        // 🔴 清单项名称按品类的 material_checklist 查，而一页资料通常同属一个品类，
        //    所以按 categoryCode 缓存，一个品类只解析一次
        Map<String, Map<String, String>> checklistNames = new HashMap<>();

        List<QlzgMaterialRespVO> result = new ArrayList<>(list.size());
        for (QlzgMaterialDO material : list) {
            QlzgMaterialRespVO respVO = BeanUtils.toBean(material, QlzgMaterialRespVO.class);
            QlzgProjectDO project = projectMap.get(material.getProjectId());
            if (project != null) {
                respVO.setProjectNo(project.getProjectNo());
            }
            QlzgSubjectDO subject = subjectMap.get(material.getSubjectId());
            if (subject != null) {
                respVO.setSubjectName(subject.getSubjectName());
            }
            QlzgMaterialCategoryEnum category = QlzgMaterialCategoryEnum.of(material.getCategory());
            respVO.setCategoryDescription(category != null
                    ? category.getDescription() : material.getCategory());
            respVO.setChecklistItemName(resolveChecklistItemName(
                    project, material.getChecklistItemCode(), checklistNames));
            // 🔴 由枚举自己判，不在前端抄一份状态码集合，理由见 QlzgMaterialRespVO#extractTerminal
            respVO.setExtractTerminal(
                    QlzgExtractStatusEnum.isTerminalStatus(material.getExtractStatus()));
            QlzgExtractStatusEnum statusEnum = QlzgExtractStatusEnum.of(material.getExtractStatus());
            respVO.setExtractStatusDescription(statusEnum != null
                    ? statusEnum.getDescription() : material.getExtractStatus());
            // 🔴 库里是 NULL 时补成 {}：前端按字段定义清单渲染扩展字段区块，
            //    拿到 null 要么整块不显示、要么每一处取值都得先判空 —— 两者都不报错
            respVO.setExt(material.getExtJson() != null ? material.getExtJson() : Map.of());
            result.add(respVO);
        }
        return result;
    }

    /**
     * 清单项编码 → 名称
     *
     * <p>🔴 schema 里已经没有这一项时<b>退回编码本身</b>，不是返回 null：
     * 品类的清单会变，而被删掉的项其编码仍写在已入库的资料行上、
     * 仍在参与已经出过的报告。返回 null 的表现是列表里那一格<b>空白</b> ——
     * 用户会以为这份资料没归类，而实际上它归了、只是清单不再认这个名字。
     */
    private String resolveChecklistItemName(QlzgProjectDO project, String itemCode,
                                            Map<String, Map<String, String>> cache) {
        if (StrUtil.isBlank(itemCode)) {
            return null;
        }
        if (project == null) {
            return itemCode;
        }
        Map<String, String> names = cache.computeIfAbsent(project.getCategoryCode(), code -> {
            Map<String, String> map = new HashMap<>();
            for (QlzgMaterialChecklistItem item : categoryService.getMaterialChecklist(code)) {
                map.put(item.getItemCode(), item.getName());
            }
            return map;
        });
        return StrUtil.blankToDefault(names.get(itemCode), itemCode);
    }

    // ==================== 导出渲染 ====================

    /**
     * 把查勘位置（{@code {lng, lat, address}}）摊成一格文本：{@code 杭州市西湖区（120.1551, 30.2741）}
     *
     * <p>🔴 与 {@code QlzgSubjectAttrsProcessor#renderGeo} 是<b>不同的</b>渲染，刻意不共用：
     * 那一个渲染的是<b>标的属性</b>（{@code unit} 由品类 schema 给、值形态受
     * {@code QlzgParamTypeEnum} 约束），这一个渲染的是 EXIF 逆解析出来的<b>资料元数据</b>
     * （多一个 {@code address}，且没有 schema）。合出一个方法就得让某一侧凭空造出
     * 自己没有的那一半参数 —— 与 {@code QlzgValueShapes} 类注释里「只抽两个判定、
     * 不抽类型归一化」是同一条判断。
     *
     * <p>⚠️ {@code lng} / {@code lat} 有一个缺失就退回 JSON 原文：这一格的值来自
     * 手机 EXIF，形态不完全可控，而<b>猜</b>一个形状（只出地址、或只出坐标）
     * 会让人以为另一样东西不存在。退回原文至少是完整的。
     */
    private static String renderSurveyLocation(Map<String, Object> location) {
        if (location == null || location.isEmpty()) {
            return null;
        }
        Object lng = location.get("lng");
        Object lat = location.get("lat");
        if (lng == null || lat == null) {
            return JsonUtils.toJsonString(location);
        }
        Object address = location.get("address");
        if (address == null || StrUtil.isBlank(String.valueOf(address))) {
            return lng + ", " + lat;
        }
        return address + "（" + lng + ", " + lat + "）";
    }

}
