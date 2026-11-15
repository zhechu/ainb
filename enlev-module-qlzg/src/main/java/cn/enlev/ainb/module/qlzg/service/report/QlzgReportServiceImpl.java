package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFinalizeReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportSectionRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVoidReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.calculation.QlzgCalcResultDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.calculation.QlzgCalculationDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamSnapshotDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportSectionDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportVersionDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateVersionDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamSnapshotMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportSectionMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportVersionMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.template.QlzgTemplateMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.template.QlzgTemplateVersionMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgPlaceholderClosureStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgSectionContentModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWorkModeEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcResultService;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalculationService;
import cn.enlev.ainb.module.qlzg.service.no.QlzgNoGenerator;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewGateService;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewModeResolution;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewModeResolver;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewWaiverService;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import cn.enlev.ainb.module.qlzg.service.template.QlzgClosureFinding;
import cn.enlev.ainb.module.qlzg.service.template.QlzgClosureResult;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CATEGORY_SCHEMA_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.GATE_C_REDLINE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.ILLEGAL_REPORT_TRANSITION;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_CHANGE_SUMMARY_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_COMPOSE_COUNTS_UNMEASURED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_COMPOSE_STALE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_NO_DUPLICATE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_NUMERIC_FIELD_UNTRACED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_PLACEHOLDER_REMAINING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_SECTION_SCHEMA_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_TYPE_CALC_SHEET_NOT_CREATABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_TYPE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_VALUE_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_WORD_FILE_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_NOT_PUBLISHED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_PLACEHOLDER_NOT_CLOSED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_REPORT_TYPE_MISMATCH;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_VERSION_NOT_EXISTS;

