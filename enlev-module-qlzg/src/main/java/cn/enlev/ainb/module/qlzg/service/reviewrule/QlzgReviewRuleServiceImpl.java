package cn.enlev.ainb.module.qlzg.service.reviewrule;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.controller.admin.reviewrule.vo.QlzgReviewRuleRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.reviewrule.vo.QlzgReviewRuleSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgReviewRuleDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.reviewrule.QlzgReviewRuleMapper;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgReviewFactRoots;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleExprParams;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleExprPaths;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleExprSandbox;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleFactKeys;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleFacts;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleSetVersion;
import cn.enlev.ainb.module.qlzg.enums.QlzgLawDomainEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleSeverityEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleTargetKindEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_CODE_DUPLICATE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_CODE_IMMUTABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_CODE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_ENUM_VALUE_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_EXPR_PARAMS_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_EXPR_PARAM_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_EXPR_PARAM_NOT_PHRASES;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_EXPR_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_FACT_UNAVAILABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_FACT_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_LAW_DOMAIN_FORCED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_PLATFORM_IMMUTABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_REFERENCES_EXT_JSON;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_TEMPLATE_PLACEHOLDER_UNKNOWN;

/**
 * 复核规则配置 Service 实现
 *
 * <h3>🔴 校验链的<b>顺序</b>是照着 {@code QlzgRuleRunner#doRun} 抄的，不能随便调</h3>
 * 两边判的是同一批事，而顺序决定了用户<b>先看见哪一句</b>。
 * 举一个具体的：{@code expr_params} 的 JSON 写坏了，与
 * {@code expr} 里写了一个词表外的事实名（{@code report.baseDat}），
 * 两个都是配置错误，但修法完全不同 —— 先报哪一个，用户就去查哪一列。
 * 运行期的顺序是「参数 → 严重度 → expr 空 → 不可用事实 → 编译 → 求值」，
 * 保存期跟着它排，于是「保存时被拒的那一句」与「万一绕过保存、运行时炸的那一句」
 * 指的是同一件事。🔴 两边顺序漂开的后果是用户按保存期的报错改完，
 * 运行时又炸在另一个地方，而他会认为「改坏了」。
 *
 * <h3>🔴 三个枚举列一律<b>逐值比对</b>，绝不调 {@code of(...)}</h3>
 * {@link QlzgLawDomainEnum#of} / {@link QlzgRuleSeverityEnum#of} /
 * {@link QlzgRuleTargetKindEnum#of} 对「非空但认不出」的值都<b>静默回落</b>
 * （LAW / BLOCK / REPORT）。那是<b>读</b>侧的正确纪律 —— 库里躺着一行历史脏值时，
 * 读的人需要一个能继续走下去的答案，而不是一个异常。
 * 但把它抄到<b>写</b>侧，就等于把一个错别字存进一份要留 30 年的档案：
 * 技术负责人打了 {@code WARNING}，库里存进去的是 {@code BLOCK}，
 * 配置页回显的也是 {@code BLOCK} —— 他会认为「系统默认就是 BLOCK」，
 * 而真相是他自己写错了一个词。见 {@code REVIEW_RULE_ENUM_VALUE_UNKNOWN} 的注释。
 *
 * <h3>⚠️ {@code severity} 的天花板（{@code EXPERT_GUIDE} 不得配 BLOCK）这里<b>没有</b>单独判</h3>
 * 因为本 Service 写得进去的行，法域<b>只可能是</b> {@code ORG_INTERNAL}
 * （{@link #resolveLawDomain} 一律拒其余五个，抛 {@code REVIEW_RULE_LAW_DOMAIN_FORCED}），
 * 而 {@code ORG_INTERNAL.maxSeverity()} 是 {@code BLOCK} —— 没有哪个档位能超过它。
 * 那道检查在这里恒不触发，写出来只是一行谁也不会执行的代码。
 * 🔴 但那条<b>不变量本身</b>是活的，它由三处共同守着：
 * ① {@code QlzgLawDomainEnum#maxSeverity()}（判据本体）；
 * ② {@code QlzgSeedRulePinTest}（扫库里 48 行种子，专家指引配了 BLOCK 就红）；
 * ③ {@link QlzgReviewRuleRespVO#getSeverityCeiling()}（把它交给界面去灰掉非法档位，
 * 而不是等人点保存再报错）。
 * 哪天放开了「机构自建规则只能是 ORG_INTERNAL」这一条，②③ 已经就位，
 * 需要补的只是在这里加一句 {@code severity.exceeds(lawDomain.maxSeverity())}。
 *
 * @author 走进新时代
 */
