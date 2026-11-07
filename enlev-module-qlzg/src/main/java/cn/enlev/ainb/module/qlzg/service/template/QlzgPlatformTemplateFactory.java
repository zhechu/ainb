package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleDemandedSections;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportTypeEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgDocxIo;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholder;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.apache.poi.xwpf.usermodel.XWPFHeaderFooter;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSimpleField;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * §11.17.4 来源 ①：<b>两份平台公共模板</b>（住宅抵押估价的技术报告 / 结果报告）的生成器
 *
 * <h3>🔴 为什么是「从 {@code section_schema} 生成」而不是把两份 .docx 塞进仓库</h3>
 * 塞进仓库的话，这两份字节就成了<b>第三份</b>「这个品类有哪些章节、哪些字段」的拷贝
 * （前两份是 {@code param_schema} 与 {@code section_schema}）。
 * 品类改了字段清单，仓库里那份 docx 不会跟着变，而它<b>不报错</b> ——
 * 表现是新机构复制公共模板、发布时闸 B 报一串 {@code MISSING_REQUIRED_FIELD}，
 * 而排查方向会跑到闸 B 上去。生成器只认 schema，schema 一改产物就跟着改。
 *
 * <h3>🔴 产物<b>必须能通过平台自己的闸 B</b>，这是本类唯一的硬约束</h3>
 * §11.17.4 的来源 ③「从公共模板复制为机构模板再改」被 V5 标成
 * 「🔴 这条路径要做得最顺 —— 大部分机构的真实需求是在你们模板上改个抬头」。
 * 而这条路径的第一步就是复制一份<b>能发布的</b>模板。所以本类与
 * {@link QlzgTemplateGateB} 共用同一个必填集判据（{@link QlzgTemplateGateB#requiredFieldsFor}），
 * 并且对「没有任何章节声明它」的必填字段做<b>补位</b>（见 {@link #FALLBACK_SECTION_CODE}）。
 *
 * <h3>🔴 四种语法里本类用了三种，刻意不用区块对</h3>
 * <ul>
 * <li>标量 {@code {{field_key}}}：每节声明的字段一行一个；</li>
 * <li>表格 {@code {{#case_table}}} / {@code {{#calc_table}}}：只在<b>技术报告</b>里；</li>
 * <li>图片 {@code {{@seal_image}}} / {@code {{@sign_image}}}：两份都放（D15⑥）；</li>
 * <li>🔴 区块对 {@code {{?sections}}}<b>不放</b>：区块对的意思是「章节由数据决定」，
 *     而 §11.17.1 把「章节存在与顺序」划给<b>平台</b>管 —— 一份章节由数据循环出来的模板
 *     等于把这条边界交出去了。而且评估师复制之后要「改两段免责声明」，
 *     区块体里的字改一次会同时改掉全部循环项，那不是他要的行为。</li>
 * </ul>
 *
 * <h3>⚠️ 版式是<b>最小可用</b>的，§17.4 要求的「顾问审版式」还欠着</h3>
 * 本类只设字体与字号（正文宋体五号、标题黑体加粗），<b>不设</b>页边距 / 纸张 / 行距 / 段距 /
 * 表格样式 —— 那些 §11.17.1 明确划给「平台不管」，Word 的默认值就是机构的默认值。
 * 🔴 所以「MVP 交付 2 份、且必须由顾问审过版式」这一条<b>没有完成</b>：
 * 顾问审的是版式，而版式在这里是空的。这一条如实记在提交信息里，不声称已交付。
 *
 * <h3>🔴 页码<b>不是</b>占位符，是 Word 自己的 {@code PAGE} 域</h3>
 * 与 §11.17.1「目录域由 Word 自己更新，平台不生成目录」同一条道理：
 * 平台不知道这份报告渲染出来有几页，Word 知道。
 * 做成 {@code {{page_no}}} 的话，要么每页都是同一个数（模型里只有一个值），
 * 要么得按页渲染 —— 而 poi-tl 是一次性渲染，做不到。
 *
 * @author 走进新时代
 */
@Slf4j
public final class QlzgPlatformTemplateFactory {

    /**
     * 补位节的章节码
     *
     * <p>🔴 取 {@code S99} 是为了不与 {@code section_schema} 里的任何码冲突
     * （种子里主干到 S15、子节到 S08-1）。它<b>刻意不在</b> {@code section_schema} 里 ——
     * 补位节不是一个真章节，它是「品类漏声明了几个必填字段」这件事的<b>可见痕迹</b>。
     * 把它写进 schema 的话，这件事就再也看不出来了。
     */
    public static final String FALLBACK_SECTION_CODE = "S99";

    public static final String FALLBACK_SECTION_TITLE = "其他必要信息";

    /**
     * 结果报告取的节 —— <b>两个来源里的第一个</b>，另一个是启用中的拦截规则
     *
     * <p>🔴 这一份是 §8.2 那张交付物表要的：⑥ 估价结果报告（13 项）≈ 节点 1–7 + 10 + 13 + 14，
     * ⑤ 估价的假设和限制条件 = 节点 9 + 12。加上 R28/R29 两条 BLOCK 读的 S11/S12，
     * 就是下面这十四节。
     *
     * <p>🔴🔴 而它<b>不足以让产物通过闸 B</b>。{@code QlzgTemplateGateB} 的 ② 有第二半
     * （{@link QlzgRuleDemandedSections}）：启用中的拦截规则要读哪一节，那一节就必须有位置。
     * 于是真正的判据是<b>两份清单取并集</b>，见 {@link #selectNodes}。
     * 只按这一份生成的产物就是实测到的那个形状：闸 B 报 R25 要的 S06 有 0/4 个位置、
     * R20 要的 S07A 有 0/5、S07B 有 0/4、R27 要的 S09 有 0/2，
     * <b>平台自己出的预置模板发布不了</b> —— 而 §11.17.4 把「从公共模板复制再改」
     * 标成要做得最顺的那条路，它在第一步就断掉。
     *
     * <p>⚠️ 换一个品类、章节码不是 S01–S15 时，这份清单会一个都匹配不上，
     * 于是结果报告的正文只剩「规则要的那几节 + 补位节」。那不是崩溃
     * （必填字段仍由补位兜住、闸 B 仍过），但产物是没用的 ——
     * 所以 {@link #selectNodes} 在这种情况下打 WARN。
     */
    private static final List<String> RESULT_SECTION_CODES =
            List.of("S01", "S02", "S03", "S04", "S05", "S06", "S07",
                    "S09", "S10", "S11", "S12", "S13", "S14");

    /** 技术报告才放测算过程表：结果报告是给委托方的，不放过程 */
    private static final String SECTION_MARKET_COMPARISON = "S07-1";

    private static final String SECTION_CONCLUSION = "S10";

    private static final String FONT_BODY = "宋体";

    private static final String FONT_HEADING = "黑体";

    private static final double SIZE_TITLE = 22d;
    private static final double SIZE_HEADING_1 = 14d;
    private static final double SIZE_HEADING_2 = 12d;
    private static final double SIZE_BODY = 10.5d;
    private static final double SIZE_HEADER_FOOTER = 9d;

    private QlzgPlatformTemplateFactory() {
    }

    /**
     * 一份生成好的公共模板
     *
     * @param reportType 交付物类型（{@code TECHNICAL} / {@code RESULT}）
     * @param docx       docx 字节，可直接上传 {@code infra_file}
     */
    public record Preset(QlzgReportTypeEnum reportType, byte[] docx) {
    }

    /**
     * 生成全部公共模板（当前是 2 份）
     *
     * <p>🔴 按 {@link QlzgReportTypeEnum#rendersFromDocxTemplate()} 过滤，
     * 而不是写死「TECHNICAL 和 RESULT」：{@code CALC_SHEET} 走 Excel 路径、
     * 没有 docx 模板，而将来新增一档 Word 交付物时它会自动进来。
     * 这与那个方法自己的判据（写成「不是 CALC_SHEET」而不是「是这两个」）是同一个用意
     *
     * @param ruleDemandedCodes 启用中的拦截规则要读的章节码，见 {@link #build}
     */
    public static List<Preset> buildAll(List<QlzgParamSchemaItem> paramSchema,
                                        QlzgSectionSchema sectionSchema,
                                        Set<String> ruleDemandedCodes) {
        List<Preset> presets = new ArrayList<>(2);
        for (QlzgReportTypeEnum type : QlzgReportTypeEnum.values()) {
            if (type.rendersFromDocxTemplate()) {
                presets.add(build(type, paramSchema, sectionSchema, ruleDemandedCodes));
            }
        }
        return presets;
    }

    /**
     * 生成一份
     *
     * @param reportType        {@code TECHNICAL} 或 {@code RESULT}
     * @param paramSchema       品类 {@code param_schema}，可空（空则正文只有章节标题与补位节）
     * @param sectionSchema     品类 {@code section_schema}，🔴 <b>不可空</b> ——
     *                          章节存在与顺序是平台管的第一件事，没有树就没有模板
     * @param ruleDemandedCodes 启用中的拦截规则<b>要读正文</b>的那些章节码，可空。
     *                          🔴 它由 {@code QlzgRuleDemandedSections} 从<b>规则表</b>反推，
     *                          与闸 B ② 的第二半用的是<b>同一次派生</b> ——
     *                          两边各写一份清单的话，「工厂放什么」与「闸 B 要什么」就会漂开，
     *                          而漂开的表现正是本类要消灭的那一个：
     *                          平台自己出的预置模板通不过平台自己的闸。
     *                          对 {@code TECHNICAL} 没有影响（那一份本来就放整棵树），
     *                          它只补 {@code RESULT} 那一份，见 {@link #selectNodes}
     */
    public static Preset build(QlzgReportTypeEnum reportType,
                               List<QlzgParamSchemaItem> paramSchema,
                               QlzgSectionSchema sectionSchema,
                               Set<String> ruleDemandedCodes) {
        if (reportType == null || !reportType.rendersFromDocxTemplate()) {
            throw new IllegalArgumentException("这一档交付物不从 docx 模板渲染：" + reportType);
        }
        if (sectionSchema == null) {
            throw new IllegalArgumentException("section_schema 为空，生成不了公共模板");
        }
        Map<String, QlzgParamSchemaItem> byKey = indexByKey(paramSchema);
        List<QlzgSectionSchema.Node> nodes =
                selectNodes(sectionSchema, reportType, ruleDemandedCodes);
        Set<String> emitted = new LinkedHashSet<>();
        try (XWPFDocument doc = new XWPFDocument()) {
            writeHeader(doc);
            writeTitle(doc, reportType);
            // 🔴 遍历的是一份<b>已经拍平</b>的清单（{@link QlzgSectionSchema#flatten()}
            //    的子集），标题层级取节点自己声明的 {@code level}。
            //    原先这里写的是「父节 + 它的 children」两层嵌套循环，而那份写法有两个毛病：
            //    ① 只认两层，品类哪天声明一个 level = 3 的节，它就<b>静默不出现</b>在产物里；
            //    ② 没法表达「结果报告要 S07 这一节、但不要它的五个方法子节」——
            //    而 §8.2 line 3004 把「节点 7 的子树展开」明确划给了技术报告（⑦）
            for (QlzgSectionSchema.Node node : nodes) {
                writeSection(doc, node, node.level(), byKey, emitted, reportType);
            }
            writeFallbackSection(doc, reportType, paramSchema, emitted);
            writeSignatureImages(doc);
            writeFooter(doc);
            return new Preset(reportType, QlzgDocxIo.toBytes(doc));
        } catch (IOException e) {
            // 🔴 抛 IllegalStateException 而不是 ServiceException：本类是纯函数、不认错误码，
            //    由调用方（模板 Service）翻译成 TEMPLATE_PLATFORM_GENERATE_FAILED
            throw new IllegalStateException(
                    "生成平台公共模板（" + reportType.getDescription() + "）失败", e);
        }
    }

    // ==================== 章节选取 ====================

    /**
     * 这一份产物要写哪几节，顺序 = {@link QlzgSectionSchema#flatten()} 的顺序（父在子前）
     *
     * <p>🔴 技术报告取<b>整棵树</b>；结果报告取 {@link #RESULT_SECTION_CODES}
     * 与 {@code ruleDemandedCodes} 的<b>并集</b>。并集里两份清单各管一件事，谁也不能替谁：
     * <ul>
     * <li>§8.2 那份管「一份结果报告<b>该记载什么</b>」—— 那 13 项记载事项；</li>
     * <li>规则那份管「一份结果报告<b>必须能过闸 C</b>」—— R20 要 S07A / S07B、
     *     R26 要 S08，这三节都不在 §8.2 line 3003 那个「≈ 节点 1–7 + 10 + 13 + 14」里，
     *     而它们是<b>启用中的 BLOCK</b>，缺了位置就是永远定不了稿。</li>
     * </ul>
     * 🔴 反过来，规则那份<b>不能</b>单独当判据：R24 是停用的，
     * 于是「规则要的」里没有 S04（价值类型），而 §8.2 的 13 项里明明有「价值定义」。
     * 只按规则生成的结果报告少一节法定记载事项，而闸 B 一声不响。
     *
     * <p>🔴 结果报告<b>不取子节</b>（S07-1…S07-5 五个方法推导、S08-1 实地查勘），
     * 除非某条启用中的拦截规则点名要它：§8.2 line 3004 把「节点 7 的子树展开
     * + 节点 8 的房地产分支」划给技术报告（⑦），而那正是两份产物差出来的三十几页。
     * 实测启用中的 11 条 SECTION 规则<b>没有一条</b>读子节的正文
     * （R17 的 {@code target_kind} 是 SECTION，而它的 expr 读的是 {@code materials.*}），
     * 所以那一条路今天是空跑的 —— 留着它是为了让机构自建一条
     * {@code sections.S07_1.textLen > 0} 的 BLOCK 规则时，公共模板跟着长出那一节，
     * 而不是又一次「闸 B 说要、工厂没放」
     */
    private static List<QlzgSectionSchema.Node> selectNodes(QlzgSectionSchema sectionSchema,
                                                            QlzgReportTypeEnum reportType,
                                                            Set<String> ruleDemandedCodes) {
        List<QlzgSectionSchema.Node> flat = sectionSchema.flatten();
        if (reportType != QlzgReportTypeEnum.RESULT) {
            return flat;
        }
        Set<String> wanted = new LinkedHashSet<>(RESULT_SECTION_CODES);
        if (ruleDemandedCodes != null) {
            wanted.addAll(ruleDemandedCodes);
        }
        List<QlzgSectionSchema.Node> selected = new ArrayList<>(wanted.size());
        for (QlzgSectionSchema.Node node : flat) {
            if (wanted.contains(node.code())) {
                selected.add(node);
            }
        }
        // 🔴 判据是「§8.2 那一半一个都没匹配上」，不是「一节都没选上」：
        //    只按后者判的话，一个章节码完全不同的品类会因为规则要的那几节匹配上了
        //    而<b>不打这条 WARN</b>，产物同样是不能用的，却看着像是正常的
        if (selected.stream().noneMatch(node -> RESULT_SECTION_CODES.contains(node.code()))) {
            log.warn("[selectNodes][结果报告公共模板一节都没选上 —— 品类的章节码与 {} 一个都不匹配，"
                            + "产物只剩规则要的那几节加补位节，不能用]", RESULT_SECTION_CODES);
        }
        return selected;
    }

    // ==================== 正文 ====================

    /**
     * 一个章节：标题 + 它声明的字段（一行一个）+ 该节该放的表格
     *
     * <p>🔴 字段的写法分两种，判据是「{@code param_schema} 里有没有它」：
     * <ul>
     * <li><b>有</b>：写成「中文名（单位）：{@code {{field_key}}}」。这类是标的属性与报告字段，
     *     值是一个数或一个短语，前面<b>必须</b>有标签，否则渲染出来是一行孤零零的「128.60」；</li>
     * <li><b>没有</b>：只写 {@code {{field_key}}}，不加标签。这类是章节散文
     *     （{@code purpose}、{@code subject_desc}、五个方法的推导链），
     *     它的值本身就是一整段话，而<b>章节标题就是它的标签</b>。
     *     实测住宅抵押品类的 70 个声明字段里有 <b>55 个</b>是这种。</li>
     * </ul>
     * 🔴 所以「没有中文名」不是缺陷、不需要 WARN，它是这个品类的<b>常态</b>。
     * 真要说缺陷，那是 {@code section_schema} 只存键、不存中文名 ——
     * 而补一份中文名清单是品类管理页（I19）的活，不是生成器的活。
     */
    private static void writeSection(XWPFDocument doc, QlzgSectionSchema.Node node, int level,
                                     Map<String, QlzgParamSchemaItem> byKey,
                                     Set<String> emitted, QlzgReportTypeEnum reportType) {
        heading(doc, level, node.code() + " " + node.title());
        for (String key : node.fieldKeys()) {
            QlzgParamSchemaItem item = byKey.get(key);
            body(doc, item == null ? placeholder(key) : labelOf(item) + "：" + placeholder(key));
            emitted.add(key);
        }
        writeTable(doc, node.code(), reportType);
    }

    /**
     * 🔴 技术报告的两张表：市场比较法一节放案例对比表，评估结论一节放测算过程表
     *
     * <p>放在这两节不是随便挑的 —— §11.17.2 给这两个键的说明就是「案例对比表、测算过程表」，
     * 而案例对比表的读者正在看市场比较法的推导，测算过程表的读者正在看结论怎么来的。
     */
    private static void writeTable(XWPFDocument doc, String sectionCode,
                                   QlzgReportTypeEnum reportType) {
        if (reportType != QlzgReportTypeEnum.TECHNICAL) {
            return;
        }
        if (SECTION_MARKET_COMPARISON.equals(sectionCode)) {
            body(doc, placeholder(QlzgTemplateModelKeys.TABLE_CASE));
        } else if (SECTION_CONCLUSION.equals(sectionCode)) {
            body(doc, placeholder(QlzgTemplateModelKeys.TABLE_CALC));
        }
    }

    /**
     * 🔴 补位节：把「必填、但没有任何章节声明它」的字段兜住
     *
     * <p>🔴🔴 这一节的存在是<b>实测</b>逼出来的，不是防御性编程。住宅抵押品类的
     * 16 个必填字段里，有 <b>4 个</b>（{@code built_year} 建成年份、{@code city_code} 城市、
     * {@code district_code} 区县、{@code usage} 规划用途）是 {@code SUBJECT_ATTR}
     * 却<b>不在任何章节的 {@code field_keys} 里</b>。照章节树生成出来的技术报告
     * 因此一个位置都没有给它们，闸 B ② 会报 4 条 {@code MISSING_REQUIRED_FIELD} ——
     * 于是<b>平台自己出的预置模板通不过平台自己的闸，永远发布不了</b>，
     * 而 §11.17.4 标成「要做得最顺」的那条复制路径在第一步就断掉。
     *
     * <p>🔴 正解是把这 4 个键写进 S03「评估对象和评估范围」的 {@code field_keys}
     * （它们描述的就是评估对象）。那要改品类的种子数据，是增量脚本的活；
     * 在那之前由这里补位，并打一条 WARN 让平台运维能看见。
     * 补位<b>不写进</b> {@code section_schema}，所以它不会污染章节树，
     * 也不会让 {@code qlzg_report_section} 多出一行没有来源的章节。
     */
    private static void writeFallbackSection(XWPFDocument doc, QlzgReportTypeEnum reportType,
                                             List<QlzgParamSchemaItem> paramSchema,
                                             Set<String> emitted) {
        List<QlzgParamSchemaItem> missing = new ArrayList<>();
        for (QlzgParamSchemaItem item : QlzgTemplateGateB.requiredFieldsFor(reportType, paramSchema)) {
            if (!emitted.contains(item.getKey())) {
                missing.add(item);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        heading(doc, 1, FALLBACK_SECTION_CODE + " " + FALLBACK_SECTION_TITLE);
        for (QlzgParamSchemaItem item : missing) {
            body(doc, labelOf(item) + "：" + placeholder(item.getKey()));
            emitted.add(item.getKey());
        }
        log.warn("[writeFallbackSection][公共模板({}) 有 {} 个必填字段没有任何章节声明它们，"
                        + "已补位到 {}：{} —— 正解是把它们写进 qlzg_category.section_schema "
                        + "对应章节的 field_keys]",
                reportType, missing.size(), FALLBACK_SECTION_CODE,
                missing.stream().map(QlzgParamSchemaItem::getKey).toList());
    }

    /**
     * 公章位与签名位
     *
     * <p>🔴 两份模板<b>都</b>放，而且渲染时<b>都不给数据</b> —— 这正是 D15⑥ 要的形状：
     * 「模板声明了公章位、发布不许报错、导出留空并记录『公章位已预留，签章功能在 I30』」。
     * 不放的话，I30 做签章时要回头改全部已发布的模板版本，而版本行是<b>不可变</b>的。
     *
     * <p>🔴 骑缝章（{@code qifeng_image}）<b>刻意不放</b>：它的位置是页边距上的绝对坐标，
     * 而 §11.17.1 把页边距划给「平台不管」。放在正文流里会得到一个盖在文字上的章。
     * 它归 I30 连同 {@code seal_position} 的相对坐标一起做。
     */
    private static void writeSignatureImages(XWPFDocument doc) {
        XWPFParagraph paragraph = paragraph(doc, ParagraphAlignment.RIGHT);
        run(paragraph, placeholder(QlzgTemplateModelKeys.IMAGE_SEAL), FONT_BODY, SIZE_BODY, false);
        paragraph = paragraph(doc, ParagraphAlignment.RIGHT);
        run(paragraph, placeholder(QlzgTemplateModelKeys.IMAGE_SIGN), FONT_BODY, SIZE_BODY, false);
    }

    // ==================== 页眉页脚 ====================

    /**
     * 页眉：机构名 + 报告编号
     *
     * <p>🔴 这两个键在 {@code param_schema}（42 项）与 {@code section_schema}（70 项）里
     * <b>都不存在</b>，但 §11.17.1 明确把「页眉页脚内容来源（机构名/报告编号/页码）」
     * 划给<b>平台</b>管。所以它们是 {@link QlzgTemplateModelKeys#REPORT_SCALARS} ——
     * 平台结构件，不需要 {@code field_mapping} 绑定（值来自 {@code qlzg_report}
     * 与机构行，不来自 {@code qlzg_report_field}）。
     * 不把它们收进结构件词表的话，<b>平台自己生成的页眉会被闸 B ① 判成 UNKNOWN_FIELD</b>
     */
    private static void writeHeader(XWPFDocument doc) {
        XWPFHeader header = doc.createHeader(HeaderFooterType.DEFAULT);
        XWPFParagraph paragraph = firstParagraph(header);
        paragraph.setAlignment(ParagraphAlignment.CENTER);
        run(paragraph, placeholder(QlzgTemplateModelKeys.REPORT_ORG_NAME) + "　　报告编号："
                + placeholder(QlzgTemplateModelKeys.REPORT_NO),
                FONT_BODY, SIZE_HEADER_FOOTER, false);
    }

    /**
     * 页脚：「第 N 页」，N 是 Word 的 {@code PAGE} 域
     *
     * <p>🔴 用域而不是占位符，理由见类注释。落地上是往段落里插一个
     * {@code <w:fldSimple w:instr="PAGE">}，里面放一个字面量 {@code 1} 作<b>缓存结果</b> ——
     * Word 打开时会重算，而在它重算之前（比如转 PDF 的那一步没开自动更新域）
     * 至少显示一个数，不是空白。
     * poi-tl <b>看不见</b>这个域（域内容不在普通 run 列表里），
     * 所以扫描器不会把它当成占位符，闸 B 也不会对它提任何要求。这两件事都是想要的
     */
    private static void writeFooter(XWPFDocument doc) {
        XWPFFooter footer = doc.createFooter(HeaderFooterType.DEFAULT);
        XWPFParagraph paragraph = firstParagraph(footer);
        paragraph.setAlignment(ParagraphAlignment.CENTER);
        run(paragraph, "第 ", FONT_BODY, SIZE_HEADER_FOOTER, false);
        CTSimpleField field = paragraph.getCTP().addNewFldSimple();
        field.setInstr("PAGE \\* MERGEFORMAT");
        field.addNewR().addNewT().setStringValue("1");
        run(paragraph, " 页", FONT_BODY, SIZE_HEADER_FOOTER, false);
    }

    // ==================== 措辞与低层写法 ====================

    /**
     * 🔴 拼一个占位符原文，<b>符号从 {@link QlzgTemplateModelKeys} 取</b>
     *
     * <p>不写死 {@code "#"} / {@code "@"}：符号写错的话 poi-tl 会拿表格策略去渲一个图片位，
     * 抛的是 {@code RenderException}（裹着 {@code ClassCastException}），
     * 而它<b>不经过</b> {@code ValidErrorHandler} —— 换 handler 既抓不到也压不住。
     * 让词表当唯一来源，闸 B ① 的 {@code WRONG_SIGN} 那道就永远抓不到本类的产物
     */
    private static String placeholder(String name) {
        String sign = QlzgTemplateModelKeys.requiredSignOf(name);
        return "{{" + (sign == null ? QlzgPlaceholder.SIGN_TEXT : sign) + name + "}}";
    }

    /**
     * 标签：中文名 + 单位
     *
     * <p>🔴 {@code unit = "%"} 的项<b>刻意不拼单位</b>：{@code storesFraction()} 那条约定说
     * 库里存的是小数、界面上显示的是百分数，而换算发生在<b>展示侧</b>（I4-d 的取值格式化）。
     * 这里再拼一个「（%）」的话，渲染出来会是「资本化率（%）：7.5%」—— 单位出现两次。
     * 🔴 于是这里定下一条 I4-d 必须遵守的契约：<b>除了 {@code %}，其余单位由模板携带，
     * 取值格式化不要再拼单位</b>
     */
    private static String labelOf(QlzgParamSchemaItem item) {
        String label = item.getLabel() == null || item.getLabel().isBlank()
                ? item.getKey() : item.getLabel();
        String unit = item.getUnit();
        if (unit == null || unit.isBlank() || item.storesFraction()) {
            return label;
        }
        return label + "（" + unit + "）";
    }

    private static Map<String, QlzgParamSchemaItem> indexByKey(List<QlzgParamSchemaItem> paramSchema) {
        Map<String, QlzgParamSchemaItem> byKey = new HashMap<>();
        if (paramSchema != null) {
            for (QlzgParamSchemaItem item : paramSchema) {
                if (item.getKey() != null && !item.getKey().isBlank()) {
                    byKey.putIfAbsent(item.getKey(), item);
                }
            }
        }
        return byKey;
    }

    private static void writeTitle(XWPFDocument doc, QlzgReportTypeEnum reportType) {
        XWPFParagraph paragraph = paragraph(doc, ParagraphAlignment.CENTER);
        run(paragraph, placeholder(QlzgTemplateModelKeys.REPORT_TITLE),
                FONT_HEADING, SIZE_TITLE, true);
        // 🔴 副标题写死交付物类型：{{report_title}} 是项目相关的（「XX 住宅抵押价值评估」），
        //    而「技术报告」/「结果报告」是模板相关的。两者不是一件事，
        //    合进一个占位符的话，改标题就会连带改掉交付物类型
        XWPFParagraph subtitle = paragraph(doc, ParagraphAlignment.CENTER);
        run(subtitle, reportType.getDescription(), FONT_HEADING, SIZE_HEADING_1, true);
    }

    private static void heading(XWPFDocument doc, int level, String text) {
        XWPFParagraph paragraph = paragraph(doc, ParagraphAlignment.LEFT);
        run(paragraph, text, FONT_HEADING,
                level == 1 ? SIZE_HEADING_1 : SIZE_HEADING_2, true);
    }

    private static void body(XWPFDocument doc, String text) {
        XWPFParagraph paragraph = paragraph(doc, ParagraphAlignment.LEFT);
        run(paragraph, text, FONT_BODY, SIZE_BODY, false);
    }

    private static XWPFParagraph paragraph(XWPFDocument doc, ParagraphAlignment alignment) {
        XWPFParagraph paragraph = doc.createParagraph();
        paragraph.setAlignment(alignment);
        return paragraph;
    }

    /**
     * 🔴 页眉 / 页脚的<b>第一段</b>可能已经存在（{@code createHeader} 建的），
     * 也可能不存在 —— 两种情况都要能走，所以取不到就自己建一段。
     * 直接 {@code getParagraphArray(0)} 的话，遇到空页眉会 NPE，
     * 而那是「生成的模板打不开」，不是「生成的模板不好看」
     */
    private static XWPFParagraph firstParagraph(XWPFHeaderFooter owner) {
        List<XWPFParagraph> existing = owner.getParagraphs();
        return existing.isEmpty() ? owner.createParagraph() : existing.get(0);
    }

    private static void run(XWPFParagraph paragraph, String text, String font,
                            double size, boolean bold) {
        XWPFRun run = paragraph.createRun();
        run.setText(text);
        run.setFontFamily(font);
        run.setFontSize(size);
        run.setBold(bold);
    }

}
