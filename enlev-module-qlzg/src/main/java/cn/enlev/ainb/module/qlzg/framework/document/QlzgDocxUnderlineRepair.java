package cn.enlev.ainb.module.qlzg.framework.document;

import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.apache.poi.xwpf.usermodel.XWPFHeaderFooter;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;

/**
 * 把 poi-tl 渲染时<b>凭空加出来</b>的下划线摘掉
 *
 * <h3>缺陷是什么</h3>
 * 只要一个 run 里同时有字面量和占位符（{@code 坐落：{{location}}}、
 * 页眉的 {@code {{org_name}}　　报告编号：{{report_no}}}），poi-tl 就要把这个 run 切开，
 * 切出来的每一段新 run 都用 {@code StyleUtils.styleRun(目标, 源)} 把源 run 的格式抄一遍。
 * 那个方法里有两句是致命的（实测 poi-tl 1.12.2 字节码）：
 * <ol>
 * <li>{@code 源.getUnderlineColor()} —— POI 的这个<b>「读」方法有写副作用</b>：
 *     它内部走 {@code getCTUnderline(true)}，源 run 没有 {@code <w:u>} 时就<b>当场建一个空的</b>，
 *     然后按 POI 的约定返回字面量 {@code "auto"}（不是 {@code null}）。</li>
 * <li>{@code if (null != 源.getUnderlineColor()) 目标.setUnderlineColor(...)} ——
 *     因为上一句永远返回 {@code "auto"}，这个判空<b>永远成立</b>，
 *     于是每一段新 run 都被写上 {@code <w:u w:color="auto"/>}。</li>
 * </ol>
 * 两种畸形因此同时出现：<b>源 run</b> 多出一个裸的 {@code <w:u/>}（第 1 句的副作用），
 * <b>新 run</b> 多出一个 {@code <w:u w:color="auto"/>}（第 2 句）。
 * OOXML 里 {@code <w:u>} 不带 {@code w:val} 时默认就是 {@code single}，
 * 所以这两处都<b>真的会画出下划线</b>。
 *
 * <p>🔴 这不是「某个模板配错了」，是<b>每一份</b>导出报告的每一处「标签+占位符」都会被加下划线：
 * 正文、页眉、模板设计器的样例渲染产物三处实测一致，而且发生在
 * {@code XWPFTemplate.compile} 阶段（compile 内部就调 {@code resolver.resolveDocument}），
 * 不是 render 阶段 —— 所以换 {@code RenderPolicy} 躲不掉，只能在渲染完之后摘。
 * 违反的是 V5 §11.17.1「平台不管字体、字号、行距与 run 结构」与
 * 验收判据 D9①、D15③「页眉页脚与模板一致」，而它是<b>肉眼可见</b>的：
 * 评估师排好版的报告，凡是「坐落：」「小区名：」这种带标签的行，整行都被划上了线。
 *
 * <h3>🔴 判据为什么是「没有 {@code w:val}」，以及为什么绝不无差别剥下划线</h3>
 * 判据必须是<b>「这一处下划线是 poi-tl 造的」</b>，不是「这一处有下划线」。
 * 无差别剥会把评估师自己在 Word 里排的下划线一起剥掉 ——
 * 那是替评估师改法定文件的版式，正是 §11.17.1 划的那条界线，比留着缺陷更坏。
 *
 * <p>可用的判据是 {@code w:val} 在不在：源 run 若真排了下划线
 * （{@code <w:u w:val="single"/>}），{@code styleRun} 里那句
 * {@code if (目标.getUnderline() != 源.getUnderline())} 就成立（新 run 是 {@code NONE}），
 * 于是 {@code setUnderline} 会把 {@code w:val} 老老实实写上去。
 * <b>所以产物里凡是带 {@code w:val} 的下划线都是模板自己排的，一个字都不能动</b>；
 * 反过来，不带 {@code w:val} 的只可能是上面那两句造出来的。
 *
 * <p>⚠️ 唯一的例外：模板<b>自己</b>就带一个裸的 {@code <w:u/>}（不带 {@code w:val}）。
 * 按 OOXML 默认它也是单下划线，剥掉就是删了评估师排的东西。
 * 现实中几乎不存在（Word 与 WPS 写下划线时一律带 {@code w:val}），
 * 但「几乎不存在」不足以支撑一次对法定文件的自动改写，
 * 所以 {@link QlzgDocxRenderer} 会先用 {@link #hasUnderlineWithoutVal} 把模板<b>只读</b>探一遍：
 * 探到就<b>整份不复原</b>并打 WARN，而不是赌。
 *
 * <h3>🔴 一并记在这里、但<b>没有</b>修的另一半</h3>
 * {@code styleRun} 抄加粗用的是
 * {@code if (!Boolean.valueOf(目标.isBold()).equals(源.isBold())) 目标.setBold(...)} ——
 * 布尔比较，而「显式关掉」（{@code <w:b w:val="off"/>}）与「压根没写」在 POI 里都是 {@code false}，
 * 于是两者相等、这句被跳过，<b>新 run 上的 {@code <w:b w:val="off"/>} 就丢了</b>
 * （倾斜、删除线同理）。实测产物：源 run 保住 {@code b off}，切出来的新 run 没有。
 *
 * <p>不修的理由是「修不干净」而不是「不重要」：
 * 丢的是<b>显式的 off</b>，只有在某个祖先（段落样式 / 表格样式 / {@code docDefaults}）
 * 声明了加粗时才会显形，而要把这一层继承算对等于自己写一个样式继承引擎；
 * 拿段落级的启发式去补（「同一段里有 run 写了 off 就给没写的也补上」）
 * 会在真有加粗祖先的模板上把该加粗的字改成不加粗 —— 那又是一次静默改版式。
 * 本仓自己生成的平台公共模板没有 {@code styles.xml}，加粗默认就是关，
 * 所以这条在本仓的模板上<b>不可见</b>；如实记为已知偏离（见 D9 验收记录）。
 *
 * <p>🔴 但「评估师自带模板」不是本仓生成的那种形状 —— 真 Word 文件几乎一定带
 * {@code styles.xml}，一旦某个样式把加粗打开，被替换进去的那几段就会真的变粗，
 * 而同一个 run 里评估师手打的标签文字还是细的，法定报告上一眼就能看出来。
 * 所以 {@link QlzgDocxRenderer} 在渲染前把模板的原始字节探一遍，
 * <b>「模板里有显式关闭」与「styles.xml 把同一属性打开」两个条件同时成立</b>就打一条 WARN，
 * 让这一半至少<b>不静默</b>。判据、以及为什么宁可多报也不去修，
 * 写在 {@code QlzgDocxRenderer#styleLossRisk} 上。
 *
 * @author 走进新时代
 */
