package cn.enlev.ainb.module.qlzg.service.category;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectIndexDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.category.QlzgCategoryMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRecallLayerOpEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgScoreTierOpEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.*;

/**
 * 评估品类 Service 实现
 *
 * <h3>🔴 刻意不做解析结果缓存</h3>
 * 品类的五要素是 JSON 大字段，一次立项要解析好几遍，缓存看着很自然。
 * 但本仓刚踩过这个坑：{@code GrantDecisionService#resourceChainCache}
 * 是<b>进程级、无 TTL</b> 的缓存，改了资源的 {@code path} 之后必须重启后端才生效，
 * 而「等一下就好」的直觉会让人以为改没生效、去反复保存，越改越乱（AGENTS.md 里记着这条）。
 * 品类一年改不了几次，解析成本是几十微秒，
 * 换来的是「改完脚本重跑就立刻是新的」这个不需要解释的行为。
 * 真要加缓存，也必须带 TTL 并且能被「重跑脚本」这个动作显式失效。
 *
 * <h3>🔴 解析即自检，坏 schema 在读的时候就炸</h3>
 * 见 {@link #getParamSchemaItems}。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgCategoryServiceImpl implements QlzgCategoryService {

    /**
     * {@code qlzg_subject_index.attr_value_num} 是 {@code decimal(24, 8)}
     *
     * <p>🔴 这个 8 不是随便取的：品类 schema 里声明的 {@code scale} 超过它，
     * 写进投影时 MySQL 会<b>静默</b>四舍五入到 8 位（DECIMAL 的小数截断只给 warning，
     * 严格模式下也不报错），于是 {@code attrs} 里存的是一个数、投影里是另一个数，
     * 而 R01–R48 只读投影。表现是「界面上明明是这个值，规则判的是另一个」，
     * 与 R06 存在的意义（防「算得对、抄错了」）是同一类事故。
     */
    private static final int INDEX_NUM_MAX_SCALE = QlzgSubjectIndexDO.ATTR_VALUE_NUM_MAX_SCALE;

    /**
     * {@code qlzg_subject_index.attr_key} 的列宽
     *
     * <p>🔴 两个上限都从 {@link QlzgSubjectIndexDO} 取，不在这里写字面量：
     * 它们的<b>唯一事实源是 DDL</b>。写两遍的话，改了列宽只改一处，
     * 于是校验放过了一个投影存不下的 key，报错落在 INSERT 上 ——
     * 而 "Data too long for column 'attr_key'" 那句话里既没有品类码也没有 key 名。
     */
    private static final int ATTR_KEY_MAX_LENGTH = QlzgSubjectIndexDO.ATTR_KEY_MAX_LENGTH;

    @Resource
    private QlzgCategoryMapper categoryMapper;

    @Override
    public List<QlzgCategoryDO> getVisibleCategoryList(boolean onlyEnabled) {
        return categoryMapper.selectVisibleList(TenantContextHolder.getRequiredTenantId(), onlyEnabled);
    }

    @Override
    public Map<String, List<QlzgCategoryDO>> groupVisibleByCaseKind(boolean onlyEnabled) {
        // 🔴 TreeMap 而不是 LinkedHashMap：键序就是 case_kind 的字典序，
        //    于是两个调用方都不必再自己排一次。「下拉里的顺序每次都不一样」
        //    是用户会当成 bug 报上来的那种事，而它取决于品类表的 parent_code / id 排序
        Map<String, List<QlzgCategoryDO>> grouped = new TreeMap<>();
        for (QlzgCategoryDO category : getVisibleCategoryList(onlyEnabled)) {
            String kind = StrUtil.trimToNull(category.getCaseKind());
            if (kind == null) {
                continue;
            }
            grouped.computeIfAbsent(kind, key -> new ArrayList<>()).add(category);
        }
        return grouped;
    }

    @Override
    public String describeCaseKind(String caseKind) {
        String kind = StrUtil.trimToNull(caseKind);
        if (kind == null) {
            return caseKind;
        }
        List<QlzgCategoryDO> sharing = groupVisibleByCaseKind(true).get(kind);
        if (sharing == null || sharing.isEmpty()) {
            return caseKind;
        }
        List<String> names = new ArrayList<>(sharing.size());
        for (QlzgCategoryDO category : sharing) {
            names.add(category.getCategoryName());
        }
        return String.join("、", names);
    }

    @Override
    public QlzgCategoryDO getVisibleCategory(String categoryCode) {
        QlzgCategoryDO category = categoryMapper.selectVisibleByCode(
                TenantContextHolder.getRequiredTenantId(), categoryCode);
        if (category == null) {
            // 🔴 报「不存在」而不是「无权访问」：品类码是全局唯一的裸 varchar，
            //    跨租户看不到别人的品类这件事不需要暴露给调用方，
            //    而暴露「存在但你看不见」等于把品类清单变成了可枚举的信息
            throw exception(CATEGORY_NOT_EXISTS, categoryCode);
        }
        return category;
    }

    @Override
    public QlzgCategoryDO validateCategoryUsable(String categoryCode) {
        QlzgCategoryDO category = getVisibleCategory(categoryCode);
        if (!QlzgCategoryDO.STATUS_ENABLE.equals(category.getStatus())) {
            throw exception(CATEGORY_DISABLED, categoryCode);
        }
        return category;
    }

    @Override
    public List<QlzgParamSchemaItem> getParamSchemaItems(String categoryCode, QlzgParamScopeEnum scope) {
        QlzgCategoryDO category = getVisibleCategory(categoryCode);
        List<QlzgParamSchemaItem> items = parseParamSchema(category);
        if (scope == null) {
            return items;
        }
        List<QlzgParamSchemaItem> filtered = new ArrayList<>(items.size());
        for (QlzgParamSchemaItem item : items) {
            if (scope == item.scopeEnum()) {
                filtered.add(item);
            }
        }
        return filtered;
    }

    @Override
    public QlzgSectionSchema getSectionSchema(String categoryCode) {
        QlzgCategoryDO category = getVisibleCategory(categoryCode);
        String json = category.getSectionSchema();
        if (json == null || json.isBlank()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "section_schema");
        }
        QlzgSectionSchema schema;
        try {
            schema = QlzgSectionSchema.parseJson(json);
        } catch (Exception ex) {
            // 🔴 IllegalArgumentException（缺 nodes、节点缺 code）与 Jackson 的解析异常
            //    都落到这里：对改品类的人来说它们是同一件事 —— 「这棵树读不出来」
            log.warn("[getSectionSchema][品类({}) 的 section_schema 读不出来]", categoryCode, ex);
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                    "section_schema（" + ex.getMessage() + "）");
        }
        if (schema.nodes().isEmpty()) {
            // 🔴 一棵空树在结构上是合法的，而它建出来的报告一节正文都没有 ——
            //    渲染照出、Word 照排，客户拿到的是一份只有封面的技术报告
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "section_schema（nodes 为空）");
        }
        return schema;
    }

    @Override
    public List<QlzgMaterialChecklistItem> getMaterialChecklist(String categoryCode) {
        QlzgCategoryDO category = getVisibleCategory(categoryCode);
        return parseMaterialChecklist(category);
    }

    @Override
    public QlzgMethodCodes getMethodCodes(String categoryCode) {
        QlzgCategoryDO category = getVisibleCategory(categoryCode);
        String json = category.getMethodCodes();
        if (json == null || json.isBlank()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "method_codes");
        }
        QlzgMethodCodes methodCodes;
        try {
            methodCodes = JsonUtils.parseObject(json, QlzgMethodCodes.class);
        } catch (Exception ex) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "method_codes");
        }
        if (methodCodes == null || methodCodes.getAllowed() == null || methodCodes.getAllowed().isEmpty()) {
            // 🔴 allowed 为空不是「随便选」，是「这个品类一种方法都不能用」。
            //    当成「随便选」的话 I3 会让评估师选到一个品类根本不支持的方法，
            //    然后在跑测算时才炸，而那时他已经填完了一整张参数表
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "method_codes.allowed");
        }
        return methodCodes;
    }

    @Override
    public List<String> getStandardCodes(String categoryCode) {
        QlzgCategoryDO category = getVisibleCategory(categoryCode);
        String json = category.getStandardCodes();
        if (json == null || json.isBlank()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "standard_codes");
        }
        List<String> codes;
        try {
            codes = JsonUtils.parseArray(json, String.class);
        } catch (Exception ex) {
            log.warn("[getStandardCodes][品类({}) 的 standard_codes 不是合法 JSON]", categoryCode, ex);
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "standard_codes");
        }
        if (codes == null || codes.isEmpty()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "standard_codes");
        }
        return codes;
    }

    @Override
    public List<QlzgCaseRecallLayer> getCaseRecallLayers(String categoryCode) {
        QlzgCategoryDO category = getVisibleCategory(categoryCode);
        String json = category.getCaseRecallLayers();
        if (json == null || json.isBlank()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "case_recall_layers");
        }
        List<QlzgCaseRecallLayer> layers;
        try {
            layers = JsonUtils.parseArray(json, QlzgCaseRecallLayer.class);
        } catch (Exception ex) {
            log.warn("[getCaseRecallLayers][品类({}) 的 case_recall_layers 不是合法 JSON]", categoryCode, ex);
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "case_recall_layers");
        }
        if (layers == null || layers.isEmpty()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "case_recall_layers");
        }
        for (QlzgCaseRecallLayer layer : layers) {
            validateRecallLayer(categoryCode, layer);
        }
        // 🔴 按 layer 升序：JSON 数组的顺序是「脚本作者当时怎么敲的」，
        //    而层号是 §11.2.1 定义的口径。两者不一致时以层号为准 ——
        //    否则在数组中间插一层，后面所有层的「第 N 层」都会跟着漂，
        //    而 recall_layer_hits 里存的正是这些层号，30 年后对不上号
        layers.sort(Comparator.comparing(QlzgCaseRecallLayer::getLayer,
                Comparator.nullsLast(Comparator.naturalOrder())));
        return layers;
    }

    @Override
    public QlzgCaseScoreWeights getCaseScoreWeights(String categoryCode) {
        QlzgCategoryDO category = getVisibleCategory(categoryCode);
        String json = category.getCaseScoreWeights();
        if (json == null || json.isBlank()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "case_score_weights");
        }
        QlzgCaseScoreWeights weights;
        try {
            weights = JsonUtils.parseObject(json, QlzgCaseScoreWeights.class);
        } catch (Exception ex) {
            log.warn("[getCaseScoreWeights][品类({}) 的 case_score_weights 不是合法 JSON]", categoryCode, ex);
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "case_score_weights");
        }
        if (weights == null || weights.getItems() == null || weights.getItems().isEmpty()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "case_score_weights.items");
        }
        validateDeterminism(categoryCode, weights);
        Set<String> codes = new HashSet<>(weights.getItems().size() * 2);
        for (QlzgCaseScoreWeights.Item item : weights.getItems()) {
            validateScoreItem(categoryCode, item, codes);
        }
        return weights;
    }

    // ==================== 解析与自检 ====================

    /**
     * 解析 {@code param_schema}，并做 schema 自检
     *
     * <p>🔴 自检的十条，每一条都对应一种「不报错但结果错」的形状：
     * <ol>
     *   <li>{@code key} 非空 —— 空 key 的项在 {@code attrs} 里对不上任何字段，等于白声明</li>
     *   <li>{@code key} 不重复 —— 重复时后一项覆盖前一项，而 JSON 数组的顺序决定了谁覆盖谁，
     *       于是「改一下 schema 里两项的顺序」会改变校验行为</li>
     *   <li>{@code type} 是已知值 —— 未知类型走不进任何分支，属性会被静默放过</li>
     *   <li>{@code scope} 是已知值 —— 同上，而且 {@code indexed} 只对 SUBJECT_ATTR 有意义，
     *       scope 认不出来就没法判断这一项该不该投影</li>
     *   <li>{@code ENUM} 必须有 {@code options} —— 空的 options 会让任何取值都不合法，
     *       表现是「这个下拉框一个都选不了」，而用户会以为是前端坏了</li>
     *   <li>{@code scale} 非负 —— 负 scale 在 {@code BigDecimal.setScale} 下是按十位取整，
     *       100 会变成 1E+2，而它写进 DECIMAL 列又是另一个数</li>
     *   <li>{@code scale} ≤ 8（仅投影项）—— 见 {@link #INDEX_NUM_MAX_SCALE}</li>
     *   <li>{@code rounding} 是合法的 {@link RoundingMode} 名 —— 认不出来的舍入模式
     *       如果回退成默认值，就等于「schema 声明了但没用」，而声明是给人看的承诺</li>
     *   <li>{@code GEO} 不得 {@code indexed=true} —— 投影表存不下一个点，
     *       见 {@link QlzgParamTypeEnum#GEO}</li>
     *   <li>因素项（脚本 36 那 53 项）的三条 —— 分组码认识、有 {@code chain_param_key}、
     *       有 {@code factor_sort}，见 {@link #validateFactorItem}</li>
     * </ol>
     *
     * <p>⚠️ 第 3 / 4 条与「{@code indexed=true} 出现在非 SUBJECT_ATTR 项上」的处理不同：
     * 后者<b>刻意不报错</b>，只是忽略 —— 它是一个没有对应行为的冗余键，
     * 报错会让一个无害的手误把整个品类变成不可用，代价远大于放过它。
     */
    private List<QlzgParamSchemaItem> parseParamSchema(QlzgCategoryDO category) {
        String categoryCode = category.getCategoryCode();
        String json = category.getParamSchema();
        if (json == null || json.isBlank()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "param_schema");
        }
        List<QlzgParamSchemaItem> items;
        try {
            items = JsonUtils.parseArray(json, QlzgParamSchemaItem.class);
        } catch (Exception ex) {
            log.warn("[parseParamSchema][品类({}) 的 param_schema 不是合法 JSON]", categoryCode, ex);
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "param_schema");
        }
        if (items == null || items.isEmpty()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "param_schema");
        }

        Set<String> keys = new HashSet<>(items.size() * 2);
        for (QlzgParamSchemaItem item : items) {
            String key = item.getKey();
            if (key == null || key.isBlank()) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "param_schema（有一项缺 key）");
            }
            if (!keys.add(key)) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "param_schema（key「" + key + "」重复）");
            }
            // 🔴 64 是 qlzg_subject_index.attr_key 的列宽。超了不会在解析时报错，
            //    而是在保存标的时炸出一条 "Data too long for column 'attr_key'" ——
            //    那句话里既没有品类码也没有 key 名，而真正要改的是脚本 06
            if (key.length() > ATTR_KEY_MAX_LENGTH) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                        "param_schema（key「" + key + "」超过 " + ATTR_KEY_MAX_LENGTH
                                + " 个字符，投影列 qlzg_subject_index.attr_key 存不下）");
            }
            if (item.getLabel() == null || item.getLabel().isBlank()) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "param_schema（" + key + " 缺 label）");
            }
            QlzgParamTypeEnum type = item.typeEnum();
            if (type == null) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                        "param_schema（" + key + " 的 type「" + item.getType() + "」不认识）");
            }
            QlzgParamScopeEnum scope = item.scopeEnum();
            if (scope == null) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                        "param_schema（" + key + " 的 scope「" + item.getScope() + "」不认识）");
            }
            if (type == QlzgParamTypeEnum.ENUM
                    && (item.getOptions() == null || item.getOptions().isEmpty())) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                        "param_schema（枚举 " + key + " 缺 options）");
            }
            if (item.getScale() != null) {
                if (item.getScale() < 0) {
                    throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                            "param_schema（" + key + " 的 scale 不能为负）");
                }
                if (scope == QlzgParamScopeEnum.SUBJECT_ATTR && item.projectsIntoIndex()
                        && item.getScale() > INDEX_NUM_MAX_SCALE) {
                    throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                            "param_schema（" + key + " 的 scale=" + item.getScale()
                                    + " 超过投影列上限 " + INDEX_NUM_MAX_SCALE + "）");
                }
            }
            if (item.getRounding() != null && !item.getRounding().isBlank()) {
                try {
                    RoundingMode.valueOf(item.getRounding());
                } catch (IllegalArgumentException ex) {
                    throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                            "param_schema（" + key + " 的 rounding「" + item.getRounding() + "」不认识）");
                }
            }
            if (!type.isProjectable() && scope == QlzgParamScopeEnum.SUBJECT_ATTR && item.projectsIntoIndex()) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                        "param_schema（" + key + " 是 " + type.getType() + " 类型，不能进投影）");
            }
            validateRange(categoryCode, key, item);
            validateFactorItem(categoryCode, key, item);
        }
        return items;
    }

    /**
     * 因素项（脚本 36 那 53 项）的三条自检
     *
     * <p>🔴 判据一律挂在 {@code factorItem()} 上，也就是「声明了 {@code factor_group}」——
     * 非因素项<b>一条都不校</b>：{@code chain_param_key} / {@code factor_sort} 对它们是
     * 没有对应行为的冗余键，报错会让一个无害的手误把整个品类变成不可用
     * （与上面 {@code indexed} 出现在非 SUBJECT_ATTR 项上那条同一处置口径）。
     *
     * <p>三条各自的失效方向，<b>没有一条会自己报错</b>：
     * <ol>
     *   <li><b>分组码不认识</b> —— 渲染方拿不到 {@code label}，
     *       于是要么把内部标识 {@code LOCATION_POSITON} 印进一份法定报告，
     *       要么整组因素没有小标题。两种都不报错，而这张表要归档 30 年。
     *       🔴 也不要在渲染方退化成「认不出来就印 code」—— 那样这道闸是唯一防线。</li>
     *   <li><b>缺 {@code chain_param_key}</b> —— 聚合器按它归组，
     *       拿不到就归到 {@code null} 键下、打一条 WARN 跳过。
     *       于是评估师在录入页填的那一格系数<b>不进任何类别合计</b>，
     *       而纸上的因素表照印它。那条 WARN 说的是「已跳过」，
     *       没人会把它读成「这个因素的修正没算进去」。</li>
     *   <li><b>缺 {@code factor_sort}</b> —— 渲染方按它排序，聚合器<b>不看它</b>。
     *       两边分叉的形状是「纸上印 52 行、类别合计按 53 项算」，
     *       而合计那个数是 {@code Σc_f − (n_k − 1) × 100}，
     *       少一项就少扣一个 100 —— 合计<b>偏 100</b>，修正系数偏约 1%，全程无异常。</li>
     * </ol>
     */
    private void validateFactorItem(String categoryCode, String key, QlzgParamSchemaItem item) {
        if (!item.factorItem()) {
            return;
        }
        if (item.factorGroupEnum() == null) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                    "param_schema（因素项 " + key + " 的 factor_group「" + item.getFactorGroup()
                            + "」不认识，取值见 QlzgFactorGroupEnum）");
        }
        if (StrUtil.isBlank(item.getChainParamKey())) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                    "param_schema（因素项 " + key + " 缺 chain_param_key —— "
                            + "聚合器按它归组，缺了它的系数不进任何类别合计，而纸上的因素表照印这一行）");
        }
        if (item.getFactorSort() == null) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                    "param_schema（因素项 " + key + " 缺 factor_sort —— "
                            + "渲染按它排序而聚合不看它，缺了会造成「纸上少一行、合计多算一项」）");
        }
    }

    /**
     * {@code range.min > range.max} 的话，任何取值都不合法 —— 与「ENUM 缺 options」同一种形状：
     * 界面上一个能填的框，填什么都说不合法，而报错里看不出是品类定义的问题
     */
    private void validateRange(String categoryCode, String key, QlzgParamSchemaItem item) {
        QlzgParamSchemaItem.Range range = item.getRange();
        if (range == null) {
            return;
        }
        BigDecimal min = range.getMin();
        BigDecimal max = range.getMax();
        if (min != null && max != null && min.compareTo(max) > 0) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                    "param_schema（" + key + " 的 range.min > range.max）");
        }
    }

    /**
     * 一层召回的自检
     *
     * <p>🔴 只有两条，而这两条<b>都不校验层号</b>：层号重复或跳号在实现上无害
     * （它只进 {@code recall_layer_hits} 这个给人看的数组），
     * 报错会让一个手误把整个品类的召回变成不可用。
     * 层号缺失时 {@code QlzgCaseScorer#recallLayerHits} 用数组位置 + 1 兜底。
     */
    private void validateRecallLayer(String categoryCode, QlzgCaseRecallLayer layer) {
        String field = layer.getField();
        if (field == null || field.isBlank()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                    "case_recall_layers（有一层缺 field）");
        }
        QlzgRecallLayerOpEnum op = layer.opEnum();
        if (op == null) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                    "case_recall_layers（" + field + " 的 op「" + layer.getOp() + "」不认识）");
        }
        // 🔴 软层缺阈值 = 那一层永远不生效，而<b>不报错</b>：
        //    读到 null → 比较恒假 → 面积窗 / 时点窗 / 距离窗静默失效，
        //    召回照样返回一批案例、打分照样给出一个看着合理的名次，
        //    只是候选集里混进了不可比的案例。这是本方法存在的全部理由
        String thresholdKey = op.getThresholdKey();
        if (thresholdKey != null) {
            BigDecimal threshold = layer.threshold();
            if (threshold == null) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                        "case_recall_layers（" + field + " 用的是 " + op.getOp() + "，缺阈值 "
                                + thresholdKey + "；缺了它这一层永远不生效，而召回不会报错）");
            }
            if (threshold.signum() < 0) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                        "case_recall_layers（" + field + " 的 " + thresholdKey + " 不能为负）");
            }
        }
    }

    /**
     * {@code determinism} 块的自检
     *
     * <p>🔴 这一块<b>不是装饰</b>：它是 JSON 对引擎的承诺，而引擎只有一种实现
     * （{@code BigDecimal} 累加 / 按数组顺序遍历 / 不引入随机数）。
     * 声明与实现不符时，错的是<b>声明</b> —— 而放着不管的话，
     * 下一个人会照着声明去改实现（「配置说要 double，那我把 BigDecimal 换掉」），
     * 于是 D5「同输入两次跑结果一致」这条验收项被一份配置文件废掉。
     *
     * <p>⚠️ 缺这一块<b>不报错</b>：脚本 06 之外的品类（机构自建的）可能没写，
     * 而引擎的行为不由它决定，缺了也不会有任何行为差异。
     */
    private void validateDeterminism(String categoryCode, QlzgCaseScoreWeights weights) {
        Map<String, Object> determinism = weights.getDeterminism();
        if (determinism == null || determinism.isEmpty()) {
            return;
        }
        Object numberType = determinism.get(QlzgCaseScoreWeights.DETERMINISM_NUMBER_TYPE);
        if (numberType != null && !QlzgCaseScoreWeights.NUMBER_TYPE_BIG_DECIMAL.equals(String.valueOf(numberType))) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                    "case_score_weights.determinism.number_type（写的是「" + numberType
                            + "」，而打分器只用 BigDecimal 累加；改成别的值不会改变行为，只会让配置说谎）");
        }
        Object iterationOrder = determinism.get(QlzgCaseScoreWeights.DETERMINISM_ITERATION_ORDER);
        if (iterationOrder != null
                && !QlzgCaseScoreWeights.ITERATION_ORDER_ARRAY.equals(String.valueOf(iterationOrder))) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                    "case_score_weights.determinism.iteration_order（写的是「" + iterationOrder
                            + "」，而打分器按 items 数组顺序遍历；改成别的值不会改变行为，只会让配置说谎）");
        }
        Object random = determinism.get(QlzgCaseScoreWeights.DETERMINISM_RANDOM);
        if (random != null && !"false".equals(String.valueOf(random))) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                    "case_score_weights.determinism.random（写的是「" + random
                            + "」，而打分器不引入随机数：同分名次由「成交日期降序 + 案例编号升序」决定）");
        }
    }

    /**
     * 一项打分的自检
     *
     * <p>🔴 五条里有三条是<b>纯配置形状</b>的错误，它们的共同点是
     * 「引擎照跑、不报错、名次看着也合理，只是每一条案例都同样少拿分」——
     * 这类错误无法从召回结果里看出来，只能从配置里看出来，所以必须在解析时拦下：
     * <ol>
     *   <li>{@code when} 认不出 → 那一档永远不命中，而后面更宽的档会接住它，
     *       表现是「90 天内的案例只拿了 12 分」；</li>
     *   <li>{@code LE_*} 档的阈值不严格递增 → 把 365 排到 90 前面，
     *       <b>所有</b>案例都只拿 +5，名次完全不变，只有得分率的分子变小；</li>
     *   <li>{@code ELSE} 不在末尾 → 兜底档恒命中，排在它后面的判据永远轮不到。</li>
     * </ol>
     *
     * <p>⚠️ 刻意<b>不校验</b> {@code field} 是不是一个已知的事实键：
     * 事实键的全集在 {@code QlzgCaseRecallFacts}（{@code service.caseinfo}），
     * 品类 Service 是被依赖方，反向依赖就成了包环。
     * 那一条校验落在 {@code QlzgCaseRecallServiceImpl} —— 它两边都看得见。
     */
    private void validateScoreItem(String categoryCode, QlzgCaseScoreWeights.Item item, Set<String> codes) {
        String code = item.getCode();
        if (code == null || code.isBlank()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "case_score_weights（有一项缺 code）");
        }
        if (!codes.add(code)) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                    "case_score_weights（项码「" + code + "」重复：逐项明细按 code 认项，重复就分不清哪一行是哪一项）");
        }
        if (item.getLabel() == null || item.getLabel().isBlank()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                    "case_score_weights（" + code + " 缺 label：召回卡片上显示的是 label，不是项码）");
        }
        if (item.getField() == null || item.getField().isBlank()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                    "case_score_weights（" + code + " 缺 field：打分器不知道读哪个事实）");
        }
        List<QlzgCaseScoreWeights.Tier> tiers = item.getTiers();
        if (tiers == null || tiers.isEmpty()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                    "case_score_weights（" + code + " 一个档位都没有）");
        }
        Set<QlzgScoreTierOpEnum> families = new LinkedHashSet<>(tiers.size());
        BigDecimal previousLimit = null;
        for (int index = 0; index < tiers.size(); index++) {
            QlzgCaseScoreWeights.Tier tier = tiers.get(index);
            QlzgScoreTierOpEnum when = tier.whenEnum();
            if (when == null) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                        "case_score_weights（" + code + " 的第 " + (index + 1) + " 档 when「"
                                + tier.getWhen() + "」不认识）");
            }
            if (tier.getScore() == null || tier.getScore().signum() < 0) {
                // 🔴 负分不是「扣分项」：§11.2.4 全表没有负档，
                //    而 Item#maxScore() 是从 ZERO 起取最大，负档会让
                //    「这一项的最高分」算成 0 —— 分母漏了一项，得分率虚高
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                        "case_score_weights（" + code + " 的第 " + (index + 1) + " 档 score 缺失或为负）");
            }
            if (when == QlzgScoreTierOpEnum.ELSE) {
                if (index != tiers.size() - 1) {
                    throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                            "case_score_weights（" + code + " 的兜底档 ELSE 排在第 " + (index + 1)
                                    + " 位：它恒命中，排在前面会让后面的判据永远轮不到）");
                }
                continue;
            }
            families.add(when);
            if (families.size() > 1) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                        "case_score_weights（" + code + " 的档位混用了两族判据 " + families
                                + "：打分器只求值第一族，另一族的档位永远轮不到）");
            }
            BigDecimal limit = tier.numberValue();
            boolean numeric = when == QlzgScoreTierOpEnum.LE_DAYS
                    || when == QlzgScoreTierOpEnum.LE_RATIO
                    || when == QlzgScoreTierOpEnum.LE_METERS;
            if (numeric && limit == null) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                        "case_score_weights（" + code + " 的第 " + (index + 1) + " 档是 " + when.getOp()
                                + "，但 value 不是数）");
            }
            if (numeric) {
                if (limit.signum() < 0) {
                    throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                            "case_score_weights（" + code + " 的第 " + (index + 1) + " 档 value 为负，"
                                    + "而天数 / 比例 / 米数都是非负数，这一档永远不会命中）");
                }
                if (previousLimit != null && limit.compareTo(previousLimit) <= 0) {
                    throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                            "case_score_weights（" + code + " 的 " + when.getOp()
                                    + " 档阈值必须严格递增，第 " + (index + 1) + " 档的 " + limit.toPlainString()
                                    + " 不比前一档的 " + previousLimit.toPlainString()
                                    + " 大：档必须从严到宽排，否则更宽的那一档会把严档吃掉）");
                }
                previousLimit = limit;
            }
        }
    }

    /**
     * 解析 {@code material_checklist}
     *
     * <p>🔴 解析时就调用一次 {@link QlzgMaterialChecklistItem#parseRequired()}：
     * {@code required} 是多态的（布尔 / {@code IF_STATUTORY} / {@code IF_<FIELD>_EQ_<VALUE>}），
     * 写错的条件串在缺件检测跑到那一行时才会暴露，
     * 而那时它抛的是一个 {@code IllegalStateException}、被全局异常处理器变成「系统异常」，
     * 看不出是哪个品类的哪一项。放到这里，报错能带上品类码与项码。
     */
    private List<QlzgMaterialChecklistItem> parseMaterialChecklist(QlzgCategoryDO category) {
        String categoryCode = category.getCategoryCode();
        String json = category.getMaterialChecklist();
        if (json == null || json.isBlank()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "material_checklist");
        }
        List<QlzgMaterialChecklistItem> items;
        try {
            items = JsonUtils.parseArray(json, QlzgMaterialChecklistItem.class);
        } catch (Exception ex) {
            log.warn("[parseMaterialChecklist][品类({}) 的 material_checklist 不是合法 JSON]", categoryCode, ex);
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "material_checklist");
        }
        if (items == null || items.isEmpty()) {
            throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "material_checklist");
        }
        Set<String> itemCodes = new HashSet<>(items.size() * 2);
        for (QlzgMaterialChecklistItem item : items) {
            String itemCode = item.getItemCode();
            if (itemCode == null || itemCode.isBlank()) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, "material_checklist（有一项缺 item_code）");
            }
            if (!itemCodes.add(itemCode)) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode,
                        "material_checklist（item_code「" + itemCode + "」重复）");
            }
            try {
                item.parseRequired();
            } catch (IllegalStateException ex) {
                throw exception(CATEGORY_SCHEMA_INVALID, categoryCode, ex.getMessage());
            }
        }
        return items;
    }

}
