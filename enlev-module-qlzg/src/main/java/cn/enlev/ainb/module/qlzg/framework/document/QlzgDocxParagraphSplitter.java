package cn.enlev.ainb.module.qlzg.framework.document;

import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.xmlbeans.XmlCursor;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTInd;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/**
 * 把「一个段落里的多行」断成「多个段落」—— 首行缩进只对第一行生效这个缺陷的<b>根因修</b>
 *
 * <h3>🔴 缺陷是什么</h3>
 * 话术的 {@code content} 里有 {@code \n}，poi-tl 把它渲成同一个段落里的
 * {@code <w:cr/>}（表外）—— <b>换行是真的</b>（见
 * {@code QlzgDocxRendererTest#多段落话术渲成真换行且表内外用不同的元素}），
 * 但 {@code w:ind/@w:firstLine} 按 ECMA-376 的定义是「加在<b>段落</b>第一行之前的缩进」，
 * 而 {@code <w:cr/>} 只另起一<b>行</b>、不另起一段。
 * 于是工厂给每段正文都排了两字首行缩进（{@code QlzgPlatformTemplateFactory#body}）之后，
 * 一段六行的话术在纸上是「第一行缩进两字、后五行齐左」。
 *
 * <p>影响面是<b>全部散文节</b>（{@code section_schema} 70 个声明字段里的 55 个），
 * 不只 S16 的信函体。而它<b>全程无异常</b>：渲染成功、闸 B 三查全绿、复核全绿、
 * 残留扫描为空（{@code <w:cr/>} 不是占位符），只有客户翻到那一页才看见版式不对。
 *
 * <h3>🔴 为什么修在渲染器、不是修在数据里</h3>
 * 另一条候选是「在话术 {@code content} 的每一行前面塞两个全角空格、同时把模板的
 * {@code firstLine} 摘掉」。<b>不走那条</b>，三个理由：
 * <ol>
 * <li>它把<b>版式</b>塞进了<b>数据</b>：{@code qlzg_phrase.content} 从此不等于纸上的字，
 *     而 R23 / R25 / R55 那一族规则比的正是「库里的值 vs 纸上的文本」；</li>
 * <li>它对<b>机构自带模板</b>是错的：评估师在 Word 里自己排了首行缩进的话，
 *     数据侧那两个全角空格会让每一行缩进<b>四</b>字。而「复制公共模板再改」
 *     是 §11.17.4 里 V5 标成要做得最顺的一条路径；</li>
 * <li>它<b>静默退化</b>：以后任何人新写一条话术忘了加前缀，那一行就齐左，
 *     没有任何一处会响。</li>
 * </ol>
 * 断成真段落之后，缩进由<b>模板自己</b>的 {@code firstLine} 提供 —— 平台模板与机构模板
 * 各按各排的走，一个来源，不分叉。
 *
 * <h3>🔴 触发条件刻意就是「缺陷成立的条件」，不是「有 {@code <w:cr/>} 就断」</h3>
 * 五个条件<b>全部</b>成立才动那一段：① 是<b>正文</b>段落；② 段落带<b>非零</b>的首行缩进；
 * ③ 至少含一个 {@code <w:cr/>}；④ 不含 {@code <w:hyperlink>}；
 * ⑤ 段落里除 {@code <w:r>} 之外没有别的会产 run 的东西（制表位 / 图片 / 域）。
 * ④⑤ 不是保守到没用，它们各挡一类会<b>弄坏文档</b>的形状：断段要把 run 搬进新段落，
 * 而超链接里的 run 搬不动、合成 run（{@code w:tab} 那一类）在 {@code removeRun} 里
 * 会因为 {@code getCTR()} 是 {@code null} 而 NPE。
 * 这样自动排除了三类不该动的段落：
 * <ul>
 * <li><b>标题</b>：工厂给标题排的是 {@code outlineLvl} 而不是首行缩进 ——
 *     条件 ② 就把它挡住了。🔴 这一条是承重的：断一个带 {@code outlineLvl} 的段落
 *     等于凭空多一个目录条目（而目录条目数是有断言钉着的），
 *     还会让 {@code <w:pageBreakBefore>} 被复制一份 ⇒ 多一个空白页；</li>
 * <li><b>封面那几行</b>：封面用的是 {@code left} + {@code hanging}（挂缩进），
 *     没有 {@code firstLine} ⇒ 条件 ② 挡住。🔴 所以封面上「一行一个估价师」那个
 *     {@code appraiser_names}（{@code QlzgTemplateModelKeys} 的 javadoc 明写行间用
 *     {@code \n} 连接）<b>不会被断</b> —— 那几行的对齐是工厂手排的，断了就要重排。
 *     钉在 {@code QlzgDocxRendererTest#只有挂缩进的段落不会被断}（变异 L 实测：
 *     把 left/hanging 也算成缩进，<b>只红这一条</b>）；</li>
 * <li><b>表格单元格</b>：poi-tl 在表格内补的是 {@code <w:br/>} 而不是 {@code <w:cr/>}，
 *     条件 ③ 天然不成立；本类也<b>根本不走进</b>表格（见下）。</li>
 * </ul>
 *
 * <p>📌 由此得到一条<b>机构可用的退出阀</b>：某一段刻意要「多行、但后续行不缩进」
 * （署名块、地址块那一类），在模板里把那段的首行缩进显式设成 {@code 0} 即可 ——
 * 条件 ② 判的是「有没有非零的首行缩进」，写成 0 就整段跳过，行为与今天逐字相同。
 *
 * <h3>⚠️ 只走正文，不进页眉页脚、不进表格</h3>
 * 不是漏了，是两条各自成立的理由：
 * <ul>
 * <li><b>页眉页脚</b>：{@code XWPFDocument#insertNewParagraph} 的判据是
 *     {@code isCursorInBody(cursor)}，光标不在 body 里时它<b>返回 null 而不插</b> ——
 *     页眉里的那一行机构名今天也没有首行缩进，两边都不成立；</li>
 * <li><b>表格</b>：单元格里的换行是 {@code <w:br/>}（条件 ③ 不成立），
 *     而「在单元格里插一个段落」要的是另一套插入机制。走进表格只会白走一趟。</li>
 * </ul>
 *
 * <h3>🔴 调用顺序：必须在<b>所有走 POI 对象模型的处理之后</b></h3>
 * 断段会<b>搬动</b> run（把节点从原段落移进新段落），而 {@link XWPFParagraph} 缓存的
 * {@code runs} 清单是构造时建的 —— 搬完之后那份缓存与底下的 XML <b>不再一致</b>。
 * 本类自己用的是 {@code createRun()} / {@code removeRun(int)}（两者都同步缓存），
 * 但<b>它之后</b>再有人用 {@code getRuns()} 走一遍就可能看到旧的形状。
 * 所以 {@code QlzgDocxRenderer#render} 里的次序是
 * 「渲染 → 摘 poi-tl 凭空加的下划线 → 断段 → 写出」，
 * <b>不要</b>把断段挪到下划线复原之前。
 *
 * @author 走进新时代
 * @see QlzgDocxUnderlineRepair 同一个位置的另一种渲后修复（那一个摘格式，这一个断段落）
 */
