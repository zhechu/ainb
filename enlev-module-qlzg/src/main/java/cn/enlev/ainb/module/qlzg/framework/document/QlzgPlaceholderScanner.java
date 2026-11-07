package cn.enlev.ainb.module.qlzg.framework.document;

import com.deepoove.poi.config.Configure;
import com.deepoove.poi.config.GramerSymbol;
import com.deepoove.poi.resolver.TemplateResolver;
import com.deepoove.poi.template.BlockTemplate;
import com.deepoove.poi.template.ElementTemplate;
import com.deepoove.poi.template.MetaTemplate;
import org.apache.poi.xwpf.model.XWPFHeaderFooterPolicy;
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

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 占位符扫描器 —— 模板设计器第 ② 步「自动识别」的全部实现
 *
 * <h3>🔴🔴 扫两遍，<b>差集</b>才是要报给人的东西</h3>
 * <ul>
 * <li><b>A 遍（权威）</b>：poi-tl 自己的 {@link TemplateResolver}。它认出来的，
 *     渲染时一定会被处理。这一遍<b>不由本仓实现</b>，为的是「扫描器说的」与
 *     「渲染器做的」永远是同一套代码 —— 自己写一份正则去猜 poi-tl 认什么，
 *     猜错的表现是「设计器说全部闭合、渲染出来纸上还留着 {@code {{x}}}」。</li>
 * <li><b>B 遍（字面量）</b>：把每个段落的 run 文本拼起来，按 {@code {{} / {@code }}}
 *     配对扫出人眼看得见的全部占位符，并给出位置。</li>
 * </ul>
 * 🔴 <b>B − A</b> 就是「写在模板里、渲染器不认、于是会原样印在法定报告上」的那批。
 *
 * <h3>🔴 实测改判：V5 §11.17.2 说的「跨 run 拆裂 poi-tl 扫不到」在 1.12.2 上<b>不成立</b></h3>
 * 实测（{@code QlzgPlaceholderScannerTest}）：把 {@code &#123;&#123;} / {@code building_} /
 * {@code area&#125;&#125;} 拆成三个 run，{@code TemplateResolver} <b>照样认出来</b>
 * （它自己会合并 run）；页眉、页脚、表格单元格、嵌套表格里的占位符也<b>都在</b>
 * 它的扫描范围内。
 *
 * <p>🔴 真正静默失效的是<b>名字语法</b>：poi-tl 的默认名字正则是
 * {@code ((#)?[\w\u4e00-\u9fa5]+(\.[\w\u4e00-\u9fa5]+)*)?}，于是
 * {@code {{building-area}}}（连字符）、{@code {{ right_type }}}（空格）、
 * {@code {{building_area&#125;}（少一个右括号）三者<b>都扫不到</b>，
 * 渲染后<b>原样留在纸上</b>，且全程不抛异常、不打日志。
 *
 * <p>🔴 所以 V5 §11.17.3 那个「一键规整占位符」按钮被<b>改判</b>了：
 * 它原本的职责是「把跨 run 的占位符合并成单一 run」，而实测 <b>poi-tl 自己就会合并</b> ——
 * 作为 {@code resolveDocument} 的副作用、就地改文档（见 {@link #scan}）。
 * 于是那个按钮的实现只有三行（扫一遍再存回去），但代价是<b>run 级格式被重新分配</b>：
 * 评估师看见自己加粗的地方不粗了，会认为是平台弄坏了他排好的模板。
 * 剩下真正要修的是名字语法，其中只有「剥空格」是无歧义的，
 * 「连字符改下划线」<b>换了字段身份</b>（两个键在库里是不同的东西）。
 * 于是本仓<b>不去重写评估师上传的 docx</b>，只给出
 * {@link QlzgPlaceholder#suggestion() 建议写法}与精确位置，让他自己在 Word 里改。
 * 🔴 这条边界与 §11.17.1 是同一条：平台<b>不管</b>字体、字号、行距与 run 结构，
 * 而服务端改 run 就是在动版式 —— 改坏一处格式，比留着一个没闭合的占位符贵得多。
 *
 * <h3>🔴 为什么位置信息由 B 遍给</h3>
 * poi-tl 的 {@code MetaTemplate} 不带「第几段」这类信息，它只带 {@code source} 原文。
 * 而设计器要把问题<b>指给评估师看</b>（「页眉里那个 {@code {{report no}}} 有空格」），
 * 没有位置就只能让他自己在 40 页里找。两遍用 {@code source} 串连接，
 * 这个连接是可靠的：<b>可见性只取决于名字写法</b>，同一个 {@code source}
 * 在文档任何位置的可渲染性都一样。
 *
 * @author 走进新时代
 */
public final class QlzgPlaceholderScanner {

    private QlzgPlaceholderScanner() {
    }

    /**
     * 扫描一份已打开的 docx
     *
     * <p>🔴🔴 本方法<b>会就地重写 run 结构</b>，而且这是 poi-tl 干的、本仓拦不住：
     * A 遍的 {@code TemplateResolver.resolveDocument} 为了认出跨 run 的占位符，
     * 会先把 run 重切成「一个占位符独占一个 run」。实测
     * {@code [建筑面积为&#123;&#123;, building_, area&#125;&#125;平方米]} 扫完变成
     * {@code [建筑面积为, &#123;&#123;building_area&#125;&#125;, 平方米]} ——
     * 文字一个字不差，但加粗 / 倾斜这些 <b>run 级格式被重新分配到了别的 run 上</b>
     * （{@code QlzgDocxRendererTest#扫描改动run结构但不改文字()} 钉着这条）。
     *
     * <p>🔴 所以：<b>扫过的文档绝不能序列化存回去</b>。那等于平台悄悄改了评估师排好的版式，
     * 而 §11.17.1 明确划了这条界（平台不管字体、字号、行距与 run 结构）。
     * 本仓的形状是「扫描收<b>文档</b>、渲染收<b>字节</b>」，两条路各自从原始字节开一份文档，
     * 被重切的那一份用完就丢。加新的调用方时要守住这一点。
     *
     * <p>本方法不关闭文档：谁开的谁关。
     */
    public static ScanResult scan(XWPFDocument document) {
        if (document == null) {
            throw new IllegalArgumentException("docx 文档为空");
        }
        Grammar grammar = Grammar.fromPoiTl();
        Set<String> rendererSources = resolveWithPoiTl(document);
        XWPFHeaderFooterPolicy policy = document.getHeaderFooterPolicy();
        List<QlzgPlaceholder> occurrences = new ArrayList<>();
        Counter counter = new Counter();
        for (IBodyElement element : document.getBodyElements()) {
            collectFromBodyElement(element, "正文", counter, grammar, rendererSources, occurrences);
        }
        for (XWPFHeader header : document.getHeaderList()) {
            // 🔴 每个页眉【自己】一个计数器，理由见 Counter 的类注释
            collectFromHeaderFooter(header, regionLabel("页眉", policy, header), new Counter(),
                    grammar, rendererSources, occurrences);
        }
        for (XWPFFooter footer : document.getFooterList()) {
            collectFromHeaderFooter(footer, regionLabel("页脚", policy, footer), new Counter(),
                    grammar, rendererSources, occurrences);
        }
        return new ScanResult(Collections.unmodifiableList(occurrences));
    }

    /**
     * 🔴 页眉 / 页脚的<b>区域名</b>，多份时要能区分开
     *
     * <p>一个 docx 最多有三份页眉（默认 / 首页 / 偶数页），Word 里它们是三个不同的编辑区。
     * 都叫「页眉」的话，评估师照着「页眉第 1 段」去改，改的可能是另一份。
     *
     * <p>🔴 默认的<b>不加</b>后缀：绝大多数模板只有一份页眉，
     * 给它挂一个「（默认）」只是让每一句诊断都多四个字，而它没有消除任何歧义。
     *
     * <p>🔴 {@code XWPFHeaderFooter} 自己<b>没有</b>暴露它是哪一种（实测 5.4.1 的方法清单），
     * 只能拿 {@link XWPFHeaderFooterPolicy} 的三个 getter 逐个比<b>同一性</b>。
     * {@code policy} 可能为 {@code null}（文档里一个页眉页脚都没有 —— 那时候本方法也不会被调），
     * 拿不到就退回不带后缀的名字：宁可少一个区分度，也不要为了一句诊断去构造一个策略对象。
     */
    private static String regionLabel(String region, XWPFHeaderFooterPolicy policy,
                                      XWPFHeaderFooter holder) {
        if (policy == null) {
            return region;
        }
        if (holder == policy.getFirstPageHeader() || holder == policy.getFirstPageFooter()) {
            return region + "（首页）";
        }
        if (holder == policy.getEvenPageHeader() || holder == policy.getEvenPageFooter()) {
            return region + "（偶数页）";
        }
        return region;
    }

    /**
     * A 遍：问 poi-tl 自己认哪些
     *
     * <p>🔴 本方法<b>会就地重写 run</b>（poi-tl 的 resolver 干的），后果与约束见 {@link #scan}。
     *
     * <p>🔴 区块对要<b>递归</b>，且 {@code endMark}（{@code {{/sections}}}）必须一起收：
     * 它在 {@code resolveDocument} 返回的顶层清单里<b>不出现</b>，只挂在
     * {@code BlockTemplate} 上。漏收的话每一条区块对的收尾都会被误报成
     * 「渲染器不认」，而那是<b>假红</b> —— 评估师照提示去改一个本来正确的模板，
     * 改坏版式的概率远大于改对的概率。
     */
    private static Set<String> resolveWithPoiTl(XWPFDocument document) {
        List<MetaTemplate> resolved = new TemplateResolver(QlzgDocxIo.poiTlConfigure())
                .resolveDocument(document);
        Set<String> sources = new LinkedHashSet<>();
        collectMetaTemplates(resolved, sources);
        return sources;
    }

    private static void collectMetaTemplates(List<MetaTemplate> templates, Set<String> sink) {
        for (MetaTemplate template : templates) {
            if (template instanceof BlockTemplate block) {
                if (block.getStartMark() != null) {
                    sink.add(block.getStartMark().getSource());
                }
                if (block.getEndMark() != null) {
                    sink.add(block.getEndMark().getSource());
                }
                collectMetaTemplates(block.getTemplates(), sink);
            } else if (template instanceof ElementTemplate element) {
                sink.add(element.getSource());
            }
        }
    }

    private static void collectFromHeaderFooter(XWPFHeaderFooter holder, String where, Counter counter,
                                                Grammar grammar, Set<String> rendererSources,
                                                List<QlzgPlaceholder> sink) {
        for (IBodyElement element : holder.getBodyElements()) {
            collectFromBodyElement(element, where, counter, grammar, rendererSources, sink);
        }
    }

    private static void collectFromBodyElement(IBodyElement element, String where, Counter counter,
                                               Grammar grammar, Set<String> rendererSources,
                                               List<QlzgPlaceholder> sink) {
        if (element instanceof XWPFParagraph paragraph) {
            String location = where + "第 " + counter.nextParagraph() + " 段";
            collectFromText(paragraphText(paragraph), location, grammar, rendererSources, sink);
        } else if (element instanceof XWPFTable table) {
            collectFromTable(table, where + "表格 " + counter.nextTable(), grammar, rendererSources, sink);
        }
    }

    private static void collectFromTable(XWPFTable table, String where, Grammar grammar,
                                         Set<String> rendererSources, List<QlzgPlaceholder> sink) {
        int rowNo = 0;
        for (XWPFTableRow row : table.getRows()) {
            rowNo++;
            int cellNo = 0;
            for (XWPFTableCell cell : row.getTableCells()) {
                cellNo++;
                String location = where + " 第 " + rowNo + " 行第 " + cellNo + " 列";
                // 🔴 单元格里的段落与嵌套表格都要走：案例对比表的单元格里可以再有表
                for (IBodyElement element : cell.getBodyElements()) {
                    if (element instanceof XWPFParagraph paragraph) {
                        collectFromText(paragraphText(paragraph), location, grammar, rendererSources, sink);
                    } else if (element instanceof XWPFTable nested) {
                        collectFromTable(nested, location + " 内嵌表", grammar, rendererSources, sink);
                    }
                }
            }
        }
    }

    /**
     * 🔴 拼接<b>全部 run</b> 的文本，而不是取 {@code paragraph.getText()}
     *
     * <p>两者在这里等价（{@code getText()} 也是拼 run），但显式拼接把
     * 「跨 run 的占位符要被当成一个整体看见」这件事写在代码里，
     * 而不是隐含在 POI 的实现里 —— 后者哪天变了，本方法会跟着变，
     * 而 A 遍（poi-tl 的 resolver）不会，于是差集会凭空多出一批假红。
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

    /**
     * B 遍：在一段文本里按 {@code {{} / {@code }}} 配对
     *
     * <p>🔴 <b>不用</b>一个「匹配完整占位符」的正则：那种正则天然看不见
     * {@code {{building_area&#125;}（少一个右括号）这类<b>残缺</b>写法，
     * 而残缺写法恰恰是评估师手打时最常见的，且它同样会原样印出来。
     * 这里手工配对，配不上就如实报「没闭合」。
     */
    private static void collectFromText(String text, String location, Grammar grammar,
                                        Set<String> rendererSources, List<QlzgPlaceholder> sink) {
        if (text == null || text.isEmpty()) {
            return;
        }
        int cursor = 0;
        while (cursor < text.length()) {
            int openAt = text.indexOf(grammar.open(), cursor);
            int closeAt = text.indexOf(grammar.close(), cursor);
            if (openAt < 0 && closeAt < 0) {
                return;
            }
            // 🔴 先出现的是孤立的右括号：它自己就会被印出来
            if (openAt < 0 || (closeAt >= 0 && closeAt < openAt)) {
                sink.add(grammar.placeholder(grammar.close(), location, false, List.of(
                        "有一个多余的 " + grammar.close() + "，它前面没有配对的 " + grammar.open())));
                cursor = closeAt + grammar.close().length();
                continue;
            }
            int innerStart = openAt + grammar.open().length();
            int endAt = text.indexOf(grammar.close(), innerStart);
            if (endAt < 0) {
                sink.add(grammar.placeholder(text.substring(openAt), location, false, List.of(
                        grammar.open() + " 后面没有配对的 " + grammar.close()
                                + "，poi-tl 不会把它当占位符，这段花括号会原样印在报告上")));
                return;
            }
            String source = text.substring(openAt, endAt + grammar.close().length());
            boolean visible = rendererSources.contains(source);
            sink.add(grammar.placeholder(source, location, visible,
                    visible ? List.of() : grammar.diagnose(source)));
            cursor = endAt + grammar.close().length();
        }
    }

    /**
     * 段落与表格的编号器
     *
     * <p>🔴🔴 <b>一个区域一个实例</b>：正文一份、每个页眉一份、每个页脚一份。
     * 之前是全文档共用一份、页眉页脚<b>接着</b>正文往下数，那份注释的理由是
     * 「两处都叫『第 1 段』的话评估师会改错地方」—— 理由是错的：
     * 区域名（「正文」/「页眉」）本来就在字符串里，从来不会重名。
     *
     * <p>🔴 而接着编号的<b>实际后果</b>是编号<b>没法用</b>：一份 33 段正文的模板，
     * 它页眉里唯一的占位符会被报成「页眉第 34 段」，
     * 而那个页眉<b>只有 1 段</b>。评估师照着提示去数第 34 段，数不到，
     * 于是认为平台在胡说 —— 而 §11.17.3 第 ② 条要的恰恰是「当场告诉他改哪里」。
     * 这条是实测钉住的，见 {@code QlzgPlatformTemplateFactoryTest#页眉页脚与标题()}。
     */
    private static final class Counter {

        private int paragraphs;
        private int tables;

        int nextParagraph() {
            return ++paragraphs;
        }

        int nextTable() {
            return ++tables;
        }

    }

    /**
     * poi-tl 的语法约定（前后缀、符号表、名字正则）在本仓的<b>唯一</b>读出口
     *
     * <p>🔴 全部取自 {@link QlzgDocxIo#poiTlConfigure()} 与 {@link GramerSymbol}，
     * 一个字面量都不写死。写死一份 {@code "{{"}} / {@code "}}" 的话，
     * 哪天为了躲开与 Word 域代码冲突而改了前后缀，扫描器会照旧扫、
     * 渲染器按新约定渲，两边都不报错，产物里全是没被替换的字面量。
     */
    static final class Grammar {

        /**
         * 🔴 只用于生成<b>人读的诊断</b>，不用于判断可见性（那是 A 遍的事）：
         * 字母、数字、下划线、中文、点号 —— 与 poi-tl 的
         * {@code Configure#DEFAULT_GRAMER_REGEX} 同源。
         * 🔴 刻意<b>不</b>把连字符与空格放进来，放进来的话诊断就会说
         * 「这个名字合法」，而渲染器仍然跳过它。
         */
        private static final String LEGAL_NAME_CHARS =
                "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_.";

        private final String open;
        private final String close;
        private final List<Character> signs;

        private Grammar(String open, String close, List<Character> signs) {
            this.open = open;
            this.close = close;
            this.signs = signs;
        }

        static Grammar fromPoiTl() {
            // 🔴 走 QlzgDocxIo 那个唯一读出口，不是自己调 Configure.createDefault()：
            // 渲染器读的是同一份，改前后缀才会两边一起改
            Configure configure = QlzgDocxIo.poiTlConfigure();
            List<Character> signs = new ArrayList<>();
            for (GramerSymbol symbol : GramerSymbol.values()) {
                // 🔴 TEXT 的符号是 '\0'，它不是「写在纸上的字符」，不能拿去做前缀匹配
                if (symbol.getSymbol() != '\0') {
                    signs.add(symbol.getSymbol());
                }
            }
            return new Grammar(configure.getGramerPrefix(), configure.getGramerSuffix(),
                    Collections.unmodifiableList(signs));
        }

        String open() {
            return open;
        }

        String close() {
            return close;
        }

        /**
         * 从原文里取出符号。普通文本占位符返回空串
         *
         * <p>🔴 归一成空串而不是 {@code '\0'}：那个 NUL 字节进了
         * {@code placeholder_closure_detail}（JSON 列）或 HTTP 响应体，
         * 就会变成一个看不见的控制字符，见 {@link QlzgPlaceholder#sign()}。
         */
        String signOf(String source) {
            String inner = innerOf(source);
            if (inner.isEmpty()) {
                return QlzgPlaceholder.SIGN_TEXT;
            }
            char first = inner.charAt(0);
            return signs.contains(first) ? String.valueOf(first) : QlzgPlaceholder.SIGN_TEXT;
        }

        String nameOf(String source) {
            String inner = innerOf(source);
            String sign = signOf(source);
            return sign.isEmpty() ? inner : inner.substring(Math.min(sign.length(), inner.length()));
        }

        String innerOf(String source) {
            String inner = source;
            if (inner.startsWith(open)) {
                inner = inner.substring(open.length());
            }
            if (inner.endsWith(close) && inner.length() >= close.length()) {
                inner = inner.substring(0, inner.length() - close.length());
            }
            return inner;
        }

        QlzgPlaceholder placeholder(String source, String location, boolean visible, List<String> diagnostics) {
            String sign = signOf(source);
            return new QlzgPlaceholder(source, sign, nameOf(source), location, visible, diagnostics,
                    visible ? null : suggest(source, sign));
        }

        /**
         * 给出「应该写成什么」，但<b>不代替评估师改文件</b>
         *
         * <p>🔴 只有两类改动敢建议：剥掉名字两侧的空白、把连字符换成下划线。
         * 后者<b>换了字段身份</b>（{@code building-area} 与 {@code building_area}
         * 在库里是两个键），所以它永远只是建议，由人决定 ——
         * 而诊断文案里必须把这一点说出来。
         *
         * @return 建议写法；无从建议（例如花括号根本没闭合）时返回 {@code null}
         */
        private String suggest(String source, String sign) {
            String inner = innerOf(source);
            if (inner.isBlank() || !source.startsWith(open) || !source.endsWith(close)) {
                return null;
            }
            String body = inner.substring(sign.length()).trim().replace('-', '_');
            return body.isEmpty() ? null : open + sign + body + close;
        }

        /**
         * 生成人读的原因清单 —— 🔴 <b>只解释，不判定</b>（判定权在 A 遍）
         */
        List<String> diagnose(String source) {
            String inner = innerOf(source);
            List<String> reasons = new ArrayList<>();
            if (inner.isBlank()) {
                reasons.add(open + close + " 是空的，里面要有字段名");
                return reasons;
            }
            String sign = signOf(source);
            String body = inner.substring(sign.length());
            if (!body.equals(body.trim())) {
                reasons.add("名字两侧有空格：poi-tl 的名字语法不接受空格，请写成 "
                        + open + sign + body.trim() + close);
                body = body.trim();
            }
            if (body.indexOf('-') >= 0) {
                reasons.add("名字里有连字符：poi-tl 只接受字母、数字、下划线、中文与点号。"
                        + "常见原因是把 field_key 里的下划线写成了连字符 —— 注意改成下划线"
                        + "等于换了一个字段，要先确认右边字段树里确实有那个键");
            }
            List<String> illegal = new ArrayList<>();
            for (char c : body.toCharArray()) {
                if (c != '-' && LEGAL_NAME_CHARS.indexOf(c) < 0 && !Character.isLetterOrDigit(c)
                        && !illegal.contains(String.valueOf(c))) {
                    illegal.add(String.valueOf(c));
                }
            }
            if (!illegal.isEmpty()) {
                reasons.add("名字里有 poi-tl 不认的字符 " + illegal
                        + "：它只接受字母、数字、下划线、中文与点号");
            }
            if (reasons.isEmpty()) {
                reasons.add("poi-tl 的解析器没有认出 " + source + "，它会被当成普通文字原样印出来");
            }
            return reasons;
        }

    }

    /**
     * 一份扫描结果
     *
     * @param occurrences 按文档顺序的<b>每一次</b>出现（同一个占位符在 40 页里可能出现十几次）
     */
    public record ScanResult(List<QlzgPlaceholder> occurrences) {

        /**
         * 按原文分组，保持首次出现顺序 —— 设计器第 ③ 步三栏工作台的左栏就是它
         */
        public Map<String, List<QlzgPlaceholder>> bySource() {
            Map<String, List<QlzgPlaceholder>> grouped = new LinkedHashMap<>();
            for (QlzgPlaceholder item : occurrences) {
                grouped.computeIfAbsent(item.source(), key -> new ArrayList<>()).add(item);
            }
            return grouped;
        }

        /**
         * 去重后的占位符清单（每个原文一条，位置取首次出现处）
         */
        public List<QlzgPlaceholder> distinct() {
            List<QlzgPlaceholder> result = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();
            for (QlzgPlaceholder item : occurrences) {
                if (seen.add(item.source())) {
                    result.add(item);
                }
            }
            return result;
        }

        /**
         * 🔴 B − A：渲染器不认的那些。非空即「会原样印出来」
         */
        public List<QlzgPlaceholder> invisible() {
            return distinct().stream().filter(item -> !item.rendererVisible()).toList();
        }

        public int totalOccurrences() {
            return occurrences.size();
        }

    }

}
