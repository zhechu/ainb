package cn.enlev.ainb.module.qlzg.service.param;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamConfirmPreviewRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamSnapshotMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamTypeEnum;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallFacts;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_EFFECTIVE_RANGE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_EFFECTIVE_UNTIL_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_KEY_NOT_DECLARED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_PLATFORM_ROW_IMMUTABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_REFERENCED_BY_SNAPSHOT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_REGION_CODE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_REGION_CODE_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_VALUE_OUT_OF_RANGE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_VALUE_REQUIRED;

/**
 * 评估参数库 Service 实现
 *
 * <h3>🔴 本类<b>不</b>做四维回退的排序，只做「查候选 → 交给纯逻辑 → 返回」</h3>
 * 阶梯生成、具体度排序、路径文本三件事全在 {@link QlzgParamLookup}（一个无状态的纯类）。
 * 分开的具体理由写在它的类注释里，一句话版本是：
 * 排错优先级的表现是「明明录了西湖区的资本化率，测算却用了杭州市的」，
 * 而两个数都是合法的、报告上都会渲染、R36 还会判它「有依据」——
 * 这种 bug 只有<b>脱离数据库</b>的用例才抓得住。
 *
 * <h3>🔴 本类<b>不</b>碰租户上下文之外的任何可见性判断</h3>
 * {@code qlzg_param.tenant_id} 可空（NULL = 平台级），
 * 混合可见性的两步处置（关拦截 + 显式写 {@code OR tenant_id IS NULL}）
 * 全在 {@link QlzgParamMapper} 的 {@code default} 方法里，
 * 与 {@code QlzgCaseMapper} 同一条纪律：
 * 放在 Service 里的话，四个调用方任何一个忘了都会得到
 * 「跨租户泄漏」或「平台参数一条也查不到」，而两处都是静默的。
 *
 * <h3>🔴🔴 写路径的六件事全是<b>跨字段</b>或<b>跨表</b>校验，一件都不能省</h3>
 * V5 §13.2① 写明代码生成器只有 {@code nullable} 这一档，
 * 而本表「拦不住」的后果一律是<b>死行</b> —— 存得进去、列表里看得见、
 * 任何测算都用不到，<b>且不报错</b>：
 * <ol>
 *   <li>{@code effective_until} 必填（DDL 的 {@code DEFAULT '9999-12-31'} 救不了：
 *       表单显式传 {@code null} 在 MP 的字段策略下算「有值」，默认值不触发）；</li>
 *   <li>{@code effective_from > effective_until}：这一行在任何基准日上都命中不了；</li>
 *   <li>{@code region_code} 必填且必须是 6 位国标码：
 *       候选查询按 {@code region_code IN (回退阶梯)} 过滤，而 {@code IN} 对 NULL 恒为假 ——
 *       这是 {@code QlzgParamMapper} 类注释里点名交给本类的那条；</li>
 *   <li>三个值列至少给一个：三个都空的行会被回退<b>命中</b>，
 *       而命中之后没有任何东西可以冻结进口径快照；</li>
 *   <li>{@code param_key} 必须在品类的 {@code param_schema}（{@code scope=PARAM}）里声明过 ——
 *       它是一本开放字典，拼错一个字母得到的是空集而不是报错；</li>
 *   <li>数值必须落在该键声明的 {@code range} 里（最常见的错是把百分数当小数填）。</li>
 * </ol>
 *
 * <h3>🔴 {@code source_type = EXPERT_GUIDE} 时 {@code can_be_block_rule} 一律<b>强制</b>为 0</h3>
 * 不是拒绝请求，而是<b>改掉</b>它并记一条 WARN。
 * 拒绝的话，前端只要漏了一个联动禁用就会让评估师收到一句他无法理解的报错；
 * 强制的话结果永远是对的，而那条 WARN 说的是一件真事：
 * <b>前后端对 §4.7 优先级 5 的理解已经不一致了</b>，那是代码缺陷，得有人去修。
 * 判据只有一处 —— {@link QlzgParamSourceTypeEnum#canBeBlockRule()}，
 * 本类<b>不</b>自己写 {@code == EXPERT_GUIDE}：写两处的话，
 * 加第六个来源类型时必然会漏掉一处，而漏掉的那一处是「允许专家指引拦人」。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgParamServiceImpl implements QlzgParamService {

    /**
     * 通用参数（{@code category_code IS NULL}）校验键时，要扫的品类范围
     *
     * <p>🔴 一条通用参数对<b>每个</b>品类都参与回退，
     * 所以它的键必须在<b>至少一个</b>可见品类的 {@code param_schema} 里声明过 ——
     * 否则 {@link #lookupParam} 的 {@code validateParamKeyDeclared} 会先把它挡在查询之外，
     * 那一行永远查不出来，而它在台账里看着完全正常。
     * 与 {@code region_code} 留空是同一类死行，只是成因不同。
     */
    private static final String GENERIC_CATEGORY_LABEL = "任何可见品类";

    @Resource
    private QlzgParamMapper paramMapper;

    @Resource
    private QlzgParamSnapshotMapper snapshotMapper;

    @Resource
    private QlzgCategoryService categoryService;

    @Resource
    private QlzgSubjectService subjectService;

    @Resource
    private QlzgProjectService projectService;

    @Override
    public QlzgParamLookup.Result lookupParam(String paramKey, String categoryCode, String regionCode,
                                              String industryCode, LocalDate baseDate) {
        if (!StringUtils.hasText(paramKey)) {
            throw invalidParamException("参数键不能为空");
        }
        if (!StringUtils.hasText(categoryCode)) {
            // 🔴 品类必填的理由不是「查参一定要品类」，而是没有品类就没有 param_schema
            //    可以校验 key —— 于是「key 打错了」会退化成「查不到参数」，
            //    而两者的处置完全相反（前者改代码，后者去录参数）
            throw invalidParamException("查参必须给品类码：没有品类就没有 param_schema 可以校验参数键");
        }
        validateParamKeyDeclared(paramKey, categoryCode);
        List<String> ladder = QlzgParamLookup.regionLadder(regionCode);
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        List<QlzgParamDO> candidates = paramMapper.selectLookupCandidates(
                tenantId, paramKey, categoryCode, ladder, industryCode, baseDate);
        QlzgParamLookup.Result result =
                QlzgParamLookup.rank(candidates, categoryCode, industryCode, ladder, baseDate);
        if (!result.isHit()) {
            // 🔴 这里只记日志、不抛：「无参数」是正常返回值（见接口注释）。
            //    记 WARN 是因为它在生产上几乎总意味着一件事需要有人去看 ——
            //    要么参数库没录，要么标的的辖区码填错了，两者都不会自己好
            log.warn("[lookupParam][参数({}) 品类({}) 辖区({}) 行业({}) 基准日({}) 四级回退后未命中：{}]",
                    paramKey, categoryCode, regionCode, industryCode, baseDate, result.fallbackPath());
        }
        return result;
    }

    @Override
    public Long createParam(QlzgParamSaveReqVO reqVO) {
        QlzgParamSchemaItem schemaItem = validateForWrite(reqVO);
        QlzgParamDO param = BeanUtils.toBean(reqVO, QlzgParamDO.class);
        applyDerivedColumns(param, reqVO);
        validateValueTypeMatchesSchema(schemaItem, param);
        validateValueRange(schemaItem, param);
        // 🔴 tenant_id 不在 VO 上，由租户拦截器自动填成当前租户 ——
        //    这就是「没有任何一条正常写路径能写出平台级参数」的实现方式
        paramMapper.insert(param);
        log.info("[createParam][新建参数({}) 键({}) 品类({}) 辖区({}) 来源({})]",
                param.getId(), param.getParamKey(), param.getCategoryCode(),
                param.getRegionCode(), param.getSourceType());
        return param.getId();
    }

    @Override
    public void updateParam(QlzgParamSaveReqVO reqVO) {
        QlzgParamDO existing = validateModifiable(reqVO.getId());
        QlzgParamSchemaItem schemaItem = validateForWrite(reqVO);
        QlzgParamDO updateObj = BeanUtils.toBean(reqVO, QlzgParamDO.class);
        applyDerivedColumns(updateObj, reqVO);
        validateValueTypeMatchesSchema(schemaItem, updateObj);
        validateValueRange(schemaItem, updateObj);
        paramMapper.updateById(updateObj);
        if (!existing.getParamKey().equals(updateObj.getParamKey())) {
            // 🔴 改键是允许的，但它有一件要记下来的后果：
            //    已冻结的快照存的是 param_key 的**副本**（脚本 03 的列注释：「存快照不存引用」），
            //    所以改完之后，历史快照里那个旧键在参数库中再也对不上任何一行。
            //    这是设计内的（快照要能自解释，正因为它不跟着活表变），
            //    但排障时「快照里的键在参数库搜不到」会被人报成数据丢失，所以留一条日志
            log.warn("[updateParam][参数({}) 的键从({})改成了({})：历史口径快照里仍是旧键，这是设计内的]",
                    updateObj.getId(), existing.getParamKey(), updateObj.getParamKey());
        }
    }

    @Override
    public void deleteParam(Long id) {
        QlzgParamDO param = validateModifiable(id);
        Long referenced = snapshotMapper.countByParamId(id);
        if (referenced != null && referenced > 0) {
            throw exception(PARAM_REFERENCED_BY_SNAPSHOT, paramLabel(param), referenced);
        }
        paramMapper.deleteById(id);
        log.info("[deleteParam][删除参数({}) 键({})]", id, param.getParamKey());
    }

    @Override
    public QlzgParamDO getParam(Long id) {
        return paramMapper.selectVisibleById(TenantContextHolder.getRequiredTenantId(), id);
    }

    @Override
    public QlzgParamDO validateParamExists(Long id) {
        QlzgParamDO param = getParam(id);
        if (param == null) {
            throw exception(PARAM_NOT_EXISTS);
        }
        return param;
    }

    @Override
    public PageResult<QlzgParamDO> getParamPage(QlzgParamPageReqVO reqVO) {
        return paramMapper.selectVisiblePage(reqVO, TenantContextHolder.getRequiredTenantId());
    }

    @Override
    public QlzgParamConfirmPreviewRespVO previewConfirmation(Long subjectId) {
        QlzgSubjectDO subject = subjectService.validateSubjectExists(subjectId);
        QlzgProjectDO project = projectService.validateProjectExists(subject.getProjectId());
        String categoryCode = project.getCategoryCode();
        if (!StringUtils.hasText(categoryCode)) {
            throw invalidParamException("标的「" + subjectLabel(subject) + "」所属项目「"
                    + projectLabel(project) + "」还没有品类码，而参数确认闸的清单来自品类的 param_schema");
        }
        LocalDate baseDate = project.getBaseDate();
        // 🔴 键名复用 QlzgCaseRecallFacts 的常量而不是再写一个字面量：
        //    「标的的辖区码存在 attrs 的哪个键下」是一个事实，
        //    召回第 1 层的辖区硬过滤读的就是它，两处写成两个字面量的话
        //    改一处漏一处的表现是「召回按区县过滤、查参按全国回退」，两边都不报错
        String regionCode = attrText(subject.getAttrs(), QlzgCaseRecallFacts.DISTRICT_CODE);
        List<QlzgParamSchemaItem> schemaItems =
                categoryService.getParamSchemaItems(categoryCode, QlzgParamScopeEnum.PARAM);

        List<QlzgParamConfirmPreviewRespVO.Item> items = new ArrayList<>(schemaItems.size());
        int missCount = 0;
        int attentionCount = 0;
        int expertGuideCount = 0;
        for (QlzgParamSchemaItem schemaItem : schemaItems) {
            QlzgParamLookup.Result result = lookupParam(schemaItem.getKey(), categoryCode,
                    regionCode, null, baseDate);
            QlzgParamConfirmPreviewRespVO.Item item =
                    buildPreviewItem(schemaItem, result, regionCode);
            items.add(item);
            if (!Boolean.TRUE.equals(item.getHit())) {
                missCount++;
            }
            if (Boolean.TRUE.equals(item.getNeedAttention())) {
                attentionCount++;
            }
            if (Boolean.TRUE.equals(item.getHit())
                    && QlzgParamSourceTypeEnum.EXPERT_GUIDE.getType().equals(item.getSourceType())) {
                expertGuideCount++;
            }
        }

        QlzgParamConfirmPreviewRespVO respVO = new QlzgParamConfirmPreviewRespVO();
        respVO.setSubjectId(subject.getId());
        respVO.setSubjectName(subject.getSubjectName());
        respVO.setProjectId(project.getId());
        respVO.setCategoryCode(categoryCode);
        respVO.setCategoryName(categoryService.getVisibleCategory(categoryCode).getCategoryName());
        respVO.setRegionCode(regionCode);
        respVO.setBaseDate(baseDate);
        // 🔴 恒为 null：MVP 期没有任何一列存得下标的的行业码（脚本 06 里 industry 出现 0 次），
        //    所以只有「全行业」的参数能被命中。这是缺口不是设计，
        //    补法是一次数据变更（加一个 scope=SUBJECT_ATTR 的 industry_code 键），归 I3-g 之后
        respVO.setIndustryCode(null);
        respVO.setItems(items);
        respVO.setMissCount(missCount);
        respVO.setAttentionCount(attentionCount);
        // 🔴 R36 的聚合判据「全部关键参数都只有专家指引支撑」：
        //    分母是**命中的**条目数，不是全部条目数 —— 未命中的条目压根没有 source_type，
        //    把它们算进分母会让「12 个键里只命中 1 个且那 1 个是专家指引」判成 false
        respVO.setAllFromExpertGuide(items.size() - missCount > 0
                && expertGuideCount == items.size() - missCount);
        return respVO;
    }

    // ========== 确认闸预览的装配 ==========

    private QlzgParamConfirmPreviewRespVO.Item buildPreviewItem(QlzgParamSchemaItem schemaItem,
                                                                QlzgParamLookup.Result result,
                                                                String subjectRegionCode) {
        QlzgParamConfirmPreviewRespVO.Item item = new QlzgParamConfirmPreviewRespVO.Item();
        // ---- schema 段：这一栏「该是什么」 ----
        item.setParamKey(schemaItem.getKey());
        item.setLabel(StringUtils.hasText(schemaItem.getLabel()) ? schemaItem.getLabel() : schemaItem.getKey());
        item.setType(schemaItem.getType());
        // 🔴 单位取 schema 的，不取命中行的：unit="%" 意味着「库里存小数、界面显示百分数」，
        //    这个约定由 schema 定义（QlzgParamSchemaItem#storesFraction），
        //    而参数行的 unit 是录入时手填的自由文本 —— 两者不一致时该改的是参数行，
        //    界面上按参数行的 unit 渲染会把「6.5」当成「6.5%」显示，那正是 100 倍错误的入口
        item.setUnit(schemaItem.getUnit());
        item.setScale(schemaItem.getScale());
        item.setRequired(schemaItem.mustBePresent());
        item.setDefaultStrategy(schemaItem.getDefaultStrategy());
        QlzgParamSchemaItem.Range range = schemaItem.getRange();
        if (range != null) {
            item.setRangeMin(range.getMin());
            item.setRangeMax(range.getMax());
        }
        item.setOptions(schemaItem.getOptions());

        // ---- 命中段：这一栏「实际查到了什么」 ----
        QlzgParamDO param = result.param();
        item.setHit(result.isHit());
        item.setFallbackPath(result.fallbackPath());
        item.setRegionLadder(result.regionLadder());
        item.setMatchedCount(result.matchedCount());
        item.setBaseDateApplied(result.baseDateApplied());
        if (param == null) {
            item.setNeedAttention(true);
            item.setAttentionReason("四级辖区回退后仍未命中：" + result.fallbackPath()
                    + "。系统不会给静默默认值，请先去参数库录入这一条，或改用其他口径");
            return item;
        }
        item.setParamId(param.getId());
        item.setParamName(param.getParamName());
        item.setValueNum(param.getValueNum());
        item.setValueStr(param.getValueStr());
        item.setValueJson(param.getValueJson());
        item.setSourceType(param.getSourceType());
        QlzgParamSourceTypeEnum sourceType = QlzgParamSourceTypeEnum.of(param.getSourceType());
        item.setSourceTypeDescription(sourceType == null ? null : sourceType.getDescription());
        item.setBasis(param.getBasis());
        item.setVersionNo(param.getVersionNo());
        item.setPlatformLevel(param.getTenantId() == null);

        // ---- 标红段：🔴 这里是 attentionReason 的【唯一】产地，前端不得自己再判一遍 ----
        List<String> reasons = new ArrayList<>(4);
        if (StringUtils.hasText(subjectRegionCode)
                && !subjectRegionCode.equals(param.getRegionCode())) {
            reasons.add("命中的是「" + param.getRegionCode() + "」这一级，不是标的所在的「"
                    + subjectRegionCode + "」：回退是合法的，但报告里要写成实际命中的那一级，"
                    + "不能当成区级参数引用");
        }
        if (result.matchedCount() > 1) {
            reasons.add("命中级别上有 " + result.matchedCount() + " 行，系统按版本最新取了一行（#"
                    + param.getId() + " 版本「" + orNone(param.getVersionNo())
                    + "」）：请确认这一版就是要用的那一版");
        }
        if (!result.baseDateApplied()) {
            reasons.add("项目还没有评估基准日，时点维度未参与筛选：取到的是当前有效的全部版本里最新的一版，"
                    + "定了基准日之后可能命中另一版");
        }
        if (QlzgParamSourceTypeEnum.EXPERT_GUIDE.getType().equals(param.getSourceType())) {
            reasons.add("这一条的依据是专家指引（§4.7 优先级 5，最低一档）：它可以用于测算，"
                    + "但由它派生的规则不能配成 BLOCK，且整份报告若全靠专家指引支撑会触发 R36");
        }
        if (!StringUtils.hasText(param.getBasis())) {
            reasons.add("这一条没有填取值依据：R25「取价依据齐备」会判它，"
                    + "而被质询时答不出「这个数从哪来」");
        }
        item.setNeedAttention(!reasons.isEmpty());
        item.setAttentionReason(String.join("；", reasons));
        return item;
    }

    // ========== 写路径校验 ==========

    /**
     * 六件事的前五件（第六件是区间校验，要有 schema 项才能做，所以放在返回值上）
     *
     * @return 该键在 {@code param_schema} 里的声明项，<b>非空</b>
     */
    private QlzgParamSchemaItem validateForWrite(QlzgParamSaveReqVO reqVO) {
        String label = paramLabel(reqVO);
        QlzgParamSourceTypeEnum sourceType = QlzgParamSourceTypeEnum.of(reqVO.getSourceType());
        if (sourceType == null) {
            throw invalidParamException("来源类型「" + reqVO.getSourceType()
                    + "」不是五个可配取值之一（STANDARD / GOVERNMENT / EXPERT_GUIDE / ORG_INTERNAL / MARKET）");
        }
        // 🔴 FACTOR_DERIVED 是【派生值】：冻结路径按「这个键声明了因素明细」推出来写进快照，
        //    参数库里配它没有事实源。不拦的话它会被 freezeOne 的
        //    setSourceType(param.getSourceType()) 照抄进快照，于是测算路径认定
        //    「这个键有逐案系数」而 qlzg_case_adjustment 一行也没有 →
        //    每次都抛 CALCULATION_CASE_COEFFICIENT_MISSING，
        //    而报错指向「缺系数」、真因是「有人配了一个派生值」
        if (!sourceType.canBeConfigured()) {
            throw invalidParamException("来源类型「" + reqVO.getSourceType()
                    + "」是由因素明细聚合派生的，只能在测算冻结时由系统写出，参数库里不可配置");
        }
        LocalDate until = reqVO.getEffectiveUntil();
        if (until == null) {
            throw exception(PARAM_EFFECTIVE_UNTIL_REQUIRED, label);
        }
        LocalDate from = reqVO.getEffectiveFrom();
        if (from != null && from.isAfter(until)) {
            throw exception(PARAM_EFFECTIVE_RANGE_INVALID, label, from, until);
        }
        String regionCode = reqVO.getRegionCode();
        if (!StringUtils.hasText(regionCode)) {
            throw exception(PARAM_REGION_CODE_REQUIRED, label);
        }
        if (!QlzgParamLookup.isLegalRegionCode(regionCode)) {
            throw exception(PARAM_REGION_CODE_INVALID, label, regionCode);
        }
        if (reqVO.getValueNum() == null && !StringUtils.hasText(reqVO.getValueStr())
                && (reqVO.getValueJson() == null || reqVO.getValueJson().isEmpty())) {
            throw exception(PARAM_VALUE_REQUIRED, label);
        }
        return findSchemaItem(reqVO.getParamKey(), reqVO.getCategoryCode());
    }

    /**
     * 找到该键在 {@code param_schema} 里的声明项，找不到落 {@code PARAM_KEY_NOT_DECLARED}
     *
     * <p>🔴 通用参数（{@code category_code} 为空）要扫<b>全部</b>可见品类，
     * 理由写在 {@link #GENERIC_CATEGORY_LABEL} 上。
     * 取<b>第一个</b>声明它的品类的项来做区间校验：
     * 同一个键在两个品类里声明了不同的 {@code range} 是品类配置自己的问题
     * （{@code QlzgCategoryServiceImpl} 有 schema 自检），
     * 本类<b>不</b>去调和它 —— 调和的做法（取交集 / 取并集）会让
     * 「这条参数超范围了」这句话失去确定的含义。
     */
    private QlzgParamSchemaItem findSchemaItem(String paramKey, String categoryCode) {
        if (StringUtils.hasText(categoryCode)) {
            QlzgParamSchemaItem item = findInCategory(paramKey, categoryCode);
            if (item == null) {
                throw exception(PARAM_KEY_NOT_DECLARED, paramKey, categoryCode);
            }
            return item;
        }
        for (QlzgCategoryDO category : categoryService.getVisibleCategoryList(false)) {
            QlzgParamSchemaItem item = findInCategory(paramKey, category.getCategoryCode());
            if (item != null) {
                return item;
            }
        }
        throw exception(PARAM_KEY_NOT_DECLARED, paramKey, GENERIC_CATEGORY_LABEL);
    }

    private QlzgParamSchemaItem findInCategory(String paramKey, String categoryCode) {
        for (QlzgParamSchemaItem item : categoryService.getParamSchemaItems(categoryCode, QlzgParamScopeEnum.PARAM)) {
            if (paramKey.equals(item.getKey())) {
                return item;
            }
        }
        return null;
    }

    /**
     * 值放在<b>对的那一列</b>：DECIMAL / INT → {@code value_num}，
     * STRING / ENUM / DATE → {@code value_str}
     *
     * <p>🔴 放错列的行<b>能被回退命中</b>（命中只看 {@code param_key} 与四个维度），
     * 而命中之后引擎读的是它按 {@code type} 认定的那一列 —— 读到 {@code null}。
     * 表现是「参数库明明有这个数，测算却说缺输入」，
     * 而 {@code PARAM_VALUE_REQUIRED} 拦不住它（那一行确实有值，只是在另一列）。
     *
     * <p>⚠️ {@code GEO} 不校验：脚本 06 里 {@code scope=PARAM} 的 12 个键
     * 没有一个是 GEO（{@code geo_location} 是标的属性），
     * 为一个不存在的组合定一条列约定，等真有 GEO 参数时那条约定多半是错的。
     *
     * <p>🔴 ENUM 的<b>取值</b>是否落在 {@code options} 里，这里<b>不</b>校验：
     * 谁接受哪些枚举值是<b>方法实现</b>的事（I3-c 的 {@code condition_rate_method}
     * 三种年限修正法各有自己的分支），在录入侧按 schema 的 {@code options} 拦一遍，
     * 得到的是一份与引擎各自维护的清单 —— 两处不一致时，
     * 录入侧放行而引擎不认的表现是「存进去了，一测算就报不认识」。
     */
    private void validateValueTypeMatchesSchema(QlzgParamSchemaItem schemaItem, QlzgParamDO param) {
        QlzgParamTypeEnum type = schemaItem.typeEnum();
        if (type == null || type == QlzgParamTypeEnum.GEO) {
            return;
        }
        boolean numeric = type == QlzgParamTypeEnum.DECIMAL || type == QlzgParamTypeEnum.INT;
        String label = paramLabel(param.getParamName(), param.getParamKey());
        if (numeric) {
            if (param.getValueNum() == null) {
                throw invalidParamException("参数「" + label + "」的类型是 " + type.getDescription()
                        + "，值必须填在【数值】栏（value_num），而不是文本值或复合值");
            }
            if (type == QlzgParamTypeEnum.INT && param.getValueNum().stripTrailingZeros().scale() > 0) {
                throw invalidParamException("参数「" + label + "」的类型是整数，"
                        + param.getValueNum().toPlainString() + " 带小数位");
            }
            return;
        }
        if (!StringUtils.hasText(param.getValueStr())) {
            throw invalidParamException("参数「" + label + "」的类型是 " + type.getDescription()
                    + "，值必须填在【文本值】栏（value_str），而不是数值或复合值");
        }
    }

    /**
     * 数值必须落在 schema 声明的 {@code range} 里
     *
     * <p>🔴 用 {@code compareTo} 不用 {@code equals}：{@code BigDecimal#equals}
     * 把标度也算进去，{@code 0.30} 不等于 {@code 0.3}，
     * 于是「填了个明明在范围内的值却说不合法」会在边界上复现、换个品类又不复现。
     *
     * <p>🔴 单位是 {@code %} 时把区间<b>也</b>换算成百分数写进报错：
     * 库里存的是分数（{@code 0.075} = 7.5%），用户照着界面上的 {@code %} 提示填 7.5，
     * 只说「超出 [0.01, 0.30]」是对的但没用 —— 他的第一反应是「这系统校验太严」，
     * 而不是「我该填 0.075」。与 {@code QlzgSubjectAttrsProcessor#validateRange} 同一条处置。
     */
    private void validateValueRange(QlzgParamSchemaItem schemaItem, QlzgParamDO param) {
        QlzgParamSchemaItem.Range range = schemaItem.getRange();
        BigDecimal value = param.getValueNum();
        if (range == null || value == null) {
            return;
        }
        BigDecimal min = range.getMin();
        BigDecimal max = range.getMax();
        boolean outOfRange = (min != null && value.compareTo(min) < 0)
                || (max != null && value.compareTo(max) > 0);
        if (!outOfRange) {
            return;
        }
        String label = paramLabel(param.getParamName(), param.getParamKey());
        if (schemaItem.storesFraction()) {
            throw exception(PARAM_VALUE_OUT_OF_RANGE, label, value.toPlainString(),
                    percent(min), percent(max));
        }
        throw exception(PARAM_VALUE_OUT_OF_RANGE, label, value.toPlainString(),
                plain(min), plain(max));
    }

    /**
     * 由 {@code source_type} 派生的列，一律<b>服务端</b>写
     *
     * <p>🔴 {@code can_be_block_rule} 不由前端决定，理由写在
     * {@link QlzgParamDO#getCanBeBlockRule()} 上：前端禁用只是提示，
     * 绕过前端照样能提交 1，而库里那一列一旦被写成 1，
     * I5 的规则配置页就会允许把一条专家指引配成 BLOCK，那时已经没有第二道校验了。
     */
    private void applyDerivedColumns(QlzgParamDO param, QlzgParamSaveReqVO reqVO) {
        if (param.getStatus() == null && param.getId() == null) {
            // 🔴 只在【新建】时兜。DDL 上这一列是 NOT NULL DEFAULT 1，
            //    而 MP 的 insertStrategy 是 NOT_NULL —— 新建时留空即列不进 INSERT、由库补 1，
            //    所以这句其实与库默认值是同一件事的两份拷贝；写出来是为了让
            //    「新建的参数默认是启用的」这句在服务层可读，而不是要去翻 DDL。
            //    更新时留空的含义是【不改这一列】（status 不在 ALWAYS 那 11 列里），
            //    兜成 1 的话「只想改个依据」会把一条停用的参数悄悄启用
            param.setStatus(QlzgParamDO.STATUS_ENABLED);
        }
        QlzgParamSourceTypeEnum sourceType = QlzgParamSourceTypeEnum.of(reqVO.getSourceType());
        if (sourceType.canBeBlockRule()) {
            param.setCanBeBlockRule(Boolean.TRUE.equals(reqVO.getCanBeBlockRule())
                    ? QlzgParamDO.CAN_BE_BLOCK_RULE_YES : QlzgParamDO.CAN_BE_BLOCK_RULE_NO);
            return;
        }
        param.setCanBeBlockRule(QlzgParamDO.CAN_BE_BLOCK_RULE_NO);
        if (Boolean.TRUE.equals(reqVO.getCanBeBlockRule())) {
            log.warn("[applyDerivedColumns][参数({}) 的来源类型是 EXPERT_GUIDE 却要求 can_be_block_rule=1，"
                            + "已强制改成 0（§4.7 优先级 5）。🔴 这条 WARN 说的是前后端对这条纪律的理解不一致，"
                            + "前端的联动禁用没做或没生效，要去修前端]",
                    param.getParamKey());
        }
    }

    /**
     * 校验这一行<b>本机构能改</b>：存在、可见、且不是平台级
     */
    private QlzgParamDO validateModifiable(Long id) {
        QlzgParamDO param = validateParamExists(id);
        if (param.getTenantId() == null) {
            throw exception(PARAM_PLATFORM_ROW_IMMUTABLE, paramLabel(param));
        }
        return param;
    }

    /**
     * 校验参数键已在品类的 {@code param_schema}（{@code scope=PARAM}）里声明过
     *
     * <p>🔴 只查 {@code scope=PARAM} 那一类。{@code param_schema} 是<b>一本共用字典</b>，
     * 里面同时住着标的属性 / 测算参数 / 报告字段三类（见 {@code QlzgParamScopeEnum}
     * 的类注释），而 {@code building_area} 这种标的属性<b>不在</b> {@code qlzg_param} 里 ——
     * 拿它来查参会得到空集，而空集会被读成「参数库没录」。
     *
     * <p>🔴 不按 key 名前缀去猜它是哪一类：猜错<b>不报错</b>，
     * 完整的后果写在 {@code QlzgParamScopeEnum} 的类注释里。
     *
     * <p>⚠️ {@code getParamSchemaItems} 自己会做 schema 自检并在不合法时抛
     * {@code CATEGORY_SCHEMA_INVALID}，所以这里不需要再判一次品类存不存在 ——
     * 品类不存在时它抛 {@code CATEGORY_NOT_EXISTS}，两个错误码都比
     * 「参数键未声明」更早、更准。
     */
    private void validateParamKeyDeclared(String paramKey, String categoryCode) {
        List<QlzgParamSchemaItem> items =
                categoryService.getParamSchemaItems(categoryCode, QlzgParamScopeEnum.PARAM);
        boolean declared = items.stream().anyMatch(item -> paramKey.equals(item.getKey()));
        if (!declared) {
            throw exception(PARAM_KEY_NOT_DECLARED, paramKey, categoryCode);
        }
    }

    // ========== 文本 ==========

    private static String paramLabel(QlzgParamDO param) {
        return paramLabel(param.getParamName(), param.getParamKey());
    }

    private static String paramLabel(QlzgParamSaveReqVO reqVO) {
        return paramLabel(reqVO.getParamName(), reqVO.getParamKey());
    }

    /**
     * 报错里的参数用「显示名（key）」
     *
     * <p>🔴 两个都要：只显示名的话，开发拿到截图对不上 {@code param_schema} 里的 key；
     * 只显示 key 的话，评估师看到 {@code capitalization_rate} 不知道说的是哪一栏。
     * 与 {@code QlzgSubjectAttrsProcessor#invalid} 同一条处置。
     */
    private static String paramLabel(String paramName, String paramKey) {
        return StringUtils.hasText(paramName) ? paramName + "（" + paramKey + "）" : paramKey;
    }

    private static String subjectLabel(QlzgSubjectDO subject) {
        return StringUtils.hasText(subject.getSubjectName())
                ? subject.getSubjectName() : String.valueOf(subject.getId());
    }

    private static String projectLabel(QlzgProjectDO project) {
        return StringUtils.hasText(project.getProjectName())
                ? project.getProjectName() : String.valueOf(project.getId());
    }

    private static String attrText(Map<String, Object> attrs, String key) {
        if (attrs == null) {
            return null;
        }
        Object raw = attrs.get(key);
        if (raw == null) {
            return null;
        }
        String text = String.valueOf(raw).trim();
        return text.isEmpty() ? null : text;
    }

    private static String orNone(String text) {
        return StringUtils.hasText(text) ? text : "（未填）";
    }

    private static String plain(BigDecimal value) {
        return value != null ? value.toPlainString() : "不限";
    }

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private static String percent(BigDecimal value) {
        return value != null
                ? value.multiply(HUNDRED).stripTrailingZeros().toPlainString() + "%"
                : "不限";
    }

}