/**
 * 评估报告 Service 实现 —— I4-a 交付<b>报告的诞生</b>，I4-e 交付<b>报告的状态机</b>
 *
 * <h3>🔴 §11.18 的「单份中断」在 M0 下不需要一套机制，这不是漏做</h3>
 * §11.18.0 把「马上停掉」拆成三件事，其中<b>单份 M0 出稿</b>那一行写的是：
 * 停在章节边界，而「产物是内存里的 poi-tl 文档，<b>丢弃即可，零成本</b>」。
 * 本仓的 M0 成文（{@code QlzgReportComposeServiceImpl#compose}）是<b>同步</b>的：
 * 一次 HTTP 请求内跑完，<b>不建 {@code qlzg_task} 行</b>、不派发分片、不调 LLM。
 * 所以「中断」在这里就是「这次请求没落地」—— 事务回滚，报告<b>留在 DRAFT</b>。
 *
 * <p>🔴 而 §11.18.2 那句「{@code qlzg_report.status} <b>退回</b> {@code DRAFT}，
 * <b>不是</b> {@code CANCELLED}」在本仓是<b>结构性</b>成立的：
 * {@code QlzgReportStatusEnum} 里<b>压根没有</b> {@code CANCELLED} / {@code INTERRUPTED}
 * 这两个值。想合并也无处可合 —— 那是「{@code INTERRUPTED} 与 {@code CANCELLED}
 * 绝不能合并」这条纪律最省事的实现方式（在报告这一层两个都不要）。
 * 任务那一层的两个状态归 {@code QlzgTaskStatusEnum}，随 I11 的批量中断一起用。
 * {@code QlzgReportLifecycleDisciplineGuardTest} 钉着这件事。
 *
 * <p>⚠️ 同步成文<b>残留一处</b>「半成品」风险，且现在修不了：
 * {@code compose} 里 {@code fileApi.uploadFile} 先把字节写进对象存储，
 * 之后那两条单列 UPDATE 才在事务里跑。事务回滚的话，
 * {@code infra_file} 那一行跟着消失，而<b>字节留在 {@code qlzg/report/} 前缀下</b> ——
 * 正是 §11.18.5 断言 ① 的反面。修它需要 {@code FileApi} 有删除，
 * 而 {@code FileApi} <b>没有</b>（I6 的对账与回收任务一起做）。
 * 在那之前它是<b>孤儿字节</b>而不是悬空记录：没有任何宿主指向它，
 * 于是它不会被下载、不会被当成交付物，只是白占存储。
 *
 * <h3>🔴 校验顺序：能改的在前，改不动的在后</h3>
 * 「交付物类型 → 标的 / 项目 → 模板 → 章节快照」，全部在<b>写库与发号之前</b>。
 * 这个顺序不是随手排的：前三条评估师当场就能改（换个类型、换个模板），
 * 而第四条（品类的 {@code section_schema} 冻结快照不可用）要改品类定义<b>再重新发布模板</b> ——
 * 先报容易改的那批，他一次就能改完。
 *
 * <p>🔴 发号刻意排在<b>最后</b>：{@code QlzgNoGenerator} 的号在事务提交前就已消耗，
 * 回滚不归还（跳号是有意的取舍，理由写在它的类注释里）。
 * 把发号放在校验之前，那么每一次「模板没发布」的失败都会白吃掉一个报告号，
 * 而报告号是要印在纸上的 —— 一串跳了很多号的编号在客户眼里就是「这机构出过很多废报告」。
 *
 * <h3>🔴 {@code mode} 与 {@code aiTokenCap} 显式写死 M0 / 0，这是 D2 的判定对象</h3>
 * 见 {@code QlzgReportDO} 类注释第三、四段。一句话：
 * 「M0 报告没写 mode」与「M0 报告写了 M0」在库里长得一样，
 * 但前者一旦哪天有人给列换了默认值就全体变卦，而 D2 那句 SQL 会<b>静默地</b>查不出行。
 *
 * <h3>🔴 章节树<b>只实例化</b>，字段行一行都不建</h3>
 * {@code qlzg_report_field.source_type} 是 {@code NOT NULL} 且没有默认值，
 * 而「这个值从哪来」在报告创建这一刻<b>还不存在</b> ——
 * 数据库形状本身就把字段行的诞生点定在了「值被确定下来的那一刻」（I4-d）。
 * 🔴 这不是省事：若为了让页面早点有东西可显示而先建一批
 * {@code source_type = 'MANUAL'} 的空行，那么「这一格是评估师手填的还是话术库来的」
 * 就永远答成前者，而八类溯源（§11.5）卖的正是这个答案。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgReportServiceImpl implements QlzgReportService {

    /** {@code qlzg_report.title} 的列宽 */
    private static final int TITLE_MAX_LEN = 255;

    /**
     * 派生标题的分隔符
     *
     * <p>🔴 用间隔号而不是空格：项目名与标的名本身都可能含空格
     * （「XX 花园 3 幢」），空格分隔之后读的人分不清边界在哪。
     */
    private static final String TITLE_SEPARATOR = "·";

    /**
     * 溯源覆盖率那道闸的报错里<b>最多列几个字段键</b>
     *
     * <p>🔴 不是「全部」：一条报错要落在一个 ElMessage 里，
     * 而一份报告二十几格全列出来的话那条消息比报告正文还长 ——
     * 长到读不完的消息等于没有消息，处置方式退化成「把整份报告翻一遍」，
     * 与只给条数时一样。这里给的是「够他认出是哪几格」的量，
     * 完整清单在报告编辑器的溯源面板上（I6-b）
     */
    private static final int UNTRACED_KEYS_SHOWN = 5;

    @Resource
    private QlzgReportMapper reportMapper;
    @Resource
    private QlzgReportSectionMapper reportSectionMapper;
    /**
     * 🔴 走 <b>Mapper</b> 而不是 {@code QlzgReportFieldService}：那个 Service 反过来
     * 注入了本 Service（它要 {@code validateReportExists}），
     * 在这里注入它就是一对字段循环依赖 —— 现在能起，
     * 而哪天有一侧改成构造器注入就变成 {@code BeanCurrentlyInCreationException}。
     * 这里只要「数一下每节有几行」，不需要那一层的任何校验
     */
    @Resource
    private QlzgReportFieldMapper reportFieldMapper;
    @Resource
    private QlzgReportVersionMapper reportVersionMapper;
    @Resource
    private QlzgTemplateMapper templateMapper;
    @Resource
    private QlzgTemplateVersionMapper templateVersionMapper;
    /**
     * 🔴 本类注入的<b>四个</b>被门控的 Bean 一律用 {@link ObjectProvider}，不用 {@code @Resource} 直连：
     * 本类属 {@code core}（报告域，任何形态下都在），而 {@code review} 与 {@code calc}
     * 在 {@code REPORT_ONLY} / {@code REPORT_SIGN} 下<b>整个不装配</b>（§2.6.2）。
     * 直连的后果是<b>启动失败</b>（{@code NoSuchBeanDefinitionException}），
     * 于是「AI 报告生成器」这个形态压根起不来 —— 而它是 I6 要交付的两种形态之一。
     *
     * <p>🔴 用 {@code ObjectProvider} 而<b>不是</b> {@code @Autowired(required = false)}：
     * §2.6.3 第 2 条点名了后者 —— 它在<b>装配写错</b>时（例如注解被误删、
     * 或 Bean 因为别的原因没注册）同样注入 {@code null}，
     * 「这个形态本来就没有」与「这个形态应该有却坏了」两种情况分不清；
     * {@code getIfAvailable()} 会把后者原样抛出来。
     *
     * <p>🔴 也<b>不是</b>读 {@code enlev.qlzg.modules} 这个配置字符串：
     * 判据是<b>Bean 存在性</b>，配置字符串只在 {@code framework/} 的 {@code @Conditional*} 里出现一次。
     * 可执行判据见 {@code ModuleAssemblyDisciplineTest}（测试 #31 ②）
     */
    @Resource
    private ObjectProvider<QlzgReviewModeResolver> reviewModeResolverProvider;
    /**
     * 🔴 闸 C 的<b>全部</b>逻辑（跑不跑规则、落不落档案、拦不拦、结转豁免）都在那一层，
     * 本类只调它两次：一次问「这次拦不拦」（决定红标那半道闸跑不跑），一次执行。
     *
     * <p>⚠️ 不要在这里直接注入 {@code QlzgReviewEngine} 自己跑一遍再判：
     * 那样 {@code qlzg_review} / {@code qlzg_review_run} 两张表的落库就要在
     * <b>定稿事务内</b>做，而 {@code QlzgReviewGateServiceImpl} 用 REQUIRES_NEW
     * 把它们<b>提前提交</b>的理由正是「被拦下的那一次也要留下档案」——
     * 拦下来就回滚的话，黄条没有数据源，「逐条豁免 → 再定稿」这条唯一的出路就不存在
     */
    @Resource
    private ObjectProvider<QlzgReviewGateService> reviewGateServiceProvider;
    /**
     * 🔴 留痕 Service 属 {@code core}，<b>不</b>跟着 {@code review} 一起消失
     * （它自己的接口注释第一条钉着这件事，D17 ②）。
     * 所以它是本类里<b>唯一</b>一个在退化形态下也照样能调的复核侧 Bean ——
     * 定稿闸 C 缺席时的 {@code requireTraced}、以及创建报告时的
     * {@code resolveDegradedReviewMode}，两条都落在它身上
     */
    @Resource
    private QlzgReviewWaiverService reviewWaiverService;
    @Resource
    private QlzgParamSnapshotMapper paramSnapshotMapper;
    /**
     * 🔴 打的是 <b>Service</b> 不是 {@code QlzgProvenanceMapper}：
     * {@code qlzg_provenance} 的写入口只有 {@code create} 与 {@code bindReport} 两个，
     * 而这条纪律由 {@code QlzgProvenanceWritePathGuardTest} 扫源码钉着。
     * 本类原先直接调 Mapper 的 {@code bindReport}，功能上与走 Service 逐字等价
     * （那一层就是一句透传），但它会让守卫必须开一个例外 ——
     * 而<b>一个带例外的守卫，下一个人加第二例外时看不出区别</b>
     */
    @Resource
    private QlzgProvenanceService provenanceService;
    @Resource
    private QlzgSubjectService subjectService;
    @Resource
    private QlzgProjectService projectService;
    /**
     * 🔴 走 <b>Service</b> 而不是 {@code QlzgCalcResultMapper}：
     * 「当前结论 = {@code ORDER BY id DESC LIMIT 1}，不是唯一那一行」这条口径
     * 写在 {@code QlzgCalcResultService} 的类注释里，走 Mapper 就要在这里重抄一遍。
     * 它的 {@code bindReport} 也已经带了「挂不满只 WARN」的处置，一并复用
     */
    @Resource
    private ObjectProvider<QlzgCalcResultService> calcResultServiceProvider;
    @Resource
    private ObjectProvider<QlzgCalculationService> calculationServiceProvider;
    @Resource
    private QlzgNoGenerator noGenerator;

    // ==================== 写 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createReport(Long subjectId, Long templateId, String reportType, String title) {
        // ========== ① 交付物类型 ==========
        QlzgReportTypeEnum type = QlzgReportTypeEnum.of(reportType);
        if (type == null) {
            throw exception(REPORT_TYPE_INVALID, reportType);
        }
        if (!type.rendersFromDocxTemplate()) {
            throw exception(REPORT_TYPE_CALC_SHEET_NOT_CREATABLE);
        }

        // ========== ② 标的与项目 ==========
        QlzgSubjectDO subject = subjectService.validateSubjectExists(subjectId);
        // 🔴 这一次【要】留返回值：项目的 review_mode / category_code / project_name 都用得上
        QlzgProjectDO project = projectService.validateProjectModifiable(subject.getProjectId());

        // ========== ③ 模板与版本 ==========
        QlzgTemplateDO template = templateMapper.selectVisibleById(
                TenantContextHolder.getRequiredTenantId(), templateId);
        if (template == null) {
            throw exception(TEMPLATE_NOT_EXISTS);
        }
        // 🔴 交付物类型必须与模板的类型相同。缺这一句的话两个参数各走各的，
        //    拿技术报告的模板出结果报告【全链条不报错】，而委托方收到的是四十页 ——
        //    一份内容全对、类型全错的交付物，复核规则一条都不会拦它（脚本 18 补的列）
        validateTemplateReportType(template, type);
        QlzgTemplateVersionDO version = resolvePublishableVersion(template);

        // ========== ④ 章节快照 ==========
        // 🔴 排在发号之前：品类 schema 坏了不该白吃掉一个报告号
        QlzgSectionSchema schema = parseSectionSchema(template, version);

        // ========== ⑤ 复核档位：三级配置解析一次、之后永不再算 ==========
        // 🔴 report 传 null：这一刻报告还没入库，报告级那一列恒为空，
        //    传 null 正是那个事实的写法（QlzgReviewModeResolver#resolve 的入参注释）。
        //    于是实际参与解析的只有项目级与机构级两级
        QlzgReviewModeResolver resolver = reviewModeResolverProvider.getIfAvailable();
        // 🔴 resolver 缺席 = 这个部署没有机器复核模块（REPORT_ONLY / REPORT_SIGN）。
        //    此时【仍然】要解析档位并冻结三列，不是跳过：报告行上
        //    review_mode_effective / gate_c_bypassed / review_waiver_id 三列是 NOT NULL 或有语义的，
        //    而 D17 ② 要求「关掉复核必须留痕落到签字人」在【每一个】形态下都成立。
        //    退化形态的答案由 core 的留痕 Service 给（(OFF, ORG, 那一行的 id)），
        //    找不到那一行【抛】—— 理由写在 resolveDegradedReviewMode 的注释里
        QlzgReviewModeResolution resolution = resolver != null
                ? resolver.resolve(null, project)
                : reviewWaiverService.resolveDegradedReviewMode();
        QlzgReviewModeEnum reviewMode = resolution.mode();

        // ========== ⑥ 发号 + 建行 ==========
        String reportNo = noGenerator.generateReportNo(project.getCategoryCode());
        QlzgReportDO row = new QlzgReportDO();
        row.setReportNo(reportNo);
        row.setProjectId(project.getId());
        row.setSubjectId(subject.getId());
        // 🔴 两列都写：template_version_id 是渲染与复现的依据（NOT NULL），
        //    template_id 只为列表页少一次 join（可空）。少写后者的表现是
        //    报告列表的「模板」那一列全空，而它是评估师挑模板的唯一线索
        row.setTemplateId(template.getId());
        row.setTemplateVersionId(version.getId());
        row.setReportType(type.getType());
        row.setTitle(resolveTitle(title, project, subject, type));
        row.setStatus(QlzgReportStatusEnum.DRAFT.getStatus());
        row.setVersionNo(1);
        // 🔴 以下四列是 D2 的判定对象，【显式】写，不靠列默认值
        row.setMode(QlzgWorkModeEnum.M0.getMode());
        row.setTokenCost(BigDecimal.ZERO);
        row.setAiTokenCap(0);
        row.setPlaceholderRemaining(0);
        // 🔴 review_mode（报告级）留 null = 继承项目级：那是「报告自己声明了什么」，
        //    而它此刻什么都没声明。写一份 project 的值进来等于把三级配置压成两级，
        //    从此「机构当初是怎么配的」查不出来
        row.setReviewModeEffective(reviewMode.getMode());
        row.setGateCBypassed(reviewMode.bypassesGateC());
        // 🔴 授权这个档位的那一行留痕，与档位【同时】冻结进报告行。
        //    定稿闸 C 的 requireTraced() 第 ① 步读的就是它；
        //    没有它，一份从机构级继承来 OFF 的报告只能回落到 ②③ 两步
        //    （那两步按作用域全量扫，且 I4 期间产出的那批 OFF 报告永久只能走它们）
        row.setReviewWaiverId(resolution.waiverId());
        if (resolution.offWithoutWaiver()) {
            // 🔴 判据是 offWithoutWaiver()，不是 mode == OFF：
            //    OFF 且【有】留痕是完全正当的配置 —— 机构内控决定关闭机器复核、
            //    并如实记下了谁在什么时候决定的。只有「OFF 而找不到授权它的那一行」
            //    才是事故，而它只可能来自绕过 QlzgReviewModeService 直接改配置列
            //    （那条路不写 qlzg_review_waiver，两边都返回 200）
            // 🔴 只 WARN 不抛：REVIEW_OFF_UNTRACED 的原话是「不允许【出稿】」，
            //    而在创建这一刻抛，评估师手上没有任何界面能补上那条留痕 ——
            //    那是一条没有出口的巷子。定稿闸 C 必须把它拦住，那是本 WARN 的兑现点
            log.warn("[createReport][报告({}) 的复核档位解析成 OFF（来源：{}）却找不到授权它的那一行留痕。"
                            + "正常的变更路径一定会写下它，所以这一条意味着有人绕过 QlzgReviewModeService"
                            + " 直接改了配置列 —— 定稿时必须拦下 REVIEW_OFF_UNTRACED]",
                    reportNo, resolution.source());
        }
        try {
            reportMapper.insert(row);
        } catch (DuplicateKeyException e) {
            // 🔴 uk_tenant_report_no 不含 deleted，所以撞上的可能是一条已删除的行 ——
            //    selectByReportNo 查不到它（@TableLogic），预检也预检不出来。
            //    不翻译的话前端拿到的是「系统异常」，而真实原因是「这个号被占了」
            throw exception(REPORT_NO_DUPLICATE, reportNo);
        }
        Long reportId = row.getId();

        // ========== ⑦ 实例化章节树 ==========
        int sections = instantiateSections(reportId, schema);

        // ========== ⑧ 模板命中 +1 ==========
        // 🔴 放在报告行插成功之后：插失败还加一次，usage_count 就会比真实用量多，
        //    而 §20 靠它决定「该往哪个品类补预置模板」
        templateMapper.incrementUsageCount(template.getId());

        // ========== ⑨ 回填四张依据表的 report_id（脚本 15 的对价）==========
        int bound = bindEvidence(reportId, subject.getId());

        log.info("[createReport][标的({}) 模板版本({}) → 报告({}) {} 章节 {} 节 依据 {} 条 复核档位 {}（来源 {}）]",
                subject.getId(), version.getId(), reportId, reportNo, sections, bound,
                reviewMode.getMode(), resolution.source());
        return reportId;
    }

    @Override
    public int bindEvidence(Long reportId, Long subjectId) {
        if (reportId == null || subjectId == null) {
            return 0;
        }
        // 🔴 局部变量沿用原来的字段名，为的是下面那一大段一个字都不用改
        QlzgCalcResultService calcResultService = calcResultServiceProvider.getIfAvailable();
        QlzgCalculationService calculationService = calculationServiceProvider.getIfAvailable();
        if (calcResultService == null || calculationService == null) {
            // 🔴 退化形态：没有测算模块 → 四张依据表里【一张有数据的都没有】，
            //    所以这里返回 0 不是「少做了一半」，是「没有可做的工作」：
            //    qlzg_calc_result / qlzg_calculation 两张表根本不建（D17 ③），
            //    而 qlzg_param_snapshot（属 core，表在）只能按【测算】逐条查 ——
            //    没有测算就没有快照行；qlzg_provenance 的那一批 id 也全部来自上面三张表
            // ⚠️ 两个 provider 一起判：它们同属 calc 模块，正常情况要么都在要么都不在，
            //    只出现一个的话是装配被改坏了，此时按「不在」处置比 NPE 好
            log.info("[bindEvidence][报告({}) 所在的部署没有装配测算模块，四张依据表都不回填]", reportId);
            return 0;
        }
        QlzgCalcResultDO calcResult = calcResultService.getLatestBySubjectId(subjectId);
        if (calcResult == null) {
            // 🔴 不抛：「先建报告、后做结果确定」是正常路径（评估师想先把标题与章节树搭起来）。
            //    硬性要求落在定稿那一刻（I4-e），那里抛才有意义 ——
            //    在这里抛的话，他会以为「没做完测算就不让建报告」，而规格不是这么说的
            log.warn("[bindEvidence][报告({}) 的标的({}) 还没有结果确定行，四张依据表都不回填]",
                    reportId, subjectId);
            return 0;
        }
        int bound = calcResultService.bindReport(reportId, List.of(calcResult.getId()));

        List<Long> calculationIds = nullSafe(calcResult.getCalculationIds());
        bound += calculationService.bindReport(reportId, calculationIds);

        // 🔴 参数快照只能按参与测算逐条查（≤ 4 次，加上下面那次测算行本身 ≤ 8 次）：
        //    QlzgParamSnapshotMapper 刻意只有 selectListByCalculationId 一个读方法，
        //    它的类注释写着「口径必须一致，所以只有这一个方法」。
        //    为省三次查询再加一个 selectListByCalculationIds，就是给同一件事开出第二个口径
        List<Long> snapshotIds = new ArrayList<>();
        Set<Long> provenanceIds = new LinkedHashSet<>(nullSafe(calcResult.getProvenanceIds()));
        for (Long calculationId : calculationIds) {
            // 🔴 每次测算自己那一批溯源也要并进来（I6-a）：本列装的是
            //    CASE（每条终选案例一行）与 CALC（每一步算式一行）。
            //    少并这一批的后果正好落在验收 D8 上 —— 报告正文上一个单价点开弹层，
            //    拿不到任何一条案例、也拿不到任何一步算式，
            //    而 D8 的判据①③④ 要的就是这三样
            QlzgCalculationDO calculation = calculationService.getCalculation(calculationId);
            if (calculation != null) {
                provenanceIds.addAll(nullSafe(calculation.getProvenanceIds()));
            }
            for (QlzgParamSnapshotDO snapshot
                    : paramSnapshotMapper.selectListByCalculationId(calculationId)) {
                snapshotIds.add(snapshot.getId());
                // 🔴 快照自己那条溯源也要并进来：它记的是「这个参数值当时的依据文件」，
                //    与 calc_result.provenance_ids 记的「这个结论的依据」是两批，
                //    少并一批的话报告附件清单里就少一半依据
                if (snapshot.getProvenanceId() != null) {
                    provenanceIds.add(snapshot.getProvenanceId());
                }
            }
        }
        bound += checkBound("qlzg_param_snapshot", reportId, snapshotIds,
                paramSnapshotMapper.bindReport(reportId, snapshotIds));
        List<Long> provenanceIdList = new ArrayList<>(provenanceIds);
        bound += checkBound("qlzg_provenance", reportId, provenanceIdList,
                provenanceService.bindReport(reportId, provenanceIdList));
        return bound;
    }

    // ==================== 读 ====================

    @Override
    public QlzgReportDO getReport(Long id) {
        return id == null ? null : reportMapper.selectById(id);
    }

    @Override
    public QlzgReportDO validateReportExists(Long id) {
        QlzgReportDO report = getReport(id);
        if (report == null) {
            throw exception(REPORT_NOT_EXISTS);
        }
        return report;
    }

    @Override
    public List<QlzgReportDO> getReportsByProject(Long projectId) {
        // 🔴 先验项目：一个不存在的项目查出来是空清单，
        //    而「空清单」与「这个项目还没出过报告」在界面上长得一模一样 ——
        //    评估师会以为报告丢了，实际是编号敲错了
        QlzgProjectDO project = projectService.validateProjectExists(projectId);
        return reportMapper.selectListByProjectId(project.getId());
    }

    @Override
    public List<QlzgReportSectionRespVO> getSectionList(Long reportId) {
        QlzgReportDO report = validateReportExists(reportId);
        List<QlzgReportSectionDO> sections = reportSectionMapper.selectListByReportId(report.getId());
        Map<Long, Integer> counts = new HashMap<>();
        for (QlzgReportFieldDO field : reportFieldMapper.selectListByReportId(report.getId())) {
            // 🔴 section_id 可空（页眉与首页表格里那几格不属于任何一节），
            //    它们不计进任何一节的 fieldCount —— 计进去的话前端会把
            //    「本节还没填」的提示挂到不相干的节上
            if (field.getSectionId() != null) {
                counts.merge(field.getSectionId(), 1, Integer::sum);
            }
        }
        return QlzgReportSectionRespVO.ofList(sections, counts);
    }

    // ==================== 🔴 状态机（§9.4） ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long finalizeReport(QlzgReportFinalizeReqVO reqVO) {
        QlzgReportDO report = validateReportExists(reqVO.getReportId());
        QlzgReportStatusEnum from = requireTransition(report, QlzgReportStatusEnum.FINALIZED);

        // ========== 闸 B（出稿期，三档都拦）：交付物在不在、成文新不新、纸上有没有半成品 ==========
        // 🔴 顺序见接口注释：能改的在前（去出一次稿），改不动的在后（去填值）
        if (report.getWordFileId() == null) {
            throw exception(REPORT_WORD_FILE_MISSING, report.getReportNo());
        }
        if (Boolean.TRUE.equals(report.getComposeStale())) {
            throw exception(REPORT_COMPOSE_STALE, report.getReportNo());
        }
        // 🔴 五列任一为 NULL = 这一份成文产物【没有】闸 B 的测量记录，一律不放行。
        //    NULL 只可能来自两种情形：① 还没成过文 —— 走不到这里，上面那道
        //    REPORT_WORD_FILE_MISSING 先拦；② 成文于脚本 21 / 23 / 43 给后几列补位之前 ——
        //    那几列当时是 NOT NULL DEFAULT 0（43 那两列压根不存在），存量行拿到的是一个
        //    【看起来像测量结果】的 0，而它们的 docx 从来没被 scanner 扫过、
        //    也从来没被渲染模型数过缺值、更没被纸上残留探测器看过一眼。
        //    脚本 31 把前两批清成了 NULL，脚本 43 让第三批【生下来就是 NULL】，
        //    都是为了让这件事在库里【可辨认】。
        // 🔴 此前这里写的是 `== null ? 0`，等于替那一批宣称「测过了、一个都没有」，
        //    而前端 valueMissingText / placeholderRemainingText 对 null 一律显示「—」——
        //    一个说不知道、一个说干净，而定稿读的是这一个。
        //    那个诚实的前端分支此前【不可达】（列是 NOT NULL），脚本 31 之后才真的能走到。
        // 🔴 R55 那两列【必须】进这道 NULL 闸，理由与上面逐字相同而后果更重：
        //    装载器对它们走 `zeroIfNull`，于是 NULL 会变成 0，而 R55 的 expr 是 `== 0` ——
        //    「没测过」与「纸上是干净的」在 env 里长得一模一样，R55 对全部存量报告【恒绿】，
        //    而一条恒绿的 BLOCK 比没有这条规则更坏（评估师会因为它从来不响而认为平台在装样子）
        // 🔴 出路是重新成文一次：updateComposeCounts 无条件把五列一次写完，
        //    所以成文之后 NULL 必然消失。刻意【不】在这里替它补测（把 docx 读回来重扫），
        //    理由见 REPORT_COMPOSE_COUNTS_UNMEASURED 的注释：那要凿开架构守卫 A2
        Integer remaining = report.getPlaceholderRemaining();
        Integer scanHits = report.getPlaceholderScanHits();
        Integer valueMissing = report.getValueMissingCount();
        if (remaining == null || scanHits == null || valueMissing == null
                || report.getEmptyPlaceholderCount() == null
                || report.getMarkMissingCount() == null) {
            throw exception(REPORT_COMPOSE_COUNTS_UNMEASURED, report.getReportNo());
        }
        if (remaining > 0 || scanHits > 0) {
            // 🔴 两个计数器【都要】看，理由见 QlzgReportDO#getPlaceholderScanHits()：
            //    poi-tl 扫不到名字语法不合规的占位符（{{building-area}} 这类），
            //    只看 remaining 的话它们会静默印在法定报告上。
            //    这一道闸与复核档位在【无关】：ADVISORY / OFF 档下 R10 不拦人，
            //    而出稿期的闸 B 是产品自己的闸，不该跟着机构的复核配置一起松掉。
            // 🔴 报大的那个数而不是相加：两个探测器可能数到同一处占位符，
            //    相加会给出一个纸上并不存在的数字，而评估师照着它找会找不到第 N 处
            throw exception(REPORT_PLACEHOLDER_REMAINING, Math.max(remaining, scanHits));
        }
        if (valueMissing > 0) {
            // 🔴 与上面那道闸【分开】报，且【不】把三个数合成一个：
            //    那两个认花括号、这一个认【缺值】/【未映射】，三者在纸上长得完全不一样，
            //    修法也完全不一样（前者去改模板，这一个去填值）。
            //    合成一个数的话报错会指着「去搜『{{』」，而这份报告一个花括号都没有 ——
            //    评估师搜不到，就会认为是平台在胡说，进而要求关掉这道闸
            // 🔴 这一道同样与复核档位【无关】，理由见 REPORT_VALUE_MISSING 的注释
            throw exception(REPORT_VALUE_MISSING, report.getReportNo(), valueMissing);
        }
        // 📌 上面那道 NULL 闸读进来的 R55 两列（empty_placeholder_count / mark_missing_count）
        //    在这里【刻意不】各起一道出稿期闸：它们的闸是复核规则 R55（BLOCK），走的是下面的闸 C。
        //    ⚠️ 这与它上面那道的差别是有意的、也是要被人看见的：闸 C 是四道闸里
        //    【唯一可降级】的一道，所以 ADVISORY / OFF 档的机构定稿时不看这两个数。
        //    不在此另起一道的理由是「同一次判定不该有两个出口」——
        //    再写一个 `count > 0 就抛` 的话，配置页上那句「不拦定稿」对这一维就是假的，
        //    而评估师看不出假在哪（他会认为是降级功能坏了，进而要求把整个复核关掉）。
        //    🔴 真要把它升成与档位无关的硬伤，改的是【这里加一道闸 + R55 降级为留痕】，
        //    两处一起改；只加这一处会得到「同一件事报两种错」。
        // 🔴 I6-a 往出稿期闸 B 里加的这一道：报告上每一个【数字】都要答得出出处（§11.8.3）
        //    放在缺值闸【之后】：一格还没填值的时候它必然也没有溯源，
        //    先报本闸的话评估师会去「挂依据」，而那一格压根没有值可挂 —— 两个来回。
        //    缺值闸在前，本闸看到的全是【有值而无据】的格子
        //    （判据里为什么不需要「有值」那半句，见 QlzgReportFieldMapper#countUntracedNumeric）
        // 🔴 与复核档位【无关】，理由与上面两道逐字相同：
        //    法定报告上印着一个答不出出处的数字，与印着【缺值】是同一档次的硬伤
        Long untraced = reportFieldMapper.countUntracedNumeric(report.getId());
        long untracedCount = untraced == null ? 0L : untraced;
        if (untracedCount > 0) {
            throw exception(REPORT_NUMERIC_FIELD_UNTRACED, report.getReportNo(), untracedCount,
                    untracedFieldKeys(report.getId()));
        }
        // ========== 闸 C：三档，判据只认冻结在报告上的 review_mode_effective ==========
        // 🔴 先算一次「本次定稿拦不拦」，两道判据共用它：
        //    GATE_C_REDLINE 与 GATE_C_BLOCKED 是【同一道闸的两半】（§16 那张表：
        //    「闸 C 提交审核前置（无未确认标红、无未豁免 BLOCK）—— 是四道闸里唯一可降级的一道」）。
        //    只降级 BLOCK 那半的话，ADVISORY 档的机构照样定不了稿，
        //    而配置页上明明写着「不拦」—— 他会认为降级功能坏了，进而要求把整个复核关掉
        // 🔴 provider 缺席 = 这个部署没有机器复核模块（REPORT_ONLY / REPORT_SIGN）。
        //    此时闸 C 三档【全都不适用】：没有规则会跑、没有 qlzg_review_run 可落、
        //    没有 BLOCK 可豁免。但下面那一段的【留痕】照样要做，见 else 分支
        QlzgReviewGateService reviewGateService = reviewGateServiceProvider.getIfAvailable();
        boolean gateCBlocks = reviewGateService != null && reviewGateService.blocksOnViolation(report);
        if (gateCBlocks) {
            Long markedUnconfirmed = reportFieldMapper.countMarkedUnconfirmed(report.getId());
            long unconfirmed = markedUnconfirmed == null ? 0L : markedUnconfirmed;
            if (unconfirmed > 0) {
                throw exception(GATE_C_REDLINE, unconfirmed);
            }
        }
        Long reviewId;
        if (reviewGateService != null) {
            // 🔴 本方法【有副作用】且那批行在返回前【已提交】（REQUIRES_NEW）：
            //    被拦下的那一次也要留下档案，否则「逐条豁免 → 再定稿」这条唯一的出路不存在。
            //    三档都落一行 qlzg_review（OFF 档是 total_rules = 0 / passed IS NULL 的 SKIPPED 行）
            reviewId = reviewGateService.runGateC(report);
        } else {
            // 🔴 退化形态：闸 C 整个不存在（review 模块没装配），但【留痕这道底线不跟着模块消失】。
            //    requireTraced 住在 core 的 QlzgReviewWaiverService 里，正是为这一刻准备的 ——
            //    §2.6.4 底线 1 与 D17 ② 说的都是「关掉复核必须留痕落到签字人」，
            //    而「复核模块没装」恰恰是【最大】的一次关闭。
            //    ⚠️ 这一句原本在 runGateC 内部；闸不跑的话它就跟着一起没了，
            //    所以必须在这里【显式】补一次，否则退化形态下
            //    「一行 OFF 档、review_waiver_id 为空、却照样定稿成功」的报告能一路走到归档
            reviewWaiverService.requireTraced(report);
            reviewId = null;
        }
        // 🔴 【每一次】定稿都写，ENFORCE 档写 null：只在绕过时才写的话，
        //    一份「创建时 ADVISORY、后来改成 ENFORCE」的报告会留着一个陈旧的 run id，
        //    于是 gate_c_bypassed = 0 而 gate_c_bypassed_run_id 非空 ——
        //    一行自相矛盾的档案，而两列【都不会报错】
        //    （QlzgReportMapper#updateGateCBypassedRunId 的注释）
        // 🔴 退化形态下 gateCBlocks 恒 false → 写 null，与既有语义一致：
        //    那一列装的是 qlzg_review_run 的 id，而那张表在这个形态下【不建】
        reportMapper.updateGateCBypassedRunId(report.getId(), gateCBlocks ? null : reviewId);

        int versionNo = report.getVersionNo() == null ? 1 : report.getVersionNo();
        String changeSummary = StrUtil.trimToNull(reqVO.getChangeSummary());
        if (versionNo > 1 && changeSummary == null) {
            throw exception(REPORT_CHANGE_SUMMARY_REQUIRED, versionNo);
        }

        // ========== 冻结这一版 ==========
        // 🔴 时间戳由这里给一次、三处共用（版本行 create_time / finalized_at / 日志）：
        //    三条语句各自取 now() 会差几毫秒，而「哪一版是哪一刻定稿的」
        //    在 30 年尺度上不该有毫秒级的自相矛盾
        LocalDateTime finalizedAt = LocalDateTime.now();
        Long versionId = writeVersionSnapshot(report, versionNo, changeSummary);

        // 🔴 CAS：返回 0 说明有人抢先改了状态（并发定稿，或这一份刚被作废）。
        //    上面那行版本快照会随本次回滚一起消失，不留孤儿
        if (reportMapper.markFinalized(report.getId(), finalizedAt) == 0) {
            throw illegalTransition(from, report.getStatus(), QlzgReportStatusEnum.FINALIZED);
        }
        reportMapper.updateCurrentVersionId(report.getId(), versionId);

        log.info("[finalizeReport][报告({}) {} → FINALIZED，版本({}) 第 {} 版，"
                        + "残留 {} 个，缺值 {} 个，复核档位 {}，绕过闸 C {}]",
                report.getId(), report.getReportNo(), versionId, versionNo, remaining, valueMissing,
                report.getReviewModeEffective(), report.getGateCBypassed());
        return versionId;
    }

    @Override
    public void reopenForRevision(Long reportId) {
        QlzgReportDO report = validateReportExists(reportId);
        QlzgReportStatusEnum from = requireTransition(report, QlzgReportStatusEnum.DRAFT);
        if (reportMapper.markDraft(report.getId()) == 0) {
            throw illegalTransition(from, report.getStatus(), QlzgReportStatusEnum.DRAFT);
        }
        log.info("[reopenForRevision][报告({}) 从 {} 退回修订，version_no {} → {}；"
                        + "finalized_at 与 current_version_id 都刻意保留]",
                report.getReportNo(), from.getStatus(), report.getVersionNo(),
                (report.getVersionNo() == null ? 1 : report.getVersionNo()) + 1);
    }

    @Override
    public void voidReport(QlzgReportVoidReqVO reqVO) {
        QlzgReportDO report = validateReportExists(reqVO.getReportId());
        QlzgReportStatusEnum from = requireTransition(report, QlzgReportStatusEnum.VOIDED);
        Long operator = SecurityFrameworkUtils.getLoginUserId();
        String reason = reqVO.getVoidReason().trim();
        // 🔴 服务端当前时刻，不接受前端传入。这里可以用 now()：D5「同输入两次跑结果
        //    bit 级一致」约束的是【测算路径】上的时间（那些必须从 base_date 取），
        //    作废时刻不是测算输入
        if (reportMapper.markVoided(report.getId(), reason, LocalDateTime.now(), operator) == 0) {
            throw illegalTransition(from, report.getStatus(), QlzgReportStatusEnum.VOIDED);
        }
        log.info("[voidReport][报告({}/{}) 已作废，操作人({})，理由：{}]",
                report.getId(), report.getReportNo(), operator, reason);
    }

    /**
     * 三条边共用的迁移前置检查，返回<b>当前</b>状态
     *
     * <p>🔴 判据在 {@link QlzgReportStatusEnum#canTransitionTo}，本方法只负责
     * 「不认就抛」。把判据抄一份到这里的话，I30 注册新边时要改两处，
     * 而漏改一处的表现是「枚举说能迁、Service 说不行」——
     * 那种不一致在测试里长得像一条随机的红。
     *
     * <p>🔴 {@code from == null}（库里存了一个枚举不认的值）也走同一条报错：
     * 那意味着有人绕过 Service 改过 {@code status} 列，
     * 而报错信息里会带上库里那个原始字串，不至于只显示一个 {@code null}
     */
    private QlzgReportStatusEnum requireTransition(QlzgReportDO report, QlzgReportStatusEnum target) {
        QlzgReportStatusEnum from = QlzgReportStatusEnum.of(report.getStatus());
        if (from == null || !from.canTransitionTo(target)) {
            throw illegalTransition(from, report.getStatus(), target);
        }
        return from;
    }

    private static ServiceException illegalTransition(QlzgReportStatusEnum from, String rawStatus,
                                                      QlzgReportStatusEnum target) {
        return exception(ILLEGAL_REPORT_TRANSITION,
                from == null ? String.valueOf(rawStatus) : from.getDescription(),
                target.getDescription());
    }

    /**
     * 把「没有溯源的数值字段」渲染成 {@code REPORT_NUMERIC_FIELD_UNTRACED} 的第三个占位符
     *
     * <p>🔴 最多列 {@link #UNTRACED_KEYS_SHOWN} 个，超出的那部分只给一个总数
     * （理由见那个常量的注释）。
     *
     * <p>🔴 用 {@code field_key} 而不是 {@code field_name}：键是模板映射面板里搜得到的那一个，
     * 名字是机构自己起的、两格重名就分不清是哪一格。
     * 键为空的兜底文案也要给 —— 报错里出现一个空的引号对，
     * 与 R07 当初把缺失的大写金额印成「」是同一种让人以为是平台坏了的观感
     *
     * <p>📌 本方法与 {@code countUntracedNumeric} 是<b>两次查询</b>，
     * 在同一事务的同一快照下（MySQL 默认 REPEATABLE READ）读到的是同一批行，
     * 所以「条数」与「列出来的键」不会自相矛盾
     */
    private String untracedFieldKeys(Long reportId) {
        List<QlzgReportFieldDO> rows = reportFieldMapper.selectUntracedNumericList(reportId);
        List<String> keys = new ArrayList<>();
        for (QlzgReportFieldDO row : rows) {
            if (keys.size() >= UNTRACED_KEYS_SHOWN) {
                break;
            }
            keys.add(StrUtil.blankToDefault(row.getFieldKey(), "（无字段键）"));
        }
        if (rows.size() > keys.size()) {
            keys.add("等共 " + rows.size() + " 格");
        }
        return String.join("、", keys);
    }

    /**
     * 把定稿这一刻的字段与章节全量冻结成一行 {@code qlzg_report_version}
     *
     * <p>🔴 <b>不</b>填 {@code diffFromPrev}：它要拿上一版的快照逐项比对，
     * 而两版的快照<b>都在库里</b>（{@code uk_report_version(report_id, version_no)}），
     * 所以这个 diff 是一个纯读侧的、任何时候都能补算的东西 ——
     * 晚做不丢数据。红标由 {@code QlzgReportVersionDiff} 在读的时候现算，
     * 而不是在定稿这条写路径上多跑一次全字段比对。
     *
     * <p>🔴 也<b>不</b>填 {@code chainHashAtVersion}：链式哈希固化的是审批链，
     * 而三级人审随 I30 交付 —— 没有人审就没有链可固（列注释里写明了这一点）。
     *
     * <p>🔴 I6-b 起快照里<b>多冻了章节与模板版本编号</b>（形状 2，见 {@link #snapshotOf}）：
     * §11.11.3 要的红标含「段落文字变了也标红」，而 {@code qlzg_report_section}
     * 没有正文列 —— 一节的散文住在字段行上，可「这一节的<b>标题</b>／<b>准则条款号</b>／
     * <b>内容来源</b>变了」只有章节行答得出来，而那三样里的条款号是 G-04 的输入，
     * 是一条法律事实。模板版本编号则是「值 + 版式」里版式那一半的锚点
     */
    private Long writeVersionSnapshot(QlzgReportDO report, int versionNo, String changeSummary) {
        List<QlzgReportFieldDO> fields = reportFieldMapper.selectListByReportId(report.getId());
        List<QlzgReportSectionDO> sections = reportSectionMapper.selectListByReportId(report.getId());
        QlzgReportVersionDO row = new QlzgReportVersionDO();
        row.setReportId(report.getId());
        row.setVersionNo(versionNo);
        row.setSnapshotJson(snapshotOf(report, fields, sections));
        // 🔴 三个文件编号都快照下来：定稿之后重新成文会换掉 qlzg_report.word_file_id
        //    （而 FileApi 没有删除，旧字节留在对象存储里，那是 I6 的对账对象），
        //    所以「当年交出去的是哪一份文件」只有这一行答得出来
        row.setWordFileId(report.getWordFileId());
        row.setExcelFileId(report.getExcelFileId());
        row.setChangeSummary(changeSummary);
        reportVersionMapper.insert(row);
        return row.getId();
    }

    /**
     * 定稿快照：{@code QlzgReportVersionDO#snapshotJson} 的形状（I6-b 起是<b>形状 2</b>）
     *
     * <h3>🔴 形状 2 = {@code {"shape":2,"templateVersionId":N,"fields":[…],"sections":[…]}}</h3>
     * 形状 1（I6-b 之前）是一个<b>裸数组</b>，只有 {@code fields} 那一份。
     * 两种形状读侧都认，见 {@code QlzgReportSnapshot} 的类注释 ——
     * 🔴 而「形状 1 没有 sections」与「形状 2 的 sections 是空数组」在读侧必须可区分：
     * 前者是「这一版压根没冻章节」，后者是「冻了、而它真的一个章节都没有」，
     * 折成同一个的话前者会被报成「章节没有变化」，那是一句假话。
     *
     * <p>🔴 {@code templateVersionId} 是「值 + 版式」里<b>版式</b>那一半的锚点：
     * 快照存值，这一列指向存版式的那一行（{@code qlzg_template_version}）。
     * 缺它的话三年后拿着这份快照也复现不出当年那份 Word ——
     * 模板早就发布了新版本，而渲染<b>永远</b>看冻结的那一版（§11.17.5）。
     *
     * <p>🔴 存的是<b>值 + 来源 + 溯源编号</b>，不是渲染后的文本（列注释的原话）。
     * 渲染后的文本在 {@code word_file_id} 那个文件里，
     * 而文件要能被重新渲染出来 —— 30 年后 Word 版本换了、字体没了，
     * 靠的是「值 + 版式」，不是「当年那个 docx 的字节」。
     *
     * <p>🔴 四个值状态<b>各存各的</b>，不合并成「一个值」：
     * 合并之后「这一格当年是文本还是数值」就答不出来了，
     * 而 {@code field_kind} 是闸 A 的判据（AI 不得写进数值类字段）。
     *
     * <p>🔴 日期与数值一律<b>先转成字串</b>再交给 Jackson，不靠 ObjectMapper 的配置：
     * <ul>
     * <li>{@code BigDecimal#toPlainString} 而不是 {@code toString} ——
     *     后者对 {@code new BigDecimal("1E+3")} 会给出 {@code "1E+3"}，
     *     而一份归档快照里出现科学计数法，30 年后读它的人要先猜这是不是同一个数；</li>
     * <li>{@code LocalDate#toString} / {@code LocalDateTime#toString} ——
     *     ISO-8601，与框架的 Jackson 配置解耦。本仓栽过一次
     *     「{@code LocalDate} 被序列化成 {@code [2026,10,1]} 数组」，
     *     修的是 Web 层那条链；一份要撑 30 年的快照<b>不该依赖那次修复还在</b>。</li>
     * </ul>
     *
     * <p>🔴 用 {@link LinkedHashMap} 而不是 {@code HashMap}：键序稳定，
     * 于是「同一份报告定稿两次」产出的快照字串是<b>逐字相同</b>的。
     * 那不是本方法的要求（定稿只发生一次），但它是排查「快照是不是被谁改过」时
     * 唯一能用的判据 —— 键序随机的话，逐字比对永远失败，也就永远得不出结论。
     * 🔴 同理，{@code fields} 与 {@code sections} 的顺序就是
     * {@code selectListByReportId} 给的<b>文档顺序</b>，读侧的红标也按它排。
     */
    private static String snapshotOf(QlzgReportDO report, List<QlzgReportFieldDO> fields,
                                     List<QlzgReportSectionDO> sections) {
        Map<String, Object> root = new LinkedHashMap<>(4);
        root.put("shape", QlzgReportSnapshot.SHAPE_WITH_SECTIONS);
        root.put("templateVersionId", report.getTemplateVersionId());
        root.put("fields", fieldItems(fields));
        root.put("sections", sectionItems(sections));
        return JsonUtils.toJsonString(root);
    }

    private static List<Map<String, Object>> fieldItems(List<QlzgReportFieldDO> fields) {
        List<Map<String, Object>> items = new ArrayList<>(fields.size());
        for (QlzgReportFieldDO field : fields) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", field.getId());
            item.put("sectionId", field.getSectionId());
            item.put("fieldKey", field.getFieldKey());
            item.put("fieldKind", field.getFieldKind());
            item.put("placeholder", field.getPlaceholder());
            item.put("sort", field.getSort());
            item.put("valueStr", field.getValueStr());
            item.put("valueNum", field.getValueNum() == null
                    ? null : field.getValueNum().toPlainString());
            item.put("valueDate", field.getValueDate() == null
                    ? null : field.getValueDate().toString());
            item.put("valueJson", field.getValueJson());
            item.put("sourceType", field.getSourceType());
            item.put("sourceRefId", field.getSourceRefId());
            item.put("provenanceId", field.getProvenanceId());
            item.put("isMarked", field.getIsMarked());
            item.put("isConfirmed", field.getIsConfirmed());
            item.put("confirmedBy", field.getConfirmedBy());
            item.put("confirmedAt", field.getConfirmedAt() == null
                    ? null : field.getConfirmedAt().toString());
            items.add(item);
        }
        return items;
    }

    /**
     * 章节部分。🔴 只冻<b>档案与红标用得上</b>的那九列
     *
     * <p>{@code renderStatus} 与 {@code wordBookmark} 刻意<b>不</b>冻，
     * 理由不是「它们不重要」，而是<b>它们在 MVP 里恒为 NULL、且没有写入方</b>
     * （见 {@code QlzgReportSectionMapper} 的类注释：两个 update 方法零调用）。
     * 冻一列恒空的列有两个坏处：
     * ① 它不携带信息，只是让快照多两个键；
     * ② 🔴 更要紧的是它<b>看起来</b>携带信息 ——
     * 三年后翻档案的人看到 {@code "renderStatus":null}，
     * 读出来的是「这一节当年没渲染过」，而真相是「这一列那年压根没人写」。
     * 一份归档快照里出现一句能被误读的假话，比少冻一列严重得多
     *
     * <p>⚠️ {@code parentId} 冻了而红标<b>不</b>比它：一节的父节变了必然带着
     * {@code level} 或 {@code sort} 一起变，那两个红标已经在比。
     * 冻它的理由是<b>复现</b>——章节树要靠它才拼得回来，
     * {@code level} + {@code sort} 分不清「不同父节下 sort 相同」的两节
     */
    private static List<Map<String, Object>> sectionItems(List<QlzgReportSectionDO> sections) {
        List<Map<String, Object>> items = new ArrayList<>(sections.size());
        for (QlzgReportSectionDO section : sections) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", section.getId());
            item.put("parentId", section.getParentId());
            item.put("sectionCode", section.getSectionCode());
            item.put("sectionTitle", section.getSectionTitle());
            item.put("clauseRef", section.getClauseRef());
            item.put("schemaPath", section.getSchemaPath());
            item.put("level", section.getLevel());
            item.put("sort", section.getSort());
            item.put("contentMode", section.getContentMode());
            items.add(item);
        }
        return items;
    }

    // ==================== 装配 ====================

    /**
     * 模板的交付物类型必须与要出的报告相同
     *
     * <p>🔴 库里那一列是 {@code NOT NULL} 且无默认值（脚本 18），但<b>存量行仍可能是空串</b>：
     * MySQL 对 {@code ADD COLUMN} 用隐式默认值、不受严格模式约束。
     * 那种行<b>任何类型都不匹配</b>，于是它建不出任何报告 ——
     * 这是诚实的：它逼着人去补那一列，而不是悄悄当成技术报告。
     */
    private void validateTemplateReportType(QlzgTemplateDO template, QlzgReportTypeEnum expected) {
        QlzgReportTypeEnum actual = QlzgReportTypeEnum.of(template.getReportType());
        if (actual == expected) {
            return;
        }
        String actualText = actual == null
                ? "一个不认识的类型（" + template.getReportType() + "）"
                : actual.getDescription();
        throw exception(TEMPLATE_REPORT_TYPE_MISMATCH, template.getTemplateName(),
                actualText, expected.getDescription());
    }

    /**
     * 取「这一版能不能用来成文」，四道连着问
     *
     * <p>🔴 用 {@code template.current_version_id} 作<b>权威</b>而不是
     * {@code template_version.is_current}：{@code qlzg_report} 记的是前者，
     * 两者不一致时「成文实际用的那一版」必须以被记下来的那一列为准
     * （{@code QlzgTemplateVersionMapper#selectCurrentByTemplateId} 的注释把这对
     * 互为校验的关系写死了）。
     *
     * <p>🔴 但那对关系仍然在这里<b>对一次账</b>，不一致就 WARN：
     * 真正的修复点在发布（三处写必须在同一个事务里，I4-b），
     * 而这里是<b>网</b>不是<b>闸</b> —— 一处漂移若没人对账，
     * 表现是「版本历史页高亮着第 3 版，报告实际用的是第 2 版」，两边都返回 200。
     */
    private QlzgTemplateVersionDO resolvePublishableVersion(QlzgTemplateDO template) {
        if (!Boolean.TRUE.equals(template.getIsPublished())) {
            throw exception(TEMPLATE_NOT_PUBLISHED, template.getTemplateName());
        }
        Long currentVersionId = template.getCurrentVersionId();
        if (currentVersionId == null) {
            // 🔴 is_published = 1 而 current_version_id IS NULL：那是发布事务写坏了，
            //    报「尚未发布」是<b>能让人看懂</b>的那一句（他会去重新发布一次），
            //    报 TEMPLATE_VERSION_NOT_EXISTS 会让他以为版本行被删了
            throw exception(TEMPLATE_NOT_PUBLISHED, template.getTemplateName());
        }
        QlzgTemplateVersionDO version = templateVersionMapper.selectByIdAcrossTenants(currentVersionId);
        if (version == null) {
            throw exception(TEMPLATE_VERSION_NOT_EXISTS);
        }
        Long markedCurrent = templateVersionMapper.selectCurrentIdByTemplateId(template.getId());
        if (!Objects.equals(currentVersionId, markedCurrent)) {
            log.warn("[resolvePublishableVersion][模板({}) 的 current_version_id={} 与 is_current 标记的 {} "
                            + "不是同一版 —— 成文按前者走，但版本历史页会高亮错的这一版]",
                    template.getId(), currentVersionId, markedCurrent);
        }
        if (!QlzgPlaceholderClosureStatusEnum.PASSED.getStatus()
                .equals(version.getPlaceholderClosureStatus())) {
            // 🔴 这一道是闸 B 的静态部分在【成文侧】的复述。发布时已经拦过一次，
            //    这里再拦是因为「发布」与「成文」之间隔着一段时间，
            //    而那段时间里有人可能直接改过库（闸 B 的结果就存在那张表上）
            throw exception(TEMPLATE_PLACEHOLDER_NOT_CLOSED, template.getTemplateName(),
                    countUnclosed(version), summarizeClosure(version));
        }
        return version;
    }

    /**
     * 解析模板版本冻结的 {@code section_schema} 快照，并跑 sort 交叉检查
     *
     * <p>🔴 读的是<b>快照</b>而不是品类当前那一列：品类改了 schema
     * （比如 2027-01-01 三个新准则同时生效），已经发布的模板版本<b>不跟着变</b> ——
     * 那份报告是按当时的准则出的，让它跟着改等于篡改历史。
     *
     * <p>🔴 {@code sortViolations()} 非空即抛，<b>不</b>只记日志：
     * 违规的后果是「市场比较法排到了实地查勘后面」，那是一份形式瑕疵的法定报告，
     * 而渲染、Word、闸 B 三处<b>都不会报错</b>。日志没人看，抛出去才有人改品类。
     */
    private QlzgSectionSchema parseSectionSchema(QlzgTemplateDO template,
                                                 QlzgTemplateVersionDO version) {
        QlzgSectionSchema schema;
        try {
            schema = QlzgSectionSchema.parse(version.getSectionSchemaSnapshot());
        } catch (IllegalArgumentException e) {
            throw exception(REPORT_SECTION_SCHEMA_INVALID, version.getId(), e.getMessage(),
                    template.getCategoryCode());
        }
        List<String> violations = schema.sortViolations();
        if (!violations.isEmpty()) {
            throw exception(REPORT_SECTION_SCHEMA_INVALID, version.getId(),
                    String.join("；", violations), template.getCategoryCode());
        }
        if (schema.nodes().isEmpty()) {
            // 🔴 一棵空树能通过上面两道检查（没有节点就没有违规），
            //    而它建出来的报告一节正文都没有 —— 渲染照出、Word 照排，
            //    客户拿到的是一份只有封面的技术报告。
            //    报 CATEGORY_SCHEMA_INVALID 而不是 SECTION_SCHEMA_INVALID：
            //    空的 nodes 是「缺必需键」那一种坏，不是 sort 错位那一种
            throw exception(CATEGORY_SCHEMA_INVALID, template.getCategoryCode(), "section_schema");
        }
        return schema;
    }

    /**
     * 标题：给了就用给的（截断到列宽），没给就从项目 / 标的 / 交付物类型派生
     *
     * <p>🔴 超长是<b>截断</b>不是报错：一个名字很长的项目（「XX 市 XX 区 XX 路 XX 号
     * XX 花园 3 幢 2 单元 501 室房地产抵押估价」）不该让报告建不出来，
     * 而 {@code varchar(255)} 溢出抛的是<b>没有 qlzg 错误码</b>的 SQLException，
     * 前端只能显示「系统异常」。
     */
    private static String resolveTitle(String title, QlzgProjectDO project,
                                       QlzgSubjectDO subject, QlzgReportTypeEnum type) {
        String resolved = StrUtil.isNotBlank(title) ? title.trim()
                : StrUtil.nullToEmpty(project.getProjectName()) + TITLE_SEPARATOR
                        + StrUtil.nullToEmpty(subject.getSubjectName()) + TITLE_SEPARATOR
                        + type.getDescription();
        return resolved.length() > TITLE_MAX_LEN ? resolved.substring(0, TITLE_MAX_LEN) : resolved;
    }

    /**
     * 按快照把章节树一行一行落进 {@code qlzg_report_section}
     *
     * <p>🔴 逐个 insert 而不是 {@code insertBatch}：子节的 {@code parent_id}
     * 是父行<b>插完之后</b>才有的自增主键，批量插的话拿不到它
     * （MP 的批量回填只在 {@code useGeneratedKeys} 生效时可靠，
     * 而依赖它就是把「树建对了」这件事交给驱动实现）。
     * 一棵树三四十行，逐条插的开销在这里不是问题。
     *
     * <p>🔴 幂等：{@code report_id} 上已经有章节就不再实例化。
     * 这不是防御式编程，{@code QlzgReportSectionMapper#selectByReportIdAndSectionCode}
     * 的注释把这条写成了<b>它自己</b>的防线 ——「真正的防线是实例化时的幂等」，
     * 而 {@code section_code} 在库上<b>没有</b>唯一键：实例化两遍不报错，
     * 表现是章节列表里每一节都出现两次，而那个方法命中多行时取哪一行是不确定的。
     *
     * <h3>🔴🔴 走<b>任意深度</b>，不是两层 —— 少一层是<b>静默</b>的</h3>
     * 这里原先是「外层 {@code schema.nodes()} + 内层 {@code node.children()}」的两层循环。
     * 1.0 的树最深两层，所以那个写法<b>从来没错过</b>；2.0 加了第三层
     * （S07-1 的七个测算子节 S07-1-1…S07-1-7），于是那 7 节<b>静默不进
     * {@code qlzg_report_section}</b>。
     *
     * <p>🔴 「静默」是这段的要害，链条上没有一处会响：
     * <ul>
     * <li>{@code QlzgSectionFactExtractor#treeDiff} 只对 <b>{@code required=true}</b>
     *     的缺行计 {@code missingRequiredCount}，而那七节按业务判据是
     *     {@code required=false}（它们只在技术报告里出现，结果报告不实例化）—— 一个都不报；</li>
     * <li>正文是照<b>模板 docx 的占位符</b>渲的、不照章节行走，
     *     所以纸上那七节<b>照样出现</b>。</li>
     * </ul>
     * 得到的状态是「<b>正文里有这一节、章节树里没有</b>」：评估师在工作台上点不到它、
     * {@code sections.S07_1_1.textLen} 恒为 0、任何读它的规则恒误判，
     * 而报告照出、闸 B 照过、定稿照成。
     *
     * <p>⚠️ 反过来<b>不要</b>用「把新子节标成 {@code required=true}」去让 R01 帮忙抓漏插：
     * 那会得到一条<b>谁都修不好</b>的 BLOCK（代码压根不插那些行），
     * 报告永远定不了稿，而报错指向 R01、真因在实例化。
     *
     * @return 本次插入的行数；已实例化过则返回 0
     */
    private int instantiateSections(Long reportId, QlzgSectionSchema schema) {
        Long existing = reportSectionMapper.selectCountByReportId(reportId);
        if (existing != null && existing > 0) {
            log.warn("[instantiateSections][报告({}) 已经有 {} 节了，跳过实例化 —— "
                    + "再实例化一遍会让每一节都出现两次，而库上没有唯一键能拦]", reportId, existing);
            return 0;
        }
        int count = 0;
        for (QlzgSectionSchema.Node node : schema.nodes()) {
            count += insertSectionTree(reportId, null, node, node.code());
        }
        return count;
    }

    /**
     * 插一行，再递归插它的<b>全部</b>后代
     *
     * <p>🔴 {@code schemaPath} 用<b>码</b>路径（{@code S07/S07-1/S07-1-1}）不用下标路径，
     * 理由写在 {@code QlzgReportSectionDO#schemaPath} 的注释里：
     * sort 用倍数编号正是为了「给品类子节留插入位」，
     * 也就是说<b>插入是预期会发生的</b>，而下标路径一插入就全体错位。
     *
     * @param parentPath 父行的码路径，顶层传节点自己的码
     * @return 本子树插入的行数（含自己）
     */
    private int insertSectionTree(Long reportId, Long parentId,
                                  QlzgSectionSchema.Node node, String parentPath) {
        QlzgReportSectionDO row = newSection(reportId, parentId, node, parentPath);
        reportSectionMapper.insert(row);
        int count = 1;
        for (QlzgSectionSchema.Node child : node.children()) {
            // 🔴 row.getId() 是 insert 回填的自增主键，必须在这一行的 insert【之后】才读
            count += insertSectionTree(reportId, row.getId(), child,
                    parentPath + "/" + child.code());
        }
        return count;
    }

    private static QlzgReportSectionDO newSection(Long reportId, Long parentId,
                                                  QlzgSectionSchema.Node node, String schemaPath) {
        QlzgReportSectionDO row = new QlzgReportSectionDO();
        row.setReportId(reportId);
        row.setParentId(parentId);
        row.setSectionCode(node.code());
        // 🔴 列是 NOT NULL：品类 schema 里漏写 title 的节点不该让报告建不出来，
        //    回落成章节码 —— 至少评估师在章节列表上看得见「S07 这一节标题是空的」，
        //    而回落成空串会让那一行在界面上是一片空白，看不出少了什么
        row.setSectionTitle(StrUtil.blankToDefault(node.title(), node.code()));
        row.setClauseRef(node.clauseRef());
        row.setSchemaPath(schemaPath);
        row.setLevel(node.level());
        row.setSort(node.sort());
        // 🔴 一律从 STATIC 起步：这一刻这一节确实只有模板里的静态文本。
        //    插了话术之后由 QlzgReportSectionMapper#updateContentMode 改成 MIXED，
        //    而【只允许往前改】——退回来等于宣称「这节一个字都不是话术或人写的」，
        //    I26 要靠 MIXED 的数量决定往话术库补什么
        row.setContentMode(QlzgSectionContentModeEnum.STATIC.getMode());
        // 🔴 renderStatus 与 wordBookmark 留 null，而它们在 MVP 里【一直】是 null：
        //    两列都没有写入方（M0 整份渲染，书签名要等 I9 的 M2 局部改写才有人要）。
        //    所以这里的 null 不是「还没渲染过」，而是「这一列这一轮不维护」——
        //    两者的区别见 QlzgReportSectionDO 那一列的注释
        return row;
    }

    /**
     * 挂不满只 WARN、不抛，理由见接口注释
     *
     * @return {@code updated} 原样返回，方便调用点累加
     */
    private int checkBound(String table, Long reportId, Collection<Long> ids, int updated) {
        int expected = ids == null ? 0 : ids.size();
        if (updated != expected) {
            log.warn("[bindEvidence][报告({}) 要挂 {} 条 {}，实际挂上 {} 条 —— "
                            + "差的那些已经有报告了，重新出稿时这是正常的]",
                    reportId, expected, table, updated);
        }
        return updated;
    }

    /**
     * {@code placeholder_closure_detail} 里<b>阻断项</b>的条数，供报错文本用
     *
     * <p>🔴 数的是<b>明细</b>而不是另一列计数：明细是闸 B 三道检查逐条写下来的，
     * 而 {@code TEMPLATE_PLACEHOLDER_NOT_CLOSED} 的第二个参数要的就是这个数。
     * 再造一列「未闭合个数」的话，两处在一次部分失败的发布之后就可能不一致，
     * 而报错文本里的数字是评估师唯一会去核对的东西。
     *
     * <p>🔴 只数 {@code blocking = true} 的那一批，与
     * {@link QlzgClosureResult#blockingCount()} 同一个口径：明细里还住着非阻断的
     * （填了原因的未映射、结果报告的必填字段缺失），而报错说的是
     * 「有 N 个占位符没有映射到字段，<b>不允许发布</b>」—— 把不阻断的也算进去，
     * 评估师按着数字去改，改完发现数字没变小，他会认为平台在骗他。
     */
    private static int countUnclosed(QlzgTemplateVersionDO version) {
        return restoredFindings(version).size();
    }

    /**
     * 把阻断项的明细拼成一句人能读的话，最多 5 条
     *
     * <p>🔴 截断而不是全列：一份模板能有几十个未闭合占位符，
     * 全部塞进报错的话评估师看到的是<b>一屏 JSON</b>，
     * 而他要做的第一件事只是「去模板设计器里把占位符面板打开」。
     *
     * <p>🔴 取的是 {@link QlzgClosureFinding#message()}，<b>不是</b>整行的
     * {@code String.valueOf(map)}：那一句话是闸 B 专门为「人能照着改」写的
     * （说清改哪里、改成什么），而 map 的字符串是
     * {@code {type=UNMAPPED_NO_REASON, blocking=true, …}} —— 五个键四个是内部词汇。
     */
    private static String summarizeClosure(QlzgTemplateVersionDO version) {
        List<QlzgClosureFinding> findings = restoredFindings(version);
        if (findings.isEmpty()) {
            return "明细为空";
        }
        List<String> items = new ArrayList<>(Math.min(findings.size(), 5));
        for (QlzgClosureFinding finding : findings.subList(0, Math.min(findings.size(), 5))) {
            items.add(finding.message());
        }
        return findings.size() > 5
                ? String.join("；", items) + "；…（共 " + findings.size() + " 条，详见模板详情页）"
                : String.join("；", items);
    }

    /**
     * 从 {@code json} 列读回来的明细里还原出<b>阻断项</b>
     *
     * <p>🔴 {@link QlzgClosureFinding#fromDetail} 对不认识的 {@code type} 返回 {@code null}，
     * 这里一并跳过：一份 2031 年写的明细里可能有一个今天不认识的类型，
     * 抛出去会让<b>成文</b>失败，而正确的表现是「这一条看不懂，其余照常拦」
     */
    private static List<QlzgClosureFinding> restoredFindings(QlzgTemplateVersionDO version) {
        List<Map<String, Object>> detail = version.getPlaceholderClosureDetail();
        if (detail == null || detail.isEmpty()) {
            return Collections.emptyList();
        }
        List<QlzgClosureFinding> findings = new ArrayList<>(detail.size());
        for (Map<String, Object> one : detail) {
            QlzgClosureFinding finding = QlzgClosureFinding.fromDetail(one);
            if (finding != null && finding.blocking()) {
                findings.add(finding);
            }
        }
        return findings;
    }

    private static List<Long> nullSafe(List<Long> ids) {
        return ids == null ? Collections.emptyList() : ids;
    }

}
