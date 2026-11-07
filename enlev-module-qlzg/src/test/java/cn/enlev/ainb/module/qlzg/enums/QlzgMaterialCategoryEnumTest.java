package cn.enlev.ainb.module.qlzg.enums;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_CATEGORY_UNKNOWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgMaterialCategoryEnum#optionsText()} —— 报错文案里「可选：…」那一段的生成器
 *
 * <h3>🔴 这里守的不是「生成得对不对」，而是「生成出来的东西没人能悄悄改回手写」</h3>
 * 手写的那一份漂过一次：{@code MATERIAL_CATEGORY_UNKNOWN} 原先列的是
 * 「委托合同 / 权属证明 / 查勘资料 / 财务资料 / 发票凭证 / 内控资料 / 承诺函 / 其他」，
 * 而这 8 个词<b>在本仓里一个都不存在</b>（枚举的 description 与前端
 * {@code MATERIAL_CATEGORY_OPTIONS} 的 label 都是「委托 / 权属 / 查勘 / …」）。
 * 漂移的代价不是难看：一个人照着报错里的「权属证明」去下拉框里找，找不到，
 * 只能猜一个最像的填 —— 而按枚举类注释开头那条纪律，<b>错类比无类更坏</b>。
 *
 * <h3>🔴 第 4 条守的是 {@code QlzgUserFacingTextGuardTest} 的<b>盲区</b></h3>
 * 那条守卫扫的是<b>源码里的字面量</b>，而这段文案现在是运行时拼出来的 ——
 * 谁往 {@code description} 里塞一个 {@code <b>} 或 {@code 🔴}，源码扫描一律看不见，
 * 而它会原样出现在评估师面前的通知里（{@code ElNotification.error} 不解释 HTML）。
 * 所以这一条必须在<b>生成结果</b>上再判一次。
 *
 * @author 走进新时代
 */
class QlzgMaterialCategoryEnumTest {

    @Test
    @DisplayName("8 个取值按声明顺序逐个出现，且都是「码（中文）」成对给的")
    void listsEveryConstantAsCodePlusLabelInDeclarationOrder() {
        String text = QlzgMaterialCategoryEnum.optionsText();

        QlzgMaterialCategoryEnum[] constants = QlzgMaterialCategoryEnum.values();
        assertEquals(8, constants.length, "方案 §11.1.3 钉的是 8 类，多一类少一类都要回这里改断言");

        int previous = -1;
        for (QlzgMaterialCategoryEnum item : constants) {
            String pair = item.getCategory() + "（" + item.getDescription() + "）";
            int at = text.indexOf(pair);
            assertTrue(at >= 0, "文案里找不到「" + pair + "」，实际是：" + text);
            assertTrue(at > previous, "「" + pair + "」的顺序与枚举声明顺序不一致，实际是：" + text);
            previous = at;
        }
        // 🔴 码与中文必须成对：只列中文的话读报错的人不知道该往请求里填什么
        //    （接口收的是码），只列码的话他不知道码对应界面上哪一项
        assertEquals(constants.length - 1, countOccurrences(text, " / "),
                "分隔符的个数对不上取值个数，说明有一项被漏掉或多写了一个分隔符");
    }

    @Test
    @DisplayName("🔴 错误码的文案就是把生成结果接在末尾——改回手写会红在这里")
    void theErrorCodeMessageIsWiredToTheGenerator() {
        String msg = MATERIAL_CATEGORY_UNKNOWN.getMsg();

        assertTrue(msg.endsWith(QlzgMaterialCategoryEnum.optionsText()),
                "MATERIAL_CATEGORY_UNKNOWN 的文案没有以 optionsText() 结尾，"
                        + "说明有人把它改回了手写的一份拷贝。实际是：" + msg);
        assertEquals(1, countOccurrences(msg, "{}"),
                "两个 throw 点都只传一个实参（用户填的那个类别），槽数变了会错位");
    }

    @Test
    @DisplayName("🔴 生成的文案是纯文本——源码扫描看不见运行期拼出来的字符串")
    void generatedTextCarriesNoSourceMarkup() {
        String text = QlzgMaterialCategoryEnum.optionsText();

        assertFalse(text.contains("<b>"), "文案里出现了 <b>，而 ElNotification.error 不解释 HTML");
        assertFalse(text.contains("🔴"), "文案里出现了 🔴，那是写给下一个改代码的人的");
        assertFalse(text.contains("{}"),
                "文案里出现了 {} —— 它会被当成占位符，而这一条只有一个实参可填");
    }

    @Test
    @DisplayName("兜底类别 OTHER 在文案里，且中文标签与前端逐字一致")
    void theFallbackCategoryIsOffered() {
        // 🔴 不给兜底，用户就会随手挑一个看起来最像的类别填上去；
        //    而错类比无类更坏：无类在缺件面板上是看得见的缺口，错类会让缺件检测谎报「齐了」。
        //    前端 constants.spec.ts 里也钉了同一条（label 必须是「其他」）
        assertTrue(QlzgMaterialCategoryEnum.optionsText().contains("OTHER（其他）"),
                "兜底类别 OTHER 没有出现在可选清单里");
        assertEquals("其他", QlzgMaterialCategoryEnum.OTHER.getDescription());
    }

    @Test
    @DisplayName("of() 认码不认中文——这解释了为什么文案必须把码也列出来")
    void ofMatchesTheCodeNotTheLabel() {
        List<String> labelsOnly = new ArrayList<>();
        for (QlzgMaterialCategoryEnum item : QlzgMaterialCategoryEnum.values()) {
            labelsOnly.add(item.getDescription());
            assertEquals(item, QlzgMaterialCategoryEnum.of(item.getCategory()));
        }
        for (String label : labelsOnly) {
            assertEquals(null, QlzgMaterialCategoryEnum.of(label),
                    "「" + label + "」被 of() 认成了合法取值，那接口就同时收两种口径了");
        }
        assertEquals(null, QlzgMaterialCategoryEnum.of(null));
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int at = text.indexOf(needle);
        while (at >= 0) {
            count++;
            at = text.indexOf(needle, at + needle.length());
        }
        return count;
    }

}
