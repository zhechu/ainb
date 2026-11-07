package cn.enlev.ainb.module.qlzg.controller.admin.template;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.ratelimiter.core.annotation.RateLimiter;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl.UserRateLimiterKeyResolver;
import cn.enlev.ainb.module.qlzg.controller.admin.template.vo.QlzgTemplateCreateReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.template.vo.QlzgTemplateDownloadRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.template.vo.QlzgTemplateMappingSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.template.vo.QlzgTemplateParseRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.template.vo.QlzgTemplatePreviewRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.template.vo.QlzgTemplatePublishRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.template.vo.QlzgTemplateRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.template.vo.QlzgTemplateUpdateReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.template.vo.QlzgTemplateVersionRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateVersionDO;
import cn.enlev.ainb.module.qlzg.service.template.QlzgTemplateDesignService;
import cn.enlev.ainb.module.qlzg.service.template.QlzgTemplateDesignService.MappingEdit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_PARSE_FAILED;

/**
 * 报告模板设计器 Controller —— §11.17.2 … §11.17.8 的 HTTP 面（I4-b）
 *
 * <h3>🔴 本类<b>不带任何判断</b>，只做三件事：接参数、调 Service、把 record 抄成 VO</h3>
 * 判据写在 {@link QlzgTemplateDesignResult} 的类注释里：
 * 「抄写里出现 {@code if} 就是分层错了的信号」。
 * 唯一的例外是 {@link #parseDocx} 里那个 {@code IOException} ——
 * 它不是业务判断，是把「读不出上传的字节」翻译成一句人能读的话。
 *
 * <h3>🔴 四个动作权限点，而<b>发布与回滚共用</b> {@code qlzg:template:publish}</h3>
 * 发布是一次<b>不可撤销</b>的动作（版本行只增、不改、不删，见 §11.17.5），
 * 而改草稿随时可以再来一次。把两者放在同一个 {@code :update} 上的话，
 * 「让实习生排版、由项目负责人签发」这个机构里最常见的分工就表达不出来 ——
 * 而它会以一个看不出来的方式出错：实习生点一下发布，
 * 一份没过他那一关的版式就成了后续所有报告的依据。
 * 🔴 这与 {@code qlzg:param:confirm} / {@code qlzg:calculation:confirm}
 * 把 HITL 闸口单独立一个动作是同一条道理。
 *
 * <h3>🔴 回滚<b>不</b>单独立权限点</h3>
 * 回滚在库里就是「重新发布一版」（{@code version_no} 继续递增），
 * 它的能力与发布完全等价 —— 能回滚的人本来就能发布。
 * 单独立一个 {@code :rollback} 会让授权树上多出一个
 * 「勾了它也不比勾发布多任何能力」的项，而那种项会被下一个管理员当成噪音删掉，
 * 连带把真正的判据一起删了。
 *
 * <h3>⚠️ 这四个权限点<b>现在只有超管用得了</b></h3>
 * {@code PermissionScanRunner} 会按 {@code @PreAuthorize} 扫出资源行，
 * 但那些行的 {@code menu_id} 是 {@code NULL}（它手里只有权限串），
 * 于是进不了非超管的导航集合、也就没法在授权树上勾。
 * 🔴 按钮菜单归 <b>I4-g</b> 一起做（走 Web「Web菜单」页，
 * <b>不手写 INSERT</b> —— AGENTS.md 里那两条铁律）
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 报告模板设计器")
@RestController
@RequestMapping("/qlzg/template")
@Validated
public class QlzgTemplateController {

    @Resource
    private QlzgTemplateDesignService templateDesignService;

    // ==================== 模板行 ====================

    @PostMapping("/create")
    @Operation(summary = "建一个草稿模板",
            description = "🔴 建的时候就要定交付物类型：闸 B ② 的必填集按类型分派 —— "
                    + "技术报告要 16 个必填字段，结果报告只要 6 个。"
                    + "类型晚定的话评估师会白白补十个结果报告根本装不下的字段。"
                    + "🔴 CALC_SHEET 会被拒：测算成果表是 Excel，没有 docx 模板可设计")
    @PreAuthorize("@ss.hasPermission('qlzg:template:create')")
    public CommonResult<Long> createTemplate(@Valid @RequestBody QlzgTemplateCreateReqVO reqVO) {
        return success(templateDesignService.createTemplate(reqVO.getTemplateName(),
                reqVO.getCategoryCode(), reqVO.getReportType(), reqVO.getVersionNo()));
    }

    @PutMapping("/update")
    @Operation(summary = "改草稿的非版式属性",
            description = "只有名称、版本号文本、支持的作业档位三项。"
                    + "🔴 品类与交付物类型改不了（两者都是闸 B 的前提），"
                    + "docx 与映射只能走 /parse 与 /save-mapping")
    @PreAuthorize("@ss.hasPermission('qlzg:template:update')")
    public CommonResult<Boolean> updateTemplate(@Valid @RequestBody QlzgTemplateUpdateReqVO reqVO) {
        templateDesignService.updateTemplate(reqVO.getId(), reqVO.getTemplateName(),
                reqVO.getVersionNo(), reqVO.getSupportsMode());
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删一个从来没发布过的草稿",
            description = "🔴 发布过就不许删：qlzg_report.template_version_id 指着版本行，"
                    + "而版本行指着模板行 —— 逻辑删掉之后历史报告仍能渲染，"
                    + "但「这份报告用的是哪个模板」在列表页变成空白，"
                    + "而 30 年后翻档案的人问的正是这一句。要停用请不再发布新版本")
    @Parameter(name = "id", description = "模板编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:template:delete')")
    public CommonResult<Boolean> deleteTemplate(@RequestParam("id") Long id) {
        templateDesignService.deleteTemplate(id);
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "获得一个模板", description = "含平台公共模板与本机构自建的")
    @Parameter(name = "id", description = "模板编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:template:query')")
    public CommonResult<QlzgTemplateRespVO> getTemplate(@RequestParam("id") Long id) {
        return success(QlzgTemplateRespVO.of(templateDesignService.getTemplate(id)));
    }

    @GetMapping("/list")
    @Operation(summary = "获得模板列表",
            description = "🔴 不分页：一个机构的模板是几十个量级，而设计器与成文的选择器"
                    + "都要一次拿全。onlyPublished=true 是【成文时】必须传的 —— "
                    + "未发布的模板连闸 B 都没过，渲染出来会印着 {{x}}")
    @Parameter(name = "categoryCode", description = "按品类过滤，空则返回全部可见模板",
            example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    @Parameter(name = "onlyPublished", description = "是否只要已发布的", example = "false")
    @PreAuthorize("@ss.hasPermission('qlzg:template:query')")
    public CommonResult<List<QlzgTemplateRespVO>> getTemplateList(
            @RequestParam(value = "categoryCode", required = false) String categoryCode,
            @RequestParam(value = "onlyPublished", required = false,
                    defaultValue = "false") Boolean onlyPublished) {
        List<QlzgTemplateDO> list = templateDesignService.getTemplateList(categoryCode,
                Boolean.TRUE.equals(onlyPublished));
        List<QlzgTemplateRespVO> result = new ArrayList<>(list.size());
        for (QlzgTemplateDO template : list) {
            result.add(QlzgTemplateRespVO.of(template));
        }
        return success(result);
    }

    @PostMapping("/copy")
    @Operation(summary = "复制一个模板成为本机构的草稿",
            description = "🔴 §11.17.4 来源 ③，这条路径要做得最顺 —— "
                    + "大部分机构的真实需求是「在你们模板上改个抬头、改两段免责声明」。"
                    + "所以它接受平台公共模板作源。"
                    + "🔴 复制，不继承（§11.17.10）：复制出来的那份与源模板再无任何关系，"
                    + "源模板改版不会让它跟着变 —— 继承会让机构的报告版式"
                    + "在我们不知情的时候改变，在 30 年档案的语境下那是事故")
    @Parameter(name = "sourceTemplateId", description = "源模板编号，可以是平台公共模板",
            required = true, example = "1")
    @Parameter(name = "newTemplateName", description = "新模板名称", required = true,
            example = "住宅抵押技术报告（本机构版）")
    @PreAuthorize("@ss.hasPermission('qlzg:template:create')")
    public CommonResult<Long> copyTemplate(@RequestParam("sourceTemplateId") Long sourceTemplateId,
                                          @RequestParam("newTemplateName") String newTemplateName) {
        return success(templateDesignService.copyTemplate(sourceTemplateId, newTemplateName));
    }

    // ==================== 版本 ====================

    @GetMapping("/version/list")
    @Operation(summary = "获得一个模板的全部版本",
            description = "🔴 不分页、不截断（30 年档案）。"
                    + "为控制响应体大小，这里【不含】每版冻结的映射与章节树快照、"
                    + "也不含闸 B 明细 —— 那些走 /version/get")
    @Parameter(name = "templateId", description = "模板编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:template:query')")
    public CommonResult<List<QlzgTemplateVersionRespVO>> getVersionList(
            @RequestParam("templateId") Long templateId) {
        List<QlzgTemplateVersionDO> list = templateDesignService.getVersionList(templateId);
        List<QlzgTemplateVersionRespVO> result = new ArrayList<>(list.size());
        for (QlzgTemplateVersionDO version : list) {
            result.add(QlzgTemplateVersionRespVO.of(version));
        }
        return success(result);
    }

    @GetMapping("/version/get")
    @Operation(summary = "获得一个版本的详情",
            description = "🔴 含这一版冻结的闸 B 明细（含 SEAL_RESERVED 这类非阻断项）—— "
                    + "它是 2056 年翻档案的人回答「当年凭什么放行」的唯一依据。"
                    + "两份快照（映射 / 章节树）是几 KB 的原始 JSON，界面用不上，这里也不返回")
    @Parameter(name = "id", description = "版本行编号", required = true, example = "4096")
    @PreAuthorize("@ss.hasPermission('qlzg:template:query')")
    public CommonResult<QlzgTemplateVersionRespVO> getVersion(@RequestParam("id") Long id) {
        return success(QlzgTemplateVersionRespVO.ofFull(templateDesignService.getVersion(id)));
    }

    // ==================== 设计器四步 ====================

    /**
     * 🔴 上传的字节<b>原样存</b>，解析<b>不改动</b>它
     *
     * <p>{@code TemplateResolver.resolveDocument} 会就地重写 run 结构
     * （这是 poi-tl 合并跨 run 占位符的副作用），所以扫描用的那份文档
     * <b>绝不能</b>再序列化回存储 —— 存回去的话评估师下载下来的就不是他上传的那一份了，
     * 加粗与倾斜的位置会变，而他会认为平台弄坏了他的模板。
     * 这条纪律落在 Service 里，Controller 这里只把字节递进去
     *
     * <p>🔴 平台公共模板<b>不能</b>上传（{@code TEMPLATE_PLATFORM_NOT_EDITABLE}）：
     * 改公共模板会影响所有机构，而机构模板里有各自的执业习惯与免责声明措辞。
     * 请先 {@code /copy} 一份成为本机构的模板再改
     */
    @PostMapping("/parse")
    @Operation(summary = "上传 docx 并解析",
            description = "设计器第 ②③ 步：自动识别占位符 + 自动映射 + 闸 B ①②。"
                    + "🔴 已有的映射【优先于】本次自动判定 —— 评估师改了 Word 重新上传一次，"
                    + "四十条手工绑定不能因此全丢")
    @Parameter(name = "templateId", description = "模板编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:template:update')")
    public CommonResult<QlzgTemplateParseRespVO> parseDocx(
            @RequestParam("templateId") Long templateId,
            @RequestParam("file") MultipartFile file) {
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            // 🔴 不是业务判断，是把「读不出上传的字节」翻译成一句人能读的话。
            //    返回 null 让 Service 去判的话，报错会是「上传的 docx 是空的」——
            //    而真正发生的是网络或临时目录出了问题，评估师会去重新做一遍模板
            throw exception(TEMPLATE_PARSE_FAILED, e.getMessage());
        }
        return success(QlzgTemplateParseRespVO.of(templateDesignService.parseDocx(
                templateId, content, file.getOriginalFilename())));
    }

    @PutMapping("/save-mapping")
    @Operation(summary = "保存映射面板上的编辑",
            description = "🔴 保存之后重跑闸 B ①② 并返回【与解析一样完整】的结果 —— "
                    + "§11.17.3 第 ② 条要的是「未映射 > 0 时当场告诉他」，"
                    + "而评估师改一次绑定就是一次「当场」。"
                    + "🔴 edits 是增量：没出现在清单里的条目保持原样")
    @PreAuthorize("@ss.hasPermission('qlzg:template:update')")
    public CommonResult<QlzgTemplateParseRespVO> saveMapping(
            @Valid @RequestBody QlzgTemplateMappingSaveReqVO reqVO) {
        List<MappingEdit> edits = new ArrayList<>(reqVO.getEdits().size());
        for (QlzgTemplateMappingSaveReqVO.Item item : reqVO.getEdits()) {
            edits.add(new MappingEdit(item.getPlaceholder(), item.getFieldKey(),
                    item.getUnmappedReason(), item.getConfirmed()));
        }
        return success(QlzgTemplateParseRespVO.of(
                templateDesignService.saveMapping(reqVO.getTemplateId(), edits)));
    }

    /**
     * 🔴 只扫不写，权限点是 {@code :query} 而不是 {@code :update}
     *
     * <p>设计器<b>打开时</b>就要调它把映射面板填出来（占位符清单只能从字节里来，
     * 库里存的只有映射）。挂 {@code :update} 的话，一个只有查看权的角色
     * 打开设计器会看到「面板是空的」，而那份模板其实二十二处全绑好了 ——
     * 与事实相反的界面比一个报错更坏。理由详见 Service 接口注释
     *
     * <p>🔴 平台公共模板<b>可以</b>扫（与预览、下载同一条理由：只读动作不改动共享的东西）
     */
    @GetMapping("/scan")
    @Operation(summary = "只扫不写：重扫库里那一份 docx，返回与解析同形的结果",
            description = "🔴 设计器打开时调它填映射面板 —— 映射存在模板行上，"
                    + "而占位符清单【只能】从字节里来。"
                    + "🔴 与解析一样只跑闸 B ①②，不跑 ③ 渲染预演（那一道要往 infra_file 写产物，"
                    + "不该由「打开页面」触发）。"
                    + "🔴 一个字也不写回库，所以平台公共模板也能扫")
    @Parameter(name = "templateId", description = "模板编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:template:query')")
    public CommonResult<QlzgTemplateParseRespVO> scan(@RequestParam("templateId") Long templateId) {
        return success(QlzgTemplateParseRespVO.of(templateDesignService.scan(templateId)));
    }

    /**
     * 🔴 限流<b>不是</b>防刷，是防存储无界增长
     *
     * <p>每调一次就往 {@code infra_file} 里写一份渲染产物（四十页的 docx，几百 KB 到几 MB），
     * 而预览件<b>没有保留期策略</b>（那条欠账记在 I6 的清单里）。
     * 一个前端 bug —— 例如 {@code watch} 里漏了条件、每改一个绑定就预览一次 ——
     * 会在几分钟里攒出几百份没人看的产物，而它们<b>都算客户的存储账单</b>。
     * 限流器是 I6 的清理任务落地之前唯一的那道闸。
     *
     * <p>🔴 这里限流是<b>安全</b>的，与导出端点刻意不限流那条相反：
     * 本端点返回的是 JSON，不是 blob，限流器的错误体能被前端正常显示成一句红条。
     * 导出端点不限流的理由见 AGENTS.md（前端正在收 blob 时收到 JSON，
     * 用户拿到的是一个扩展名为 xlsx、打开是乱码的文件）
     */
    @PostMapping("/preview")
    @Operation(summary = "预览（真渲染）",
            description = "🔴 §11.17.3 第 ③ 条：必须真渲染，不是 HTML 模拟 —— "
                    + "HTML 模拟出来的版式和 Word 差得很远（分页位置、表格断行、页眉页脚全不一样），"
                    + "评估师一眼就能看出来，然后就不信这个工具了。"
                    + "🔴 渲染失败【不抛异常】：rendered=false + closure 里带原因，"
                    + "因为「哪一处残留了」是要显示给他看的东西，不是要弹红条的错误。"
                    + "🔴 平台公共模板【可以】预览 —— 那是 §11.17.4 来源 ③ 的第一步")
    @Parameter(name = "templateId", description = "模板编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:template:update')")
    @RateLimiter(count = 60, time = 1, timeUnit = TimeUnit.MINUTES,
            keyResolver = UserRateLimiterKeyResolver.class)
    public CommonResult<QlzgTemplatePreviewRespVO> previewRender(
            @RequestParam("templateId") Long templateId) {
        return success(QlzgTemplatePreviewRespVO.of(
                templateDesignService.previewRender(templateId)));
    }

    @GetMapping("/download-url")
    @Operation(summary = "取一份 docx 的下载地址（草稿或版本冻结件）",
            description = "🔴 设计器的主路径是「下载下来在 Word 里改」：平台【不代改】docx，"
                    + "所以闸 B 那三类阻断项（渲染器认不出、语法符号用错、必填字段没位置）"
                    + "的处置动作全都是「去 Word 里改一处，再重新上传」。"
                    + "解析返回里的 fileUrl 只活在刚解析完那一刻、而且直链会过期，"
                    + "没有这个端点那三条处置建议就是做不到的建议。"
                    + "🔴 versionId 为空取草稿，非空取那一版【冻结】的原件（frozen=true，改它不会生效）。"
                    + "🔴 平台公共模板【可以】下载 —— 与预览同一条理由。"
                    + "⚠️ 下载不计量：模板 docx 的下载计量是 I6 的欠账")
    @Parameter(name = "templateId", description = "模板编号", required = true, example = "1024")
    @Parameter(name = "versionId", description = "版本行编号，空 = 取草稿", example = "2048")
    @PreAuthorize("@ss.hasPermission('qlzg:template:query')")
    public CommonResult<QlzgTemplateDownloadRespVO> downloadUrl(
            @RequestParam("templateId") Long templateId,
            @RequestParam(value = "versionId", required = false) Long versionId) {
        return success(QlzgTemplateDownloadRespVO.of(
                templateDesignService.downloadUrl(templateId, versionId)));
    }

    @PostMapping("/publish")
    @Operation(summary = "发布：闸 B 三道全跑 → 冻结一版 → 切成当前版",
            description = "🔴 被校验的那一份字节就是被发布的那一份字节。"
                    + "🔴 changeNote 在 version_no > 1 时必填 —— 30 年后翻档案的人"
                    + "要能回答「这一版为什么和上一版不一样」；第 1 版不要求，"
                    + "逼评估师为它编一句他只会写「初始版本」，"
                    + "而一句所有人都写同一句话的必填项等于没有这一项。"
                    + "🔴 D15 第 ⑥ 条：模板里有公章位时发布【不报错】，"
                    + "reserved 里会带回来，界面上要说一句「公章位已预留，签章功能在 I30」")
    @Parameter(name = "templateId", description = "模板编号", required = true, example = "1024")
    @Parameter(name = "changeNote", description = "本版改了什么，第 2 版起必填",
            example = "改了免责声明第二段")
    @PreAuthorize("@ss.hasPermission('qlzg:template:publish')")
    public CommonResult<QlzgTemplatePublishRespVO> publish(
            @RequestParam("templateId") Long templateId,
            @RequestParam(value = "changeNote", required = false) String changeNote) {
        return success(QlzgTemplatePublishRespVO.of(
                templateDesignService.publish(templateId, changeNote)));
    }

    @PostMapping("/rollback")
    @Operation(summary = "回滚 = 把某个历史版重新发布为一个新的当前版",
            description = "🔴 版本号【继续递增】，不是改回去：把号设回去会让"
                    + "「谁在什么时候把这个模板退回了哪一版」这件事不留痕迹，"
                    + "而那正是审计对象（§11.17.5 纪律 ③）。"
                    + "🔴 回滚不重跑闸 B：那一版当年三道全过，而闸 B 的输入在版本行上是冻结的 —— "
                    + "重跑的话品类字段清单在这期间改过就会让一版当年合法的模板现在发不出去，"
                    + "而评估师只是想退回上一版。"
                    + "🔴 changeNote 必填，且应当写明「回滚自第 N 版」")
    @Parameter(name = "templateId", description = "模板编号", required = true, example = "1024")
    @Parameter(name = "targetVersionNo", description = "要退回的那一版的版本号", required = true,
            example = "2")
    @Parameter(name = "changeNote", description = "必填，写明回滚自第几版", required = true,
            example = "回滚自第 2 版：第 3 版的表格样式与机构抬头冲突")
    @PreAuthorize("@ss.hasPermission('qlzg:template:publish')")
    public CommonResult<QlzgTemplatePublishRespVO> rollback(
            @RequestParam("templateId") Long templateId,
            @RequestParam("targetVersionNo") Integer targetVersionNo,
            @RequestParam("changeNote") String changeNote) {
        return success(QlzgTemplatePublishRespVO.of(
                templateDesignService.rollback(templateId, targetVersionNo, changeNote)));
    }

}