@Service
@Validated
@QlzgModuleGate(QlzgModuleEnum.REVIEW)
public class QlzgReviewRuleServiceImpl implements QlzgReviewRuleService {

    /**
     * {@code rule_code} 的形状：大写字母开头，只含大写字母 / 数字 / 下划线 / 连字符，2–16 字符
     *
     * <p>🔴 上限 16 来自列宽 {@code varchar(16)}（脚本 05 建表时定的）。
     * 不靠 {@code @Size} 兜是因为它只数<b>字符</b>，而这里要同时管形状 ——
     * 分成两处的话，「{@code org-01}（小写）」会被 {@code @Size} 放行、被这里拒掉，
     * 用户拿到的是两个不同来源的报错，看着像系统自相矛盾。
     *
     * <p>⚠️ 刻意<b>不</b>要求以 {@code R} 开头：{@code R49} 会让人以为它是平台的第 49 条规则，
     * 而平台的批次是随增量脚本发的，机构自建规则用 {@code ORG-01} 这类码更好认。
     */
    private static final Pattern RULE_CODE = Pattern.compile("^[A-Z][A-Z0-9_-]{1,15}$");

    /** 报错信息里参数原文的截断长度：词表可能有几十条，整段贴进一句报错没法读 */
    private static final int VALUE_PREVIEW_LENGTH = 200;

    @Resource
    private QlzgReviewRuleMapper qlzgReviewRuleMapper;

    /**
     * 🔴 字段名与 Bean 名一致（{@code @Component} 的默认名），
     * 理由见 {@code QlzgClientServiceImpl} 上那个同形状字段的注释
     */
    @Resource
    private QlzgRuleExprSandbox qlzgRuleExprSandbox;

    @Override
    public List<QlzgReviewRuleRespVO> getVisibleRuleList() {
        List<QlzgReviewRuleDO> rows = qlzgReviewRuleMapper.selectVisibleList(requiredTenantId());
        List<QlzgReviewRuleRespVO> out = new ArrayList<>(rows.size());
        for (QlzgReviewRuleDO row : rows) {
            out.add(toRespVO(row));
        }
        return out;
    }

    @Override
    public QlzgReviewRuleRespVO getRule(Long id) {
        return toRespVO(requireVisibleRule(id));
    }

    @Override
    public Long createRule(QlzgReviewRuleSaveReqVO reqVO) {
        String ruleCode = reqVO.getRuleCode().trim();
        assertRuleCodeShape(ruleCode);
        assertRuleCodeFree(ruleCode);
        Content content = validateContent(ruleCode, reqVO);

        QlzgReviewRuleDO rule = new QlzgReviewRuleDO();
        rule.setRuleCode(ruleCode);
        // 🔴 法域不接受提交值，一律 ORG_INTERNAL（判据在 resolveLawDomain）
        rule.setLawDomain(content.lawDomain().getDomain());
        rule.setSeverity(content.severity().getSeverity());
        rule.setTargetKind(content.targetKind().getKind());
        // 🔴 enabled 一律开：本 Service 能存下来的规则，它引用的每一个事实都算得出来
        //    （validateContent 里那一道 024 保证的），所以启用它是安全的。
        //    库里那 20 条 enabled = 0 的平台行是发版决定关的，不走这个入口
        rule.setEnabled(1);
        rule.setSort(reqVO.getSort() == null ? 0 : reqVO.getSort());
        fillMutableColumns(rule, reqVO);
        // 🔴 tenant_id 不显式设：MP 的 TenantLineInnerInterceptor 会给 INSERT 补上当前租户。
        //    手写它的话，一个构造出来的请求就能替别的机构立法
        try {
            qlzgReviewRuleMapper.insert(rule);
        } catch (DuplicateKeyException e) {
            // ⚠️ 查重与插入之间有一个窗口：两个技术负责人同时建同一个码。
            //    不接的话用户看到的是 uk_rule_code 那句 MySQL 原文被翻译成「系统异常」，
            //    而真相是「他慢了一步」—— 一句他自己改一下就能过的话
            throw exception(REVIEW_RULE_CODE_DUPLICATE, ruleCode);
        }
        return rule.getId();
    }

