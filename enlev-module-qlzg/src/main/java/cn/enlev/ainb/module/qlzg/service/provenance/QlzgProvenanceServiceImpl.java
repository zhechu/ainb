package cn.enlev.ainb.module.qlzg.service.provenance;

import cn.enlev.ainb.module.qlzg.dal.dataobject.provenance.QlzgProvenanceDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.provenance.QlzgProvenanceMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PROVENANCE_CLAUSE_REF_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PROVENANCE_CONFIDENCE_NOT_APPLICABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PROVENANCE_CONFIDENCE_OUT_OF_RANGE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PROVENANCE_CONFIDENCE_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PROVENANCE_FORMULA_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PROVENANCE_LOCATOR_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PROVENANCE_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PROVENANCE_SNAPSHOT_TEXT_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PROVENANCE_SOURCE_TYPE_RESERVED;

/**
 * 溯源 Service 实现
 *
 * <h3>🔴 本类<b>没有</b>任何一个方法会 UPDATE 或 DELETE 一行溯源的证据内容</h3>
 * 唯一的 UPDATE 是 {@link #bindReport}，而它委托给
 * {@code QlzgProvenanceMapper#bindReport}，那个方法只 {@code set} {@code report_id} 一列
 * 且只碰 {@code report_id IS NULL} 的行。
 * 🔴 所以本类里出现第二个 {@code update} / 任何一个 {@code delete}，
 * 都应当被当成缺陷退回（{@code QlzgProvenanceMapper} 的类注释同一条话）。
 *
 * <h3>🔴 校验一律<b>当场拒绝</b>，不降级、不补默认值</h3>
 * 八条校验拦的失败模式全是<b>静默</b>的：一行缺了 {@code snapshot_text} 的溯源
 * 在面板上照样弹得出来，只是原文那一格是空的，
 * 而评估师读到的是「这个数没有依据」——他会去改结论，不会去补依据。
 * 三年后翻档案，那一行还在、{@code source_id} 还指着东西，
 * 就是答不出「当时的原文是什么」。
 * 🔴 与本仓其余写路径同一条纪律（{@code QlzgParamSnapshotServiceImpl} 的类注释）：
 * 宁可当场拒绝，也不留一行静默失效的证据。
 *
 * <h3>🔴 截断只发生在<b>宽度</b>上，且一律 WARN</h3>
 * {@code locator} 255 / {@code origin_url} 500 / {@code attribution} 500
 * / {@code formula_text} 500。静默截断会让「档案里的依据被砍掉了后半句」
 * 这件事没有任何痕迹，而它是<b>不可恢复</b>的（原文只存在于那一次请求里）。
 * ⚠️ {@code snapshot_text} 是 {@code mediumtext}（16 MB），<b>不截断</b>：
 * 存一整页 PDF 的文字层是它的用途，截断等于把证据裁掉。
 *
 * <h3>🔴 {@code formula_text} 超宽<b>拒绝</b>而不是截断</h3>
 * 与上面那三个不同。DO 的注释写了处置：「超了就拆成多行（每步一行，
 * {@code locator} 写「第 3 步」），<b>不要</b>把这一列改成 {@code text}」。
 * 截断一条算式的后果是「{@code 1,200,000 × 1.08 × 0.95 = }」——
 * 一个没有结果的算式比没有算式更坏，它会让人以为平台算到一半停了。
 * 而拆行是写入方的活，本方法拆不了（它不知道该怎么拆），所以只能拒绝。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgProvenanceServiceImpl implements QlzgProvenanceService {

    /** {@code qlzg_provenance.locator} 的列宽（脚本 04:485） */
    private static final int LOCATOR_MAX = 255;
    /** {@code qlzg_provenance.origin_url} 的列宽（脚本 04:489） */
    private static final int ORIGIN_URL_MAX = 500;
    /** {@code qlzg_provenance.attribution} 的列宽（脚本 04:490） */
    private static final int ATTRIBUTION_MAX = 500;
    /** {@code qlzg_provenance.formula_text} 的列宽（脚本 04:491） */
    private static final int FORMULA_MAX = 500;

    @Resource
    private QlzgProvenanceMapper provenanceMapper;

    /**
     * 🔴 只为了读<b>一列</b>（{@code qlzg_report_field.provenance_id}），
     * 理由逐条写在 {@link #getProvenanceListByField} 里
     *
     * <p>⚠️ 注入的是 <b>Mapper</b> 不是 {@code QlzgReportFieldService}：
     * 后者注入了本 Service，走 Service 就是一条 Bean 环。
     * 同一个形状在 {@code QlzgPhraseServiceImpl} 上已经有了
     */
    @Resource
    private QlzgReportFieldMapper reportFieldMapper;

    @Override
    public Long create(CreateCommand command) {
        if (command == null) {
            throw invalidParamException("写一条溯源需要一份写入指令");
        }
        QlzgProvenanceSourceTypeEnum sourceType = command.getSourceType();
        if (sourceType == null) {
            throw invalidParamException("溯源的来源类型不能为空");
        }
        validate(sourceType, command);

        QlzgProvenanceDO row = new QlzgProvenanceDO();
        row.setReportId(command.getReportId());
        row.setFieldId(command.getFieldId());
        row.setSourceType(sourceType.getType());
        row.setSourceId(command.getSourceId());
        row.setLocator(truncate(command.getLocator(), LOCATOR_MAX, "locator"));
        row.setSnapshotText(command.getSnapshotText());
        row.setSnapshotFileId(command.getSnapshotFileId());
        // 🔴 空则取 now()：DDL 上这一列可空，而「这份证据是什么时候固定的」
        //    在质询时是要答的 —— 留一个 NULL 会让那一句答不出来，
        //    而 create_time 答的是另一件事（这行什么时候入库）
        row.setSnapshotAt(command.getSnapshotAt() == null
                ? LocalDateTime.now() : command.getSnapshotAt());
        row.setOriginUrl(truncate(command.getOriginUrl(), ORIGIN_URL_MAX, "origin_url"));
        row.setAttribution(truncate(command.getAttribution(), ATTRIBUTION_MAX, "attribution"));
        row.setFormulaText(requireFormulaFitsColumn(command.getFormulaText()));
        row.setConfidence(command.getConfidence());
        provenanceMapper.insert(row);
        return row.getId();
    }

    @Override
    public int bindReport(Long reportId, Collection<Long> ids) {
        return provenanceMapper.bindReport(reportId, ids);
    }

    // ==================== 读 ====================

    @Override
    public List<QlzgProvenanceDO> getProvenanceListByReport(Long reportId) {
        return provenanceMapper.selectListByReportId(reportId);
    }

    @Override
    public List<QlzgProvenanceDO> getProvenanceListByField(Long fieldId) {
        if (fieldId == null) {
            return List.of();
        }
        List<QlzgProvenanceDO> rows = new ArrayList<>(provenanceMapper.selectListByFieldId(fieldId));
        // 🔴 再并上【本格引用的那一行】：字段与溯源之间是<b>单向</b>指针 ——
        //    qlzg_report_field.provenance_id 指着 qlzg_provenance，
        //    而 CALC / PARAM 那几行的 field_id 恒为 NULL（它们是测算与参数冻结阶段写的，
        //    那时报告字段还不存在；report_id 后来由 bindEvidence 回填，field_id 没有）。
        //    只按 field_id 查的后果是【每一个由测算得来的数字，弹层都是空的】，
        //    界面显示「本格没有溯源」，而同一件事定稿那道覆盖率闸
        //    （QlzgReportFieldMapper#countUntracedNumeric）按 provenance_id IS NULL 判，
        //    判定为【已溯源】—— 同一件事两个口径互相矛盾，而弹层是错的那一个。
        // 🔴 不反过来把 field_id 回填到被引用的行上：一行可以被<b>多格</b>引用
        //    （「结果确定：加权平均」那一行同时是评估总值与定稿理由的出处），
        //    回填就是后写的覆盖先写的，而这张表没有版本列、覆盖<b>不可发现</b>
        Long citedId = citedProvenanceId(fieldId);
        if (citedId != null && rows.stream().noneMatch(row -> citedId.equals(row.getId()))) {
            QlzgProvenanceDO cited = provenanceMapper.selectById(citedId);
            // 🔴 空则不并：那一列可空且是【弱引用】，指向一行已被逻辑删的溯源时，
            //    弹层如实少一行比抛 PROVENANCE_NOT_EXISTS 好 —— 本方法是读路径，
            //    而 validateProvenanceExists 那个抛异常的口子是给写路径用的
            if (cited != null) {
                rows.add(cited);
            }
        }
        rows.sort(Comparator.comparing(QlzgProvenanceDO::getId));
        return rows;
    }

    /** 本格引用的那一行的编号，没有则 {@code null} */
    private Long citedProvenanceId(Long fieldId) {
        QlzgReportFieldDO field = reportFieldMapper.selectById(fieldId);
        return field == null ? null : field.getProvenanceId();
    }

    @Override
    public Set<Long> getTraceableCaseIds(Collection<Long> caseIds, Long reportId) {
        return provenanceMapper.selectTraceableCaseIds(caseIds, reportId);
    }

    @Override
    public QlzgProvenanceDO validateProvenanceExists(Long id) {
        QlzgProvenanceDO row = id == null ? null : provenanceMapper.selectById(id);
        if (row == null) {
            throw exception(PROVENANCE_NOT_EXISTS);
        }
        return row;
    }

    // ==================== 🔴 逐类校验 ====================

    /**
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException 这一行会成为一份
     *         答不出问题的证据时
     */
    private void validate(QlzgProvenanceSourceTypeEnum sourceType, CreateCommand command) {
        if (sourceType.isReserved()) {
            // 🔴 报「预留」而不是「未知」：预留的四类在枚举里【存在】，
            //    of() 也解得回来。说「未知的来源类型」会让人去查自己是不是拼错了，
            //    而事实是拼对了、只是还没到那个迭代（枚举类注释里那一段）
            throw exception(PROVENANCE_SOURCE_TYPE_RESERVED, sourceType.getDescription(),
                    sourceType.reservedDeliverIn());
        }
        if (!StringUtils.hasText(command.getSnapshotText())) {
            throw exception(PROVENANCE_SNAPSHOT_TEXT_REQUIRED, sourceType.getDescription());
        }
        if (!StringUtils.hasText(command.getLocator())) {
            throw exception(PROVENANCE_LOCATOR_REQUIRED, sourceType.getDescription(),
                    locatorShapeOf(sourceType));
        }
        switch (sourceType) {
            case CALC -> {
                if (!StringUtils.hasText(command.getFormulaText())) {
                    throw exception(PROVENANCE_FORMULA_REQUIRED, command.getSourceId());
                }
            }
            case TEMPLATE -> {
                // 🔴 只判「有没有」，不判「长得像不像条款号」：
                //    条款号的写法在 56 条平台话术种子里就有三种
                //    （「第 X 条」「X.Y 节」「（文号）第 X 条」），
                //    而准则库（qlzg_standard_clause）的编号制度又是另一套。
                //    写一个正则去认它，第一次遇到境外准则就会误拦一次合法录入 ——
                //    与本仓「validateSecretsNotMasked 刻意不做完整格式校验」同一条理由
                if (!StringUtils.hasText(command.getFormulaText())) {
                    throw exception(PROVENANCE_CLAUSE_REF_REQUIRED);
                }
            }
            case AI -> {
                BigDecimal confidence = command.getConfidence();
                if (confidence == null) {
                    throw exception(PROVENANCE_CONFIDENCE_REQUIRED);
                }
                if (confidence.signum() < 0 || confidence.compareTo(BigDecimal.ONE) > 0) {
                    throw exception(PROVENANCE_CONFIDENCE_OUT_OF_RANGE, confidence.toPlainString());
                }
            }
            default -> {
                if (command.getConfidence() != null) {
                    throw exception(PROVENANCE_CONFIDENCE_NOT_APPLICABLE,
                            sourceType.getDescription());
                }
            }
        }
    }

    /**
     * 这一类的 {@code locator} 该写成什么形状 —— {@code PROVENANCE_LOCATOR_REQUIRED} 的第二个参数
     *
     * <p>🔴 与 {@code QlzgProvenanceService.CreateCommand} 类注释里那张表<b>同源</b>，
     * 两处必须一致：那张表是给人读的，这一句是拦下来时给评估师读的，
     * 而「文档说 A、报错说 B」会让人先怀疑报错。
     */
    private static String locatorShapeOf(QlzgProvenanceSourceTypeEnum sourceType) {
        return switch (sourceType) {
            case MATERIAL -> "文件名 + 正文切段的段落序号，形如「不动产权证.pdf s3」"
                    + "（序号取自 QlzgTextParagraphs，第 1 段是 s1；"
                    + "带上文件名是因为溯源清单刻意不 join 资料表，光一个 s3 说不出是哪份文件）";
            case CASE -> "终选记录，形如「终选记录 qlzg_case_match #4096」";
            case PARAM -> "四维回退的真实路径，形如「按辖区回退：330106 → 330100 命中」，"
                    + "由查参服务生成后原样带过来，不要重新拼";
            case CALC -> "方法码与步序，形如「market_comparison 第 3 步（adj_location）」；"
                    + "综合那一层写「结果确定：{combine_type}」";
            case AI -> "章节码与模型请求，形如「S05」＋「模型ID@请求ID」";
            case DEFAULT -> "默认值的出处，形如「默认值来源：品类 Schema」";
            case MANUAL -> "录入人与时间，形如「录入人 1024 @ 2026-11-04 10:20:30」";
            case TEMPLATE -> "模板版本与章节码，形如「1024#v3§S05」";
            default -> "见 QlzgProvenanceService.CreateCommand 的类注释";
        };
    }

    // ==================== 宽度 ====================

    /**
     * 截到列宽，并 WARN 一句
     *
     * <p>🔴 WARN 里带<b>列名</b>与<b>原长度</b>：三个可截断列的宽度不同，
     * 而「文本 612 字，超出列宽 500」不告诉你是哪一列超了 ——
     * 排查的人得去数三个列宽。
     */
    private static String truncate(String text, int max, String column) {
        if (text == null || text.length() <= max) {
            return text;
        }
        log.warn("[truncate][溯源 {} 列 {} 字，超出列宽 {}，已截断：{}]",
                column, text.length(), max, text.substring(0, Math.min(32, max)));
        return text.substring(0, max);
    }

    /**
     * 🔴 {@code formula_text} 超宽<b>拒绝</b>而不是截断，理由见类注释最后一段
     *
     * <p>🔴 方法名不叫 {@code truncateFormula}：它不截断。
     * 名字说「截断」而行为是「抛」的话，下一个人会照着名字以为超宽的算式被砍掉了后半句
     * 而<b>仍然写下去了</b> —— 那正是本方法要防的事。
     */
    private static String requireFormulaFitsColumn(String formulaText) {
        if (formulaText == null || formulaText.length() <= FORMULA_MAX) {
            return formulaText;
        }
        // 🔴 复用 PROVENANCE_IMMUTABLE 是错的：那条说的是「不能改一行已经写下的证据」，
        //    而这里是「这一条压根没写下去」。两句处置方式完全不同 ——
        //    前者的出路是「再加一行」，后者的出路是「拆成多行再写」。
        //    所以走 invalidParamException，把出路写在文本里
        throw invalidParamException("算式文本 " + formulaText.length() + " 字，超出列宽 "
                + FORMULA_MAX + "。请拆成多行（每步一行，定位符写「第 N 步」）——"
                + "截断会得到一个没有结果的算式，那比没有算式更坏");
    }

}
