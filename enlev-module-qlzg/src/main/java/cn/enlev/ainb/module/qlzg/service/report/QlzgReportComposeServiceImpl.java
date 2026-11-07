package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.infra.api.file.FileApi;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedGetRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileUsagePresignContext;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalcResultRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationDetailRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportSectionDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateVersionDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportSectionMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportTypeEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgDocxIo;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgDocxRenderer;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholder;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholderScanner;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcResultService;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalculationService;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalculationServiceImpl;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.material.QlzgClientTypeResolver;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.template.QlzgFieldMapping;
import cn.enlev.ainb.module.qlzg.service.template.QlzgTemplateDesignService;
import cn.enlev.ainb.module.system.api.tenant.TenantApi;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_COMPOSE_NOT_ALLOWED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_RENDER_FAILED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_WORD_FILE_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_PARSE_FAILED;
import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineServiceImpl.CASE_KEY_BUILDING_AREA;
import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineServiceImpl.CASE_KEY_CASE_ID;
import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineServiceImpl.CASE_KEY_UNIT_PRICE;
import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineServiceImpl.IN_KEY_CASE_SET;

/**
 * 成文 Service 实现
 *
 * <h3>🔴 数据只从<b>冻结</b>的那一份取，标签才取当前行</h3>
 * 与 {@code QlzgCalcSheetExporter} 是同一条纪律：案例对比表里的面积、单价、修正后单价
 * 一律来自 {@code qlzg_calculation.input_snapshot.case_set[]} 与
 * {@code output_snapshot.steps[]}，<b>不</b>来自 {@code qlzg_case} 的当前值；
 * 只有「坐落」「成交日期」这两个<b>标签</b>去案例行上取。
 * <p>反过来写的话，案例被改过一次之后，这张表上「单价 = 价 / 面积」
 * 就不再等于引擎当时算的那一个，而<b>两列都好好的、谁也看不出矛盾</b>。
 * 🔴 修正后单价尤其不能在报告里重算一遍：那会是市场比较法那套修正链的
 * <b>第二份实现</b>，两份实现迟早给出不同的数，而 R09 比的是三个方法之间的离散度，
 * 比不到「同一份数据在 Excel 成果表与 Word 报告上不一样」。
 *
 * <h3>🔴 本类<b>不</b>注入任何 ai / agent 模块的东西</h3>
 * 理由见接口注释：M0 的 ¥0 是要能被一句 SQL 证明的。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgReportComposeServiceImpl implements QlzgReportComposeService {

    /**
     * 读取地址的<b>请求</b>有效期（秒），与资料 / 模板两处一致
     *
     * <p>🔴 请求值不是承诺值：infra 会把它夹进 {@code [60, 300]}（§1.9 坑 P2），
     * 实际生效值随响应回来，RespVO 上填的是回来的那个。理由见
     * {@code QlzgMaterialServiceImpl#READ_URL_EXPIRE_SECONDS} 的注释
     */
    private static final int READ_URL_EXPIRE_SECONDS = 300;

    /**
     * 成稿在对象存储里的目录。🔴 I6 的回收任务按前缀扫，别改
     *
     * <p>🔴 结尾<b>不能带 {@code /}</b>：这一份是原样交给 {@code FileApi#uploadFile} 的
     * {@code directory} 形参的整个目录，而 infra 的
     * {@code FilePathUtils#validateDirectory} 会按 {@code /} 切段逐段判空，
     * 结尾斜杠切出一个空段 ⟹ 抛 {@code 1001003003 文件路径不正确}，
     * 表现是「任何一份报告都出不了稿」。理由与写法详见
     * {@code QlzgTemplateDesignServiceImpl#DIRECTORY_PREFIX} 的注释
     *
     * <p>🔴 包内可见而不是 private：{@code QlzgReportComposeServiceImplTest} 要拿它去过一遍
     *    infra 的 {@code FilePathUtils#validateDirectory}。那条断言是这次唯一能拦住
     *    「结尾多一个斜杠」的测试 —— 其余用例都把 {@code fileApi} 打成了桩，
     *    桩不会跑 infra 的校验，所以它们<b>照着错的值一起绿</b>
     */
    static final String DIRECTORY_PREFIX = "qlzg/report";

    /**
     * 测算过程表里「最终结论」那几行的方法名
     *
     * <p>🔴 它不是 {@code QlzgValuationMethodEnum} 里的取值，而是<b>综合</b>那一档 ——
     * 三个方法各出一行数，最后由 {@code combine_type} 合成一个结论。
     * 少了这几行，报告正文里的测算过程表就停在「三个方法各算各的」，
     * 而委托方要看的那个数字在表上根本没有
     */
    private static final String METHOD_FINAL = "最终结论";

    @Resource
    private QlzgReportMapper reportMapper;
    @Resource
    private QlzgReportFieldMapper reportFieldMapper;
    @Resource
    private QlzgReportSectionMapper reportSectionMapper;
    @Resource
    private QlzgCaseMapper caseMapper;
    @Resource
    private QlzgReportService reportService;
    @Resource
    private QlzgProjectService projectService;
    @Resource
    private QlzgCategoryService categoryService;
    @Resource
    private QlzgTemplateDesignService templateDesignService;
    /**
     * 🔴 用 {@link ObjectProvider} 而不是直连：本类属 {@code core}（成文，任何形态下都在），
     * 而 {@code calc} 在 {@code REPORT_ONLY} / {@code REPORT_SIGN} 下<b>整个不装配</b>。
     * 直连的后果是启动失败，于是「AI 报告生成器」这个形态压根起不来。
     * 为什么不用 {@code @Autowired(required = false)}、也不读配置字符串，
     * 见 {@code QlzgReportServiceImpl} 上那段同一条纪律的注释
     */
    @Resource
    private ObjectProvider<QlzgCalcResultService> calcResultServiceProvider;
    @Resource
    private ObjectProvider<QlzgCalculationService> calculationServiceProvider;
    @Resource
    private FileApi fileApi;
    @Resource
    private QlzgClientTypeResolver clientTypeResolver;
    /**
     * 🔴 只为页眉那个机构名。§11.17.1 把「页眉页脚内容来源」划给平台，
     * 而 {@code param_schema} 的 42 项与 {@code section_schema} 的 70 项里
     * <b>一个都没有</b> {@code org_name} —— 不给值的话，
     * 平台自己生成的预置模板会印出 {@code 【缺值】org_name}
     */
    @Resource
    private TenantApi tenantApi;

    // ==================== 成文 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public QlzgReportComposeResult.Composed compose(Long reportId) {
        QlzgReportDO report = reportService.validateReportExists(reportId);
        requireComposable(report);

        // 🔴 第二次、也是最后一次回填依据表的 report_id，理由见接口注释
        int bound = reportService.bindEvidence(reportId, report.getSubjectId());

        // 🔴 底版一律是【本报告钉住的那一版】，不是模板的当前版，见接口注释
        QlzgTemplateVersionDO version =
                templateDesignService.getVersion(report.getTemplateVersionId());
        byte[] templateBytes = templateDesignService.readVersionBytes(report.getTemplateVersionId());

        QlzgPlaceholderScanner.ScanResult scan = scan(templateBytes, version.getId());
        Map<String, QlzgReportFieldDO> fieldsByKey =
                QlzgReportRenderModel.indexByFieldKey(reportFieldMapper.selectListByReportId(reportId));
        QlzgProjectDO project = projectService.validateProjectExists(report.getProjectId());
        List<QlzgParamSchemaItem> paramSchema =
                categoryService.getParamSchemaItems(project.getCategoryCode(), null);
        CalcFacts facts = loadCalcFacts(report);

        QlzgReportRenderModel.Result rendered = QlzgReportRenderModel.build(
                scan.distinct(),
                QlzgFieldMapping.fromMap(version.getFieldMappingSnapshot()),
                fieldsByKey,
                QlzgReportRenderModel.indexParamByKey(paramSchema),
                reportScalars(report),
                blocks(report, paramSchema, facts),
                tables(facts));

        QlzgDocxRenderer.RenderOutcome outcome =
                QlzgDocxRenderer.render(templateBytes, rendered.model());
        if (!outcome.success()) {
            // 🔴 渲染失败【要】抛，与模板设计器的预览相反：那边「哪一处残留了」
            //    是要显示给评估师看的东西，而这边失败的是一份要交出去的报告，
            //    没有「先给他看看坏的那一份」这种处置
            throw exception(REPORT_RENDER_FAILED, outcome.failureReason());
        }

        // ========== 出稿期闸 B：扫【渲染产物】==========
        int remaining = countResiduals(outcome.bytes(), report.getReportNo());
        int scanHits = countLiteralScanHits(outcome.bytes(), report.getReportNo());
        List<String> reserved = reservedKeys(scan);
        if (!reserved.isEmpty()) {
            // 🔴 D15⑥：说清楚，而不是不吭声地留白
            log.info("[compose][报告({}) 用的模板版本({}) 声明了签章位 {}，"
                            + "公章位已预留，签章功能在 I30]",
                    report.getReportNo(), version.getId(), reserved);
        }

        Long replacedFileId = report.getWordFileId();
        String fileName = composeFileName(report, version);
        FileRespDTO stored = fileApi.uploadFile(outcome.bytes(), fileName, DIRECTORY_PREFIX,
                QlzgDocxIo.DOCX_CONTENT_TYPE, FileBizTypeEnum.QLZG_REPORT.getBizType());
        // 🔴 一律单列更新而不是整行 updateById：本行的 ext_json 挂着
        //    JacksonTypeHandler，而整行写回要把读出来的那一整份原样送回去，
        //    多一处「读到的与写回的不是同一份」的机会。
        //    ⚠️ 但三个计数【必须】在同一次 UPDATE 里写完，
        //       理由见 QlzgReportMapper#updateComposeCounts 的注释
        reportMapper.updateWordFileId(reportId, stored.getId());
        // 🔴 第三个数是 rendered.missing() 的【个数】，不是纸面出现次数，
        //    也不与前两个相加 —— 它俩认花括号、它认【缺值】/【未映射】，三者互不相交。
        //    定稿闸按它单独拦（REPORT_VALUE_MISSING），理由见
        //    QlzgReportDO#getValueMissingCount() 的注释
        reportMapper.updateComposeCounts(reportId, remaining, scanHits, rendered.missing().size());
        // 🔴 清「成文之后又改过值」这个标记：此刻那份 Word 就是库里的值。
        //    定稿那道闸（REPORT_COMPOSE_STALE）读的就是它 ——
        //    少了这一次清零，评估师改一格值之后就<b>再也</b>定不了稿，
        //    而报错指着「重新成文」，他刚成过文
        reportMapper.updateComposeStale(reportId, false);

        if (remaining > 0 || scanHits > 0) {
            // 🔴 只 WARN 不抛，理由见 QlzgReportComposeResult 类注释第一段：
            //    拦下出稿的是定稿那一步，而这里拦的话评估师永远看不到那份
            //    印着【缺值】的 Word，也就永远不知道缺在哪一节
            // 🔴 两个计数【都要】在条件里：poi-tl 扫不到名字语法不合规的占位符
            //    （{{building-area}} 这类），只看 remaining 的话那一批会静默印到纸上，
            //    而这条 WARN 是成文期唯一能看见它们的地方（下一次看见是 R10 命中）
            log.warn("[compose][报告({}) 成文完成，但产物上还残留占位符（poi-tl 语法 {} 个、"
                            + "字面量扫描 {} 处），定稿会被拦]",
                    report.getReportNo(), remaining, scanHits);
        }
        if (!rendered.missing().isEmpty()) {
            // 🔴 与上面那条【分开】打，且措辞不同：那一条的修法是去改模板，
            //    这一条的修法是去填值 / 去映射面板绑字段。合成一条 WARN 的话，
            //    评估师会照着「搜『{{』」去搜一份纸上没有花括号的报告
            log.warn("[compose][报告({}) 有 {} 个模型键取不到值（纸上显示为【缺值】或【未映射】），"
                            + "定稿会被拦：{}]",
                    report.getReportNo(), rendered.missing().size(), rendered.missing());
        }
        log.info("[compose][报告({}) 模板版本({}) → 文件({}) {} 依据回填 {} 条 残留 {}+{} 个 缺值 {} 个]",
                report.getReportNo(), version.getId(), stored.getId(), fileName, bound,
                remaining, scanHits, rendered.missing().size());

        ReadUrl url = readUrlOf(stored, FileUsageActionEnum.DOWNLOAD, reportId);
        return new QlzgReportComposeResult.Composed(reportId, report.getReportNo(), stored.getId(),
                fileName, url.url(), url.presigned(), url.expireSeconds(),
                remaining, rendered.missing(), reserved, replacedFileId);
    }

    // ==================== 下载 ====================

    @Override
    public QlzgReportComposeResult.WordFile getWordFileUrl(Long reportId) {
        QlzgReportDO report = reportService.validateReportExists(reportId);
        if (report.getWordFileId() == null) {
            throw exception(REPORT_WORD_FILE_MISSING, report.getReportNo());
        }
        FileRespDTO file = requireFile(report.getWordFileId());
        // 🔴 在「点击那一刻」计量，与 QlzgMaterialServiceImpl#getReadUrl 同一条口径：
        //    成文了但从来没人下载的报告，流量是 0。
        //    计量本身由 FileServiceImpl#presignGetUrl 落（§11.14.1 判据 3），这里只声明用途
        ReadUrl url = readUrlOf(file, FileUsageActionEnum.DOWNLOAD, report.getId());

        boolean finalized = QlzgReportStatusEnum.FINALIZED.getStatus().equals(report.getStatus());
        return new QlzgReportComposeResult.WordFile(reportId, report.getReportNo(),
                report.getWordFileId(), file.getName(), file.getSize(), url.url(), url.presigned(),
                url.expireSeconds(), finalized,
                report.getPlaceholderRemaining());
    }

    // ==================== 渲染模型的三路数据 ====================

    /**
     * 报告级标量：{@code org_name} / {@code report_no} / {@code report_title}
     *
     * <p>🔴 机构名取不到时<b>不塞</b>而不是塞空串：{@code QlzgReportRenderModel}
     * 会把它记进 {@code missing} 并渲成 {@code 【缺值】org_name}。
     * 塞空串的话页眉上是一块空白，而空白与「机构行没了」在纸面上分不出来
     */
    private Map<String, String> reportScalars(QlzgReportDO report) {
        Map<String, String> scalars = new LinkedHashMap<>();
        String orgName = tenantApi.getTenantName(TenantContextHolder.getRequiredTenantId());
        if (orgName != null && !orgName.isBlank()) {
            scalars.put(QlzgTemplateModelKeys.REPORT_ORG_NAME, orgName);
        }
        scalars.put(QlzgTemplateModelKeys.REPORT_NO, report.getReportNo());
        scalars.put(QlzgTemplateModelKeys.REPORT_TITLE, report.getTitle());
        return scalars;
    }

    /**
     * 区块对的数据：{@code sections} 与 {@code special_items}
     *
     * <p>🔴 平台预置的两份模板<b>不含区块对</b>（{@code QlzgPlatformTemplateFactory}
     * 一个 {@code ?} 都没写），所以这两路数据在 MVP 的主路径上是空的。
     * 但 {@code QlzgTemplateModelKeys} 把它们列成了合法键，
     * 机构自己的模板就能写 —— 写了却拿不到数据的话，poi-tl 的 {@code ClearHandler}
     * 会把整个区块体<b>清空</b>，纸面上是一处留白，而「留白不是残留」，
     * 出稿期闸 B 扫不出来。所以这里照 §11.17.2 把两路都组装出来。
     *
     * <p>{@code section_body} = 这一节下所有字段行按 {@code sort} 拼起来的正文
     * （🔴 {@code qlzg_report_section} <b>没有</b>正文列，一节的散文就住在
     * {@code qlzg_report_field} 里 {@code section_id} 指过来的那些行上）。
     * <p>{@code special_items} = 各次测算的<b>强制披露项</b>
     * （{@code output_snapshot.disclosures}，例如成本法恒有一条
     * 「结果只含建筑物不含土地」）。键名当标题、内容当正文。
     */
    private Map<String, List<Map<String, Object>>> blocks(
            QlzgReportDO report, List<QlzgParamSchemaItem> paramSchema, CalcFacts facts) {
        Map<String, List<Map<String, Object>>> blocks = new LinkedHashMap<>();
        blocks.put(QlzgTemplateModelKeys.BLOCK_SECTIONS,
                sectionBlocks(report.getId(), paramSchema));
        blocks.put(QlzgTemplateModelKeys.BLOCK_SPECIAL_ITEMS, facts.disclosures());
        return blocks;
    }

    private List<Map<String, Object>> sectionBlocks(Long reportId,
                                                    List<QlzgParamSchemaItem> paramSchema) {
        List<QlzgReportSectionDO> sections = reportSectionMapper.selectListByReportId(reportId);
        if (sections.isEmpty()) {
            return Collections.emptyList();
        }
        // 🔴 按节分组要重新走一遍字段行，不能复用 indexByFieldKey 那份索引：
        //    索引是「一个键一行」（同一个键在两个节里各有一行时只留 sort 小的那一行），
        //    而区块体要的是【这一节的全部行】，用那份索引会漏
        Map<Long, List<QlzgReportFieldDO>> bySection = new LinkedHashMap<>();
        for (QlzgReportFieldDO field : reportFieldMapper.selectListByReportId(reportId)) {
            if (field.getSectionId() != null) {
                bySection.computeIfAbsent(field.getSectionId(), key -> new ArrayList<>()).add(field);
            }
        }
        Map<String, QlzgParamSchemaItem> paramByKey =
                QlzgReportRenderModel.indexParamByKey(paramSchema);
        List<Map<String, Object>> items = new ArrayList<>(sections.size());
        for (QlzgReportSectionDO section : sections) {
            // 🔴 拷一份再排：getOrDefault 的兜底值是不可变空清单，直接 sort 是踩着
            //            「空清单排序不会调 set」这个实现细节过日子
            List<QlzgReportFieldDO> rows =
                    new ArrayList<>(bySection.getOrDefault(section.getId(), List.of()));
            rows.sort(Comparator.comparingInt(QlzgReportComposeServiceImpl::sortOf));
            StringBuilder body = new StringBuilder();
            for (QlzgReportFieldDO row : rows) {
                String text = QlzgReportValueFormatter.format(row, paramByKey.get(row.getFieldKey()));
                if (text == null || text.isBlank()) {
                    continue;
                }
                if (!body.isEmpty()) {
                    body.append('\n');
                }
                body.append(text);
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("section_code", section.getSectionCode());
            item.put("section_title", section.getSectionTitle());
            item.put("section_body", body.toString());
            item.put("clause_ref", section.getClauseRef());
            items.add(item);
        }
        return items;
    }

    private static int sortOf(QlzgReportFieldDO field) {
        return field.getSort() == null ? 0 : field.getSort();
    }

    /**
     * 两张结构表的数据
     *
     * <p>🔴 恒返回<b>两个键都在</b>的 Map，哪怕这份报告还没有结果确定行：
     * 那样表格会渲成「只有表头」，而「本报告没有选用任何可比案例」
     * 是一个<b>业务事实</b>，不是「引擎没能组装出这张表」——
     * 后者由 {@code QlzgReportRenderModel} 记进 {@code missing} 并整个跳过这个键。
     * 两者在纸面上都是空表，但只有一种是可交付的
     */
    private Map<String, String[][]> tables(CalcFacts facts) {
        Map<String, String[][]> tables = new LinkedHashMap<>();
        tables.put(QlzgTemplateModelKeys.TABLE_CASE,
                QlzgReportTableBuilder.caseTable(facts.caseRows()));
        tables.put(QlzgTemplateModelKeys.TABLE_CALC,
                QlzgReportTableBuilder.calcTable(facts.calcRows()));
        return tables;
    }

    // ==================== 测算事实（全部来自冻结快照） ====================

    /**
     * 一次成文要用到的测算侧事实
     *
     * @param caseRows    案例对比表的行，按冻结 {@code case_set} 的顺序
     * @param calcRows    测算过程表的行，含末尾「最终结论」那几行
     * @param disclosures 强制披露项，喂给 {@code {{?special_items}}}
     */
    private record CalcFacts(List<QlzgReportTableBuilder.CaseRow> caseRows,
                             List<QlzgReportTableBuilder.CalcRow> calcRows,
                             List<Map<String, Object>> disclosures) {

        static CalcFacts empty() {
            return new CalcFacts(List.of(), List.of(), List.of());
        }
    }

    private CalcFacts loadCalcFacts(QlzgReportDO report) {
        // 🔴 局部变量沿用原来的字段名，为的是下面那一大段一个字都不用改
        QlzgCalcResultService calcResultService = calcResultServiceProvider.getIfAvailable();
        QlzgCalculationService calculationService = calculationServiceProvider.getIfAvailable();
        if (calcResultService == null || calculationService == null) {
            // 🔴 退化形态：没有测算模块 → 案例对比表与测算过程表【本来就没有数据源】。
            //    §2.6.2 对关掉 calc 的描述是「测算由客户在自己系统里做，结果当参数传进来」，
            //    而传进来的参数走 qlzg_param（core），在正文里以【字段值】出现，不进这两张表。
            //    所以这里返回 empty() 不是「数据丢了」，与下面那条
            //    「还没有结果确定行」的分支是同一个出口、同一句话：两张结构表只有表头
            // ⚠️ 打 INFO 不打 WARN：WARN 意味着「有人该去看看」，而这个形态下
            //    每一次成文都会走到这里，一天几百条 WARN 会把真正该看的那些冲掉
            log.info("[loadCalcFacts][报告({}) 所在的部署没有装配测算模块，两张结构表只有表头]",
                    report.getReportNo());
            return CalcFacts.empty();
        }
        // 🔴 走 selectLatestBySubjectId（Service 里那一条），不走 qlzg_calculation.result_value：
        //    「当前结论 = ORDER BY id DESC LIMIT 1，不是唯一那一行」这条口径
        //    写在 QlzgCalcResultService 的类注释里，在这里重抄一遍就是第二份口径
        QlzgCalcResultRespVO result =
                calcResultService.getLatestCalcResultRespVOBySubjectId(report.getSubjectId());
        if (result == null || result.getParticipants() == null
                || result.getParticipants().isEmpty()) {
            // 🔴 不抛：「先建报告、后做结果确定」是正常路径，
            //    而硬性要求落在定稿那一刻（I4-e），在那里抛才有出口
            log.warn("[loadCalcFacts][报告({}) 的标的({}) 还没有结果确定行，两张结构表只有表头]",
                    report.getReportNo(), report.getSubjectId());
            return CalcFacts.empty();
        }

        List<QlzgReportTableBuilder.CalcRow> calcRows = new ArrayList<>();
        List<FrozenCase> frozenCases = new ArrayList<>();
        List<Map<String, Object>> disclosures = new ArrayList<>();
        for (QlzgCalcResultRespVO.Participant participant : result.getParticipants()) {
            if (participant == null || participant.getCalculationId() == null) {
                continue;
            }
            QlzgCalculationDetailRespVO detail =
                    calculationService.getCalculationDetail(participant.getCalculationId());
            if (detail == null) {
                continue;
            }
            String methodName = participant.getMethodName() == null
                    ? participant.getMethodCode() : participant.getMethodName();
            for (QlzgCalculationDetailRespVO.Step step : nullSafe(detail.getSteps())) {
                if (step == null) {
                    continue;
                }
                calcRows.add(new QlzgReportTableBuilder.CalcRow(methodName, step.getLabel(),
                        plain(step.getOutput()), step.getFormulaText()));
            }
            frozenCases.addAll(frozenCasesOf(detail));
            disclosures.addAll(disclosuresOf(detail));
        }
        calcRows.addAll(finalRows(result));

        return new CalcFacts(caseRows(frozenCases), calcRows, disclosures);
    }

    /**
     * 从<b>冻结</b>的 {@code input_snapshot.case_set[]} 里取数，
     * 并顺手把同一次测算的 {@code output_snapshot.steps[]} 里
     * {@code case_<案例编号>} 那几步的修正后单价配上去
     */
    private List<FrozenCase> frozenCasesOf(QlzgCalculationDetailRespVO detail) {
        Map<String, Object> input = detail.getCalculation() == null ? Map.of()
                : QlzgCalculationServiceImpl.asMap(detail.getCalculation().getInputSnapshot());
        Object raw = input.get(IN_KEY_CASE_SET);
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            return List.of();
        }
        Map<Long, BigDecimal> adjustedByCaseId = adjustedUnitPrices(detail);
        List<FrozenCase> rows = new ArrayList<>(list.size());
        for (Object one : list) {
            if (!(one instanceof Map<?, ?> frozen)) {
                continue;
            }
            Long caseId = QlzgCalculationServiceImpl.asLong(frozen.get(CASE_KEY_CASE_ID));
            if (caseId == null) {
                continue;
            }
            rows.add(new FrozenCase(caseId,
                    QlzgCalculationServiceImpl.asBigDecimal(frozen.get(CASE_KEY_BUILDING_AREA)),
                    QlzgCalculationServiceImpl.asBigDecimal(frozen.get(CASE_KEY_UNIT_PRICE)),
                    adjustedByCaseId.get(caseId)));
        }
        return rows;
    }

    /**
     * 🔴 修正后单价<b>只</b>在这里取，取的是引擎当时写进
     * {@code output_snapshot.steps[]} 的那一个（{@code code = "case_" + 案例编号}）
     *
     * <p>不在报告里重算，理由见类注释第一段：重算就是市场比较法修正链的第二份实现
     */
    private static Map<Long, BigDecimal> adjustedUnitPrices(QlzgCalculationDetailRespVO detail) {
        Map<Long, BigDecimal> adjusted = new LinkedHashMap<>();
        for (QlzgCalculationDetailRespVO.Step step : nullSafe(detail.getSteps())) {
            if (step == null || step.getCode() == null || !step.getCode().startsWith("case_")) {
                continue;
            }
            Long caseId = parseCaseId(step.getCode());
            if (caseId != null) {
                adjusted.put(caseId, step.getOutput());
            }
        }
        return adjusted;
    }

    /** 认不出来就返回 {@code null}，那一格随后渲成 {@code 【缺值】}，不猜 */
    private static Long parseCaseId(String code) {
        try {
            return Long.valueOf(code.substring("case_".length()));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 案例对比表的行：数值取冻结口径，<b>标签</b>（坐落、成交日期）取案例行当前值
     */
    private List<QlzgReportTableBuilder.CaseRow> caseRows(List<FrozenCase> frozen) {
        if (frozen.isEmpty()) {
            return List.of();
        }
        Set<Long> ids = new LinkedHashSet<>();
        frozen.forEach(one -> ids.add(one.caseId()));
        Map<Long, QlzgCaseDO> cases = new LinkedHashMap<>();
        for (QlzgCaseDO one : caseMapper.selectVisibleByIds(
                TenantContextHolder.getRequiredTenantId(), ids)) {
            cases.put(one.getId(), one);
        }
        List<QlzgReportTableBuilder.CaseRow> rows = new ArrayList<>(frozen.size());
        for (FrozenCase one : frozen) {
            QlzgCaseDO item = cases.get(one.caseId());
            // 🔴 item 为 null 时坐落与成交日期渲成【缺值】而不是空串：
            //    案例被删过（或跨租户不可见）是必须被看见的，
            //    而一份印着空坐落的对比表看着像是模板坏了
            rows.add(new QlzgReportTableBuilder.CaseRow(one.caseId(),
                    item == null ? null : item.getAddress(),
                    item == null ? null : item.getTransactionDate(),
                    one.buildingArea(), one.unitPrice(), one.adjustedUnitPrice()));
        }
        return rows;
    }

    private List<Map<String, Object>> disclosuresOf(QlzgCalculationDetailRespVO detail) {
        Map<String, Object> raw = detail.getDisclosures();
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> items = new ArrayList<>(raw.size());
        raw.forEach((key, value) -> {
            if (value == null) {
                return;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("item_title", key);
            item.put("item_body", String.valueOf(value));
            items.add(item);
        });
        return items;
    }

    /**
     * 测算过程表末尾那几行：结论值、单价、大写、定案理由
     *
     * <p>🔴 大写金额<b>直接抄</b> {@code qlzg_calc_result.final_value_in_words}，
     * 不在这里再生成一次：R07 比的就是「大写与小写是不是同一个数」，
     * 而两处各生成一次的话，比的是两份实现的自洽，不是报告与结论的自洽
     */
    private static List<QlzgReportTableBuilder.CalcRow> finalRows(QlzgCalcResultRespVO result) {
        List<QlzgReportTableBuilder.CalcRow> rows = new ArrayList<>(4);
        rows.add(new QlzgReportTableBuilder.CalcRow(METHOD_FINAL, "评估单价",
                plain(result.getFinalUnitPrice()), result.getUnitPriceBasis()));
        rows.add(new QlzgReportTableBuilder.CalcRow(METHOD_FINAL, "评估值",
                plain(result.getFinalValue()), result.getCombineFormulaText()));
        rows.add(new QlzgReportTableBuilder.CalcRow(METHOD_FINAL, "评估值（大写）",
                result.getFinalValueInWords(), result.getDeterminationReason()));
        return rows;
    }

    /** 一条冻结案例。🔴 全部字段来自 {@code input_snapshot} / {@code output_snapshot} */
    private record FrozenCase(Long caseId, BigDecimal buildingArea, BigDecimal unitPrice,
                              BigDecimal adjustedUnitPrice) {
    }

    // ==================== 内部：小工具 ====================

    private void requireComposable(QlzgReportDO report) {
        // 🔴 判据是 QlzgReportStatusEnum#editable()，与 QlzgReportFieldServiceImpl 共用一处 ——
        //    两边各写一个状态清单的话，I30 加状态时必然只改一边
        QlzgReportStatusEnum status = QlzgReportStatusEnum.of(report.getStatus());
        if (status != null && status.editable()) {
            return;
        }
        if (status == QlzgReportStatusEnum.FINALIZED) {
            // 🔴 定稿之后不许重渲染：那会把已经交出去的字节换掉，
            //    而报告号没变、库里也没有任何一行记录这件事
            throw exception(REPORT_COMPOSE_NOT_ALLOWED, report.getReportNo(), "已定稿");
        }
        throw exception(REPORT_COMPOSE_NOT_ALLOWED, report.getReportNo(),
                status == null ? "状态不可识别（" + report.getStatus() + "）" : status.getDescription());
    }

    private QlzgPlaceholderScanner.ScanResult scan(byte[] templateBytes, Long versionId) {
        // 🔴 扫描要一份 XWPFDocument，渲染要一份字节，两者刻意分开取：
        //    poi-tl 的 TemplateResolver 会【就地】重写 run 结构，
        //    所以扫描用过的那份文档绝不能拿去渲染，更不能存回模板
        try (XWPFDocument document = QlzgDocxIo.open(templateBytes)) {
            return QlzgPlaceholderScanner.scan(document);
        } catch (IOException e) {
            log.warn("[scan][模板版本({}) 的 docx 打不开]", versionId, e);
            throw exception(TEMPLATE_PARSE_FAILED, e.getMessage());
        }
    }

    private int countResiduals(byte[] renderedBytes, String reportNo) {
        try {
            List<QlzgPlaceholder> residuals = QlzgDocxRenderer.residuals(renderedBytes);
            if (!residuals.isEmpty()) {
                log.warn("[countResiduals][报告({}) 的渲染产物上还留着 {} 处占位符：{}]",
                        reportNo, residuals.size(),
                        residuals.stream().map(QlzgPlaceholder::source).toList());
            }
            return residuals.size();
        } catch (IOException e) {
            // 🔴 产物读不回来时【不能】当成 0：0 意味着闸 B 放行，
            //    而真相是「我们根本不知道纸上印着什么」。
            //    与 QlzgTemplateGateB#runRehearsal 对同一件事的处置一致
            throw exception(REPORT_RENDER_FAILED, "渲染产物读不回来，无法核对占位符：" + e.getMessage());
        }
    }

    /**
     * 🔴 R10 的<b>第二个</b>探测器：用字面量 {@code &#123;&#123;} / {@code &#125;&#125;} 配对扫渲染产物
     *
     * <p>与 {@link #countResiduals} 刻意<b>不合并</b>：那个数的是 poi-tl 认得的语法，
     * 这个数的是人眼看得见的括号配对。poi-tl 的名字正则扫不到
     * {@code &#123;&#123;building-area&#125;&#125;}（连字符）、{@code &#123;&#123; right_type &#125;&#125;}（空格）、
     * {@code &#123;&#123;building_area&#125;}（少一个右括号）这三种写法，
     * 它们渲染后<b>原样印在法定报告上</b>且不抛异常、不打日志 ——
     * 所以 {@code remaining == 0} 单独不能证明纸上干净。
     * 详见 {@link QlzgReportDO#getPlaceholderScanHits()} 与脚本 21 第 2 节。
     *
     * <p>🔴 扫的是<b>产物</b>而不是模板：成文流程此前只在模板上跑过 scanner，
     * 算出来的东西从没被用来核对交付物。
     *
     * <p>⚠️ {@code scan} 会就地重写 run 结构（poi-tl 干的，本仓拦不住），
     * 所以这里从字节<b>另开</b>一份文档、用完即丢，绝不把扫过的那份存回去 ——
     * 存回去等于平台悄悄改了评估师排好的版式（§11.17.1 划的那条界）。
     */
    private int countLiteralScanHits(byte[] renderedBytes, String reportNo) {
        try (XWPFDocument document = QlzgDocxIo.open(renderedBytes)) {
            int hits = QlzgPlaceholderScanner.scan(document).totalOccurrences();
            if (hits > 0) {
                log.warn("[countLiteralScanHits][报告({}) 的渲染产物上按字面量扫出 {} 处占位符]",
                        reportNo, hits);
            }
            return hits;
        } catch (IOException e) {
            // 🔴 与 countResiduals 同一条纪律：读不回来【不能】当成 0
            throw exception(REPORT_RENDER_FAILED,
                    "渲染产物读不回来，无法按字面量核对占位符：" + e.getMessage());
        }
    }

    /** 模板声明了、而 I30 之前刻意不给数据的那些键（三个签章位） */
    private static List<String> reservedKeys(QlzgPlaceholderScanner.ScanResult scan) {
        Set<String> present = new LinkedHashSet<>();
        for (QlzgPlaceholder placeholder : scan.occurrences()) {
            present.add(placeholder.name());
        }
        List<String> reserved = new ArrayList<>();
        for (String key : QlzgTemplateModelKeys.reservedUntilSignIteration()) {
            if (present.contains(key)) {
                reserved.add(key);
            }
        }
        return reserved;
    }

    /**
     * 成稿的文件名
     *
     * <p>🔴 <b>不需要</b>消毒，与 {@code QlzgTemplateDesignServiceImpl#safeFileName} 相反：
     * 那一段的名字来自评估师，而这里三段全是服务端自己产的
     * （发号器生成的报告号、枚举里的中文描述、整数版本号），
     * 一段客户端输入都没有。多写一遍消毒只会让读的人以为报告号能被前端指定
     */
    private static String composeFileName(QlzgReportDO report, QlzgTemplateVersionDO version) {
        QlzgReportTypeEnum type = QlzgReportTypeEnum.of(report.getReportType());
        String typeText = type == null ? report.getReportType() : type.getDescription();
        return report.getReportNo() + "-" + typeText + "-v"
                + (report.getVersionNo() == null ? 1 : report.getVersionNo())
                + "-t" + version.getVersionNo() + QlzgDocxIo.DOCX_EXTENSION;
    }

    /**
     * 🔴 {@code toPlainString} 而不是 {@code toString}：
     * 后者对很小或很大的数会给科学计数法（{@code 1.2E+7}），
     * 而那串字面量会原样印在报告上
     */
    private static String plain(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }

    private static <T> List<T> nullSafe(List<T> list) {
        return list == null ? Collections.emptyList() : list;
    }

    private FileRespDTO requireFile(Long fileId) {
        List<FileRespDTO> files = fileApi.getFileList(List.of(fileId));
        if (files.isEmpty()) {
            // 🔴 getFileList 对「不存在」与「跨租户不可见」都只返回空列表、从不抛，
            //    所以它【不能】当存在性检查用 —— 空列表在这里就是「读不出来」
            throw exception(REPORT_WORD_FILE_MISSING, String.valueOf(fileId));
        }
        return files.get(0);
    }

    /**
     * @param url           读取地址
     * @param presigned     🔴 {@code false} = 非 S3 存储，{@code url} 是那条中转路由（带 {@code relay_token}）
     *                      而不是对象存储直链。⚠️ 它<b>不是</b>「成功与否」，
     *                      {@code false} 是能力回落（方案 D19①：「这是存储介质的物理事实，不是缺陷」）
     * @param expireSeconds 实际生效的有效期。🔴 两种形态<b>都有值</b>：直链是对象存储签名的时效，
     *                      中转是令牌的时效，都夹在 60–300 秒内（方案 D19③）。
     *                      所以前端判「要不要提示过期」的条件是这一列非空，<b>不是</b> {@code presigned}
     */
    private record ReadUrl(String url, boolean presigned, Integer expireSeconds) {
    }

    /**
     * 签一个读取地址，顺带把这次签发计量掉
     *
     * <p>🔴 计量在 {@code FileServiceImpl#presignGetUrl} 那一处落（§11.14.1 判据 3），
     * 调用方<b>不要</b>再自己补一行 INTENT：同一次点击两行，账单上就是收两次钱，
     * 而其中一行永远匹配不上对象存储的访问日志，于是它被解释成「暂估」——
     * 一个听起来完全合理的说法，把重复计费藏起来。
     *
     * @param action 🔴 {@code DOWNLOAD} 与 {@code PREVIEW} 在账单上是两行、两个价，
     *               由这里的调用方在 Java 代码里写死，不接受任何来自请求体的值
     * @param bizId  归因用的业务主键，本类一律填 {@code qlzg_report.id}
     */
    private ReadUrl readUrlOf(FileRespDTO file, FileUsageActionEnum action, Long bizId) {
        // 🔴 这里【不 catch UnsupportedOperationException】：非 S3 介质的回落已经在
        //    FileServiceImpl#presignGetUrl 内部做掉了 —— 它当场铸一枚一次性中转令牌，
        //    返回的 url 是「那条中转路由 + relay_token」，presigned = false、expireSeconds 照样有值。
        //    这不是降级、不是异常路径，私有化部署（多为 LOCAL）天天走它。
        //    ⚠️ 以前这里 catch 住之后回的是【不带令牌的裸 url】，而那条路由的老判据
        //    「存储器不支持 presign 就放行」让它照样能下 —— 那就是缺陷 #111（跨租户匿名下载洞）：
        //    洞的一半在 infra 的判据里，另一半在这里等四处 catch 里，删掉任何一半都堵不上
        FilePresignedGetRespDTO presigned = fileApi.presignGetUrl(file.getUrl(), READ_URL_EXPIRE_SECONDS,
                FileUsagePresignContext.of(action, bizId)
                        .setClientType(clientTypeResolver.resolve().getClientType()));
        return new ReadUrl(presigned.getUrl(), presigned.isPresigned(), presigned.getExpireSeconds());
    }

}