public final class QlzgDocxUnderlineRepair {

    private QlzgDocxUnderlineRepair() {
    }

    /**
     * <b>只读</b>探一遍：这份文档里有没有不带 {@code w:val} 的 {@code <w:u>}
     *
     * <p>🔴 只读，且不经过 {@link QlzgPlaceholderScanner}：扫描会调 poi-tl 的
     * {@code TemplateResolver}，而它<b>就地重写 run 结构</b>（连带把上面说的下划线也造出来），
     * 用它来探等于自己造出要探的东西，恒为真。
     *
     * @return {@code true} 表示存在模板自己排的裸下划线，此时{@link QlzgDocxRenderer}
     *         会放弃复原并打 WARN
     */
    public static boolean hasUnderlineWithoutVal(XWPFDocument document) {
        return walk(document, false) > 0;
    }

    /**
     * 把 poi-tl 造出来的下划线摘掉
     *
     * <p>🔴 调用前<b>必须</b>先确认 {@link #hasUnderlineWithoutVal} 为假，
     * 否则就会连模板自己排的裸下划线一起删掉。
     *
     * @return 摘掉的处数（一个 run 一处）
     */
    public static int stripUnderlineWithoutVal(XWPFDocument document) {
        return walk(document, true);
    }

    /**
     * 正文 + 每一个页眉 + 每一个页脚 + 表格 + 嵌套表格
     *
     * <p>🔴 覆盖面与 {@link QlzgPlaceholderScanner} 一致：那边少扫一处，
     * 就会漏掉一个会印在纸上的占位符；这边少摘一处，就会漏掉一行被划上线的正文。
     *
     * <p>🔴 读下划线一律走 {@code CTRPr#sizeOfUArray()} / {@code getUArray(int)} 这两个
     * <b>不带副作用</b>的判法，<b>绝不能</b>用 {@code XWPFRun#getUnderlineColor()} ——
     * 它内部是 {@code getCTUnderline(true)}，「读」不到就当场建一个空的，
     * 本类要修的缺陷本身就是这么来的。
     */
    private static int walk(XWPFDocument document, boolean strip) {
        int hits = 0;
        for (IBodyElement element : document.getBodyElements()) {
            hits += walkBodyElement(element, strip);
        }
        for (XWPFHeader header : document.getHeaderList()) {
            hits += walkHolder(header, strip);
        }
        for (XWPFFooter footer : document.getFooterList()) {
            hits += walkHolder(footer, strip);
        }
        return hits;
    }

    private static int walkHolder(XWPFHeaderFooter holder, boolean strip) {
        int hits = 0;
        for (IBodyElement element : holder.getBodyElements()) {
            hits += walkBodyElement(element, strip);
        }
        return hits;
    }

    private static int walkBodyElement(IBodyElement element, boolean strip) {
        if (element instanceof XWPFParagraph paragraph) {
            return walkParagraph(paragraph, strip);
        }
        if (element instanceof XWPFTable table) {
            return walkTable(table, strip);
        }
        return 0;
    }

    private static int walkTable(XWPFTable table, boolean strip) {
        int hits = 0;
        for (XWPFTableRow row : table.getRows()) {
            for (XWPFTableCell cell : row.getTableCells()) {
                for (IBodyElement element : cell.getBodyElements()) {
                    hits += walkBodyElement(element, strip);
                }
            }
        }
        return hits;
    }

    private static int walkParagraph(XWPFParagraph paragraph, boolean strip) {
        int hits = 0;
        for (XWPFRun run : paragraph.getRuns()) {
            CTR ctr = run.getCTR();
            if (!ctr.isSetRPr()) {
                continue;
            }
            CTRPr rPr = ctr.getRPr();
            // 🔴 w:u 在 schema 里是【可重复】的：CTRPr 只给了 sizeOfUArray / getUArray / removeU，
            //    没有 getU / isSetU / unsetU。所以要从后往前逐个看，倒着删才不会挪动下标
            for (int i = rPr.sizeOfUArray() - 1; i >= 0; i--) {
                if (rPr.getUArray(i).getVal() != null) {
                    // 带 w:val 的是模板自己排的下划线，一个字都不许动
                    continue;
                }
                hits++;
                if (strip) {
                    rPr.removeU(i);
                }
            }
        }
        return hits;
    }

}
