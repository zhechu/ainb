package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.module.qlzg.enums.QlzgMappingBoundByEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholder;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholderScanner;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 设计器第 ② 步的<b>自动映射</b> —— §11.17.3 第 ① 条（准确率 ≥ 90%，且每条可单独撤销）
 *
 * <h3>🔴 五条绑定规则的<b>顺序</b>就是它们的优先级，改顺序就是改语义</h3>
 * <ol>
 * <li><b>保留已有</b>：映射表里已经有这一条就<b>原样留着</b>（只刷新符号）；
 *     🔴 这一条<b>同时覆盖「已绑定」和「解绑并填了原因」两种人的决定</b>，
 *     见 {@code suggestOne} 里第 ②-b 段的注释；</li>
 * <li><b>平台结构件</b>：{@code sections} / {@code case_table} / {@code seal_image} 这类，
 *     它们<b>不参与</b>字段映射但必须在表里占一行；</li>
 * <li><b>键同名</b>：{@code {{building_area}}} → {@code building_area}；</li>
 * <li>🔴 <b>中文名同名</b>：{@code {{建筑面积}}} → {@code building_area}；</li>
 * <li><b>名字相似</b>：编辑距离 ≤ {@link #SIMILAR_MAX_DISTANCE}，<b>不自动确认</b>。</li>
 * </ol>
 *
 * <h3>🔴🔴 第 ④ 条不是锦上添花，它是那个 90% 的<b>唯一</b>来源</h3>
 * 评估师在自己的 Word 里写的是<b>中文</b>占位符（他不知道 {@code field_key} 是英文，
 * 也不该知道 —— §11.17.1 说得很清楚，平台不管他的版式，他也不管平台的字典）。
 * 少了这一条，一份真实中文模板的自动映射率是 <b>0%</b>，
 * 而 §11.17.3 要求 ≥ 90%。那个数字只有在「平台认得中文名」时才可能达到。
 *
 * <h3>🔴 第 ⑤ 条为什么<b>不</b>自动确认</h3>
 * 见 {@link QlzgMappingBoundByEnum#AUTO_SIMILAR} 的类注释：绑错到一个<b>存在</b>的字段，
 * 下游三道闸一个都抓不到（字段存在 → 闸 B① 过；有值 → 闸 B③ 过；格式合法 → R13–R30 过），
 * 于是「把套内面积绑到建筑面积上」这件事会一路走到委托方手里。
 * 🔴 但候选<b>要预先填进去</b>：那把「从 42 个字段里挑一个」变成「看一眼点对不对」，
 * 而这正是 D15 那个 2 小时预算能不能守住的差别
 *
 * @author 走进新时代
 */
public final class QlzgTemplateAutoMapper {

    /**
     * 🔴 编辑距离上限。<b>刻意是 3 而不是更大</b>：
     * {@code building_area}（13 字符）与 {@code build_area} 差 1，
     * 与 {@code land_area} 差 5 —— 而后者是<b>另一个真实存在的字段</b>。
     * 阈值放到 5 的话，候选清单里会同时出现三四个都说得通的字段，
     * 评估师随手点第一个，那比不给候选更坏
     */
    public static final int SIMILAR_MAX_DISTANCE = 3;

    public static final int SIMILAR_MAX_CANDIDATES = 3;

    private QlzgTemplateAutoMapper() {
    }

    /**
     * 一条建议 —— 设计器映射面板的<b>一行</b>
     *
     * @param placeholder  占位符原文（含花括号与符号）
     * @param sign         语法符号
     * @param name         占位符名
     * @param location     首次出现的位置（{@code 正文第 12 段} / {@code 页眉} / …）
     * @param occurrences  🔴 出现次数。四十页里出现 3 次的字段，改一次绑定要生效 3 处，
     *                     面板上不显示这个数的话评估师会以为只改了一处
     * @param fieldKey     建议绑到的键；未映射时为 {@code null}
     * @param boundBy      怎么绑上的
     * @param confirmed    🔴 是否已确认。仅 {@code AUTO_SIMILAR} 为 {@code false}
     * @param candidates   备选键（按相似度升序，最多 {@link #SIMILAR_MAX_CANDIDATES} 个）。
     *                     🔴 未映射的也要给：那是「从 42 个里挑」与「看一眼点对不对」的差别
     * @param unmappedReason 🔴 未映射的原因（§11.17.3 第 ② 条：未映射不禁止发布，但必须填一句为什么）。
     *                     它<b>必须</b>在本记录里而不是只存在 VO 上：重新解析一次就要把它
     *                     原样带回来，否则评估师填过的那句话会被一次上传冲掉，
     *                     而闸 B 随即把它判成「未映射且没填原因」—— 他会认为平台在跟他作对
     * @param rendererVisible poi-tl 认不认；{@code false} 就是会原样印出来
     * @param diagnostics  认不出来时的原因
     * @param suggestion   建议改成的写法（含花括号），改不了时为 {@code null}
     */
    public record Suggestion(String placeholder, String sign, String name, String location,
                             int occurrences, String fieldKey, QlzgMappingBoundByEnum boundBy,
                             boolean confirmed, List<String> candidates, String unmappedReason,
                             boolean rendererVisible, List<String> diagnostics, String suggestion) {
    }

    /**
     * @param mapping 要落库的那一份（{@link Suggestion} 里给人看的字段不在里面）
     * @param suggestions 面板要显示的行，按<b>文档顺序</b>（{@code ScanResult#distinct()} 的顺序）
     */
    public record AutoMapResult(QlzgFieldMapping mapping, List<Suggestion> suggestions) {

        /**
         * 🔴 「自动映射率」那个数字的<b>分子</b>：平台<b>不需要人再做决定</b>就绑对的行数
         *
         * <p>判据是 {@code boundBy != null && confirmed}，而<b>不是</b>「{@code fieldKey} 非空」。
         * 两者的差别正好是 {@code AUTO_SIMILAR} 那一档：它<b>预填</b>了一个最像的键、
         * 但 {@code confirmed = false}，评估师仍然要看一眼点对不对 ——
         * 把它算进「自动映射」的话，§11.17.3 第 ① 条那个 ≥ 90% 的数字会<b>虚高</b>，
         * 而 D15 第 ⑤ 条验收时评估师数的是「我到底还要点几下」。
         *
         * <p>🔴 结构件（{@code STRUCTURAL}）<b>算</b>：它们的 {@code confirmed} 恒为 {@code true}，
         * 而它们确实是平台自己认出来的、评估师一处都不用碰。
         * 「结构件算不算一条」这个口径因此<b>只在后端定一次</b> ——
         * 前端自己数的话就会有两份口径，见 {@code QlzgTemplateDesignResult.Parse} 的注释
         */
        public int autoMappedCount() {
            int count = 0;
            for (Suggestion item : suggestions) {
                if (item.boundBy() != null && item.confirmed()
                        && item.fieldKey() != null && !item.fieldKey().isBlank()) {
                    count++;
                }
            }
            return count;
        }
    }

    /**
     * 跑一遍自动映射
     *
     * @param scan          扫描结果
     * @param paramSchema   品类 {@code param_schema}
     * @param sectionSchema 品类章节树，可空
     * @param existing      🔴 已有的映射，可空。<b>非空时它的每一条都优先于自动判定</b> ——
     *                      评估师改了 Word 重新上传一次，40 条手工绑定不能因此全丢，
     *                      而丢掉的表现是「我刚绑好的又变回未映射了」，
     *                      他会认为平台在跟他作对，然后不再用这个设计器
     */
    public static AutoMapResult map(QlzgPlaceholderScanner.ScanResult scan,
                                    List<QlzgParamSchemaItem> paramSchema,
                                    QlzgSectionSchema sectionSchema,
                                    QlzgFieldMapping existing) {
        Map<String, List<QlzgPlaceholder>> grouped = scan.bySource();
        Map<String, QlzgParamSchemaItem> byKey = indexByKey(paramSchema);
        Map<String, QlzgParamSchemaItem> byLabel = indexByLabel(paramSchema);
        List<String> sectionFieldKeys = sectionSchema == null
                ? List.of() : sectionSchema.declaredFieldKeys();
        QlzgFieldMapping previous = existing == null ? QlzgFieldMapping.empty() : existing;

        QlzgFieldMapping mapping = QlzgFieldMapping.empty();
        List<Suggestion> suggestions = new ArrayList<>();
        for (QlzgPlaceholder placeholder : scan.distinct()) {
            // 🔴 区块收尾不成行：{{/sections}} 不是一个要绑字段的东西，
            //    把它列进面板的话评估师会去给它找字段，而它根本没有字段可找
            if ("/".equals(placeholder.sign())) {
                continue;
            }
            List<QlzgPlaceholder> hits = grouped.getOrDefault(placeholder.source(), List.of());
            Suggestion item = suggestOne(placeholder, hits.size(), byKey, byLabel,
                    sectionFieldKeys, previous.entryOf(placeholder.source()));
            suggestions.add(item);
            QlzgFieldMapping.Entry entry = QlzgFieldMapping.of(item.placeholder(), item.sign(),
                    item.fieldKey(), item.boundBy(), item.confirmed());
            entry.setUnmappedReason(item.unmappedReason());
            mapping.put(entry);
        }
        return new AutoMapResult(mapping, suggestions);
    }

    private static Suggestion suggestOne(QlzgPlaceholder placeholder, int occurrences,
                                         Map<String, QlzgParamSchemaItem> byKey,
                                         Map<String, QlzgParamSchemaItem> byLabel,
                                         List<String> sectionFieldKeys,
                                         QlzgFieldMapping.Entry existing) {
        String source = placeholder.source();
        String sign = placeholder.sign();
        String name = placeholder.name();

        // ① 已有的映射优先，只刷新符号（符号来自本次扫描，是事实；绑定是人的决定，不该被覆盖）
        if (existing != null && existing.isMapped()) {
            QlzgMappingBoundByEnum boundBy = existing.boundByEnum();
            boolean confirmed = boundBy == null || !boundBy.needsConfirmation()
                    || existing.isConfirmed();
            return new Suggestion(source, sign, name, placeholder.location(), occurrences,
                    existing.getFieldKey(), boundBy == null
                            ? QlzgMappingBoundByEnum.MANUAL : boundBy,
                    confirmed, List.of(), null, placeholder.rendererVisible(),
                    placeholder.diagnostics(), placeholder.suggestion());
        }
        // 已有映射但没绑字段：原因要留着，否则重新解析一次就把他填过的那句话冲掉了
        String keptReason = existing == null ? null : existing.getUnmappedReason();

        // ② 平台结构件
        if (QlzgTemplateModelKeys.isStructural(name)) {
            return new Suggestion(source, sign, name, placeholder.location(), occurrences,
                    name, QlzgMappingBoundByEnum.STRUCTURAL, true, List.of(), null,
                    placeholder.rendererVisible(), placeholder.diagnostics(),
                    placeholder.suggestion());
        }
        // 🔴 ②-b 已有映射、没绑字段、但【填了原因】：这是评估师点过「解绑」的决定，
        //    和第 ① 条保住的那个绑定是同一种东西 —— 第 ① 条自己写的理由是
        //    「绑定是人的决定，不该被覆盖」，那句话对解绑一样成立。
        //    少了这一条，他在面板上点「解绑 + 填一句为什么」，saveMapping 里的 applyEdits
        //    确实把字段键摘掉了，紧接着 remap 又跑一遍自动映射，第 ③ 条看见
        //    {{total_price}} 与 param_schema 的键同名 → 原样绑回去，全程在【同一次请求】里。
        //    面板显示「已保存」，闸 B 也没有任何一条发现 —— 而这一处本来就该由委托方另行提供
        if (existing != null && !existing.isMapped() && keptReason != null
                && !keptReason.isBlank()) {
            return unmapped(placeholder, occurrences, keptReason,
                    candidates(name, byKey, byLabel, sectionFieldKeys));
        }
        // 🔴 认不出来的占位符不再猜绑定：它在渲染器眼里根本不存在，
        //    给它绑上字段会让面板显示「已绑定」，而纸上照旧印着原文 ——
        //    那是比「未绑定」更坏的状态，因为它看起来是好的
        if (!placeholder.rendererVisible()) {
            return unmapped(placeholder, occurrences, keptReason,
                    candidates(name, byKey, byLabel, sectionFieldKeys));
        }
        // ③ 键同名
        if (byKey.containsKey(name)) {
            return bound(placeholder, occurrences, name, QlzgMappingBoundByEnum.AUTO_KEY, true);
        }
        if (sectionFieldKeys.contains(name)) {
            return bound(placeholder, occurrences, name, QlzgMappingBoundByEnum.AUTO_KEY, true);
        }
        // ④ 中文名同名 —— 那个 90% 的唯一来源，见类注释
        QlzgParamSchemaItem byChinese = byLabel.get(name);
        if (byChinese != null) {
            return bound(placeholder, occurrences, byChinese.getKey(),
                    QlzgMappingBoundByEnum.AUTO_LABEL, true);
        }
        // ⑤ 名字相似：预填最像的那一个，但【不】确认
        List<String> similar = candidates(name, byKey, byLabel, sectionFieldKeys);
        if (!similar.isEmpty()) {
            return new Suggestion(source, sign, name, placeholder.location(), occurrences,
                    similar.get(0), QlzgMappingBoundByEnum.AUTO_SIMILAR, false, similar, null,
                    true, placeholder.diagnostics(), placeholder.suggestion());
        }
        return unmapped(placeholder, occurrences, keptReason, List.of());
    }

    private static Suggestion bound(QlzgPlaceholder placeholder, int occurrences, String fieldKey,
                                    QlzgMappingBoundByEnum boundBy, boolean confirmed) {
        return new Suggestion(placeholder.source(), placeholder.sign(), placeholder.name(),
                placeholder.location(), occurrences, fieldKey, boundBy, confirmed, List.of(), null,
                placeholder.rendererVisible(), placeholder.diagnostics(), placeholder.suggestion());
    }

    /**
     * 🔴 未映射的那一行<b>把上一次填过的原因原样带回来</b>，见 {@link Suggestion#unmappedReason()}
     */
    private static Suggestion unmapped(QlzgPlaceholder placeholder, int occurrences,
                                       String keptReason, List<String> candidates) {
        return new Suggestion(placeholder.source(), placeholder.sign(), placeholder.name(),
                placeholder.location(), occurrences, null, null, false, candidates, keptReason,
                placeholder.rendererVisible(), placeholder.diagnostics(), placeholder.suggestion());
    }

    /**
     * 按相似度给候选，最多 {@link #SIMILAR_MAX_CANDIDATES} 个
     *
     * <p>🔴 键与中文名<b>都参与</b>比较，取两者里更近的那个距离：
     * 评估师写 {@code {{建筑面}}}（少打一个字）时，
     * 与键 {@code building_area} 的距离是 12，与中文名「建筑面积」的距离是 1 ——
     * 只按键比的话这一条永远进不了候选，而他明明只差一个字
     */
    public static List<String> candidates(String name,
                                          Map<String, QlzgParamSchemaItem> byKey,
                                          Map<String, QlzgParamSchemaItem> byLabel,
                                          List<String> sectionFieldKeys) {
        if (name == null || name.isBlank()) {
            return List.of();
        }
        Map<String, Integer> distances = new LinkedHashMap<>();
        for (Map.Entry<String, QlzgParamSchemaItem> entry : byKey.entrySet()) {
            int distance = Math.min(levenshtein(name, entry.getKey()),
                    levenshtein(name, labelOf(entry.getValue(), entry.getKey())));
            distances.merge(entry.getKey(), distance, Math::min);
        }
        for (Map.Entry<String, QlzgParamSchemaItem> entry : byLabel.entrySet()) {
            String key = entry.getValue().getKey();
            if (key == null) {
                continue;
            }
            distances.merge(key, levenshtein(name, entry.getKey()), Math::min);
        }
        for (String key : sectionFieldKeys) {
            distances.merge(key, levenshtein(name, key), Math::min);
        }
        return distances.entrySet().stream()
                .filter(entry -> entry.getValue() <= SIMILAR_MAX_DISTANCE)
                // 🔴 同距离时按键名字典序：候选清单的顺序必须【确定】，
                //    而 HashMap 的遍历顺序在不同 JVM 上会变 ——
                //    评估师今天点的「第一个候选」与明天点的不是同一个字段，
                //    那比不给候选更坏
                .sorted(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue)
                        .thenComparing(Map.Entry::getKey))
                .limit(SIMILAR_MAX_CANDIDATES)
                .map(Map.Entry::getKey)
                .toList();
    }

    private static Map<String, QlzgParamSchemaItem> indexByKey(List<QlzgParamSchemaItem> items) {
        Map<String, QlzgParamSchemaItem> index = new LinkedHashMap<>();
        if (items != null) {
            for (QlzgParamSchemaItem item : items) {
                if (item.getKey() != null && !item.getKey().isBlank()) {
                    index.putIfAbsent(item.getKey(), item);
                }
            }
        }
        return index;
    }

    /**
     * 🔴 中文名的索引。同名标签冲突时<b>留第一个</b>：
     * 一个品类的 {@code param_schema} 里出现两个「建筑面积」是品类定义的缺陷，
     * 而在这里抛异常的话，表现是「模板解析打不开」——
     * 那句话对评估师没有任何可行动性
     */
    private static Map<String, QlzgParamSchemaItem> indexByLabel(List<QlzgParamSchemaItem> items) {
        Map<String, QlzgParamSchemaItem> index = new LinkedHashMap<>();
        if (items != null) {
            for (QlzgParamSchemaItem item : items) {
                if (item.getKey() != null && item.getLabel() != null && !item.getLabel().isBlank()) {
                    index.putIfAbsent(item.getLabel(), item);
                }
            }
        }
        return index;
    }

    private static String labelOf(QlzgParamSchemaItem item, String fallback) {
        return item == null || item.getLabel() == null || item.getLabel().isBlank()
                ? fallback : item.getLabel();
    }

    /**
     * 编辑距离（Levenshtein），迭代式
     *
     * <p>🔴 用一维滚动数组而不是二维表：词表有 42 项，
     * 一份模板有几十个占位符，二维表在这个量级上是几十万次分配 ——
     * 而解析是评估师<b>每上传一次就跑一次</b>的
     */
    public static int levenshtein(String left, String right) {
        if (left == null) {
            left = "";
        }
        if (right == null) {
            right = "";
        }
        if (left.equals(right)) {
            return 0;
        }
        int[] previous = new int[right.length() + 1];
        int[] current = new int[right.length() + 1];
        for (int j = 0; j <= right.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= left.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= right.length(); j++) {
                int cost = left.charAt(i - 1) == right.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1),
                        previous[j - 1] + cost);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[right.length()];
    }

}
