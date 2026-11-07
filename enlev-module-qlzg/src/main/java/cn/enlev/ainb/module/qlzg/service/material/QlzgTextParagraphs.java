package cn.enlev.ainb.module.qlzg.service.material;

import cn.hutool.core.util.StrUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code qlzg_material.text_content} 的<b>段落切分</b> —— 全平台只此一份实现
 *
 * <h3>🔴 为什么单独一个类，而不是在 VO 装配处顺手 {@code split("\n\n")}</h3>
 * 段落序号是 {@code qlzg_provenance.locator} 的落点（I6）：报告里每一句由 AI 或参数算出来的话，
 * 都要能指回「它出自哪份资料的第几段」，而那是 30 年档案期里唯一能被翻出来对质的东西。
 *
 * <p>所以这个切分规则<b>不是显示细节</b>，是一个会被写进数据库的坐标系。
 * 两处各自 split 的后果是：溯源面板按 A 规则算出「第 12 段」，
 * 而点开资料看到的正文按 B 规则编号，第 12 段是另一段话 ——
 * 两个数都合法、都不报错，只有对着屏幕的人会以为系统抽错了。
 * 让它只有一个实现，这个分叉就不存在。
 *
 * <h3>🔴 切分规则：连续的<b>非空行</b>为一段，空行分段</h3>
 * 不是「一行一段」。Tika 按 PDF 的文本块出行，一份判决书的一整段会被拆成十几行，
 * 按行编号的话「第 12 段」是一行十几个字，指回去看不出上下文；
 * 而 §11.6 要求溯源能定位到<b>可复核的一段话</b>。
 *
 * <p>⚠️ 因此重抽会改变段落序号（同一份文件、同一个 Tika 版本下不会，
 * 但换了版本、或文件本身被换过就会）—— 这正是
 * {@code QlzgMaterialService#reExtract} 拒绝重抽 {@code SUCCESS} 资料的理由。
 *
 * @author 走进新时代
 */
public final class QlzgTextParagraphs {

    private QlzgTextParagraphs() {
    }

    /**
     * 把正文切成段落
     *
     * <p>🔴 返回的列表<b>下标 0 对应第 1 段</b>，对外展示与落库的序号一律是
     * {@code 下标 + 1}：档案里出现「第 0 段」会让翻档案的人以为漏了一段。
     *
     * @param text 正文，可为 null（扫描件抽不出文本是<b>正常终态</b>）
     * @return 段落列表，永不为 null；无正文时为空列表
     */
    public static List<String> split(String text) {
        if (StrUtil.isBlank(text)) {
            return List.of();
        }
        List<String> paragraphs = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        // 🔴 用 lines() 而不是 split("\n")：后者在正文以换行结尾时会多出一个空元素，
        //    而 Windows 来源的文本还带着 \r，trim 之前它是「非空行」
        text.lines().forEach(line -> {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                flush(current, paragraphs);
                return;
            }
            if (!current.isEmpty()) {
                current.append('\n');
            }
            current.append(trimmed);
        });
        flush(current, paragraphs);
        return paragraphs;
    }

    /**
     * 段落数 —— 溯源定位的分母
     *
     * @param text 正文，可为 null
     * @return 段落数，无正文时为 0。🔴 返回 0 而不是 null：
     *         前端要拿它当分母显示「第 N / M 段」，null 会让那一格变成空白，
     *         而「这份资料没有可检索正文」与「这一格坏了」在界面上长得一样
     */
    public static int count(String text) {
        return split(text).size();
    }

    /**
     * 取第 {@code index} 段（从 1 开始）
     *
     * @return 越界或无正文时返回 null，🔴 <b>不</b>抛异常也<b>不</b>回落成整篇正文：
     *         一个指错位置的溯源记录，回落成整篇会让用户以为「定位到了」，
     *         而 null 至少让界面显示「该段落已不可用（资料正文被重抽过）」
     */
    public static String at(String text, int index) {
        if (index < 1) {
            return null;
        }
        List<String> paragraphs = split(text);
        return index <= paragraphs.size() ? paragraphs.get(index - 1) : null;
    }

    private static void flush(StringBuilder current, List<String> out) {
        if (!current.isEmpty()) {
            out.add(current.toString());
            current.setLength(0);
        }
    }

}
