package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalcResultRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldBatchSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldBatchSaveRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldMaterialAttachReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldPendingRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportPhraseInsertReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.phrase.QlzgPhraseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.provenance.QlzgProvenanceDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportSectionDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateVersionDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.material.QlzgMaterialMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportSectionMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.template.QlzgTemplateVersionMapper;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgSectionFactExtractor;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldKindEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgSectionContentModeEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcResultService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.material.QlzgTextParagraphs;
import cn.enlev.ainb.module.qlzg.service.phrase.QlzgPhraseService;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.GATE_A_NUMERIC_LEAK;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_NOT_IN_PROJECT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_PARAGRAPH_OUT_OF_RANGE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PROVENANCE_NOT_IN_REPORT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_FIELD_KEY_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_FIELD_KIND_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_FIELD_NOT_EDITABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_FIELD_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_FIELD_NOT_IN_REPORT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_FIELD_NOT_MARKED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_FIELD_SECTION_AMBIGUOUS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_FIELD_SOURCE_TYPE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_FIELD_VALUE_SHAPE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_IMMUTABLE_AFTER_FINALIZED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_SECTION_NOT_IN_REPORT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_VERSION_NOT_EXISTS;

/**
 * 报告字段 Service 实现
 *
 * <h3>🔴 改一行值 = 「读出整行 → 改 → {@code updateById} 写回」，绝不凭空 {@code new}</h3>
 * 四态值列与两个来源列挂着 {@code FieldStrategy.ALWAYS}，
 * {@code new QlzgReportFieldDO()} 只设两列再 {@code updateById} 会把<b>四态值全部清成 NULL</b>，
 * 报告正文上那一项渲染成空白，而<b>没有任何一处报错</b>。
 * 见 {@link QlzgReportFieldDO} 与 {@code QlzgReportFieldMapper} 的类注释。
 *
 * <h3>🔴 改值会把已确认的红标<b>打回未确认</b></h3>
 * 一个红标被确认过、之后值又被改了，那么「已确认」确认的是<b>一个已经不存在的值</b>。
 * 留着 {@code is_confirmed = 1} 的话 R16 恒不触发，
 * 而前端仍会显示「已确认」—— 评估师看到的是一个绿灯，
 * 实际那格里的字已经换过了。这是本实现里最容易被下一个人「顺手优化掉」的一句，
 * 所以它单独占一段注释。
 *
 * <h3>🔴 一格的<b>证据</b>由本类落定，不由请求体落定（I6-a）</h3>
 * {@code provenance_id} 此前是前端回传的，于是「哪一行溯源挂在这一格上」由请求体决定：
 * 传一个别的报告的溯源编号，弹层照样弹出、内容照样 100% 来自 {@code qlzg_provenance}
 * （验收 D8② 形式上成立），而定稿那道覆盖率闸只看「有没有编号」——
 * 于是一份<b>证据属于另一个标的</b>的报告定得了稿，全程 200 无异常。
 * 现在 {@code MANUAL} 与 {@code PHRASE} 由服务端自己写一行，其余五档引用前先校验归属，
 * 见 {@link #resolveProvenanceId}。
 *
 * <h3>🔴 一格<b>属于哪一节</b>也由本类落定，不由请求体落定</h3>
 * {@code sectionId} 留空时按<b>冻结</b>的 {@code section_schema} 反查，见 {@link #deriveSection}。
 * 少这一步的后果不是「少一列」：渲染与复核读的是<b>两份</b>索引，
 * 前者不过滤孤儿行、后者按 {@code section_id} 分组并跳过它们，
 * 于是一格没绑章节的值会让 Word 照出正文、而复核清单上那一节恒为 0 字，
 * 一整排 BLOCK 规则判红，<b>存值那一次是 200、无异常、无日志</b>。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgReportFieldServiceImpl implements QlzgReportFieldService {

    /**
     * {@code MANUAL} 类溯源的定位符里那个时间戳的写法
     *
     * <p>🔴 精确到<b>秒</b>、不带毫秒：这一段文字会被人在质询现场念出来
     * （「录入人 1024 @ 2026-11-04 09:31:07」），
     * 而 {@code 2026-11-04T09:31:07.482} 里的 {@code T} 与毫秒是<b>机器的写法</b>，
     * 一份法定报告的档案里出现它，读的人会以为那是从日志里贴出来的
     */
    private static final DateTimeFormatter MANUAL_LOCATOR_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Resource
    private QlzgReportFieldMapper reportFieldMapper;
    /**
     * 🔴 只为了 {@code updateComposeStale} 一件事：值改了，那份已经成文的 Word 就不作数了
     *
     * <p>走 Mapper 而不走 {@link QlzgReportService}：后者是**状态机**的入口，
     * 而这里改的不是状态、是一个标记位。往接口上加一个
     * {@code markComposeStale(reportId)} 会让「谁能把报告打回未成文态」
     * 变成一条对全模块开放的公开能力，而它**只**该由「改值」这一个动作触发
     */
    @Resource
    private QlzgReportMapper reportMapper;
    @Resource
    private QlzgReportSectionMapper reportSectionMapper;
    @Resource
    private QlzgTemplateVersionMapper templateVersionMapper;
    @Resource
    private QlzgReportService reportService;
    @Resource
    private QlzgProjectService projectService;
    @Resource
    private QlzgCategoryService categoryService;
    /**
     * 🔴 只为了 {@code renderForReport} + {@code markUsed} 那一对。
     * 话术的<b>审核状态</b>由它自己把关（{@code PHRASE_NOT_APPROVED}），
     * 这里不复述一遍 —— 复述就是第二份口径，
     * 而「未审核文本能不能被插进法定报告」这件事只该有一个判据
     */
    @Resource
    private QlzgPhraseService phraseService;
    /**
     * 🔴 一格的<b>证据</b>写在这里，不写在调用方
     *
     * <p>{@code provenance_id} 此前是<b>前端回传</b>的（{@code QlzgReportFieldSaveReqVO} 里那一列），
     * 而前端回传意味着「哪一行溯源挂在这一格上」由请求体决定：
     * 传一个别的报告的溯源编号，弹层照样弹出、内容照样 100% 来自 {@code qlzg_provenance}
     * （D8② 形式上成立），而它显示的原文属于<b>另一个标的</b>。
     * 定稿那道覆盖率闸只看「有没有编号」，于是那份报告<b>定得了稿</b>。
     *
     * <p>🔴 现在的分工：{@code MANUAL} 与 {@code PHRASE} 由服务端<b>自己写</b>一行
     * （那两类的证据就是「谁在什么时候填的」与「哪一版模板的哪一节」，前端无从知晓）；
     * {@code CALC} / {@code PARAM} / {@code EXTRACT} / {@code AI} / {@code DEFAULT}
     * 仍然收前端回传的编号 —— 那几行是<b>别的阶段</b>写的
     * （测算、参数冻结），本方法只是<b>引用</b>，而引用要校验归属，
     * 见 {@link #validateCitedProvenance}
     */
    @Resource
    private QlzgProvenanceService provenanceService;
    /**
     * 🔴 只为了 {@link #attachMaterialProvenance} 一件事：读一行资料的归属与它那份字节
     *
     * <p>走 Mapper 而不走 {@code QlzgMaterialService}：本方法要的是
     * {@code projectId}（判归属）、{@code fileId}（当快照文件）与 {@code textContent}
     * （切出那一段），而 Service 上<b>没有</b>一个方法同时给这三样 ——
     * {@code getMaterialText} 给的 VO 里没有前两列。
     * 为这一处往那个接口上加一个「给报告字段用的读方法」，
     * 正是 {@code QlzgProvenanceWritePathGuardTest} 类注释最后一段拒绝的那件事：
     * Service 长出「给特定调用方用的读方法」是口径分叉的开始。
     *
     * <p>⚠️ {@code textContent} 在 DO 上标了 {@code select = false}，
     * 所以是<b>两趟</b>：{@code selectById} 拿归属，{@code selectTextContentById} 拿正文
     */
    @Resource
    private QlzgMaterialMapper materialMapper;
    /**
     * 🔴 只为了 {@link #usedMethodCodes} 一件事：这份报告用了哪几个评估方法
     *
     * <p>用 {@link ObjectProvider} 而不是直连，理由与 {@code QlzgReportComposeServiceImpl}
     * 上那一段逐字相同：本类属 {@code core}（作业台在任何形态下都在），
     * 而 {@code calc} 在 {@code REPORT_ONLY} / {@code REPORT_SIGN} 下<b>整个不装配</b>，
     * 直连的后果是那个形态压根起不来。
     *
     * <p>⚠️ 拿不到时的处置与「拿到了但一份结果确定行都没有」<b>刻意不同</b>，
     * 见 {@link #usedMethodCodes} 的返回值语义
     */
    @Resource
    private ObjectProvider<QlzgCalcResultService> calcResultServiceProvider;

    // ==================== 写 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long saveFieldValue(QlzgReportFieldSaveReqVO reqVO) {
        // 🔴 逐格保存就是「校验一遍 + 写一遍」，与批量走的是同两个方法。
        //    拆成两半不是为了批量才拆的：拆完之后「批量会不会写脏」这件事
        //    变成结构上写不出来（校验那一半不碰任何 Mapper 的写方法），
        //    而不是靠一句注释拜托下一个人别在事务里提前写
        return write(prepare(reqVO), reqVO);
    }

    /**
     * 🔴 <b>不做批量优化</b>：每一条都走完整的 {@link #prepare}，闸 A 一格都不跳
     *
     * <p>这一句是 D-6 登记的义务，也是风险表第 12 条。为性能把校验挪到批量之外
     * （「先批量 insert，再统一扫一遍闸 A」）看着只是换个顺序，
     * 实际是给约 90 个格子开一个数值泄漏后门：本仓没有任何一条复核规则
     * 能抓住 AI 编出来的数字 —— R07 比的是大写与小写，而两者由同一个错数生成；
     * R09 比的是离散度，而三个方法用同一个编出来的参数时离散度照样在 20% 以内。
     * 而这一格是要归档 30 年、要报备的数字。
     *
     * <h3>🔴 为什么是「先全部校验、再全部写」，而不是「逐条校验并写、末尾回滚」</h3>
     * 因为<b>部分提交在这张表上是不可恢复的</b>，三条实测依据：
     * <ol>
     *   <li>{@code qlzg_report_field} 的 {@code idx_report_key (report_id, field_key)}
     *       <b>不是唯一索引</b>（{@code 2026-10-30-qlzg-04-report-tables.sql:427}），
     *       而 {@code QlzgReportRenderModel#indexByFieldKey} 一个键<b>只渲一行</b>
     *       （{@code sort} 最小的那一行）。于是「写了一半 → 前端重发整批」
     *       会给已写成的那些格再造一行，而<b>第二行静默不渲染</b>：
     *       库里两行、纸上一行、全程 200 无异常；</li>
     *   <li>{@link #insertField} 是先 {@code insert} 字段行、<b>后</b>
     *       {@code resolveProvenanceId}（它会抛），所以一条失败的格子可能留下一行
     *       <b>没有溯源</b>的记录 —— 而它要等到定稿那一刻才以
     *       {@code REPORT_NUMERIC_FIELD_UNTRACED} 报出来，
     *       那时候谁也想不起来是哪一次批量留的；</li>
     *   <li>本仓<b>没有</b> {@code setRollbackOnly} 的先例（全后端唯一一处命中是
     *       一句测试注释，说的正是「回滚是靠<b>异常逃出去</b>触发的」）。
     *       在这里引入一个只有批量用的回滚机制，等于让「批量成不成」这件事
     *       依赖一段没有任何测试能覆盖的代码路径。</li>
     * </ol>
     *
     * <p>✅ 于是这里选的是<b>不需要回滚机制</b>的形状：{@link #prepare} 整段只读，
     * 所以「有格子被拒」这一刻<b>库里什么都没发生</b>，可以直接返回那个结构化响应体
     * （HTTP 200、{@code code} 0，见 {@code QlzgReportFieldBatchSaveRespVO}）。
     * {@code succeeded} 因此只有 {@code total} 与 {@code 0} 两个取值，
     * 那一句话是<b>实现的结果</b>，不是承诺。
     *
     * <h3>⚠️ 写入阶段仍然可能抛，那时是整体回滚</h3>
     * {@link #write} 里只剩 {@code resolveProvenanceId} 一类会抛的东西
     * （MANUAL / PHRASE 的溯源行是<b>写</b>出来的，搬不进只读的那一半）。
     * 它抛出去，事务按本仓一贯的方式回滚，前端拿到一个 {@code code != 0} 的响应体 ——
     * 响着失败，比静默的半截好。
     *
     * <h3>🔴 刻意<b>不</b>检查批内的重复 {@code fieldKey}</h3>
     * 同一个键出现两次是<b>合法</b>的：两条 item 各自显式传了不同的 {@code sectionId}
     * 时，{@code REPORT_FIELD_SECTION_AMBIGUOUS} 压根不会触发（那条只在
     * {@code sectionId} 为空、而两个节都声明了这个键时才报）。
     * 一刀切禁掉重复键，就会让批量对同一份请求给出与 {@code /field/save}
     * <b>不同的</b>判定 —— 那是本仓最忌讳的「两套实现」。
     * 风险如实记在这里：批内两条同键且都不传 {@code sectionId} 的 item，
     * 会各自反查到<b>同一节</b>、各写一行，于是撞上上面第 ① 条那个「第二行不渲染」。
     * 前端按「一格一条」装配请求就不会造出这个形状
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public QlzgReportFieldBatchSaveRespVO saveFieldValueBatch(QlzgReportFieldBatchSaveReqVO reqVO) {
        List<QlzgReportFieldSaveReqVO> items = reqVO.getItems();
        List<PreparedField> prepared = new ArrayList<>(items.size());
        List<QlzgReportFieldBatchSaveRespVO.Failure> failures = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            QlzgReportFieldSaveReqVO item = items.get(i);
            // 🔴 覆盖而不是校验：理由见 QlzgReportFieldBatchSaveReqVO 的类注释。
            //    覆盖之后「跨报告搬值」在结构上写不出来，而归属那两道校验照旧是响的
            item.setReportId(reqVO.getReportId());
            try {
                prepared.add(prepare(item));
            } catch (ServiceException e) {
                // 🔴 只收 ServiceException：它是「这一格填得不对」那一族。
                //    别的运行时异常（快照读不出来、JSON 解析炸了）一律<b>逃出去</b> ——
                //    那说明这一批压根没能被理解，收集它当「第 7 格不合格」是撒谎
                failures.add(new QlzgReportFieldBatchSaveRespVO.Failure(
                        i, item.getFieldKey(), e.getCode(), e.getMessage()));
            }
        }
        if (!failures.isEmpty()) {
            // 🔴 走到这里时库里一个字节都没写：prepare 整段只读
            return new QlzgReportFieldBatchSaveRespVO(items.size(), 0, failures);
        }
        for (int i = 0; i < prepared.size(); i++) {
            write(prepared.get(i), items.get(i));
        }
        return new QlzgReportFieldBatchSaveRespVO(items.size(), prepared.size(), List.of());
    }

    /**
     * 🔴 只读的一半：把「这一格能不能写、要写成什么形状」全部问完，<b>一个字节都不落库</b>
     *
     * <p>它与 {@link #write} 的分工就是批量那条纪律的兑现方式：判据全在这里，
     * 于是「有格子被拒」与「已经写了几格」这两件事不可能同时成立。
     *
     * <p>🔴 语句顺序与拆分之前<b>逐条相同</b>：闸 A 排在值形状之前（理由见接口注释），
     * 改值那一支的归属校验排在反查章节之前。批量收集到的错误顺序因此与
     * 逐格提交时抛出的顺序一致 —— 评估师在两种入口下看到的是同一句话
     */
    private PreparedField prepare(QlzgReportFieldSaveReqVO reqVO) {
        QlzgReportDO report = requireEditableReport(reqVO.getReportId());
        QlzgReportSectionDO section = requireSectionInReport(report.getId(), reqVO.getSectionId());

        QlzgReportFieldKindEnum kind = QlzgReportFieldKindEnum.of(reqVO.getFieldKind());
        if (kind == null) {
            throw exception(REPORT_FIELD_KIND_INVALID, reqVO.getFieldKind());
        }
        QlzgReportFieldSourceTypeEnum sourceType =
                QlzgReportFieldSourceTypeEnum.of(reqVO.getSourceType());
        if (sourceType == null) {
            throw exception(REPORT_FIELD_SOURCE_TYPE_INVALID, reqVO.getSourceType());
        }
        // 🔴 只装一次：下面「这个键合不合法」与「这一格属于哪一节」读的是<b>同一份</b>冻结快照。
        //    各查一次就是两条 {@code selectByIdAcrossTenants} 加两次 JSON 解析，
        //    而保存一格本来就慢（实测 22 格 7.99 秒），批量补齐时这份开销是乘上去的
        QlzgSectionSchema frozenSchema = frozenSectionSchema(report.getTemplateVersionId());
        requireFieldKeyKnown(report, reqVO.getFieldKey(), frozenSchema);

        // ========== 闸 A：AI 不许产数字 ==========
        // 🔴 排在值形状之前，理由见接口注释：先报「这一格不该由 AI 填」，
        //    他一次就知道要换来源；先报值形状，他会照着改值、改完再被闸 A 拦一次
        if (!sourceType.mayCarryNumber() && kind.isNumeric()) {
            // 🔴 是抛错不是警告：没有任何一条复核规则能抓住 AI 编出来的数字 ——
            //    R07 比的是大写与小写，而两者由同一个错数生成；
            //    R09 比的是离散度，而三个方法用同一个编出来的参数时离散度照样在 20% 以内
            throw exception(GATE_A_NUMERIC_LEAK, reqVO.getFieldKey(), kind.getDescription());
        }

        validateValueShape(reqVO.getFieldKind(), reqVO.getValueStr(), reqVO.getValueNum(),
                reqVO.getValueDate(), reqVO.getValueJson());

        // 🔴 改值那一支要读出的整行也在这一半里读：它的两道归属校验是<b>判据</b>，
        //    而「原来绑在哪一节」这个判据只有拿到那一行才判得了
        QlzgReportFieldDO existingRow = null;
        if (reqVO.getId() != null) {
            existingRow = reportFieldMapper.selectById(reqVO.getId());
            if (existingRow == null) {
                throw exception(REPORT_FIELD_NOT_EXISTS);
            }
            if (!Objects.equals(existingRow.getReportId(), report.getId())) {
                // 🔴 这一句是「一格值能不能被搬到另一份报告上」的唯一防线。
                //    少了它，前端传一个别的报告的字段编号 + 本报告的 reportId，
                //    就会把那份报告的值改成本报告提交的值，而两边都返回 200
                // 🔴 不复用 REPORT_SECTION_NOT_IN_REPORT：那条的文案说的是「章节」，
                //    而这里坏的是「字段」。评估师照着一句讲章节的话去查字段归属，
                //    会先把章节树翻一遍
                throw exception(REPORT_FIELD_NOT_IN_REPORT, existingRow.getId(), report.getId());
            }
        }
        return new PreparedField(report, section,
                boundSection(report, section, existingRow, reqVO.getFieldKey(), frozenSchema),
                kind, sourceType, existingRow);
    }

    /**
     * 🔴 写的一半：只装配与落库，<b>不再判任何业务规则</b>
     *
     * <p>这一段里剩下的唯一一处会抛的是 {@code resolveProvenanceId}
     * （MANUAL / PHRASE 的溯源行是<b>写</b>出来的，搬不进只读的那一半）。
     * 它抛出去就让事务回滚，见 {@link #saveFieldValueBatch} 的注释
     */
    private Long write(PreparedField prepared, QlzgReportFieldSaveReqVO reqVO) {
        boolean marked = resolveMarked(prepared.sourceType());
        if (prepared.existingRow() == null) {
            return insertField(prepared.report(), prepared.boundSection(), reqVO,
                    prepared.kind(), prepared.sourceType(), marked);
        }
        return updateField(prepared, reqVO, marked);
    }

    /**
     * 这一格要绑在哪一节
     *
     * <p>🔴 三种情况，只有第 ③ 种要反查：
     * ① 调用方显式传了章节 → 就是它（{@code requireSectionInReport} 已经校过归属）；
     * ② 没传、而库里那一行本来就绑着 → 返回 {@code null} 表示<b>不动这一列</b>。
     *    「省略 sectionId」的意思是【不改这一列】，与 {@code sort} 那一句同一个约定；
     *    而设成 null 在本表根本写不进去 —— {@code section_id} 没挂
     *    {@code FieldStrategy.ALWAYS}，MP 的 NOT_NULL 更新策略会把它从 UPDATE 里整个摘掉。
     *    所以「传空 = 解绑」这件事谁都做不到，那就别在写入那一半里写一句
     *    看着像解绑、实际什么都没发生的赋值；
     * ③ 没传、而库里那一行也是空的（新建时恒为这一支）→ 按冻结快照反查补上。
     *    🔴 这一支正是存量孤儿行的修复路径：报告 13 那 28 行就是这么来的，
     *    它们渲进了 Word，而复核看见的是一份全空的报告
     *
     * @param existingRow 改值时读出的那一行，新建时为 {@code null}
     * @return 要写进 {@code section_id} 的那一节；{@code null} = 不动这一列
     */
    private QlzgReportSectionDO boundSection(QlzgReportDO report, QlzgReportSectionDO section,
                                             QlzgReportFieldDO existingRow, String fieldKey,
                                             QlzgSectionSchema frozenSchema) {
        if (section != null) {
            return section;
        }
        if (existingRow != null && existingRow.getSectionId() != null) {
            return null;
        }
        return deriveSection(report, fieldKey, frozenSchema);
    }

    /**
     * {@link #prepare} 问完之后，{@link #write} 要用的全部东西
     *
     * @param report        这一格所属的报告（{@code requireEditableReport} 已经校过可编辑）
     * @param section       请求里<b>显式传</b>的那一节，可为 {@code null}。
     *                      🔴 它与 {@code boundSection} <b>不是</b>同一个东西，
     *                      而写入那一半两个都要：建溯源行时，新建传的是解析出来的那一节、
     *                      改值传的是请求里那一节 —— 这个不对称是拆分之前就有的，逐字保留
     * @param boundSection  要写进 {@code section_id} 的那一节，{@code null} = 不动这一列，
     *                      见 {@link #boundSection} 的三种情况
     * @param kind          字段种类（已解析成枚举，{@code null} 的那一支在 prepare 里就抛了）
     * @param sourceType    值的来源（同上）
     * @param existingRow   改值时读出的那一行，新建时为 {@code null}。
     *                      🔴 带着它而不是到写入那一半再 {@code selectById} 一次：
     *                      类注释第一段那条「读出整行再改」的纪律要求读与写在同一个上下文里，
     *                      而批量时两次读之间还夹着别的 89 格
     */
    private record PreparedField(QlzgReportDO report, QlzgReportSectionDO section,
                                 QlzgReportSectionDO boundSection,
                                 QlzgReportFieldKindEnum kind,
                                 QlzgReportFieldSourceTypeEnum sourceType,
                                 QlzgReportFieldDO existingRow) {
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long insertPhrase(QlzgReportPhraseInsertReqVO reqVO) {
        QlzgReportDO report = requireEditableReport(reqVO.getReportId());
        QlzgReportSectionDO section = requireSectionInReport(report.getId(), reqVO.getSectionId());

        // 🔴 渲染在前、计数在后：渲染会抛（话术不存在 / 未审核 / 占位符取不到值），
        //    抛了就不该给 usage_count +1 ——「被插入过一份报告」是那个计数的全部语义，
        //    计在「被看过」或「渲染过但没插进去」上，
        //    一条排第一却从没人用的话术会一直排第一，那是自我强化
        QlzgPhraseService.Rendered rendered =
                phraseService.renderForReport(reqVO.getPhraseId(), report.getId());
        if (!rendered.warnings().isEmpty()) {
            // 🔴 不抛，但要让调用方看见：这两类（正文里残留 {{...}} / 花括号结构不对）
            //    不是「事实缺失」，可它们会在报告里印出字面量，
            //    而出稿期闸 B 扫的是【渲染产物】，扫不到「值里面的花括号」
            log.warn("[insertPhrase][话术({}) 插进报告({}) 时带了 {} 条警示：{}]",
                    reqVO.getPhraseId(), report.getId(), rendered.warnings().size(),
                    rendered.warnings());
        }

        QlzgReportFieldSaveReqVO save = new QlzgReportFieldSaveReqVO();
        save.setReportId(report.getId());
        save.setSectionId(section.getId());
        save.setFieldKey(reqVO.getFieldKey());
        // 🔴 一律 TEXT：话术产出的是一整段散文。前端若能指定 AMOUNT，
        //    一条话术就能变成一个金额字段，而闸 A 只拦 source_type=AI 的数值泄漏，
        //    PHRASE 不在它的判据里
        save.setFieldKind(QlzgReportFieldKindEnum.TEXT.getKind());
        save.setPlaceholder(reqVO.getPlaceholder());
        save.setSort(reqVO.getSort());
        save.setValueStr(rendered.content());
        save.setSourceType(QlzgReportFieldSourceTypeEnum.PHRASE.getType());
        save.setSourceRefId(reqVO.getPhraseId());
        Long fieldId = saveFieldValue(save);

        advanceContentMode(section);
        phraseService.markUsed(reqVO.getPhraseId());
        log.info("[insertPhrase][话术({}) → 报告({}) 章节({}) 字段({})]",
                reqVO.getPhraseId(), report.getId(), section.getId(), fieldId);
        return fieldId;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long attachMaterialProvenance(QlzgReportFieldMaterialAttachReqVO reqVO) {
        QlzgReportFieldDO field = getField(reqVO.getFieldId());
        if (field == null) {
            throw exception(REPORT_FIELD_NOT_EXISTS);
        }
        // 🔴 先判存在、再判可写，与 confirmField 同一个顺序：
        //    反过来的话「一份已定稿报告上的一个不存在的字段」会报「这一份不能再改」，
        //    而调用方要修的是那个字段编号
        QlzgReportDO report = requireEditableReport(field.getReportId());

        QlzgMaterialDO material = materialMapper.selectById(reqVO.getMaterialId());
        if (material == null) {
            throw exception(MATERIAL_NOT_EXISTS);
        }
        // 🔴 归属校验排在切段之前：跨项目的那一份资料切出来的段落是【合法】的，
        //    而合法性正是它危险的地方 —— 弹层会如实显示一段原文，
        //    那段原文属于另一个标的（理由全文见 MATERIAL_NOT_IN_PROJECT）
        if (!Objects.equals(material.getProjectId(), report.getProjectId())) {
            throw exception(MATERIAL_NOT_IN_PROJECT, material.getFileName(), report.getReportNo());
        }

        // 🔴 两趟读：selectById 拿不到 text_content（DO 上那一列标了 select = false，
        //    为的是资料列表页每翻一页都不把 20 份全文拖过网络）
        String text = materialMapper.selectTextContentById(material.getId());
        String paragraph = QlzgTextParagraphs.at(text, reqVO.getParagraphNo());
        if (paragraph == null) {
            // 🔴 越界与「这份资料没有正文」共用一条码，靠总段数区分；
            //    刻意【不】回落成整篇正文 —— 回落之后弹层照样弹出、照样显示一段原文，
            //    界面看起来是「定位成功了」，而 locator 上那个段号指的是另一段话
            throw exception(MATERIAL_PARAGRAPH_OUT_OF_RANGE,
                    reqVO.getParagraphNo(), QlzgTextParagraphs.count(text));
        }

        // 🔴 定位符带上文件名：清单端点刻意不 join 资料表，
        //    光一个「s12」说不出是哪份文件。文件名是【写下来那一刻】拷过来的一份快照，
        //    不是查询期的 join —— 与 CASE 类那句「终选记录 qlzg_case_match #{id}」、
        //    MANUAL 类那句「录入人 {userId} @ {时间}」是同一种做法
        //
        // ⚠️ 与 §11.8.1 那张表约定的「p{页码}#s{段落序号}」相比，这里【刻意少了页码】：
        //    页码要求抽取保留页边界，而 text_content 是一份【纯文本】——
        //    docx 压根没有页（分页是渲染期才有的性质），PDF 走 Tika 出来的正文也不带页分隔符，
        //    qlzg_material.page_count 只是元数据里的一个总数，答不出「第 12 段在第几页」。
        //    于是这里给的是「哪份文件的第几段」，而不是编一个查不出来的页码：
        //    locator 是三年后要被人照着去翻原件的，写一个假的 p3 比不写页码坏得多。
        //    真要页码，先决条件是抽取期按页落库（归 I10 的 qlzg_material_search），
        //    那时 locator 的格式要跟着换，而【已写下的行不会自动补】——
        //    所以别在这里先埋一个 p{n} 的占位。D8 判据③的这一半因此是「如实偏离」，
        //    验收记录里要这么写，不要写成通过
        String locator = material.getFileName() + " s" + reqVO.getParagraphNo();

        Long existing = findAttachedMaterial(field.getId(), material.getId(), locator);
        if (existing != null) {
            // 🔴 幂等：同一段资料重复挂不新写一行。溯源表只追加（Service 压根不声明 update），
            //    不去重的话弹层会显示「这一格有两个出处」而两个说的是同一段话 ——
            //    与 manualProvenanceId 里「值没动就沿用」是同一条纪律
            log.info("[attachMaterialProvenance][字段({}) 已经挂着资料({}) 的 {}，沿用溯源({})]",
                    field.getId(), material.getId(), locator, existing);
            return existing;
        }

        Long provenanceId = provenanceService.create(QlzgProvenanceService.CreateCommand.builder()
                .reportId(report.getId())
                .fieldId(field.getId())
                .sourceType(QlzgProvenanceSourceTypeEnum.MATERIAL)
                .sourceId(material.getId())
                .locator(locator)
                .snapshotText(paragraph)
                // 🔴 指资料那一份字节。D8 判据③要的是「点开看到原文快照，而不是一个链接」，
                //    而 snapshot_text 已经满足了那一句；这一列是给「抽出来的字与原件
                //    是不是一样」这个核对动作留的 —— 抽取抽错（乱码、只抽到页眉页脚）
                //    是【完全隐形】的失败，状态是 SUCCESS、没有错误信息，
                //    只有对着原件看一眼才发现
                .snapshotFileId(material.getFileId())
                .snapshotAt(LocalDateTime.now())
                .build());
        log.info("[attachMaterialProvenance][资料({}) 的 {} → 报告({}) 字段({}) 溯源({})]",
                material.getId(), locator, report.getId(), field.getId(), provenanceId);
        return provenanceId;
    }

    /**
     * 这一格上<b>已经挂过</b>的同一段资料依据，没有则 {@code null}
     *
     * <p>🔴 判据是三元组（类型 + 资料编号 + 定位符），<b>不</b>是「这一格有没有 MATERIAL 行」：
     * 后者会让「先挂了权证第 12 段、再挂查勘记录第 3 段」这个<b>正当</b>的动作被当成重复 ——
     * 一格的值同时有两份资料佐证是常见情形（面积看权证、现状看查勘记录），
     * 而按三元组判只挡「同一段被挂两次」
     *
     * <p>⚠️ 走 {@code getProvenanceListByField} 而不是新加一个 Mapper 查询：
     * 那一格上的溯源行是个位数，而 {@code QlzgProvenanceService} 的接口
     * <b>正好</b>声明了六个方法并由守卫钉死 —— 为一次去重加第七个，
     * 就得同时改那条守卫，而改守卫的成本应当留给「真的要加一个能力」的时候
     */
    private Long findAttachedMaterial(Long fieldId, Long materialId, String locator) {
        for (QlzgProvenanceDO row : provenanceService.getProvenanceListByField(fieldId)) {
            if (QlzgProvenanceSourceTypeEnum.MATERIAL.getType().equals(row.getSourceType())
                    && Objects.equals(row.getSourceId(), materialId)
                    && locator.equals(row.getLocator())) {
                return row.getId();
            }
        }
        return null;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void confirmField(Long fieldId) {
        QlzgReportFieldDO field = getField(fieldId);
        if (field == null) {
            throw exception(REPORT_FIELD_NOT_EXISTS);
        }
        // 🔴 先判存在、再判可写，最后才看 markConfirmed 的返回值：
        //    顺序反了会把「没标红」报成「不存在」
        //    （markConfirmed 的 WHERE 里带着 is_marked = 1，两种情况都返回 0）
        requireEditableReport(field.getReportId());
        if (!Boolean.TRUE.equals(field.getIsMarked())) {
            throw exception(REPORT_FIELD_NOT_MARKED, field.getFieldKey());
        }
        Long confirmedBy = SecurityFrameworkUtils.getLoginUserId();
        int updated = reportFieldMapper.markConfirmed(fieldId, confirmedBy, LocalDateTime.now());
        if (updated == 0) {
            // 🔴 走到这里说明「读出来时标红、写下去时不标红了」——
            //    两个事务之间的竞态，或有人直接改了库。报「没标红」，
            //    因为它就是库里此刻的真相
            throw exception(REPORT_FIELD_NOT_MARKED, field.getFieldKey());
        }
        log.info("[confirmField][字段({}) {} 由用户({}) 确认]",
                fieldId, field.getFieldKey(), confirmedBy);
    }

    // ==================== 读 ====================

    @Override
    public List<QlzgReportFieldDO> getFieldsByReport(Long reportId) {
        return reportFieldMapper.selectListByReportId(reportId);
    }

    @Override
    public List<QlzgReportFieldDO> getFieldsBySection(Long sectionId) {
        return reportFieldMapper.selectListBySectionId(sectionId);
    }

    @Override
    public QlzgReportFieldDO getField(Long id) {
        return id == null ? null : reportFieldMapper.selectById(id);
    }

    /**
     * 作业台的主查询。🔴 {@code label} / {@code unit} / {@code rendered} 三个都在<b>这里</b>算好，
     * 而不是把四态原值丢给前端让它自己拼
     *
     * <p>理由是 {@link QlzgReportValueFormatter} 类注释里那三条口径：
     * 小数位取品类 {@code param_schema} 的 {@code scale}、单位取 {@code unit}、
     * 而 {@code storesFraction=true} 的项要 <b>×100 再补 {@code %}</b>
     * （模板标签上刻意不带 {@code %}）。前端另写一份的话，
     * 作业台上显示的数与报告正文里的数会在小数位上分岔，
     * 而<b>没有任何一条复核规则读得到这一处</b>—— R07 比的是「大写与小写是不是同一个数」，
     * 两边都取自同一个 {@code final_value_in_words} / {@code final_value}，
     * 格式化这一层的分岔它看不见。
     *
     * <p>🔴 品类 {@code param_schema} 读的是<b>当前</b>定义，不是冻结快照 ——
     * 与 {@link #allowedFieldKeys} 同一个不对称，同一条正解
     * （给 {@code qlzg_report} 补 {@code param_schema_snapshot}），在那之前不要顺手改。
     */
    @Override
    public List<QlzgReportFieldRespVO> getFieldList(Long reportId) {
        QlzgReportDO report = reportService.validateReportExists(reportId);
        List<QlzgReportFieldDO> rows = reportFieldMapper.selectListByReportId(report.getId());
        if (rows.isEmpty()) {
            return Collections.emptyList();
        }
        QlzgProjectDO project = projectService.validateProjectExists(report.getProjectId());
        Map<String, QlzgParamSchemaItem> paramByKey = QlzgReportRenderModel.indexParamByKey(
                categoryService.getParamSchemaItems(project.getCategoryCode(), null));
        List<QlzgReportFieldRespVO> list = new ArrayList<>(rows.size());
        for (QlzgReportFieldDO row : rows) {
            QlzgReportFieldRespVO vo = QlzgReportFieldRespVO.of(row);
            QlzgParamSchemaItem item = paramByKey.get(row.getFieldKey());
            vo.setLabel(item == null || item.getLabel() == null || item.getLabel().isBlank()
                    ? row.getFieldKey() : item.getLabel());
            vo.setUnit(item == null ? null : item.getUnit());
            vo.setRendered(QlzgReportValueFormatter.format(row, item));
            list.add(vo);
        }
        return list;
    }

    /**
     * 作业台的「按模板补齐待填格」。接口注释讲了它为什么必须存在、为什么<b>不建行</b>；
     * 这里只讲三条实现上的判据
     *
     * <h3>🔴 外层遍历<b>键</b>、内层问 {@code sectionCodesDeclaring}，不是反过来遍历节</h3>
     * 遍历 {@code flatten()} 再读每个节点的 {@code fieldKeys()} 会得到同一批格子，
     * 但那是<b>第二份</b>「这一格属于哪一节」的实现 ——
     * {@link QlzgSectionSchema#sectionCodesDeclaring} 的 javadoc 逐字要求只能有一份，
     * 而写字段那一刻（{@link #deriveSection}）用的就是它。
     * 两份实现漂开的表现是「界面上补齐了、复核看不见」，见接口注释。
     *
     * <h3>🔴 排除判据是「这个键在本报告<b>已经有行</b>」，不看那一行有没有值</h3>
     * {@code QlzgReportRenderModel#indexByFieldKey} 一个键只渲<b>一行</b>
     * （同键多行时取 {@code sort} 最小的那一行）。已经有行还出一格的话，
     * 评估师填下去的那一行<b>静默不渲</b>：存值 200、界面上那一格从待填清单里消失、
     * Word 里仍是旧值。按「有没有值」判就会造出这个局面 ——
     * 一格有行但值是空的（四态全空）是<b>合法</b>状态，
     * 它渲染成「【缺值】xxx」并被数进 {@code value_missing_count}，
     * 修它要去改<b>已有那一行</b>，不是再建一行。
     *
     * <h3>🔴 冻结的树里有这一节、而报告的章节实例里没有 → 这一格<b>不出</b></h3>
     * 与 {@link #deriveSection} 的处置刻意不同：那边是「评估师已经填了值」，
     * 拦下来等于把他的字丢掉，所以如实存成孤儿 + 一条 WARN；
     * 这边只是<b>建议清单</b>，出一格点下去必然存不进去（{@code sectionId} 指着
     * 一个不存在的行，{@code requireSectionInReport} 抛
     * {@code REPORT_SECTION_NOT_IN_REPORT}）。少一格建议是无害的，
     * 而两棵树不一致这件事本身由 {@code treeDiff}（R01 / R05）在复核清单上说
     */
    @Override
    public List<QlzgReportFieldPendingRespVO> getPendingFieldList(Long reportId) {
        QlzgReportDO report = reportService.validateReportExists(reportId);
        QlzgSectionSchema frozenSchema = frozenSectionSchema(report.getTemplateVersionId());
        if (frozenSchema == null) {
            return Collections.emptyList();
        }
        Map<String, QlzgSectionSchema.Node> nodeByCode = new LinkedHashMap<>();
        for (QlzgSectionSchema.Node node : frozenSchema.flatten()) {
            nodeByCode.putIfAbsent(node.code(), node);
        }
        Map<String, QlzgReportSectionDO> sectionByCode = new LinkedHashMap<>();
        for (QlzgReportSectionDO section
                : reportSectionMapper.selectListByReportId(report.getId())) {
            sectionByCode.putIfAbsent(section.getSectionCode(), section);
        }
        if (nodeByCode.isEmpty() || sectionByCode.isEmpty()) {
            return Collections.emptyList();
        }

        Set<String> keysWithRows = new LinkedHashSet<>();
        for (QlzgReportFieldDO row : reportFieldMapper.selectListByReportId(report.getId())) {
            if (row.getFieldKey() != null) {
                keysWithRows.add(row.getFieldKey());
            }
        }
        QlzgProjectDO project = projectService.validateProjectExists(report.getProjectId());
        // 🔴 scope 传 null = 不过滤，与 allowedFieldKeys 同一条理由：
        //    章节树声明的键三种 scope 都可能是，按 scope 收窄就会漏掉一类，
        //    而漏掉的表现是「这一格的中文名与 field_kind 都没有」——
        //    回落成 TEXT 之后，一个本该是 AMOUNT 的格子在界面上是个多行文本框
        Map<String, QlzgParamSchemaItem> paramByKey = QlzgReportRenderModel.indexParamByKey(
                categoryService.getParamSchemaItems(project.getCategoryCode(), null));
        Set<String> usedMethods = usedMethodCodes(report);

        List<QlzgReportFieldPendingRespVO> out = new ArrayList<>();
        for (String fieldKey : frozenSchema.declaredFieldKeys()) {
            if (keysWithRows.contains(fieldKey)) {
                continue;
            }
            for (String code : frozenSchema.sectionCodesDeclaring(fieldKey)) {
                QlzgSectionSchema.Node node = nodeByCode.get(code);
                QlzgReportSectionDO section = sectionByCode.get(code);
                if (node == null || section == null || !methodInUse(node, usedMethods)) {
                    continue;
                }
                out.add(pendingOf(section, node, fieldKey, paramByKey.get(fieldKey)));
            }
        }
        return out;
    }

    /**
     * 这份报告用了哪几个评估方法 —— 只为了过滤 S07-1…S07-5 五个方法子节
     *
     * <p>🔴 口径与<b>成文</b>一致（{@code QlzgReportComposeServiceImpl#loadCalcFacts}
     * 用的同一个方法、同一份 participants），而<b>不</b>是复核那一份
     * （{@code QlzgCalcResultMapper#selectLatestByReportId}）：后者按 {@code report_id} 取，
     * 而那一列要到<b>出过稿</b>才由 {@code bindReport} 填上 ——
     * 作业台恰恰是出稿<b>之前</b>用的，按报告取会恒返回 {@code null}，
     * 于是五个方法子节一格都建议不出来。
     * 「纸上会印出来的方法子节，作业台就该让人填得着」，所以跟成文取同一份。
     *
     * <p>🔴 三态，不是两态：
     * <ul>
     * <li>{@code null} = <b>不知道</b>（这个部署没装配 {@code calc} 模块）。
     *     此时<b>不过滤</b>：那个形态下测算在客户自己系统里做（§2.6.2），
     *     方法子节那几格<b>只能手填</b>，藏起来等于把一类合法形态的格子删掉；</li>
     * <li>空集 = 装配了、而这个标的<b>还没有结果确定行</b>。此时把方法子节全滤掉：
     *     还没定方法就在「成本法」那一节里填一个结果值，是把一个没算过的数写进法定报告，
     *     而 R36「参数有依据」判的正是这类格子。做完结果确定它们自己会出现；</li>
     * <li>非空 = 按它过滤。</li>
     * </ul>
     *
     * <p>⚠️ <b>不</b>按 {@code status} 过滤 participants（成文也不过滤）：
     * 一次 STALE / FAILED 的测算仍然会被成文渲进方法子节的表格，
     * 而这里滤掉它的话，纸上有一节、作业台一格都不建议 ——
     * 评估师看着那份 Word 找不着地方填
     */
    private Set<String> usedMethodCodes(QlzgReportDO report) {
        QlzgCalcResultService calcResultService = calcResultServiceProvider.getIfAvailable();
        if (calcResultService == null) {
            return null;
        }
        QlzgCalcResultRespVO result =
                calcResultService.getLatestCalcResultRespVOBySubjectId(report.getSubjectId());
        if (result == null || result.getParticipants() == null) {
            return Collections.emptySet();
        }
        Set<String> codes = new LinkedHashSet<>();
        for (QlzgCalcResultRespVO.Participant participant : result.getParticipants()) {
            if (participant != null && participant.getMethodCode() != null
                    && !participant.getMethodCode().isBlank()) {
                codes.add(participant.getMethodCode());
            }
        }
        return codes;
    }

    /** 这一节的方法（若有）在这份报告里用上了没有。见 {@link #usedMethodCodes} 的三态 */
    private static boolean methodInUse(QlzgSectionSchema.Node node, Set<String> usedMethods) {
        String methodCode = node.methodCode();
        if (methodCode == null || methodCode.isBlank()) {
            return true;
        }
        return usedMethods == null || usedMethods.contains(methodCode);
    }

    private static QlzgReportFieldPendingRespVO pendingOf(QlzgReportSectionDO section,
                                                          QlzgSectionSchema.Node node,
                                                          String fieldKey,
                                                          QlzgParamSchemaItem item) {
        QlzgReportFieldPendingRespVO vo = new QlzgReportFieldPendingRespVO();
        vo.setSectionId(section.getId());
        vo.setSectionCode(section.getSectionCode());
        // 🔴 用<b>实例行</b>的标题、回落到冻结树上的标题：侧栏那一列印的是实例行的标题，
        //    两处不一致的话评估师会以为待填清单说的是另一节
        vo.setSectionTitle(StringUtils.hasText(section.getSectionTitle())
                ? section.getSectionTitle() : node.title());
        vo.setFieldKey(fieldKey);
        vo.setLabel(item == null || !StringUtils.hasText(item.getLabel())
                ? fieldKey : item.getLabel());
        vo.setUnit(item == null ? null : item.getUnit());
        // 🔴 认不出来的 field_kind 一律回落 TEXT，不原样交出去：交出去的话前端存回来
        //    会撞 REPORT_FIELD_KIND_INVALID，而报错指的是一个他在下拉里选不到的值
        QlzgReportFieldKindEnum kind =
                item == null ? null : QlzgReportFieldKindEnum.of(item.getFieldKind());
        vo.setFieldKind((kind == null ? QlzgReportFieldKindEnum.TEXT : kind).getKind());
        vo.setRequired(item != null && item.mustBePresent());
        vo.setFactBacked(QlzgSectionFactExtractor.factBackedKeys(node.code()).contains(fieldKey));
        return vo;
    }

    // ==================== 值形状 ====================

    @Override
    public void validateValueShape(String fieldKind, String valueStr, BigDecimal valueNum,
                                   LocalDate valueDate, Map<String, Object> valueJson) {
        QlzgReportFieldKindEnum kind = QlzgReportFieldKindEnum.of(fieldKind);
        if (kind == null) {
            // 🔴 调用方（saveFieldValue）已经先查过一次，这里再查是给「别处直接调本方法」兜底 ——
            //    接口是 public 的，而一条 NPE 会把「字段种类写错了」这件事
            //    报成「系统异常」
            throw exception(REPORT_FIELD_KIND_INVALID, fieldKind);
        }
        List<String> filled = new ArrayList<>(4);
        if (valueStr != null && !valueStr.isBlank()) {
            filled.add("value_str");
        }
        if (valueNum != null) {
            filled.add("value_num");
        }
        if (valueDate != null) {
            filled.add("value_date");
        }
        if (valueJson != null && !valueJson.isEmpty()) {
            filled.add("value_json");
        }
        String expected = expectedStateOf(kind);
        if (filled.size() > 1) {
            throw exception(REPORT_FIELD_VALUE_SHAPE_INVALID, fieldKind,
                    "同时填了 " + String.join(" 与 ", filled) + "，而 field_kind="
                            + kind.getKind() + " 只该填 " + expected);
        }
        if (filled.isEmpty()) {
            // 🔴 空值不拦：它渲成「【缺值】field_key」，成文时被数进
            //    qlzg_report.value_missing_count，而定稿那道闸（REPORT_VALUE_MISSING）会阻断出稿。
            //    在这里抛的话，评估师就没办法「先建一格、回头再填」——
            //    而那正是作业台最常见的操作顺序
            // ⚠️ 这一句原先写的是「被出稿期闸 B 数进 placeholder_remaining」，那是假的：
            //    闸 B 的两个计数器认的都是花括号，而【缺值】刻意不带花括号
            //    （理由见 QlzgReportRenderModel 的类注释）。假注释比没有注释更坏 ——
            //    它让下一个读代码的人以为空值有闸看着，于是不去补，
            //    而它挡住的正是唯一会来修这件事的那个人。脚本 23 补上了那一维
            return;
        }
        if (!filled.get(0).equals(expected)) {
            throw exception(REPORT_FIELD_VALUE_SHAPE_INVALID, fieldKind,
                    "填的是 " + filled.get(0) + "，而 field_kind=" + kind.getKind()
                            + " 只该填 " + expected);
        }
    }

    /** 一态对一列。🔴 这份对应关系是 {@link QlzgReportFieldDO} 类注释里那张表的代码版 */
    private static String expectedStateOf(QlzgReportFieldKindEnum kind) {
        return switch (kind) {
            case TEXT -> "value_str";
            case AMOUNT, RATE, AREA, COUNT -> "value_num";
            case DATE -> "value_date";
        };
    }

    // ==================== 内部装配 ====================

    private Long insertField(QlzgReportDO report, QlzgReportSectionDO section,
                             QlzgReportFieldSaveReqVO reqVO,
                             QlzgReportFieldKindEnum kind,
                             QlzgReportFieldSourceTypeEnum sourceType, boolean marked) {
        QlzgReportFieldDO row = new QlzgReportFieldDO();
        row.setReportId(report.getId());
        // 🔴 写【解析出来的那一节】而不是请求体里的那一列：调用方没传时
        //    section 是 deriveSection 反查的结果，照抄 reqVO 就等于反查白做
        row.setSectionId(section == null ? null : section.getId());
        row.setFieldKey(reqVO.getFieldKey());
        row.setFieldKind(kind.getKind());
        row.setPlaceholder(resolvePlaceholder(reqVO));
        row.setSort(reqVO.getSort());
        applyValue(row, reqVO);
        row.setSourceType(sourceType.getType());
        row.setSourceRefId(reqVO.getSourceRefId());
        row.setIsMarked(marked);
        // 🔴 新建一律未确认：一个刚写下来的值不可能「已经被确认过」，
        //    而 is_confirmed 若为 null，R16 的 WHERE（is_marked=1 AND is_confirmed=0）
        //    对 NULL 恒为假 —— 那一行标了红却【拦不住出稿】
        row.setIsConfirmed(false);
        reportFieldMapper.insert(row);

        // 🔴 两次写：溯源行的 field_id 要指向刚建出来的字段行，
        //    而字段行的 provenance_id 又要指向刚建出来的溯源行 —— 两个编号谁都不是先有的。
        //    补的是【字段行】这一次，而不是去给 QlzgProvenanceService 开一个 update 口子：
        //    那张表是追加式档案（§11.8.2「写入后不可改」），
        //    而字段行的 provenance_id 本来就是一条【可改的引用】
        //    （值换了、来源换了，引用的那一行就该换）
        Long provenanceId = resolveProvenanceId(report, section, row, reqVO, sourceType, null, true);
        if (provenanceId != null) {
            row.setProvenanceId(provenanceId);
            reportFieldMapper.updateById(row);
        }
        // 🔴 新建一律算「值变了」：一份报告里凭空多出一格，
        //    那份已经渲染好的 Word 上就没有它
        markComposeStale(report);
        return row.getId();
    }

    private Long updateField(PreparedField prepared, QlzgReportFieldSaveReqVO reqVO,
                             boolean marked) {
        QlzgReportDO report = prepared.report();
        QlzgReportSectionDO section = prepared.section();
        QlzgReportFieldKindEnum kind = prepared.kind();
        QlzgReportFieldSourceTypeEnum sourceType = prepared.sourceType();
        // 🔴 读出整行再改，理由见类注释第一段。那一行是 {@link #prepare} 读的，
        //    两道归属校验也在那一半里 —— 它们是<b>判据</b>，不该混在装配里
        QlzgReportFieldDO row = prepared.existingRow();
        boolean wasConfirmed = Boolean.TRUE.equals(row.getIsConfirmed());
        boolean valueChanged = valueChanged(row, reqVO);
        // 🔴 先取出来：下面 setProvenanceId 一盖就读不到了，
        //    而「值没动就沿用原来那一行」这个判据要的正是它
        Long previousProvenanceId = row.getProvenanceId();

        // 🔴 三种情况（显式传了 / 本来就绑着 / 反查补上）的判据在 boundSection 的注释里，
        //    返回 null 的意思是【不动这一列】
        if (prepared.boundSection() != null) {
            row.setSectionId(prepared.boundSection().getId());
        }
        row.setFieldKey(reqVO.getFieldKey());
        row.setFieldKind(kind.getKind());
        row.setPlaceholder(resolvePlaceholder(reqVO));
        if (reqVO.getSort() != null) {
            row.setSort(reqVO.getSort());
        }
        applyValue(row, reqVO);
        row.setSourceType(sourceType.getType());
        row.setSourceRefId(reqVO.getSourceRefId());
        // 🔴 一次写就够：字段行的编号是<b>已知的</b>，
        //    溯源行可以直接带着 field_id 建出来（insertField 那边要两次，差别只在这里）
        row.setProvenanceId(resolveProvenanceId(report, section, row, reqVO, sourceType,
                previousProvenanceId, valueChanged));
        row.setIsMarked(marked);
        if (wasConfirmed && valueChanged) {
            // 🔴 先取出来再清：清完再读恒为 null，日志会说「此前由用户(null) 做过的确认」——
            //    而那一句正是复核时唯一能查到「是谁确认过一个已经不存在的值」的地方
            Long previousConfirmer = row.getConfirmedBy();
            // 🔴 见类注释第二段：确认过的是【旧值】，值换了那个确认就不作数了。
            //    三列一起清，只翻 is_confirmed 会留下一句
            //    「这一格由张三在某时刻确认过」而它此刻是未确认的
            row.setIsConfirmed(false);
            row.setConfirmedBy(null);
            row.setConfirmedAt(null);
            log.info("[updateField][字段({}) {} 的值被改过，此前由用户({}) 做过的确认一并作废]",
                    row.getId(), row.getFieldKey(), previousConfirmer);
        }
        reportFieldMapper.updateById(row);
        if (valueChanged) {
            // 🔴 与上面那三列同一个判据：只调 {@code sort} / {@code placeholder}
            //    不算改值 —— 定稿那道闸会让评估师重新成一次文，
            //    而 {@code FileApi} 没有删除，重渲染就多一份留在对象存储里的孤儿字节
            markComposeStale(report);
        }
        return row.getId();
    }

    /**
     * 把这份报告标记成「成文之后又改过值」
     *
     * <p>🔴 没成过文就直接返回：{@code compose_stale} 的字面语义是
     * 「那份 Word 已经不是库里的值了」，而 {@code word_file_id} 为 {@code null} 时
     * 根本<b>没有</b>那份 Word —— 定稿的闸门顺序里
     * {@code REPORT_WORD_FILE_MISSING} 排在它前面，标了也不会被读到，
     * 却会让填第一版报告的几十次写值每次都多发一条 UPDATE
     */
    private void markComposeStale(QlzgReportDO report) {
        if (report.getWordFileId() == null) {
            return;
        }
        reportMapper.updateComposeStale(report.getId(), true);
    }

    /**
     * 🔴 {@code isMarked} 由服务端落定，<b>不接受前端提交</b>
     *
     * <p>{@code PARAM} 一律标红（比枚举注释里那句「跨辖区回退才标」更粗），
     * 理由与正解都写在接口注释的 ⚠️ 那一段。一句话：
     * 收窄需要的事实（「这次查参请求的是哪个辖区」）库里<b>没有</b>，
     * 而漏标的代价是一个没有本辖区依据的数进了法定报告。
     */
    private boolean resolveMarked(QlzgReportFieldSourceTypeEnum sourceType) {
        return sourceType.isMarked() || sourceType == QlzgReportFieldSourceTypeEnum.PARAM;
    }

    // ==================== 溯源（I6-a） ====================

    /**
     * 落定这一格的 {@code provenance_id}
     *
     * <p>🔴 三种处置，按 {@code sourceType} 分：
     * <table border="1">
     * <tr><th>来源</th><th>处置</th><th>理由</th></tr>
     * <tr><td>{@code MANUAL}</td><td>服务端<b>新写</b>一行 MANUAL</td>
     *     <td>它的证据就是「谁在什么时候填的、填的是什么」，前端无从提供</td></tr>
     * <tr><td>{@code PHRASE}</td><td>服务端<b>新写</b>一行 TEMPLATE</td>
     *     <td>话术是<b>机构预写的固定措辞</b>，§11.8.1 给 TEMPLATE 这一类的理由
     *     逐字适用：「改版式要改模板，改内容要改字段 —— 混淆这两者是实施期最常见的返工原因」</td></tr>
     * <tr><td>其余五档</td><td><b>校验</b>前端回传的编号</td>
     *     <td>那几行是别的阶段（测算、参数冻结）写的，本方法只是引用</td></tr>
     * </table>
     *
     * <p>🔴 {@code EXTRACT} / {@code AI} / {@code DEFAULT} 三档在 MVP <b>没有写入方</b>
     * （分别是 I8 / I9 / §11.3.1「绝不静默用默认值」），
     * 所以它们只会走第三支、且传上来的恒为 {@code null} ——
     * 那一支返回 {@code null}，字段的 {@code provenance_id} 留空，
     * 定稿那道覆盖率闸会如实把它数出来（数值字段）或在弹层里显示「本格没有溯源」（文字字段）。
     * 🔴 这里<b>不</b>为它们编一行：一行没有真实出处的溯源比没有溯源更坏，
     * 因为它让弹层显示得像是有依据的。
     *
     * @param previousProvenanceId 库里原来挂的那一行，新建时为 {@code null}
     * @param valueChanged         值这一态有没有变，判据与「确认作废」那三列<b>同一个</b>
     */
    private Long resolveProvenanceId(QlzgReportDO report, QlzgReportSectionDO section,
                                     QlzgReportFieldDO row, QlzgReportFieldSaveReqVO reqVO,
                                     QlzgReportFieldSourceTypeEnum sourceType,
                                     Long previousProvenanceId, boolean valueChanged) {
        return switch (sourceType) {
            case MANUAL -> manualProvenanceId(report, row, previousProvenanceId, valueChanged);
            case PHRASE -> phraseProvenanceId(report, section, row, reqVO,
                    previousProvenanceId, valueChanged);
            default -> validateCitedProvenance(report, reqVO.getProvenanceId());
        };
    }

    /**
     * {@code MANUAL}：一行「谁在什么时候手打了什么」
     */
    private Long manualProvenanceId(QlzgReportDO report, QlzgReportFieldDO row,
                                    Long previousProvenanceId, boolean valueChanged) {
        String snapshotText = plainValueOf(row);
        if (snapshotText == null) {
            // 🔴 空值不写：snapshot_text 是必填列（§11.8.2「指针会失效，快照不会」），
            //    而「先建一格、回头再填」是作业台最常见的操作顺序
            //    （{@link #validateValueShape} 刻意不拦空值，同一条理由）。
            //    留 null，等真填了值再写；在那之前定稿的覆盖率闸会数到它
            return null;
        }
        if (previousProvenanceId != null && !valueChanged) {
            // 🔴 值没动就沿用：作业台上「调个顺序」也走 saveFieldValue，
            //    十次调整写十行一模一样的 MANUAL 溯源，
            //    弹层会显示「这一格有十个出处」—— 而十个说的是同一件事
            return previousProvenanceId;
        }
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        LocalDateTime now = LocalDateTime.now();
        return provenanceService.create(QlzgProvenanceService.CreateCommand.builder()
                .reportId(report.getId())
                .fieldId(row.getId())
                .sourceType(QlzgProvenanceSourceTypeEnum.MANUAL)
                // 🔴 §11.8.1 的表里 MANUAL 的 source_id 指向 qlzg_report_field，
                //    也就是<b>本格自己</b>。这个自指是照规格写的，不是偷懒：
                //    档案导出（I31 的 file_manifest 要「全部溯源快照」）按报告整表拉，
                //    那时手上没有字段行，source_id 是唯一能答出「这条属于哪一格」的列
                .sourceId(row.getId())
                // 🔴 存 userId 不存昵称：昵称可以改，而档案里的定位符不能跟着改 ——
                //    改了之后「录入人 张三」这句话在三年后指向的是<b>另一个人的账号</b>。
                //    显示成昵称是弹层（I6-b）的活，它去查 system_users
                .locator("录入人 " + userId + " @ " + now.format(MANUAL_LOCATOR_TIME))
                .snapshotText(snapshotText)
                .snapshotAt(now)
                .build());
    }

    /**
     * {@code PHRASE}：一行 TEMPLATE，把话术正文与<b>准则条款号</b>一起钉住
     *
     * <p>🔴 这一支有<b>一条降级路径</b>：条款号与模板版本任缺其一 → 不写、只 WARN。
     * 理由是 §11.8.1 对 TEMPLATE 的要求是「{@code clause_ref} <b>必填</b>，
     * 条款号不许由 AI 生成」，而 {@code QlzgProvenanceServiceImpl} 会为此抛
     * {@code PROVENANCE_CLAUSE_REF_REQUIRED}。此处若不先降级，
     * 后果是<b>插不进话术</b> —— I4 交付的能力被 I6 打断，
     * 而机构自建的话术那一列<b>合法地</b>可以为空
     * （脚本 19 只给 56 条平台话术灌了值，验证 3.3 断言的是 {@code tenant_id = 0} 那一批）。
     *
     * <p>🔴 降级的方向是「留空」而不是「编一个」：
     * 弹层显示「本格没有溯源」是如实的，而写一行没有条款号的 TEMPLATE
     * 会在档案里留下一句<b>看起来完备</b>的假话。
     */
    private Long phraseProvenanceId(QlzgReportDO report, QlzgReportSectionDO section,
                                    QlzgReportFieldDO row, QlzgReportFieldSaveReqVO reqVO,
                                    Long previousProvenanceId, boolean valueChanged) {
        if (previousProvenanceId != null && !valueChanged) {
            return previousProvenanceId;
        }
        String snapshotText = plainValueOf(row);
        if (snapshotText == null) {
            return null;
        }
        // 🔴 只取一次：clause_ref 与署名都要用它，取两次就是两条 SQL 与两处口径
        QlzgPhraseDO phrase = reqVO.getSourceRefId() == null
                ? null : phraseService.getPhrase(reqVO.getSourceRefId());
        String clauseRef = clauseRefOf(phrase, section);
        QlzgTemplateVersionDO version = report.getTemplateVersionId() == null ? null
                : templateVersionMapper.selectByIdAcrossTenants(report.getTemplateVersionId());
        if (clauseRef == null || version == null) {
            log.warn("[phraseProvenanceId][报告({}) 字段({}) 的话术正文写不出 TEMPLATE 类溯源："
                            + "准则条款号={}、模板版本={}。provenance_id 留空，"
                            + "弹层会如实显示「本格没有溯源」——宁可空着，"
                            + "也不要写一行答不出条款号的 TEMPLATE（§11.8.1 要求它必填）]",
                    report.getId(), row.getId(), clauseRef == null ? "（无）" : clauseRef,
                    version == null ? "（无）" : version.getId());
            return null;
        }
        LocalDateTime now = LocalDateTime.now();
        return provenanceService.create(QlzgProvenanceService.CreateCommand.builder()
                .reportId(report.getId())
                .fieldId(row.getId())
                .sourceType(QlzgProvenanceSourceTypeEnum.TEMPLATE)
                .sourceId(version.getId())
                // 🔴 §11.8.1 定的格式：template_id#v{version_no}§{章节码}，
                //    「必须能定位到具体哪一版模板的哪一节」。
                //    章节可空（报告编号、机构名这几格不属于任何一节），
                //    那一支写成「（无章节）」而不是省掉 § 后面那段 ——
                //    省掉之后两种形状混在一列里，按 § 切分定位符的代码要处理两种情况
                .locator(version.getTemplateId() + "#v" + version.getVersionNo() + "§"
                        + (section == null ? "（无章节）" : section.getSectionCode()))
                .snapshotText(snapshotText)
                .snapshotAt(now)
                // 🔴 formula_text 在这一类下装的是【准则条款号】，不是算式 ——
                //    §11.8.1 的表把「clause_ref 必填」写在这一列上，
                //    而 qlzg_provenance 没有 clause_ref 这一列，也<b>不该</b>加：
                //    追加式档案表为八分之一行加一列，另外八分之七的行上它恒空，
                //    而下一个人会以为「没填就是还没定」
                .formulaText(clauseRef)
                // 🔴 话术自己的身份写在署名里：locator 答的是「哪一版模板的哪一节」，
                //    答不了「哪一条话术」，而改一段措辞要去话术库改，不在模板里
                .attribution(phrase == null ? null
                        : "机构话术库：话术 #" + phrase.getId() + "《" + phrase.getPhraseName() + "》")
                .build());
    }

    /**
     * 准则条款号：话术自己的优先，回落到章节的
     *
     * <p>🔴 回落成立的理由：章节的 {@code clause_ref} 是模板 {@code section_schema} 带下来的
     * （{@code QlzgReportServiceImpl} 建章节时落库），而同一节的正文按同一条准则写。
     * 于是「机构自建的话术没填条款号」不会让这段话术变得没有依据 ——
     * 它落在哪一节，就按哪一节的那一条。
     *
     * @return 两处都没有时返回 {@code null}，由调用方降级
     */
    private static String clauseRefOf(QlzgPhraseDO phrase, QlzgReportSectionDO section) {
        if (phrase != null && StringUtils.hasText(phrase.getClauseRef())) {
            return phrase.getClauseRef().trim();
        }
        return section != null && StringUtils.hasText(section.getClauseRef())
                ? section.getClauseRef().trim() : null;
    }

    /**
     * 引用别的阶段写好的那一行：查存在、查归属
     *
     * <p>🔴 {@code report_id} 为 {@code NULL} 也放行：测算与参数冻结写溯源时
     * 手上<b>还没有</b>报告（{@code qlzg_report} 是 I4 建的，那两批行要靠
     * {@code QlzgReportServiceImpl#bindEvidence} 回填）。评估师在作业台上
     * 重跑一次测算、然后立刻把新结果填进一格，那一行此刻就是 {@code NULL}。
     *
     * <p>⚠️ 这条放行留下的残余口子：一行 {@code report_id IS NULL} 的溯源
     * 无法验证它属于哪个报告，所以理论上能被引到别的报告上。
     * 收窄它要给每一类分别查一次归属（CALC 查 {@code qlzg_calculation.project_id}、
     * PARAM 查不到 —— 参数库的行本来就不属于任何项目），
     * 代价与收益不匹配，如实记在这里。
     * 🔴 跨租户<b>已经</b>被挡住：{@code QlzgProvenanceDO extends TenantBaseDO}，
     * {@code selectById} 自带 {@code tenant_id = ?}。
     */
    private Long validateCitedProvenance(QlzgReportDO report, Long provenanceId) {
        if (provenanceId == null) {
            return null;
        }
        QlzgProvenanceDO provenance = provenanceService.validateProvenanceExists(provenanceId);
        if (provenance.getReportId() != null
                && !Objects.equals(provenance.getReportId(), report.getId())) {
            throw exception(PROVENANCE_NOT_IN_REPORT, provenanceId, report.getId());
        }
        return provenanceId;
    }

    /**
     * 四态里<b>有值的那一态</b>的原文写法
     *
     * <p>🔴 全空返回 {@code null}（不是空串）：调用方拿它当「这一格还没填」的判据，
     * 而空串会让 {@code PROVENANCE_SNAPSHOT_TEXT_REQUIRED} 去拦一件本该被跳过的事
     *
     * <p>🔴 数字走 {@code toPlainString}：{@code BigDecimal#toString} 对
     * {@code 1E+7} 这类值会印出科学计数法，而一份法定报告的档案里
     * 出现「1E+7 元」是不可读的
     */
    private static String plainValueOf(QlzgReportFieldDO row) {
        if (row.getValueNum() != null) {
            return row.getValueNum().toPlainString();
        }
        if (row.getValueDate() != null) {
            return row.getValueDate().toString();
        }
        if (StringUtils.hasText(row.getValueStr())) {
            return row.getValueStr();
        }
        // 🔴 表格与区块的那一态：JSON 原样存。它不是给人念的，
        //    而弹层要显示的就是「系统当时拿到了什么」，
        //    自己拼一段自然语言等于在档案里掺进一句<b>没有人写过</b>的话
        return row.getValueJson() == null || row.getValueJson().isEmpty()
                ? null : JsonUtils.toJsonString(row.getValueJson());
    }

    /**
     * 占位符名：给了就用给的，没给就回落到字段键
     *
     * <p>🔴 回落是对的：平台公共模板里占位符名<b>就是</b>字段键
     * （{@code QlzgPlatformTemplateFactory} 直接写 {@code {{field_key}}}），
     * 而 {@code QlzgReportRenderModel} 在映射查不到绑定时也会按名字回落一次。
     * 两处回落是同一件事的两端，都不报错。
     */
    private static String resolvePlaceholder(QlzgReportFieldSaveReqVO reqVO) {
        return reqVO.getPlaceholder() == null || reqVO.getPlaceholder().isBlank()
                ? reqVO.getFieldKey() : reqVO.getPlaceholder().trim();
    }

    /** 四态一起搬。🔴 空的也要搬（置 null）—— ALWAYS 策略靠它把旧那一态清掉 */
    private static void applyValue(QlzgReportFieldDO row, QlzgReportFieldSaveReqVO reqVO) {
        row.setValueStr(reqVO.getValueStr());
        row.setValueNum(reqVO.getValueNum());
        row.setValueDate(reqVO.getValueDate());
        row.setValueJson(reqVO.getValueJson());
    }

    /**
     * 值有没有变。🔴 逐态比，<b>不</b>比整行：
     * 只改了 {@code sort} 或 {@code placeholder} 不该把已确认的红标打回未确认 ——
     * 那两列不动值，而把一次「调个顺序」报成「你之前的确认作废了」，
     * 评估师会开始怀疑这个工具在乱改他的东西
     */
    private static boolean valueChanged(QlzgReportFieldDO row, QlzgReportFieldSaveReqVO reqVO) {
        return !Objects.equals(row.getValueStr(), reqVO.getValueStr())
                || !Objects.equals(row.getValueNum(), reqVO.getValueNum())
                || !Objects.equals(row.getValueDate(), reqVO.getValueDate())
                || !Objects.equals(row.getValueJson(), reqVO.getValueJson());
    }

    /**
     * 把这一节的内容来源<b>往前</b>推
     *
     * <p>🔴 只往前：{@code STATIC → PHRASE}（这一节全是话术）或
     * {@code STATIC/PHRASE → MIXED}（已经有别的东西了）。
     * 退回 {@code STATIC} 等于宣称「这一节一个字都不是话术或人写的」，
     * 而 I26 要靠 {@code MIXED} 的数量决定往话术库补什么
     * （{@code QlzgReportSectionMapper#updateContentMode} 的注释）。
     */
    private void advanceContentMode(QlzgReportSectionDO section) {
        QlzgSectionContentModeEnum current = QlzgSectionContentModeEnum.of(section.getContentMode());
        QlzgSectionContentModeEnum target = current == QlzgSectionContentModeEnum.STATIC
                || current == null
                ? QlzgSectionContentModeEnum.PHRASE : QlzgSectionContentModeEnum.MIXED;
        if (target == current) {
            return;
        }
        reportSectionMapper.updateContentMode(section.getId(), target.getMode());
    }

    private QlzgReportDO requireEditableReport(Long reportId) {
        QlzgReportDO report = reportService.validateReportExists(reportId);
        QlzgReportStatusEnum status = QlzgReportStatusEnum.of(report.getStatus());
        if (status != null && status.editable()) {
            return report;
        }
        if (status == QlzgReportStatusEnum.FINALIZED) {
            throw exception(REPORT_IMMUTABLE_AFTER_FINALIZED);
        }
        // 🔴 VOIDED，或库里躺着一个不认得的状态串。两种都报同一个码：
        //    「这一份不能再改」是它们共同的事实，而分开报会让前端多写一个分支
        //    去处理一件它处置不了的事
        throw exception(REPORT_FIELD_NOT_EDITABLE, report.getReportNo());
    }

    private QlzgReportSectionDO requireSectionInReport(Long reportId, Long sectionId) {
        if (sectionId == null) {
            // 🔴 可空是对的，但「可空」不等于「本方法说了算」：返回 null 之后
            //    saveFieldValue 还要按冻结快照反查一次（见 deriveSection），
            //    真正确定不属于任何一节的（报告编号、评估基准日、机构名这几格在 Word 的
            //    页眉或首页表格里，加上 S99 兜底那几格）才留成孤儿。
            //    而它们仍要进本表 ——「报告编号」写错是一份要作废的报告，它必须有溯源
            return null;
        }
        QlzgReportSectionDO section = reportSectionMapper.selectById(sectionId);
        if (section == null || !Objects.equals(section.getReportId(), reportId)) {
            throw exception(REPORT_SECTION_NOT_IN_REPORT, sectionId, reportId);
        }
        return section;
    }

    /**
     * 🔴 {@code fieldKey} 的合法集合 = 品类 {@code param_schema} 的键
     * ∪ 本报告所用模板版本<b>冻结</b>的 {@code section_schema} 声明的 {@code field_keys}
     *
     * <p>🔴 章节那一半读<b>快照</b>，参数那一半读<b>当前</b> —— 这个不对称是库的形状决定的，
     * 不是这里偷懒：{@code section_schema} 有随模板版本冻结的一份
     * （{@code qlzg_template_version.section_schema_snapshot}），
     * 而 {@code param_schema} <b>没有</b>任何按报告冻结的拷贝。
     * 后果是「品类删掉一个 {@code param_schema} 键」会让已有报告里那一格<b>改不动</b>
     * （新建不受影响，因为已经建出来的行不再走这道校验）——
     * 那至少是一条能看懂的报错，不是静默丢值。
     * 🔴 正解是给 {@code qlzg_report} 补一列 {@code param_schema_snapshot}，
     * 那是增量脚本的活；在那之前不要为了「对称」而把章节那一半也改成读当前品类 ——
     * 品类改了章节树，已建报告的章节树<b>不该</b>跟着动（见
     * {@code QlzgReportSectionDO} 类注释第一段），读当前品类恰好会造成那件事。
     */
    private void requireFieldKeyKnown(QlzgReportDO report, String fieldKey,
                                      QlzgSectionSchema frozenSchema) {
        Set<String> allowed = allowedFieldKeys(report, frozenSchema);
        if (allowed.contains(fieldKey)) {
            return;
        }
        QlzgProjectDO project = projectService.validateProjectExists(report.getProjectId());
        throw exception(REPORT_FIELD_KEY_UNKNOWN, fieldKey, report.getReportNo(),
                project.getCategoryCode());
    }

    private Set<String> allowedFieldKeys(QlzgReportDO report, QlzgSectionSchema frozenSchema) {
        Set<String> allowed = new LinkedHashSet<>();
        QlzgProjectDO project = projectService.validateProjectExists(report.getProjectId());
        // 🔴 scope 传 null = 不过滤，三类（标的属性 / 报告字段 / 测算参数）全要：
        //    报告正文里三种都会出现，按 scope 过滤会漏掉一类，
        //    而漏掉的表现是「一个明明在品类里定义过的键被判成不合法」
        for (QlzgParamSchemaItem item
                : categoryService.getParamSchemaItems(project.getCategoryCode(), null)) {
            if (item.getKey() != null && !item.getKey().isBlank()) {
                allowed.add(item.getKey());
            }
        }
        if (frozenSchema != null) {
            allowed.addAll(frozenSchema.declaredFieldKeys());
        }
        return allowed;
    }

    /**
     * 本报告所用模板版本<b>冻结</b>的那棵章节树
     *
     * <p>🔴 装一次、两个消费者共用：{@link #requireFieldKeyKnown}（键合不合法）与
     * {@link #deriveSection}（这一格属于哪一节）问的是同一份快照的两个问题，
     * 各装一次就是两条 SQL 加两次 JSON 解析，而两处口径还可能不一致 ——
     * 那比慢更坏：一个键被「合法」放行了、却反查不到任何一节，
     * 于是它静静地存成一行孤儿。
     *
     * @return {@code templateVersionId} 为空时返回 {@code null}（这份报告还没绑模板版本，
     *         合法集合就只有品类的 {@code param_schema}，反查也无从谈起）
     */
    private QlzgSectionSchema frozenSectionSchema(Long templateVersionId) {
        if (templateVersionId == null) {
            return null;
        }
        QlzgTemplateVersionDO version =
                templateVersionMapper.selectByIdAcrossTenants(templateVersionId);
        if (version == null) {
            throw exception(TEMPLATE_VERSION_NOT_EXISTS);
        }
        try {
            return QlzgSectionSchema.parse(version.getSectionSchemaSnapshot());
        } catch (IllegalArgumentException e) {
            // 🔴 快照坏了不让写字段：一份连章节树都解析不出来的模板版本，
            //    渲出来的东西不会是报告。而「解析不出来就当成空集」的后果更隐蔽 ——
            //    空集 ∪ param_schema 仍然放行了几十个键，
            //    于是坏快照表现为「有些键合法有些不合法」，排查方向会跑到品类配置上去
            throw exception(REPORT_FIELD_KEY_UNKNOWN, "（章节快照不可用：" + e.getMessage() + "）",
                    String.valueOf(templateVersionId), "（未知）");
        }
    }

    /**
     * {@code sectionId} 留空时，按<b>冻结</b>的 {@code section_schema} 反查这一格属于哪一节
     *
     * <p>🔴🔴 这一步不是「顺手补一列」。<b>值渲进 Word</b> 与 <b>复核看见这一格</b>
     * 走的是两份索引，而它们对孤儿行的处置<b>相反</b>：
     * 渲染用的 {@code QlzgReportRenderModel#indexByFieldKey} 是「一个键一行」的扁平表，
     * <b>不过滤</b> {@code section_id} 为空的行；复核用的
     * {@code QlzgRuleFactLoader#renderedByEnvCode} 按 {@code section_id} 分组，
     * 查不到节就 {@code continue}（理由写在它自己那一段注释里：纸上没有的东西不该进事实）。
     * 于是一格没绑章节的值会得到这么一份报告：<b>Word 上印着它，复核清单上那一节恒为 0 字</b>，
     * R20 / R21 / R25 / R27 / R28 / R29 一起判红，而<b>存值那一次是 200、没有异常、没有日志</b>。
     * 实测（报告 13，估价结果报告）：23 节全在、28 行字段<b>全部</b>是孤儿，
     * {@code block_count = 10}、闸 C 是 {@code ENFORCE}，那一份永远定不了稿。
     *
     * <p>🔴 反查<b>不</b>回落到「排在前面的那一节」，见
     * {@link QlzgSectionSchema#sectionCodesDeclaring} 的返回值为什么是清单。
     *
     * @return {@code null} = 这一格<b>合法地</b>不属于任何一节，保持孤儿：
     *         报告编号、评估基准日、机构名那几格在 Word 的页眉或首页表格里，
     *         {@code QlzgPlatformTemplateFactory} 的 {@code S99} 兜底节
     *         （{@code built_year} / {@code city_code} / {@code district_code} / {@code usage}）
     *         又刻意<b>不在</b> {@code section_schema} 里 —— 它们照样要进本表，
     *         因为「报告编号写错」是一份要作废的报告，它必须有溯源
     */
    private QlzgReportSectionDO deriveSection(QlzgReportDO report, String fieldKey,
                                              QlzgSectionSchema frozenSchema) {
        if (frozenSchema == null) {
            return null;
        }
        List<String> codes = frozenSchema.sectionCodesDeclaring(fieldKey);
        if (codes.isEmpty()) {
            return null;
        }
        if (codes.size() > 1) {
            throw exception(REPORT_FIELD_SECTION_AMBIGUOUS, fieldKey, String.join("、", codes));
        }
        QlzgReportSectionDO section =
                reportSectionMapper.selectByReportIdAndSectionCode(report.getId(), codes.get(0));
        if (section == null) {
            // 🔴 冻结的树里有这一节、而报告的章节实例里没有 —— 这两棵树同源
            //    （{@code QlzgReportServiceImpl} 就是按同一份快照实例化的），
            //    所以走到这里说明章节树本身缺了一行，那是与「存一格值」无关的既有损坏。
            //    这里<b>刻意不拦</b>：拦下来的后果是评估师填的值整格丢掉，
            //    而他在这个弹层里修不了章节树。如实存成孤儿 + 一条 WARN，
            //    比一次「填不进去」更容易查到根因
            log.warn("[deriveSection][报告({}) 的字段({}) 反查到章节码 {}，"
                            + "而这一份报告没有该节的实例行：值将存成不绑章节的孤儿，"
                            + "复核看不见它（渲染照出）。请核对这份报告的章节树是否完整]",
                    report.getId(), fieldKey, codes.get(0));
            return null;
        }
        return section;
    }

}
