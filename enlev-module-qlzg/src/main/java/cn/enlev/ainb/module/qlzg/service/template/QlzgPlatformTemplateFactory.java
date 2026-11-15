package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleDemandedSections;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportTypeEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgDocxIo;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholder;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionOrdinals;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.LineSpacingRule;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.apache.poi.xwpf.usermodel.XWPFHeaderFooter;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFStyles;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBody;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFldChar;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFonts;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTInd;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPrGeneral;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageMar;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageSz;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSimpleField;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSpacing;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyle;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STFldCharType;

import java.io.IOException;
import java.math.BigInteger;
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
 * <h3>🔴 版式由本类<b>全部</b>写死，「平台不管版式」这句话已经作废</h3>
 * §11.17.1 原先把页边距 / 纸张 / 行距划给「平台不管」，于是本类只设字体与字号，
 * 产物是一份 Word 默认版式的文档 —— 而<b>参照件不是</b>：{@code tech.txt} 有封面、
 * 有「目  录」、正文首行缩进两字、每章另起一页。一份版式是 Word 默认值的报告
 * 交不到客户手里，所以 C-2 把这几样一并补上：A4 与页边距（{@link #writePageSetup}）、
 * 标题样式与 {@code outlineLvl}（{@link #writeStyles} / {@link #heading}）、
 * 正文 1.5 倍行距与首行缩进（{@link #body}）、目录域（{@link #writeToc}）。
 * <p>🔴 <b>目录靠 {@code outlineLvl} 不靠样式名</b>，这是本节最要紧的一条：
 * {@code XWPFDocument} 新建时<b>没有 styles part</b>，只写
 * {@code paragraph.setStyle("Heading1")} 的话，POI 会往字节里放一个指向<b>不存在样式</b>的
 * {@code <w:pStyle>}，Word 静默回退到 Normal —— 标题<b>看起来还是大字加粗</b>
 * （字号字体是本类直接设在 run 上的），肉眼看不出问题，而 {@code TOC \o "1-3"}
 * 找不到任何大纲条目，<b>目录是空的</b>：不抛异常、闸 B 全绿、发布成功。
 * 于是这里两手都做：每个标题段落直接写 {@code <w:outlineLvl>}（Word 与 LibreOffice 都认，
 * 不依赖 styles part），<b>同时</b>建 {@code CTStyles}（为了视觉保真，也为了机构另存再改时
 * 能在样式窗格里看见「标题 1」而不是「正文」）。
 * <p>🔴 目录域塞了<b>缓存结果</b>（照 {@link #writeFooter} 给 {@code PAGE} 塞 {@code "1"} 的
 * 既有做法）：静态标题行按树生成，于是转 PDF / 转文本那一步即使没更新域，
 * 也能看见目录内容而不是一个空域。同时调 {@code enforceUpdateFields()}
 * 写 {@code <w:updateFields w:val="true"/>}，Word 打开即重算（页码它自己知道，平台不知道）。
 * <p>⚠️ <b>缓存结果把每一个标题都复制到了文档开头</b>，这是它唯一的代价，
 * 也是真实 Word 目录的形状。后果是「在文本转储里 {@code indexOf} 一个标题」
 * 会命中<b>两次</b>（目录一次、正文一次），所以顺序断言必须只对<b>正文</b>做 ——
 * 见 {@code QlzgPlatformTemplateFactoryTest} 的 {@code bodyText} 帮助方法。
 * <p>🔴 仍然<b>不做</b>的：封面（要 3 个新的报告级标量：委托人 / 估价师 / 出具日期，
 * 与成文侧的取数一起改，见 C-2b）、表格样式、页边距以外的分节。
 * 「MVP 交付 2 份、且必须由顾问审过版式」这一条因此<b>仍然没有完成</b>：
 * 版式现在有内容了，但<b>没有人审过</b>。这一条如实记在提交信息里，不声称已交付。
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
     * <p>🔴 这一份的底子是 §8.2 那张交付物表要的：⑥ 估价结果报告（13 项）≈ 节点 1–7 + 10 + 13 + 14，
     * ⑤ 估价的假设和限制条件 = 节点 9 + 12。加上 R28/R29 两条 BLOCK 读的 S11/S12，
     * 再加上 2.0 的两节客户前置件（S16 / S19），就是下面这十八节。
     *
     * <p>🔴🔴 而它<b>不足以让产物通过闸 B</b>。{@code QlzgTemplateGateB} 的 ② 有第二半
     * （{@link QlzgRuleDemandedSections}）：启用中的拦截规则要读哪一节，那一节就必须有位置。
     * 于是真正的判据是<b>两份清单取并集</b>，见 {@link #selectNodes}。
     * 只按这一份生成的产物就是实测到的那个形状：闸 B 报 R25 要的 S06 有 0/4 个位置、
     * R20 要的 S07A 有 0/5、S07B 有 0/4、R27 要的 S09 有 0/2，
     * <b>平台自己出的预置模板发布不了</b> —— 而 §11.17.4 把「从公共模板复制再改」
     * 标成要做得最顺的那条路，它在第一步就断掉。
     *
     * <p>⚠️ 换一个品类、章节码不是 S01–S19 时，这份清单会一个都匹配不上，
     * 于是结果报告的正文只剩「规则要的那几节 + 补位节」。那不是崩溃
     * （必填字段仍由补位兜住、闸 B 仍过），但产物是没用的 ——
     * 所以 {@link #selectNodes} 在这种情况下打 WARN。
     *
     * <p>🔴 22 项而不是 §8.2 的「13 项」：那 13 项说的是<b>结果报告正文</b>里的记载事项，
     * 而致估价委托人函（S16）与估价师声明（S19）在参照件里是<b>正文之前的客户前置件</b>
     * （目录第 1、2 项，{@code result.txt:108}），不属于那 13 项，却同样是法定组成部分。
     * 🔴 两节都<b>刻意不在</b>技术报告里，见 {@link #TECHNICAL_EXCLUDED_SECTION_CODES}。
     *
     * <p>🔴 含 S03-1 / S03-2 / S03-3（实物 / 权益 / 区位）这三个<b>子节</b>，
     * 因为参照件的结果报告<b>有</b>它们：目录第 4 项「估价对象」占 <b>p6–10 共 4 页</b>
     * （{@code result.txt:265-400}）。少了这三节，结果报告的估价对象一章只剩 S03 那几段散文，
     * 而那一章的<b>三张表</b>（土地实物 {@code :377-394}、房屋登记 {@code :303-318}、
     * 权益 {@code :323-336}）一个都进不来，另外建筑物（{@code :373-380}）与区位
     * （{@code :346-365}）的<b>散文段</b>也一起没了 —— 产物照出、闸 B 全绿，
     * 只有委托方翻到那一章才看见薄了四页。
     * <p>🔴 ⚠️ 那一章<b>不是五张表都有</b>：建筑物实物状况与区位状况在结果报告里
     * 写成散文，两张表<b>只进技术报告</b>；反过来权益状况表<b>只进结果报告</b>
     * （技术报告 {@code tech.txt:145-160} 写散文）。所以「这一节在不在清单里」与
     * 「这一节的表出不出」是<b>两件事</b>：S03-3 之所以仍在清单里，是为了它那个
     * {@code *_desc} <b>散文键</b>，而它挂的区位状况表标的是 {@code Delivery.TECHNICAL}。
     * 后者由 {@link TablePlacement#delivery()} 管，见那份清单的注释。
     * <p>⚠️ 这是<b>唯一</b>一组进清单的子节，而 {@link QlzgSectionOrdinals} 那条
     * 「孤儿子节不提升」的限制<b>仍然不可达</b>：判据是「层级链断了」，
     * 而这三节的 level 1 父节 S03 就在清单里。加子节之前要重读那个类的注释。
     *
     * <p>🔴 刻意<b>不含</b> S17（市场背景）与 S18（最高最佳利用）：参照件结果报告的目录
     * 只有 13 项，那两章只在技术报告里。连带后果是<b>读它们的规则不能定 BLOCK</b> ——
     * {@link QlzgRuleDemandedSections} 只收 BLOCK 级，定 BLOCK 等于把这两章强塞进结果报告。
     * 所以 R50 定 WARN（方案 E 节）。
     *
     * <p>🔴 也刻意<b>不含</b> {@code S07-1}：结果报告不给客户看测算细节。
     * {@link #selectNodes} 用 {@code flatten()} 之后的码集过滤，
     * 所以 S07-1…S07-5 与 S07-1-1…S07-1-7 都不会被带进来。改这份清单时<b>不要</b>顺手加 {@code S07-1}。
     */
    private static final List<String> RESULT_SECTION_CODES =
            List.of("S16", "S19", "S01", "S02", "S03", "S03-1", "S03-2", "S03-3",
                    "S04", "S05", "S05A", "S06", "S07", "S07A", "S07B",
                    "S09", "S10", "S11", "S12", "S13", "S14", "S15");

    /**
     * 🔴 技术报告<b>不要</b>的那两节：致估价委托人函（S16）与估价师声明（S19）
     *
     * <p>🔴 参照件的技术报告（{@code tech.txt}）<b>没有</b>函、<b>没有</b>声明，
     * 它止于「七、估价机构」（{@code :671-673}，只有机构名 + 日期）；
     * 那两样只出现在结果报告里（{@code result.txt:21} 函、{@code :136} 声明）。
     * 而 {@link #selectNodes} 对非 RESULT 原先是<b>直接返回整棵树</b>的 ——
     * 没有任何排除机制，于是 2.0 一加这两节，它们就<b>同时</b>出现在两份产物里，
     * 技术报告的开头变成一封写给委托人的信。
     *
     * <p>🔴 用<b>排除清单</b>，不给 TECHNICAL 也建一份包含清单：
     * 技术报告的定义是「整棵树<b>减去</b>客户前置件」。包含清单有 35 项、
     * 且每加一节都要改，漏改的表现是<b>技术报告静默少一章</b>
     * （正是 {@link #RESULT_SECTION_CODES} 那条 WARN 想抓的形状，而这一侧没有 WARN）；
     * 排除清单只有 2 项、且稳定（客户前置件就那两样），
     * 漏改的表现是技术报告开头多一封信 —— <b>任何评审一眼就看见</b>。
     * 两种漏改的可发现性差了一个量级，选响的那一种。
     *
     * <p>⚠️ 这两节因此必须 {@code required=false}：{@code treeDiff} 会对
     * 「schema 声明 required 而库里没有这一行」的节计 {@code missingRequiredCount}，
     * 而技术报告<b>不实例化</b>它们的话，标 required 就是给技术报告钉一条恒红的 R01。
     * 📌 不过 {@code instantiateSections} 是按<b>整份</b>快照建树的（不按交付物类型过滤），
     * 所以两份产物的 {@code qlzg_report_section} 行是<b>一样的</b>，被过滤掉的只是模板字节 ——
     * required 的约束来自「这一节的字段在技术报告里没有位置」，不是「行不存在」。
     */
    private static final Set<String> TECHNICAL_EXCLUDED_SECTION_CODES = Set.of("S16", "S19");

    /**
     * 一张表在哪一种交付物里出现
     *
     * <p>🔴 三个值而不是一个布尔，是<b>参照件逼出来的</b>：第一版这里写的是
     * {@code boolean inResultReport}，理由当时看着很硬 ——「技术报告渲的是整棵树减去
     * S16/S19，所以每一个落点在技术报告里都可达，唯一要问的就是结果报告要不要」。
     * 那句话对<b>可达性</b>是对的，却把<b>该不该出现</b>当成了同一个问题。
     * 逐节比对参照件之后发现有<b>两张表只在结果报告里</b>，布尔表达不出来：
     * <ul>
     *   <li>{@code equity_table}：结果报告出表（{@code result.txt:323-336}），
     *       技术报告把同样的内容写成散文（{@code tech.txt:145-160}
     *       「2、土地权益状况描述 / 3、建筑物权益状况描述 / 4、他项权利设立情况」）</li>
     *   <li>{@code appraiser_sign_table}：结果报告正文有「十一、注册房地产估价师」那张
     *       姓名/注册号/签名/签名日期表（{@code result.txt:611-615}），
     *       技术报告<b>没有</b> —— 它的估价师只出现在<b>封面</b>上
     *       （{@code tech.txt:10-12}），正文止于「七、估价机构」的机构名 + 日期
     *       （{@code :671-673}）</li>
     * </ul>
     * 反方向也有两张：{@code building_physical_table} 与 {@code location_desc_table}
     * 只在技术报告里出表，结果报告分别写成散文（{@code result.txt:373-380}）与
     * 六段编号散文（{@code :346-365}）。
     *
     * <p>🔴 用枚举而不是 {@code Set<QlzgReportTypeEnum>}：集合能表达<b>空集</b>，
     * 而「两种交付物都不要」是一张<b>永远不出现</b>的表 —— 词表登记了、构造器写了、
     * 列集也齐了，纸上没有，全程无异常。三个枚举值恰好就是三种合法状态，
     * 非法状态写不出来
     */
    enum Delivery {
        /** 只在技术报告里。结果报告那一节写散文，或者压根不给客户看这一段过程 */
        TECHNICAL,
        /** 只在结果报告里。技术报告把同样的内容写成散文，或只放在封面上 */
        RESULT,
        /** 两种交付物里都出表 */
        BOTH;

        /**
         * 这一种交付物要不要这张表
         *
         * <p>⚠️ 入参只会是 TECHNICAL 或 RESULT：{@code CALC_SHEET} 走 Excel 路径、
         * 不用 docx 模板，{@link #build} 开头就用 {@code rendersFromDocxTemplate()}
         * 把它挡掉了，压根到不了 {@link #writeTable}。所以 {@code BOTH} 这一支
         * 不必再判一次类型 —— 它说的是「两种 <b>Word</b> 交付物都要」
         */
        boolean appearsIn(QlzgReportTypeEnum reportType) {
            return switch (this) {
                case BOTH -> true;
                case TECHNICAL -> reportType == QlzgReportTypeEnum.TECHNICAL;
                case RESULT -> reportType == QlzgReportTypeEnum.RESULT;
            };
        }
    }

    /**
     * 一张表落在哪一节、标题叫什么、哪种交付物要它
     *
     * <p>🔴 用<b>声明式清单</b>而不是一串 {@code if (sectionCode.equals(...))}：
     * 三元组「表键 ↔ 落点 ↔ 交付物类型」于是只有<b>一个</b>来源，
     * 而且能被一条守卫钉住「{@code TABLE_KEYS} 的每一项都在这里出现<b>恰好一次</b>」
     * （见 {@code QlzgPlatformTemplateFactoryTest#每张表都有落点}）。
     * if/else 链做不到这件事 —— 漏一个分支的表现是<b>构造器写好了、列定义写好了、
     * 词表也登记了，而模板里压根没有那个占位符</b>：闸 B 全绿（它只查「模板里出现的」），
     * 渲染不报错（模型里多出来的键没人引用就被忽略），产物照出，只是少一张表。
     *
     * @param tableKey    {@link QlzgTemplateModelKeys#TABLE_KEYS} 里的一项
     * @param sectionCode 落在哪一节。🔴 这一节<b>不在渲染子集里</b>的话，
     *                    这张表就<b>不会出现</b>（{@link #writeTable} 是被
     *                    {@link #writeSection} 逐节调用的）—— 所以 S07-1-x 那几张
     *                    天然只在技术报告里。⚠️ 这与 {@code delivery} 是<b>两道独立的闸</b>，
     *                    表要出现必须两道都放行：S07-1-x 那五张标 {@code TECHNICAL}
     *                    因此是<b>冗余但诚实</b>的 —— 哪天有人把 S07-1 加进
     *                    {@link #RESULT_SECTION_CODES}，这一列仍然拦得住测算过程表
     * @param caption     表标题，印在表<b>上方</b>、居中。参照件的
     *                    「估价对象基本状况及评估结果一览表」（{@code tech.txt:646}、
     *                    {@code result.txt:587}）就是这个形状：一句居中题头 + 表
     * @param delivery    哪种交付物要这张表，见 {@link Delivery} 的类注释
     */
    record TablePlacement(String tableKey, String sectionCode, String caption, Delivery delivery) {
    }

    /**
     * 全部 14 张表的落点，按<b>文档顺序</b>排（同一节内按清单先后）
     *
     * <p>⚠️ 包级可见（不是 {@code private}）：守卫 {@code 每张表都有落点} 要读它。
     * 那条守卫钉的是「{@code TABLE_KEYS} 与这份清单<b>一一对应</b>」，
     * 而这个不变式<b>没有别的观察面</b> —— 从产物字节看只能看到「夹具树里有的那几节
     * 有没有表」，看不到「词表里有没有键漏了落点」。
     *
     * <p>🔴 交付物分布是<b>逐节比对参照件</b>定下来的，不是按「过程 vs 结论」推的：
     * 两份都出表的只有 <b>4</b> 张（土地实物、房屋登记、方法适用性、结果一览），
     * 技术报告专有 <b>8</b> 张，结果报告专有 <b>2</b> 张（权益、估价师签名）。
     * 判据一律是「参照件在那一节的<b>正文</b>里有没有这张表」，出处写在
     * {@link Delivery} 的类注释与下面各行上
     *
     * <p>🔴 三处顺序是刻意的：
     * <ul>
     *   <li>S03-1 先<b>建筑物</b>后<b>土地</b>：参照件 {@code tech.txt:59-203} 的四张描述表
     *       以建筑物为主（住宅的价值主体是房子），土地表在其后</li>
     *   <li>S10 先<b>测算过程表</b>后<b>一览表</b>：过程 → 汇总。
     *       🔴 一览表在<b>两种</b>交付物里都有（参照件技术报告 {@code :645-646} 与
     *       结果报告 {@code :586-587} 都以「其估价结果详见下表:」+ 这张表收尾），
     *       而测算过程表只在技术报告里 —— 结果报告是给委托方的，不给过程</li>
     *   <li>S07-1-2（交易情况修正）/ S07-1-3（市场状况调整）/ S07-1-6（权数取值说明）
     *       <b>没有</b>自己的表：参照件在那里各有张小表，而本方案刻意用 S07-1-4 的
     *       <b>一张 53 行</b>因素比较表把它们全收进去（带分组小标题行 + 5 个类别合计行）。
     *       这是一处<b>刻意偏离</b>，阶段 6 对照时不要当 BUG 去「修」</li>
     * </ul>
     */
    static final List<TablePlacement> TABLE_PLACEMENTS = List.of(
            // 🔴 result.txt:373-380 把建筑物实物状况写成两段散文（「1、建筑物实物状况描述」），
            //    只有 tech.txt:87-115 出这张 23 行的表
            new TablePlacement(QlzgTemplateModelKeys.TABLE_BUILDING_PHYSICAL, "S03-1",
                    "建筑物实物状况表", Delivery.TECHNICAL),
            // 两份都出表：tech.txt:59-78、result.txt:377-394（后者的第三行叫「面积」，
            // 本仓取技术报告那个更准确的「使用权面积(㎡)」，见 LAND_PHYSICAL_ROWS 的注释）
            new TablePlacement(QlzgTemplateModelKeys.TABLE_LAND_PHYSICAL, "S03-1",
                    "土地实物状况表", Delivery.BOTH),
            // 两份都出表，且行集逐字一致：tech.txt:127-144、result.txt:303-318
            new TablePlacement(QlzgTemplateModelKeys.TABLE_HOUSE_REGISTER, "S03-2",
                    "房屋登记状况表", Delivery.BOTH),
            // 🔴 只有结果报告出表（result.txt:323-336）；技术报告写散文（tech.txt:145-160）
            new TablePlacement(QlzgTemplateModelKeys.TABLE_EQUITY, "S03-2",
                    "权益状况表", Delivery.RESULT),
            // 🔴 只有技术报告出表（tech.txt:165-203）；结果报告写六段编号散文
            //    （result.txt:346-365 位置/交通/环境条件/区域繁华程度/基础设施条件/公用设施条件）
            new TablePlacement(QlzgTemplateModelKeys.TABLE_LOCATION_DESC, "S03-3",
                    "区位状况描述表", Delivery.TECHNICAL),
            // 两份都出表：tech.txt:446「四、估价方法适用性分析」、
            // result.txt:521 那张「估价方法|理论上|客观上|选取/不选取的理由」
            new TablePlacement(QlzgTemplateModelKeys.TABLE_METHOD_APPLICABILITY, "S07",
                    "估价方法适用性分析表", Delivery.BOTH),
            new TablePlacement(QlzgTemplateModelKeys.TABLE_CASE, "S07-1",
                    "案例对比表", Delivery.TECHNICAL),
            new TablePlacement(QlzgTemplateModelKeys.TABLE_CASE_MAIN, "S07-1-1",
                    "比较实例主要情况表", Delivery.TECHNICAL),
            new TablePlacement(QlzgTemplateModelKeys.TABLE_FACTOR_COMPARE, "S07-1-4",
                    "可比因素比较及修正表", Delivery.TECHNICAL),
            new TablePlacement(QlzgTemplateModelKeys.TABLE_BENCHMARK_PRICE, "S07-1-5",
                    "求取比准价格表", Delivery.TECHNICAL),
            new TablePlacement(QlzgTemplateModelKeys.TABLE_WEIGHTED_PRICE, "S07-1-7",
                    "求取估价对象评估价格表", Delivery.TECHNICAL),
            new TablePlacement(QlzgTemplateModelKeys.TABLE_CALC, "S10",
                    "测算过程表", Delivery.TECHNICAL),
            new TablePlacement(QlzgTemplateModelKeys.TABLE_SUBJECT_RESULT, "S10",
                    "估价对象基本状况及评估结果一览表", Delivery.BOTH),
            // 🔴 只有结果报告出表（result.txt:611-615「十一、注册房地产估价师」）；
            //    技术报告的估价师在【封面】上（tech.txt:10-12），正文止于「七、估价机构」
            //    的机构名 + 日期（:671-673）。⚠️ 所以封面那两行归 C-2b 的报告标量，
            //    与这张表是两件事，不要合并成一个键
            new TablePlacement(QlzgTemplateModelKeys.TABLE_APPRAISER_SIGN, "S14",
                    "注册房地产估价师", Delivery.RESULT));

    private static final String FONT_BODY = "宋体";

    private static final String FONT_HEADING = "黑体";

    private static final double SIZE_TITLE = 22d;
    private static final double SIZE_HEADING_1 = 14d;
    private static final double SIZE_HEADING_2 = 12d;
    private static final double SIZE_BODY = 10.5d;
    private static final double SIZE_HEADER_FOOTER = 9d;

    /**
     * A4 纵向，单位<b>缇</b>（twip = 1/20 磅）：210mm × 297mm
     *
     * <p>🔴 必须显式写：{@code new XWPFDocument()} 的 {@code sectPr} 里<b>没有 pgSz</b>，
     * 缺省时 Word 按<b>信纸</b>（Letter，8.5×11 英寸）排。参照件是 A4，
     * 而 Letter 比 A4 宽 6mm、短 18mm —— 一张 9 列的因素比较表在 A4 上刚好排下、
     * 在 Letter 上的换行位置就完全不同，而<b>没有任何一处会报错</b>
     */
    private static final BigInteger PAGE_WIDTH_TWIPS = BigInteger.valueOf(11906);
    private static final BigInteger PAGE_HEIGHT_TWIPS = BigInteger.valueOf(16838);

    /**
     * 页边距，单位缇：上下 2.54cm、左右 3.17cm —— 与参照件在 Word 里的默认值一致
     *
     * <p>🔴 左右<b>刻意留 3.17cm 而不是 2.54cm</b>：这份报告要装订，
     * 而 9 列的因素比较表已经占满了版心，再窄一点表格就会溢出到页边距上
     */
    private static final BigInteger MARGIN_TOP_BOTTOM = BigInteger.valueOf(1440);
    private static final BigInteger MARGIN_LEFT_RIGHT = BigInteger.valueOf(1800);
    private static final BigInteger MARGIN_HEADER = BigInteger.valueOf(851);
    private static final BigInteger MARGIN_FOOTER = BigInteger.valueOf(992);

    /**
     * 目录域：只收大纲级别 1–3、带超链接、隐藏页码于 Web 视图、用大纲级别而不是样式名
     *
     * <p>🔴 {@code \\u} 那一位就是「按 {@code outlineLvl} 收」，是本类不依赖 styles part
     * 也能出目录的原因，见类注释。{@code \\o "1-3"} 与它并存是刻意的：
     * 机构另存之后自己建的标题若只挂了样式没挂大纲级别，也要能被收进来
     */
    private static final String TOC_INSTRUCTION = " TOC \\o \"1-3\" \\h \\z \\u ";

    /** 目录标题。🔴 参照件写的是「目  录」（两个全角空格），照抄 */
    private static final String TOC_HEADING_TEXT = "目  录";

    /** 正文行距：1.5 倍。240 = 单倍，所以 {@code setSpacingBetween(1.5, AUTO)} 落的是 360 */
    private static final double BODY_LINE_SPACING = 1.5d;

    /** 正文首行缩进<b>字符数 × 100</b>：200 = 2 个字符（参照件正文一律缩进两字） */
    private static final BigInteger BODY_FIRST_LINE_CHARS = BigInteger.valueOf(200);

    /**
     * 正文首行缩进的<b>缇</b>值，与上面那个字符数并存
     *
     * <p>🔴 两个都写不是冗余：{@code w:firstLineChars} 是 ECMA-376 的东亚扩展，
     * Word 认它（并让它盖过 {@code w:firstLine}），而 <b>LibreOffice 只认 {@code w:firstLine}</b>。
     * 只写字符数的表现是「Word 里缩进两字、LibreOffice 里顶格」，而阶段 6 的取证
     * 可能用 LibreOffice 转 PDF —— 那一步不会报错，只会得到一份排版不同的产物
     */
    private static final BigInteger BODY_FIRST_LINE_TWIPS = BigInteger.valueOf(420);

    /**
     * 一个<b>全角空格</b>（表意空格 U+3000）
     *
     * <p>两处用它：目录条目的层级缩进（{@link #TOC_INDENT_UNIT}）与封面标签的撑宽
     * （{@link #padLabel}）。半角空格在这里不行 —— 中文字体里半角空格约半个字宽，
     * 于是「按字数对齐」这件事在纸面上就差了半个字，而那正是封面唯一的对齐机制
     */
    private static final String FULL_WIDTH_SPACE = "\u3000";

    /**
     * 封面标签统一撑到的<b>字数</b>
     *
     * <p>🔴 与 {@link #COVER_VALUE_COLUMN_CHARS} 是<b>同一件事的两个数</b>：
     * 8 个字的标签 + 一个全角冒号 = 9 个字符，冒号正好落在值那一列的前一格。
     * 改一个必须改另一个，否则两者之间会露出一道缝 ——
     * 标签短的几行冒号与值之间多出看不见的空白，标签长的那一行挤在一起，
     * 而纸面上「六行标签齐右」这件事就没了
     */
    private static final int COVER_LABEL_WIDTH = 8;

    /**
     * 封面行的<b>值起始列</b>：9 个全角字符（字符数 = 字数 × 100，与
     * {@link #BODY_FIRST_LINE_CHARS} 同一个单位）
     *
     * <p>🔴 靠<b>悬挂缩进</b>实现（{@code w:left} 与 {@code w:hanging} 同值）：
     * 标签顶格，值从第 9 字起；值换行之后（长项目名）与 {@code {{appraiser_names}}}
     * 里那个 {@code <w:cr/>} 的续行都落在同一列 ——
     * 参照件封面那两个估价师正是这样上下对齐的（{@code result.txt:10-12}）。
     * 只靠「标签后补空格」做不到这一点：换行处没有任何缩进可依
     *
     * <p>🔴 字符数与缇值<b>两个都写</b>，理由与 {@link #BODY_FIRST_LINE_TWIPS} 逐字相同：
     * Word 认 {@code w:leftChars}，LibreOffice 只认 {@code w:left}。
     * 缇值 = 9 字 × {@link #SIZE_COVER_ROW} 磅 × 20（1 磅 = 20 缇）= 2520
     */
    private static final BigInteger COVER_VALUE_COLUMN_CHARS = BigInteger.valueOf(900);
    private static final BigInteger COVER_VALUE_COLUMN_TWIPS = BigInteger.valueOf(2520);

    /** 封面行的字号：14 磅（四号），与一级标题同号 —— 封面上的字要比正文大 */
    private static final double SIZE_COVER_ROW = 14d;

    /**
     * 封面大标题的<b>前缀</b>
     *
     * <p>🔴 刻意<b>不含品类词</b>：参照件写的是「房地产估价技术报告」，这里是「估价技术报告」。
     * 本类是<b>平台</b>代码、一份生成器服务全部品类，而「房地产」是<b>品类</b>的事实 ——
     * 写进来的话，哪天设备品类复制这份模板，它的封面上会印着「房地产」，
     * 而生成这一步不报错、闸 B 全绿、复核全绿。
     * 项目专属的那一句由封面第一行的 {@code {{report_title}}} 承载
     */
    private static final String COVER_TITLE_PREFIX = "估价";

    /**
     * 封面大标题的段前 / 段后空距，单位缇
     *
     * <p>🔴 用 {@code spacingBefore} 把标题推到页面中部，<b>不用</b>插空段落：
     * 空段落是一份「看起来像版式、实际是内容」的东西 —— 机构把模板另存之后删掉一行空白，
     * 封面就顶上去了，而没有任何一处会提示他删掉的是什么
     */
    private static final int COVER_TITLE_SPACE_BEFORE = 2880;
    private static final int COVER_TITLE_SPACE_AFTER = 1440;

    /**
     * 封面上那两个<b>字段</b>键（🔴 不是报告标量）
     *
     * <p>理由写在 {@link QlzgTemplateModelKeys#REPORT_SCALARS} 上：
     * {@code QlzgReportRenderModel#putText} 见到报告标量就<b>早退</b>，
     * 于是「与某个 {@code field_key} 同名的报告标量」会把那个字段的输入框<b>静默吃掉</b> ——
     * 评估师在工作台上少一个格子，而模板发布成功、闸 B 全绿、报告照出。
     * 所以封面直接引用 S01 声明的 {@code client_name} 与 S13 声明的 {@code report_date}：
     * 两者是<b>同一个事实</b>（委托人与出具日期），一份数据印两处，不可能分叉。
     * {@code report_date} 在 {@code param_schema} 里是 DATE，
     * {@code QlzgReportValueFormatter} 免费把它排成「2026年01月01日」
     *
     * <p>🔴 它们的合法性来自<b>脚本 35 的 {@code section_schema}</b>（S01 / S13 的
     * {@code field_keys}），所以闸 B ① 的 {@code allowedNames} 认得它们。
     * 品类哪天把这两个键改名，平台模板会在<b>发布时</b>被闸 B 拦下（{@code UNKNOWN_FIELD}）——
     * 那是响的，不需要额外守卫
     *
     * <p>⚠️ 由此有一处<b>已知且不可修</b>的预演瑕疵：poi-tl 是「一个名字一个值、
     * 全文替换」，所以封面上这两行拿到的是正文那两格的<b>同一个样例</b> ——
     * {@code QlzgSampleRenderModel.SAMPLE_PROSE} 那句「这里是样例正文…」会出现在
     * 「估价委托人：」后面。改成封面专用的名字就回到上面那条禁令，
     * 于是这里<b>刻意留着</b>，不要为了预览好看而改名
     */
    private static final String COVER_FIELD_CLIENT_NAME = "client_name";
    private static final String COVER_FIELD_REPORT_DATE = "report_date";

    /** 标题段前 / 段后距，单位缇（240 缇 = 12 磅） */
    private static final int HEADING_SPACE_BEFORE = 240;
    private static final int HEADING_SPACE_AFTER = 120;

    /** 标题样式名的前缀：{@code Heading1} / {@code Heading2} / {@code Heading3} */
    private static final String STYLE_HEADING_PREFIX = "Heading";

    /**
     * 建几级标题样式
     *
     * <p>🔴 与目录域的 {@code \\o "1-3"} 是<b>同一个数</b>，两处必须一起改：
     * 只把域放宽到 1-4 而不建 Heading4 的话，第四级标题能进目录（靠 {@code outlineLvl}）
     * 却拿不到样式，机构另存之后在样式窗格里看见的是「正文」
     */
    private static final int HEADING_STYLE_LEVELS = 3;

    /** 目录标题的样式名。Word 的内置样式就叫这个，另存之后能在样式窗格里认出它 */
    private static final String STYLE_TOC_HEADING = "TOCHeading";

    /**
     * 目录标题的样式在 {@code w:name} 上写的名字
     *
     * <p>🔴 与 styleId <b>刻意不同</b>：Word 靠 {@code w:name} 认内置样式，
     * 认出来才有本地化显示（中文 Word 里显示成「目录标题」）与内置行为；
     * 写成 {@code TOCHeading} 的话它就是一个自定义样式，样式窗格里排在最后
     */
    private static final String STYLE_TOC_HEADING_NAME = "TOC Heading";

    /**
     * 「不是大纲级别」的那个值
     *
     * <p>🔴 Word 用 {@code <w:outlineLvl w:val="9"/>} 表示<b>正文级别</b>，不是「第 10 级标题」。
     * 目录标题必须挂上它，否则「目  录」自己会出现在目录的第一行 ——
     * Word 的内置 {@code TOCHeading} 正是 {@code basedOn Heading1}，这个坑是它的默认行为。
     * <p>⚠️ 本类<b>今天不会</b>踩到它（{@link #writeStyles} 刻意不写 {@code basedOn}，
     * 所以没有任何东西可继承），显式写上是为了让这件事<b>以后也不会</b>踩到：
     * 谁哪天为了让样式窗格好看而补一句 {@code basedOn Heading1}，这一行仍然压得住
     */
    private static final int OUTLINE_LEVEL_BODY = 9;

    /**
     * 目录条目的缩进单位：一个<b>全角空格</b>，按层级重复
     *
     * <p>🔴 用文本空格而不是 {@code w:ind}：目录的缓存结果是<b>一段里的多行</b>
     * （行与行之间是 {@code <w:br/>}），段落级缩进对所有行一视同仁、没法按层级变化。
     * Word 重算目录之后，每一行会变成独立的 TOC1/TOC2/TOC3 段落并按样式缩进，
     * 所以这份缩进只服务于「重算之前」那一眼（转 PDF、转文本核对、以及没开自动更新域的 Word）
     */
    private static final String TOC_INDENT_UNIT = FULL_WIDTH_SPACE;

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
            writePageSetup(doc);
            writeStyles(doc);
            writeHeader(doc);
            writeCover(doc, reportType);
            // 🔴 遍历的是一份<b>已经拍平</b>的清单（{@link QlzgSectionSchema#flatten()}
            //    的子集）。原先这里写的是「父节 + 它的 children」两层嵌套循环，
            //    而那份写法有两个毛病：
            //    ① 只认两层，品类哪天声明一个 level = 3 的节，它就<b>静默不出现</b>在产物里；
            //    ② 没法表达「结果报告要 S07 这一节、但不要它的五个方法子节」——
            //    而 §8.2 line 3004 把「节点 7 的子树展开」明确划给了技术报告（⑦）
            // 🔴 中文序号由<b>这一份清单</b>算，不由整棵树算（决策 1 的落地 + 纠正 16）：
            //    两份产物渲染的节点集不同（技术报告 36 节、结果报告 19 节），
            //    按整棵树编号会让结果报告纸上「十二、」之后直接跳到「十六、」。
            //    所以 assign 的入参与下面循环遍历的是<b>同一个对象</b>，
            //    「渲染顺序」与「编号顺序」只有一个来源。
            //    标题层级取的也是 assign 返回的那一层，<b>不是</b> {@code node.level()}
            //    （孤儿子节被提升之后，编号与排版必须站在同一侧）
            List<QlzgSectionOrdinals.OrdinalNode> assigned = QlzgSectionOrdinals.assign(nodes);
            // 🔴 目录也要按<b>这一份清单</b>生成：目录与正文若各算一次序号，
            //    两份就会在「孤儿子节被提升」这种形状上分叉 —— 目录印「五、」、
            //    正文印「（三）」，而两边都不报错
            writeToc(doc, assigned);
            // 🔴 正文第一节<b>另起一页</b>（参照件的目录与正文不在同一页上）。
            //    用 pageBreakBefore 而不是在目录末尾插一个分页符：
            //    后者会留下一段空段落，正文第一页顶上多一行空白
            boolean newPage = true;
            for (QlzgSectionOrdinals.OrdinalNode ordinalNode : assigned) {
                writeSection(doc, ordinalNode, byKey, emitted, reportType, newPage);
                newPage = false;
            }
            // 🔴 一节都没渲出来时，补位节就是正文的第一节，分页要落在它头上
            writeFallbackSection(doc, reportType, paramSchema, emitted, assigned, newPage);
            writeSignatureImages(doc);
            writeFooter(doc);
            // 🔴 让 Word 打开即重算域（目录的页码只有它知道）。
            //    写的是 <w:updateFields w:val="true"/>，与 TOC 域那个 w:dirty="true" 是两道保险：
            //    前者是文档级、后者是域级，Word 与 LibreOffice 各认一道
            doc.enforceUpdateFields();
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
     * <p>🔴 技术报告取<b>整棵树减去</b> {@link #TECHNICAL_EXCLUDED_SECTION_CODES}（两节客户前置件）；
     * 结果报告取 {@link #RESULT_SECTION_CODES}
     * 与 {@code ruleDemandedCodes} 的<b>并集</b>。并集里两份清单各管一件事，谁也不能替谁：
     * <ul>
     * <li>§8.2 那份管「一份结果报告<b>该记载什么</b>」—— 那 13 项记载事项，
     *     外加 S16 / S19 两节正文之前的客户前置件；</li>
     * <li>规则那份管「一份结果报告<b>必须能过闸 C</b>」—— R20 要 S07A / S07B、
     *     R26 要 S08，这三节都不在 §8.2 line 3003 那个「≈ 节点 1–7 + 10 + 13 + 14」里，
     *     而它们是<b>启用中的 BLOCK</b>，缺了位置就是永远定不了稿。</li>
     * </ul>
     * 🔴 反过来，规则那份<b>不能</b>单独当判据：R24 是停用的，
     * 于是「规则要的」里没有 S04（价值类型），而 §8.2 的 13 项里明明有「价值定义」。
     * 只按规则生成的结果报告少一节法定记载事项，而闸 B 一声不响。
     *
     * <p>🔴 结果报告<b>只取三个子节</b>：S03-1 / S03-2 / S03-3（纠正 25 加进清单的那一组）。
     * 其余子节一律<b>不取</b> —— S07-1…S07-5 五个方法推导、S07-1-1…S07-1-7 七个测算步骤、
     * S08-1 实地查勘，除非某条启用中的拦截规则点名要它：§8.2 line 3004 把「节点 7 的子树展开
     * + 节点 8 的房地产分支」划给技术报告（⑦），而那正是两份产物差出来的三十几页。
     * ⚠️ 这一段原先写的是「结果报告<b>不取子节</b>（S03-1…S03-3 三个状况分述、…）」，
     * 纠正 25 把那三节加进清单之后它就<b>与 {@link #RESULT_SECTION_CODES} 自相矛盾</b>了 ——
     * 两处在同一个文件里、相隔 500 行，而读的人只会读到其中一处。
     * 实测启用中的 11 条 SECTION 规则<b>没有一条</b>读子节的正文
     * （R17 的 {@code target_kind} 是 SECTION，而它的 expr 读的是 {@code materials.*}），
     * 所以那一条路今天是空跑的 —— 留着它是为了让机构自建一条
     * {@code sections.S07_1.textLen > 0} 的 BLOCK 规则时，公共模板跟着长出那一节，
     * 而不是又一次「闸 B 说要、工厂没放」
     *
     * <p>⚠️ 于是「<b>孤儿子节</b>」是这条路<b>能走到的正常状态</b>，不是缺陷：
     * 机构自建的那条 BLOCK 只点名 S07-1，S07 本身留在 §8.2 的清单里所以也在 —— 但如果它点名的是
     * S07-1-3，就会得到「有孙节点、没有子节点、有主干节点」的形状。
     * 序号必须按<b>实际渲出来的这些节</b>重算，不能按整棵树算，
     * 否则纸上会出现「七、评估方法」之后直接跳到「十、评估结论」（缺八、九），
     * 而模板发布成功、闸 B 全绿、Word 照排 —— 见
     * {@code QlzgSectionOrdinals#assign} 的类注释。
     *
     * <p>🔴 并集里<b>S08 那一节只从规则那一半来</b>（它不在 {@link #RESULT_SECTION_CODES} 里），
     * 而它是 S08-1 的父节：{@code QlzgSectionOrdinals} 那条「只缺一层的孤儿子节<b>不</b>被提升」
     * 的限制今天不可达，靠的就是这一条 —— R26（BLOCK、启用中、expr 三处读 {@code sections.S08}）。
     * 收窄 R26 的 expr、把它降成 WARN，或加一个章节码完全不同的第二品类，
     * 都会让那个形状变成可达的，而<b>没有任何一处会报错</b>。改这几样之前先回去重读那个类的注释。
     */
    private static List<QlzgSectionSchema.Node> selectNodes(QlzgSectionSchema sectionSchema,
                                                            QlzgReportTypeEnum reportType,
                                                            Set<String> ruleDemandedCodes) {
        List<QlzgSectionSchema.Node> flat = sectionSchema.flatten();
        if (reportType != QlzgReportTypeEnum.RESULT) {
            // 🔴 技术报告 = 整棵树【减去】两节客户前置件，不是「整棵树」，
            //    理由与「为什么用排除清单」见 TECHNICAL_EXCLUDED_SECTION_CODES
            List<QlzgSectionSchema.Node> technical = new ArrayList<>(flat.size());
            for (QlzgSectionSchema.Node node : flat) {
                if (!TECHNICAL_EXCLUDED_SECTION_CODES.contains(node.code())) {
                    technical.add(node);
                }
            }
            return technical;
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
     * <p>🔴 标题是<b>中文序号 + 标题</b>，纸上<b>不印章节码</b>（决策 1）。
     * {@code S07-1-4} 那种码是内部标识 —— 规则 expr、话术的 {@code section_code}、
     * 闸 B 的报错、前端「跳到这一节」全靠它，而客户拿到的报告上印它是一处形式瑕疵：
     * 法定报告的编号口径是「一、（一）1、（1）」，参照件通篇没有一处 {@code S0} 开头的码。
     * 码<b>不能因此从库里消失</b>（机构改了标题、调了顺序，靠码才认得出「这还是同一节」），
     * 所以是<b>两套并存</b>：库里存码、纸上印序号，
     * {@link QlzgSectionOrdinals} 是它们之间唯一的翻译。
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
    private static void writeSection(XWPFDocument doc, QlzgSectionOrdinals.OrdinalNode ordinalNode,
                                     Map<String, QlzgParamSchemaItem> byKey,
                                     Set<String> emitted, QlzgReportTypeEnum reportType,
                                     boolean newPage) {
        QlzgSectionSchema.Node node = ordinalNode.node();
        // 🔴 ordinal 自带分隔符（「一、」「（一）」「1、」），所以中间【不补空格】——
        //    参照件的「一、估价对象描述与分析」在顿号后是没有空格的
        heading(doc, ordinalNode.level(), ordinalNode.ordinal() + node.title(), newPage);
        for (String key : node.fieldKeys()) {
            QlzgParamSchemaItem item = byKey.get(key);
            body(doc, item == null ? placeholder(key) : labelOf(item) + "：" + placeholder(key));
            emitted.add(key);
        }
        writeTable(doc, node.code(), reportType);
    }

    /**
     * 把落在这一节的表按 {@link #TABLE_PLACEMENTS} 的顺序写出来：一句居中题头 + 一个表标签
     *
     * <p>🔴 表标签所在的段落走 {@link #body}，<b>不会</b>在产物里留下一个空段落 ——
     * poi-tl 的 {@code TableRenderPolicy.afterRender} 调的是
     * {@code clearPlaceholder(ctx, true)}，而 {@code BodyContainer.clearPlaceholder}
     * 把 run 清空之后，若这一段<b>既没有文字、也没有图片 / 分页符 / 对象</b>，
     * 就 {@code removeBodyElement} 把<b>整段删掉</b>（1.12.2 字节码实测）。
     * 所以 {@code body} 那份 1.5 倍行距与首行缩进两字<b>到不了产物</b>，
     * 不需要为表标签另写一个「无缩进单倍行距」的段落方法。
     * ⚠️ 反过来：给表标签那段加<b>分页符</b>就会让 poi-tl 保留它（{@code havePageBreak}
     * 是四个放行条件之一），产物里凭空多一个空段。要在表前分页，加在<b>题头</b>上。
     */
    private static void writeTable(XWPFDocument doc, String sectionCode,
                                   QlzgReportTypeEnum reportType) {
        for (TablePlacement placement : TABLE_PLACEMENTS) {
            if (!placement.sectionCode().equals(sectionCode)) {
                continue;
            }
            // 🔴 两道闸都要过：这一节得在本次渲染的子集里（调用方 {@link #writeSection}
            //    已经保证了这一点 —— 它是逐节调进来的），且这种交付物要这张表
            if (!placement.delivery().appearsIn(reportType)) {
                continue;
            }
            caption(doc, placement.caption());
            body(doc, placeholder(placement.tableKey()));
        }
    }

    /**
     * 表题头：居中、黑体、正文字号、<b>不缩进</b>、<b>与下一段同页</b>
     *
     * <p>🔴 {@code keepNext} 是这一段唯一的理由：题头与表被分到两页的话，
     * 上一页末尾孤零零一行「建筑物实物状况表」，而表在下一页顶上 ——
     * Word 默认<b>不</b>管这件事。参照件是把题头与表排在一起的。
     *
     * <p>🔴 刻意<b>不挂</b>样式、<b>不挂</b> {@code outlineLvl}：题头不是标题，
     * 挂了就会进目录（14 张表 = 目录里多 14 行「建筑物实物状况表 …… 3」）。
     * {@code QlzgPlatformTemplateFactoryTest#版式} 那条 outlineLvl 计数断言
     * 因此对「有人把题头写成了 heading」是<b>响的</b>。
     *
     * <p>🔴 也刻意<b>不走</b> {@link #body}：{@code body} 带首行缩进两字，
     * 居中段落加上首行缩进会整体<b>右偏两字</b>，看着像没对齐。
     */
    private static void caption(XWPFDocument doc, String text) {
        XWPFParagraph paragraph = paragraph(doc, ParagraphAlignment.CENTER);
        paragraphProperties(paragraph).addNewKeepNext();
        run(paragraph, text, FONT_HEADING, SIZE_BODY, false);
    }

    /**
     * 🔴 补位节：把「必填、但没有任何章节声明它」的字段兜住
     *
     * <p>🔴🔴 这一节的存在是<b>实测</b>逼出来的，不是防御性编程。住宅抵押品类的
     * 必填 {@code SUBJECT_ATTR} 里，曾有 <b>4 个</b>（{@code built_year} 建成年份、
     * {@code city_code} 城市、{@code district_code} 区县、{@code usage} 规划用途）
     * <b>不在任何章节的 {@code field_keys} 里</b>。照章节树生成出来的技术报告
     * 因此一个位置都没有给它们，闸 B ② 会报 4 条 {@code MISSING_REQUIRED_FIELD} ——
     * 于是<b>平台自己出的预置模板通不过平台自己的闸，永远发布不了</b>，
     * 而 §11.17.4 标成「要做得最顺」的那条复制路径在第一步就断掉。
     *
     * <p>🔴 正解是把它们写进 S03「评估对象和评估范围」的 {@code field_keys}
     * （它们描述的就是评估对象）。那要改品类的种子数据，是增量脚本的活；
     * 在那之前由这里补位，并打一条 WARN 让平台运维能看见。
     * 补位<b>不写进</b> {@code section_schema}，所以它不会污染章节树，
     * 也不会让 {@code qlzg_report_section} 多出一行没有来源的章节。
     *
     * <p>⚠️ 脚本 35 收进了其中的 <b>2 个</b>（{@code built_year} / {@code usage}），
     * 另 <b>2 个</b>（{@code city_code} / {@code district_code}）连同 S03 原有的
     * {@code area_type} 一共 <b>3 个</b>改由脚本 48 标成 {@code report_visible=false} ——
     * 收进 S03 只是把「城市：510100」这三行从补位节<b>搬到</b>了估价对象那一章，
     * 而 S03 在结果报告的子集里，委托方拿到的纸上就是这样一行只有机器读得懂的编号。
     * 参照件里没有这样的独立行。三个键仍然必填、仍然校验、仍然进投影，
     * 只是<b>不产生必填位</b>（判据见 {@link QlzgParamSchemaItem#hiddenFromReport()}），
     * 于是这里也<b>不会</b>再把它们捞回来 —— 两个消费方共用
     * {@link QlzgTemplateGateB#requiredFieldsFor} 这一个判据，结构上不会漂。
     *
     * <p>⚠️ 所以住宅抵押品类<b>今天不会再走到这一节</b>；它保留下来是给
     * 「又有键漏声明」留一个可见的落点（正解永远是改品类，不是加键）。
     *
     * @param assigned 已经编好号的那批章节，用来接着往下编号 ——
     *                 🔴 补位节排在<b>全部章节之后</b>、标题也是主干级，
     *                 所以它的序号只能是「已印的主干节数 + 1」，见
     *                 {@link QlzgSectionOrdinals#trunkOrdinalCount}
     * @param newPage  一节都没渲出来时，补位节<b>就是</b>正文的第一节，分页要落在它头上
     */
    private static void writeFallbackSection(XWPFDocument doc, QlzgReportTypeEnum reportType,
                                             List<QlzgParamSchemaItem> paramSchema,
                                             Set<String> emitted,
                                             List<QlzgSectionOrdinals.OrdinalNode> assigned,
                                             boolean newPage) {
        List<QlzgParamSchemaItem> missing = new ArrayList<>();
        for (QlzgParamSchemaItem item : QlzgTemplateGateB.requiredFieldsFor(reportType, paramSchema)) {
            if (!emitted.contains(item.getKey())) {
                missing.add(item);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        // 🔴 纸上不印 S99：那个码与章节码同性质（{@code QlzgRuleFactKeysTest} 钉着它
        //    <b>不在</b> SECTION_CODES 里），是内部的。而这一节偏偏只在
        //    「品类种子忘了声明某个必填字段」时才出现 —— 那正是最不该让客户看见
        //    一句内部编号的时刻
        heading(doc, 1, QlzgSectionOrdinals.of(1,
                QlzgSectionOrdinals.trunkOrdinalCount(assigned) + 1) + FALLBACK_SECTION_TITLE,
                newPage);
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

    // ==================== 版式 ====================

    /**
     * 纸张与页边距
     *
     * <p>🔴 每个子元素都走「有就取、没有就建」：{@code addNewPgSz()} 是<b>再加一个</b>，
     * 而 {@code <w:pgSz>} 在 schema 里最多出现一次 —— 两个的话 Word 报「文档已损坏」，
     * 而生成这一步不失败（同 {@link #paragraphProperties} 的理由）
     */
    private static void writePageSetup(XWPFDocument doc) {
        CTBody body = doc.getDocument().getBody();
        CTSectPr sectPr = body.isSetSectPr() ? body.getSectPr() : body.addNewSectPr();
        CTPageSz pageSize = sectPr.isSetPgSz() ? sectPr.getPgSz() : sectPr.addNewPgSz();
        pageSize.setW(PAGE_WIDTH_TWIPS);
        pageSize.setH(PAGE_HEIGHT_TWIPS);
        // 🔴 刻意不写 w:orient：缺省就是纵向，写了也只是同一件事的两份拷贝，
        //    而两份不一致时（比如有人把 w/h 对调成横向尺寸却忘了改 orient）
        //    Word 以 orient 为准、LibreOffice 以 w/h 为准 —— 少一份拷贝就少一处能分叉的地方
        CTPageMar margin = sectPr.isSetPgMar() ? sectPr.getPgMar() : sectPr.addNewPgMar();
        margin.setTop(MARGIN_TOP_BOTTOM);
        margin.setBottom(MARGIN_TOP_BOTTOM);
        margin.setLeft(MARGIN_LEFT_RIGHT);
        margin.setRight(MARGIN_LEFT_RIGHT);
        margin.setHeader(MARGIN_HEADER);
        margin.setFooter(MARGIN_FOOTER);
        margin.setGutter(BigInteger.ZERO);
    }

    /**
     * 标题样式（{@code Heading1..3}）与目录标题样式（{@code TOCHeading}）
     *
     * <p>🔴 这一步是 C-2 的第 2 手。第 1 手是「每个标题段落直接写 {@code outlineLvl}」，
     * 那一手保证目录能出来；这一手保证的是<b>机构看得见样式</b> ——
     * 没有它，那份 docx 在样式窗格里通篇是「正文」，而 §11.17.4 的来源 ③
     * 正是「复制公共模板再改个抬头」，改抬头的人要在样式窗格里点得到东西
     *
     * <p>🔴 <b>刻意不写 {@code basedOn}</b>：{@code new XWPFDocument()} 的 styles part 里
     * 没有 {@code Normal}，指向它的 {@code <w:basedOn w:val="Normal"/>} 是一条悬空引用。
     * Word 静默忽略它，但机构把这份 docx 并进自己的模板时，那个名字可能撞上他们自己的
     * {@code Normal}，于是继承到的东西与平台生成时<b>不一样</b>，而两边都不报错。
     * 代价是这些样式不继承任何默认值 —— 所以下面把字体、字号、加粗、间距<b>全部写死</b>
     */
    private static void writeStyles(XWPFDocument doc) {
        XWPFStyles styles = doc.createStyles();
        for (int level = 1; level <= HEADING_STYLE_LEVELS; level++) {
            CTStyle ct = CTStyle.Factory.newInstance();
            ct.setStyleId(STYLE_HEADING_PREFIX + level);
            // 🔴 w:name 写英文而不是「标题 1」：Word 靠这个名字认出<b>内置</b>样式，
            //    认出来才有本地化显示与导航窗格里的分组；翻成中文它就变成一个自定义样式
            ct.addNewName().setVal(STYLE_HEADING_PREFIX + level);
            ct.addNewQFormat();
            CTPPrGeneral ppr = ct.addNewPPr();
            ppr.addNewOutlineLvl().setVal(BigInteger.valueOf(level - 1L));
            // 🔴 keepNext：标题不与它下面那段正文分页。一份把「一、估价对象描述与分析」
            //    留在页脚、正文翻到下一页的报告，评审一眼就看见
            ppr.addNewKeepNext();
            CTSpacing spacing = ppr.addNewSpacing();
            spacing.setBefore(BigInteger.valueOf(HEADING_SPACE_BEFORE));
            spacing.setAfter(BigInteger.valueOf(HEADING_SPACE_AFTER));
            CTRPr rpr = ct.addNewRPr();
            fonts(rpr, FONT_HEADING);
            sizes(rpr, headingSize(level));
            rpr.addNewB();
            rpr.addNewBCs();
            styles.addStyle(new XWPFStyle(ct));
        }
        CTStyle toc = CTStyle.Factory.newInstance();
        toc.setStyleId(STYLE_TOC_HEADING);
        toc.addNewName().setVal(STYLE_TOC_HEADING_NAME);
        toc.addNewQFormat();
        // 🔴 9 = 正文级别，见 OUTLINE_LEVEL_BODY
        toc.addNewPPr().addNewOutlineLvl().setVal(BigInteger.valueOf(OUTLINE_LEVEL_BODY));
        CTRPr tocRpr = toc.addNewRPr();
        fonts(tocRpr, FONT_HEADING);
        sizes(tocRpr, SIZE_HEADING_1);
        tocRpr.addNewB();
        tocRpr.addNewBCs();
        styles.addStyle(new XWPFStyle(toc));
    }

    /**
     * 目录：一个 {@code TOC} 域 + 一份<b>静态缓存结果</b>
     *
     * <p>🔴 「目  录」这三个字自己<b>不挂</b>段落级 {@code outlineLvl}（只在样式里压成 9），
     * 否则它出现在目录的第一行
     *
     * <p>🔴 缓存行<b>不带页码</b>：页码只有排版引擎知道，写死一个数会得到
     * 「每一行都写着第 1 页」的目录，而阶段 6 的转文本核对读到的正是这份缓存 ——
     * 那比没有页码更糟（没有页码是明显的未完成，满页的 1 是明显的错）。
     * Word 打开即重算，页码自己就出来了
     *
     * @param assigned 已经编好号、按渲染顺序排好的那批章节 ——
     *                 🔴 目录与正文<b>必须</b>共用这一份：两边各算一次序号的话，
     *                 它们会在「孤儿子节被提升」这种形状上分叉，
     *                 目录印「五、」而正文印「（三）」，两边都不报错
     */
    private static void writeToc(XWPFDocument doc, List<QlzgSectionOrdinals.OrdinalNode> assigned) {
        XWPFParagraph title = paragraph(doc, ParagraphAlignment.CENTER);
        title.setStyle(STYLE_TOC_HEADING);
        // 🔴 目录<b>另起一页</b>：封面是第 1 页、目录第 2 页、正文第 3 页（参照件如此）。
        //    与 build 里正文第一节那个 newPage 是同一个手法（pageBreakBefore 而不是插分页符），
        //    理由也同一条：插分页符会留下一段空段落，目录页顶上多一行空白
        paragraphProperties(title).addNewPageBreakBefore();
        run(title, TOC_HEADING_TEXT, FONT_HEADING, SIZE_HEADING_1, true);

        XWPFParagraph toc = paragraph(doc, ParagraphAlignment.LEFT);
        CTP ctp = toc.getCTP();
        CTFldChar begin = ctp.addNewR().addNewFldChar();
        begin.setFldCharType(STFldCharType.BEGIN);
        // 🔴 dirty="true" 是域级的「打开就要重算」，与 build() 里那个文档级的
        //    enforceUpdateFields() 是两道保险：Word 认文档级，LibreOffice 与转 PDF 的工具
        //    大多只认域级。只写一道的表现是「另一个程序里目录页码全是缓存值」
        begin.setDirty(true);
        ctp.addNewR().addNewInstrText().setStringValue(TOC_INSTRUCTION);
        ctp.addNewR().addNewFldChar().setFldCharType(STFldCharType.SEPARATE);
        boolean first = true;
        for (QlzgSectionOrdinals.OrdinalNode ordinalNode : assigned) {
            int level = ordinalNode.level();
            if (level > HEADING_STYLE_LEVELS) {
                // 🔴 与域的 \o "1-3" 同一个界：Word 重算之后收不进来的东西，
                //    缓存里也不要放 —— 放了的表现是「重算之前有这一行、重算之后它消失了」，
                //    而阶段 6 的转文本核对读的正是重算之前那份
                continue;
            }
            CTR cached = ctp.addNewR();
            if (!first) {
                cached.addNewBr();
            }
            first = false;
            CTRPr rpr = cached.addNewRPr();
            fonts(rpr, FONT_BODY);
            sizes(rpr, SIZE_BODY);
            cached.addNewT().setStringValue(tocIndent(level) + ordinalNode.ordinal()
                    + ordinalNode.node().title());
        }
        ctp.addNewR().addNewFldChar().setFldCharType(STFldCharType.END);
    }

    /** 目录条目的缩进，见 {@link #TOC_INDENT_UNIT} */
    private static String tocIndent(int level) {
        return TOC_INDENT_UNIT.repeat(level - 1);
    }

    /**
     * 四个字族槽一起设
     *
     * <p>🔴 只设 {@code ascii} 的话，中文用的是 {@code eastAsia} 那一槽，
     * 于是「标题是黑体、中文字是默认宋体」—— 而英文与数字确实是黑体，
     * 看上去像字体没装，不像配置漏了一半
     */
    private static void fonts(CTRPr rpr, String font) {
        CTFonts fonts = rpr.addNewRFonts();
        fonts.setAscii(font);
        fonts.setHAnsi(font);
        fonts.setEastAsia(font);
        fonts.setCs(font);
    }

    /**
     * 🔴 {@code w:sz} 的单位是<b>半磅</b>：14 磅写 28
     *
     * <p>写成 14 的表现是「样式说是 7 磅」，纸上看不出来（字号也直接设在 run 上），
     * 而机构在样式窗格里点一下字号就跳一半
     */
    private static void sizes(CTRPr rpr, double points) {
        BigInteger halfPoints = BigInteger.valueOf(Math.round(points * 2));
        rpr.addNewSz().setVal(halfPoints);
        rpr.addNewSzCs().setVal(halfPoints);
    }

    // ==================== 页眉页脚 ====================

    /**
     * 页眉：机构名 + 报告编号
     *
     * <h3>🔴 为什么末尾还要建一份【什么都不写】的首页页眉</h3>
     * Word 的机制是「{@code sectPr} 里声明了 {@code titlePg} 之后，首页读 FIRST 那一份、
     * 其余页读 DEFAULT 那一份」。所以「封面顶上干干净净」的实现是<b>给 FIRST 一份空的部件</b>，
     * <b>不是</b>「不建 FIRST」—— 不建的话首页会<b>继承</b> DEFAULT，
     * 封面上就印着机构名与报告编号，而参照件的封面是干净的（{@code tech.txt:1-14}）。
     * 而 {@code titlePg} 是 {@code createHeader(FIRST)} <b>顺带</b>写上的，
     * 于是「少建一个部件」这个改动<b>自己看不见</b>，得靠打开 Word 才知道
     *
     * <p>🔴 <b>只建、不写</b>，这一条是实测出来的（两次变异 + 一次探针，别按印象改）：
     * POI 5.4.1 的 {@code createHeader/createFooter(FIRST)} 建出来的部件<b>自带一段空段落</b>，
     * 调不调 {@link #firstParagraph} 序列化结果<b>逐字节相同</b> ——
     * {@code word/header2.xml} 与 {@code word/footer2.xml} 都是 <b>132 字节、恰好一个
     * {@code <w:p/>}</b>。所以本仓<b>不需要</b>为它写任何一行代码，
     * 也<b>不要</b>往那一段里加东西：封面的页眉多一段就多占一行高度，
     * 而那行高度是从正文里挤出来的（页眉超出 {@code MARGIN_HEADER} 会把首页内容往下推）
     *
     * <p>🔴 {@code titlePg} <b>不要</b>自己再写一遍，位置决定后果（同样是两次变异实测）：
     * <ul>
     * <li>写在 {@code createHeader(FIRST)} <b>之前</b>（{@link #writePageSetup} 就在那里）
     *     —— POI 那一句是 {@code if (!sectPr.isSetTitlePg())} 的形状，守卫看见它已存在就不再加，
     *     {@code document.xml} 里<b>只有一个</b> {@code <w:titlePg/>}，一切正常。
     *     ⚠️ 唯一的差别是少了 POI 那句 {@code setVal(STOnOff1.ON)}，
     *     而 {@code <w:titlePg/>} 不带 {@code w:val} 按 schema 缺省就是「开」，所以<b>看不出来</b>；</li>
     * <li>写在它<b>之后</b> —— 得到<b>两个</b> {@code <w:titlePg/>}，Word 打开时弹
     *     「文档已损坏，是否恢复」，而<b>生成这一步不失败</b>、闸 B 全绿、样例渲染也成功
     *     （与 {@link #writePageSetup} 那条「最多出现一次的子元素，有就取、没有就建」同源）。</li>
     * </ul>
     * {@code QlzgPlatformTemplateFactoryTest#封面没有页眉页脚()} 里那句
     * {@code assertEquals(1, count(documentXml, "<w:titlePg"))} 抓的是<b>后一种</b>，
     * 对前一种是<b>聋的</b>（变异 B1 实测 19 条全绿）。这不是断言写窄了 ——
     * 前一种不产生故障，钉它等于钉一个无害的写法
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
        // 🔴 只建、不写：那一段空段落是 POI 自己带的，理由见方法 javadoc
        doc.createHeader(HeaderFooterType.FIRST);
    }


    /**
     * 页脚：「第 N 页」，N 是 Word 的 {@code PAGE} 域
     * （🔴 末尾那一份<b>空的</b>首页页脚与页眉同一条纪律，理由见 {@link #writeHeader}）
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
        // 🔴 与页眉同一条：只建、不写
        doc.createFooter(HeaderFooterType.FIRST);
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

    // ==================== 封面 ====================

    /**
     * 封面：一行大标题 + 六行「标签：值」
     *
     * <p>🔴 六行的<b>内容与顺序照参照件定</b>（{@code tech.txt:1-14} / {@code result.txt:1-13}），
     * 两份交付物<b>用同一个顺序</b>。其中「估价报告编号」一律排在<b>最后</b>，
     * 这是一处<b>刻意偏离</b>（参照件的结果报告把它排在第一行）：
     * 顺序若跟着交付物变，这段布局代码就要长出一个 {@code reportType} 分支，
     * 而分支的每一侧都只被一半的产物验证过。编号排在第几行不影响任何法定记载事项
     *
     * <p>🔴 大标题<b>刻意不含品类词</b>，理由见 {@link #COVER_TITLE_PREFIX}。
     * 项目专属的那一句（「XX 住宅抵押价值评估报告」）由第一行的 {@code {{report_title}}} 承载
     *
     * <p>🔴 六行里有两行引用的是<b>字段</b>而不是报告标量，理由与后果见
     * {@link #COVER_FIELD_CLIENT_NAME}
     *
     * <p>📌 封面是第一页、目录第二页、正文第三页：这一页在
     * {@link #writeToc} 与 {@code build} 里那两处 {@code pageBreakBefore} 之间被夹出来
     */
    private static void writeCover(XWPFDocument doc, QlzgReportTypeEnum reportType) {
        XWPFParagraph title = paragraph(doc, ParagraphAlignment.CENTER);
        title.setSpacingBefore(COVER_TITLE_SPACE_BEFORE);
        title.setSpacingAfter(COVER_TITLE_SPACE_AFTER);
        // 🔴 交付物类型写死在模板里、项目名走占位符：两者不是一件事，
        //    合进一个占位符的话，改标题就会连带改掉交付物类型
        run(title, COVER_TITLE_PREFIX + reportType.getDescription(),
                FONT_HEADING, SIZE_TITLE, true);
        coverRow(doc, "估价项目名称", QlzgTemplateModelKeys.REPORT_TITLE);
        coverRow(doc, "估价委托人", COVER_FIELD_CLIENT_NAME);
        coverRow(doc, "估价机构", QlzgTemplateModelKeys.REPORT_ORG_NAME);
        coverRow(doc, "注册估价师", QlzgTemplateModelKeys.REPORT_APPRAISER_NAMES);
        coverRow(doc, "估价报告出具日期", COVER_FIELD_REPORT_DATE);
        coverRow(doc, "估价报告编号", QlzgTemplateModelKeys.REPORT_NO);
    }

    /**
     * 封面上的一行「标签：值」
     *
     * <p>🔴 一行<b>一个 run</b>：标签与占位符拆成两个 run 的话，
     * poi-tl 解析占位符时会先把它所在的那个 run 的结构改写一遍，
     * 于是「标签」与「值」两处各有各的字体字号，机构在 Word 里改字号只改到一半
     *
     * <p>🔴 悬挂缩进的 {@code w:left} 与 {@code w:hanging} 取<b>同一个值</b>：
     * left 是「除首行以外每一行的缩进」，hanging 是「首行往回退多少」，
     * 两者相等 ⟺ 首行顶格、其余行落在 left 上。
     * 只写 left 的话标签自己也缩进 9 个字，六行一起挤到页面中间
     */
    private static void coverRow(XWPFDocument doc, String label, String name) {
        XWPFParagraph paragraph = paragraph(doc, ParagraphAlignment.LEFT);
        paragraph.setSpacingBetween(BODY_LINE_SPACING, LineSpacingRule.AUTO);
        CTInd ind = paragraphProperties(paragraph).addNewInd();
        ind.setLeft(COVER_VALUE_COLUMN_TWIPS);
        ind.setLeftChars(COVER_VALUE_COLUMN_CHARS);
        ind.setHanging(COVER_VALUE_COLUMN_TWIPS);
        ind.setHangingChars(COVER_VALUE_COLUMN_CHARS);
        run(paragraph, padLabel(label) + "：" + placeholder(name),
                FONT_BODY, SIZE_COVER_ROW, false);
    }

    /**
     * 把标签按全角空格<b>均匀撑宽</b>到 {@link #COVER_LABEL_WIDTH} 个字
     *
     * <p>🔴 中文公文里对齐标签的通例是「姓　　名」这种写法：多出来的空格<b>塞进字与字之间</b>，
     * 不是缀在末尾。缀在末尾的话，机构在 Word 里点进那一行会看到标签后面跟着一串
     * 说不清来历的空白，而它<b>看起来</b>像是模板里多打了几个空格
     *
     * <p>🔴 余数<b>按位置分摊</b>（第 i 个字后面累计 {@code extra × (i+1) / gaps} 个），
     * 于是「3 个空格分给 4 个间隔」得到 0/1/1/1 而不是 3/0/0/0 ——
     * 前者读作「估　价　委　托　人」，后者读作「估　　　价委托人」，
     * 两种都不报错，而只有前者是对齐的
     *
     * <p>🔴 {@code gaps < 1} 那一支<b>不是防御性代码</b>：单字标签的 {@code gaps} 是 0，
     * 下面那个除法会抛 {@code ArithmeticException}，而它抛在<b>生成模板</b>的那一步 ——
     * 平台模板发不出来，报错指向除零、真因在某个标签只有一个字
     */
    private static String padLabel(String label) {
        int gaps = label.length() - 1;
        if (gaps < 1 || label.length() >= COVER_LABEL_WIDTH) {
            return label;
        }
        int extra = COVER_LABEL_WIDTH - label.length();
        StringBuilder padded = new StringBuilder();
        int placed = 0;
        for (int i = 0; i < label.length(); i++) {
            padded.append(label.charAt(i));
            if (i < gaps) {
                int target = extra * (i + 1) / gaps;
                padded.append(FULL_WIDTH_SPACE.repeat(target - placed));
                placed = target;
            }
        }
        return padded.toString();
    }

    /**
     * 一个标题段落
     *
     * <p>🔴 <b>三件事一起做，少一件就是一个静默失效</b>：
     * <ul>
     * <li>{@code <w:pStyle>} —— 机构另存之后能在样式窗格里看见「标题 1」，
     *     而不是一个叫不出名字的加粗段落；</li>
     * <li>{@code <w:outlineLvl>} —— <b>目录的真判据</b>。它直接挂在段落上，
     *     不依赖 styles part 在不在，见类注释那一段；</li>
     * <li>直接设在 run 上的字体字号加粗 —— 与上面两条<b>并存不是冗余</b>：
     *     机构把样式删了、或样式名被改过之后，标题<b>看起来</b>还得是标题，
     *     而 {@code headingSize} 是「run 上的字号」与「样式里的字号」唯一的共同来源。</li>
     * </ul>
     *
     * @param level   编号<b>实际用的</b>那一层（{@link QlzgSectionOrdinals.OrdinalNode#level()}，
     *                <b>不是</b> {@code node.level()} —— 孤儿子节被提升之后两者会分叉，
     *                分叉的表现是「标题印『五、』却缩进成三级标题」）
     * @param newPage 是否在这一段<b>之前</b>另起一页。🔴 用 {@code pageBreakBefore}
     *                而不是插一个分页符：后者会留下一段空段落，
     *                正文第一页的顶上就多出一行空白
     */
    private static void heading(XWPFDocument doc, int level, String text, boolean newPage) {
        XWPFParagraph paragraph = paragraph(doc, ParagraphAlignment.LEFT);
        paragraph.setStyle(STYLE_HEADING_PREFIX + level);
        paragraph.setSpacingBefore(HEADING_SPACE_BEFORE);
        paragraph.setSpacingAfter(HEADING_SPACE_AFTER);
        CTPPr ppr = paragraphProperties(paragraph);
        // 🔴 outlineLvl 从 0 起数：0 = 第 1 级。写成 level 的表现是「标题 1」成了第 2 级，
        //    于是 \o "1-3" 收进来的是二级到四级，目录里第 1 章压根没有、
        //    而每一条都整体多缩进一层 —— 不报错，Word 照排
        ppr.addNewOutlineLvl().setVal(BigInteger.valueOf(level - 1L));
        if (newPage) {
            ppr.addNewPageBreakBefore();
        }
        run(paragraph, text, FONT_HEADING, headingSize(level), true);
    }

    /**
     * 一段正文
     *
     * <p>🔴 1.5 倍行距与首行缩进两字是参照件正文的版式，也是中文报告的通例。
     * 缺了它们，一份法定报告读起来像一份打印出来的邮件
     *
     * <p>⚠️ 这个方法也用于<b>表格占位符</b>（{@code {{#case_table}}} 那一段）。
     * 缩进落在段落上、不落在 poi-tl 渲出来的表格上，所以无害
     */
    private static void body(XWPFDocument doc, String text) {
        XWPFParagraph paragraph = paragraph(doc, ParagraphAlignment.LEFT);
        paragraph.setSpacingBetween(BODY_LINE_SPACING, LineSpacingRule.AUTO);
        CTInd ind = paragraphProperties(paragraph).addNewInd();
        ind.setFirstLineChars(BODY_FIRST_LINE_CHARS);
        ind.setFirstLine(BODY_FIRST_LINE_TWIPS);
        run(paragraph, text, FONT_BODY, SIZE_BODY, false);
    }

    /**
     * 🔴 标题字号：<b>样式与 run 共用这一个函数</b>
     *
     * <p>两处各写一份的话它们会漂开，而漂开的表现是「纸上是 14 磅、样式窗格里写着 12 磅」——
     * 机构在样式窗格里点一下就跳
     *
     * <p>🔴 第 3 级<b>刻意</b>与第 2 级同字号：本品的三级标题是「1、可比实例选取」这一类，
     * 它们紧贴着一张 53 行的因素比较表出现，再降一档就读起来像表的脚注
     */
    private static double headingSize(int level) {
        return level == 1 ? SIZE_HEADING_1 : SIZE_HEADING_2;
    }

    /**
     * 段落的 {@code pPr}：有就取、没有就建
     *
     * <p>🔴 一律走这里、<b>不直接 {@code addNewPPr()}</b>：{@code setAlignment} /
     * {@code setStyle} / {@code setSpacingBefore} / {@code setSpacingBetween} 每一个都会
     * <b>自己</b>建一个 pPr，而 {@code addNewPPr()} 是<b>再加一个</b> ——
     * 于是字节里出现两个 {@code <w:pPr>}。Word 报「文档已损坏，是否恢复」、
     * LibreOffice 静默丢掉其中一个。两种都不会让生成这一步失败
     */
    private static CTPPr paragraphProperties(XWPFParagraph paragraph) {
        CTP ctp = paragraph.getCTP();
        return ctp.isSetPPr() ? ctp.getPPr() : ctp.addNewPPr();
    }

    private static XWPFParagraph paragraph(XWPFDocument doc, ParagraphAlignment alignment) {
        XWPFParagraph paragraph = doc.createParagraph();
        paragraph.setAlignment(alignment);
        return paragraph;
    }

    /**
     * 🔴 页眉 / 页脚的<b>第一段</b>：有就取、没有就自己建一段
     *
     * <p>🔴 本方法这里先后写过两句<b>都错</b>的机制，两条都靠变异 + 探针改掉（风险表 #34：
     * 错的机制会把排查方向整个带反）：
     * <ol>
     * <li>「第一段<b>可能已经存在</b>（{@code createHeader} 建的），也可能不存在 ——
     *     两种情况都要能走」。当时以为「不存在」是真的会走到的一支；</li>
     * <li>改成「字节码里 {@code buildHdrFtr(null, …)} <b>不加任何 {@code <w:p>}</b>，
     *     所以刚建出来的部件是<b>零块级元素</b>的，本仓的调用点<b>一律</b>落到
     *     『自己建一段』那一支」—— <b>这一条也是错的</b>，而且错得更危险：
     *     它据此推出「必须显式建一段，否则 Word 报文档需要恢复」，
     *     于是多写了一个方法去补一个<b>本来就不存在</b>的洞</li>
     * </ol>
     *
     * <p>✅ <b>实测事实</b>（POI 5.4.1，探针量的是序列化后的字节）：
     * {@code createHeader/createFooter} 建出来的部件<b>自带一段空段落</b> ——
     * 调不调本方法，{@code word/header2.xml} 都是 <b>132 字节、恰好一个 {@code <w:p/>}</b>。
     * 所以本仓的三个调用点（{@link #writeHeader} 一处、{@link #writeFooter} 一处，
     * 以及首页那两份<b>压根不调本方法</b>）拿到的都是 POI 那一段，
     * {@code isEmpty()} 那一支<b>今天不可达</b>
     *
     * <p>⚠️ 那一支<b>不是</b>为了「今天不可达」而留的死代码，也不是防御式编程的托词：
     * 本方法收的是 {@code XWPFHeaderFooter}，而它<b>从既有 docx 读回来</b>时
     * 段落清单由那份文件决定、不由本仓决定。真遇到一个零段落的页眉，
     * 直接 {@code getParagraphArray(0)} 会 NPE —— 那是「生成的模板打不开」，
     * 不是「生成的模板不好看」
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