    @Override
    public void updateRule(QlzgReviewRuleSaveReqVO reqVO) {
        if (reqVO.getId() == null) {
            throw exception(REVIEW_RULE_NOT_EXISTS, "（请求里没有 id）");
        }
        QlzgReviewRuleDO existing = requireVisibleRule(reqVO.getId());
        if (existing.platformPreset()) {
            throw exception(REVIEW_RULE_PLATFORM_IMMUTABLE, existing.getRuleName(), "修改");
        }
        String ruleCode = existing.getRuleCode();
        // 🔴 先比码再校验内容：改码是一个【方向就错】的提交，
        //    此时再去逐列挑内容毛病，用户会按报错改一遍内容、再撞一次改码的错
        if (!ruleCode.equals(reqVO.getRuleCode().trim())) {
            throw exception(REVIEW_RULE_CODE_IMMUTABLE, ruleCode, reqVO.getRuleCode().trim());
        }
        Content content = validateContent(ruleCode, reqVO);

        LambdaUpdateWrapper<QlzgReviewRuleDO> wrapper = new LambdaUpdateWrapper<QlzgReviewRuleDO>()
                .eq(QlzgReviewRuleDO::getId, existing.getId())
                // 🔴 按列 set，不用 updateById：整行覆盖会把 creator / create_time 一并带上，
                //    而那两列记的是「这条规则是谁在哪一版定的」（QlzgReviewRuleDO 类注释末段）
                .set(QlzgReviewRuleDO::getRuleName, reqVO.getRuleName())
                .set(QlzgReviewRuleDO::getDescription, reqVO.getDescription())
                .set(QlzgReviewRuleDO::getClauseRef, reqVO.getClauseRef())
                .set(QlzgReviewRuleDO::getLawDomain, content.lawDomain().getDomain())
                .set(QlzgReviewRuleDO::getSeverity, content.severity().getSeverity())
                .set(QlzgReviewRuleDO::getTargetKind, content.targetKind().getKind())
                .set(QlzgReviewRuleDO::getExpr, reqVO.getExpr())
                .set(QlzgReviewRuleDO::getExprParams, reqVO.getExprParams())
                .set(QlzgReviewRuleDO::getMessageTemplate, reqVO.getMessageTemplate())
                .set(QlzgReviewRuleDO::getSuggestionTemplate, reqVO.getSuggestionTemplate())
                .set(QlzgReviewRuleDO::getSort, reqVO.getSort() == null ? 0 : reqVO.getSort());
        // 🔴 enabled 与 rule_code 刻意【不在】 set 清单里：
        //    前者是发版决定的（§11.9.2.7 第 1 条不给逐条开关），后者不可改
        if (qlzgReviewRuleMapper.update(null, wrapper) == 0) {
            // ⚠️ 走到这里只可能是「读到之后被别人删了」：
            //    平台行在上面已经拒掉，租户条件对机构自己的行必然匹配
            throw exception(REVIEW_RULE_NOT_EXISTS, ruleCode);
        }
    }

    @Override
    public void deleteRule(Long id) {
        QlzgReviewRuleDO existing = requireVisibleRule(id);
        if (existing.platformPreset()) {
            throw exception(REVIEW_RULE_PLATFORM_IMMUTABLE, existing.getRuleName(), "删除");
        }
        // ⚠️ 软删（@TableLogic），且删完那个 rule_code 仍被占着：
        //    uk_rule_code 不含 deleted，而历史命中记录按裸码引用规则 ——
        //    编号可复用等于让档案里的 ORG-01 在某一天开始指另一件事
        if (qlzgReviewRuleMapper.deleteById(existing.getId()) == 0) {
            throw exception(REVIEW_RULE_NOT_EXISTS, existing.getRuleCode());
        }
    }

