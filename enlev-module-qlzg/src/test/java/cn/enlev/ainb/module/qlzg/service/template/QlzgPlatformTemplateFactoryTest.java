package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleFactKeys;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportTypeEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholder;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholderScanner;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFStyles;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;

import java.io.ByteArrayInputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgPlatformTemplateFactory} 的行为钉
 *
 * <h3>🔴 本测试最重要的那一条是「预置模板能通过平台自己的闸 B」</h3>
 * 见 {@link #技术报告预置模板通过闸B三道()}。它不是「测一下生成器没崩」，
 * 而是钉住 §11.17.4 来源 ③（「从公共模板复制为机构模板再改」，V5 标成「要做得最顺」）
 * 的<b>第一步能不能走通</b>：一份通不过闸 B 的预置模板，复制过去也发布不了，
 * 而评估师会认为是自己的操作错了。
 *
 * <h3>🔴 夹具刻意复刻了实产品类的三个「反直觉」事实</h3>
 * <ol>
 * <li><b>章节声明的字段大多不在 {@code param_schema} 里</b>（实测 70 个里 55 个）：
 *     夹具里 {@code client_name} / {@code subject_desc} / {@code amount_in_words}
 *     / {@code seal} 都是这种。它们<b>是</b>合法字段（§10.4：两本字典的并集），
 *     所以渲染出来必须是正文样例、<b>不能</b>是「【未知字段】」；</li>
 * <li><b>有必填字段不被任何章节声明</b>（脚本 35 之前实测 4 个：{@code built_year}
 *     / {@code city_code} / {@code district_code} / {@code usage}）：夹具里是
 *     {@code built_year} 与 {@code usage}，它们必须落到补位节里（内部码 {@code S99}，
 *     🔴 纸上<b>不印</b>它，见 {@link #必填字段无章节声明时补位()}），否则闸 B ② 会红。
 *     🔴 这两个孤儿在<b>种子落地之后就不存在了</b>（脚本 35 把它们收进 S03 的
 *     {@code field_keys}），而夹具<b>刻意保留</b>：补位节是「又有键漏声明」这件事
 *     <b>唯一</b>的可见落点，而一条没有测试覆盖的兜底路径会在第一次真的漏声明时
 *     被发现是坏的 —— 那时候漏的键已经印到客户手上了；</li>
 * <li><b>标了 {@code report_visible=false} 的内部码不产生必填位</b>：夹具里是
 *     {@code city_code}，它照旧 {@code required=true}（必填校验与索引投影一点没松），
 *     只是<b>不上纸</b>，所以补位节不许把它捞回去。见
 *     {@link QlzgParamSchemaItem#hiddenFromReport()} 与
 *     {@link #必填字段无章节声明时补位()} 末尾那一条断言；</li>
 * <li><b>{@code PARAM} scope 的必填项不参与反向检查</b>：夹具里是
 *     {@code capitalization_rate}，它只出现在 S07-2，而结果报告不含 S07。</li>
 * </ol>
 *
 * <h3>🔴 与扫描器测试同一条纪律：产物一律<b>写出去再读回来</b>才检查</h3>
 * {@code doc.createHeader(...)} 之后不序列化就调 {@code getHeaderList()} 拿到的是空清单，
 * 于是「页眉里的 {{org_name}} 扫到了没有」这个问题会得到一个生产上不会出现的假答案。
 *
 * <h3>🔴 顺序断言一律走 {@link #bodyText}，不走 {@link #text}</h3>
 * 目录域里塞了一份<b>静态缓存结果</b>（照 {@code writeFooter} 给 {@code PAGE} 塞 {@code "1"}
 * 的既有做法），它把<b>每一个标题都复制到了文档开头</b> —— 这是真实 Word 目录的形状，
 * 也是本类唯一一处「为了取证而引入的可读性代价」。后果是全文 {@code indexOf} 一个标题会命中
 * <b>两次</b>：实测加了目录之后，{@code 语法覆盖} 立刻红在
 * 「案例对比表不能跑到评估结论之后（实际位置 377 vs 119）」——
 * {@code {{#case_table}}} 在正文（377），而「五、评估结论」被目录里那一行先命中（119）。
 * <p>🔴 反过来，对全文做顺序断言还会<b>假绿</b>：目录与正文都印错序号时它才红，
 * 只有正文印错时它被目录那一份满足了。所以 {@link #bodyText} 从目录域那一段<b>之后</b>开始收。
 * 「某个字符串在不在」这类断言仍然用 {@link #text}（含页眉页脚与目录，更严）。
 *
 * @author 走进新时代
 */
class QlzgPlatformTemplateFactoryTest {

    private static final TypeReference<List<QlzgParamSchemaItem>> ITEM_LIST =
            new TypeReference<>() {
            };

    /**
     * 🔴 用裸 {@link ObjectMapper}，与 {@code QlzgParamSchemaItemTest} 同一个理由：
     * 走 setter 会绕过整个属性发现机制，而 {@code JsonUtils} 的 mapper 要 Spring 装好才有
     */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String PARAM_SCHEMA_JSON = """
            [
              {"key":"building_area","label":"建筑面积","type":"DECIMAL","scope":"SUBJECT_ATTR",
               "required":true,"unit":"㎡","scale":2,"range":{"min":1,"max":100000}},
              {"key":"cert_no","label":"不动产权证号","type":"STRING","scope":"SUBJECT_ATTR","required":true},
              {"key":"built_year","label":"建成年份","type":"INT","scope":"SUBJECT_ATTR","required":true},
              {"key":"usage","label":"规划用途","type":"ENUM","scope":"SUBJECT_ATTR","required":true,
               "options":["住宅","商业"]},
              {"key":"city_code","label":"城市","type":"STRING","scope":"SUBJECT_ATTR",
               "required":true,"indexed":true,"report_visible":false},
              {"key":"land_area","label":"土地面积","type":"DECIMAL","scope":"SUBJECT_ATTR",
               "required":false,"unit":"㎡","scale":2},
              {"key":"total_price","label":"评估总价","type":"DECIMAL","scope":"REPORT_FIELD",
               "required":true,"unit":"元","scale":2},
              {"key":"base_date","label":"评估基准日","type":"DATE","scope":"REPORT_FIELD","required":true},
              {"key":"capitalization_rate","label":"资本化率","type":"DECIMAL","scope":"PARAM",
               "required":true,"unit":"%","scale":4,"range":{"min":0.01,"max":0.30}}
            ]
            """;

    private static final String SECTION_SCHEMA_JSON = """
            {
              "schema_version":"FIXTURE-1.0",
              "clause_standard":"测试准则",
              "nodes":[
                {"code":"S01","title":"委托人及其他报告使用人","level":1,"sort":10,"required":true,
                 "field_keys":["client_name","report_users"]},
                {"code":"S03","title":"评估对象和评估范围","level":1,"sort":30,"required":true,
                 "field_keys":["subject_desc","building_area","cert_no"]},
                {"code":"S05","title":"评估基准日","level":1,"sort":50,"required":true,
                 "field_keys":["base_date"]},
                {"code":"S07","title":"评估方法","level":1,"sort":70,"required":true,
                 "field_keys":["method_codes"],
                 "children":[
                   {"code":"S07-1","title":"市场比较法","level":2,"sort":71,"required":true,
                    "field_keys":["comparable_cases","comparison_result"]},
                   {"code":"S07-2","title":"收益法","level":2,"sort":72,"required":true,
                    "field_keys":["capitalization_rate","income_result"]}
                 ]},
                {"code":"S10","title":"评估结论","level":1,"sort":100,"required":true,
                 "field_keys":["total_price","amount_in_words"]},
                {"code":"S13","title":"资产评估报告日","level":1,"sort":130,"required":true,
                 "field_keys":["report_date"]},
                {"code":"S14","title":"评估专业人员签名与机构印章","level":1,"sort":140,"required":true,
                 "field_keys":["seal"]}
              ]
            }
            """;

    /**
     * 🔴 表落点专用夹具：把 {@code TABLE_PLACEMENTS} 引用的<b>每一个</b>章节码都放进去
     *
     * <p>主夹具（{@link #SECTION_SCHEMA_JSON}）钉不住这件事 —— 它只有 9 节，
     * 而 14 张表的落点散在 11 个码上（S03-1/2/3、S07、S07-1、S07-1-1/4/5/7、S10、S14），
     * 主夹具里<b>一个都没有</b>。用它断言「表进了正文」只会得到 5 张，
     * 而另外 9 张是「夹具里没有那一节」还是「落点清单漏了」<b>分不出来</b>。
     *
     * <p>⚠️ sort 用的是脚本 35 那份 ×10 空间（B-1），不是随手编的：
     * 这份夹具同时是 {@code QlzgSectionSchema.sortViolations()} 递归到第三层的一次真实使用，
     * 编一组非法 sort 会让本用例红在「树不合法」上而不是红在它要钉的事情上
     */
    private static final String TABLE_TREE_JSON = """
            {
              "schema_version":"FIXTURE-TABLES-1.0",
              "clause_standard":"测试准则",
              "nodes":[
                {"code":"S03","title":"评估对象和评估范围","level":1,"sort":300,"required":true,
                 "field_keys":["building_area","cert_no"],
                 "children":[
                   {"code":"S03-1","title":"估价对象实物状况","level":2,"sort":310,
                    "required":false,"field_keys":[]},
                   {"code":"S03-2","title":"估价对象权益状况","level":2,"sort":320,
                    "required":false,"field_keys":[]},
                   {"code":"S03-3","title":"估价对象区位状况","level":2,"sort":330,
                    "required":false,"field_keys":[]}
                 ]},
                {"code":"S05","title":"评估基准日","level":1,"sort":500,"required":true,
                 "field_keys":["base_date"]},
                {"code":"S07","title":"评估方法","level":1,"sort":700,"required":true,
                 "field_keys":[],
                 "children":[
                   {"code":"S07-1","title":"市场比较法","level":2,"sort":710,"required":false,
                    "field_keys":[],
                    "children":[
                      {"code":"S07-1-1","title":"可比实例的选取","level":3,"sort":711,
                       "required":false,"field_keys":[]},
                      {"code":"S07-1-4","title":"资产状况调整","level":3,"sort":714,
                       "required":false,"field_keys":[]},
                      {"code":"S07-1-5","title":"求取比准价格","level":3,"sort":715,
                       "required":false,"field_keys":[]},
                      {"code":"S07-1-7","title":"求取估价对象评估价格","level":3,"sort":717,
                       "required":false,"field_keys":[]}
                    ]}
                 ]},
                {"code":"S10","title":"评估结论","level":1,"sort":1000,"required":true,
                 "field_keys":["total_price","amount_in_words"]},
                {"code":"S14","title":"评估专业人员签名与机构印章","level":1,"sort":1400,
                 "required":true,"field_keys":["seal"]}
              ]
            }
            """;

    /**
     * 封面占几段：一行大标题 + 六行「标签：值」
     *
     * <p>🔴 写成一个数而不是「读到目录标题为止」：封面之后紧跟着的就是目录标题
     * （它带 {@code pageBreakBefore}），按界标读的话，「封面少了一行」这个故障
     * 会让界标提前命中、断言跟着少一行 —— 而少一行正是它要抓的事
     */
    private static final int COVER_PARAGRAPHS = 7;

    @Test
    @DisplayName("技术报告预置模板通过闸 B 三道")
    void 技术报告预置模板通过闸B三道() throws Exception {
        byte[] docx = build(QlzgReportTypeEnum.TECHNICAL).docx();
        QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(docx);
        QlzgTemplateAutoMapper.AutoMapResult mapped = QlzgTemplateAutoMapper.map(
                scan, paramSchema(), sectionSchema(), null);

        List<QlzgClosureFinding> staticFindings = QlzgTemplateGateB.runStatic(
                scan, mapped.mapping(), paramSchema(), sectionSchema(),
                QlzgReportTypeEnum.TECHNICAL, List.of());
        List<QlzgClosureFinding> blocking = staticFindings.stream()
                .filter(QlzgClosureFinding::blocking).toList();
        assertTrue(blocking.isEmpty(),
                "平台自己出的预置模板通不过平台自己的闸 B：" + blocking);

        QlzgTemplateGateB.Rehearsal rehearsal = QlzgTemplateGateB.runRehearsal(
                docx, scan, mapped.mapping(), paramSchema(), sectionSchema());
        assertTrue(rehearsal.success(), "样例渲染失败：" + rehearsal.failureReason());
        assertTrue(rehearsal.findings().isEmpty(),
                "渲染产物里留着占位符：" + rehearsal.findings());
    }

    @Test
    @DisplayName("结果报告预置模板也通过闸 B，且不含方法子节与两张表")
    void 结果报告预置模板通过闸B且不含测算内容() throws Exception {
        byte[] docx = build(QlzgReportTypeEnum.RESULT).docx();
        QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(docx);
        Set<String> names = scan.distinct().stream()
                .map(QlzgPlaceholder::name).collect(Collectors.toSet());

        assertFalse(names.contains(QlzgTemplateModelKeys.TABLE_CASE),
                "结果报告是给委托方的短报告，不放案例对比表");
        assertFalse(names.contains(QlzgTemplateModelKeys.TABLE_CALC),
                "结果报告不放测算过程表");
        assertFalse(names.contains("capitalization_rate"),
                "S07 在结果报告的章节清单里，而它的五个方法子节不在 —— §8.2 line 3004 把"
                        + "「节点 7 的子树展开」划给了技术报告（⑦），capitalization_rate 只由 S07-2 声明");
        assertTrue(names.contains("total_price"), "评估总价是结果报告的核心，必须在");

        QlzgTemplateAutoMapper.AutoMapResult mapped = QlzgTemplateAutoMapper.map(
                scan, paramSchema(), sectionSchema(), null);
        List<QlzgClosureFinding> blocking = QlzgTemplateGateB.runStatic(
                        scan, mapped.mapping(), paramSchema(), sectionSchema(),
                        QlzgReportTypeEnum.RESULT, List.of()).stream()
                .filter(QlzgClosureFinding::blocking).toList();
        assertTrue(blocking.isEmpty(), "结果报告预置模板通不过闸 B：" + blocking);
    }

    /**
     * 🔴 这一条同时闭合两笔欠账，两笔都不是「多测一遍」
     *
     * <p><b>欠账一（C-6）</b>：{@link #结果报告预置模板通过闸B且不含测算内容()} 只跑了闸 B 的
     * ①② 两道<b>静态</b>检查，第 ③ 道（试渲染）此前<b>只有技术报告跑过</b>。
     * 而结果报告独有两张表（{@code equity_table} / {@code appraiser_sign_table} ——
     * 纠正 26 把它们的归属改成 RESULT），它们在任何一份产物里都<b>没被真渲过</b>。
     *
     * <p><b>欠账二（风险表 #15）</b>：符号写错时闸 B 的 {@code WRONG_SIGN} <b>不报</b> ——
     * 生成侧与检查侧读的是同一张表，两边一起错就「一致」放行；炸的是渲染，
     * 抛 {@code RenderException}（裹着 {@code ClassCastException}）、<b>不走</b>
     * {@code ValidErrorHandler}，而报错指向渲染器、不指向键名。
     * 词表那一侧已由 {@code QlzgTemplateModelKeysTest} 钉住（14 个键都要求 {@code #}），
     * 但它管不到「词表对、而工厂压根没把某个键写进任何一份产物」——
     * 那张表<b>永远不出现</b>，纸上少一张，全程无异常。
     *
     * <p>🔴 所以判据是<b>两份产物合起来</b>覆盖 {@link QlzgTemplateModelKeys#TABLE_KEYS}
     * 的每一项，且每一份的试渲染都成功、产物里一个占位符都不剩。
     * 期望值取自词表、实际值取自工厂写出的字节，两边<b>不同源</b>
     * （风险表 #31：同源的话这条断言对词表自己恒真）
     *
     * <p>🔴 用 {@link #TABLE_TREE_JSON} 而不是主夹具：主夹具只有 9 节，
     * 14 张表里 <b>9</b> 张的落点节（S03-1/2/3、S07-1-1/4/5/7 …）压根不在里面，
     * 换主夹具的话两份产物合起来只有 5 个表键 —— 那正是「守卫在正确加载上恒红」的形状
     * （风险表 #35），下一个人会连规则一起删掉。这棵树与
     * {@link #表按交付物类型落进正文()} 共用，那里数的是「纸上几个表标签」（12 / 6），
     * 这里问的是「那 14 个标签<b>渲得动吗</b>」
     *
     * <p>🔴 变异实测（F）：把 {@code QlzgSampleRenderModel} 对 RESULT 专有键
     * {@code equity_table} 的样例值从表格数据改成一个 String ⇒ 20 条里<b>只红这一条</b>，
     * 报错正是风险表 #15 描述的那个形状：
     * {@code RenderException: Unable to render template {{#equity_table}}}，
     * 裹着 {@code ClassCastException: class java.lang.String cannot be cast to
     * class com.deepoove.poi.data.TableRenderData}。
     * 🔴 而<b>同一次运行里 {@link #结果报告预置模板通过闸B且不含测算内容()} 是绿的</b> ——
     * 它只跑闸 B 的 ①② 两道<b>静态</b>检查。这就把「欠账一」从推断变成了实测：
     * 没有本条的话，符号 / 数据类型写错在结果报告这一侧<b>全仓没有任何一处能发现</b>，
     * 要等到定稿导出那一刻才炸，而报错指向渲染器、不指向 {@code equity_table}
     */
    @Test
    @DisplayName("🔴 14 张表【每一张】都被真渲过一次 —— 要两份产物的试渲染合起来才覆盖得全")
    void 每一个表键都在某一份产物里真渲过() throws Exception {
        QlzgSectionSchema tableTree = parseSectionSchema(TABLE_TREE_JSON);
        Set<String> placed = new LinkedHashSet<>();
        for (QlzgReportTypeEnum type
                : List.of(QlzgReportTypeEnum.TECHNICAL, QlzgReportTypeEnum.RESULT)) {
            byte[] docx = buildOn(TABLE_TREE_JSON, type).docx();
            QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(docx);
            QlzgTemplateAutoMapper.AutoMapResult mapped = QlzgTemplateAutoMapper.map(
                    scan, paramSchema(), tableTree, null);

            QlzgTemplateGateB.Rehearsal rehearsal = QlzgTemplateGateB.runRehearsal(
                    docx, scan, mapped.mapping(), paramSchema(), tableTree);
            assertTrue(rehearsal.success(),
                    type.getDescription() + " 的样例渲染失败（符号写错就是在这里炸，"
                            + "而闸 B 的静态两道一致放行）：" + rehearsal.failureReason());
            assertTrue(rehearsal.findings().isEmpty(),
                    type.getDescription() + " 的渲染产物里留着占位符：" + rehearsal.findings());

            placed.addAll(scan.distinct().stream()
                    .filter(QlzgPlaceholder::isTable)
                    .map(QlzgPlaceholder::name)
                    .toList());
        }

        assertEquals(Set.copyOf(QlzgTemplateModelKeys.TABLE_KEYS), placed,
                "🔴 词表里的每一个表键都必须落进【某一份】产物：少一个，那张表就永远不出现，"
                        + "纸上少一张表而全程无异常；多一个，说明工厂写了一张词表里没有的表");
    }

    @Test
    @DisplayName("没有任何章节声明的必填字段落到补位节，否则闸 B 反向会红")
    void 必填字段无章节声明时补位() throws Exception {
        byte[] docx = build(QlzgReportTypeEnum.TECHNICAL).docx();
        Set<String> names = scanRoundTripped(docx).distinct().stream()
                .map(QlzgPlaceholder::name).collect(Collectors.toSet());

        assertTrue(names.contains("built_year"),
                "built_year 是必填的 SUBJECT_ATTR，而夹具里没有任何章节声明它 —— 必须补位");
        assertTrue(names.contains("usage"), "usage 同理");
        // 🔴 补位节要有自己的标题，否则评估师复制过去之后看不出这几行是可以搬走的。
        //    而它的标题也是【中文序号 + 标题】：夹具渲出 7 个主干节，补位节接着印第 8 号。
        //    S99 那个码与章节码同性质（QlzgRuleFactKeysTest 钉着它【不在】SECTION_CODES 里），
        //    印到纸上就是把一句内部编号交给客户 —— 而这一节偏偏只在
        //    「品类种子忘了声明某个必填字段」时才出现，那正是最不该露出内部编号的时刻
        String text = text(docx);
        assertTrue(text.contains("八、" + QlzgPlatformTemplateFactory.FALLBACK_SECTION_TITLE),
                "补位节要接着最后一个主干节往下编号，数错了纸上会出现两个相同的号");
        assertFalse(text.contains(QlzgPlatformTemplateFactory.FALLBACK_SECTION_CODE),
                "S99 是内部码，不许出现在纸上");

        // 🔴 补位不是「多塞几个字段」的托词：夹具里 land_area 是【非必填】的，
        //    它不该被补进来（塞进来就等于替机构决定了一份报告要写什么）
        assertFalse(names.contains("land_area"), "非必填字段不补位");

        // 🔴 标了 report_visible=false 的内部码【也不许被补位捞回去】。
        //    这一条与 QlzgTemplateGateBTest.内部码不产生必填位 是同一个判据的两个消费方，
        //    而两个都要有断言：闸 B 那一条钉「不产生必填位」（少了它，平台模板永远发不出去），
        //    这一条钉「纸上真的没有那一行」（少了它，委托方拿到「城市：510100」）。
        //    两者共用 requiredFieldsFor 这一个方法，所以结构上不会漂 —— 但「结构上不会漂」
        //    是读代码读出来的结论，而变异 N（把闸 B 里那句 if 改成 if (false && …)）实测
        //    【只红 QlzgTemplateGateBTest 的 4 条、本类 20 条全绿】：也就是说在这条断言
        //    加进来之前，本类对那个变异是【聋的】，S99 会不会把内部码捞回去没有任何产物级证据。
        //    它现在不聋了，而判据是产物字节（names 来自写出去再读回来的 docx），
        //    与被检的那份数据不同源
        assertFalse(names.contains("city_code"),
                "city_code 标了 report_visible=false：它照旧必填（夹具里 required=true），"
                        + "但补位节不许把它捞回去 —— 捞回去的后果是纸上多出一章「其他必要信息」，"
                        + "内容正是「城市：510100」这一行只有机器读得懂的编号，"
                        + "而那正是脚本 35 纪律 5 当初要消灭的形状【原样回来】");
    }

    @Test
    @DisplayName("页眉带机构名与报告编号、封面带报告名、页脚是 Word 的 PAGE 域")
    void 页眉页脚与标题() throws Exception {
        byte[] docx = build(QlzgReportTypeEnum.TECHNICAL).docx();
        QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(docx);
        // 🔴 收的是【每一次出现的位置清单】，不是「首次出现的位置」：
        //    机构名与报告编号在封面上也各出现一次，而扫描顺序是正文先、页眉后 ——
        //    只取首次出现的话，「页眉里那一次被扫到了吗」这个问题永远问不到，
        //    而它正是这条用例存在的全部理由（页眉是平台自己管的那一部分）
        Map<String, List<String>> locationsOf = scan.occurrences().stream()
                .collect(Collectors.groupingBy(QlzgPlaceholder::name,
                        Collectors.mapping(QlzgPlaceholder::location, Collectors.toList())));

        assertTrue(locationsOf.getOrDefault(QlzgTemplateModelKeys.REPORT_ORG_NAME, List.of())
                        .contains("页眉第 1 段"),
                "页眉里的占位符扫不到 = 平台自己管的那一部分没进闸 B");
        assertTrue(locationsOf.getOrDefault(QlzgTemplateModelKeys.REPORT_NO, List.of())
                .contains("页眉第 1 段"));
        assertTrue(locationsOf.containsKey(QlzgTemplateModelKeys.REPORT_TITLE));
        assertTrue(locationsOf.containsKey(QlzgTemplateModelKeys.IMAGE_SEAL),
                "D15⑥：模板声明了公章位、发布不许报错、导出留空");
        assertTrue(locationsOf.containsKey(QlzgTemplateModelKeys.IMAGE_SIGN));
        assertFalse(locationsOf.containsKey(QlzgTemplateModelKeys.IMAGE_QIFENG),
                "骑缝章的位置在页边距上，而页边距 §11.17.1 划给「平台不管」，它归 I30");

        // 🔴 页脚的 PAGE 域【不能】被当成占位符：它由 Word 自己算，
        //    被扫到的话闸 B 会要求给它绑一个字段，而没有任何字段能给出「第几页」
        String footerText = text(docx);
        assertFalse(footerText.contains("{{PAGE}}"));
        assertFalse(footerText.contains("{{page"));
        assertTrue(footerText.contains("第 "), "页脚要有「第 N 页」的字样");
    }

    // ==================== 封面 ====================

    /**
     * 🔴 这一条钉的是 C-2b 的<b>全部</b>可见后果，而它们没有一处会报错
     *
     * <p>封面写错（少一行、顺序反了、标签没对齐、值列缩进漂了）的表现是：
     * 模板发布成功、闸 B 全绿、样例渲染成功、复核全绿、{@code finalize} 成功 ——
     * 只有把 docx 交给委托方的那一刻才看得见。而技术报告的估价师<b>只在封面上</b>
     * （纠正 26：{@code tech.txt:10-12}，正文止于「七、估价机构」），
     * 封面缺了那一行等于这份法定报告<b>没有署名</b>
     */
    @Test
    @DisplayName("🔴 封面：一行大标题 + 六行「标签：值」，两份交付物用同一份顺序")
    void 封面() throws Exception {
        byte[] technical = build(QlzgReportTypeEnum.TECHNICAL).docx();
        byte[] result = build(QlzgReportTypeEnum.RESULT).docx();

        List<String> cover = firstParagraphTexts(technical, COVER_PARAGRAPHS);
        // 🔴 大标题写死交付物类型，项目名走占位符：两者不是一件事。
        //    合进一个占位符的话，机构改一次报告名就连带改掉交付物类型
        assertEquals("估价技术报告", cover.get(0),
                "大标题写死交付物类型：{{report_title}} 是项目相关的，两者不是一件事");
        assertEquals(List.of(
                        "估价项　目名　称：{{report_title}}",
                        "估价　委　托　人：{{client_name}}",
                        "估　价　机　　构：{{org_name}}",
                        "注册　估　价　师：{{appraiser_names}}",
                        "估价报告出具日期：{{report_date}}",
                        "估价报　告编　号：{{report_no}}"),
                cover.subList(1, COVER_PARAGRAPHS));
        // 🔴 逐行断言「标签 + 全角冒号 == 值起始列」，而不是只断言上面那六串字面量：
        //    字面量钉的是【今天】的写法，这一条钉的是【对齐】这个不变式 ——
        //    往封面加第七行时，上面那六串一个字都不用改，而这一条会立刻管到新行。
        // 🔴 变异实测（COVER_LABEL_WIDTH 8 → 7，只红 1 条）：红的是上面那条字面量断言，
        //    这一条【轮不到跑】—— 凡是改了标签补齐宽度的错法都会先改掉那六串文本本身。
        //    所以它对今天这六行是被遮住的，遮不住的是「第七行没进字面量清单」那一刻。
        //    ⚠️ 别据此判它「不可能红」而删掉：到那一刻它是新行唯一的对齐守卫
        for (String row : cover.subList(1, COVER_PARAGRAPHS)) {
            assertEquals(9, row.indexOf('：') + 1, "标签字数与值起始列漂开了：" + row);
        }

        // 🔴 六行的顺序与标签在两份产物里必须逐字相同。顺序若跟着交付物变，
        //    这段布局代码就要长出一个 reportType 分支，而分支的每一侧都只被一半的产物验证过
        //    （纠正 26 刚为四张表标错交付物归属付过一次学费）
        assertEquals("估价结果报告", firstParagraphTexts(result, 1).get(0));
        assertEquals(cover.subList(1, COVER_PARAGRAPHS),
                firstParagraphTexts(result, COVER_PARAGRAPHS).subList(1, COVER_PARAGRAPHS),
                "两份交付物的封面六行必须逐字相同");

        // 🔴 版式断言读【对象模型】：值列对齐靠悬挂缩进（w:left 与 w:hanging 同值），
        //    少了 hanging 的话 Word 会把整段左移、标签不再对齐，而文字一个不差
        //    （变异实测：删掉工厂里 setHanging / setHangingChars 两行 ⇒ 19 条里只红下面这一条）
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(technical))) {
            List<XWPFParagraph> paragraphs = doc.getParagraphs();
            assertEquals(ParagraphAlignment.CENTER, paragraphs.get(0).getAlignment(), "大标题居中");
            assertNull(paragraphs.get(0).getCTP().getPPr().getOutlineLvl(), "大标题不该进目录");
            for (int i = 1; i < COVER_PARAGRAPHS; i++) {
                CTPPr ppr = paragraphs.get(i).getCTP().getPPr();
                assertNotNull(ppr.getInd(), "第 " + i + " 行没有缩进设置");
                assertEquals(BigInteger.valueOf(2520), ppr.getInd().getLeft(), "第 " + i + " 行左缩进");
                assertEquals(BigInteger.valueOf(900), ppr.getInd().getLeftChars(),
                        "第 " + i + " 行左缩进（字符单位）");
                assertEquals(BigInteger.valueOf(2520), ppr.getInd().getHanging(),
                        "第 " + i + " 行少了悬挂缩进 = 值换行后不再对齐到值列");
                assertEquals(BigInteger.valueOf(900), ppr.getInd().getHangingChars(),
                        "第 " + i + " 行悬挂缩进（字符单位）");
                assertNull(ppr.getOutlineLvl(), "第 " + i + " 行不该进目录");
            }
        }
    }

    /**
     * 🔴 首页那一份页眉页脚是<b>空的部件</b>，不是「不建」
     *
     * <p>「不建」的后果是 Word 让首页<b>继承</b>默认页眉 —— 于是封面顶上印着机构名与报告编号、
     * 底下印着「第 1 页」，而参照件的封面是一张干净的脸。要挡住继承就必须开
     * {@code titlePg}（首页不同）并给出<b>两份</b>部件。
     *
     * <p>🔴 {@code titlePg} 只能有<b>一个</b>：POI 的
     * {@code createHeader(HeaderFooterType.FIRST)} 自己就会写它（字节码里那一句
     * {@code if (!sectPr.isSetTitlePg())}），在它<b>之后</b>再手写一个
     * {@code sectPr.addNewTitlePg()} 会得到两个 {@code <w:titlePg/>} ——
     * 生成成功、扫描成功、闸 B 全绿，而 Word 打开时弹「文档已损坏，是否恢复」。
     * 🔴 写在它<b>之前</b>（{@code writePageSetup} 就在那里）则被 POI 的守卫吸收、
     * 只有一个元素，本条断言对那种写法是<b>聋的</b>（两次变异实测）——
     * 那不是断言写窄了：那种写法不产生故障，钉它等于钉一个无害的形状。
     * 位置与后果的全文见 {@code QlzgPlatformTemplateFactory#writeHeader} 的 javadoc
     */
    @Test
    @DisplayName("🔴 封面那页既没有页眉也没有页码 —— 靠一份【空的】首页部件，不是靠不建")
    void 封面没有页眉页脚() throws Exception {
        byte[] docx = build(QlzgReportTypeEnum.TECHNICAL).docx();
        String documentXml = partXml(docx, "word/document.xml");

        assertEquals(1, count(documentXml, "<w:titlePg"),
                "两个 titlePg = Word 报「文档已损坏」，而生成与闸 B 全程无异常");
        assertEquals(2, count(documentXml, "<w:headerReference"), "页眉要有 DEFAULT + FIRST 两份引用");
        assertEquals(2, count(documentXml, "<w:footerReference"), "页脚要有 DEFAULT + FIRST 两份引用");

        assertOneBlankHolder(partXmls(docx, "word/header"), "{{", "页眉");
        assertOneBlankHolder(partXmls(docx, "word/footer"), "PAGE", "页脚");
    }

    /**
     * 两份部件里恰好有一份是空的，而那一份<b>只有一段、且那一段是 POI 自带的</b>
     *
     * <p>🔴 「POI 自带」是实测出来的，不是从方法名推出来的：{@code createHeader(type)}
     * 走 {@code buildHdrFtr(null, …)}，那段代码<b>已经</b>写了一个空段落 ——
     * 建出来的部件序列化是 <b>132 字节、里面恰好一个 {@code <w:p/>}</b>
     * （自闭合，连 {@code <w:pPr>} 都没有），与有没有人再调一次
     * {@code firstParagraph(...)} <b>逐字节相同</b>。工厂里原先那个「给首页部件补一段」
     * 的方法因此是逐字节无操作，已删掉 —— 而本条断言<b>先前写的那句理由
     * （「建出来的部件是零块级元素的」）是错的</b>，它当时恒真、抓不到任何东西
     *
     * <p>🔴 所以这条断言钉的是 <b>POI 的行为</b>，不是本仓的行为，读法与别条不同：
     * ① 它拦的是「有人往首页那份部件里写了东西」—— 封面顶上会多一行机构名，
     * 而那行高度是从正文里扣的（{@code MARGIN_HEADER} 之外）；
     * ② 哪天 POI 升级后 FIRST 部件<b>不再</b>自带段落，要做的是在工厂里显式补一段
     * （{@code firstParagraph(...)}），<b>不是删掉这条断言</b> ——
     * 一个连段落都没有的页眉部件是 Word 判「文档损坏」的形状之一
     *
     * @param marker 有内容的那一份<b>必然</b>含有的字样（页眉是占位符、页脚是 PAGE 域）
     */
    private static void assertOneBlankHolder(Map<String, String> parts, String marker, String what) {
        assertEquals(2, parts.size(), what + "要有 DEFAULT 与 FIRST 两份部件");
        List<String> blank = parts.values().stream().filter(xml -> !xml.contains(marker)).toList();
        assertEquals(1, blank.size(), what + "里恰好一份是空的（首页那一份）");
        assertEquals(1, count(blank.get(0), "<w:p/>"),
                "首页那一份" + what + "要恰好一段：多一段会从封面页的正文里扣掉一行高度，"
                        + "数不到则说明有人往里写了东西 —— 那段不再是自闭合的空段落");
        assertFalse(blank.get(0).contains("<w:t"), "首页那一份" + what + "里不该有任何文字");
    }

    @Test
    @DisplayName("四种语法里用了三种：标量、表格、图片；刻意不用区块对")
    void 语法覆盖() throws Exception {
        byte[] docx = build(QlzgReportTypeEnum.TECHNICAL).docx();
        List<QlzgPlaceholder> distinct = scanRoundTripped(docx).distinct();

        assertTrue(distinct.stream().anyMatch(QlzgPlaceholder::isTable), "缺表格语法");
        assertTrue(distinct.stream().anyMatch(QlzgPlaceholder::isImage), "缺图片语法");
        assertTrue(distinct.stream().anyMatch(p -> QlzgPlaceholder.SIGN_TEXT.equals(p.sign())),
                "缺标量语法");
        assertTrue(distinct.stream().noneMatch(QlzgPlaceholder::isBlock),
                "区块对的意思是「章节由数据决定」，而 §11.17.1 把章节存在与顺序划给平台管");

        // 🔴 两张表都要在，且各自落在对的那一节：案例对比表跟着市场比较法，
        //    测算过程表跟着评估结论。位置错了的话，读报告的人看到的是一张没有上下文的表。
        //    锚点用【纸上印的那一串】（中文序号 + 标题），不是章节码
        // 🔴 走 bodyText：目录域的缓存结果里也有这些标题，对全文断言会被它满足，见类注释
        String body = bodyText(docx);
        assertOrder(body, "（一）市场比较法", "{{#case_table}}", "案例对比表要在市场比较法一节里");
        assertOrder(body, "{{#case_table}}", "五、评估结论", "案例对比表不能跑到评估结论之后");
        assertOrder(body, "五、评估结论", "{{#calc_table}}", "测算过程表要在评估结论一节里");
    }

    // ==================== 表的落点 ====================

    /**
     * 🔴 这一条钉的是 C-4 那个失效形状：<b>构造器写好了、列定义写好了、词表也登记了，
     * 而模板里压根没有那个占位符</b>
     *
     * <p>为什么全链路没有一处会报：闸 B 只查「模板里<b>出现了</b>的占位符」，
     * 少一个占位符它看不见；渲染时模型里多出来的键没人引用就被 poi-tl 忽略；
     * {@code QlzgSampleRenderModel} 的预览也不会因为「少一张表」而失败。
     * 产物照出、{@code finalize} 成功、复核全绿 —— 只有客户翻到那一节才发现少一张表。
     * 而 C-4b 刚给 12 个新键写完构造器，正是最容易漏登记落点的时刻
     */
    @Test
    @DisplayName("🔴 词表里的每一张表都在落点清单里恰好一次，且落点是真章节码")
    void 每张表都有落点() {
        List<QlzgPlatformTemplateFactory.TablePlacement> placements =
                QlzgPlatformTemplateFactory.TABLE_PLACEMENTS;
        Map<String, Long> byKey = placements.stream().collect(Collectors.groupingBy(
                QlzgPlatformTemplateFactory.TablePlacement::tableKey, Collectors.counting()));

        // ① 词表 → 落点：漏一个就是「那张表压根不进模板」
        for (String tableKey : QlzgTemplateModelKeys.TABLE_KEYS) {
            assertEquals(1L, byKey.getOrDefault(tableKey, 0L),
                    "表键 " + tableKey + " 在落点清单里出现 " + byKey.getOrDefault(tableKey, 0L)
                            + " 次，必须恰好一次：0 次 = 模板里没有那个占位符（少一张表，不报错），"
                            + "2 次 = 同一张表在纸上印两遍");
        }
        // ② 落点 → 词表：写错键名就是一个谁也不认识的占位符
        //    （符号没人给它派生、闸 B 的 allowedNames 不认它、渲染时 poi-tl 找不到数据）
        assertEquals(Set.copyOf(QlzgTemplateModelKeys.TABLE_KEYS), byKey.keySet(),
                "落点清单里出现了词表之外的表键");

        // ③ 落点是真章节码。writeTable 是被 writeSection 按 node.code() 逐节调用的，
        //    所以落点写错一个字符的表现是【这张表永远不出现】，而不是一条报错
        for (QlzgPlatformTemplateFactory.TablePlacement placement : placements) {
            assertTrue(QlzgRuleFactKeys.SECTION_CODES.contains(placement.sectionCode()),
                    "表 " + placement.tableKey() + " 的落点 " + placement.sectionCode()
                            + " 不在章节码词表里 —— 树上不会有这一节，表也就永远不会被写出来");
            assertFalse(placement.caption().isBlank(),
                    "表 " + placement.tableKey() + " 没有题头：一张没有名字的表，"
                            + "读者只能从上下文猜它是什么");
        }
    }

    /**
     * 🔴 落点清单里的每一项都<b>真的</b>变成了「一句题头 + 一个表标签」，
     * 且每一份交付物只拿它该拿的那些
     *
     * <p>与 {@link #每张表都有落点()} 各管一半：那一条是<b>静态</b>的（清单自洽），
     * 这一条是<b>字节级</b>的（清单真的走到了产物里）。少了这一条，
     * 「标了 {@code RESULT} / {@code BOTH} 而那一节不在 {@code RESULT_SECTION_CODES} 里」
     * 这个矛盾就没人抓 —— 它是一份<b>说谎的标记</b>：清单说结果报告要这张表，
     * 而结果报告的渲染子集里压根没有那一节，表照旧不出现，全程无异常。
     * 纠正 25（把 S03-1/2/3 加进结果报告清单）修的正是这一类
     *
     * <p>🔴 断言的形状是「题头<b>紧挨着</b>表标签」而不是两条 {@code contains}：
     * 分成两条的话，题头被写到别的节里去（比如 14 个题头全堆在文档开头）也是绿的。
     * 变异 E 实测过：把 {@code writeTable} 里 {@code caption} 与 {@code body} 两行对调，
     * 本用例<b>只红这一条</b>（{@code 每张表都有落点} 绿、{@code 语法覆盖} 的顺序断言也绿 ——
     * 题头与表标签都还在正文里，只是前后换了），而两条 {@code contains} 会对它全绿
     *
     * <p>🔴 <b>两侧</b>都要断「该出现的出现、不该出现的不出现」。第一版只写了
     * 「技术报告里每张表都在」+「结果报告按布尔取舍」，那是在 {@code boolean} 时代
     * 的形状：布尔只能表达「结果报告要不要」，于是技术报告那一侧没有取舍可言。
     * 改成三态之后技术报告<b>也有</b>要排除的表（权益状况表、估价师签名表），
     * 少了那一侧的 {@code assertFalse}，「一张表从技术报告里消失」就没人抓
     *
     * <p>🔴🔴 但更要记住的是：<b>逐条 {@code assertTrue}/{@code assertFalse} 对
     * {@code Delivery} 的翻转是【恒真】的，一条都抓不住 —— 全靠末尾那六个字面量计数。</b>
     * 变异 G 实测：把 {@code equity_table} 的 {@code RESULT} 改成 {@code BOTH} ⇒
     * <b>只红 1 条</b>，而红的是 {@code assertEquals(4, both)}
     * （{@code expected: <4> but was: <5>}）；循环里那 28 条逐项断言<b>全部通过</b>。
     * 原因是<b>期望值与被检产物同源</b>：{@code writeTable} 按 {@code delivery} 决定
     * 写不写这张表，断言也按 {@code delivery} 决定查不查它 —— 标记怎么翻两边一起翻，
     * 于是永远自洽。变异 A（从清单里摘掉一项）与变异 C（旧的布尔翻转）是同一件事的另两种表现。
     * ⚠️ 推广成一条纪律：<b>凡是「期望值从被检的那份数据算出来」的断言，
     * 对那份数据本身是不可证的</b>。要钉住它只能把期望写成字面量 ——
     * 这就是下面六个 {@code assertEquals} 存在的全部理由，它们不是「顺便数一下」：
     * <ul>
     *   <li>{@code 14} = 表的张数（清单少一项时循环压根不去查那一项，变异 A）</li>
     *   <li>{@code 4 / 8 / 2} = 三种 {@code Delivery} 各自的张数，逐字来自参照件比对
     *       （任何一次翻转都会让其中一个数变，变异 C 与 G）</li>
     *   <li>{@code 12 / 6} = <b>产物字节里</b>表标签的出现次数。这一对最强：
     *       12 = 4+8、6 = 4+2 是算得出来的，而它数的是纸上真的有几个，
     *       所以它还抓得住「同一张表被写了两遍」与「{@code appearsIn} 的分支写反」</li>
     * </ul>
     *
     * <p>🔴 反方向的分工由变异 H 实测确认：把 {@code writeTable} 里那句
     * {@code if (!placement.delivery().appearsIn(reportType)) continue;} <b>整句删掉</b>
     * （= 实现不再照着标记做）⇒ 红 <b>3</b> 条，且<b>全是逐项断言</b>：
     * 本用例的「结果报告不该有 建筑物实物状况表」、
     * {@code 结果报告按规则要的节长出位置} 的「结果报告不放测算过程表」与「案例对比表」。
     * 于是两侧各管一半，一句话记住：<b>逐项断言抓「实现没照着标记做」，
     * 六个字面量计数抓「标记本身写错了」，两组都不能删。</b>
     * 📌 顺带一条：H 的头一个红正好落在这次刚从 {@code true} 改成 {@code TECHNICAL} 的
     * 建筑物实物状况表上 —— 改<b>之前</b>它在结果报告里出现是合法的，那次变异对它就是聋的。
     * 把标记改对，同时也把守卫改灵了
     *
     * <p>⚠️ 一处<b>已知的聋区</b>，不要以为它覆盖了全部方向：S07-1 那五个子节
     * 不在 {@code RESULT_SECTION_CODES} 里，所以那五张表的 {@code Delivery} 从
     * {@code TECHNICAL} 改成 {@code RESULT} <b>不会</b>让逐项断言变红 ——
     * 两道闸（节在不在子集里 / 交付物要不要）是<b>与</b>的关系，
     * 第一道已经关掉了，第二道怎么摆都看不出来。
     * 🔴 但六个计数里的 {@code 8} 与 {@code 2} <b>仍然会红</b>，所以这个聋区不是无人看守的。
     * 那五张表的标记本来就是<b>冗余但诚实</b>的，见落点清单 {@code @param sectionCode} 的注释
     */
    @Test
    @DisplayName("🔴 14 张表按 Delivery 分流：技术报告 12 张、结果报告 6 张，多一张少一张都红")
    void 表按交付物类型落进正文() throws Exception {
        String technical = bodyText(buildOn(TABLE_TREE_JSON, QlzgReportTypeEnum.TECHNICAL).docx());
        String result = bodyText(buildOn(TABLE_TREE_JSON, QlzgReportTypeEnum.RESULT).docx());

        int both = 0;
        int technicalOnly = 0;
        int resultOnly = 0;
        for (QlzgPlatformTemplateFactory.TablePlacement placement
                : QlzgPlatformTemplateFactory.TABLE_PLACEMENTS) {
            switch (placement.delivery()) {
                case BOTH -> both++;
                case TECHNICAL -> technicalOnly++;
                case RESULT -> resultOnly++;
            }
            String captionThenTable = placement.caption() + "\n{{#" + placement.tableKey() + "}}";
            for (QlzgReportTypeEnum type : QlzgReportTypeEnum.values()) {
                // 🔴 CALC_SHEET 走 Excel 路径、压根不用 docx 模板，工厂在 build 的开头
                //    就用 rendersFromDocxTemplate() 把它挡掉了，所以这里也不问它。
                //    用这个方法而不是写死「TECHNICAL 和 RESULT」，与工厂那一处同源
                if (!type.rendersFromDocxTemplate()) {
                    continue;
                }
                String body = type == QlzgReportTypeEnum.TECHNICAL ? technical : result;
                String label = type == QlzgReportTypeEnum.TECHNICAL ? "技术报告" : "结果报告";
                if (placement.delivery().appearsIn(type)) {
                    assertTrue(body.contains(captionThenTable),
                            label + "的正文里没有「" + captionThenTable.replace("\n", " ⏎ ")
                                    + "」—— 清单标了 " + placement.delivery() + "。"
                                    + (type == QlzgReportTypeEnum.RESULT
                                            ? " 若这一节压根不在 RESULT_SECTION_CODES 里，"
                                                    + "得到的是同一份产物、同一个绿：标记在说谎"
                                            : " 技术报告渲的是整棵树减去 S16/S19，那一节必然可达"));
                } else {
                    assertFalse(body.contains("{{#" + placement.tableKey() + "}}"),
                            label + "不该有 " + placement.caption() + " —— 清单标了 "
                                    + placement.delivery() + "。参照件在这两种交付物里"
                                    + "对同一件事的写法不同（一处出表、另一处写散文），"
                                    + "多出的一张表就是凭空多出来的一页");
                }
            }
        }
        // 🔴 这六行不是「顺便数一下」，它们是【标记写错】的唯一防线 ——
        //    上面 28 条逐项断言的期望值就是从这份标记算出来的，对它恒真（见方法注释）。
        //    分工是：逐项断言抓【实现没照着标记做】，这六行抓【标记本身写错了】
        assertEquals(14, QlzgPlatformTemplateFactory.TABLE_PLACEMENTS.size(), "表的张数");
        assertEquals(4, both, "两种交付物都出表的张数（土地实物 / 房屋登记 / 方法适用性 / 结果一览）");
        assertEquals(8, technicalOnly, "技术报告专有的张数");
        assertEquals(2, resultOnly, "结果报告专有的张数（权益状况 / 估价师签名）");
        // 🔴 数产物字节里表标签的出现次数：按交付物分组的那三个数推不出这一对
        //    （12 = 4+8、6 = 4+2 是算出来的，而这里数的是纸上真的有几个）
        assertEquals(12, count(technical, "{{#"), "技术报告正文里表标签的个数");
        assertEquals(6, count(result, "{{#"), "结果报告正文里表标签的个数");
    }

    @Test
    @DisplayName("渲染出来的正文里不出现「未映射」与「未知字段」")
    void 预演产物不含未映射标记() throws Exception {
        byte[] docx = build(QlzgReportTypeEnum.TECHNICAL).docx();
        QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(docx);
        QlzgFieldMapping mapping = QlzgTemplateAutoMapper.map(
                scan, paramSchema(), sectionSchema(), null).mapping();

        byte[] rendered = QlzgTemplateGateB.runRehearsal(
                docx, scan, mapping, paramSchema(), sectionSchema()).renderedBytes();
        assertNotNull(rendered);
        String text = text(rendered);

        // 🔴 这一条钉的是 QlzgSampleRenderModel 的一个真缺陷：
        //    section_schema 声明的 70 个键里有 55 个不在 param_schema 里，
        //    只查 param_schema 的话预置模板的预览会满纸「【未知字段】client_name」，
        //    而它是 §10.4 认可的合法字段
        assertFalse(text.contains("【未知字段】"),
                "章节声明、但 param_schema 里没有的字段被当成了未知字段");
        assertFalse(text.contains("【未映射】"),
                "预置模板的占位符全部与 field_key 同名，自动映射应该 100% 绑上");

        // 🔴 反过来也要钉：真映射上了的字段要有【类型化】的样例值，
        //    不然「不出现未知字段」只是因为它把所有东西都渲成了同一段散文
        assertTrue(text.contains("建筑面积（㎡）：50000.50"),
                "DECIMAL 要按 range 取中值、按 scale 收尾，单位由模板携带");
        assertTrue(text.contains("资本化率："), "% 单位刻意不拼进标签，换算在展示侧（I4-d）");
        assertFalse(text.contains("资本化率（%）"), "单位出现两次是一个用户看得见的瑕疵");
        assertTrue(text.contains("规划用途：住宅"), "ENUM 取第一个合法选项");
        assertTrue(text.contains("评估基准日：2026年01月01日"), "DATE 是写死的常量，不能是当前日期");
        assertTrue(text.contains("这里是样例正文"),
                "章节声明、param_schema 里没有的那些字段（夹具里的 client_name / subject_desc）"
                        + "要给一段接近真实长度的正文样例，而不是一个两三个字的短串");
    }

    @Test
    @DisplayName("buildAll 只出 docx 那两档，CALC_SHEET 走 Excel 路径不算")
    void buildAll只出两份() {
        List<QlzgPlatformTemplateFactory.Preset> presets =
                QlzgPlatformTemplateFactory.buildAll(paramSchema(), sectionSchema(), Set.of());
        assertEquals(2, presets.size(), "MVP 交付 2 份：技术报告与结果报告");
        assertEquals(QlzgReportTypeEnum.TECHNICAL, presets.get(0).reportType());
        assertEquals(QlzgReportTypeEnum.RESULT, presets.get(1).reportType());
        for (QlzgPlatformTemplateFactory.Preset preset : presets) {
            assertTrue(preset.docx().length > 0, preset.reportType() + " 的产物是空的");
        }
    }

    @Test
    @DisplayName("测算成果表这一档不给 docx 模板，硬生成要抛")
    void 测算成果表不从docx渲染() {
        assertThrows(IllegalArgumentException.class,
                () -> QlzgPlatformTemplateFactory.build(
                        QlzgReportTypeEnum.CALC_SHEET, paramSchema(), sectionSchema(), Set.of()));
        assertThrows(IllegalArgumentException.class,
                () -> QlzgPlatformTemplateFactory.build(
                        QlzgReportTypeEnum.TECHNICAL, paramSchema(), null, Set.of()));
    }

    // ==================== 规则要的那几节（#115 的前一半） ====================

    @Test
    @DisplayName("拦截规则点名要的节，结果报告跟着长出位置 —— 两份清单取并集")
    void 结果报告按规则要的节长出位置() throws Exception {
        // 🔴 夹具里没有 S06/S07A/S07B/S09，于是拿一个树里真有的子节来钉这条并集：
        //    机构自建一条读 sections.S07_1 的 BLOCK 规则时，公共模板要跟着长出 S07-1，
        //    而不是又一次「闸 B 说要、工厂没放」（那就是 #115 本身的形状）
        Set<String> names = namesOf(QlzgPlatformTemplateFactory.build(
                QlzgReportTypeEnum.RESULT, paramSchema(), sectionSchema(), Set.of("S07-1")).docx());

        assertTrue(names.contains("comparable_cases"),
                "S07-1 声明的两个键都要有位置，缺一个那一节的正文就少一段");
        assertTrue(names.contains("comparison_result"));
        assertFalse(names.contains("capitalization_rate"),
                "只长被点名的那一节，不要把整棵子树一起拉进来");
        assertFalse(names.contains(QlzgTemplateModelKeys.TABLE_CASE),
                "🔴 案例对比表是【技术报告】的东西：它的落点标了 {@code Delivery.TECHNICAL}，"
                        + "于是「规则把 S07-1 这一节拽进结果报告」只长出那一节的<b>正文</b>，"
                        + "不把测算过程也搬进给委托方的短报告。"
                        + "⚠️ 这一条曾经靠 {@code writeTable} 对 RESULT 直接 return 成立，"
                        + "那个早退已经没有了（改成按落点逐项判），所以它现在钉的是"
                        + "「拽进一节 ≠ 拽进那一节的表」这个<b>更细</b>的区分。"
                        + "🔴 这一张是两道闸<b>都</b>关着的少数几个之一（节不在结果报告的子集里、"
                        + "交付物标记也排除它），所以它对本条断言是双保险 —— "
                        + "真正只有第二道闸在管的是 S10 的测算过程表");
    }

    @Test
    @DisplayName("技术报告本来就放整棵树，规则清单对它没有任何影响")
    void 技术报告不受规则清单影响() throws Exception {
        Set<String> without = namesOf(build(QlzgReportTypeEnum.TECHNICAL).docx());
        Set<String> with = namesOf(QlzgPlatformTemplateFactory.build(
                QlzgReportTypeEnum.TECHNICAL, paramSchema(), sectionSchema(),
                Set.of("S07-2", "S13")).docx());

        assertEquals(without, with,
                "技术报告的判据是「整棵树」，把规则清单也并进去的话，"
                        + "同一条规则启停一次就会改动产物字节，而版本行是不可变的");
    }

    @Test
    @DisplayName("规则要的章节码不在这个品类的树里时，如实跳过、不炸")
    void 规则要的节不在树里就跳过() throws Exception {
        // 🔴 抵押专属的 R20 要 S07A/S07B，而设备品类的树里没有这两节。
        //    为它生成结果报告时不能抛（那会让整个品类的预置模板生成失败），
        //    也不能凭空造一节出来（章节树是品类的事实，不是工厂能补的）
        Set<String> names = namesOf(QlzgPlatformTemplateFactory.build(
                QlzgReportTypeEnum.RESULT, paramSchema(), sectionSchema(),
                Set.of("S06", "S07A", "NOT_A_SECTION_CODE")).docx());

        assertFalse(names.contains("basis_law"), "S06 不在夹具的树里，一个键也不该出现");
        assertTrue(names.contains("total_price"), "跳过不该连带把该选的节也丢掉");
    }

    @Test
    @DisplayName("🔴 纸上印中文序号、不印章节码 —— 决策 1 的落地")
    void 正文印中文序号而不是章节码() throws Exception {
        byte[] technical = build(QlzgReportTypeEnum.TECHNICAL).docx();
        String text = text(technical);

        // 夹具那棵树拍平之后是 9 节：7 个主干 + S07 的两个方法子节。
        // 序号自带分隔符，标题接在后面【不补空格】—— 参照件的「一、估价对象描述与分析」
        // 在顿号后是没有空格的，补了就与它逐字对不上
        for (String expected : List.of("一、委托人及其他报告使用人", "二、评估对象和评估范围",
                "三、评估基准日", "四、评估方法", "（一）市场比较法", "（二）收益法",
                "五、评估结论", "六、资产评估报告日", "七、评估专业人员签名与机构印章")) {
            assertTrue(text.contains(expected), "缺了标题「" + expected + "」");
        }

        // 🔴 章节码一个都不许出现：它们是【内部标识】（规则 expr、话术的 section_code、
        //    闸 B 的报错、前端「跳到这一节」全靠它），而客户拿到的报告上印它是形式瑕疵 ——
        //    法定报告的编号口径是「一、（一）1、（1）」，参照件通篇没有一处 S0 开头的码。
        //    遍历【树】而不是写死一份清单：品类加了节，这一条自动跟着管到它
        for (QlzgSectionSchema.Node node : sectionSchema().flatten()) {
            assertFalse(text.contains(node.code()),
                    "纸上印了章节码 " + node.code() + " —— 标题只准是「中文序号 + 标题」");
        }

        // 🔴 结果报告那一侧：夹具子集里没有 S07 的两个方法子节，
        //    所以正文里连一个「（一）」都不该有
        String result = text(build(QlzgReportTypeEnum.RESULT).docx());
        assertTrue(result.contains("四、评估方法"));
        assertTrue(result.contains("五、评估结论"));
        assertFalse(result.contains("（一）市场比较法"), "结果报告不含方法子节");
    }

    @Test
    @DisplayName("🔴 序号按【渲染出来的子集】算 —— 工厂传给 assign 的不是整棵树")
    void 序号按渲染子集算而不是按整棵树算() throws Exception {
        // 🔴 这一条钉的是【接线】，不是 QlzgSectionOrdinals 自己（那个类有 17 条测试）。
        //    夹具刻意放一节 S17 市场背景：它在 TECHNICAL 里、【不在】RESULT_SECTION_CODES 里，
        //    于是两份产物渲染的是不同的节点集，编号必须跟着各自的集合走。
        //    ⚠️ 主夹具（SECTION_SCHEMA_JSON）钉不住这一条 —— 它被 RESULT 排除的只有
        //    两个 level 2 的子节，而子节不参与主干计数，所以「按整棵树编号」与
        //    「按子集编号」在它上面给出【逐字相同】的结果。要抓这个错必须让子集
        //    少掉一个【主干节】，否则工厂哪天把 assign 的入参改成整棵树，测试全绿
        QlzgSectionSchema schema = parseSectionSchema("""
                {
                  "schema_version":"FIXTURE-1.1",
                  "clause_standard":"测试准则",
                  "nodes":[
                    {"code":"S01","title":"委托人及其他报告使用人","level":1,"sort":100,
                     "required":true,"field_keys":["client_name"]},
                    {"code":"S17","title":"市场背景描述与分析","level":1,"sort":620,
                     "required":false,"field_keys":["market_background"]},
                    {"code":"S10","title":"评估结论","level":1,"sort":1000,
                     "required":true,"field_keys":["total_price"]}
                  ]
                }
                """);

        byte[] technicalDocx = QlzgPlatformTemplateFactory.build(
                QlzgReportTypeEnum.TECHNICAL, List.of(), schema, Set.of()).docx();
        // 🔴 顺序与编号一律只对【正文】断言：目录域的缓存结果把每个标题复制到了文档开头，
        //    对全文 indexOf 的话断言可能被目录那一份满足 —— 目录与正文都印错时它才红，
        //    只有正文印错时它绿
        String technical = bodyText(technicalDocx);
        assertOrder(technical, "一、委托人及其他报告使用人", "二、市场背景描述与分析",
                "技术报告渲整棵树，市场背景是第二号");
        assertOrder(technical, "二、市场背景描述与分析", "三、评估结论",
                "技术报告渲整棵树，评估结论是第三号");

        byte[] resultDocx = QlzgPlatformTemplateFactory.build(
                QlzgReportTypeEnum.RESULT, List.of(), schema, Set.of()).docx();
        // ⚠️ 这一条刻意用【全文】：目录里出现「市场背景」同样是错的，
        //    而 bodyText 看不到目录
        assertFalse(text(resultDocx).contains("市场背景描述与分析"), "结果报告不含市场背景这一章");
        String result = bodyText(resultDocx);
        assertOrder(result, "一、委托人及其他报告使用人", "二、评估结论",
                "🔴 结果报告的子集里没有市场背景，评估结论必须【顶上来】印二号。"
                        + "按整棵树编号会印「三、」，而纸上根本没有二号 —— "
                        + "模板发布成功、闸 B 全绿、Word 照排，只有客户翻到目录才看见编号断了");
    }

    // ==================== 版式 ====================

    /**
     * 🔴 这两条用例钉的是<b>一整类静默失效</b>：版式少一样，产物照出、闸 B 全绿、
     * Word 照排、发布成功，只有把文件打开才看得见。而 §11.17.4 的来源 ③
     * （「复制公共模板再改个抬头」）要求这份产物<b>直接就是能交付的形状</b>
     */
    @Test
    @DisplayName("🔴 版式：A4、页边距、每个标题的大纲级别、正文缩进与行距 —— 少一样都不报错")
    void 版式() throws Exception {
        byte[] technical = build(QlzgReportTypeEnum.TECHNICAL).docx();
        byte[] result = build(QlzgReportTypeEnum.RESULT).docx();
        String technicalXml = partXml(technical, "word/document.xml");
        String resultXml = partXml(result, "word/document.xml");

        // 🔴 这就是方案 C-2 点名要的那一条硬断言：outlineLvl 的条数 == 要渲染的标题数。
        //    少了它的形状是【目录是空的】—— setStyle("Heading1") 往字节里放一个指向
        //    不存在样式的 <w:pStyle>，Word 静默回退 Normal，标题看着还是大字加粗
        //    （字号字体是直接设在 run 上的），而 TOC \o "1-3" 一个条目都收不到：
        //    不抛异常、闸 B 全绿、发布成功
        //    技术报告 = 9 个章节节点（夹具里没有 level > 3 的）+ 1 个补位节标题 = 10
        //    结果报告 = 7 个（S07-1 / S07-2 不在 RESULT_SECTION_CODES 里）+ 【0】个补位节 = 7
        //    🔴 两份的补位节数不同，这是 requiredFieldsFor 的既有语义、不是笔误：
        //    它对 RESULT 只留 scope=REPORT_FIELD 的必填项（:339），而夹具里那两个
        //    （total_price / base_date）分别被 S10 与 S05 声明了 → missing 为空。
        //    漏声明的 built_year / usage 是 SUBJECT_ATTR，在结果报告里压根不产生必填位
        //    ⚠️ 数的是【document.xml】：样式里那几个 outlineLvl 在 styles.xml，
        //    而「目  录」那一段刻意【不挂】段落级 outlineLvl（挂了就出现在目录第一行）
        assertEquals(10, count(technicalXml, "<w:outlineLvl"), "技术报告的大纲级别条数");
        assertEquals(7, count(resultXml, "<w:outlineLvl"), "结果报告的大纲级别条数");
        // 🔴 上面那两行只钉了「条数」，条数相同也可能是错的（技术报告少了补位节、
        //    结果报告多了一节，两个 8 凑成一对）。这一行把「结果报告没有补位节」
        //    这个不对称本身钉住
        assertFalse(bodyText(result).contains(QlzgPlatformTemplateFactory.FALLBACK_SECTION_TITLE),
                "结果报告不该有补位节 —— 它的必填位只来自 REPORT_FIELD，那两个都被声明了");
        assertTrue(bodyText(technical).contains(QlzgPlatformTemplateFactory.FALLBACK_SECTION_TITLE),
                "技术报告该有补位节 —— built_year / usage 是必填却没有章节声明");

        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(technical))) {
            CTSectPr sectPr = doc.getDocument().getBody().getSectPr();
            // 🔴 空的 XWPFDocument 【有】sectPr 而【没有】pgSz / pgMar（变异 E 实测：
            //    注释掉 writePageSetup 之后 getPgSz() 返回 null）。所以这两句 notNull
            //    是必需的：少了它们，「纸张没写」这个故障会以 NullPointerException 的
            //    形状出现，而 NPE 把人指向「对象模型没拿到」，真因是「字节里压根没写」
            assertNotNull(sectPr, "连 sectPr 都没有");
            assertNotNull(sectPr.getPgSz(), "没写纸张尺寸 = 用 Word 的缺省值");
            assertNotNull(sectPr.getPgMar(), "没写页边距 = 用 Word 的缺省值");
            // 🔴 缺省纸张是【信纸】（Letter）：比 A4 宽 6mm、短 18mm。
            //    一张 9 列的因素比较表在 A4 上刚好排下、在 Letter 上换行位置完全不同，
            //    而没有任何一处会报错
            assertEquals("11906", String.valueOf(sectPr.getPgSz().getW()), "A4 宽 210mm");
            assertEquals("16838", String.valueOf(sectPr.getPgSz().getH()), "A4 高 297mm");
            assertEquals("1440", String.valueOf(sectPr.getPgMar().getTop()), "上下边距 2.54cm");
            assertEquals("1800", String.valueOf(sectPr.getPgMar().getLeft()),
                    "左右边距 3.17cm —— 这份报告要装订，且 9 列表已经占满版心");

            // 🔴 正文首行缩进两字 + 1.5 倍行距
            XWPFParagraph body = doc.getParagraphs().stream()
                    .filter(p -> p.getText().contains("{{building_area}}"))
                    .findFirst().orElseThrow();
            CTPPr ppr = body.getCTP().getPPr();
            assertNotNull(ppr, "正文段落连 pPr 都没有");
            assertEquals(BigInteger.valueOf(200), ppr.getInd().getFirstLineChars(),
                    "首行缩进两字（w:firstLineChars 的单位是 1/100 字符）");
            assertEquals(BigInteger.valueOf(420), ppr.getInd().getFirstLine(),
                    "🔴 缇值也要写：LibreOffice 只认 w:firstLine、不认 w:firstLineChars，"
                            + "只写字符数的表现是「Word 里缩进两字、LibreOffice 里顶格」");
            assertEquals("360", String.valueOf(ppr.getSpacing().getLine()),
                    "1.5 倍行距（240 = 单倍）");
        }

        // 🔴 恰好【两】处另起一页：目录标题（把封面与目录分开）+ 正文第一章（把目录与正文分开）。
        //    于是纸上是「封面第 1 页 → 目录第 2 页 → 正文从第 3 页起」，与参照件一致。
        //    每章都分页的话，一份 22 章的报告会有 22 页只写了半页；
        //    一处都不分的话，封面那六行之后紧跟着「目  录」，正文又接在目录最后一行后面
        assertEquals(2, count(technicalXml, "<w:pageBreakBefore"), "目录标题 + 正文第一章");
        assertEquals(2, count(resultXml, "<w:pageBreakBefore"), "目录标题 + 正文第一章");
    }

    @Test
    @DisplayName("🔴 目录：域指令、缓存结果、打开即重算、标题样式 —— 四样缺一样目录就是空的或错的")
    void 目录() throws Exception {
        byte[] technical = build(QlzgReportTypeEnum.TECHNICAL).docx();
        String documentXml = partXml(technical, "word/document.xml");

        // ① 域本身：begin / separate / end 三个 fldChar 各一个，且带 dirty
        assertEquals(1, count(documentXml, "w:fldCharType=\"begin\""), "目录域的 begin");
        assertEquals(1, count(documentXml, "w:fldCharType=\"separate\""),
                "没有 separate 的话，缓存结果会被当成【指令】的一部分，Word 里目录是空的");
        assertEquals(1, count(documentXml, "w:fldCharType=\"end\""), "目录域的 end");
        assertEquals(1, count(documentXml, "w:dirty=\"true\""),
                "🔴 域级「打开即重算」。它与文档级那道（下面的 updateFields）是两道保险："
                        + "Word 认文档级，LibreOffice 与转 PDF 的工具大多只认域级");

        // ② 指令整条逐字钉住，不拆成「含 TOC」「含某个开关」两条弱断言：
        //    🔴 反斜杠 u 那个开关是本类不依赖 styles part 也能出目录的原因 —— 少了它，
        //    机构另存之后自己建的大纲级别标题就收不进来，而目录看起来还是有内容的
        //    （按样式名收到了平台自己那三级），只有机构加了自定义大纲级别标题才暴露
        //    🔴 "1-3" 与 HEADING_STYLE_LEVELS 是【同一个界的两份拷贝】：
        //    改了样式级数而忘了改这里，第四级标题在纸上印着、在导航窗格里有、
        //    在目录里没有 —— 不报错
        //    ⚠️ 上面那几行注释刻意写成「反斜杠 u」而不是那个字面量：Java 的词法分析
        //    在【注释里】也会解 Unicode 转义，注释里出现反斜杠紧跟 u 会编译不过
        assertTrue(documentXml.contains("TOC \\o \"1-3\" \\h \\z \\u"),
                "目录域指令不是预期那一条（级别界 1-3 与按大纲级别收的开关都在里面）");

        // ③ 缓存结果：每个标题在 document.xml 里出现【两次】——目录一次、正文一次。
        //    🔴 这一条同时钉住了两件事：缓存少了标题（1 次）与正文少了标题（1 次）
        assertEquals(2, count(documentXml, "委托人及其他报告使用人"), "目录缓存 + 正文标题");
        assertEquals(2, count(documentXml, "市场比较法"), "目录缓存 + 正文标题（二级）");
        // 🔴 「目  录」这三个字自己【不能】进目录：全文只出现一次
        assertEquals(1, count(documentXml, "目  录"), "目录标题自己不该出现在目录里");

        // ④ 文档级「打开即重算」：页码只有 Word 知道，平台不知道
        assertTrue(partXml(technical, "word/settings.xml").contains("updateFields"),
                "缺 <w:updateFields>：Word 打开时不重算，页码停在缓存值上");

        // ⑤ styles part：机构另存之后要在样式窗格里点得到「标题 1」
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(technical))) {
            XWPFStyles styles = doc.getStyles();
            assertNotNull(styles, "没有 styles part —— setStyle 写的是悬空引用");
            for (String styleId : List.of("Heading1", "Heading2", "Heading3", "TOCHeading")) {
                assertNotNull(styles.getStyle(styleId), "缺样式 " + styleId);
            }
        }
    }

    // ==================== 夹具与工具 ====================

    /**
     * 断言 {@code before} 在 {@code after} 前面，且两者<b>都在</b>
     *
     * <p>🔴 不用裸 {@code indexOf(a) < indexOf(b)}：两者都找不到时是 {@code -1 < -1} = false
     * （红得没头没脑），而<b>只有前者找不到</b>时是 {@code -1 < 正数} = <b>true</b> ——
     * 一条恒绿的顺序断言，恰好会在它最想抓的那个故障（标题压根没印出来）发生时绿着
     *
     * <p>🔴 {@code text} 这个参数<b>必须</b>是 {@link #bodyText} 的产物，不能是
     * {@link #text} 的：全文里每个标题出现两次（目录一次、正文一次），
     * 见类注释那一节
     */
    private static void assertOrder(String text, String before, String after, String why) {
        int first = text.indexOf(before);
        int second = text.indexOf(after);
        assertTrue(first >= 0, "正文里找不到「" + before + "」，顺序无从断言");
        assertTrue(second >= 0, "正文里找不到「" + after + "」，顺序无从断言");
        assertTrue(first < second, why + "（实际位置 " + first + " vs " + second + "）");
    }

    private static QlzgPlatformTemplateFactory.Preset build(QlzgReportTypeEnum type) {
        return QlzgPlatformTemplateFactory.build(type, paramSchema(), sectionSchema(), Set.of());
    }

    /** 换一棵树跑一遍工厂（{@link #TABLE_TREE_JSON} 那类自带夹具的用例用） */
    private static QlzgPlatformTemplateFactory.Preset buildOn(String sectionJson,
                                                             QlzgReportTypeEnum type) {
        return QlzgPlatformTemplateFactory.build(
                type, paramSchema(), parseSectionSchema(sectionJson), Set.of());
    }

    private static Set<String> namesOf(byte[] docx) throws Exception {
        return scanRoundTripped(docx).distinct().stream()
                .map(QlzgPlaceholder::name).collect(Collectors.toSet());
    }

    private static List<QlzgParamSchemaItem> paramSchema() {
        try {
            return MAPPER.readValue(PARAM_SCHEMA_JSON, ITEM_LIST);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 主夹具：9 节（7 个主干 + S07 的两个方法子节）
     *
     * <p>⚠️ 它<b>钉不住</b>「序号按渲染子集算」这一条 —— 被 RESULT 排除的只有两个 level 2 的子节，
     * 而子节不参与主干计数。要钉那一条见
     * {@link #序号按渲染子集算而不是按整棵树算()}（它自带一份含 S17 的夹具）
     */
    private static QlzgSectionSchema sectionSchema() {
        return parseSectionSchema(SECTION_SCHEMA_JSON);
    }

    /**
     * 🔴 走 {@code parse(Map)} 而不是 {@code parseJson(String)}：后者用 {@code JsonUtils}，
     * 而 {@code JsonUtils} 的 mapper 要 Spring 装好才有，纯单测里是空的
     */
    private static QlzgSectionSchema parseSectionSchema(String json) {
        try {
            return QlzgSectionSchema.parse(
                    MAPPER.readValue(json, new TypeReference<Map<String, Object>>() {
                    }));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static QlzgPlaceholderScanner.ScanResult scanRoundTripped(byte[] docx) throws Exception {
        try (XWPFDocument reopened = new XWPFDocument(new ByteArrayInputStream(docx))) {
            return QlzgPlaceholderScanner.scan(reopened);
        }
    }

    private static String text(byte[] docx) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docx));
             XWPFWordExtractor extractor = new XWPFWordExtractor(doc)) {
            return extractor.getText();
        }
    }

    /**
     * 🔴 <b>只收正文</b>：从目录域那一段<b>之后</b>开始，见类注释那一节
     *
     * <p>认目录域那一段靠的是 {@code <w:fldChar>} —— 正文里只有它有域
     * （页脚的 {@code PAGE} 域在 footer part 里，{@code doc.getParagraphs()} 收不到）。
     * 用「目  录」那三个字当界标不行：界标是目录<b>标题</b>，而缓存结果在它<b>下一段</b>
     *
     * <p>🔴 找不到域就返回<b>空串</b>，于是每一条顺序断言都红在「正文里找不到」上 ——
     * 这是想要的：目录域被删掉时，本方法<b>不能</b>悄悄退化成「返回全文」，
     * 那会让顺序断言回到假绿
     */
    private static String bodyText(byte[] docx) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docx))) {
            StringBuilder body = new StringBuilder();
            boolean afterToc = false;
            for (XWPFParagraph paragraph : doc.getParagraphs()) {
                if (afterToc) {
                    body.append(paragraph.getText()).append('\n');
                } else if (paragraph.getCTP().xmlText().contains("fldChar")) {
                    afterToc = true;
                }
            }
            return body.toString();
        }
    }

    /**
     * 解出 docx 里<b>某一个 part</b> 的原文
     *
     * <p>🔴 版式那几条断言刻意读<b>字节</b>而不是对象模型：{@code outlineLvl} 是本次改动的
     * 全部要点，而「对象模型里读得到」与「字节里写出去了」不是同一件事 ——
     * POI 有过「设了值但没进 part」的形状（{@code createHeader} 那条纪律同源）
     */
    private static String partXml(byte[] docx, String name) throws Exception {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (name.equals(entry.getName())) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new IllegalStateException("docx 里没有 " + name);
    }

    /**
     * 解出 docx 里<b>名字以某个前缀开头</b>的全部 part
     *
     * <p>🔴 刻意不按名字取（{@code header1.xml} / {@code header2.xml}）：
     * POI 给部件编号的顺序是它自己建部件的顺序，把「首页那一份」写死成
     * {@code header2.xml} 的话，哪天 {@code writeHeader} 里两句
     * {@code createHeader} 换了个先后，断言会<b>反过来</b>要求默认页眉是空的 ——
     * 而两份部件的内容都合法时它还是绿的。所以判据落在<b>内容</b>上
     * （见 {@link #assertOneBlankHolder}），这里只负责把它们都取出来
     */
    private static Map<String, String> partXmls(byte[] docx, String prefix) throws Exception {
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.getName().startsWith(prefix)) {
                    parts.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        return parts;
    }

    /**
     * 正文<b>最前面几段</b>的原文 —— 封面断言专用
     *
     * <p>🔴 刻意不用 {@link #text}：那是提取器的<b>全文</b>，里面还混着页眉那一句
     * 「{{org_name}}　　报告编号：{{report_no}}」，于是「六行的顺序」这类断言
     * 会被页眉里的同名字样带偏（它会先满足「org_name 出现了」）。
     * 也不用 {@link #bodyText}：那个从目录域<b>之后</b>开始收，封面整个在它前面
     */
    private static List<String> firstParagraphTexts(byte[] docx, int howMany) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docx))) {
            return doc.getParagraphs().stream()
                    .limit(howMany)
                    .map(XWPFParagraph::getText)
                    .toList();
        }
    }

    /** 数 {@code needle} 出现几次（不重叠） */
    private static int count(String haystack, String needle) {
        int total = 0;
        for (int at = haystack.indexOf(needle); at >= 0;
             at = haystack.indexOf(needle, at + needle.length())) {
            total++;
        }
        return total;
    }

}
