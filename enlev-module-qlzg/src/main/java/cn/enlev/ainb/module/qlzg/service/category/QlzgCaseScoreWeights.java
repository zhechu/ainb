package cn.enlev.ainb.module.qlzg.service.category;

import cn.enlev.ainb.module.qlzg.enums.QlzgScoreTierOpEnum;
import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * {@code qlzg_category.case_score_weights} 的形状（§11.2.4 确定性打分）
 *
 * <h3>🔴 {@link #totalMax} 刻意<b>不被打分器读取</b></h3>
 * 总分上限是 {@code items[].tiers[].score} 的<b>派生值</b>（每一项取它各档里的最高分，再求和）。
 * 存一份派生值就等于给它一次漂移的机会，而它漂了<b>不报错</b>：
 * 库里住宅抵押品类现在写着 {@code total_max = 165}，而十二项逐档求和是 <b>158</b> ——
 * 差了 7 分，没有任何一处会失败，只有前端那个「得分率 120/165 = 72.7%」是错的
 * （正确是 75.9%）。脚本 12 把这个数改对，但打分器仍然<b>自己算</b>，
 * 因为「改对了」只在没人再改的前提下成立。
 *
 * <p>🔴 顺带一条给 I3 / I5 的硬约定：<b>不要拿 {@code score / totalMax} 建任何闸</b>。
 * 一条普通的人工录入案例<b>拿不满</b>这个分母：{@code IS_VERIFIED}(+10) 恒不命中
 * （手动录入的案例恒为未核实，见 {@code QlzgCaseSaveReqVO} 的类注释），
 * {@code SOURCE_QUALITY}(+8) 也恒不命中（{@code MANUAL} 刻意不在那一档里）。
 * 所以「得分率 ≥ 80% 才允许选用」这类判据会把<b>每一条</b>手动录入的案例挡掉，
 * 而 §11.2.2 的三屏通道存在的意义就是让评估师能录案例。
 * 分母只用于展示，且展示时要说明它是「声明上限」而不是「可达上限」。
 *
 * <h3>🔴 {@link #determinism} 是被<b>校验</b>的，不是装饰</h3>
 * 打分器<b>只有</b>一种实现：{@code BigDecimal} 累加、按 {@code items} 的数组顺序遍历、
 * 不引入随机数。所以一份声明了别的口径的 JSON 是<b>在替引擎撒谎</b>，
 * 解析时直接报 {@code CATEGORY_SCHEMA_INVALID}。
 * 这一条校验的价值不在于拦住谁 —— 在于它让「这三条是承诺」这件事
 * 从注释里搬进了会失败的代码里。
 *
 * @author 走进新时代
 */
@Data
public class QlzgCaseScoreWeights {

    /** {@link #determinism} 的三个键与其唯一合法取值 */
    public static final String DETERMINISM_NUMBER_TYPE = "number_type";
    public static final String DETERMINISM_ITERATION_ORDER = "iteration_order";
    public static final String DETERMINISM_RANDOM = "random";
    public static final String NUMBER_TYPE_BIG_DECIMAL = "BIG_DECIMAL";
    public static final String ITERATION_ORDER_ARRAY = "ARRAY_ORDER";

    /**
     * 声明的总分上限。🔴 不被读取，见类注释
     */
    @JsonAlias("total_max")
    private BigDecimal totalMax;

    /**
     * 🔴 打分项，<b>有序</b>。顺序同时决定两件事：累加顺序（确定性）与
     * {@code score_detail} 里逐项明细的展示顺序
     */
    private List<Item> items;

    /**
     * 确定性纪律的三条声明，见类注释
     */
    private Map<String, Object> determinism;

    /**
     * 一项打分（§11.2.4 表里的一行）
     */
    @Data
    public static class Item {

        /** 项码，如 {@code SAME_COMMUNITY}。🔴 进 {@code score_detail}，是逐项明细的主键 */
        private String code;

        /** 中文名，如「同小区」。进 {@code score_detail}，也是前端展开时显示的那一列 */
        private String label;

        /**
         * 事实键，见 {@link QlzgCaseRecallLayer} 类注释里的命名空间对照表。
         * 🔴 它<b>不是</b> {@code qlzg_case} 的列名
         */
        private String field;

        /** 🔴 档位，<b>有序</b>，命中即取第一个满足的档；全部不满足取 0 */
        private List<Tier> tiers;

        /** 说明，进 {@code score_detail}。可空 */
        private String note;

        /**
         * 这一项的<b>最高</b>可得分数
         *
         * <p>🔴 遍历全部档取最大值，而不是取第一档：
         * 档位是「从严到宽」排的，第一档通常就是最高分，但那是<b>约定不是保证</b> ——
         * 有人把档位改成「≤90 天 +5 / ≤180 天 +12」时（虽然不合理），
         * 取第一档会让 {@code totalMax} 少算，而少算的分母比多算的更难发现：
         * 得分率能超过 100%，而超过 100% 的进度条在前端会被夹到 100%，看不出来。
         */
        public BigDecimal maxScore() {
            BigDecimal max = BigDecimal.ZERO;
            if (tiers == null) {
                return max;
            }
            for (Tier tier : tiers) {
                BigDecimal score = tier.getScore();
                if (score != null && score.compareTo(max) > 0) {
                    max = score;
                }
            }
            return max;
        }
    }

    /**
     * 一个档位
     */
    @Data
    public static class Tier {

        /** 判据算子，取值见 {@link QlzgScoreTierOpEnum} */
        private String when;

        /**
         * 🔴 阈值，<b>多态</b>：{@code LE_*} 三族是一个数，{@code IN} 是一个字符串数组
         *
         * <p>所以声明成 {@code Object}，按算子分派到 {@link #numberValue()} 或
         * {@link #listValue()}。这与 {@code material_checklist[].required}
         * 的多态处置同一条路（见 {@code QlzgMaterialChecklistItem#parseRequired()}）：
         * 声明成 {@code BigDecimal} 的话，{@code IN} 那一档的数组会让整份 JSON 解析失败，
         * 而报出来的是「品类的 case_score_weights 不是合法 JSON」——
         * 一句把「一个档位的值类型不对」说成「整份配置坏了」的话，
         * 排查的人会去重跑种子脚本，而那只会把同一个错再灌一遍。
         *
         * <p>{@code EQ} / {@code NOT_NULL} / {@code TRUE} / {@code ELSE} 四族不读它，留空即可。
         */
        private Object value;

        /** 命中这一档得几分 */
        private BigDecimal score;

        public QlzgScoreTierOpEnum whenEnum() {
            return QlzgScoreTierOpEnum.of(when);
        }

        /**
         * 把 {@link #value} 当数读
         *
         * <p>🔴 认不出来时返回 {@code null} 而<b>不是</b>抛：
         * 调用方（打分器）拿到 {@code null} 就把这一档记成 SKIP 并写明原因，
         * 而抛出去会变成一次「系统异常」。一个配错的阈值不该让整个召回面板打不开。
         *
         * <p>⚠️ 走 {@code number.toString()} 而不是 {@code doubleValue()}：
         * 后者会把 {@code 0.30} 变成 {@code 0.29999999999999998889776975374843...}，
         * 而面积档的判据是 {@code ≤ 0.30}，一个刚好差 30% 的案例会因此落到下一档。
         */
        public BigDecimal numberValue() {
            if (value instanceof BigDecimal decimal) {
                return decimal;
            }
            if (value instanceof Number number) {
                return new BigDecimal(number.toString());
            }
            if (value instanceof String text && !text.isBlank()) {
                try {
                    return new BigDecimal(text.trim());
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
            return null;
        }

        /**
         * 把 {@link #value} 当清单读（{@link QlzgScoreTierOpEnum#IN}）
         *
         * <p>⚠️ 也接受一个裸字符串，当成单元素清单：那是一次手改 JSON 时
         * 最可能写出的形状，而拒绝它换来的只是一句「配置不合法」，
         * 并没有让任何人更安全。
         */
        public List<String> listValue() {
            if (value instanceof Collection<?> collection) {
                List<String> result = new ArrayList<>(collection.size());
                for (Object element : collection) {
                    if (element != null) {
                        result.add(element.toString());
                    }
                }
                return result;
            }
            if (value instanceof String text && !text.isBlank()) {
                return List.of(text.trim());
            }
            return List.of();
        }

        /**
         * 这一档在 {@code score_detail} 里的可读形式，如 {@code "LE_DAYS≤90"}
         *
         * <p>🔴 存这串而不是存 {@code when} 与 {@code value} 两个键：
         * {@code score_detail} 要在 30 年后被人直接读（§11.2.4），
         * 而「命中了哪一档」是一句话，不是一个结构。
         */
        public String describe() {
            if (when == null) {
                return "";
            }
            QlzgScoreTierOpEnum opEnum = whenEnum();
            if (opEnum == QlzgScoreTierOpEnum.IN) {
                return when + " " + String.join("|", listValue());
            }
            BigDecimal number = numberValue();
            return number != null ? when + "≤" + number.stripTrailingZeros().toPlainString() : when;
        }
    }

}