    @Override
    public String getCurrentRuleSetVersion() {
        // 🔴 行集必须与 QlzgReviewEngine#evaluate 用的【同一批】（enabled = 1 的那些），
        //    否则它与档案里那一列恒不相等 —— 库里 48 条平台规则出厂就有 20 条是停用的。
        //    一个恒亮的红点会被当成界面装饰忽略掉，理由见接口上的注释
        return QlzgRuleSetVersion.of(qlzgReviewRuleMapper.selectRunnableInOrder(requiredTenantId()));
    }

    // ==================== 校验 ====================

    /**
     * 一次校验的产物：三个类型化枚举 + 解析好的参数表
     *
     * <p>⚠️ 用 record 带回来是为了<b>不解析第二遍</b>：
     * {@code expr_params} 的解析会抛，而写入时需要它的原文；
     * 三个枚举的 {@code of(...)} 一律不能用（见类注释第二段），
     * 于是「校验时逐值比出来的那个枚举」就是写入时唯一可信的来源。
     * 校验与写入各解析一遍的话，两遍之间没有东西保证它们得到同一个答案。
     */
    private record Content(QlzgRuleSeverityEnum severity, QlzgLawDomainEnum lawDomain,
                           QlzgRuleTargetKindEnum targetKind, Map<String, Object> params) {
    }

    /**
     * 内容合法性校验，顺序见类注释第一段
     *
     * @param ruleCode 已定型的规则码（新建时来自请求，修改时来自库里那一行）
     */
    private Content validateContent(String ruleCode, QlzgReviewRuleSaveReqVO reqVO) {
        QlzgRuleSeverityEnum severity = strictEnum(ruleCode, "严重度", reqVO.getSeverity(),
                QlzgRuleSeverityEnum.values(), QlzgRuleSeverityEnum::getSeverity);
        QlzgLawDomainEnum lawDomain = resolveLawDomain(reqVO.getLawDomain());
        QlzgRuleTargetKindEnum targetKind = StrUtil.isBlank(reqVO.getTargetKind())
                ? QlzgRuleTargetKindEnum.REPORT
                : strictEnum(ruleCode, "判定目标", reqVO.getTargetKind(),
                QlzgRuleTargetKindEnum.values(), QlzgRuleTargetKindEnum::getKind);

        String expr = reqVO.getExpr();
        if (StrUtil.isBlank(expr)) {
            throw exception(REVIEW_RULE_EXPR_REQUIRED, ruleCode);
        }

        // 🔴 判据与扫描面都与 QlzgStartupAssertion 是【同一份】：
        //    判据共用 QlzgRuleExprPaths#extPathsOf / #templateExtPathsOf，
        //    扫描面同样是 expr + 两个模板列（模板只取 ${...} 内部，理由在那个方法上）。
        //    两边必须一起动 —— 只扩一边的结果是「配置页存得下、重启后应用起不来」
        //    或者反过来，两种都比「两边一样窄」更坏
        assertNoExtReference(ruleCode, "判定表达式", QlzgRuleExprPaths.extPathsOf(expr));
        assertNoExtReference(ruleCode, "命中信息模板",
                QlzgRuleExprPaths.templateExtPathsOf(reqVO.getMessageTemplate()));
        assertNoExtReference(ruleCode, "修改建议模板",
                QlzgRuleExprPaths.templateExtPathsOf(reqVO.getSuggestionTemplate()));

        Map<String, Object> params;
        try {
            params = QlzgRuleExprParams.parse(reqVO.getExprParams());
        } catch (IllegalArgumentException e) {
            throw exception(REVIEW_RULE_EXPR_PARAMS_INVALID, ruleCode, e.getMessage());
        }

        Set<String> neededFacts = QlzgRuleExprPaths.neededFactsOf(
                expr, reqVO.getMessageTemplate(), reqVO.getSuggestionTemplate());
        validateExprReferences(ruleCode, expr, params);
        validateTemplatePlaceholders(ruleCode, "命中信息模板",
                QlzgRuleExprPaths.placeholdersOf(reqVO.getMessageTemplate()), params);
        validateTemplatePlaceholders(ruleCode, "修改建议模板",
                QlzgRuleExprPaths.placeholdersOf(reqVO.getSuggestionTemplate()), params);
        validateJavaReadParams(ruleCode, neededFacts, params);

        // 🔴 编译排最后：它只回答「语法对不对」与「根认不认得」，
        //    而上面几道回答的是「这条规则该不该存在」。
        //    先编译的话，一条【既】语法有错【又】引用了不可用事实的规则
        //    会先报语法错 —— 用户改完语法再保存一次，才看见真正要他去看脚本 21 的那一句
        qlzgRuleExprSandbox.compile(ruleCode, expr);
        return new Content(severity, lawDomain, targetKind, params);
    }

