package cn.enlev.ainb.module.qlzg.framework.document;

import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFHeaderFooter;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 成文产物上的<b>两类残留</b>：印出来的空占位符，与没被替换掉的标记串
 *
 * <h3>🔴 为什么需要它：既有的两个探测器都够不着这两类</h3>
 * <ul>
 * <li>{@code QlzgPlaceholderScanner} 认的是<b>花括号</b>（{@code {{xxx}}}）——
 *     而成文模型往纸上印的两个标记（{@code 【缺值】} / {@code 【未映射】}，
 *     常量在 {@code QlzgReportRenderModel} 上）🔴 <b>刻意不是花括号形状</b>，
 *     所以那道扫描对它们一个都数不到；</li>
 * <li>{@code qlzg_report.value_missing_count} 数的是<b>去重后的模型键个数</b>，
 *     而 {@code QlzgReportRenderModel#putTable} <b>只在整张表为 null / 空时</b>才加一条 ——
 *     🔴 于是一张 22 行、其中 9 格印着 {@code 【缺值】} 的表，对那个数的贡献是 <b>0</b>。
 *     14 张表里 8 张是标签驱动的，{@code QlzgReportTableBuilder} 的 javadoc 承诺
 *     「键写错就印【缺值】，R55（BLOCK）会抓住」——
 *     <b>本类就是让那句承诺成立的那一半</b>，另一半是 R55 那条规则行。</li>
 * </ul>
 *
 * <h3>🔴 表格单元格必须扫，这是本类存在的<b>全部</b>理由</h3>
 * 只扫段落的话，因素比较表、案例对比表、测算过程表里的 {@code 【缺值】} 一个也抓不到，
 * 而它们恰恰是最容易出的一族（表头键名写错、品类改版后因素键成了孤儿）。
 * 嵌套表格也要走：案例对比表的单元格里可以再有表
 * （遍历形状与 {@code QlzgPlaceholderScanner} 一致，那份是这条纪律的先例）。
 *
 * <h3>🔴 刻意<b>不</b>复用 {@code QlzgPlaceholderScanner#scan}</h3>
 * 两个理由，都是硬的：
 * <ul>
 * <li>它<b>会就地重写 run 结构</b>（poi-tl 的 {@code resolveDocument} 干的），
 *     而本类跑在<b>正要上传的那一份</b>文档上 —— 重写过的文档再序列化出去，
 *     纸上的字与库里的模型就对不上了。本仓的口径是「扫描收文档、渲染收字节」，
 *     本类只读、一个字节都不改；</li>
 * <li>它的判据是<b>占位符语法</b>（{@code Grammar}），而这里要数的是几个<b>字面串</b>
 *     与一个<b>标点形状</b>，共用一趟会把两种完全不同的缺陷混进同一个计数 ——
 *     而 {@code REPORT_PLACEHOLDER_REMAINING} 与 R55 的修法不一样
 *     （前者去改模板，后者去填值），混在一起评估师就照着错的那一条改。</li>
 * </ul>
 *
 * <h3>🔴 标记串由<b>调用方传进来</b>，本类不持有</h3>
 * 那两个常量的事实源在 {@code QlzgReportRenderModel}（成文模型），
 * 而 {@code framework} 不该反向依赖 {@code service}。
 * 抄一份字面量到这里更坏：改了模型那边、忘了这边，扫描就<b>静默数不到</b>，
 * 而 R55 的 expr 是 {@code == 0} —— 数不到与干净是同一个结果。
 * ⚠️ 所以入参<b>为空一律抛</b>：一次「传了个空清单」的调用必须响，
 * 不能退化成一条恒绿的 BLOCK。
 *
 * <h3>⚠️ 「空占位符」的判据是<b>纸面</b>的，不是模型的</h3>
 * 形状是「冒号后面紧跟句读」：{@code 实际查勘地址为：。}（参照件里真实存在的一处）。
 * 🔴 刻意<b>不</b>用「模型里某个值是空串」来判：那一处的模型值<b>不是空的</b>
 * （它是一整句「实际查勘地址为：」加上一个空位），按模型判会漏掉它。
 * 🔴 也刻意<b>不</b>判「段落以冒号结尾」：{@code 评估假设如下：} 是完全合法的写法，
 * 判它会让每一份报告都命中一条 BLOCK —— 而一条恒红的规则会被要求关掉，
 * 连同它守的那件事一起（§11.9.1 纪律 3 那一栏写的后果）。
 *
 * @author 走进新时代
 */
public final class QlzgRenderResidueScanner {

    /**
     * 空占位符：冒号（半角或全角）后面<b>紧跟</b>句读
     *
     * <p>⚠️ 句读集刻意只有 {@code 。；，、} 四个：它们是「这一句到此为止」的信号。
     * 🔴 <b>不含</b>空白与换行 —— 冒号在段落末尾（后面什么都没有）是合法写法，
     * 见类注释最后一段。
     */
    private static final Pattern EMPTY_PLACEHOLDER = Pattern.compile("[:：][。；，、]");

    private QlzgRenderResidueScanner() {
    }

    /**
     * 扫描结果：两个计数，都是<b>纸面出现次数</b>
     *
     * <p>🔴 「出现次数」而不是「有几格」：同一个标记在四十页里出现十次就是 10。
     * 这与 {@code value_missing_count}（去重后的模型键个数）<b>刻意不同口径</b> ——
     * 那一个要回答「哪几格没填」，这一个要回答「纸上有几处要改」，
     * 而评估师拿着 R55 的命中说明是要去 Word 里一处一处找出来的。
     */
    public record Result(int emptyPlaceholderCount, int markMissingCount) {

        /** 两类都干净 */
        public boolean clean() {
            return emptyPlaceholderCount == 0 && markMissingCount == 0;
        }
    }

    /**
     * 扫一份<b>已渲染</b>的文档
     *
     * <p>🔴 只读。本方法不修改 {@code document} 的任何 run，
     * 所以调用方扫完之后把同一份文档序列化上传是安全的
     * （与 {@code QlzgPlaceholderScanner#scan} 的关键差别，见类注释）。
     *
     * @param document 渲染产物，可空（空则两个计数都是 0 —— 那不是「干净」，
     *                 是「没有产物」，而那种情形在成文链上走不到这里：
     *                 渲染失败会先抛，不会拿一个 null 来扫）
     * @param marks    要数的标记串（{@code 【缺值】} / {@code 【未映射】}），
     *                 🔴 <b>不可为空</b>，理由见类注释「标记串由调用方传进来」那一段
     * @throws IllegalArgumentException {@code marks} 为 null / 空 / 含空白项
     */
    public static Result scan(XWPFDocument document, List<String> marks) {
        List<Pattern> markPatterns = compileMarks(marks);
        if (document == null) {
            return new Result(0, 0);
        }
        Counter counter = new Counter();
        for (IBodyElement element : document.getBodyElements()) {
            collectFromBodyElement(element, markPatterns, counter);
        }
        // 🔴 页眉页脚也要扫：报告编号、机构名这类字段是绑在页眉上的，
        //    它们缺值时纸上印的正是【缺值】report_no，而正文一处都没有 ——
        //    只扫正文的话这一族会静默过关（QlzgPlaceholderScanner 同样扫这两个区块）
        for (XWPFHeaderFooter holder : document.getHeaderList()) {
            collectFromHeaderFooter(holder, markPatterns, counter);
        }
        for (XWPFHeaderFooter holder : document.getFooterList()) {
            collectFromHeaderFooter(holder, markPatterns, counter);
        }
        return new Result(counter.emptyPlaceholders, counter.marks);
    }

    /**
     * 把标记串编成正则，<b>空清单一律抛</b>
     *
     * <p>🔴 用 {@link Pattern#quote} 而不是把标记直接当正则：
     * 今天这两个标记含的是全角方括号（在正则里<b>不是</b>元字符），
     * 但哪天有人把它改成半角 {@code [缺值]}，一个没转义的字符类会静默匹配到别的东西上去，
     * 而那一支的结果是<b>多报</b>，比漏报更容易被当成「规则太严」而要求关掉。
     */
    private static List<Pattern> compileMarks(List<String> marks) {
        if (marks == null || marks.isEmpty()) {
            throw new IllegalArgumentException(
                    "扫描成文残留需要至少一个标记串：空清单会让计数恒为 0，"
                            + "而 R55 的判据是「== 0」，恒 0 与「纸上干净」在库里长得一模一样");
        }
        List<Pattern> patterns = new ArrayList<>(marks.size());
        for (String mark : marks) {
            if (mark == null || mark.isBlank()) {
                throw new IllegalArgumentException("标记串里有空白项：空串在每一段文本上都命中，"
                        + "于是每一段都被数成一处残留");
            }
            patterns.add(Pattern.compile(Pattern.quote(mark)));
        }
        return patterns;
    }

    private static void collectFromHeaderFooter(XWPFHeaderFooter holder, List<Pattern> markPatterns,
                                                Counter counter) {
        for (IBodyElement element : holder.getBodyElements()) {
            collectFromBodyElement(element, markPatterns, counter);
        }
    }

    private static void collectFromBodyElement(IBodyElement element, List<Pattern> markPatterns,
                                               Counter counter) {
        if (element instanceof XWPFParagraph paragraph) {
            countIn(paragraphText(paragraph), markPatterns, counter);
        } else if (element instanceof XWPFTable table) {
            collectFromTable(table, markPatterns, counter);
        }
    }

    private static void collectFromTable(XWPFTable table, List<Pattern> markPatterns, Counter counter) {
        for (XWPFTableRow row : table.getRows()) {
            for (XWPFTableCell cell : row.getTableCells()) {
                // 🔴 单元格里的段落与嵌套表格都要走，理由写在类注释上
                for (IBodyElement element : cell.getBodyElements()) {
                    if (element instanceof XWPFParagraph paragraph) {
                        countIn(paragraphText(paragraph), markPatterns, counter);
                    } else if (element instanceof XWPFTable nested) {
                        collectFromTable(nested, markPatterns, counter);
                    }
                }
            }
        }
    }

    /**
     * 在<b>一个段落</b>的文本上数两类残留
     *
     * <p>🔴 取样面是段落而不是整份文档拼起来的一大串：
     * 拼起来之后「上一段以冒号结尾、下一段以句号开头」会被数成一处空占位符，
     * 而纸上它们隔着一次换行，读起来根本不是那个形状 ——
     * 那会是一条假红，而假红的 BLOCK 拦的是定稿。
     */
    private static void countIn(String text, List<Pattern> markPatterns, Counter counter) {
        if (text == null || text.isEmpty()) {
            return;
        }
        for (Pattern pattern : markPatterns) {
            counter.marks += occurrences(pattern, text);
        }
        counter.emptyPlaceholders += occurrences(EMPTY_PLACEHOLDER, text);
    }

    private static int occurrences(Pattern pattern, String text) {
        int count = 0;
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    /**
     * 拼接<b>全部 run</b> 的文本
     *
     * <p>⚠️ 与 {@code paragraph.getText()} 在这里等价，显式拼接是为了让
     * 「一个标记可能被拆在两个 run 里」这件事在代码里可见：
     * poi-tl 替换之后 {@code 【缺值】} 与它后面那个字段键<b>常常不在同一个 run 上</b>，
     * 而按 run 逐个找的话一次都数不到 —— 那正是本类要治的缺陷自己长成的样子。
     */
    private static String paragraphText(XWPFParagraph paragraph) {
        StringBuilder text = new StringBuilder();
        for (XWPFRun run : paragraph.getRuns()) {
            String value = run.text();
            if (value != null) {
                text.append(value);
            }
        }
        return text.toString();
    }

    /** 两个计数。刻意不用 record 累加：扫描是一趟深度优先，就地加最直白 */
    private static final class Counter {
        private int emptyPlaceholders;
        private int marks;
    }

}
