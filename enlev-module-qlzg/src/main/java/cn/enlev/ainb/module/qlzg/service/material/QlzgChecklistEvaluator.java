package cn.enlev.ainb.module.qlzg.service.material;

import cn.hutool.core.util.StrUtil;
import cn.enlev.ainb.module.qlzg.service.category.QlzgMaterialChecklistItem;
import cn.enlev.ainb.module.qlzg.service.category.QlzgMaterialChecklistItem.RequiredCondition;
import lombok.Data;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 缺件检测（§11.1.4 → R17）的<b>求值器</b> —— 清单项条件与已到份数之间唯一的一段判定代码
 *
 * <h3>🔴 为什么单独一个类，而且刻意不碰数据库</h3>
 * 与 {@code QlzgSubjectAttrsProcessor} 是同一条纪律。这段逻辑有三处「错了不报错、
 * 只是让 R17 判错」的地方：
 * <ul>
 *   <li>{@code required} 是<b>多态</b>的（布尔 / {@code IF_STATUTORY} / {@code IF_<字段>_EQ_<值>}），
 *       少求值一步的表现是「一个非法定项目永远缺一份专项审计报告，
 *       而评估师在界面上找不到任何地方能上传它」—— 他会以为是系统坏了；</li>
 *   <li>{@code min_count} 让「缺件」<b>不是</b>纯粹的集合差，
 *       {@code SURVEY_PHOTO} 传了 2 张、清单要求 4 张时仍然是缺件；</li>
 *   <li>{@code FIELD_EQ} 在多标的项目下要按「<b>任一</b>标的命中即必备」求值 ——
 *       一个项目同时有出让地和划拨地时，土地出让合同是必备的。</li>
 * </ul>
 * 做成无状态的纯函数，换来的是这三条都能在<b>不起 Spring、不连库</b>的情况下测到边界。
 * 塞在 {@code QlzgMaterialServiceImpl} 里的话，每测一个边界都要拉一套 {@code BaseDbUnitTest}，
 * 而这类测试的实际结果是「只测了 happy path」。
 *
 * <h3>🔴 求值放在这里，不放在品类 Service</h3>
 * {@code QlzgCategoryService#getMaterialChecklist} 返回的是<b>原始清单</b>（含多态条件），
 * 因为求值需要项目与标的事实，而那会让品类 Service 反过来依赖项目与标的 ——
 * 品类是被依赖方，反向依赖就成了环。它的接口注释里已经把这条分工写死了。
 *
 * <h3>⚠️ 清单里出现重复 {@code item_code} 时，本类<b>不合并</b></h3>
 * 会在结果里出现两行同码的缺件。这是刻意的：品类是平台预置数据（脚本 06 灌，
 * 改它要发版），重复的项码是<b>灌数据的错</b>，静默合并等于替它把错藏起来 ——
 * 而藏起来之后，两行的 {@code min_count} 谁生效就变成了读代码的人才知道的事。
 *
 * <p>⚠️ 生产路径上重复项码<b>到不了这里</b>：
 * {@code QlzgCategoryServiceImpl#parseMaterialChecklist} 会先抛 {@code CATEGORY_SCHEMA_INVALID}。
 * 本类仍然不合并，是因为它是个 public 的纯函数 ——
 * 将来任何绕过品类 Service 的调用方（比如 I5 读一份还没入库的草稿 schema）
 * 拿到的应该是「错就让它显形」，而不是「已经被上游校验过了所以这里可以偷懒」。
 *
 * @author 走进新时代
 */
@Component
public class QlzgChecklistEvaluator {

    /**
     * 求缺件清单与三个计数
     *
     * @param checklist        品类的原始必备资料清单（{@code qlzg_category.material_checklist}）
     * @param statutory        项目是否法定评估（{@code qlzg_project.is_statutory}）
     * @param subjectAttrs     项目下<b>全部</b>标的的 {@code attrs}，用于求值 {@code FIELD_EQ}
     * @param presentCounts    已到的 {@code checklist_item_code -> 份数}，
     *                         取自 {@code QlzgMaterialMapper#selectChecklistItemCountMap}
     * @return 求值结果，恒不为 null；缺件列表齐备时为空。顺序跟着 {@code checklist} 走，便于前端直接渲染
     */
    public Evaluation evaluate(List<QlzgMaterialChecklistItem> checklist,
                               boolean statutory,
                               Collection<Map<String, Object>> subjectAttrs,
                               Map<String, Long> presentCounts) {
        Evaluation evaluation = new Evaluation();
        if (checklist == null || checklist.isEmpty()) {
            return evaluation;
        }
        // 🔴 属性值只在「清单里真的出现了 FIELD_EQ 条件」时才收集一次。
        //    住宅品类的清单里可能一个 FIELD_EQ 都没有，那就不该白白遍历几十个标的的 attrs
        Map<String, Set<String>> attrValues = null;
        List<MissingItem> result = new ArrayList<>();
        int requiredItemCount = 0;
        for (QlzgMaterialChecklistItem item : checklist) {
            RequiredCondition condition = item.parseRequired();
            if (condition.getKind() == RequiredCondition.Kind.FIELD_EQ && attrValues == null) {
                attrValues = collectAttrValues(subjectAttrs);
            }
            if (!isRequired(condition, statutory, attrValues)) {
                continue;
            }
            requiredItemCount++;
            int requiredCount = item.effectiveMinCount();
            long present = presentCount(presentCounts, item.getItemCode());
            if (present >= requiredCount) {
                continue;
            }
            MissingItem missing = new MissingItem();
            missing.setItemCode(item.getItemCode());
            missing.setName(StrUtil.blankToDefault(item.getName(), item.getItemCode()));
            missing.setLawBasis(item.getLawBasis());
            missing.setRequiredCount(requiredCount);
            missing.setPresentCount(present);
            missing.setMissingCount(requiredCount - present);
            result.add(missing);
        }
        evaluation.setRequiredItemCount(requiredItemCount);
        evaluation.setMissingItems(result);
        return evaluation;
    }

    /**
     * 求值一个条件
     *
     * <p>🔴 {@code FIELD_EQ} 按「任一标的命中即必备」：多标的项目里，
     * 一个项目同时有出让地和划拨地时土地出让合同是必备的。
     * 按「全部标的命中」求值的话，那种项目会永远不缺这一项 ——
     * 而 R17 判过、报告出去、客户拿到一份没有土地出让合同作依据的评估结论。
     */
    private boolean isRequired(RequiredCondition condition, boolean statutory,
                               Map<String, Set<String>> attrValues) {
        return switch (condition.getKind()) {
            case NEVER -> false;
            case ALWAYS -> true;
            case IF_STATUTORY -> statutory;
            case FIELD_EQ -> attrValues != null
                    && attrValues.getOrDefault(condition.getField(), Set.of()).contains(condition.getValue());
        };
    }

    /**
     * 把全部标的的 {@code attrs} 摊平成 {@code 字段名 -> 该字段出现过的所有值}
     *
     * <p>🔴 摊平成一个<b>值集合</b>而不是「最后一个标的的值」：多标的时后者会让结果
     * 取决于 {@code sort} 的排序，而排序是可以被用户改的 ——
     * 改一下标的顺序就改变了缺件清单，这种事没有任何报错。
     */
    private Map<String, Set<String>> collectAttrValues(Collection<Map<String, Object>> subjectAttrs) {
        Map<String, Set<String>> result = new LinkedHashMap<>();
        if (subjectAttrs == null) {
            return result;
        }
        for (Map<String, Object> attrs : subjectAttrs) {
            if (attrs == null) {
                continue;
            }
            attrs.forEach((key, value) -> {
                Set<String> values = new HashSet<>();
                flatten(value, values);
                if (!values.isEmpty()) {
                    // 🔴 键名统一转小写：RequiredCondition.field 已经是小写，
                    //    而 attrs 的键来自 param_schema（约定 snake_case 小写），
                    //    两边不统一的话「大小写写错一个字母」的表现是这一项永远不必备
                    result.computeIfAbsent(StrUtil.lowerFirst(StrUtil.emptyToDefault(key, "")).toLowerCase(),
                            k -> new HashSet<>()).addAll(values);
                }
            });
        }
        return result;
    }

    /**
     * 把一个属性值摊成可比较的字符串集合
     *
     * <p>🔴 要处理多选（{@code List}）：{@code usage} 这类属性在
     * {@code QlzgParamTypeEnum#MULTI_SELECT} 下存的是数组，
     * 只比对整个数组的表现是「选了『商业』+『办公』的标的，
     * 条件 {@code IF_USAGE_EQ_商业} 判不中」—— 而单个选中时又是命中的，
     * 这种「有时对有时不对」最难查。
     *
     * <p>🔴 数字按 {@code BigDecimal.toPlainString()} 比：{@code attrs} 里的数在
     * {@code QlzgSubjectAttrsProcessor} 归一化后是 {@code BigDecimal}，
     * 而从 JSON 反序列化回来也可能是 {@code Double}。
     * 直接 {@code String.valueOf(3.0)} 得到 {@code "3.0"}，与清单里写的 {@code "3"} 不相等。
     */
    private void flatten(Object value, Set<String> out) {
        if (value == null) {
            return;
        }
        if (value instanceof Collection<?> collection) {
            collection.forEach(element -> flatten(element, out));
            return;
        }
        if (value instanceof Object[] array) {
            for (Object element : array) {
                flatten(element, out);
            }
            return;
        }
        if (value instanceof BigDecimal decimal) {
            out.add(decimal.stripTrailingZeros().toPlainString());
            return;
        }
        if (value instanceof Number number) {
            out.add(new BigDecimal(number.toString()).stripTrailingZeros().toPlainString());
            return;
        }
        String text = value.toString().trim();
        if (!text.isEmpty()) {
            out.add(text);
        }
    }

    private long presentCount(Map<String, Long> presentCounts, String itemCode) {
        if (presentCounts == null || itemCode == null) {
            return 0L;
        }
        Long count = presentCounts.get(itemCode);
        return count != null ? count : 0L;
    }

    /**
     * 一次求值的结果：缺件列表 + 「应有几项」
     *
     * <h3>🔴 「已到项数」是<b>减</b>出来的，不是数出来的</h3>
     * 刻意不在 {@link #evaluate} 里再维护一个 {@code arrivedItemCount} 计数器。
     * 多一个计数器就多一处「两个计数对不上」的状态，而这里对不上的原因很具体：
     * {@code min_count} 让一项可以<b>既到了、又不够</b> ——
     * {@code SURVEY_PHOTO} 要求 4 张、传了 2 张，按「{@code presentCount > 0} 即已到」数
     * 它算已到，而它同时也在缺件列表里，于是「应有 12、已到 4、缺 9」——
     * 三个数加起来不等于 12，而前端正是把它们并排渲染在缺件面板的标题上。
     * 减法得到的那个数按定义就是「<b>完全</b>满足的项数」，
     * {@code requiredItemCount = arrivedItemCount + missingItems.size()} 恒成立，
     * 不需要任何代码去维护它。
     *
     * <p>⚠️ 因此「已到」在缺件面板上的含义是「这一项不用再管了」，
     * 而不是「这一项收到过东西」。后者要逐份看 {@code presentCount}，
     * 那是资料列表的事，不是缺件检测的事。
     */
    @Data
    public static class Evaluation {

        /**
         * 条件成立的清单项数（「应有几项」）
         *
         * <p>🔴 只数<b>条件成立</b>的：{@code required = false}、
         * 或 {@code IF_STATUTORY} 而本项目非法定、或 {@code IF_<字段>_EQ_<值>} 没有任何标的命中的项
         * <b>不计入</b>。清单原文有 15 项、其中 3 项对本项目不成立时，这里返回 12 ——
         * 返回 15 会让「缺 9 项」看起来像「缺 12 项里的一半」，
         * 而评估师据此判断的是「还差多少能出稿」。
         */
        private int requiredItemCount;

        /** 缺件列表，齐备时为空列表（不为 null）。顺序跟着清单走 */
        private List<MissingItem> missingItems = List.of();

        /**
         * 已<b>完全</b>满足的项数 = {@code requiredItemCount - missingItems.size()}
         *
         * <p>🔴 见类注释：这个数是减出来的，所以它与另两个数<b>不可能</b>对不上。
         */
        public int getArrivedItemCount() {
            return requiredItemCount - (missingItems != null ? missingItems.size() : 0);
        }
    }

    /**
     * 一条缺件
     */
    @Data
    public static class MissingItem {

        /** 清单项码，如 {@code SURVEY_PHOTO} */
        private String itemCode;

        /** 显示名，如「查勘照片」。🔴 清单里没写名字时回落成项码，不留空 */
        private String name;

        /**
         * 法规依据，如「GB/T 50291」
         *
         * <p>🔴 缺件提示必须带上它：R17 的处置不是阻断出稿，而是<b>强制披露</b>
         * 到「估价的假设和限制条件」段（GB/T 50291 报告四性：
         * 「对难以确定的事项应予以说明，并描述其对估价结果可能产生的影响」）。
         * 评估师要判断「这一项到底该不该补、还是披露一下就能出」，依据就是这一列。
         */
        private String lawBasis;

        /** 要求的份数（{@code min_count}，缺省 1） */
        private int requiredCount;

        /** 已到的份数 */
        private long presentCount;

        /** 还差几份 = {@code requiredCount - presentCount}，恒 &gt; 0 */
        private long missingCount;
    }

}