    /**
     * 铁律 1（§11.20.4）的保存期那一道：三列文本里都不许出现扩展字段路径
     *
     * <p>🔴 报错里带上<b>列名</b>与<b>命中的路径</b>，因为三列的修法不一样：
     * {@code expr} 里引用 ext 要换判定字段（判据是「改它需不需要发版」），
     * 而两个模板列里引用 ext 只是文案写错了占位符 ——
     * 删掉那个 {@code ${...}} 或换成词表里的事实即可，判定逻辑一行都不用动。
     * 不报列名的话用户会去改 expr，改完再保存一次才看见真正错的是模板。
     *
     * <p>⚠️ 模板里那一处的后果也<b>不只是</b>难看：{@code QlzgRuleFactLoader}
     * 压根不装载扩展字段，那个占位符渲染不出来，而 {@code renderTemplate}
     * 对查不到的占位符原样留着 —— 评估师会在命中提示上读到一句
     * 「建筑面积 ${subject.ext.内部风险等级} 与本机构口径不符」，全程不报错。
     *
     * @param columnLabel 报错里那一栏的中文名，与配置页上那个控件的标签一致
     */
    private static void assertNoExtReference(String ruleCode, String columnLabel, Set<String> paths) {
        if (!paths.isEmpty()) {
            throw exception(REVIEW_RULE_REFERENCES_EXT_JSON, ruleCode, columnLabel,
                    String.join("、", paths));
        }
    }

    /**
     * {@code expr} 里的每一个点号路径：要么是 {@code p.<已有的键>}，要么是词表里<b>算得出来</b>的事实
     */
    private void validateExprReferences(String ruleCode, String expr, Map<String, Object> params) {
        for (String path : QlzgRuleExprPaths.pathsOf(expr)) {
            if (QlzgReviewFactRoots.EXPR_PARAMS_ROOT.equals(QlzgRuleFactKeys.rootOf(path))) {
                String key = path.substring(QlzgReviewFactRoots.EXPR_PARAMS_ROOT.length() + 1);
                if (!params.containsKey(key)) {
                    throw exception(REVIEW_RULE_EXPR_PARAM_MISSING, ruleCode, key);
                }
                continue;
            }
            QlzgRuleFactKeys.Fact fact = QlzgRuleFactKeys.of(path);
            if (fact == null) {
                throw exception(REVIEW_RULE_FACT_UNKNOWN, ruleCode, path);
            }
            if (!fact.available()) {
                throw exception(REVIEW_RULE_FACT_UNAVAILABLE, ruleCode, path, fact.note());
            }
        }
    }

