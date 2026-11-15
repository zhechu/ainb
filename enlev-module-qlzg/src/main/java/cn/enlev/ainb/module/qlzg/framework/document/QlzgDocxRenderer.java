package cn.enlev.ainb.module.qlzg.framework.document;

import com.deepoove.poi.XWPFTemplate;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.XWPFDocument;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * poi-tl 渲染的两个入口：<b>渲</b>与<b>渲完再扫一遍</b>
 *
 * <h3>🔴 为什么渲染要返回结果对象，而不是抛异常</h3>
 * 两个调用方对同一个失败的处置<b>相反</b>：
 * <ul>
 * <li>闸 B 第 ③ 道（发布前的真渲染预演）要把失败<b>记成</b>
 *     {@code placeholder_closure_status = FAILED} 落库，好让评估师在页面上看见原因，
 *     而不是一次 500。抛异常的话这条路径要自己 try/catch 再转，
 *     而下一个人写 I4-d 时会照抄「不 catch」的那一半。</li>
 * <li>I4-d 出稿时失败必须<b>抛</b> {@code REPORT_RENDER_FAILED}，
 *     因为那时候没有页面可记，只有一份渲不出来的报告。</li>
 * </ul>
 * 所以这里只如实返回成与败，<b>由调用方决定</b>是记还是抛。
 *
 * <h3>🔴 为什么渲完还要扫一遍（{@link #residuals(byte[])}）</h3>
 * {@link QlzgPlaceholderScanner} 的差集（纸上有、渲染器不认）是<b>静态</b>推断出来的。
 * 而渲染后重扫是<b>动态</b>事实：产物里还剩几个 {@code {{}}} 对，一处不漏。
 * 两者本该一致，不一致就说明静态那一遍的判断错了 ——
 * 而这个错误的后果是「设计器说全部闭合、法定报告上印着 {@code {{building-area}}}」。
 * 闸 B 第 ③ 道<b>以动态那一遍为准</b>。
 *
 * <p>🔴 返回的是<b>每一次出现</b>而不是去重清单：同一个残留占位符在 40 页里印 12 次
 * 就是 12 条，因为评估师要在 Word 里改的是 12 处，只告诉他「有这么个东西」等于没告诉。
 *
 * <h3>🔴 渲染器<b>不</b>负责发现「模型里缺键」</h3>
 * poi-tl 默认的 {@code ValidErrorHandler} 是 {@code ClearHandler}：缺键被<b>清空</b>，
 * 纸上不留痕迹，于是 {@link #residuals(byte[])} 也扫不到它。
 * 「该给的字段没给」只能靠闸 B 的 ①② 两道静态校验与出稿期的字段完整性检查发现。
 * 别把渲染成功当成数据齐全。
 *
 * <h3>🔴 渲完还要把 poi-tl 凭空加出来的下划线摘掉</h3>
 * 「字面量 + 占位符」共处一个 run 时，poi-tl 切 run 会给每一段都加上模板里没有的下划线
 * （页眉的 {@code {{org_name}}　　报告编号：{{report_no}}} 是最典型的一处）。
 * 那是<b>每一份</b>导出报告上都看得见的版式改动，交给
 * {@link QlzgDocxUnderlineRepair} 复原；它同时记着<b>没修</b>的另一半
 * （{@code <w:b w:val="off"/>} 这类显式关闭会在新 run 上丢失）与不修的理由。
 * 那另一半在这里只做到「不静默」：见 {@link #styleLossRisk(byte[])}。
 *
 * <h3>🔴 渲完还要把「一个段落里的多行」断成多个段落</h3>
 * 话术 {@code content} 里的 {@code \n} 被 poi-tl 渲成同一个段落里的 {@code <w:cr/>}，
 * 而 {@code w:ind/@w:firstLine} 只缩进段落的<b>第一行</b> ——
 * 于是每段正文都排了两字首行缩进的模板，一段六行的话术在纸上是「第一行缩进、后五行齐左」。
 * 交给 {@link QlzgDocxParagraphSplitter}：它把这样的段落断成真段落，
 * 每一段各自拿到<b>模板自己</b>排的那个缩进（平台模板与机构自带模板各按各排的走，不分叉）。
 * 🔴 这一步必须排在摘下划线<b>之后</b>：断段会搬动 run，
 * 搬完之后 {@code XWPFParagraph} 缓存的 runs 清单与 XML 不再一致。
 *
 * @author 走进新时代
 */
@Slf4j
public final class QlzgDocxRenderer {

    /**
     * 模板正文/页眉/页脚里的「显式关闭」：{@code <w:b w:val="off"/>} 这一类
     *
     * <p>🔴 {@code w:val} 的四个假值都要认（{@code off} / {@code 0} / {@code false} / {@code none}），
     * 它们由 ECMA-376 的 {@code ST_OnOff} 定义：Word 自己写 {@code off}，
     * 而别的生产者（WPS、LibreOffice、python-docx）写 {@code 0} 或 {@code false}。
     * 只认 {@code off} 的话，一份 WPS 存的模板就探不出来。
     *
     * <p>🔴 长的备选分支写在前面：{@code bCs} 若排在 {@code b} 之后，
     * {@code <w:bCs w:val="off"/>} 会被 {@code b} 先吃掉、剩下的 {@code Cs w:val=…} 配不上，
     * 于是复杂文字脚本那一半永远探不出来。
     */
    private static final Pattern EXPLICIT_OFF = Pattern.compile(
            "<w:(bCs|iCs|dstrike|strike|b|i)(?:\\s[^>]*)?\\s+w:val=\"(?:off|0|false|none)\"");

    /**
     * {@code styles.xml} 里「把某个字符属性打开」的写法：裸标签（无 {@code w:val} 即为真）或显式真值
     */
    private static final Pattern STYLE_TURNS_ON = Pattern.compile(
            "<w:(bCs|iCs|dstrike|strike|b|i)(?:\\s*/|\\s+w:val=\"(?:on|1|true)\")");

    private QlzgDocxRenderer() {
    }

    /**
     * 渲染。🔴 不抛异常，成与败都在返回值里
     *
     * <p>🔴 只捕 {@code Exception}，<b>不</b>捕 {@code Error}：
     * POI 混版时的表现正是 {@code NoSuchMethodError} / {@code NoClassDefFoundError}
     * （本仓把 POI 全 artifact 钉死在 5.4.1 就是为了躲它，见 {@code enlev-dependencies}），
     * 把它吞成「渲染失败」会让一个依赖问题伪装成一个业务问题，
     * 排查方向会整个跑到模板内容上去。{@code Error} 要响亮地往上冒。
     *
     * @param templateBytes 模板的 docx 字节
     * @param model         渲染模型。🔴 必须<b>按符号</b>构造：
     *                      {@code {{#x}}} 要 {@code TableRenderData}、{@code {{@x}}} 要
     *                      {@code PictureRenderData}、{@code {{?x}}} 要 {@code List}，
     *                      给错类型会在 render 阶段抛 {@code RenderException}
     *                      （它不经过 {@code ValidErrorHandler}，换 handler 也拦不住）
     * @return 渲染结果；失败时 {@code bytes} 为 {@code null}
     */
    public static RenderOutcome render(byte[] templateBytes, Map<String, Object> model) {
        if (templateBytes == null || templateBytes.length == 0) {
            return RenderOutcome.failed("模板字节为空：模板文件可能没有真正存进存储，或取回来时被截断了");
        }
        if (model == null) {
            return RenderOutcome.failed("渲染模型为 null：至少要给一个空 Map。"
                    + "给 null 的话 poi-tl 抛的是 NullPointerException，看不出是哪个字段没给");
        }
        XWPFTemplate template = null;
        try {
            // 🔴 先只读探一遍模板：模板自己若带一个裸的 <w:u>（不带 w:val），
            // 就分不清产物里哪一处下划线是它排的、哪一处是 poi-tl 造的，
            // 此时宁可整份不复原也不能赌。判据与理由见 QlzgDocxUnderlineRepair 类注释
            boolean templateHasBareUnderline;
            try (XWPFDocument probe = QlzgDocxIo.open(templateBytes)) {
                templateHasBareUnderline = QlzgDocxUnderlineRepair.hasUnderlineWithoutVal(probe);
            }
            String styleLoss = styleLossRisk(templateBytes);
            template = XWPFTemplate.compile(new ByteArrayInputStream(templateBytes),
                    QlzgDocxIo.poiTlConfigure());
            template.render(model);
            if (templateHasBareUnderline) {
                log.warn("[render][模板里有不带 w:val 的 <w:u>，本次跳过下划线复原——"
                        + "分不清哪一处是模板自己排的，剥掉就是替评估师改法定文件的版式]");
            } else {
                int stripped = QlzgDocxUnderlineRepair.stripUnderlineWithoutVal(template.getXWPFDocument());
                if (stripped > 0) {
                    log.debug("[render][摘掉 poi-tl 凭空加出来的下划线 {} 处]", stripped);
                }
            }
            if (styleLoss != null) {
                log.warn("[render][{}]", styleLoss);
            }
            // 🔴 断段排在摘下划线【之后】：QlzgDocxParagraphSplitter 会搬动 run，
            // 搬完之后 XWPFParagraph 缓存的那份 runs 清单与底下的 XML 不再一致，
            // 在它之后再用 getRuns() 走一遍就会看到旧形状。次序写在它的类注释里
            int split = QlzgDocxParagraphSplitter.splitIndentedParagraphs(template.getXWPFDocument());
            if (split > 0) {
                log.debug("[render][{} 段多行话术已断成真段落，每一行都拿到模板自己排的首行缩进]", split);
            }
            // 🔴 用 write 而不是 writeAndClose：关闭统一交给下面的 finally，
            // 这样无论 write 抛不抛，close 都恰好发生一次（重复关 OPCPackage 会再抛一次，
            // 把真正的失败原因盖掉）
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            template.write(out);
            return RenderOutcome.ok(out.toByteArray());
        } catch (Exception e) {
            log.warn("[render][docx 渲染失败]", e);
            return RenderOutcome.failed(reasonOf(e));
        } finally {
            closeQuietly(template);
        }
    }

    /**
     * 扫一份<b>已经渲染完</b>的 docx，找出还留在纸上的占位符
     *
     * <p>🔴 判据是「产物里还有没有 {@code {{}}} 对」，<b>不</b>区分渲染器认不认：
     * 渲完之后还留着的，无论什么原因，都会被印在法定报告上。
     *
     * @throws IOException 产物不是合法 docx。🔴 这条抛出来而不是返回空清单 ——
     *                     渲染成功却产不出合法 docx 是内部不变量被破坏，
     *                     返回空清单会让闸 B 判成 PASSED，把坏模板放出去
     */
    public static List<QlzgPlaceholder> residuals(byte[] renderedBytes) throws IOException {
        try (XWPFDocument document = QlzgDocxIo.open(renderedBytes)) {
            return QlzgPlaceholderScanner.scan(document).occurrences();
        }
    }

    /**
     * 探一探这份模板会不会踩到 poi-tl 的<b>另一半</b>样式丢失：会就返回一句给人看的原因
     *
     * <p>🔴 缺陷本身（机制写在 {@link QlzgDocxUnderlineRepair} 类注释「没有修的另一半」）：
     * poi-tl 切 run 时用 {@code Boolean} 比较加粗 / 倾斜 / 删除线，而「显式关掉」
     * （{@code <w:b w:val="off"/>}）与「压根没写」在 POI 里都是 {@code false}，
     * 于是<b>源 run 上的显式关闭留住了、克隆出来的那几段 run 上丢了</b>。
     * 2026-11-05 用平台模板出稿实测：页眉那一个 run 被切成三个，
     * 第 1 个（源 run）的 {@code <w:b w:val="off"/>} 还在，第 2、3 个（克隆）没有。
     *
     * <p>🔴 丢了之后<b>看不看得见</b>取决于样式表，所以判据是两个条件<b>同时</b>成立：
     * 模板里有「显式关闭」，<b>且</b> {@code word/styles.xml} 里有把同一属性打开的样式。
     * 少任何一个都不报 —— 本仓的平台模板压根<b>没有</b> {@code styles.xml} 部件
     * （{@code QlzgPlatformTemplateFactory} 从零建文档时不生成它），
     * 加粗的默认值就是关，「显式关」与「没写」渲染结果相同，纸上看不出任何差别；
     * 而评估师自己上传的模板几乎一定带 {@code styles.xml}，
     * 一旦某个样式把加粗打开了，被替换进去的那几段就会<b>跟着变粗</b>，
     * 而同一个 run 里评估师手打的标签文字还是细的 —— 法定报告上一眼就能看出来。
     *
     * <p>🔴 为什么只 WARN、不顺手修：唯一可行的修法是段落级启发式
     * （「这一段里有人显式关了加粗，就给这一段每个 run 都补上」），
     * 而它会<b>连带把真正该加粗的 run 也关掉</b> —— 那些 run 恰恰是因为
     * <b>继承</b>样式才没有 {@code <w:b>} 元素的，补一个显式关闭等于强制它变细。
     * 把「可能变粗」换成「一定变细」不是修复，是换一个更贵的缺陷。
     * 精确的修法要么自己实现一遍 OOXML 的样式继承，要么让 poi-tl 别克隆 ——
     * 前者不该塞进出稿路径，后者要改上游。所以这里只保证它<b>不静默</b>。
     *
     * <p>🔴 走<b>原始 zip 字节</b>而不是 POI 对象模型：一是这个判断本来就该在
     * 「渲染前的模板」上做，与 {@link QlzgDocxUnderlineRepair} 那次只读探测同理
     * （经 poi-tl 的解析器走过一遍，run 结构就被就地重写了）；
     * 二是「{@code styles.xml} 里哪些样式真正<b>管到</b>了那个 run」要沿
     * {@code docDefaults → 表格样式 → 段落样式 → 字符样式 → 直接格式} 一路算下来，
     * 这里刻意<b>不算</b>：只要样式表里出现过一处「打开」就报。
     * 宁可多一条 WARN，也不要漏掉一份被改了字重的法定报告。
     *
     * <p>🔴 包内可见而不是 {@code private}：它是「字节进、判断出」的纯函数，
     * 守卫测试要直接调它 —— WARN 落在日志里、测试断言不到，
     * 把判据暴露出来才钉得住「什么情况报、什么情况不报」。
     *
     * @return 有风险时返回原因；没有风险、或模板读不出来时返回 {@code null}
     *         （读不出来不在这条路径上处置，随后 {@code XWPFTemplate.compile} 会给出真正的失败）
     */
    static String styleLossRisk(byte[] templateBytes) {
        String styles = null;
        List<String> explicitOff = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(templateBytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                boolean textPart = "word/document.xml".equals(name)
                        || name.matches("word/(header|footer)\\d*\\.xml");
                if (!textPart && !"word/styles.xml".equals(name)) {
                    continue;
                }
                String xml = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                if ("word/styles.xml".equals(name)) {
                    styles = xml;
                } else {
                    Matcher matcher = EXPLICIT_OFF.matcher(xml);
                    while (matcher.find()) {
                        explicitOff.add(name + " 的 <w:" + matcher.group(1) + ">");
                    }
                }
            }
        } catch (IOException e) {
            log.debug("[styleLossRisk][模板字节读不成 zip，跳过显式关闭探测]", e);
            return null;
        }
        if (styles == null || explicitOff.isEmpty()) {
            return null;
        }
        Set<String> turnedOn = new LinkedHashSet<>();
        Matcher matcher = STYLE_TURNS_ON.matcher(styles);
        while (matcher.find()) {
            turnedOn.add(matcher.group(1));
        }
        if (turnedOn.isEmpty()) {
            return null;
        }
        return "poi-tl 切 run 时会把源 run 上的「显式关闭」丢掉，克隆出来的那几段没有它。"
                + "模板里有 " + explicitOff.size() + " 处显式关闭（如 " + explicitOff.get(0) + "），"
                + "而 styles.xml 又把 " + turnedOn + " 打开了 —— "
                + "被替换进去的文字可能与评估师手打的文字字重不同。"
                + "本方法刻意不做修复：段落级补写会连带把真正该加粗的 run 关掉";
    }

    /**
     * 拼一段能落库、能给人看、也能塞进错误码消息的失败原因
     *
     * <p>🔴 剥掉控制字符：poi-tl 的消息里可能带占位符原文，而普通文本占位符的符号是
     * {@code '\0'}（见 {@link QlzgPlaceholder#sign()}）。那个 NUL 字节进了
     * {@code placeholder_closure_detail}（JSON 列）或 HTTP 响应体，
     * 前端会渲成一个看不懂的方框，而 grep 会把整个文件当二进制。
     */
    private static String reasonOf(Throwable e) {
        StringBuilder reason = new StringBuilder(e.getClass().getSimpleName());
        String message = e.getMessage();
        if (message != null && !message.isBlank()) {
            reason.append("：").append(message);
        }
        Throwable cause = e.getCause();
        if (cause != null && cause != e && cause.getMessage() != null
                && !Objects.equals(cause.getMessage(), message)) {
            reason.append("（根因 ").append(cause.getClass().getSimpleName())
                    .append("：").append(cause.getMessage()).append("）");
        }
        return reason.toString().replaceAll("[\\p{Cntrl}]", " ").trim();
    }

    private static void closeQuietly(XWPFTemplate template) {
        if (template == null) {
            return;
        }
        try {
            template.close();
        } catch (Exception e) {
            // 🔴 只记不抛：这里的失败发生在真正的结果已经算出来之后，
            // 抛出去会把「渲染成功」或「渲染失败的原因」整个盖掉
            log.warn("[closeQuietly][关闭 XWPFTemplate 失败]", e);
        }
    }

    /**
     * 一次渲染的结果
     *
     * <p>🔴 不变量：{@code success} 为真<b>当且仅当</b> {@code bytes} 非空。
     * 这条写进紧凑构造器而不是只写在文档里，是因为破坏它的后果很贵 ——
     * 调用方忘了判 {@code success} 就把 {@code bytes} 存进 {@code infra_file}，
     * 归档里躺着的是一份<b>半个</b>法定报告，而它与渲对的版本在列表页上长得一样。
     *
     * @param success       是否渲染成功
     * @param bytes         产物字节；失败时为 {@code null}
     * @param failureReason 失败原因；成功时为 {@code null}
     */
    public record RenderOutcome(boolean success, byte[] bytes, String failureReason) {

        public RenderOutcome {
            if (success && (bytes == null || bytes.length == 0)) {
                throw new IllegalArgumentException("渲染成功就必须有非空产物字节");
            }
            if (!success && bytes != null) {
                throw new IllegalArgumentException("渲染失败就不能带产物字节——"
                        + "带了的话调用方漏判 success 会把半个文件存进归档");
            }
        }

        static RenderOutcome ok(byte[] bytes) {
            return new RenderOutcome(true, bytes, null);
        }

        static RenderOutcome failed(String reason) {
            return new RenderOutcome(false, null, reason);
        }

    }

}
