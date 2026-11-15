package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.infra.api.file.FileApi;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedGetRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileUsagePresignContext;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgReviewRuleDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateVersionDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.reviewrule.QlzgReviewRuleMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.template.QlzgTemplateMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.template.QlzgTemplateVersionMapper;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleDemandedSections;
import cn.enlev.ainb.module.qlzg.enums.QlzgClosureFindingTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgMappingBoundByEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgPlaceholderClosureStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWorkModeEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgDocxIo;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholder;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholderScanner;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.hutool.core.io.IoUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_TYPE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_CHANGE_NOTE_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_CURRENT_VERSION_INCONSISTENT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_DELETE_HAS_PUBLISHED_VERSION;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_FILE_NOT_READABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_MAPPING_EDIT_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_NO_DOCX;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_PARSE_FAILED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_PLACEHOLDER_NOT_CLOSED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_PLATFORM_GENERATE_FAILED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_PLATFORM_NOT_EDITABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_REPORT_TYPE_NOT_DOCX;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_VERSION_NOT_EXISTS;

/**
 * {@link QlzgTemplateDesignService} 的实现 —— 全部纪律写在那个接口的类注释里，这里只记<b>落地时</b>的几条
 *
 * <h3>🔴 写存储<b>在事务外</b>，写库在事务内，顺序是刻意的</h3>
 * 发布要往 {@code infra_file} 写两个文件（版本原件 + 样例渲染件），再在一个事务里写三处库。
 * 反过来（先开事务、事务里写存储）的话，一次 S3 超时会把数据库连接<b>按住几十秒</b>，
 * 而连接池只有几十个 —— 一次存储抖动就能让整个后端拒绝服务。
 * 现在这个顺序的失败形态是「字节写好了、库没写上」：磁盘上多两个没有引用的文件，
 * 客户确实占了那么多空间，{@code StorageSnapshotJob} 的存量快照算得出来，
 * 而 I6 的清理任务按 {@code biz_type} 就能回收。这是<b>可查的</b>。
 * 与 {@code QlzgMaterialServiceImpl#uploadRelay} 是同一条纪律、同一段理由。
 *
 * <h3>🔴 读平台公共模板的字节必须 {@code executeIgnore}，写库<b>不能</b></h3>
 * {@code FileDO} 挂着 {@code @TenantIgnore}，租户插件对它<b>既不补 WHERE 也不补 INSERT 列</b>，
 * 归属靠 {@code FileServiceImpl} 自己 {@code setTenantId(TenantContextHolder.getTenantId())}。
 * 而 {@code isFileVisible} 只认「相等或为 NULL」—— 它<b>不认</b>「平台行」这个概念，
 * 所以一份 {@code tenant_id = 0} 的平台模板 docx 对<b>每一个</b>机构都不可见，
 * 表现是「每个新机构的第一份报告都失败」。所以读它的字节<b>必须关拦截</b>。
 *
 * <p>🔴 而<b>写库一律不关</b>：{@code validateEditable} 已经确认过这一行属于当前租户，
 * 让拦截器再补一次 {@code AND tenant_id = ?} 是<b>第二道</b>防线 ——
 * 哪天 {@code validateEditable} 被改坏了，UPDATE 会命中 0 行而不是改掉平台行。
 * 一个静默的 0 行比一次误写好查得多。
 *
 * <h3>🔴 文件名<b>必须消毒</b>，它是评估师给的、而它会进对象存储的 key</h3>
 * 见 {@link #safeFileName}。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgTemplateDesignServiceImpl implements QlzgTemplateDesignService {

    /**
     * 模板 docx 在对象存储里的目录
     *
     * <p>🔴 与 {@code QlzgMaterialServiceImpl#DIRECTORY_PREFIX} 同一条纪律：
     * 目录规则是<b>服务端的实现细节</b>，不由前端传。
     * 让前端传目录的话，「按 {@code biz_type} + 前缀回收预览件」这个 I6 的清理任务
     * 就没有一个可信的前缀可扫
     *
     * <p>🔴🔴 但<b>结尾不能带 {@code /}</b>，这一条与资料那侧<b>刻意不同</b>，
     * 别为了「统一」把它补回去：资料那一份是拿去<b>再拼</b>
     * {@code {projectId}/{文件夹}}的字符串前缀，拼完自然没有结尾斜杠；
     * 而这一份是<b>整个目录</b>，原样交给 {@code FileApi#uploadFile} 的
     * {@code directory} 形参 —— infra 的 {@code FilePathUtils#validateDirectory}
     * 按 {@code /} 切段后逐段判空，结尾那个斜杠切出一个<b>空段</b>，
     * 于是抛 {@code 1001003003 文件路径不正确}。
     * 表现是「设计器上传任何 docx 都失败」，与文件内容、体量、名字全都无关，
     * 而 infra 那句报错既不说哪个文件、也不说该改成什么。
     * （连接符由 infra 自己加：{@code generateUploadPath} 里是 {@code directory + "/" + name}。）
     */
    static final String DIRECTORY_PREFIX = "qlzg/template";

    /**
     * 读取地址的<b>请求</b>有效期（秒）
     *
     * <p>🔴 这是请求值不是承诺值：infra 会把它夹进 {@code [60, 300]}（§1.9 坑 P2），
     * 实际生效值随响应回来。RespVO 上那个 {@code expireSeconds} 一律填
     * {@link ReadUrl#expireSeconds()}，🔴 不要填这个常量 ——
     * 前端拿它去算「还能用多久」，填大了的表现是「明明没过期却 403」。
     */
    private static final int READ_URL_EXPIRE_SECONDS = 300;

    /**
     * 🔴 对象存储的 key 里不能出现的字符（Windows 文件名禁用集 + 路径分隔符）
     */
    private static final String ILLEGAL_NAME_CHARS = "\\/:*?\"<>|";

    private static final int MAX_FILE_NAME_LENGTH = 120;

    /**
     * 🔴 报错与面板里最多列几条明细，与 {@code QlzgClosureResult#summarize} 的调用方一致
     */
    private static final int MAX_LISTED_FINDINGS = 5;

    /**
     * 平台重发预置模板时写进 {@code change_note} 的那一句的固定前后缀
     *
     * <p>🔴 中间那一段<b>由实际命中的判据拼出来</b>（见
     * {@link #republishPresetWhenItLagsBehindTheCategory}），不是一句写死的话：
     * 这一版是<b>没有人操作</b>就换掉的，三年后回看版本历史的人只有这一句可读，
     * 而「缺了章节位置」与「章节树升了版本」是两件不同的事、要去改的地方也不同。
     *
     * <p>🔴 拼出来的整句<b>必须</b>非空：{@link #doPublish} 对 {@code versionNo > 1}
     * 强制要求变更说明（{@code TEMPLATE_CHANGE_NOTE_REQUIRED}），
     * 而这一条路上没有任何人在界面上填它。
     * 写一句机器生成的实话，好过为它去松 {@code doPublish} 那条纪律
     */
    private static final String PRESET_REPUBLISH_NOTE_PREFIX =
            "平台按当前的品类定义重新生成了这一版：";
    private static final String PRESET_REPUBLISH_NOTE_SUFFIX =
            "。已经用旧版出的报告不受影响（它们钉的是自己那一版），旧版本行一个字不动";

    @Resource
    private QlzgTemplateMapper templateMapper;
    @Resource
    private QlzgTemplateVersionMapper templateVersionMapper;
    @Resource
    private QlzgCategoryService categoryService;
    /**
     * 🔴 闸 B ② 的第二半要从规则表反推「哪些章节必须有位置」，
     * 读法与复核引擎<b>完全一致</b>（{@code selectRunnableInOrder}）——
     * 两边读的不是一批规则的话，「闸 B 放行的模板」与「引擎判不红的报告」就是两件事，
     * 而那正是本类要消灭的那个故障：模板发布成功、用它出的每一份报告永远定不了稿。
     * 见 {@link QlzgRuleDemandedSections}
     */
    @Resource
    private QlzgReviewRuleMapper reviewRuleMapper;
    @Resource
    private FileApi fileApi;
    @Resource
    private TransactionTemplate transactionTemplate;

    // ==================== 建行与改行 ====================

    @Override
    public Long createTemplate(String templateName, String categoryCode, String reportType,
                               String versionNo) {
        QlzgCategoryDO category = categoryService.validateCategoryUsable(categoryCode);
        QlzgReportTypeEnum type = QlzgReportTypeEnum.of(reportType);
        if (type == null) {
            throw exception(REPORT_TYPE_INVALID, reportType);
        }
        if (!type.rendersFromDocxTemplate()) {
            throw exception(TEMPLATE_REPORT_TYPE_NOT_DOCX, type.getDescription());
        }
        QlzgSectionSchema sectionSchema =
                categoryService.getSectionSchema(category.getCategoryCode());

        QlzgTemplateDO row = new QlzgTemplateDO();
        row.setTemplateName(templateName);
        row.setCategoryCode(category.getCategoryCode());
        row.setReportType(type.getType());
        // 🔴 org_id 与 tenant_id 是「同一件事的两个记法」，必须一起写（见 QlzgTemplateDO 的注释）。
        //    本模块没有 QlzgOrgDO，机构由 system_tenant 承载（一租户一机构），所以归属就是租户号
        row.setOrgId(TenantContextHolder.getRequiredTenantId());
        row.setVersionNo(versionNo);
        row.setSectionSchemaVersion(sectionSchema.schemaVersion());
        row.setSupportsMode(List.of(QlzgWorkModeEnum.M0.getMode()));
        row.setPlaceholderClosureStatus(QlzgPlaceholderClosureStatusEnum.PENDING.getStatus());
        row.setIsPublished(false);
        row.setUsageCount(0);
        templateMapper.insert(row);
        return row.getId();
    }

    @Override
    public void updateTemplate(Long id, String templateName, String versionNo,
                               List<String> supportsMode) {
        QlzgTemplateDO template = validateEditable(id);
        QlzgTemplateDO update = new QlzgTemplateDO();
        update.setId(template.getId());
        boolean changed = false;
        if (StringUtils.hasText(templateName)) {
            update.setTemplateName(templateName.trim());
            changed = true;
        }
        if (StringUtils.hasText(versionNo)) {
            update.setVersionNo(versionNo.trim());
            changed = true;
        }
        if (supportsMode != null) {
            // 🔴 supports_mode 是 json 列，必须走 updateById(entity)：wrapper 的 set()
            //    不带 typeHandler 映射，一个 List 会以 toString 的形式进 json 列，MySQL 直接拒掉
            update.setSupportsMode(validateModes(supportsMode));
            changed = true;
        }
        if (!changed) {
            return;
        }
        templateMapper.updateById(update);
    }

    @Override
    public void deleteTemplate(Long id) {
        QlzgTemplateDO template = validateEditable(id);
        List<QlzgTemplateVersionDO> versions =
                templateVersionMapper.selectListByTemplateId(template.getId());
        if (!versions.isEmpty()) {
            throw exception(TEMPLATE_DELETE_HAS_PUBLISHED_VERSION,
                    template.getTemplateName(), versions.size());
        }
        templateMapper.deleteById(template.getId());
    }

    @Override
    public QlzgTemplateDO getTemplate(Long id) {
        return requireVisible(id);
    }

    @Override
    public List<QlzgTemplateDO> getTemplateList(String categoryCode, boolean onlyPublished) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        List<QlzgTemplateDO> rows = StringUtils.hasText(categoryCode)
                ? templateMapper.selectVisibleListByCategory(tenantId, categoryCode)
                : templateMapper.selectVisibleList(tenantId);
        if (!onlyPublished) {
            return rows;
        }
        // 🔴 过滤在【这里】而不在 Mapper 里，理由见 QlzgTemplateMapper#selectVisibleList：
        //    那一句 filter 在代码里是看得见的，而一个 Mapper 参数迟早有人把 false 的结果喂给选择器
        List<QlzgTemplateDO> published = new ArrayList<>(rows.size());
        for (QlzgTemplateDO row : rows) {
            if (Boolean.TRUE.equals(row.getIsPublished())) {
                published.add(row);
            }
        }
        return published;
    }

    @Override
    public List<QlzgTemplateVersionDO> getVersionList(Long templateId) {
        QlzgTemplateDO template = requireVisible(templateId);
        return templateVersionMapper.selectListByTemplateId(template.getId());
    }

    @Override
    public QlzgTemplateVersionDO getVersion(Long versionId) {
        QlzgTemplateVersionDO version = templateVersionMapper.selectByIdAcrossTenants(versionId);
        if (version == null) {
            throw exception(TEMPLATE_VERSION_NOT_EXISTS);
        }
        // 🔴 可见性判在【模板行】上，理由见接口注释：只查版本行的话，
        //    传一个别家机构的版本编号就能读到它冻结的映射与章节树
        requireVisible(version.getTemplateId());
        return version;
    }

    // ==================== 解析与映射 ====================

    @Override
    public QlzgTemplateDesignResult.Parse parseDocx(Long templateId, byte[] content,
                                                    String fileName) {
        QlzgTemplateDO template = validateEditable(templateId);
        if (content == null || content.length == 0) {
            throw exception(TEMPLATE_PARSE_FAILED, "上传的 docx 是空的");
        }
        QlzgPlaceholderScanner.ScanResult scan = scanBytes(template.getTemplateName(), content);
        // 🔴 字节【原样】存：扫描用的那份文档已经被 TemplateResolver 就地改写过 run 结构，
        //    绝不能序列化回存储，否则评估师下载下来的不是他上传的那一份（加粗与倾斜会挪位置）
        Long fileId = uploadDocx(content,
                safeFileName(StringUtils.hasText(fileName)
                        ? fileName : template.getTemplateName() + QlzgDocxIo.DOCX_EXTENSION));
        // 🔴 已有的映射作为 existing 传进去：评估师改了 Word 重新上传一次，
        //    四十条手工绑定不能因此全丢（QlzgTemplateAutoMapper 的第 ① 条规则）
        return remap(template, scan, QlzgFieldMapping.fromMap(template.getFieldMapping()), fileId);
    }

    @Override
    public QlzgTemplateDesignResult.Parse saveMapping(Long templateId, List<MappingEdit> edits) {
        QlzgTemplateDO template = validateEditable(templateId);
        if (template.getFileId() == null) {
            throw exception(TEMPLATE_NO_DOCX, template.getTemplateName(), "保存映射");
        }
        // 🔴 每次都重新读一次 docx 并重新扫描：占位符清单【只能】从字节里来。
        //    把扫描结果存进库的话，「库里那份清单」与「字节里那份」就成了同一个事实的两份拷贝，
        //    而它们漂开的时候不报错
        byte[] content = readTemplateBytes(template);
        QlzgPlaceholderScanner.ScanResult scan = scanBytes(template.getTemplateName(), content);
        QlzgFieldMapping mapping = QlzgFieldMapping.fromMap(template.getFieldMapping());
        applyEdits(scan, mapping, edits);
        // 🔴 file_id 不变：保存映射不换字节，换字节的是 parseDocx
        return remap(template, scan, mapping, template.getFileId());
    }

    /**
     * 重跑自动映射 + 闸 B ①② + 写回模板行，然后拼出面板要的返回值
     *
     * <p>🔴 {@code parseDocx} 与 {@code saveMapping} 共用它，两者的差别只在
     * {@code existing}（一个是库里的旧映射，一个是旧映射 + 本次编辑）与 {@code fileId}
     * （一个是新上传的，一个不变）。共用这一段是 §11.17.3 第 ② 条能成立的原因 ——
     * 两个动作返回的形状与口径<b>必然</b>一致，因为它们就是同一段代码
     */
    private QlzgTemplateDesignResult.Parse remap(QlzgTemplateDO template,
                                                 QlzgPlaceholderScanner.ScanResult scan,
                                                 QlzgFieldMapping existing, Long fileId) {
        StaticVerdict verdict = staticVerdict(template, scan, existing);

        QlzgTemplateDO update = new QlzgTemplateDO();
        update.setId(template.getId());
        update.setFileId(fileId);
        update.setFieldMapping(verdict.auto().mapping().toMap());
        update.setSectionSchemaVersion(verdict.facts().sectionSchema().schemaVersion());
        update.setPlaceholderClosureStatus(verdict.closure().status().getStatus());
        update.setPlaceholderClosureDetail(verdict.closure().toDetail());
        templateMapper.updateById(update);

        return parseOf(template, fileId, verdict);
    }

    @Override
    public QlzgTemplateDesignResult.Parse scan(Long templateId) {
        // 🔴 只要求【可见】不要求可编辑：平台公共模板的设计器是只读的，
        //    而它同样需要把面板填出来，理由见接口注释
        QlzgTemplateDO template = requireVisible(templateId);
        byte[] content = readTemplateBytes(template);
        QlzgPlaceholderScanner.ScanResult scan = scanBytes(template.getTemplateName(), content);
        // 🔴 一个字也不写回库：这是「打开页面」那一次调用，
        //    而打开页面就写库的话，两个人同时看同一份模板会互相覆盖 field_mapping
        return parseOf(template, template.getFileId(),
                staticVerdict(template, scan, QlzgFieldMapping.fromMap(template.getFieldMapping())));
    }

    /** 自动映射 + 闸 B ①② 的结论，{@link #remap} 与 {@link #scan} 共用 */
    private record StaticVerdict(CategoryFacts facts,
                                 QlzgTemplateAutoMapper.AutoMapResult auto,
                                 QlzgClosureResult closure) {
    }

    private StaticVerdict staticVerdict(QlzgTemplateDO template,
                                        QlzgPlaceholderScanner.ScanResult scan,
                                        QlzgFieldMapping existing) {
        CategoryFacts facts = loadCategoryFacts(template.getCategoryCode());
        QlzgTemplateAutoMapper.AutoMapResult auto = QlzgTemplateAutoMapper.map(
                scan, facts.paramSchema(), facts.sectionSchema(), existing);
        QlzgClosureResult closure = QlzgClosureResult.of(QlzgTemplateGateB.runStatic(
                scan, auto.mapping(), facts.paramSchema(), facts.sectionSchema(),
                reportTypeOf(template), facts.runnableRules()));
        return new StaticVerdict(facts, auto, closure);
    }

    private QlzgTemplateDesignResult.Parse parseOf(QlzgTemplateDO template, Long fileId,
                                                   StaticVerdict verdict) {
        int total = verdict.auto().suggestions().size();
        ReadUrl url = readUrlOf(fileId, FileUsageActionEnum.PREVIEW, template.getId());
        // 🔴 total == 0（一份没有占位符的 docx）时映射率报 100 而不是 0：
        //    「你有的这些占位符，全都绑上了」在空集上成立，而报 0 会让设计器
        //    对一份空 Word 显示「自动映射失败」。真正会拦住它的是闸 B ② ——
        //    16 个必填字段一个位置都没有，全部 MISSING_REQUIRED_FIELD，阻断
        return new QlzgTemplateDesignResult.Parse(template.getId(), fileId, nameOf(fileId),
                url.url(), url.presigned(), url.expireSeconds(), verdict.auto().suggestions(),
                verdict.closure(), total == 0 ? 100
                        : verdict.auto().autoMappedCount() * 100 / total);
    }

    /**
     * 把面板上的编辑落到映射表里
     *
     * <p>🔴 五种意图靠<b>字段组合</b>表达，判据的顺序就是优先级，见
     * {@link QlzgTemplateDesignService.MappingEdit} 的注释。这里最容易写错的一条是
     * 「{@code fieldKey} 空 + {@code confirmed} 非空 + 这一条本来就绑着」——
     * 那是<b>确认 / 撤销确认</b>，不是解绑。先跑解绑分支的话，
     * 评估师点一下「确认」就把平台猜的那个键抹掉了，而界面显示的是「已保存」
     *
     * <p>🔴 一条都对不上时<b>当场报错</b>而不是静默忽略：{@code placeholder} 要传原文
     * （{@code {{#case_table}}}），传名字（{@code case_table}）会一条都对不上，
     * 而「保存成功、什么都没变」正是它的表现
     */
    private void applyEdits(QlzgPlaceholderScanner.ScanResult scan, QlzgFieldMapping mapping,
                            List<MappingEdit> edits) {
        if (edits == null || edits.isEmpty()) {
            return;
        }
        Map<String, String> signBySource = new LinkedHashMap<>();
        for (QlzgPlaceholder placeholder : scan.distinct()) {
            // 🔴 区块收尾（{{/sections}}）不进面板：它不是一个要绑字段的东西
            if (!"/".equals(placeholder.sign())) {
                signBySource.putIfAbsent(placeholder.source(), placeholder.sign());
            }
        }
        List<String> unmatched = new ArrayList<>();
        for (MappingEdit edit : edits) {
            if (edit == null || !StringUtils.hasText(edit.placeholder())) {
                continue;
            }
            String source = edit.placeholder().trim();
            String sign = signBySource.get(source);
            if (sign == null) {
                unmatched.add(source);
                continue;
            }
            QlzgFieldMapping.Entry entry = mapping.entryOf(source);
            if (entry == null) {
                entry = new QlzgFieldMapping.Entry();
                entry.setPlaceholder(source);
                entry.setSign(sign);
                mapping.put(entry);
            }
            String fieldKey = edit.fieldKey() == null ? null : edit.fieldKey().trim();
            String reason = edit.unmappedReason() == null ? null : edit.unmappedReason().trim();
            if (StringUtils.hasText(fieldKey)) {
                entry.setFieldKey(fieldKey);
                entry.setBoundBy(QlzgMappingBoundByEnum.MANUAL.getBoundBy());
                // 🔴 显式绑定一律记成已确认：MANUAL 的 needsConfirmation() 恒为 false，
                //    传 confirmed=false 配一个字段键是自相矛盾的组合，按「他确实想绑」处理
                entry.setConfirmed(true);
                entry.setUnmappedReason(null);
            } else if (edit.confirmed() != null && entry.isMapped()) {
                entry.setConfirmed(edit.confirmed());
            } else {
                entry.setFieldKey(null);
                entry.setBoundBy(null);
                entry.setConfirmed(false);
                entry.setUnmappedReason(StringUtils.hasText(reason) ? reason : null);
            }
        }
        if (!unmatched.isEmpty()) {
            throw exception(TEMPLATE_MAPPING_EDIT_UNKNOWN, unmatched.size(),
                    summarizeList(unmatched, MAX_LISTED_FINDINGS));
        }
    }

    // ==================== 预览（闸 B ③） ====================

    @Override
    public QlzgTemplateDesignResult.Preview previewRender(Long templateId) {
        // 🔴 requireVisible 而不是 validateEditable：预览不改任何行，
        //    所以平台公共模板也能预览 —— 而「复制之前先看看它渲出来长什么样」
        //    正是 §11.17.4 来源 ③ 的第一步
        QlzgTemplateDO template = requireVisible(templateId);
        if (template.getFileId() == null) {
            throw exception(TEMPLATE_NO_DOCX, template.getTemplateName(), "预览");
        }
        byte[] content = readTemplateBytes(template);
        QlzgPlaceholderScanner.ScanResult scan = scanBytes(template.getTemplateName(), content);
        CategoryFacts facts = loadCategoryFacts(template.getCategoryCode());
        QlzgTemplateGateB.Rehearsal rehearsal = QlzgTemplateGateB.runRehearsal(content, scan,
                QlzgFieldMapping.fromMap(template.getFieldMapping()),
                facts.paramSchema(), facts.sectionSchema());
        QlzgClosureResult closure = QlzgClosureResult.of(rehearsal.findings());
        if (!rehearsal.success()) {
            // 🔴 渲染失败时【不】写回 placeholder_closure_status：那一列记的是
            //    「最近一次闸 B 的结论」，而预演的结论每次都可能不同（样例数据是合成的）。
            //    写回去的话，评估师点一次预览就把解析时那份 ①② 的结论覆盖掉了
            return new QlzgTemplateDesignResult.Preview(template.getId(), null, null, null,
                    false, 0, closure);
        }
        Long fileId = uploadDocx(rehearsal.renderedBytes(),
                safeFileName(template.getTemplateName() + "-预览" + QlzgDocxIo.DOCX_EXTENSION));
        ReadUrl url = readUrlOf(fileId, FileUsageActionEnum.PREVIEW, template.getId());
        return new QlzgTemplateDesignResult.Preview(template.getId(), fileId, nameOf(fileId),
                url.url(), url.presigned(), url.expireSeconds(), closure);
    }

    // ==================== 下载 docx ====================

    @Override
    public QlzgTemplateDesignResult.Download downloadUrl(Long templateId, Long versionId) {
        // 🔴 requireVisible 而不是 validateEditable：下载不改任何行，
        //    所以平台公共模板也能下载 —— 而「先看看公共模板长什么样再决定要不要复制」
        //    正是 §11.17.4 来源 ③ 的第一步。与 previewRender 同一条理由
        QlzgTemplateDO template = requireVisible(templateId);
        if (versionId == null) {
            if (template.getFileId() == null) {
                throw exception(TEMPLATE_NO_DOCX, template.getTemplateName(), "下载");
            }
            ReadUrl url = readUrlOf(template.getFileId(), FileUsageActionEnum.DOWNLOAD, template.getId());
            return new QlzgTemplateDesignResult.Download(template.getId(), template.getFileId(),
                    nameOf(template.getFileId()), url.url(), url.presigned(),
                    url.expireSeconds(), false);
        }
        // 🔴 可见性判在模板行上：getVersion 内部已经又判了一次（按版本行的 template_id），
        //    这里再判一次「这一版属于传进来的这个模板」，
        //    否则 (?templateId=A&versionId=B 的某一版) 会返回 B 的字节，
        //    而调用方以为自己下的是 A —— 两处都不报错
        QlzgTemplateVersionDO version = getVersion(versionId);
        if (!version.getTemplateId().equals(template.getId())) {
            throw exception(TEMPLATE_VERSION_NOT_EXISTS);
        }
        if (version.getFileId() == null) {
            throw exception(TEMPLATE_NO_DOCX, template.getTemplateName(), "下载");
        }
        ReadUrl url = readUrlOf(version.getFileId(), FileUsageActionEnum.DOWNLOAD, template.getId());
        return new QlzgTemplateDesignResult.Download(template.getId(), version.getFileId(),
                nameOf(version.getFileId()), url.url(), url.presigned(),
                url.expireSeconds(), true);
    }

    // ==================== 发布 ====================

    @Override
    public QlzgTemplateDesignResult.Published publish(Long templateId, String changeNote) {
        return doPublish(validateEditable(templateId), changeNote);
    }

    /**
     * 发布的<b>实体</b>，{@link #publish} 与 {@link #generatePlatformPresets} 共用
     *
     * <p>🔴 分成两个方法是因为 {@code validateEditable} 会拒掉平台行，
     * 而生成公共模板恰恰要发布一个平台行。把校验留在公开方法里、
     * 实体方法收一个<b>已经解析好的行</b>，两条路径就都不会绕过可见性判定 ——
     * 平台那条路是被 {@code TenantUtils.execute(TENANT_ID_PLATFORM, …)} 圈住的，
     * 它拿到的行只可能是平台自己刚插进去的那一行
     */
    private QlzgTemplateDesignResult.Published doPublish(QlzgTemplateDO template,
                                                         String changeNote) {
        if (template.getFileId() == null) {
            throw exception(TEMPLATE_NO_DOCX, template.getTemplateName(), "发布");
        }
        // 🔴🔴 被校验的那一份字节就是被发布的那一份字节
        byte[] content = readTemplateBytes(template);
        QlzgPlaceholderScanner.ScanResult scan = scanBytes(template.getTemplateName(), content);
        CategoryFacts facts = loadCategoryFacts(template.getCategoryCode());
        QlzgFieldMapping mapping = QlzgFieldMapping.fromMap(template.getFieldMapping());
        QlzgReportTypeEnum reportType = reportTypeOf(template);

        List<QlzgClosureFinding> findings = new ArrayList<>(QlzgTemplateGateB.runStatic(
                scan, mapping, facts.paramSchema(), facts.sectionSchema(), reportType,
                facts.runnableRules()));
        QlzgTemplateGateB.Rehearsal rehearsal = QlzgTemplateGateB.runRehearsal(
                content, scan, mapping, facts.paramSchema(), facts.sectionSchema());
        findings.addAll(rehearsal.findings());
        List<String> reserved = reservedNames(scan);
        findings.addAll(reservedFindings(reserved));
        QlzgClosureResult closure = QlzgClosureResult.of(findings);

        int versionNo = templateVersionMapper.selectMaxVersionNo(template.getId()) + 1;
        // 🔴 只强制 version_no > 1：第 1 版没有「改」，逼评估师为它编一句，
        //    他会写「初始版本」，而一句所有人都写同一句话的必填项等于没有这一项
        if (versionNo > 1 && !StringUtils.hasText(changeNote)) {
            throw exception(TEMPLATE_CHANGE_NOTE_REQUIRED, template.getTemplateName(), versionNo);
        }
        if (!closure.passed()) {
            persistVerdict(template.getId(), closure);
            throw exception(TEMPLATE_PLACEHOLDER_NOT_CLOSED, template.getTemplateName(),
                    closure.blockingCount(), closure.summarize(MAX_LISTED_FINDINGS));
        }

        String label = template.getTemplateName() + "-第" + versionNo + "版";
        Long versionFileId = uploadDocx(content, safeFileName(label + QlzgDocxIo.DOCX_EXTENSION));
        Long sampleFileId = rehearsal.success()
                ? uploadDocx(rehearsal.renderedBytes(),
                        safeFileName(label + "-样例渲染" + QlzgDocxIo.DOCX_EXTENSION))
                // 🔴 ③ 过了却拿不到字节是不可能的（passed() 要求没有 RENDER_FAILED），
                //    这一支只为让编译器看得见 null 的可能，不另造一个错误码
                : null;
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        LocalDateTime now = LocalDateTime.now();
        Map<String, Object> sectionSnapshot = facts.snapshot();

        // 🔴 三处写在一个事务里，事务里还要对一次账，见接口注释
        Long versionId = transactionTemplate.execute(status -> {
            QlzgTemplateVersionDO version = new QlzgTemplateVersionDO();
            version.setTemplateId(template.getId());
            version.setVersionNo(versionNo);
            version.setFileId(versionFileId);
            version.setFieldMappingSnapshot(mapping.toMap());
            version.setSectionSchemaSnapshot(sectionSnapshot);
            version.setSectionSchemaVersion(facts.sectionSchema().schemaVersion());
            version.setSampleRenderFileId(sampleFileId);
            version.setPlaceholderClosureStatus(closure.status().getStatus());
            version.setPlaceholderClosureDetail(closure.toDetail());
            version.setPublishedBy(userId);
            version.setPublishedAt(now);
            version.setIsCurrent(false);
            version.setChangeNote(StringUtils.hasText(changeNote) ? changeNote.trim() : null);
            templateVersionMapper.insert(version);

            int switched = templateVersionMapper.switchCurrent(template.getId(), version.getId());
            if (switched <= 0) {
                // 🔴 0 行意味着这个模板下没有任何版本行 —— 刚刚 INSERT 完不可能是 0，
                //    真出现就是 templateId 传错了，而那会把 current_version_id
                //    指向一个不属于本模板的版本
                throw exception(TEMPLATE_VERSION_NOT_EXISTS);
            }

            QlzgTemplateDO update = new QlzgTemplateDO();
            update.setId(template.getId());
            update.setFileId(versionFileId);
            update.setFieldMapping(mapping.toMap());
            update.setSectionSchemaVersion(facts.sectionSchema().schemaVersion());
            update.setPlaceholderClosureStatus(closure.status().getStatus());
            update.setPlaceholderClosureDetail(closure.toDetail());
            update.setIsPublished(true);
            update.setPublishedBy(userId);
            update.setPublishedAt(now);
            update.setCurrentVersionId(version.getId());
            templateMapper.updateById(update);

            Long marked = templateVersionMapper.selectCurrentIdByTemplateId(template.getId());
            if (!Objects.equals(marked, version.getId())) {
                throw exception(TEMPLATE_CURRENT_VERSION_INCONSISTENT,
                        template.getTemplateName(), version.getId(), marked);
            }
            return version.getId();
        });

        // 🔴 D15⑥：不报错，但要说一句。模板比功能活得久 ——
        //    模板不能因为某个可选模块没装就作废
        for (String name : reserved) {
            log.warn("[doPublish][模板({}) 第 {} 版声明了签章位 {}：公章位已预留，签章功能在 I30，"
                            + "导出时该位留空]", template.getTemplateName(), versionNo, name);
        }
        return new QlzgTemplateDesignResult.Published(template.getId(), versionId, versionNo,
                closure, reserved);
    }

    @Override
    public QlzgTemplateDesignResult.Published rollback(Long templateId, Integer targetVersionNo,
                                                       String changeNote) {
        QlzgTemplateDO template = validateEditable(templateId);
        int newVersionNo = templateVersionMapper.selectMaxVersionNo(template.getId()) + 1;
        // 🔴 回滚【永远】要写变更说明（不看 newVersionNo > 1）：回滚是一次版式变更，
        //    档案上要看得出它是回滚而不是新排。而回滚必然发生在第 2 版之后，
        //    所以这一条与 publish 的那条其实是同一条，只是这里不给它留例外
        if (!StringUtils.hasText(changeNote)) {
            throw exception(TEMPLATE_CHANGE_NOTE_REQUIRED, template.getTemplateName(),
                    newVersionNo);
        }
        QlzgTemplateVersionDO target = null;
        for (QlzgTemplateVersionDO version
                : templateVersionMapper.selectListByTemplateId(template.getId())) {
            if (Objects.equals(version.getVersionNo(), targetVersionNo)) {
                target = version;
                break;
            }
        }
        if (target == null) {
            throw exception(TEMPLATE_VERSION_NOT_EXISTS);
        }
        if (Boolean.TRUE.equals(target.getIsCurrent())) {
            throw invalidParamException("第 {} 版已经是当前版，回滚到它没有任何变化", targetVersionNo);
        }
        // 🔴 回滚不重跑闸 B，理由见接口注释：那一版的输入在版本行上是【冻结】的，
        //    重跑一次会让一版当年合法的模板因为品类字段清单改过而发不出去
        byte[] content = readVersionBytes(template.getTemplateName(), target);
        String label = template.getTemplateName() + "-第" + newVersionNo + "版";
        Long versionFileId = uploadDocx(content, safeFileName(label + QlzgDocxIo.DOCX_EXTENSION));
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        LocalDateTime now = LocalDateTime.now();
        QlzgTemplateVersionDO source = target;

        Long versionId = transactionTemplate.execute(status -> {
            QlzgTemplateVersionDO version = new QlzgTemplateVersionDO();
            version.setTemplateId(template.getId());
            version.setVersionNo(newVersionNo);
            version.setFileId(versionFileId);
            version.setFieldMappingSnapshot(source.getFieldMappingSnapshot());
            version.setSectionSchemaSnapshot(source.getSectionSchemaSnapshot());
            version.setSectionSchemaVersion(source.getSectionSchemaVersion());
            // 🔴 sample_render_file_id 留空：回滚不重跑 ③，所以没有新的样例渲染件；
            //    把历史版那一份的编号抄过来会让两版【共享一个文件】，
            //    与 file_id「独立文件、不与其他版共享」是同一条纪律
            version.setPlaceholderClosureStatus(source.getPlaceholderClosureStatus());
            version.setPlaceholderClosureDetail(source.getPlaceholderClosureDetail());
            version.setPublishedBy(userId);
            version.setPublishedAt(now);
            version.setIsCurrent(false);
            version.setChangeNote(changeNote.trim());
            templateVersionMapper.insert(version);

            int switched = templateVersionMapper.switchCurrent(template.getId(), version.getId());
            if (switched <= 0) {
                throw exception(TEMPLATE_VERSION_NOT_EXISTS);
            }

            QlzgTemplateDO update = new QlzgTemplateDO();
            update.setId(template.getId());
            update.setFileId(versionFileId);
            // 🔴 草稿行的映射也要退回那一版的快照：否则设计器面板显示的是
            //    退回之前的绑定，而实际发布出去的是快照里那一份 —— 两处都对，但它们不是同一件事
            update.setFieldMapping(source.getFieldMappingSnapshot());
            update.setSectionSchemaVersion(source.getSectionSchemaVersion());
            update.setPlaceholderClosureStatus(source.getPlaceholderClosureStatus());
            update.setPlaceholderClosureDetail(source.getPlaceholderClosureDetail());
            update.setIsPublished(true);
            update.setPublishedBy(userId);
            update.setPublishedAt(now);
            update.setCurrentVersionId(version.getId());
            templateMapper.updateById(update);

            Long marked = templateVersionMapper.selectCurrentIdByTemplateId(template.getId());
            if (!Objects.equals(marked, version.getId())) {
                throw exception(TEMPLATE_CURRENT_VERSION_INCONSISTENT,
                        template.getTemplateName(), version.getId(), marked);
            }
            return version.getId();
        });
        log.info("[rollback][模板({}) 已从第 {} 版回滚，新当前版是第 {} 版]",
                template.getTemplateName(), targetVersionNo, newVersionNo);
        return new QlzgTemplateDesignResult.Published(template.getId(), versionId, newVersionNo,
                QlzgClosureResult.pending(), List.of());
    }

    // ==================== 复制与平台预置 ====================

    @Override
    public Long copyTemplate(Long sourceTemplateId, String newTemplateName) {
        // 🔴 requireVisible：平台公共模板可以作源，这正是 §11.17.4 来源 ③「要做得最顺」的那条路
        QlzgTemplateDO source = requireVisible(sourceTemplateId);
        QlzgTemplateDO copy = new QlzgTemplateDO();
        copy.setTemplateName(newTemplateName);
        copy.setCategoryCode(source.getCategoryCode());
        copy.setReportType(source.getReportType());
        copy.setOrgId(TenantContextHolder.getRequiredTenantId());
        copy.setVersionNo(source.getVersionNo());
        copy.setFieldMapping(source.getFieldMapping());
        copy.setSectionSchemaVersion(source.getSectionSchemaVersion());
        copy.setClauseBoundSections(source.getClauseBoundSections());
        copy.setSupportsMode(source.getSupportsMode());
        copy.setPlaceholderClosureStatus(source.getPlaceholderClosureStatus());
        copy.setPlaceholderClosureDetail(source.getPlaceholderClosureDetail());
        // 🔴 复制出来的是【草稿】：机构必须自己点一次发布，那一次会重跑三道校验
        copy.setIsPublished(false);
        copy.setUsageCount(0);
        if (source.getFileId() != null) {
            // 🔴 字节复制成一个【新文件】，不与源共享 file_id：
            //    两份模板共用一个文件的话，「这一份的原件是哪个字节」就取决于谁先删
            byte[] content = readTemplateBytes(source);
            copy.setFileId(uploadDocx(content,
                    safeFileName(newTemplateName + QlzgDocxIo.DOCX_EXTENSION)));
        }
        templateMapper.insert(copy);
        log.info("[copyTemplate][模板({}) 已从模板({}) 复制，复制不继承：源模板改版不会影响它]",
                copy.getId(), source.getId());
        return copy.getId();
    }

    @Override
    public List<Long> generatePlatformPresets(String categoryCode) {
        // 🔴 整段跑在平台租户上下文里，两个理由：
        //    ① categoryService 的每个方法都走 TenantContextHolder.getRequiredTenantId()，
        //       而本方法可能被启动期 Runner 调用（那时没有登录用户、也没有租户）；
        //       品类是 tenant_id = 0 的平台预置行，切到 0 之后 IN (0, 0) 正好取得到
        //    ② fileApi.uploadFile 与两个 Mapper 的 INSERT 都从上下文取 tenant_id，
        //       切到 0 才能让「平台模板的 docx」与「平台模板的版本行」都归到平台名下 ——
        //       落成 NULL 的话那部分字节对【每一个】租户的账单都不可见（AGENTS.md 记着这条）
        //
        // ⚠️ 这里<b>刻意不</b>加 {@code @Transactional}：{@link #createAndPublishPreset} 里
        //    夹着 POI 渲染与两次对象存储上传，包进事务等于让一个数据库事务横跨几十秒的 IO ——
        //    与本类其余部分「上传在事务外、几处写在一个 {@code transactionTemplate} 里」
        //    的写法相反。而且事务也救不了它：字节写出去就收不回来（{@code FileApi} 没有删除方法）。
        //    所以「生成到一半失败」这件事靠 {@link #doGeneratePlatformPresets} 里的
        //    残行自愈（判据见 {@link #presetUsable}），而不是靠事务。
        return TenantUtils.execute(QlzgTemplateDO.TENANT_ID_PLATFORM,
                () -> doGeneratePlatformPresets(categoryCode));
    }

    private List<Long> doGeneratePlatformPresets(String categoryCode) {
        QlzgCategoryDO category = categoryService.validateCategoryUsable(categoryCode);
        CategoryFacts facts = loadCategoryFacts(category.getCategoryCode());
        List<QlzgPlatformTemplateFactory.Preset> presets;
        try {
            presets = QlzgPlatformTemplateFactory.buildAll(facts.paramSchema(),
                    facts.sectionSchema(),
                    // 🔴 与下面 doPublish 里闸 B ② 用的是【同一次装载】的同一批规则：
                    //    工厂按它决定放哪几节，闸 B 按它决定要哪几节有位置。
                    //    各查一次的话，两次查询之间有人启停一条规则，
                    //    产物就会通不过自己的闸 —— 而那是本类注释里点名要消灭的那个故障
                    QlzgRuleDemandedSections.demandedCodes(facts.runnableRules()));
        } catch (RuntimeException e) {
            // 🔴 工厂是纯函数、不认错误码，它抛的是 IllegalStateException / IllegalArgumentException
            log.warn("[doGeneratePlatformPresets][品类({}) 的公共模板生成失败]", categoryCode, e);
            throw exception(TEMPLATE_PLATFORM_GENERATE_FAILED, categoryCode, e.getMessage());
        }
        List<Long> created = new ArrayList<>(presets.size());
        for (QlzgPlatformTemplateFactory.Preset preset : presets) {
            QlzgTemplateDO existing =
                    findPlatformPreset(category.getCategoryCode(), preset.reportType());
            if (existing != null) {
                if (presetUsable(existing)) {
                    // 🔴 幂等：已经有机构在用的那份字节被换掉的话，
                    //    他们下一份报告的版式会在【没有任何人操作】的情况下变化。
                    //    唯一的例外是这一份【落后于今天的品类定义】，那已经不是「换版式」
                    //    而是「修一个平台自己造出来的死角」，见那个方法的注释
                    if (!republishPresetWhenItLagsBehindTheCategory(existing, facts, preset)) {
                        log.info("[doGeneratePlatformPresets][品类({}) 的{}平台公共模板已存在（编号 {}），跳过]",
                                category.getCategoryCode(), preset.reportType().getDescription(),
                                existing.getId());
                    }
                    continue;
                }
                // 🔴 半截尸：上一次生成跑到一半炸了（I4-g 实测的那次是上传被
                //    FilePathUtils 的目录校验拦下），只留下一个 is_published = 0 的模板行。
                //    而平台模板对机构是只读的（TEMPLATE_PLATFORM_NOT_EDITABLE），
                //    没有任何界面能把它救活 —— 于是「跳过」那一支会让这个品类的
                //    这一份公共模板【永久】缺失，新机构连自建模板的样板都没有。
                //    删掉它重建是唯一出口：它 is_published = 0 ⟹ createReport 那一关
                //    就进不来 ⟹ usage_count 必为 0 ⟹ 没有任何报告引用过它。
                log.warn("[doGeneratePlatformPresets][品类({}) 的{}平台公共模板是半截残行"
                                + "（编号 {}，未发布 / 无当前版本），删除后重建]",
                        category.getCategoryCode(), preset.reportType().getDescription(),
                        existing.getId());
                templateMapper.deleteById(existing.getId());
            }
            created.add(createAndPublishPreset(category, preset));
        }
        return created;
    }

    /**
     * 一份平台公共模板「能用」的判据：已发布 <b>且</b> 有当前版本
     *
     * <p>两个条件在 {@link #doPublish} 里是同一个 {@code transactionTemplate} 写的，
     * 所以正常路径下它们同真同假；分开写只是为了在残行上给出准确的日志。
     * 反过来，「删掉重建」安全性不靠这个判据，靠的是 {@code is_published = 0}
     * 已经被 {@code createReport} 当成硬条件挡在门外（见调用处注释）。
     *
     * <p>⚠️ 它判的是<b>形状</b>不是<b>内容</b>：一份 {@code PASSED} 的旧版照样可能落后于
     * <b>今天的</b>品类定义（规则集启停过、章节树升级过），那一条由
     * {@link #republishPresetWhenItLagsBehindTheCategory} 单独判，🔴 <b>不要</b>并到这里来 ——
     * 「重发一版」要求版本行不可变、已出的报告不受影响，
     * 「删掉重建」要求没有任何报告引用过它，两者共用一个判据就会互相借走对方的安全前提
     */
    private boolean presetUsable(QlzgTemplateDO template) {
        return Boolean.TRUE.equals(template.getIsPublished())
                && template.getCurrentVersionId() != null;
    }

    private QlzgTemplateDO findPlatformPreset(String categoryCode, QlzgReportTypeEnum reportType) {
        for (QlzgTemplateDO row : templateMapper.selectVisibleListByCategory(
                QlzgTemplateDO.TENANT_ID_PLATFORM, categoryCode)) {
            if (QlzgTemplateDO.TENANT_ID_PLATFORM.equals(row.getTenantId())
                    && Objects.equals(row.getReportType(), reportType.getType())) {
                return row;
            }
        }
        return null;
    }

    private Long createAndPublishPreset(QlzgCategoryDO category,
                                        QlzgPlatformTemplateFactory.Preset preset) {
        QlzgReportTypeEnum reportType = preset.reportType();
        QlzgTemplateDO row = new QlzgTemplateDO();
        row.setTemplateName(category.getCategoryName() + reportType.getDescription()
                + "（平台公共模板）");
        row.setCategoryCode(category.getCategoryCode());
        row.setReportType(reportType.getType());
        // 🔴 org_id 留 NULL = 平台公共模板，与 tenant_id = 0 是同一件事的两个记法
        row.setSectionSchemaVersion(presetSectionVersion(category));
        // 🔴 只声明 M0：M1/M2 的成文路径还没落地（I4-d 只做 M0），
        //    声明了就等于在模板列表上承诺一个不存在的能力
        row.setSupportsMode(List.of(QlzgWorkModeEnum.M0.getMode()));
        row.setPlaceholderClosureStatus(QlzgPlaceholderClosureStatusEnum.PENDING.getStatus());
        // 🔴 直接发布，不是草稿：新机构在能自建模板之前只能用它们，
        //    而一份未发布的平台模板对谁都没用
        row.setIsPublished(false);
        row.setUsageCount(0);
        templateMapper.insert(row);

        Long fileId = uploadDocx(preset.docx(),
                safeFileName(row.getTemplateName() + QlzgDocxIo.DOCX_EXTENSION));
        QlzgPlaceholderScanner.ScanResult scan = scanBytes(row.getTemplateName(), preset.docx());
        remap(row, scan, QlzgFieldMapping.empty(), fileId);

        QlzgTemplateDO published = requireVisible(row.getId());
        doPublish(published, null);
        log.info("[createAndPublishPreset][品类({}) 的{}平台公共模板已生成并发布，编号 {} —— "
                        + "注意：§17.4 要求的『顾问审版式』还没有做，这一份是最小可用版式]",
                category.getCategoryCode(), reportType.getDescription(), row.getId());
        return row.getId();
    }

    /**
     * 一份<b>已发布</b>的平台公共模板落后于<b>今天的</b>品类定义时，
     * 按当前工厂重新出一份字节、发布成<b>新的一版</b>
     *
     * <h3>🔴 为什么必须有这一条：平台模板没有任何别的出口</h3>
     * {@code publish} / {@code parseDocx} / {@code saveMapping} / {@code rollback} /
     * {@code updateTemplate} / {@code deleteTemplate} 六个入口<b>全部</b>先过
     * {@link #validateEditable}，而它对 {@code tenant_id = 0} 的行一律抛
     * {@code TEMPLATE_PLATFORM_NOT_EDITABLE}。于是闸 B 每加一道判定，
     * 平台<b>自己</b>那份预置模板就多一分「连平台自己都发不出来」的可能，
     * 而没有人在任何界面上能修它。#115 就是这么把那份结果报告变成孤儿的：
     * 它 {@code is_published = 1}、{@code placeholder_closure_status = PASSED}、
     * {@code usage_count = 2}，而按今天的规则集重跑一遍它有十几条
     * {@code MISSING_RULE_DEMANDED_SECTION}。新机构按 §11.17.4 来源 ③ 复制它、
     * 改个抬头、点发布，拿到的是闸 B 的一串阻断项，
     * 而排查方向会整个跑到他自己那份 Word 上去。
     *
     * <h3>🔴 判据是两条，都是「这一行是为旧的品类定义建的」</h3>
     * <ol>
     * <li><b>闸 B ② 第二半</b>：{@code MISSING_RULE_DEMANDED_SECTION}。
     *     工厂拿的 {@code demandedCodes} 与闸 B 这一道拿的是调用方<b>同一次装载</b>的
     *     同一批规则（见 {@link #doGeneratePlatformPresets} 里那句注释），
     *     所以工厂出的字节按构造就过得了这一道 ——
     *     {@code QlzgPlatformTemplateFactoryTest} 的「结果报告按规则要的节长出位置」钉着这件事。
     *     重发一次，下次启动这一条即为假；</li>
     * <li><b>章节树版本漂了</b>：行上的 {@code section_schema_version} 与品类当前那份不等。
     *     🔴 这一条是 2.0 落地时<b>唯一</b>会命中的：树从 23 节长到 38 节之后，
     *     那份 1.0 的模板字节里没有 S05A / S16 / S17 / S18 / S19、也没有 S07-1 的七个子节，
     *     而 runner 的幂等键<b>不含</b>版本号（{@link #findPlatformPreset} 只按
     *     品类 + 交付物类型找），于是它会一路静默跳过，前端只看到 1.0，
     *     §11.17.4「复制公共模板再改」这条被 V5 标成要做得最顺的路径第一步就是坏的。
     *     收敛靠<b>两处</b>回写：{@link #remap} 把当前版本号写回行上，
     *     {@link #doPublish} 在事务里再写一次（那一处的本意是让版本行与模板行
     *     记着同一个版本号）。所以重发一次之后这一条即为假 ——
     *     <b>不要</b>把那两句 {@code setSectionSchemaVersion} 当成可有可无的登记动作删掉，
     *     删了就是每次启动都重发一版、每次白上传一份收不回来的 docx。</li>
     * </ol>
     * 🔴 <b>刻意不是</b>「有任何阻断项就重发」。品类 {@code param_schema} 漂了这一类阻断项
     * 重发一份工厂字节同样过不了 —— 那要去品类页面上改；
     * 把它算进判据的话，一个真问题会变成每次启动都重发一次、每次都失败的一行噪音。
     * ⚠️ 本节此前写的「章节树升级了，重发一份工厂字节同样过不了」是<b>错的</b>，
     * 那正是上面第 2 条推翻的那一句：工厂是<b>从当前树</b>生成字节的，
     * 所以树升级恰好是重发<b>能</b>修的那一类。
     *
     * <h3>🔴 判定<b>不读字节</b>；重发前先把新字节在内存里过一遍闸 B</h3>
     * 判据那几个输入里，映射与版本号是模板行上的列、章节树与规则集已随
     * {@code facts} 装载好，所以走 {@link QlzgTemplateGateB#ruleDemandedSectionFindings}
     * 加一次版本号比对就够。
     * 映射那一列至今仍是发布那一刻的映射，因为平台模板不可改（上面那六个入口全被拦）。
     * 而重发那一步<b>先</b>用 {@link #staticVerdict} 判新字节、<b>过了才上传</b>：
     * 反过来的话一份过不了闸的新字节会在每次启动时白占一份对象存储
     * （{@code FileApi} 没有删除方法），而 {@code doPublish} 抛的
     * {@code TEMPLATE_PLACEHOLDER_NOT_CLOSED} 会被 Runner 吞成一行日志。
     *
     * @param facts 调用方那一次装载的品类事实，工厂与闸 B 共用它
     * @return 发布了新的一版返回 {@code true}；这一行跟得上今天的品类定义、
     *         或工厂的新字节自己也过不了，返回 {@code false}
     */
    private boolean republishPresetWhenItLagsBehindTheCategory(
            QlzgTemplateDO existing, CategoryFacts facts,
            QlzgPlatformTemplateFactory.Preset preset) {
        List<QlzgClosureFinding> staleSections = QlzgTemplateGateB.ruleDemandedSectionFindings(
                QlzgFieldMapping.fromMap(existing.getFieldMapping()),
                facts.sectionSchema(), facts.runnableRules());
        String recordedVersion = existing.getSectionSchemaVersion();
        String currentVersion = facts.sectionSchema().schemaVersion();
        boolean treeUpgraded = !Objects.equals(recordedVersion, currentVersion);
        if (staleSections.isEmpty() && !treeUpgraded) {
            return false;
        }
        List<String> reasons = stalenessReasons(staleSections, treeUpgraded,
                recordedVersion, currentVersion);
        QlzgPlaceholderScanner.ScanResult fresh =
                scanBytes(existing.getTemplateName(), preset.docx());
        QlzgClosureResult closure =
                staticVerdict(existing, fresh, QlzgFieldMapping.empty()).closure();
        if (!closure.passed()) {
            log.error("[republishPresetWhenItLagsBehindTheCategory][平台公共模板({}) {}，"
                            + "但工厂重出的新字节自己也过不了闸 B（{}），本次不替换它。"
                            + "旧版继续可用，只是用它出的报告会卡在闸 C —— 要修的是品类定义]",
                    existing.getId(), String.join("；", reasons),
                    closure.summarize(MAX_LISTED_FINDINGS));
            return false;
        }
        Long fileId = uploadDocx(preset.docx(),
                safeFileName(existing.getTemplateName() + QlzgDocxIo.DOCX_EXTENSION));
        // 🔴 remap 把 file_id / field_mapping / section_schema_version / 闸 B 结论
        //    一起写回那一行，上面那条版本判据因此收敛（见方法注释第 2 条）
        remap(existing, fresh, QlzgFieldMapping.empty(), fileId);
        // 🔴 重读一次：remap 刚把那几个列写回那一行，
        //    而 doPublish 发布的是【行上】那份草稿，不是手里这个旧对象
        QlzgTemplateDesignResult.Published published = doPublish(requireVisible(existing.getId()),
                PRESET_REPUBLISH_NOTE_PREFIX + String.join("；", reasons)
                        + PRESET_REPUBLISH_NOTE_SUFFIX);
        log.warn("[republishPresetWhenItLagsBehindTheCategory][平台公共模板({}) 已重发为第 {} 版：{}。"
                        + "旧版本行一个字不动，钉着它的报告继续用旧版]",
                existing.getId(), published.versionNo(), String.join("；", reasons));
        return true;
    }

    /**
     * 把命中的判据说成人话，同时喂给日志与 {@code change_note}
     *
     * <p>🔴 两处共用同一个清单是刻意的：{@code change_note} 是这一版<b>唯一</b>的来历记录
     * （版本行不可变，事后改不了），而日志会被轮转掉。
     * 两边各写一句话的话，三年后对不上的是那句没进档案的
     */
    private static List<String> stalenessReasons(List<QlzgClosureFinding> staleSections,
                                                boolean treeUpgraded, String recordedVersion,
                                                String currentVersion) {
        List<String> reasons = new ArrayList<>(2);
        if (!staleSections.isEmpty()) {
            reasons.add("旧版缺了 " + staleSections.size() + " 处规则要读的章节位置，"
                    + "用旧版出的报告会被闸 C 按 BLOCK 拦住定稿，而章节树随版本行冻结、改不了");
        }
        if (treeUpgraded) {
            reasons.add("品类的章节树已从 " + (recordedVersion == null ? "（未记录版本）"
                    : recordedVersion) + " 升到 " + currentVersion + "，"
                    + "旧版是按前一棵树生成的，纸上少掉的章节只有重发一版才补得回来");
        }
        return reasons;
    }

    private String presetSectionVersion(QlzgCategoryDO category) {
        try {
            return categoryService.getSectionSchema(category.getCategoryCode()).schemaVersion();
        } catch (RuntimeException e) {
            // 🔴 到不了这里：上一行 loadCategoryFacts 已经取过同一棵树了。
            //    留着这一句只是为了不让一个 null 静默写进 section_schema_version ——
            //    那一列是「品类章节树升级后通知哪些机构改模板」的唯一入口，空值等于漏通知
            log.warn("[presetSectionVersion][品类({}) 的 section_schema 取不到版本号]",
                    category.getCategoryCode(), e);
            return null;
        }
    }

    // ==================== 内部：品类事实 ====================

    /**
     * 闸 B 与自动映射要用的品类事实 + 这个机构的规则集，一次取齐
     *
     * @param snapshot {@code section_schema} 的原始 JSON 解析成的 Map ——
     *                 🔴 版本行要冻结的是<b>整棵树</b>（含 {@code schema_version} 与
     *                 {@code clause_standard}），而 {@link QlzgSectionSchema} 只保留了三个键，
     *                 拿它 {@code toMap} 会丢掉品类里其余的约定
     * @param runnableRules 这个机构看得见且启用的复核规则，闸 B ② 的第二半
     *                      与平台公共模板的章节选取<b>共用这一份</b> ——
     *                      同一次装载、同一个答案，见 {@link #loadCategoryFacts}
     */
    private record CategoryFacts(List<QlzgParamSchemaItem> paramSchema,
                                 QlzgSectionSchema sectionSchema,
                                 Map<String, Object> snapshot,
                                 List<QlzgReviewRuleDO> runnableRules) {
    }

    private CategoryFacts loadCategoryFacts(String categoryCode) {
        QlzgCategoryDO category = categoryService.validateCategoryUsable(categoryCode);
        QlzgSectionSchema sectionSchema = categoryService.getSectionSchema(categoryCode);
        List<QlzgParamSchemaItem> paramSchema =
                categoryService.getParamSchemaItems(categoryCode, null);
        Map<String, Object> snapshot = JsonUtils.parseObject(category.getSectionSchema(), Map.class);
        // 🔴 tenantId 从上下文取，不从请求参数取，理由逐字写在
        //    QlzgReviewRuleMapper#selectRunnableInOrder 的注释上：
        //    ?tenantId=0 会变成「用全平台的规则判我这份模板」，
        //    而 ORG_INTERNAL 域的规则是机构内部制度，混进来的后果见那个 Mapper 的类注释。
        //    生成平台公共模板那一条路整段跑在 TenantUtils.execute(TENANT_ID_PLATFORM, …) 里，
        //    于是这里取到的是 0 —— 平台预置模板按平台自己的规则集校验，正是想要的
        List<QlzgReviewRuleDO> runnableRules =
                reviewRuleMapper.selectRunnableInOrder(TenantContextHolder.getRequiredTenantId());
        return new CategoryFacts(paramSchema, sectionSchema,
                snapshot == null ? Collections.emptyMap() : snapshot, runnableRules);
    }

    // ==================== 内部：校验与小工具 ====================

    /**
     * 取当前租户可见的一行，取不到抛 {@code TEMPLATE_NOT_EXISTS}
     *
     * <p>🔴 两个 Mapper 的方法都关了租户拦截、都<b>不做</b>可见性判定，
     * 判定全在这里，见接口类注释第 ③ 段
     */
    private QlzgTemplateDO requireVisible(Long id) {
        QlzgTemplateDO template = templateMapper.selectVisibleById(
                TenantContextHolder.getRequiredTenantId(), id);
        if (template == null) {
            throw exception(TEMPLATE_NOT_EXISTS);
        }
        return template;
    }

    /**
     * 可见 + <b>可编辑</b>（不是平台公共模板）
     */
    private QlzgTemplateDO validateEditable(Long id) {
        QlzgTemplateDO template = requireVisible(id);
        if (QlzgTemplateDO.TENANT_ID_PLATFORM.equals(template.getTenantId())) {
            throw exception(TEMPLATE_PLATFORM_NOT_EDITABLE, template.getTemplateName());
        }
        return template;
    }

    private QlzgReportTypeEnum reportTypeOf(QlzgTemplateDO template) {
        QlzgReportTypeEnum type = QlzgReportTypeEnum.of(template.getReportType());
        if (type == null || !type.rendersFromDocxTemplate()) {
            // 🔴 库里 report_type 是 NOT NULL 且【刻意无默认值】，所以走到这里只可能是
            //    有人手改过库。响亮地报出来比按 TECHNICAL 兜底好 ——
            //    兜底会让一份结果报告模板按 16 个必填字段校验，评估师会去补十个装不下的字段
            throw exception(REPORT_TYPE_INVALID, template.getReportType());
        }
        return type;
    }

    /**
     * 🔴 空清单<b>当场拒</b>，不当成「清掉」
     *
     * <p>一份 {@code supports_mode = []} 的模板<b>任何档位都用不上</b>，
     * 而成文那一侧的表现是「模板选择器里找不到它」—— 模板还在列表上、
     * 闸 B 还是 PASSED、发布也照样成功，只有到了要出报告的时候它才消失。
     * 评估师会去查品类、查权限、查前端缓存，而真正的原因是一个空数组。
     * 🔴 要「不再支持某个档位」就从清单里去掉那一个，而不是把清单清空
     */
    private static List<String> validateModes(List<String> modes) {
        if (modes.isEmpty()) {
            throw invalidParamException("支持的作业档位至少要有一档。"
                    + "一份不声明任何档位的模板，成文时的选择器里找不到它 —— "
                    + "而它看起来完全正常（闸 B 通过、发布成功），"
                    + "要不再支持某一档就从清单里去掉那一档，不要清空");
        }
        List<String> cleaned = new ArrayList<>(modes.size());
        for (String mode : modes) {
            QlzgWorkModeEnum item = QlzgWorkModeEnum.of(mode);
            if (item == null) {
                throw invalidParamException("支持的作业档位「{}」不认识，取值是 M0 / M1 / M2", mode);
            }
            if (!cleaned.contains(item.getMode())) {
                cleaned.add(item.getMode());
            }
        }
        return cleaned;
    }

    /**
     * 把闸 B 的结论写回<b>草稿</b>行
     *
     * <p>🔴 发布<b>失败</b>时也要写：不写的话设计器面板还停在解析那一次的 ①② 结论上
     * （可能是 PASSED），而发布刚刚被 ③ 的一条残留挡住了 ——
     * 评估师看见的是「面板说通过、点发布说不通过」，
     * 他会认为平台在跟他作对，而 §11.17.3 第 ② 条要的恰恰是「当场告诉他改哪里」。
     *
     * <p>🔴 只写草稿行，<b>不</b>写任何版本行：版本行只增不改，
     * 而一次失败的发布<b>没有</b>版本行
     */
    private void persistVerdict(Long templateId, QlzgClosureResult closure) {
        QlzgTemplateDO update = new QlzgTemplateDO();
        update.setId(templateId);
        update.setPlaceholderClosureStatus(closure.status().getStatus());
        update.setPlaceholderClosureDetail(closure.toDetail());
        templateMapper.updateById(update);
    }

    /**
     * 模板里出现的、预留到 I30 的签章位名字（D15⑥）
     */
    private static List<String> reservedNames(QlzgPlaceholderScanner.ScanResult scan) {
        List<String> reserved = QlzgTemplateModelKeys.reservedUntilSignIteration();
        Set<String> hit = new LinkedHashSet<>();
        for (QlzgPlaceholder placeholder : scan.distinct()) {
            if (reserved.contains(placeholder.name())) {
                hit.add(placeholder.name());
            }
        }
        return new ArrayList<>(hit);
    }

    private static List<QlzgClosureFinding> reservedFindings(List<String> reserved) {
        List<QlzgClosureFinding> findings = new ArrayList<>(reserved.size());
        for (String name : reserved) {
            findings.add(QlzgClosureFinding.advisory(QlzgClosureFindingTypeEnum.SEAL_RESERVED,
                    "{{" + QlzgTemplateModelKeys.requiredSignOf(name) + name + "}}", name,
                    "公章位已预留，签章功能在 I30：这一处发布时不报错、渲染时留空。"
                            + "模板比功能活得久，模板不能因为某个可选模块没装就作废"));
        }
        return findings;
    }

    private QlzgPlaceholderScanner.ScanResult scanBytes(String label, byte[] content) {
        // 🔴 扫完就丢：TemplateResolver.resolveDocument 会【就地】重写 run 结构，
        //    这份文档绝不能序列化回存储，见类注释与 parseDocx 的注释
        try (XWPFDocument document = QlzgDocxIo.open(content)) {
            return QlzgPlaceholderScanner.scan(document);
        } catch (IOException e) {
            log.warn("[scanBytes][模板({}) 的 docx 打不开]", label, e);
            throw exception(TEMPLATE_PARSE_FAILED, e.getMessage());
        }
    }

    private byte[] readTemplateBytes(QlzgTemplateDO template) {
        if (template.getFileId() == null) {
            throw exception(TEMPLATE_NO_DOCX, template.getTemplateName(), "读取原件");
        }
        return readBytes(template.getTemplateName(), template.getFileId());
    }

    private byte[] readVersionBytes(String label, QlzgTemplateVersionDO version) {
        return readBytes(label + " 第 " + version.getVersionNo() + " 版", version.getFileId());
    }

    /**
     * 对外那一支：给成文用（{@code QlzgReportComposeService}）
     *
     * <p>🔴 先走 {@link #getVersion}：可见性判在模板行上那一段在那里，
     * 这里不复述。复述一遍就是第二份口径，
     * 而「别家机构的版本编号能不能读到字节」这件事只该有一个判据
     */
    @Override
    public byte[] readVersionBytes(Long versionId) {
        QlzgTemplateVersionDO version = getVersion(versionId);
        if (version.getFileId() == null) {
            // 🔴 一个发布了却没有 docx 的版本是库坏了，不是「模板没上传原件」。
            //    但两者对调用方是同一件事：拿不到底版就渲不出报告
            throw exception(TEMPLATE_NO_DOCX, "模板版本 " + versionId, "成文");
        }
        return readVersionBytes("模板版本", version);
    }

    /**
     * 🔴 {@code executeIgnore} 的理由见类注释第 ② 段：
     * infra 的 {@code isFileVisible} 不认「平台行」，一份 {@code tenant_id = 0} 的 docx
     * 对每一个机构都不可见。可见性<b>已经</b>由 {@link #requireVisible} 建立过了，
     * 所以这里关掉拦截不是放开了跨租户读取
     */
    private byte[] readBytes(String label, Long fileId) {
        return TenantUtils.executeIgnore(() -> {
            FileRespDTO file = requireFile(label, fileId);
            // 🔴 必须 try-with-resources：S3 那个客户端返回的是【架在 HTTP 连接上】的流，
            //    不关就是把连接留在池子里
            try (InputStream in = fileApi.getFileContentStream(file.getConfigId(), file.getPath())) {
                return IoUtil.readBytes(in);
            } catch (IOException e) {
                log.warn("[readBytes][模板({}) 的 docx 字节读不出来 fileId={}]", label, fileId, e);
                throw exception(TEMPLATE_FILE_NOT_READABLE, label, fileId, e.getMessage());
            }
        });
    }

    private FileRespDTO requireFile(String label, Long fileId) {
        List<FileRespDTO> files = fileApi.getFileList(List.of(fileId));
        if (files.isEmpty()) {
            // 🔴 getFileList 对「不存在」与「跨租户不可见」都只返回空列表、从不抛，
            //    所以它【不能】当存在性检查用 —— 空列表在这里就是「读不出来」
            throw exception(TEMPLATE_FILE_NOT_READABLE, label, fileId, "文件编号不存在或不可见");
        }
        return files.get(0);
    }

    private Long uploadDocx(byte[] content, String fileName) {
        // 🔴 不关租户拦截：FileServiceImpl 自己从上下文取 tenant_id 写进 infra_file。
        //    生成平台预置模板时上下文已经是 0（见 generatePlatformPresets），
        //    于是那份字节归到平台名下、进得了平台的账单，而不是落成不可入账的 NULL
        FileRespDTO stored = fileApi.uploadFile(content, fileName, DIRECTORY_PREFIX,
                QlzgDocxIo.DOCX_CONTENT_TYPE, FileBizTypeEnum.QLZG_TEMPLATE.getBizType());
        return stored.getId();
    }

    /**
     * @param url           下载地址
     * @param presigned     🔴 {@code false} = 非 S3 存储，{@code url} 是那条中转路由（带 {@code relay_token}）
     *                      而不是对象存储直链。⚠️ 它<b>不是</b>「成功与否」，
     *                      {@code false} 是能力回落（方案 D19①：「这是存储介质的物理事实，不是缺陷」）
     * @param expireSeconds 实际生效的有效期。🔴 两种形态<b>都有值</b>：直链是对象存储签名的时效，
     *                      中转是令牌的时效，都夹在 60–300 秒内（方案 D19③）。
     *                      所以前端判「要不要提示过期」的条件是「这一列 != 0」，<b>不是</b> {@code presigned}。
     *                      🔴 刻意用 {@code int} 而不是 {@code Integer}：结果记录里那一列也是 {@code int}，
     *                      拆箱一个 null 的表现是「非 S3 部署下打开设计器直接 500」
     */
    private record ReadUrl(String url, boolean presigned, int expireSeconds) {
    }

    /**
     * 签一个读取地址，顺带把这次签发计量掉
     *
     * @param action 🔴 {@code DOWNLOAD} 与 {@code PREVIEW} 在账单上是两行、两个价，
     *               由这里的调用方在 Java 代码里写死，不接受任何来自请求体的值
     * @param bizId  归因用的业务主键，本类一律填 {@code qlzg_template.id}。
     *               🔴 不是 file_id：{@code file_id} 已经单独成列，
     *               再填一次等于「归因归到文件自己头上」，而那一列本来是要回答
     *               「哪张模板带来了多少下行流量」的
     */
    private ReadUrl readUrlOf(Long fileId, FileUsageActionEnum action, Long bizId) {
        if (fileId == null) {
            return new ReadUrl(null, false, 0);
        }
        // 🔴 executeIgnore 里签发时，租户拦截器不会给 infra_file_usage_log 补 tenant_id
        //    （那一列是 NOT NULL），所以 FileServiceImpl#presignGetUrl 必须显式带上归属租户。
        //    它取的是【文件自己那一行】的 tenant_id，而不是上下文里的 —— 上下文此刻是「忽略」
        return TenantUtils.executeIgnore(() -> {
            FileRespDTO file = requireFile("", fileId);
            // 🔴 计量在 infra 那一处落。这一支此前【完全没有计量】：
            //    模板预览既不是资料也不是报告，谁都没替它记过一行，
            //    于是「设计器里反复打开同一份 docx」这部分下行流量在账单上是 0
            // 🔴 这里【不 catch UnsupportedOperationException】：非 S3 介质的回落已经在
            //    FileServiceImpl#presignGetUrl 内部做掉了，它当场铸一枚一次性中转令牌，
            //    返回的 url 带着 relay_token，presigned = false、expireSeconds 照样有值。
            //    以前这里 catch 住之后回的是【不带令牌的裸 url】，而那条中转路由的老判据
            //    「存储器不支持 presign 就放行」让它照样能下 —— 那就是缺陷 #111（跨租户匿名下载洞）
            FilePresignedGetRespDTO presigned = fileApi.presignGetUrl(file.getUrl(), READ_URL_EXPIRE_SECONDS,
                    FileUsagePresignContext.of(action, bizId));
            // ⚠️ expireSeconds 可能为 null（url 压根不在 infra_file 里、没有铸令牌的这一支），
            //    而 record 里那一列是 int —— 拆箱 null 的表现正是下面那条注释警告的 500
            Integer expireSeconds = presigned.getExpireSeconds();
            return new ReadUrl(presigned.getUrl(), presigned.isPresigned(),
                    expireSeconds == null ? 0 : expireSeconds);
        });
    }

    /**
     * 🔴 文件名消毒：它来自评估师，而它会进对象存储的 key
     *
     * <p>名字里带 {@code ../} 或路径分隔符的话，一份模板能被写到
     * {@code qlzg/template/} <b>之外</b> —— 而在 S3 上那是<b>另一个前缀</b>，
     * I6 的清理任务按前缀扫的时候会整个漏掉它，那部分字节永远不入账也永远不回收。
     *
     * <p>🔴 控制字符也要去掉：它们会让 {@code Content-Disposition} 头非法，
     * 浏览器下载时表现为「文件名是一串乱码」，而评估师会认为平台弄坏了他的模板
     */
    static String safeFileName(String raw) {
        String base = raw == null ? "" : raw.trim();
        StringBuilder cleaned = new StringBuilder(base.length());
        for (int i = 0; i < base.length(); i++) {
            char c = base.charAt(i);
            cleaned.append(c < ' ' || c == 127 || ILLEGAL_NAME_CHARS.indexOf(c) >= 0 ? '_' : c);
        }
        // 🔴 「..」单独出现也是穿越（key 会变成 qlzg/template/../x）
        String name = cleaned.toString().replace("..", "_");
        if (name.isBlank()) {
            name = "template";
        }
        if (!name.toLowerCase().endsWith(QlzgDocxIo.DOCX_EXTENSION)) {
            name = name + QlzgDocxIo.DOCX_EXTENSION;
        }
        // 🔴 从【尾部】截：从头部截会把 .docx 切掉，浏览器就把模板当 zip 下载
        return name.length() > MAX_FILE_NAME_LENGTH
                ? name.substring(name.length() - MAX_FILE_NAME_LENGTH) : name;
    }

    private String nameOf(Long fileId) {
        if (fileId == null) {
            return null;
        }
        List<FileRespDTO> files = TenantUtils.executeIgnore(
                () -> fileApi.getFileList(List.of(fileId)));
        return files.isEmpty() ? null : files.get(0).getName();
    }

    private static String summarizeList(List<String> items, int max) {
        if (items.size() <= max) {
            return String.join("、", items);
        }
        return String.join("、", items.subList(0, max)) + "…（共 " + items.size() + " 条）";
    }

}