    /**
     * 模板里 {@code ${...}} 的名字：口径与 {@link #validateExprReferences} 相同，
     * 但认不出来时报 {@code REVIEW_RULE_TEMPLATE_PLACEHOLDER_UNKNOWN}
     *
     * <p>🔴 两个码不通用，因为<b>后果不同</b>：expr 里写错一个事实名，
     * 求值时 aviator 抛异常 → 那一条判成 error → 整次运行 FAILED，
     * 是一次<b>响的</b>失败；而模板里写错，{@code renderTemplate} 对查不到的占位符
     * <b>原样留着</b>（脚本 07 处置 6），于是评估师在命中提示上读到
     * 「建筑面积 ${x} 与本机构口径不符」—— 判定早就给出结论了，
     * 一次都不报错，只有那句文案是坏的。
     */
    private void validateTemplatePlaceholders(String ruleCode, String columnLabel,
                                              List<String> placeholders, Map<String, Object> params) {
        for (String name : placeholders) {
            if (QlzgReviewFactRoots.EXPR_PARAMS_ROOT.equals(QlzgRuleFactKeys.rootOf(name))) {
                String key = name.substring(QlzgReviewFactRoots.EXPR_PARAMS_ROOT.length() + 1);
                if (params.containsKey(key)) {
                    continue;
                }
            } else {
                QlzgRuleFactKeys.Fact fact = QlzgRuleFactKeys.of(name);
                if (fact != null && fact.available()) {
                    continue;
                }
                if (fact != null) {
                    throw exception(REVIEW_RULE_FACT_UNAVAILABLE, ruleCode, name, fact.note());
                }
            }
            throw exception(REVIEW_RULE_TEMPLATE_PLACEHOLDER_UNKNOWN, ruleCode, columnLabel, name);
        }
    }

    /**
     * 那两个由 <b>Java</b>（而不是 expr）读参数的事实，它们的词表必须<b>非空</b>
     *
     * <p>🔴 判据是 {@link QlzgRuleExprParams#phrases}，与运行期是同一份。
     * 这里必须<b>提前</b>判：运行期它抛出来的 {@code IllegalArgumentException}
     * 会被 {@code QlzgRuleRunner} 接成一条 error 行，于是「机构建了一条词表为空的规则」
     * 的后果是<b>这个机构每一份报告都定不了稿</b>，而配置页上那条规则显示校验通过。
     */
    private void validateJavaReadParams(String ruleCode, Set<String> neededFacts,
                                        Map<String, Object> params) {
        requirePhrases(ruleCode, neededFacts, params,
                QlzgRuleFacts.KEY_DETERMINATION_REASON_BAN_ONLY, QlzgRuleFacts.PARAM_BAN_PHRASES);
        requirePhrases(ruleCode, neededFacts, params,
                QlzgRuleFacts.KEY_S02_CONTAINS_COMPOUND_PURPOSE, QlzgRuleFacts.PARAM_COMPOUND_PHRASES);
    }

    private void requirePhrases(String ruleCode, Set<String> neededFacts, Map<String, Object> params,
                                String factKey, String paramKey) {
        if (!neededFacts.contains(factKey)) {
            return;
        }
        try {
            QlzgRuleExprParams.phrases(params, paramKey);
        } catch (IllegalArgumentException e) {
            throw exception(REVIEW_RULE_EXPR_PARAM_NOT_PHRASES, ruleCode, factKey, paramKey,
                    StrUtil.maxLength(String.valueOf(params.get(paramKey)), VALUE_PREVIEW_LENGTH));
        }
    }

    /**
     * 三个枚举列的<b>严格</b>解析：逐值比对 {@code values()}，认不出就抛，绝不回落
     *
     * <p>🔴 不用 {@code of(...)} 的理由见类注释第二段
     *
     * @param columnLabel 报错里那一栏的中文名（「严重度」/「判定目标」），
     *                    不给列名的话用户拿到的是「severity 不是合法取值」，
     *                    而配置页上那个控件的标签是中文
     */
    private static <E extends Enum<E>> E strictEnum(String ruleCode, String columnLabel, String value,
                                                    E[] values, Function<E, String> codeOf) {
        for (E candidate : values) {
            if (codeOf.apply(candidate).equals(value)) {
                return candidate;
            }
        }
        List<String> allowed = new ArrayList<>(values.length);
        for (E candidate : values) {
            allowed.add(codeOf.apply(candidate));
        }
        throw exception(REVIEW_RULE_ENUM_VALUE_UNKNOWN, ruleCode, columnLabel, value,
                String.join(" / ", allowed));
    }

