package cn.enlev.ainb.module.qlzg.framework.sourcehygiene;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * {@code qlzg_report_field} 的<b>写路径</b>纪律 —— 那一行同时是四件事的交汇点
 *
 * <h3>🔴 为什么这张表值得单独一个守卫</h3>
 * 一格字段同时是<b>渲染输入</b>（Word 上印的那个值）、<b>闸 A 的判定对象</b>
 * （AI 不许产数字）、<b>R16 的判定对象</b>（标红未确认 → BLOCK，不许出稿）、
 * 与<b>溯源锚点</b>（{@code provenance_id}）。四件事里<b>三件</b>是校验，
 * 而校验只有在<b>唯一</b>的写入口上才成立 ——
 * 第二个写入点就是一个绕过闸 A 的口子，而它<b>不报错</b>：
 * 一条 {@code source_type=AI} 且 {@code field_kind=AMOUNT} 的行进了库，
 * 渲染照渲、Word 照排、复核全绿，直到质询现场有人问「这个金额是哪来的」。
 *
 * <h3>🔴 本守卫不是假想的：D-6 的批量接口正好是「最容易顺手开第二个口子」的时刻</h3>
 * 一份住宅抵押报告要填约 90 格，逐格提交实测 22 格 7.99 秒，
 * 于是 {@code POST /qlzg/report/field/save-batch} 是<b>性能诉求最集中</b>的一处。
 * 风险表第 12 条记的就是它：「批量接口为性能把闸 A 挪到事务外 → 90 个格子的数值泄漏后门」。
 * 那个改动读起来只是「换个顺序」（先批量 insert、再统一扫一遍），
 * 而本仓<b>没有任何一条复核规则</b>能抓住 AI 编出来的数字 ——
 * R07 比的是大写与小写，两者由同一个错数生成；R09 比的是离散度，
 * 三个方法用同一个编出来的参数时离散度照样在 20% 以内。
 * ⇒ 第 6 条禁令把「批量走的<b>就是</b>逐格那两半」钉成机器可查的形状。
 *
 * <h3>🔴 六条禁令合起来才闭合，少一条就有一个能编译的绕法</h3>
 * <ol>
 *   <li>{@link #physicalWritesStayInsideTheService()}：写入方法只在 Service 实现里被调；</li>
 *   <li>{@link #theRowIsConstructedInExactlyOnePlace()}：{@code new QlzgReportFieldDO()} 只有一处
 *       —— 它拦的是「换个变量名调 {@code insert}」，因为你没有 DO 可传；</li>
 *   <li>{@link #theMapperIsAlwaysNamedReportFieldMapper()}：注入那张 Mapper 的字段<b>必须叫
 *       {@code reportFieldMapper}</b> —— 它让第 1 条的探测器<b>完备</b>：
 *       名字钉死之后，「叫 {@code fieldMapper} 然后 {@code .insert(...)}」这个形状压根写不出来；</li>
 *   <li>{@link #theServiceInterfaceDeclaresExactlyTheKnownMethods()}：接口<b>正好</b>这些方法
 *       —— 钉整份清单而不是只禁 {@code update*}，因为「加一个 {@code batchInsertFields}」
 *       听起来不像 update，而它做的正是绕过校验的批量写；</li>
 *   <li>{@link #noRequestVoCarriesTheRedMarkColumns()}：四个红标列名不得出现在任何 ReqVO 上
 *       —— 让前端提交 {@code isMarked} 等于<b>让他自己决定 R16 触发不触发</b>，
 *       让前端提交 {@code isConfirmed} 等于「我改完自己确认了」；</li>
 *   <li>{@link #gateAHasOneThrowSiteAndTheBatchGoesThroughIt()}：闸 A 只有一个抛出点，
 *       而批量与逐格走的是<b>同两个</b>私有方法。</li>
 * </ol>
 *
 * <h3>🔴 读侧刻意<b>不管</b></h3>
 * 有<b>六个</b>文件合法地注入这张 Mapper 只做 {@code select*} / {@code count*}：
 * 报告服务（定稿那三道计数）、成文服务（渲染取值）、表格装配器、
 * 溯源服务（按 field_id 反查那一格的值）、话术服务（插话术时读同节字段）、
 * 规则事实装载器（R16 要数标红未确认的格子）。
 * 把它们逼去走 Service 只会让 Service 长出六个「给特定调用方用的读方法」，
 * 而那正是口径分叉的开始。所以第 3 条的清单里是<b>七个</b>文件，不是两个。
 *
 * @author 走进新时代
 */
class QlzgReportFieldWritePathGuardTest {

    private static final String MODULE = "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/";

    /** ReqVO 的递归扫描根：凡是能被前端提交的形状都在这里 */
    private static final String ADMIN_DIR = MODULE + "controller/admin/";

    /** {@code qlzg_report_field} 的<b>唯一</b>合法写入者 */
    private static final String FIELD_SERVICE_IMPL = "QlzgReportFieldServiceImpl.java";

    /** 写入口所在的接口，第 4 条禁令扫的就是它一个文件 */
    private static final String FIELD_SERVICE = "QlzgReportFieldService.java";

    /**
     * 合法注入那张 Mapper 的七个文件
     *
     * <p>🔴 只有第一个能写，另六个是<b>读侧</b>（见类注释最后一段）。
     * 这份清单<b>不</b>是「谁可以写」的白名单 —— 谁可以写由第 1 条按<b>方法名</b>判，
     * 这里只用来核对第 3 条扫到的声明数对得上
     */
    private static final List<String> MAPPER_INJECTORS = List.of(
            FIELD_SERVICE_IMPL,
            "QlzgReportServiceImpl.java",
            "QlzgReportComposeServiceImpl.java",
            "QlzgReportTableAssembler.java",
            "QlzgProvenanceServiceImpl.java",
            "QlzgPhraseServiceImpl.java",
            "QlzgRuleFactLoader.java");

    /**
     * {@code QlzgReportFieldMapper} 上的<b>全部</b>物理写入方法名
     *
     * <p>🔴 前七个是 MyBatis-Plus 从 {@code BaseMapperX} 继承来的，
     * 本仓一张表也没给它们开过口子，但它们在<b>编译期就是可用的</b> ——
     * 所以禁令要按名字列全，而不是只列本模块自己声明的那两个。
     *
     * <p>🔴 本模块自己声明的两个里，{@code updateKeyAndPlaceholder} <b>今天零个调用方</b>
     * （实测 2026-11-10，全仓只有它自己的声明行）。它的注释写着「只给『字段清单与模板对不上』
     * 时用」，也就是一个<b>等着被接线</b>的写方法 —— 而接线那一刻正是本条禁令要问一句的时刻：
     * 它会绕过 {@code requireFieldKeyKnown}（改完之后那个键还合不合法？）与
     * {@code markComposeStale}（改完键名那份 Word 还作不作数？）。
     * 一个「零调用方的写方法」在守卫上看不出与「已接线的写方法」的区别，
     * 所以它<b>必须</b>在这张清单里
     *
     * <p>⚠️ {@code selectXxx} / {@code countXxx} 一律不在列：读侧合法，见类注释
     */
    private static final Pattern PHYSICAL_WRITE = Pattern.compile(
            "\\breportFieldMapper\\s*\\.\\s*"
                    + "(insert|insertBatch|insertOrUpdate|update|updateById|delete|deleteById"
                    + "|markConfirmed|updateKeyAndPlaceholder)"
                    + "\\s*\\(");

    /** 造一行 DO。🔴 写一行必先造一行，所以这一处就是「写入点」的另一个可靠信号 */
    private static final Pattern ROW_CONSTRUCTION = Pattern.compile("\\bnew\\s+QlzgReportFieldDO\\s*\\(");

    /**
     * 注入那张 Mapper 的字段声明，捕获组 1 是字段名
     *
     * <p>🔴 字段名<b>必须</b>是 {@code reportFieldMapper}，理由写在类注释第 3 条：
     * 它让 {@link #PHYSICAL_WRITE} 那个按名字匹配的探测器<b>完备</b>
     */
    private static final Pattern MAPPER_FIELD = Pattern.compile(
            "^\\s*(?:private|protected|public)\\s+QlzgReportFieldMapper\\s+(\\w+)\\s*;");

    /** 接口一层的方法声明（正好 4 个空格缩进） */
    private static final Pattern INTERFACE_METHOD = Pattern.compile(
            "^ {4}(?!class |interface |enum |record |@)[\\w.<>,\\[\\]?\\s]+?\\s+(\\w+)\\s*\\(");

    /**
     * 🔴 四个<b>只由服务端落定</b>的红标列名，任何一个出现在 ReqVO 上都是缺陷
     *
     * <p>它们分成两对，两对的后果完全不同，所以两对都要禁：
     * <ul>
     *   <li>{@code isMarked} 是 R16 的<b>触发条件</b>。让调用方自己决定标不标红，
     *       等于让他自己决定 R16 触发不触发 —— 而 R16 是「标红但没确认 → BLOCK，不许出稿」，
     *       是 AI 内容进入法定报告的<b>唯一</b>那道闸；</li>
     *   <li>{@code isConfirmed} / {@code confirmedBy} / {@code confirmedAt} 走独立的
     *       {@code /confirm-field} 端点。让「保存值」顺带把红标确认掉，就是「我改完自己确认了」，
     *       而三列会记下这一刻，链条<b>看起来</b>是完整的 ——
     *       质询现场问「这段是谁放行的」，答案是一个刚打完字的人。</li>
     * </ul>
     *
     * <p>⚠️ 刻意<b>不含</b> {@code sourceType} 与 {@code provenanceId}，
     * 而这两个名字看着一样可疑，所以理由要写在这里，否则下一个人会「补全」成六个、
     * 守卫随之恒红、然后被连同规则一起删掉（与 {@code QlzgProvenanceWritePathGuardTest}
     * 那条 {@code EVIDENCE_FIELD} 同一条警告）：
     * <ul>
     *   <li>{@code sourceType} 是<b>前端如实申报</b>的一列（这一格是我手打的 / 是插的话术 /
     *       是测算带来的），而 {@code isMarked} 由服务端<b>按它</b>派生
     *       （{@code QlzgReportFieldSourceTypeEnum#isMarked()}）—— 收申报值不是缺陷，
     *       收派生值才是。⚠️ 申报错了会被闸 A 与 R16 各自抓住，那是另一件事；</li>
     *   <li>{@code provenanceId} 由 {@code validateCitedProvenance} 校验过
     *       （那一行必须存在、必须属于本报告），它是<b>引用</b>不是<b>证据内容</b>。</li>
     * </ul>
     * 🔴 所以本条禁令的判据是「<b>这一列由服务端派生、且派生它的那道判据是一道闸</b>」，
     * 而不是「听起来像状态」
     */
    private static final Pattern RED_MARK_FIELD = Pattern.compile(
            "^\\s*(?:private|protected|public)\\s+[\\w.<>,\\[\\]\\s]+\\s+"
                    + "(isMarked|isConfirmed|confirmedBy|confirmedAt)\\s*[;=]");

    /**
     * 闸 A 的抛出点。🔴 全模块<b>正好一处</b>，在 {@code prepare} 里
     *
     * <p>用「{@code throw exception(} + 码名」这个形状而不是裸码名：
     * 裸码名在 Controller 的 {@code @Operation} 描述、DO 的类注释、
     * {@code ErrorCodeConstants} 的声明行上都合法地出现，
     * 而其中<b>只有 {@code ErrorCodeConstants} 那一行不是注释</b> —— 数它会得到 2
     */
    private static final Pattern GATE_A_THROW = Pattern.compile(
            "throw\\s+exception\\s*\\(\\s*GATE_A_NUMERIC_LEAK\\b");

    /**
     * 判据的抛出形状。🔴 批量与「写的那一半」里一次都不许有
     *
     * <p>🔴 刻意是裸 {@code throw} 而不是 {@code throw exception(}：
     * 本仓所有业务判据都走 {@code ServiceExceptionUtil.exception(...)}，
     * 于是「{@code throw exception(}」看着已经够用 —— 而<b>最可能真的发生</b>的那次回归
     * 是把批量改成「撞到第一个不合格就抛出去」，写出来是 {@code throw e;}
     * （{@code e} 就是那条 {@code catch (ServiceException e)} 抓到的），
     * 前一个形状对它是<b>聋的</b>。而 fail-fast 的后果恰恰是 D-6 义务的反面：
     * 评估师要拿 90 格去逐个试错，而一次批量要等半分钟。
     * <p>⚠️ 实测过可行性才敢放宽：整个 {@code QlzgReportFieldServiceImpl} 里
     * 除 {@code throw exception(} 之外<b>零个</b> {@code throw}，且<b>零个</b> {@code throws} 子句
     * （{@code \bthrow\b} 不匹配 {@code throws}，而多行签名的续行会被
     * {@link #statements} 留在清单里 —— 有 {@code throws} 就会假红）
     */
    private static final Pattern THROWS_ANYTHING = Pattern.compile("\\bthrow\\b");

    /**
     * 接口上<b>正好</b>该有的方法
     *
     * <p>🔴 三个写入口（{@code saveFieldValue} / {@code saveFieldValueBatch} /
     * {@code insertPhrase}）+ 一个挂依据（{@code attachMaterialProvenance}）
     * + 一个确认（{@code confirmField}）+ 五个读 + 一个值形状校验。
     * 钉整份清单而不是「禁 {@code update*}」，理由写在类注释第 4 条
     */
    private static final Set<String> EXPECTED_METHODS = new LinkedHashSet<>(List.of(
            "saveFieldValue", "saveFieldValueBatch", "insertPhrase",
            "attachMaterialProvenance", "confirmField",
            "getFieldsByReport", "getFieldsBySection", "getField",
            "getFieldList", "getPendingFieldList", "validateValueShape"));

    // ==================== 禁令 ====================

    @Test
    @DisplayName("闸 A：qlzg_report_field 的物理写入只在 QlzgReportFieldServiceImpl 里 —— 第二处绕过的是三道校验，不只是一层封装")
    void physicalWritesStayInsideTheService() {
        List<Finding> hits = new ArrayList<>();
        for (Scanned file : filesEndingWith(MODULE, ".java")) {
            hits.addAll(findings(PHYSICAL_WRITE, file));
        }
        assertFalse(hits.isEmpty(),
                "一处写入调用都没扫到：说明扫描域认错了目录，本条禁令是假绿");
        List<Finding> outsiders = hits.stream()
                .filter(f -> !FIELD_SERVICE_IMPL.equals(f.fileName()))
                .toList();
        assertTrue(outsiders.isEmpty(), () -> report(
                "saveFieldValue 那条链上有三道校验（章节归属、字段键合法、闸 A）"
                        + "只在写的那一刻问得出来。从别处直接调 Mapper 的话它们一道也不跑，"
                        + "而库照样收下那一行、接口照样返回 200 —— "
                        + "渲染照渲、Word 照排、复核全绿，"
                        + "直到质询现场有人问「这个金额是哪来的」",
                outsiders,
                "改走 QlzgReportFieldService#saveFieldValue（批量用 saveFieldValueBatch）。"
                        + "🔴 别在本守卫上开例外：「功能上逐字等价」的第二写路径"
                        + "正是它危险的地方 —— 一个带例外的守卫，"
                        + "下一个人加第二个例外时看不出区别"));
        // 🔴 四处，形状逐个钉住。多数一处 = 有一条边绕开了那三道校验；
        //    少数一处 = 那个写入口已经没了，而接口上还声明着它
        assertEquals(4, hits.size(), () -> report(
                "应当正好四处写入：confirmField 的 markConfirmed、insertField 的 insert "
                        + "与紧跟其后补 provenance_id 的 updateById、updateField 的 updateById",
                hits,
                "多出来的那一处先回 QlzgReportFieldService 的类注释读一遍「为什么必须有唯一入口」"));
        assertEquals(1, countShape(hits, "markConfirmed"), "确认红标只有一个写入点");
        assertEquals(1, countShape(hits, "insert"), "新建一格只有一个写入点");
        assertEquals(2, countShape(hits, "updateById"),
                "改值那一处 + 新建后补 provenance_id 那一处。"
                        + "🔴 第三处 updateById 大概率是「只设两列再 updateById」—— "
                        + "那会把四态值全部清成 NULL（QlzgReportFieldDO 类注释的 ALWAYS）");
        assertEquals(0, countShape(hits, "updateKeyAndPlaceholder"),
                "这个写方法今天零个调用方（见 PHYSICAL_WRITE 的注释）。"
                        + "要接线先回答两件事：改完键名还合不合法（requireFieldKeyKnown）、"
                        + "那份 Word 还作不作数（markComposeStale）");
    }

    @Test
    @DisplayName("闸 A：new QlzgReportFieldDO() 全模块只有一处 —— 写一行必先造一行，所以这就是写入点的另一个信号")
    void theRowIsConstructedInExactlyOnePlace() {
        List<Finding> hits = new ArrayList<>();
        for (Scanned file : filesEndingWith(MODULE, ".java")) {
            hits.addAll(findings(ROW_CONSTRUCTION, file));
        }
        assertEquals(1, hits.size(), () -> report(
                "第二处构造点意味着有人在自己手里攒一行 DO，"
                        + "而攒出来之后能做的事只有 insert 与 updateById —— "
                        + "两条都绕开了 saveFieldValue 那条链上的三道校验",
                hits,
                "要写就调 QlzgReportFieldService#saveFieldValue，它收的是 ReqVO，"
                        + "调用方压根不需要见到 DO。"
                        + "🔴 读侧不需要这一条：selectListByReportId 回来的是库里的行，不用 new"));
        assertEquals(FIELD_SERVICE_IMPL, hits.get(0).fileName(),
                "唯一那一处应当是 Service 实现（insertField 的第一行）。"
                        + "出现在别处说明有人在自己装配字段行");
    }

    @Test
    @DisplayName("🔴 注入 QlzgReportFieldMapper 的字段必须叫 reportFieldMapper —— 它让第 1 条按名字匹配的探测器完备")
    void theMapperIsAlwaysNamedReportFieldMapper() {
        List<Finding> hits = new ArrayList<>();
        List<String> wrongNames = new ArrayList<>();
        for (Scanned file : filesEndingWith(MODULE, ".java")) {
            int no = 0;
            for (String line : file.lines()) {
                no++;
                if (isComment(line)) {
                    continue;
                }
                Matcher matcher = MAPPER_FIELD.matcher(line);
                if (!matcher.find()) {
                    continue;
                }
                hits.add(new Finding(file.where(), file.fileName(), no, line.trim()));
                if (!"reportFieldMapper".equals(matcher.group(1))) {
                    wrongNames.add(file.where() + ':' + no + "  叫 " + matcher.group(1));
                }
            }
        }
        assertTrue(wrongNames.isEmpty(),
                "这些字段注入的是同一张 Mapper，而名字不是 reportFieldMapper：\n    "
                        + String.join("\n    ", wrongNames)
                        + "\n怎么改：改回 reportFieldMapper。"
                        + "🔴 这条不是命名洁癖：本类第 1 条禁令按【reportFieldMapper.xxx(】这个形状匹配，"
                        + "换个名字它就在编译期合法、在守卫上隐形 —— 一个探不到的绕法比一个被禁的绕法坏得多");
        assertEquals(MAPPER_INJECTORS.size(), hits.size(), () -> report(
                "应当正好七处注入（一个写侧 + 六个读侧），而合法的只有第一个能写。"
                        + "多一处 = 有人新开了一个读写点，先去类注释最后一段确认它是读侧还是写侧",
                hits,
                "读侧不需要改任何东西（第 1 条只禁写方法）；"
                        + "写侧一律改走 QlzgReportFieldService"));
        Set<String> names = new LinkedHashSet<>();
        hits.forEach(f -> names.add(f.fileName()));
        assertEquals(new LinkedHashSet<>(MAPPER_INJECTORS), names,
                "注入点与本类钉的七个文件对不上");
    }

    @Test
    @DisplayName("QlzgReportFieldService 正好声明这十一个方法 —— 多出来的那一个大概率是一条绕过校验的批量写")
    void theServiceInterfaceDeclaresExactlyTheKnownMethods() {
        Scanned iface = singleFile(MODULE + "service/report/" + FIELD_SERVICE);
        Set<String> declared = new LinkedHashSet<>();
        int no = 0;
        for (String line : iface.lines()) {
            no++;
            if (isComment(line)) {
                continue;
            }
            Matcher matcher = INTERFACE_METHOD.matcher(line);
            if (matcher.find()) {
                declared.add(matcher.group(1));
            }
        }
        assertEquals(EXPECTED_METHODS, declared, () -> report(
                "这张表上的四态值【只填一态】、红标与确认三列【只由服务端派生】，"
                        + "而两个不变式都只在 saveFieldValue 那条链上成立。"
                        + "写入口只有 saveFieldValue / saveFieldValueBatch / insertPhrase / "
                        + "attachMaterialProvenance / confirmField",
                findings(INTERFACE_METHOD, iface),
                "批量诉求已经被 saveFieldValueBatch 接住了（D-6），"
                        + "它逐条走完整的 prepare，闸 A 一格都不跳。"
                        + "🔴 加任何新方法都要同时改本类的 EXPECTED_METHODS，"
                        + "那是一次看得见的决定，比一个悄悄长出来的 batchInsertFields 好"));
    }

    @Test
    @DisplayName("R16：四个红标列名一个都不许出现在 ReqVO 上 —— 让前端提交 isMarked 等于让他自己决定那道闸触发不触发")
    void noRequestVoCarriesTheRedMarkColumns() {
        List<Finding> hits = new ArrayList<>();
        for (Scanned file : filesEndingWith(ADMIN_DIR, "ReqVO.java")) {
            hits.addAll(findings(RED_MARK_FIELD, file));
        }
        assertTrue(hits.isEmpty(), () -> report(
                "R16（标红未确认 → BLOCK）是 AI 内容进入法定报告的唯一那道闸，"
                        + "而 is_marked 是它的触发条件、is_confirmed 是它的解除条件。"
                        + "收上来一个 isConfirmed，界面上看不出区别，"
                        + "档案里那一行就成了「我改完自己确认了」",
                hits,
                "把它从那个 ReqVO 上摘掉：is_marked 由服务端按 "
                        + "QlzgReportFieldSourceTypeEnum#isMarked() 落定，"
                        + "确认走独立的 /confirm-field 端点（确认人与确认时间从登录上下文取，不收参数）。"
                        + "🔴 别顺手把 sourceType / provenanceId 也加进 RED_MARK_FIELD："
                        + "那两个是【前端如实申报、服务端校验】的列，不是服务端派生的闸判据，"
                        + "报了守卫就恒红，而恒红的守卫会被下一个人删掉 —— 判据见它的注释"));
    }

    @Test
    @DisplayName("🔴 D-6：闸 A 只有一个抛出点，而批量与逐格走的是【同两个】私有方法 —— 风险表第 12 条的登记处")
    void gateAHasOneThrowSiteAndTheBatchGoesThroughIt() {
        // ① 闸 A 在全模块只有一个抛出点
        List<Finding> gates = new ArrayList<>();
        for (Scanned file : filesEndingWith(MODULE, ".java")) {
            gates.addAll(findings(GATE_A_THROW, file));
        }
        assertEquals(1, gates.size(), () -> report(
                "闸 A（AI 不许产数字）必须【只有一个】抛出点，而它要在 prepare 里 —— "
                        + "prepare 是逐格与批量共用的那一半。"
                        + "两处 = 有人给批量另开了一条校验；"
                        + "零处 = 闸 A 被挪进了 write 或某个批量专用的预检",
                gates,
                "把它挪回 prepare。🔴 挪进 write 的后果是「先写、后判」—— "
                        + "批量那条路上它会写完 89 格再在第 90 格上抛，"
                        + "而那 89 格是靠事务回滚收回去的，不是靠结构"));
        assertEquals(FIELD_SERVICE_IMPL, gates.get(0).fileName());

        Scanned impl = singleFile(MODULE + "service/report/" + FIELD_SERVICE_IMPL);

        // ② 闸 A 那唯一一处就在 prepare 的方法体里
        Body prepare = methodBody(impl, "private PreparedField prepare(");
        assertTrue(statements(prepare).stream().anyMatch(l -> GATE_A_THROW.matcher(l).find()),
                "闸 A 的抛出点不在 prepare 的方法体里 —— 逐格与批量就不再共用这一道判据了");

        // ③ prepare 整段只读：一次物理写都没有
        List<Finding> writesInPrepare = matching(statementFindings(prepare), PHYSICAL_WRITE);
        assertTrue(writesInPrepare.isEmpty(), () -> report(
                "prepare 是「只读的一半」，而批量那条纪律【全靠它只读】成立："
                        + "「有格子被拒」这一刻库里什么都没发生，所以可以直接返回结构化响应体"
                        + "（HTTP 200、code 0），不需要任何回滚机制。"
                        + "往里加一个写，批量就变成「写了一半才发现不合格」—— "
                        + "而 idx_report_key 不是唯一索引、一个键只渲一行，"
                        + "重发整批会给已写成的那些格再造一行，第二行【静默不渲染】",
                writesInPrepare,
                "把那个写挪进 write（或它调的 insertField / updateField）。"
                        + "🔴 prepare 里读一次 selectById 是合法的（改值那一支的两道归属校验是判据），"
                        + "本条只禁写方法"));

        // ④ saveFieldValue 就是「prepare 再 write」一行，没有被重新内联回一整套校验
        List<String> single = statements(methodBody(impl, "public Long saveFieldValue("));
        assertEquals(List.of("return write(prepare(reqVO), reqVO);"), single,
                "逐格保存的方法体应当【正好】是这一行。"
                        + "🔴 把那条校验链重新内联回来，就得到本仓最忌讳的「两套实现」："
                        + "同一个请求走 /field/save 与走 /field/save-batch 会给出不同的判定，"
                        + "而两个端点都返回 200。"
                        + "要加一道判据就加进 prepare —— 那样两个入口一起生效");

        // ⑤ 批量自己不带任何判据：它只是「prepare N 次，全过了才 write N 次」
        Body batch =
                methodBody(impl, "public QlzgReportFieldBatchSaveRespVO saveFieldValueBatch(");
        List<String> batchBody = statements(batch);
        assertTrue(batchBody.stream().anyMatch(l -> l.contains("prepare(item)")),
                "批量没有逐条调 prepare —— 那正是风险表第 12 条的形状（为性能把校验挪到批量之外）");
        assertTrue(batchBody.stream().anyMatch(l -> l.contains("write(prepared.get(i), items.get(i))")),
                "批量没有逐条调 write —— 它大概在自己装配 DO 并直接 insert");
        List<Finding> throwsInBatch = matching(statementFindings(batch), THROWS_ANYTHING);
        assertTrue(throwsInBatch.isEmpty(), () -> report(
                "批量【不抛】「格子填得不对」这一族的错：它们进 failures 清单一次性返回，"
                        + "HTTP 200、body 的 code 也是 0。抛第一个错（包括把 catch 到的那个 e 原样抛出去）"
                        + "就退化成逐个试，而一次批量要等半分钟",
                throwsInBatch,
                "把那一道判据挪进 prepare —— 它会被逐条收集进 failures，"
                        + "而且逐格提交时也一并生效"));

        // ⑥ 写的那一半不含判据（resolveProvenanceId 那一族除外，它不在本条的扫描范围里）
        for (String signature : List.of("private Long insertField(", "private Long updateField(")) {
            List<Finding> throwsInWrite =
                    matching(statementFindings(methodBody(impl, signature)), THROWS_ANYTHING);
            assertTrue(throwsInWrite.isEmpty(), () -> report(
                    signature + " 是「写的一半」，而判据一律在 prepare 里 —— "
                            + "这个分工就是「批量要么全写、要么一格不写」那条性质的兑现方式。"
                            + "🔴 所以改动这条链时不要把任何一个判据挪进写的那一半："
                            + "挪一个，批量就多一种「写了一半才发现不合格」的形状",
                    throwsInWrite,
                    "把那一道判据挪进 prepare"));
        }
    }

    // ==================== 自检 ====================

    @Test
    @DisplayName("自检 —— 扫描域不是空集，而且是递归通配（新加一个宿主目录会自动进来）")
    void scanDomainIsNotVacuous() {
        List<Scanned> all = filesEndingWith(MODULE, ".java");
        assertTrue(all.size() >= 300,
                "qlzg 主源全树下应当至少有 300 个 .java —— 扫到 " + all.size()
                        + " 个说明递归没生效，六条禁令全是假绿");
        List<String> names = all.stream().map(Scanned::fileName).toList();
        assertTrue(names.contains(FIELD_SERVICE_IMPL),
                "唯一合法的写入者不在扫描域里，于是「正好四处」会红在 0 上");
        assertTrue(names.contains("QlzgRuleFactLoader.java"),
                "递归没走到 engine/rule/ 那一层：六个读侧注入点之一不在域里");
        assertTrue(names.contains("QlzgReportTableAssembler.java"),
                "阶段 3 新加的表格装配器不在扫描域里 —— 它是这张表最新的一个读侧宿主");

        List<Scanned> reqVos = filesEndingWith(ADMIN_DIR, "ReqVO.java");
        assertTrue(reqVos.size() >= 30,
                "controller/admin 全树下应当至少有 30 个 ReqVO —— 扫到 " + reqVos.size()
                        + " 个说明递归没生效，第 5 条禁令是假绿");
        List<String> voNames = reqVos.stream().map(Scanned::fileName).toList();
        assertTrue(voNames.contains("QlzgReportFieldSaveReqVO.java"),
                "递归只走到了第一层：report/vo/ 下的 ReqVO 没进来");
        assertTrue(voNames.contains("QlzgReportFieldBatchSaveReqVO.java"),
                "D-6 那个批量 ReqVO 不在域里 —— 而它的 items 元素【就是】逐格那个 ReqVO，"
                        + "所以「批量不收红标列」这件事一半靠它、一半靠 @Valid 的级联");
        assertFalse(voNames.contains("QlzgReportFieldRespVO.java"),
                "RespVO 不该进扫描域：它【就要】带这四列（作业台显示的就是红标与确认状态）");
    }

    @Test
    @DisplayName("自检 —— 七个探测器各自仍抓得住它们要抓的东西，且不误伤合法的形状（假绿比红更危险）")
    void detectorsStillCatchWhatTheyWereWrittenFor() {
        Scanned illegal = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                "        reportFieldMapper.insert(row);",
                "        reportFieldMapper.updateKeyAndPlaceholder(id, key, placeholder);",
                "        reportFieldMapper.markConfirmed(id, by, at);",
                "        QlzgReportFieldDO row = new QlzgReportFieldDO();",
                "    private QlzgReportFieldMapper fieldMapper;",
                "    private Boolean isMarked;",
                "    private LocalDateTime confirmedAt;",
                "        throw exception(GATE_A_NUMERIC_LEAK, key, kind);",
                "                throw e;",
                ""));
        assertEquals(3, count(PHYSICAL_WRITE, illegal),
                "insert / updateKeyAndPlaceholder / markConfirmed 三个形状都要抓到");
        assertEquals(1, count(ROW_CONSTRUCTION, illegal));
        assertEquals(1, count(MAPPER_FIELD, illegal),
                "换了名字的注入也要抓到 —— 它正是第 3 条禁令存在的理由");
        assertEquals(2, count(RED_MARK_FIELD, illegal));
        assertEquals(1, count(GATE_A_THROW, illegal));
        assertEquals(2, count(THROWS_ANYTHING, illegal),
                "🔴 两个形状都要抓到，而【第二个】才是批量最可能真的退化成 fail-fast 的那一个"
                        + "（把 catch 到的 e 原样抛出去）—— 判据见 THROWS_ANYTHING 的注释");

        // 🔴 INTERFACE_METHOD 刻意【单独】用一份接口形状的夹具：
        //    它的正则只认「4 个空格缩进 + 空白 + 标识符 + 左括号」，
        //    于是一条 8 空格缩进的语句 `new QlzgReportFieldDO()` 也会撞上它
        //    （" new QlzgReportFieldDO(" 就是「空白 + 标识符 + 左括号」）。
        //    生产上这个探测器【只】喂进 QlzgReportFieldService 一个文件，
        //    那个文件里 4 空格缩进的非注释行只可能是方法声明 ——
        //    把两种形状混进一份夹具，测的就不是探测器而是夹具
        Scanned illegalIface = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                "    Long saveFieldValue(QlzgReportFieldSaveReqVO reqVO);",
                "    int batchInsertFields(Long reportId, List<QlzgReportFieldDO> rows);",
                ""));
        assertEquals(2, count(INTERFACE_METHOD, illegalIface),
                "saveFieldValue 与那个偷偷长出来的 batchInsertFields 都要抓到");

        Scanned legal = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                "        List<QlzgReportFieldDO> rows = reportFieldMapper.selectListByReportId(id);",
                "        Long unconfirmed = reportFieldMapper.countMarkedUnconfirmed(id);",
                "        QlzgReportFieldDO row = reportFieldMapper.selectById(id);",
                "        var wrapper = new LambdaQueryWrapperX<QlzgReportFieldDO>();",
                "    private QlzgReportFieldMapper reportFieldMapper;",
                "    private String sourceType;",
                "    private Long provenanceId;",
                "    private Long sourceRefId;",
                "    private String fieldKind;",
                ""));
        assertEquals(0, count(PHYSICAL_WRITE, legal),
                "读侧的 selectXxx / countXxx 一个都不许报：报了六个合法的注入点就会逼着有人来开例外");
        assertEquals(0, count(ROW_CONSTRUCTION, legal),
                "LambdaQueryWrapperX<QlzgReportFieldDO> 不是造一行 DO，不许报");
        assertEquals(1, count(MAPPER_FIELD, legal), "名字对的那一处要被数到（它是七处之一）");
        assertEquals(0, count(RED_MARK_FIELD, legal),
                "🔴 sourceType / provenanceId / sourceRefId 三个都不许报 —— "
                        + "它们是【前端如实申报、服务端校验】的列，不是服务端派生的闸判据，"
                        + "报了守卫就恒红，而恒红的守卫会被下一个人删掉；判据见 RED_MARK_FIELD 的注释");
        assertEquals(0, count(GATE_A_THROW, legal));
        assertEquals(0, count(THROWS_ANYTHING, legal),
                "读侧一行 throw 都没有 —— 报了就会逼着有人在第 6 条禁令上开例外");

        Scanned legalIface = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                "    QlzgReportFieldBatchSaveRespVO saveFieldValueBatch(QlzgReportFieldBatchSaveReqVO reqVO);",
                "    List<QlzgReportFieldDO> getFieldsByReport(Long reportId);",
                "    void validateValueShape(QlzgReportFieldSaveReqVO reqVO,",
                "                            QlzgReportFieldKindEnum kind);",
                ""));
        assertEquals(3, count(INTERFACE_METHOD, legalIface),
                "三个真实声明都要被数到（第三个跨两行，正则只认第一行，"
                        + "实测 validateValueShape 的声明正是这个形状）");
    }

    @Test
    @DisplayName("自检 —— 方法体抽取真的抽到了东西（抽错了会静默给出一个空方法体，于是「里面没有 throw」变成假绿）")
    void methodBodyExtractionIsNotEmpty() {
        Scanned impl = singleFile(MODULE + "service/report/" + FIELD_SERVICE_IMPL);
        Body prepare = methodBody(impl, "private PreparedField prepare(");
        assertTrue(prepare.lines().size() >= 40,
                "prepare 的方法体应当至少有 40 行（它是那条校验链的全部），抽到 "
                        + prepare.lines().size() + " 行说明花括号定界算错了");
        assertTrue(prepare.lines().stream().anyMatch(l -> l.contains("requireEditableReport")),
                "抽出来的 prepare 里没有第一道判据 —— 定界错了");
        assertTrue(prepare.lines().stream().anyMatch(l -> l.contains("validateValueShape")),
                "抽出来的 prepare 里没有最后一道判据 —— 定界提前收尾了");

        assertTrue(methodBody(impl, "private Long insertField(").lines().stream()
                        .anyMatch(l -> l.contains("markComposeStale(report)")),
                "抽出来的 insertField 缺了最后一步 —— 定界提前收尾了");
        assertTrue(methodBody(impl, "private Long updateField(").lines().stream()
                        .anyMatch(l -> l.contains("reportFieldMapper.updateById(row)")),
                "抽出来的 updateField 缺了那一次写 —— 定界提前收尾了");

        // 🔴 statements 摘掉签名行与收尾花括号，这三条钉的是它自己：
        //    头两条是逐字投影（合成夹具），第三条是它对真的方法体也成立
        Body synthetic = new Body("Synthetic.java", "Synthetic.java", 100, List.of(
                "    private Long insertField(QlzgReportDO report,",
                "                            QlzgReportFieldSaveReqVO reqVO) {",
                "        // 🔴 一句解释禁令的注释",
                "",
                "        QlzgReportFieldDO row = new QlzgReportFieldDO();",
                "        reportFieldMapper.insert(row);",
                "    }"));
        assertEquals(List.of(
                        "QlzgReportFieldSaveReqVO reqVO) {",
                        "QlzgReportFieldDO row = new QlzgReportFieldDO();",
                        "reportFieldMapper.insert(row);"),
                statements(synthetic),
                "签名首行、注释行、空行、收尾那个花括号都要被摘掉，其余逐行 trim —— "
                        + "🔴 跨两行的签名只摘掉第一行，第二行留着是对的："
                        + "它不含 throw，而摘掉它需要一个真解析器");
        assertEquals(List.of(new Finding("Synthetic.java", "Synthetic.java", 105,
                        "reportFieldMapper.insert(row);")),
                matching(statementFindings(synthetic), PHYSICAL_WRITE),
                "🔴 报出来的必须是【文件里的真行号】。第 ③⑤⑥ 支的报错要指着那一行，"
                        + "指着「:0」等于让人拿一段文本去 grep 一个 1400 行的文件");
        List<String> prepareStatements = statements(prepare);
        assertFalse(prepareStatements.contains(prepare.lines().get(0)),
                "签名行还留在语句清单里 —— 第 6 条禁令的第 ④ 支会恒红在一条永远正确的源码上");
        assertTrue(prepareStatements.stream().anyMatch(l -> GATE_A_THROW.matcher(l).find()),
                "摘完之后闸 A 那一句不见了 —— 第 ② 支会假绿");

        // 🔴 抽不出来必须【大声报错】，这一条钉的就是那一句
        assertThrowsLike(() -> methodBody(impl, "private Long noSuchMethod("),
                "抽一个不存在的方法应当报错而不是返回空清单 —— "
                        + "空清单会让「里面一次 throw 都没有」这条禁令变成假绿");
    }

    @Test
    @DisplayName("自检 —— 注释行一律跳过：解释禁令的那段文字不该触发禁令")
    void commentsAreSkipped() {
        Scanned synthetic = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                " * 🔴 写入点只有四处：{@code markConfirmed}、{@code insert}、两次 {@code updateById}。",
                " *   绕过它的形状是 {@code reportFieldMapper.insert(row)} 与 {@code new QlzgReportFieldDO()}。",
                " *   而 {@code private QlzgReportFieldMapper fieldMapper;} 会让探测器失效。",
                " *   接口上不该长出 {@code int batchInsertFields(Long reportId, List<QlzgReportFieldDO> rows);}。",
                " *   {@code updateKeyAndPlaceholder} 今天零个调用方，接线前先回答两件事。",
                " *   {@code throw e;} 是批量退化成 fail-fast 的形状，{@code throw exception(...)} 是判据的形状。",
                "   // reportFieldMapper.markConfirmed(id, by, at);",
                "    private String reportNo;"));
        assertEquals(0, count(PHYSICAL_WRITE, synthetic));
        assertEquals(0, count(ROW_CONSTRUCTION, synthetic));
        assertEquals(0, count(MAPPER_FIELD, synthetic));
        assertEquals(0, count(INTERFACE_METHOD, synthetic));
        assertEquals(0, count(RED_MARK_FIELD, synthetic),
                "🔴 这一条对本类尤其要紧：QlzgReportFieldSaveReqVO 的类注释、"
                        + "QlzgReportFieldDO 的类注释与本类的类注释"
                        + "都指名道姓地解释过这四列为什么不该收，"
                        + "不跳注释的话守卫会红在解释规则的那几段文字上");
        assertEquals(0, count(GATE_A_THROW, synthetic));
        assertEquals(0, count(THROWS_ANYTHING, synthetic),
                "🔴 这一条对第 6 条禁令的第 ⑤⑥ 两支要紧：批量那段的方法体里"
                        + "有一整段解释「为什么不做批量优化」的注释，"
                        + "而 {@code saveFieldValueBatch} 的 javadoc 里逐字写着"
                        + "「别的运行时异常一律逃出去」—— 不跳注释的话守卫红在解释规则的那几段文字上");
        assertFalse(isComment("    private String reportNo;"),
                "真的字段声明不能被当成注释跳掉，否则守卫整个空转");
    }

    // ==================== 机械 ====================

    private record Finding(String where, String fileName, int line, String text) {
    }

    private record Scanned(String where, String fileName, List<String> lines) {
    }

    /**
     * {@link #methodBody} 抽出来的那一段（<b>含</b>签名行与收尾花括号）
     *
     * <p>{@code firstLine} 是签名行在<b>文件里</b>的行号（1 起），
     * 于是 {@code lines.get(i)} 对应文件的第 {@code firstLine + i} 行
     *
     * <p>🔴 这个组件不是洁癖，是<b>报错可用性</b>：
     * 第 ③⑤⑥ 三支拿 {@link #statementFindings(Body)} 去数违规，
     * 而 {@code statements} 的投影把行号丢掉了。丢了之后守卫的报错只能指着
     * {@code QlzgReportFieldServiceImpl.java:0}，
     * 让下一个人拿一段去掉了缩进的文本去 grep 一个 1400 行的文件 ——
     * 而它偏偏<b>能</b>搜到（文本还在），于是看上去像「守卫在说胡话」而不是「守卫没给行号」。
     * {@link #methodBodyExtractionIsNotEmpty()} 钉的就是这个行号
     */
    private record Body(String where, String fileName, int firstLine, List<String> lines) {
    }

    private static List<Finding> findings(Pattern pattern, Scanned file) {
        List<Finding> all = new ArrayList<>();
        int no = 0;
        for (String line : file.lines()) {
            no++;
            if (isComment(line)) {
                continue;
            }
            if (pattern.matcher(line).find()) {
                all.add(new Finding(file.where(), file.fileName(), no, line.trim()));
            }
        }
        return all;
    }

    private static int count(Pattern pattern, Scanned file) {
        return findings(pattern, file).size();
    }

    /** 在已经扫出来的命中里数某一个方法名的形状（第 1 条禁令要按形状逐个钉住） */
    private static long countShape(List<Finding> hits, String methodName) {
        return hits.stream().filter(f -> f.text().contains("." + methodName + "(")).count();
    }

    /**
     * 🔴 只认<b>整行</b>是注释的那三种形状（{@code *} / {@code //} / {@code /*}），
     * 不解析块注释的起止
     *
     * <p>够用而且不会假绿：本仓的 javadoc 一律每行以 {@code *} 开头，
     * 而字段声明与方法调用永远不在 {@code *} 开头的那一行上。
     * 行尾注释（{@code foo(); // bar}）不在跳过之列 ——
     * 那种形状里出现一次 {@code reportFieldMapper.insert} 同样是违规
     */
    private static boolean isComment(String line) {
        String trimmed = line.trim();
        return trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*");
    }

    /**
     * 抽出一个方法的方法体（<b>含</b>签名那一行），按花括号深度定界
     *
     * <p>🔴 找不到、找到多于一个、或者走到文件末尾深度都回不到 0，一律<b>大声报错</b>：
     * 静默返回空清单会让「方法体里没有 throw」这一族禁令变成<b>假绿</b>
     * （{@link #methodBodyExtractionIsNotEmpty()} 钉的就是这件事）
     *
     * <p>⚠️ 数花括号时跳过注释行，但<b>不</b>解析字符串字面量 ——
     * 于是字符串里一个<b>落单</b>的 {@code &#123;} 或 {@code &#125;} 会让深度算错。
     * 本类抽的五个方法里只有 {@code updateField} 带日志，而它的占位符是 {@code {}}，
     * <b>成对</b>出现，深度照旧回得到 0。
     * 🔴 所以往这五个方法里加一句带<b>落单</b>花括号的字符串（例如 JSON 样例）之前，
     * 要先给这一处补一个字符串感知的扫描
     */
    private static Body methodBody(Scanned file, String signatureFragment) {
        List<Integer> starts = new ArrayList<>();
        for (int i = 0; i < file.lines().size(); i++) {
            if (file.lines().get(i).contains(signatureFragment)) {
                starts.add(i);
            }
        }
        if (starts.size() != 1) {
            return fail(file.where() + " 里「" + signatureFragment + "」应当正好一处，实际 "
                    + starts.size() + " 处 —— 抽错了方法体，本类第 6 条禁令全是假绿");
        }
        int depth = 0;
        boolean opened = false;
        List<String> body = new ArrayList<>();
        for (int i = starts.get(0); i < file.lines().size(); i++) {
            String line = file.lines().get(i);
            body.add(line);
            if (!isComment(line)) {
                for (char c : line.toCharArray()) {
                    if (c == '{') {
                        depth++;
                        opened = true;
                    } else if (c == '}') {
                        depth--;
                    }
                }
            }
            if (opened && depth <= 0) {
                return new Body(file.where(), file.fileName(), starts.get(0) + 1, body);
            }
        }
        return fail(file.where() + " 里「" + signatureFragment
                + "」的花括号到文件末尾都没闭合 —— 定界算错了");
    }

    /**
     * 方法体里的<b>语句</b>，<b>带真行号</b>：摘掉签名那一行与收尾那个花括号，
     * 再摘掉注释与空行，最后逐行 {@code trim}
     *
     * <p>🔴 摘签名行是必须的：{@link #methodBody} 返回的第一行就是签名
     * （它靠那一行找花括号的起点），把它留在里面会让「方法体<b>正好</b>是这一行」这类断言
     * <b>恒红</b>在一条永远正确的源码上 —— 而一条恒红的断言会被下一个人删掉，
     * 连同它守的那条规则一起（见风险表第 35 条）。
     * 🔴 本类第 6 条禁令的第 ③⑤⑥ 三支都拿这个投影去数「有没有 throw」，
     * 签名行本身不含 {@code throw}，所以那三支即使漏摘也不会假绿；
     * 会假绿的是第 ④ 支（{@code assertEquals} 整段），而它就是当初写出这个方法的原因
     */
    private static List<Finding> statementFindings(Body body) {
        List<String> lines = body.lines();
        List<Finding> out = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            String raw = lines.get(i);
            if (i == lines.size() - 1 && raw.trim().equals("}")) {
                continue;
            }
            if (raw.isBlank() || isComment(raw)) {
                continue;
            }
            out.add(new Finding(body.where(), body.fileName(), body.firstLine() + i, raw.trim()));
        }
        return out;
    }

    /** {@link #statementFindings(Body)} 的文本投影（第 ②④⑤ 支要比内容、不要行号） */
    private static List<String> statements(Body body) {
        return statementFindings(body).stream().map(Finding::text).toList();
    }

    /** 在已经摘好的那批语句里挑出命中某个形状的，<b>保留</b>它们的真行号 */
    private static List<Finding> matching(List<Finding> findings, Pattern pattern) {
        return findings.stream().filter(f -> pattern.matcher(f.text()).find()).toList();
    }

    /** 取扫描域里<b>正好一个</b>文件，取不到或多于一个都大声报错 */
    private static Scanned singleFile(String relative) {
        List<Scanned> matched = filesEndingWith(MODULE, ".java").stream()
                .filter(f -> f.where().endsWith(relative))
                .toList();
        assertEquals(1, matched.size(), "扫描域里 " + relative + " 应当正好一个，实际 " + matched.size());
        return matched.get(0);
    }

    /**
     * 递归列出 {@code dir} 下所有文件名以 {@code suffix} 结尾的 {@code .java}
     *
     * <p>🔴 目录不存在就<b>大声报错</b>：静默返回空集等于那一棵树从此无人看守，
     *    而六条禁令在它上面自动全绿 —— 那比红更难发现
     */
    private static List<Scanned> filesEndingWith(String dir, String suffix) {
        Path root = repoRoot().resolve(dir);
        assertTrue(Files.isDirectory(root), "扫描域目录不存在：" + root.toAbsolutePath());
        List<Path> matched = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(suffix))
                    .sorted()
                    .forEach(matched::add);
        } catch (IOException e) {
            return fail("走不动 " + root.toAbsolutePath() + "：" + e);
        }
        List<Scanned> files = new ArrayList<>(matched.size());
        for (Path file : matched) {
            String relative = repoRoot().relativize(file).toString().replace('\\', '/');
            files.add(new Scanned(relative, file.getFileName().toString(),
                    List.of(readText(file).split("\n", -1))));
        }
        return files;
    }

    private static String readText(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return fail("读不出 " + file.toAbsolutePath() + "：" + e);
        }
    }

    /** 断言一段代码抛 {@link AssertionError}（{@code fail(...)} 抛的就是它） */
    private static void assertThrowsLike(Runnable runnable, String message) {
        try {
            runnable.run();
        } catch (AssertionError expected) {
            return;
        }
        fail(message);
    }

    /**
     * 从 surefire 的工作目录（模块 basedir）向上找仓库根
     *
     * <p>🔴 这一份是从 {@code QlzgProvenanceWritePathGuardTest} 抄来的第 <b>九</b> 份拷贝。
     * 抄而不是抽公共类，理由与前八份一致：它只被测试用，
     * 而放进 {@code enlev-spring-boot-starter-test} 的 main 源码会进生产 jar
     */
    private static Path repoRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++, dir = dir.getParent()) {
            if (!Files.isRegularFile(dir.resolve("pom.xml"))) {
                continue;
            }
            try (Stream<Path> children = Files.list(dir)) {
                long modules = children.filter(Files::isDirectory)
                        .filter(p -> p.getFileName().toString().startsWith("enlev-module-"))
                        .count();
                if (modules >= 5) {
                    return dir;
                }
            } catch (IOException ignored) {
                // 这一层读不动就继续向上，最终由下面的 fail 兜住
            }
        }
        return fail("从 " + Paths.get("").toAbsolutePath() + " 向上 8 层都没找到仓库根"
                + "（认法：有 pom.xml 且直接子目录里 ≥5 个 enlev-module-*）");
    }

    private static String report(String why, List<Finding> findings, String howToFix) {
        StringBuilder sb = new StringBuilder();
        sb.append(why).append("\n");
        for (Finding finding : findings) {
            sb.append("  ").append(finding.where()).append(':').append(finding.line())
                    .append("  ").append(finding.text()).append('\n');
        }
        sb.append("怎么改：").append(howToFix);
        return sb.toString();
    }

}