@Slf4j
public final class QlzgDocxParagraphSplitter {

    private static final String W_NS =
            "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    private QlzgDocxParagraphSplitter() {
    }

    /**
     * 把正文里「带首行缩进、又含 {@code <w:cr/>}」的段落断成多个段落
     *
     * @param document 已经渲染完、<b>还没写出</b>的文档（就地改）
     * @return 被断开的段落数（0 表示这份产物里没有多行话术，或它们都没有首行缩进）
     */
    public static int splitIndentedParagraphs(XWPFDocument document) {
        if (document == null) {
            return 0;
        }
        // 🔴 先收齐再动手：insertNewParagraph 会往 bodyElements 里插元素，
        //    边遍历边插就是 ConcurrentModificationException 的形状
        List<XWPFParagraph> targets = new ArrayList<>();
        for (IBodyElement element : document.getBodyElements()) {
            if (element instanceof XWPFParagraph paragraph && needsSplit(paragraph)) {
                targets.add(paragraph);
            }
        }
        int split = 0;
        for (XWPFParagraph paragraph : targets) {
            if (splitOne(document, paragraph)) {
                split++;
            }
        }
        // 📌 刻意【不】在这里打「断了几段」的日志：调用方 QlzgDocxRenderer 打，
        //    照 QlzgDocxUnderlineRepair 的先例（本类不数给自己听）
        return split;
    }

    /**
     * 触发判据。🔴 五个条件全成立才动，理由逐条写在类注释的「触发条件」那一节
     */
    private static boolean needsSplit(XWPFParagraph paragraph) {
        CTP ctp = paragraph.getCTP();
        if (!ctp.isSetPPr()) {
            return false;
        }
        CTPPr pPr = ctp.getPPr();
        if (!pPr.isSetInd() || !hasNonZeroFirstLine(pPr.getInd())) {
            return false;
        }
        if (ctp.sizeOfHyperlinkArray() > 0) {
            // 🔴 断段要把 run 搬进新段落，而 w:hyperlink 里的 run 是它的子元素、搬不动。
            //    整段跳过的行为与今天逐字相同（那一行仍然齐左），比搬坏一个链接好
            log.debug("[needsSplit][一段带首行缩进的多行文本里有超链接，整段跳过不断]");
            return false;
        }
        // 🔴 两份 run 清单必须【对得上】才敢动手。XWPFParagraph 缓存的 runs 是按 DOM 顺序
        //    建的，除了 w:r 还会给段落下【直接】出现的 w:tab / w:pict / w:object 各造一个
        //    合成 run，而 CTP#getRList() 只数 w:r —— 两者不等时，
        //    splitOne 末尾那句 removeRun(0) 会摘错一个（合成 run 的 getCTR() 是 null，摘它直接 NPE）。
        //    工厂写的正文段是一 run 一段，这一条对它恒真；对机构自带模板则是一道显式的退让
        if (paragraph.getRuns().size() != ctp.getRList().size()) {
            log.debug("[needsSplit][一段带首行缩进的多行文本里有 run 之外的东西"
                    + "（制表位 / 图片 / 域），整段跳过不断]");
            return false;
        }
        for (CTR run : ctp.getRList()) {
            if (run.sizeOfCrArray() > 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * 有没有<b>非零</b>的首行缩进
     *
     * <p>🔴 两个属性各问一遍，因为两个渲染器认的不是同一个：{@code w:firstLineChars}
     * 是 ECMA-376 的东亚扩展、<b>Word</b> 认它（并让它盖过 {@code w:firstLine}），
     * 而 <b>LibreOffice 只认 {@code w:firstLine}</b>（这条与
     * {@code QlzgPlatformTemplateFactory#body} 里「两个都写不是冗余」是同一条事实）。
     * 所以只要<b>任一</b>渲染器会缩进，缺陷就成立、就要断；
     * 两个都显式写成 0 才是「这段刻意不缩进」，整段跳过
     */
    private static boolean hasNonZeroFirstLine(CTInd ind) {
        if (ind.isSetFirstLineChars()) {
            BigInteger chars = ind.getFirstLineChars();
            if (chars != null && chars.signum() != 0) {
                return true;
            }
        }
        if (ind.isSetFirstLine()) {
            Object twips = ind.getFirstLine();
            if (twips instanceof BigInteger bi) {
                return bi.signum() != 0;
            }
            if (twips != null) {
                // STTwipsMeasure 是个 union（可以是 "480" 也可以是 "auto" 一类词），
                // 解析不出来就当它非零 —— 判错的方向是「多断一次」，
                // 而多断一次的后果只是每行都拿到同一个缩进，不是丢字
                try {
                    return new BigDecimal(twips.toString()).signum() != 0;
                } catch (NumberFormatException e) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 断一段。返回 false 就是「一个字都没动」
     *
     * <p>🔴 false 的两条路都发生在<b>任何改动之前</b>：只切出一行（触发判据已要求有
     * {@code <w:cr/>}，但那个 {@code <w:cr/>} 也可能落在 {@code w:hyperlink} 里）、
     * 或者插不进新段落（{@code insertNewParagraph} 的判据是光标在不在 body 里，
     * 它返回 {@code null} 而不抛）。后者对同一段的每一次插入都是同一个答案，
     * 所以它必然在<b>第一轮</b>就露出来 —— 而第一轮的 {@code writePieces} 在插入<b>之后</b>，
     * 于是「插不进去」时还没有任何节点被搬走
     *
     * <p>🔴 几何：新段落一律插在<b>源段落之前</b>，而 {@code insertNewParagraph} 把每一个
     * 新段落放在「源段落之前那一片」的<b>末尾</b>，所以<b>插入顺序就是最终顺序</b>
     * （顺着插 行0、行1、… 得到 行0 行1 … 源段落）。源段落因此必然是这一组的<b>最后一个</b>，
     * 装的是<b>最后一行</b>，前面 n−1 行各占一个新段落。
     * 实测过反的那一种：倒着插得到「第三段、第二段、第一段」，纸上话术整个读反，
     * 而渲染成功、闸 B 全绿、残留为空
     *
     * <p>🔴 四次变异验证（各自单独 {@code cp .bak}，{@code mv} 还原后 {@code touch}，无残留）：
     * <ul>
     * <li><b>H</b>：循环改成倒着走 ⇒ <b>红 2 条</b>，全是顺序断言
     *     （{@code 第 0 行 … expected: <第一段：…> but was: <第二段：…>}、
     *     {@code 另起一页的必须是第一行 expected: <true> but was: <false>}）——
     *     就是上面那句「实测过反的那一种」；</li>
     * <li><b>I</b>：注释掉 {@code copy.set(sourcePPr)} ⇒ <b>红 2 条</b>，
     *     两个副本 {@code firstLineChars=null}、只有源段落还带着 200 ——
     *     也就是「断是断了，而缩进只留在最后一行」，正是本类要修的那个缺陷换了个方向；</li>
     * <li><b>J</b>：摘掉下面两句 {@code pageBreakBefore} 处理 ⇒ <b>红 1 条</b>，
     *     {@code pageBreak} 计数 {@code expected: <1> but was: <3>}（三段都是 true）；</li>
     * <li><b>K</b> / <b>L</b>：判据 {@link #hasNonZeroFirstLine} 恒真 / 把 left+hanging 也算缩进
     *     ⇒ 各红 1～2 条，全在「不该断」那一侧的用例上。</li>
     * </ul>
     * 📌 J 只红<b>计数</b>、H 只红<b>位置</b>，与 C-4c 的 G/H 同一条分工：
     * 「只有一行另起一页」这条断言抓的是<b>个数</b>，「另起一页的必须是第一行」抓的是<b>位置</b>，
     * 两条各管一半，谁也不能删
     */
    private static boolean splitOne(XWPFDocument document, XWPFParagraph source) {
        List<List<RunPiece>> lines = linesOf(source.getCTP());
        if (lines.size() < 2) {
            return false;
        }
        CTP sourceCtp = source.getCTP();
        CTPPr sourcePPr = sourceCtp.getPPr();
        int oldRunCount = sourceCtp.sizeOfRArray();
        int lastLine = lines.size() - 1;

        for (int i = 0; i < lastLine; i++) {
            XWPFParagraph inserted = insertBefore(document, source);
            if (inserted == null) {
                log.warn("[splitOne][插不进新段落（光标不在 body 里），这一段整段不动——"
                        + "它仍然是「一个段落里的多行」，后续各行齐左]");
                return false;
            }
            CTPPr copy = inserted.getCTP().addNewPPr();
            copy.set(sourcePPr);
            // 🔴 分页属性属于【整组的第一行】，而源段落现在装的是最后一行 ——
            //    所以它只留在 i == 0 那个副本上，其余副本与源段落（下面那一句）一律摘掉。
            //    🔴 两处必须一起摘，实测过漏掉任何一处的形状：只摘副本、留着源段落那一份，
            //    分页落在【最后一行】上（这一组从中间起页）；两处都不摘，
            //    每一行各自另起一页（变异 J：计数 expected <1> but was <3>）
            if (i > 0 && copy.isSetPageBreakBefore()) {
                copy.unsetPageBreakBefore();
            }
            writePieces(inserted, lines.get(i));
        }
        if (sourcePPr.isSetPageBreakBefore()) {
            sourcePPr.unsetPageBreakBefore();
        }

        // 源段落只留最后一行：先把它的 run 建出来（节点是从旧 run 里【搬】过来的），
        // 再把已经空掉的旧 run 逐个摘掉
        writePieces(source, lines.get(lastLine));
        for (int i = 0; i < oldRunCount; i++) {
            source.removeRun(0);
        }
        return true;
    }

    /**
     * 在 {@code source} 之前插一个空段落
     *
     * <p>🔴 「之前」是<b>实测</b>出来的：{@code XWPFDocument#insertNewParagraph} 先判
     * {@code isCursorInBody(cursor)}（光标的父节点必须是 {@code <w:body>}，不在就<b>返回 null</b>
     * 而不抛），再用 {@code cursor.beginElement("p", uri)} 在<b>光标当前停着的位置</b>插一个
     * {@code <w:p>}；而 {@code getCTP().newCursor()} 给出的光标停在源段落的<b>开始</b>处
     * ⇒ 新段落落在源段落之前
     *
     * <p>🔴 由此推出的那条<b>反直觉</b>的事实（我第一版注释写反了，是测试抓出来的）：
     * 连续往前插时，每一个新段落都落在「源段落之前那一片」的<b>末尾</b>，
     * 所以<b>插入顺序 == 最终文档顺序</b>，要顺着插；<b>倒着插会把话术整个读反</b>
     * （变异 H：{@code 第 0 行 expected: <第一段：…> but was: <第二段：…>}），
     * 而渲染成功、闸 B 全绿、复核全绿、残留为空
     *
     * <p>📌 教训：POI 的行为要么读到字节码、要么钉成断言，凭印象写进注释，
     * 下一个人会照着它做一个<b>反向</b>的错误设计
     *
     * @return 新段落；光标不在 body 里时 POI 返回 {@code null}（它不抛）
     */
    private static XWPFParagraph insertBefore(XWPFDocument document, XWPFParagraph source) {
        XmlCursor cursor = source.getCTP().newCursor();
        try {
            return document.insertNewParagraph(cursor);
        } finally {
            cursor.dispose();
        }
    }

    /**
     * 把一行的片段写进一个段落
     *
     * <p>🔴 一律走 {@code createRun()} 而不是 {@code CTP#addNewR()}：前者会把新 run
     * 同步进 {@link XWPFParagraph} 缓存的那份清单，后者不会 ——
     * 而缓存与 XML 不一致正是本类要求「排在所有 POI 对象模型处理之后」的那个原因，
     * 自己不要再造一个出来
     */
    private static void writePieces(XWPFParagraph paragraph, List<RunPiece> pieces) {
        for (RunPiece piece : pieces) {
            XWPFRun run = paragraph.createRun();
            CTR ctr = run.getCTR();
            if (piece.rPr() != null) {
                CTRPr copy = ctr.addNewRPr();
                copy.set(piece.rPr());
            }
            Node runNode = ctr.getDomNode();
            for (Node child : piece.nodes()) {
                // appendChild 是【搬】不是【拷】：节点从旧 run 上摘下来挂到新 run 上，
                // 所以旧 run 在这些片段都搬完之后必然是空的，可以直接摘掉
                runNode.appendChild(child);
            }
        }
    }

    /**
     * 把一个段落按 {@code <w:cr/>} 切成若干行，每行是若干个「带同一份 rPr 的片段」
     *
     * <p>🔴 切片必须在 <b>DOM 子节点的文档顺序</b>上做，不能用 {@code CTR} 的那些
     * {@code getTList()} / {@code getCrList()}：XmlBeans 按<b>元素类型</b>分组返回，
     * 「哪个 {@code <w:t>} 在哪个 {@code <w:cr/>} 之前」这个信息在那些清单里<b>没有</b>
     *
     * <p>🔴 {@code <w:rPr>} 单独取出来、<b>每一行都复制一份</b>：它是 run 的第一个子元素，
     * 而一行可能由好几个源 run 的片段拼成（一段正文里既有 poi-tl 渲出来的值、
     * 又有模板自己写死的字），漏了它的话断出来的行会丢掉字体与字号
     */
    private static List<List<RunPiece>> linesOf(CTP ctp) {
        List<List<RunPiece>> lines = new ArrayList<>();
        List<RunPiece> current = new ArrayList<>();
        lines.add(current);
        for (CTR run : ctp.getRList()) {
            CTRPr rPr = run.isSetRPr() ? run.getRPr() : null;
            List<Node> pending = new ArrayList<>();
            for (Node child : childrenOf(run.getDomNode())) {
                if (isW(child, "rPr")) {
                    continue;
                }
                if (isW(child, "cr")) {
                    flush(current, rPr, pending);
                    current = new ArrayList<>();
                    lines.add(current);
                    pending = new ArrayList<>();
                    continue;
                }
                pending.add(child);
            }
            flush(current, rPr, pending);
        }
        return lines;
    }

    private static void flush(List<RunPiece> line, CTRPr rPr, List<Node> pending) {
        if (!pending.isEmpty()) {
            line.add(new RunPiece(rPr, pending));
        }
    }

    /** 一段里的一个片段：一份要复制的 run 属性 + 若干要<b>搬走</b>的子节点 */
    private record RunPiece(CTRPr rPr, List<Node> nodes) {
    }

    private static List<Node> childrenOf(Node parent) {
        List<Node> sink = new ArrayList<>();
        NodeList list = parent.getChildNodes();
        for (int i = 0; i < list.getLength(); i++) {
            sink.add(list.item(i));
        }
        return sink;
    }

    private static boolean isW(Node node, String localName) {
        return node.getNodeType() == Node.ELEMENT_NODE
                && localName.equals(node.getLocalName())
                && W_NS.equals(node.getNamespaceURI());
    }

}