    /**
     * 法域：机构自建规则<b>只能</b>是 {@code ORG_INTERNAL}
     *
     * <p>🔴 留空即 {@code ORG_INTERNAL}（那是本 Service 唯一写得进去的值），
     * 非空则必须<b>逐字</b>等于它。其余五个法域一律拒，理由写在
     * {@code REVIEW_RULE_LAW_DOMAIN_FORCED} 上：法域是《资产评估法》那把六级梯子，
     * 一条机构私规标成 {@code LAW} 等于让它在 30 年档案里宣称自己有法律授权。
     *
     * <p>⚠️ 顺带解决一个将来的坑：{@link QlzgLawDomainEnum#requiresExternalClause()}
     * 对非 {@code ORG_INTERNAL} 一律返回 true，I19 的 G-04 会据此把
     * 「{@code clause_ref} 在 {@code qlzg_standard_clause} 里查不到」的规则判成孤儿删掉。
     * 机构自建的规则本来就填不出一个能查到的外部条款。
     */
    private static QlzgLawDomainEnum resolveLawDomain(String submitted) {
        if (StrUtil.isBlank(submitted)
                || QlzgLawDomainEnum.ORG_INTERNAL.getDomain().equals(submitted.trim())) {
            return QlzgLawDomainEnum.ORG_INTERNAL;
        }
        throw exception(REVIEW_RULE_LAW_DOMAIN_FORCED, submitted.trim());
    }

    private void assertRuleCodeShape(String ruleCode) {
        if (!RULE_CODE.matcher(ruleCode).matches()) {
            throw exception(REVIEW_RULE_CODE_INVALID, ruleCode);
        }
    }

    /**
     * 查重：<b>跨全部租户、含软删</b>
     *
     * <p>🔴 两个维度都不能少，理由见
     * {@link QlzgReviewRuleMapper#selectByRuleCodeIncludingDeleted} 的注释
     */
    private void assertRuleCodeFree(String ruleCode) {
        if (qlzgReviewRuleMapper.selectByRuleCodeIncludingDeleted(ruleCode) != null) {
            throw exception(REVIEW_RULE_CODE_DUPLICATE, ruleCode);
        }
    }

    // ==================== 读与装配 ====================

    private QlzgReviewRuleDO requireVisibleRule(Long id) {
        QlzgReviewRuleDO rule = id == null ? null
                : qlzgReviewRuleMapper.selectVisibleById(requiredTenantId(), id);
        if (rule == null) {
            // ⚠️ 这里只有 id 可用（那一行查不出来，就拿不到 rule_code），
            //    所以槽里填的是主键。读起来是「复核规则「12」不存在」——
            //    不如给规则码好认，但比一句「不存在」多一个能拿去查库的线索
            throw exception(REVIEW_RULE_NOT_EXISTS, String.valueOf(id));
        }
        return rule;
    }

    /**
     * 把请求里那几列<b>原样</b>搬进 DO —— 都是可空文本列，没有需要校验的形状
     *
     * <p>⚠️ 单独拆一个方法只为让 {@link #createRule} 与「插入」那段读起来是一件事。
     * 🔴 刻意<b>不</b>用 {@code BeanUtils.toBean(reqVO, DO.class)}：
     * VO 上有 {@code id}（修改用），拷过去之后 MP 会拿它当主键插入 ——
     * 于是「POST /create 带一个已存在的 id」就成了整行覆盖别人那条规则，
     * 而那条路径的权限串只是 {@code create}（{@code QlzgClientServiceImpl} 上记着同一次事故）
     */
    private static void fillMutableColumns(QlzgReviewRuleDO rule, QlzgReviewRuleSaveReqVO reqVO) {
        rule.setRuleName(reqVO.getRuleName());
        rule.setDescription(reqVO.getDescription());
        rule.setClauseRef(reqVO.getClauseRef());
        rule.setExpr(reqVO.getExpr());
        rule.setExprParams(reqVO.getExprParams());
        rule.setMessageTemplate(reqVO.getMessageTemplate());
        rule.setSuggestionTemplate(reqVO.getSuggestionTemplate());
    }

