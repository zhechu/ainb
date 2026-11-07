package cn.enlev.ainb.module.qlzg.service.phrase;

import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.controller.admin.phrase.vo.QlzgPhraseSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.phrase.QlzgPhraseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectIndexDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.phrase.QlzgPhraseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.project.QlzgProjectMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.subject.QlzgSubjectIndexMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgPhraseReviewStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgPhraseSourceEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_CONTENT_TEMPLATE_SYNTAX;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_DELETE_USED_FORBIDDEN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_NOT_APPROVED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_PLACEHOLDER_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_PLACEHOLDER_UNRESOLVED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_PLATFORM_REVIEW_FORBIDDEN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_PLATFORM_ROW_IMMUTABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_REQUEST_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_SECTION_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_TRIGGER_EXPR_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_TRIGGER_KEY_NOT_INDEXED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PROJECT_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_NOT_EXISTS;

/**
 * 话术库 Service 实现
 *
 * <h3>🔴 <b>不</b>建启动期的 {@code trigger_expr} 缓存，尽管 {@code QlzgPhraseDO} 的注释这么要求</h3>
 * 那段注释的动机是「{@code JSON_CONTAINS} 用不上索引，所以要先把候选集捞回内存再逐条比对」——
 * 这个动机<b>已经被满足了</b>：{@code QlzgPhraseMapper#selectCandidateList} 按
 * 品类 + 章节 + 审核状态走 {@code idx_candidate} 把候选集缩到一节，
 * {@code trigger_expr} 由 {@code JacksonTypeHandler} 在<b>读出来那一刻</b>就反序列化成 {@code Map}，
 * 比对在 {@link QlzgPhraseScoring} 里做，一次 SQL 都没多。
 *
 * <p>🔴 再加一层进程内缓存只会引入一个<b>新的</b>失败模式：
 * 本模块<b>没有</b>话术变更的 Redis 广播（{@code sys_resource} 那条链有
 * {@code ResourceChainEvictMessage}，话术这边一个都没有），
 * 所以多实例部署下「A 实例改了触发条件、B 实例还在用旧缓存」是必然的，
 * 而它的表现是<b>排序悄悄变了</b> —— 同一条话术在两个实例上排到不同位置，
 * 不报错、也没有测试会红。为了省一次已经走索引的查询去换这个，不值。
 *
 * <h3>🔴 事实从哪来：报告字段优先，标的属性索引兜底</h3>
 * {@link #buildContext} 按这个顺序填，而 {@link QlzgPhraseContext#put} 是 {@code putIfAbsent}，
 * 所以<b>先写的赢</b>。报告字段排在前面是因为它是「这份报告<b>说</b>了什么」——
 * 评估师可能已经把某个值改过，而话术要匹配的是报告即将印出去的那个事实，
 * 不是标的档案里那个旧事实。
 *
 * <p>🔴 标的属性读的是 {@code qlzg_subject_index}（{@code indexed=true} 那 16 个键的投影），
 * <b>不是</b> {@code qlzg_subject.attrs} 原文。两个理由：
 * ① 投影已经归一化过（{@code QlzgSubjectAttrsProcessor#project}），
 * 而 {@code attrs} 里可能还是前端传上来的原始类型；
 * ② 案例召回（{@code QlzgCaseRecallService}）读的也是这张表 ——
 * <b>同一份事实喂两个引擎</b>，才不会出现「召回按建筑面积 1200 找到了案例，
 * 而话术按 1,200 没触发」这种两处都不报错的分歧。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgPhraseServiceImpl implements QlzgPhraseService {

    @Resource
    private QlzgPhraseMapper phraseMapper;

    @Resource
    private QlzgCategoryService categoryService;

    @Resource
    private QlzgReportMapper reportMapper;

    @Resource
    private QlzgProjectMapper projectMapper;

    @Resource
    private QlzgSubjectIndexMapper subjectIndexMapper;

    @Resource
    private QlzgReportFieldMapper reportFieldMapper;

    // ==================== 读 ====================

    @Override
    public List<Candidate> getCandidateList(Long reportId, String sectionCode) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        QlzgReportDO report = requireReport(reportId);
        String categoryCode = requireCategoryCode(report);
        List<QlzgPhraseDO> phrases =
                phraseMapper.selectCandidateList(tenantId, categoryCode, StrUtil.trimToNull(sectionCode));
        if (phrases.isEmpty()) {
            return List.of();
        }
        Map<Long, QlzgPhraseDO> byId = new LinkedHashMap<>(phrases.size());
        for (QlzgPhraseDO phrase : phrases) {
            byId.put(phrase.getId(), phrase);
        }
        List<QlzgPhraseScoring.Scored> ranked = QlzgPhraseScoring.rank(phrases,
                buildContext(tenantId, report), buildVocabulary(categoryCode));
        List<Candidate> result = new ArrayList<>(ranked.size());
        for (QlzgPhraseScoring.Scored scored : ranked) {
            QlzgPhraseDO phrase = byId.get(scored.phraseId());
            if (phrase != null) {
                result.add(new Candidate(phrase, scored));
            }
        }
        return result;
    }

    @Override
    public Rendered renderForReport(Long phraseId, Long reportId) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        QlzgPhraseDO phrase = phraseMapper.selectVisibleById(tenantId, phraseId);
        if (phrase == null) {
            throw exception(PHRASE_NOT_EXISTS);
        }
        // 🔴 候选列表那道 SQL 闸在这里再复核一次：候选是【几秒前】拉的，
        //    技术负责人可能在这几秒里把它驳回了。少这一步的表现是
        //    「一段被驳回的话术进了报告」，而报告上印着的 reviewed_at
        //    是它被批准那一刻的时间 —— 看起来完全自洽
        if (!QlzgPhraseReviewStatusEnum.APPROVED.getStatus().equals(phrase.getReviewStatus())) {
            throw exception(PHRASE_NOT_APPROVED, phrase.getPhraseName());
        }
        QlzgPhraseContext context = buildContext(tenantId, requireReport(reportId));
        QlzgPhrasePlaceholders.Substitution substitution =
                QlzgPhrasePlaceholders.substitute(phrase.getContent(), context.facts());
        if (!substitution.unresolvedKeys().isEmpty()) {
            throw exception(PHRASE_PLACEHOLDER_UNRESOLVED, phrase.getPhraseName(),
                    substitution.unresolvedKeys().get(0), substitution.describe());
        }
        List<String> warnings = new ArrayList<>();
        if (!substitution.templateSyntax().isEmpty()) {
            // 🔴 只截 200 字符进日志：正文是机构自己写的配置数据，不含个人信息，
            //    但 prod 的日志不该被一段无上限的 text 撑开
            log.warn("[renderForReport][话术({}) 的正文里有模板双花括号语法，已原样保留。片段({})]",
                    phraseId, StrUtil.maxLength(String.join("、", substitution.templateSyntax()), 200));
            warnings.addAll(substitution.templateSyntax());
        }
        if (!substitution.malformed().isEmpty()) {
            log.warn("[renderForReport][话术({}) 的正文里有花括号结构不对的片段，已原样保留。片段({})]",
                    phraseId, StrUtil.maxLength(String.join("、", substitution.malformed()), 200));
            warnings.addAll(substitution.malformed());
        }
        return new Rendered(substitution.content(), warnings);
    }

    @Override
    public List<QlzgPhraseDO> getLibraryList(String categoryCode, String sectionCode) {
        return phraseMapper.selectLibraryList(TenantContextHolder.getRequiredTenantId(),
                StrUtil.trimToNull(categoryCode), StrUtil.trimToNull(sectionCode));
    }

    @Override
    public QlzgPhraseDO getPhrase(Long id) {
        QlzgPhraseDO phrase =
                phraseMapper.selectVisibleById(TenantContextHolder.getRequiredTenantId(), id);
        if (phrase == null) {
            throw exception(PHRASE_NOT_EXISTS);
        }
        return phrase;
    }

    // ==================== 写 ====================

    @Override
    public Long createPhrase(QlzgPhraseSaveReqVO reqVO) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        String categoryCode = StrUtil.trimToNull(reqVO.getCategoryCode());
        String sectionCode = StrUtil.trimToNull(reqVO.getSectionCode());
        String schemaCategoryCode = validateCodes(reqVO.getPhraseName(), categoryCode, sectionCode);
        List<String> placeholders =
                validateContent(reqVO.getPhraseName(), reqVO.getContent(), schemaCategoryCode);
        validateTriggerExpr(reqVO.getPhraseName(), reqVO.getTriggerExpr(), schemaCategoryCode);

        QlzgPhraseDO entity = new QlzgPhraseDO();
        entity.setPhraseName(reqVO.getPhraseName());
        entity.setCategoryCode(categoryCode);
        entity.setSectionCode(sectionCode);
        entity.setContent(reqVO.getContent());
        entity.setClauseRef(StrUtil.trimToNull(reqVO.getClauseRef()));
        entity.setPlaceholders(placeholders);
        entity.setTriggerExpr(normalizeTriggerExpr(reqVO.getTriggerExpr()));
        entity.setScoreBase(reqVO.getScoreBase() == null ? 0 : reqVO.getScoreBase());
        entity.setReviewStatus(QlzgPhraseReviewStatusEnum.DRAFT.getStatus());
        entity.setSource(QlzgPhraseSourceEnum.MANUAL.getSource());
        entity.setUsageCount(0);
        // 🔴 org_id 与 tenant_id 一起派生：机构行 org_id = 当前机构，
        //    tenant_id 由租户插件在 INSERT 时自动填。理由见 QlzgPhraseDO#orgId
        entity.setOrgId(tenantId);
        phraseMapper.insert(entity);
        return entity.getId();
    }

    /**
     * 🔴 复制出来的名字加「（副本）」，并把原名字截到 251 字以内
     *
     * <p>截断不是洁癖：{@code phrase_name} 是 {@code varchar(255)}，
     * 而 MySQL 在非严格模式下<b>静默截断</b>、严格模式下报 {@code Data too long} ——
     * 两种结果都不是「复制失败，名字太长」这句人话。
     * 一条平台种子的名字本来就不会到 251，所以这个分支实际上只为「有人手工灌了个长名字」兜底。
     */
    @Override
    public Long copyToOrg(Long phraseId) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        QlzgPhraseDO source = phraseMapper.selectVisibleById(tenantId, phraseId);
        if (source == null) {
            throw exception(PHRASE_NOT_EXISTS);
        }
        // 🔴 正文与触发条件【重走一遍校验】，不因为「源行已经在库里」就跳过。
        //    56 条平台种子是直接 INSERT 进来的，没经过写路径的校验；
        //    复制是它们第一次被校验的机会。放过这里的后果是：一条占位符键写错的种子
        //    被复制成机构行、被审核通过、进候选，然后在评估师点「插入」那一刻
        //    抛 PHRASE_PLACEHOLDER_UNRESOLVED —— 错误出现在最贵的那个时刻。
        String schemaCategoryCode = resolveSchemaCategoryCode(source.getCategoryCode());
        List<String> placeholders = validateContent(source.getPhraseName(), source.getContent(),
                schemaCategoryCode);
        validateTriggerExpr(source.getPhraseName(), source.getTriggerExpr(), schemaCategoryCode);

        QlzgPhraseDO copy = new QlzgPhraseDO();
        copy.setPhraseName(StrUtil.subPre(StrUtil.nullToEmpty(source.getPhraseName()), 251)
                + "（副本）");
        copy.setCategoryCode(source.getCategoryCode());
        copy.setSectionCode(source.getSectionCode());
        copy.setContent(source.getContent());
        copy.setClauseRef(source.getClauseRef());
        // 🔴 placeholders 由正文重新解析，不抄源行那一列：那一列是「发布时解析」的派生值，
        //    源行要是被人手工改过正文而没同步它，抄过来就把一份陈旧清单带进了新行
        copy.setPlaceholders(placeholders);
        copy.setTriggerExpr(source.getTriggerExpr() == null
                ? Map.of() : new LinkedHashMap<>(source.getTriggerExpr()));
        copy.setScoreBase(source.getScoreBase() == null ? 0 : source.getScoreBase());
        // 🔴 审核状态、命中次数、来源【一律不继承】，理由见接口注释
        copy.setReviewStatus(QlzgPhraseReviewStatusEnum.DRAFT.getStatus());
        copy.setSource(QlzgPhraseSourceEnum.MANUAL.getSource());
        copy.setUsageCount(0);
        copy.setOrgId(tenantId);
        phraseMapper.insert(copy);
        return copy.getId();
    }

    /**
     * 🔴 三条语句，各写各的列，<b>刻意不合并</b>
     *
     * <ol>
     * <li>{@code updateContentAndResetReview}：正文变了才走。
     *     {@code content} 是 {@code text} 列、没有 typeHandler，wrapper 安全；
     *     而「改正文必复位审核状态」是那条 SQL 的<b>副作用</b>，
     *     不经过它就没有任何东西保证这一点（见 {@code QlzgPhraseMapper} 的注释）；</li>
     * <li>{@code LambdaUpdateWrapper}：写那些<b>需要能被清成 NULL</b> 的标量列
     *     （{@code category_code} / {@code section_code} / {@code clause_ref}
     *     / {@code reviewed_by} / {@code reviewed_at}）。
     *     {@code updateById} 的默认字段策略是 {@code NOT_NULL}，DO 上为 null 的字段
     *     压根不出现在 SET 清单里，写不出 SQL NULL ——
     *     表现是「机构把话术改成通用了、界面也空了、库里还挂着旧品类」；</li>
     * <li>{@code updateById}：<b>只</b>写两个 JSON 列。
     *     🔴 这两列挂着 {@code JacksonTypeHandler}，而 wrapper 的 {@code set()}
     *     默认不带 typeHandler 映射 —— 一个 {@code Map} 会被当普通参数绑进去，
     *     写进 {@code json} 列的是它的 {@code toString}（{@code {a=1}}），
     *     MySQL 会<b>拒掉</b>它（与 {@code QlzgTemplateMapper} 类注释里那个坑同源）。
     *     所以它们必须走 {@code updateById}。</li>
     * </ol>
     *
     * <p>🔴 由 ③ 推出一个不那么显眼的处置：{@code trigger_expr} 与 {@code placeholders}
     * <b>清空时写空容器而不是 null</b>（{@code {}} / {@code []}）。
     * 因为 {@code updateById} 会跳过 null，而这两个值的「空」与「无条件 / 无占位符」
     * 在打分器与替换器里是同一个意思（{@code isEmpty()} 判的），所以写空容器既写得出 SQL、
     * 语义也不变。反过来，要是为了让 null 写出去而给这两列加
     * {@code FieldStrategy.ALWAYS}，那么任何一个只 set 了 id 与 scoreBase 的
     * 部分实体 {@code updateById} 都会把触发条件整个抹掉 ——
     * 那正是 {@code QlzgReportFieldMapper} 类注释里警告的那种静默清空。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updatePhrase(QlzgPhraseSaveReqVO reqVO) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        QlzgPhraseDO existing = requireOwnedPhrase(reqVO.getId(), tenantId);
        String categoryCode = StrUtil.trimToNull(reqVO.getCategoryCode());
        String sectionCode = StrUtil.trimToNull(reqVO.getSectionCode());
        String schemaCategoryCode = validateCodes(reqVO.getPhraseName(), categoryCode, sectionCode);
        String content = reqVO.getContent();
        List<String> placeholders =
                validateContent(reqVO.getPhraseName(), content, schemaCategoryCode);
        validateTriggerExpr(reqVO.getPhraseName(), reqVO.getTriggerExpr(), schemaCategoryCode);

        if (content != null && !content.equals(existing.getContent())) {
            int rows = phraseMapper.updateContentAndResetReview(existing.getId(), content);
            if (rows == 0) {
                throw zeroRows(existing.getId(), tenantId);
            }
        }
        // 🔴 无论正文改没改，改触发条件 / 基础分 / 条款号 / 名称 / 归属
        //    都要把审核状态打回草稿：一条被批准为「只在划拨土地时出现」的话术，
        //    改成无条件触发之后会出现在它从没被审过的语境里
        phraseMapper.update(null, new LambdaUpdateWrapper<QlzgPhraseDO>()
                .set(QlzgPhraseDO::getPhraseName, reqVO.getPhraseName())
                .set(QlzgPhraseDO::getCategoryCode, categoryCode)
                .set(QlzgPhraseDO::getSectionCode, sectionCode)
                .set(QlzgPhraseDO::getClauseRef, StrUtil.trimToNull(reqVO.getClauseRef()))
                .set(QlzgPhraseDO::getScoreBase, reqVO.getScoreBase() == null ? 0 : reqVO.getScoreBase())
                .set(QlzgPhraseDO::getReviewStatus, QlzgPhraseReviewStatusEnum.DRAFT.getStatus())
                .set(QlzgPhraseDO::getReviewedBy, null)
                .set(QlzgPhraseDO::getReviewedAt, null)
                .eq(QlzgPhraseDO::getId, existing.getId()));

        QlzgPhraseDO jsonColumns = new QlzgPhraseDO();
        jsonColumns.setId(existing.getId());
        jsonColumns.setTriggerExpr(normalizeTriggerExpr(reqVO.getTriggerExpr()));
        jsonColumns.setPlaceholders(placeholders);
        phraseMapper.updateById(jsonColumns);
    }

    /**
     * 🔴 两条语句：正文与审核状态走 {@code updateContentAndResetReview}（原子复位），
     * 派生列 {@code placeholders} 走 {@code updateById}
     *
     * <p>🔴 少了第二条，{@code placeholders} 就停在<b>上一版正文</b>的解析结果上 ——
     * 而那一列是「发布时解析、运行时不重算」的（见 {@code QlzgPhraseDO#getPlaceholders()}），
     * 没有任何地方会替它纠偏。表现是话术库管理页显示的占位符清单与正文对不上，
     * 而正文本身是对的、渲染也是对的，所以没人会去怀疑那一列。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateContent(Long id, String content) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        QlzgPhraseDO existing = requireOwnedPhrase(id, tenantId);
        if (StrUtil.isBlank(content)) {
            // 🔴 清空正文等于把这条话术变成一段空白插入报告，而插入是【一键】的
            throw exception(PHRASE_REQUEST_INVALID, existing.getPhraseName(), "正文不能为空");
        }
        List<String> placeholders = validateContent(existing.getPhraseName(), content,
                resolveSchemaCategoryCode(existing.getCategoryCode()));
        if (phraseMapper.updateContentAndResetReview(id, content) == 0) {
            throw zeroRows(id, tenantId);
        }
        QlzgPhraseDO derived = new QlzgPhraseDO();
        derived.setId(id);
        derived.setPlaceholders(placeholders);
        phraseMapper.updateById(derived);
    }

    @Override
    public void reviewPhrase(Long id, String reviewStatus) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        QlzgPhraseDO existing = requireReviewablePhrase(id, tenantId);
        QlzgPhraseReviewStatusEnum target = QlzgPhraseReviewStatusEnum.of(reviewStatus);
        if (target == null) {
            throw exception(PHRASE_REQUEST_INVALID, existing.getPhraseName(),
                    "审核状态只能是 DRAFT / APPROVED / REJECTED，收到的是「" + reviewStatus + "」");
        }
        boolean approving = target == QlzgPhraseReviewStatusEnum.APPROVED;
        Long reviewer = approving ? SecurityFrameworkUtils.getLoginUserId() : null;
        LocalDateTime reviewedAt = approving ? LocalDateTime.now() : null;
        if (phraseMapper.markReviewed(id, target.getStatus(), reviewer, reviewedAt) == 0) {
            throw zeroRows(id, tenantId);
        }
    }

    @Override
    public void deletePhrase(Long id) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        QlzgPhraseDO existing = requireOwnedPhrase(id, tenantId);
        int usageCount = existing.getUsageCount() == null ? 0 : existing.getUsageCount();
        if (usageCount > 0) {
            throw exception(PHRASE_DELETE_USED_FORBIDDEN, existing.getPhraseName(), usageCount);
        }
        phraseMapper.deleteById(id);
    }

    @Override
    public void markUsed(Long phraseId) {
        // 🔴 这条【不】先 selectVisibleById：incrementUsageCount 自己在 executeIgnore 里，
        //    平台种子（tenant_id = 0）也要能累加 —— 它们恰恰是新机构在能自建话术之前
        //    唯一能用的那一批，而 I26「该往话术库补什么」要读的就是这个计数
        if (phraseMapper.incrementUsageCount(phraseId) == 0) {
            throw exception(PHRASE_NOT_EXISTS);
        }
    }

    // ==================== 事实与词表 ====================

    private QlzgPhraseContext buildContext(Long tenantId, QlzgReportDO report) {
        Map<String, String> facts = new LinkedHashMap<>();
        // ① 报告字段优先，见类注释
        for (QlzgReportFieldDO field : reportFieldMapper.selectListByReportId(report.getId())) {
            QlzgPhraseContext.put(facts, field.getFieldKey(),
                    firstPresent(field.getValueStr(), field.getValueNum(), field.getValueDate()));
        }
        // ② 标的属性索引兜底
        if (report.getSubjectId() != null) {
            for (QlzgSubjectIndexDO index : subjectIndexMapper
                    .selectListBySubjectId(tenantId, report.getSubjectId())) {
                QlzgPhraseContext.put(facts, index.getAttrKey(),
                        firstPresent(index.getAttrValueStr(), index.getAttrValueNum(),
                                index.getAttrValueDate()));
            }
        }
        return QlzgPhraseContext.of(reportCategoryCode(report), tenantId, facts);
    }

    /** 三列里只有非空的那一列有值，按 文本 → 数值 → 日期 的顺序取第一个 */
    private static Object firstPresent(Object... values) {
        for (Object value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private String reportCategoryCode(QlzgReportDO report) {
        QlzgProjectDO project = projectMapper.selectById(report.getProjectId());
        return project == null ? null : project.getCategoryCode();
    }

    /**
     * 打分词表：{@code param_schema} 三个 scope 的键（声明顺序）+ {@code section_schema} 声明的键
     *
     * <p>🔴 顺序有语义：{@link QlzgPhraseScoring.Vocabulary#keyOrder()} 决定
     * 「因为：权利类型=划拨 · 目的=抵押」这一句里条件的先后，
     * 而它必须来自 schema 的<b>声明顺序</b>，不能来自 {@code trigger_expr} 的键序
     * （MySQL 的 {@code json} 对象会按键长升序重排）。
     */
    private QlzgPhraseScoring.Vocabulary buildVocabulary(String categoryCode) {
        List<String> keyOrder = new ArrayList<>();
        Map<String, String> labels = new LinkedHashMap<>();
        // scope 传 null = 三个 scope 全要，见 QlzgCategoryServiceImpl#getParamSchemaItems
        for (QlzgParamSchemaItem item : categoryService.getParamSchemaItems(categoryCode, null)) {
            String key = item.getKey();
            if (StrUtil.isBlank(key) || labels.containsKey(key)) {
                continue;
            }
            keyOrder.add(key);
            labels.put(key, StrUtil.blankToDefault(item.getLabel(), key));
        }
        for (String key : categoryService.getSectionSchema(categoryCode).declaredFieldKeys()) {
            if (StrUtil.isNotBlank(key) && !labels.containsKey(key)) {
                keyOrder.add(key);
                // 🔴 不给 label：Vocabulary#labelOf 查不到就退回用键本身，
                //    而这些键在 param_schema 里没有中文名可取
            }
        }
        return new QlzgPhraseScoring.Vocabulary(keyOrder, labels);
    }

    // ==================== 校验 ====================

    /**
     * 校验品类码与章节码，返回「用来校验 schema 的品类码」
     *
     * <p>🔴 话术自己的 {@code categoryCode} 为空（= 通用）时，退回用<b>法定默认品类</b>的 schema。
     * 这不是随便挑的：一条通用话术在<b>每一个</b>品类的候选列表里都出现，
     * 所以它的章节码与占位符应当在每一个品类里都讲得通；
     * 而法定默认品类那棵树是 §11 要求每份报告都必须有的章节，是最小的公共集。
     * 连它都取不到（库里一个品类都没有）就<b>跳过</b>校验 ——
     * 此时机构刚开通、连品类都没配，拦住他建话术没有任何意义。
     */
    private String validateCodes(String phraseName, String categoryCode, String sectionCode) {
        if (categoryCode != null) {
            // 🔴 getVisibleCategory 自己会抛 CATEGORY_NOT_EXISTS，这里不另立一条错误码：
            //    它对调用方就是「这个品类码不存在」，而品类清单刻意做成不可枚举的
            categoryService.getVisibleCategory(categoryCode);
        }
        String schemaCategoryCode = resolveSchemaCategoryCode(categoryCode);
        if (sectionCode != null && schemaCategoryCode != null) {
            Set<String> codes = sectionCodesOf(categoryService.getSectionSchema(schemaCategoryCode));
            if (!codes.contains(sectionCode)) {
                throw exception(PHRASE_SECTION_UNKNOWN, phraseName, sectionCode);
            }
        }
        return schemaCategoryCode;
    }

    private String resolveSchemaCategoryCode(String categoryCode) {
        if (StrUtil.isNotBlank(categoryCode)) {
            return categoryCode;
        }
        for (QlzgCategoryDO category : categoryService.getVisibleCategoryList(true)) {
            if (Boolean.TRUE.equals(category.getIsStatutoryDefault())) {
                return category.getCategoryCode();
            }
        }
        return null;
    }

    private static Set<String> sectionCodesOf(QlzgSectionSchema schema) {
        Set<String> codes = new LinkedHashSet<>();
        // 🔴 遍历走 QlzgSectionSchema#flatten，不在这里另写一份递归：
        //    品类 Controller 的 /section-list 拍平的是同一棵树，
        //    两份长得几乎一样的递归迟早会漂开，而漂开的表现是
        //    「某一层的章节码在下拉里选得到、保存时却报 PHRASE_SECTION_UNKNOWN」
        for (QlzgSectionSchema.Node node : schema.flatten()) {
            if (StrUtil.isNotBlank(node.code())) {
                codes.add(node.code());
            }
        }
        return codes;
    }

    /**
     * @return 从正文里解析出的占位符键，直接落到 {@code placeholders} 列
     */
    private List<String> validateContent(String phraseName, String content, String schemaCategoryCode) {
        List<String> templateSyntax = QlzgPhrasePlaceholders.templateSyntaxIn(content);
        if (!templateSyntax.isEmpty()) {
            throw exception(PHRASE_CONTENT_TEMPLATE_SYNTAX, phraseName,
                    String.join("、", templateSyntax));
        }
        List<String> keys = QlzgPhrasePlaceholders.parse(content);
        if (schemaCategoryCode != null && !keys.isEmpty()) {
            Set<String> vocabulary =
                    new LinkedHashSet<>(buildVocabulary(schemaCategoryCode).keyOrder());
            for (String key : keys) {
                if (!vocabulary.contains(key)) {
                    throw exception(PHRASE_PLACEHOLDER_UNKNOWN, phraseName, key);
                }
            }
        }
        return keys;
    }

    /**
     * 🔴 触发条件的键必须都在品类 {@code param_schema} 的 {@code indexed=true} 键集合里
     *
     * <p>写错的键<b>不报错、恒不命中</b> —— 这是 {@code trigger_expr} 最危险的失败模式：
     * 话术还在库里、管理页还看得见，但永远排不到前面，
     * 而「排不到前面」这件事没有任何一处会说出来。
     */
    private void validateTriggerExpr(String phraseName, Map<String, Object> triggerExpr,
                                     String schemaCategoryCode) {
        if (triggerExpr == null || triggerExpr.isEmpty()) {
            return;
        }
        Set<String> indexed = schemaCategoryCode == null
                ? Set.of() : indexedAttrKeys(schemaCategoryCode);
        for (Map.Entry<String, Object> entry : triggerExpr.entrySet()) {
            String key = entry.getKey();
            if (StrUtil.isBlank(key)) {
                throw exception(PHRASE_TRIGGER_EXPR_INVALID, phraseName, "有一个条件的键是空的");
            }
            if (schemaCategoryCode != null && !indexed.contains(key)) {
                throw exception(PHRASE_TRIGGER_KEY_NOT_INDEXED, phraseName, key, schemaCategoryCode);
            }
            Object value = entry.getValue();
            if (value == null || value instanceof Map || value instanceof Collection) {
                throw exception(PHRASE_TRIGGER_EXPR_INVALID, phraseName,
                        "键「" + key + "」的值必须是字面量（字符串 / 数字 / 布尔）。"
                                + "不支持运算符、区间、或关系——那是复核规则 expr 的活儿");
            }
        }
    }

    private Set<String> indexedAttrKeys(String categoryCode) {
        Set<String> keys = new LinkedHashSet<>();
        for (QlzgParamSchemaItem item : categoryService.getParamSchemaItems(categoryCode, null)) {
            if (item.projectsIntoIndex() && StrUtil.isNotBlank(item.getKey())) {
                keys.add(item.getKey());
            }
        }
        return keys;
    }

    /** {@code null} 与空表都归一成空表：两列是 JSON，写 {@code {}} 比写 NULL 好判（见类内注释） */
    private static Map<String, Object> normalizeTriggerExpr(Map<String, Object> triggerExpr) {
        return triggerExpr == null ? Map.of() : new LinkedHashMap<>(triggerExpr);
    }

    // ==================== 取行 ====================

    private QlzgReportDO requireReport(Long reportId) {
        QlzgReportDO report = reportMapper.selectById(reportId);
        if (report == null) {
            throw exception(REPORT_NOT_EXISTS);
        }
        return report;
    }

    private String requireCategoryCode(QlzgReportDO report) {
        QlzgProjectDO project = projectMapper.selectById(report.getProjectId());
        if (project == null) {
            throw exception(PROJECT_NOT_EXISTS);
        }
        return project.getCategoryCode();
    }

    /**
     * 取一条<b>本机构自己的</b>话术；平台公共行一律拒绝
     *
     * <p>🔴 平台行的正文与审核状态不可改（§11.17.10 保留的路径是<b>复制</b>成自己的）。
     * 这堵墙本来由租户拦截器砌着（{@code markReviewed} /
     * {@code updateContentAndResetReview} 刻意不关拦截，对 {@code tenant_id = 0} 恒命中 0 行），
     * 但那样用户拿到的是「保存成功、改了 0 行」—— 所以这里<b>先</b>探一次，给一句能读懂的话。
     */
    private QlzgPhraseDO requireOwnedPhrase(Long id, Long tenantId) {
        QlzgPhraseDO phrase = phraseMapper.selectVisibleById(tenantId, id);
        if (phrase == null) {
            throw exception(PHRASE_NOT_EXISTS);
        }
        if (phrase.platformPreset()) {
            throw exception(PHRASE_PLATFORM_ROW_IMMUTABLE, phrase.getPhraseName());
        }
        return phrase;
    }

    /**
     * 取一条<b>本机构能审</b>的话术
     *
     * <p>🔴 与 {@link #requireOwnedPhrase} 分开，且<b>报的不是同一条错</b>：
     * 那边拦的是「改」，出路是「复制一份再改」；这边拦的是「审」，
     * 出路是「复制一份，那份归你审」（{@link #copyToOrg}）。
     * 共用一条文案的后果是技术负责人点「通过」时收到一句「不可修改」，
     * 而他并没有想改任何东西。
     */
    private QlzgPhraseDO requireReviewablePhrase(Long id, Long tenantId) {
        QlzgPhraseDO phrase = phraseMapper.selectVisibleById(tenantId, id);
        if (phrase == null) {
            throw exception(PHRASE_NOT_EXISTS);
        }
        if (phrase.platformPreset()) {
            throw exception(PHRASE_PLATFORM_REVIEW_FORBIDDEN, phrase.getPhraseName());
        }
        return phrase;
    }

    /**
     * 把写方法的 {@code 0} 翻译成一句人话
     *
     * <p>🔴 {@code 0} 本身是<b>歧义</b>的（{@code QlzgPhraseMapper#markReviewed} 的注释写明了：
     * 「参数不合法」与「行不存在」分不开），所以这里再探一次决定说哪句。
     * 探到平台行就说平台行 —— 那意味着 {@link #requireOwnedPhrase} 与这次写之间
     * 有人把这行改成了平台行，或者本方法被绕过 Service 直接调了。
     */
    private RuntimeException zeroRows(Long id, Long tenantId) {
        QlzgPhraseDO phrase = phraseMapper.selectVisibleById(tenantId, id);
        if (phrase == null) {
            return exception(PHRASE_NOT_EXISTS);
        }
        if (phrase.platformPreset()) {
            return exception(PHRASE_PLATFORM_ROW_IMMUTABLE, phrase.getPhraseName());
        }
        return exception(PHRASE_NOT_EXISTS);
    }

}