    /**
     * DO → RespVO，<b>逐列显式</b>装配
     *
     * <p>🔴 {@code exprParams} 原样交出去（不解析成 Map 再序列化），
     * 理由写在 {@link QlzgReviewRuleRespVO} 的类注释上：
     * 解析再序列化会丢键序、会把 {@code 0.20} 重排成 {@code 0.2}，
     * 于是「打开表单 → 什么都不改 → 保存」会变成一次<b>假的</b>内容变更，
     * 而 {@code rule_set_version} 是内容指纹，它会如实响应那次变更 ——
     * 档案里于是多出一个谁也没做过的规则改动点
     */
    private QlzgReviewRuleRespVO toRespVO(QlzgReviewRuleDO rule) {
        QlzgReviewRuleRespVO vo = new QlzgReviewRuleRespVO();
        vo.setId(rule.getId());
        vo.setRuleCode(rule.getRuleCode());
        vo.setRuleName(rule.getRuleName());
        vo.setDescription(rule.getDescription());
        QlzgLawDomainEnum lawDomain = rule.lawDomain();
        vo.setLawDomain(lawDomain.getDomain());
        vo.setLawDomainName(lawDomain.getDescription());
        vo.setSeverityCeiling(lawDomain.maxSeverity().getSeverity());
        vo.setClauseRef(rule.getClauseRef());
        QlzgRuleSeverityEnum severity = rule.severity();
        // ⚠️ severity() 在空列上返回 null（NOT NULL 列读出空 = 数据被写坏了）。
        //    读侧【不】回落一个档位：回落 BLOCK 会在配置页上凭空多出一道拦人的闸，
        //    回落 INFO 会把一条本该拦人的规则显示成提示 —— 原样给 null，
        //    界面上那一格是空的，看得出这一行坏了
        vo.setSeverity(severity == null ? null : severity.getSeverity());
        vo.setSeverityName(severity == null ? null : severity.getDescription());
        vo.setExpr(rule.getExpr());
        vo.setExprParams(rule.getExprParams());
        QlzgRuleTargetKindEnum targetKind = rule.targetKind();
        vo.setTargetKind(targetKind.getKind());
        vo.setTargetKindName(targetKind.getDescription());
        vo.setMessageTemplate(rule.getMessageTemplate());
        vo.setSuggestionTemplate(rule.getSuggestionTemplate());
        vo.setEnabled(rule.getEnabled());
        vo.setReferencedFacts(referencedFactsOf(rule));
        vo.setSort(rule.getSort());
        vo.setPlatform(rule.platformPreset());
        vo.setCreateTime(rule.getCreateTime());
        return vo;
    }

    /**
     * 这一条规则引用到的<b>事实</b>名（不含 {@code p.*} 那些阈值）
     *
     * <p>🔴 剔掉 {@code p.*} 是因为它交给界面做的是一件很具体的事：
     * 拿这些名字去「可用事实」那张表里查 {@code available}，
     * 于是配置页能回答「这 20 条为什么是灰的」。
     * 而 {@code p.maxDays} 不在那张表里 —— 混进去的话界面上会出现一批查不到的名字，
     * 用户会以为词表不全
     */
    private static List<String> referencedFactsOf(QlzgReviewRuleDO rule) {
        List<String> out = new ArrayList<>();
        for (String name : QlzgRuleExprPaths.neededFactsOf(
                rule.getExpr(), rule.getMessageTemplate(), rule.getSuggestionTemplate())) {
            if (!QlzgReviewFactRoots.EXPR_PARAMS_ROOT.equals(QlzgRuleFactKeys.rootOf(name))) {
                out.add(name);
            }
        }
        return out;
    }

    private static Long requiredTenantId() {
        // 🔴 一律从登录上下文取，绝不来自请求参数：
        //    ?tenantId=0 就成了「用全平台的规则判我这份报告」，
        //    而 ORG_INTERNAL 域的规则是机构内部制度（QlzgReviewRuleMapper 类注释第二条）
        return TenantContextHolder.getRequiredTenantId();
    }

}
