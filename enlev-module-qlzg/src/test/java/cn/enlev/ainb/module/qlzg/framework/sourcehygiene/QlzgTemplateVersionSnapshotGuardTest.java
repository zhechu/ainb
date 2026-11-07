package cn.enlev.ainb.module.qlzg.framework.sourcehygiene;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * {@code TemplateVersionSnapshotInArchiveIT} —— 方案 §19.3 测试 <b>#30</b> 第 <b>④</b> 条的<b>源码那半张网</b>
 *
 * <h3>🔴 类名为什么不是清单上那个 {@code ...IT}</h3>
 * surefire 的默认 includes 只有 {@code *Test.java} / {@code Test*.java} / {@code *Tests.java}
 * / {@code *TestCase.java}，而本仓<b>没有配 failsafe</b> —— 一个叫 {@code *IT} 的类
 * <b>永远不会被执行</b>，而它在清单上看起来是「已交付」。
 * 同一条处置见 {@code QlzgWorkModeM0Test}（清单第 1 条）。
 *
 * <h3>🔴 为什么库层面的那一份（{@code QlzgTemplateVersionMapperTest}）不够，要有这一份</h3>
 * #30 ④ 的原话是「{@code qlzg_template_version} <b>没有 100 版滚动窗口</b>
 * —— 发到第 101 版，第 1 版<b>必须还在</b>」，而滚动窗口<b>不是一种库状态，是一段代码</b>：
 * infra 那个现成的样板是
 * {@code FormDesignVersionServiceImpl#trimOldVersions} 里一句
 * {@code formDesignVersionMapper.deleteOldestVersions(designId, excess)}。
 * 一句 DELETE 在真库上照样成功、返回 1、<b>没有任何异常</b> ——
 * 而 DB 测试插完 101 行之后断言「第 1 版还在」，它<b>永远不会去调那一句</b>，
 * 因为触发它的条件是「走一遍发布」。于是两份测试各测一半：
 * <ul>
 *   <li>DB 那一份钉<b>读路径</b>不截断（有人顺手加一句 {@code .last("LIMIT 100")} 就红）；</li>
 *   <li>本守卫钉<b>写路径</b>上压根没有删除（有人照抄 infra 那个窗口就红）。</li>
 * </ul>
 * 🔴 少任何一半，「滚掉历史版」这件事都能从另一半的缝里走过去，
 * 而后果是 2026 年那份报告在 2056 年<b>渲染不出来</b>（法第 29 条的 30 年档案）。
 *
 * <h3>🔴 四条禁令合起来才闭合，少一条就有一个能编译的绕法</h3>
 * <ol>
 *   <li>{@link #theMapperDeclaresExactlyTheSixKnownMethods()}：Mapper 接口<b>正好</b>这六个方法
 *       —— 钉整份清单而不是只禁 {@code delete*}，因为「加一个 {@code trimToLatest100}」
 *       听起来不像 delete，而它做的正是 delete。与
 *       {@code QlzgProvenanceWritePathGuardTest} 第 4 条同源；</li>
 *   <li>{@link #noWriteOnTheVersionTableBesidesInsertAndSwitchCurrent()}：
 *       {@code templateVersionMapper} 上<b>只许</b>出现 {@code insert} 与 {@code switchCurrent}
 *       两个写调用 —— {@code switchCurrent} 是唯一合法的例外，理由写在它的注释里
 *       （{@code is_current} 是<b>指针</b>不是<b>内容</b>）；</li>
 *   <li>{@link #noRollingWindowAnywhereInQlzg()}：滚动窗口那三个标识符在 qlzg 主源里<b>一个都不许出现</b>，
 *       且探测器<b>必须</b>在 infra 那个样板上命中（否则它只是没在找对的东西）；</li>
 *   <li>{@link #theReportPinsItsVersionExactlyOnceInCreateReport()}：
 *       {@code setTemplateVersionId} 在 qlzg 主源里<b>正好两处</b>，
 *       写 DO 的那一处<b>必须</b>在 {@code createReport} 里 ——
 *       这一条就是 #30 第 ② 步（发 v2 之后报告 A 仍钉 v1）的<b>机制证据</b>：
 *       只要没有任何第二处能改到那一列，「模板改版」这件事在物理上就碰不到已出的报告。</li>
 * </ol>
 *
 * <h3>🔴 第 3 条为什么要把 infra 那个文件也扫一遍</h3>
 * 一条「全仓 0 命中」的断言，最容易假绿的方式是<b>探测器压根没在找对的东西</b>
 * （正则写错、扫描域为空、把注释跳过头了）。所以本守卫把同一个探测器
 * 拿去扫<b>已知含有那个形状</b>的 infra 源码：命中了才说明它在找对的东西。
 * 这与 {@code QlzgProvenanceWritePathGuardTest} 的合成样本自检是同一招，
 * 只是这里用的是<b>真代码</b>而不是合成串 —— 因为「100 版滚动窗口」这件事
 * 在本仓真的有一个活的实现，拿它当阳性对照比编一句假代码更硬。
 *
 * <h3>🔴 本守卫<b>不</b>启 Spring、<b>不</b>碰库，跑一次不到 1 秒</h3>
 * 与 §19.3.1 那三条架构守卫（A1 / A2 / A3）同一条理由：
 * <b>一条要跑 40 秒的守卫，会在有人赶工的那天被 {@code -DskipTests} 跳过。</b>
 *
 * @author 走进新时代
 */
class QlzgTemplateVersionSnapshotGuardTest {

    private static final String MODULE = "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/";

    /** 那张不可变版本表的 Mapper，第 1 条禁令扫的就是它一个文件 */
    private static final String VERSION_MAPPER = MODULE + "dal/mysql/template/QlzgTemplateVersionMapper.java";

    /** {@code setTemplateVersionId} 那两处合法命中里，写 DO 的那一处 */
    private static final String REPORT_SERVICE_IMPL = MODULE + "service/report/QlzgReportServiceImpl.java";

    /** {@code setTemplateVersionId} 那两处合法命中里，装配 VO 的那一处 */
    private static final String REPORT_RESP_VO = MODULE + "controller/admin/report/vo/QlzgReportRespVO.java";

    /**
     * 🔴 infra 那个 100 版滚动窗口的<b>活样板</b>，第 3 条禁令拿它当阳性对照
     *
     * <p>这两个文件<b>不在</b>禁令的扫描域里（禁令只扫 qlzg 主源），
     * 它们只被 {@link #noRollingWindowAnywhereInQlzg()} 用来证明探测器抓得住那个形状。
     * 🔴 哪天 infra 把窗口删了，这两条阳性对照会红 ——
     * 那时该做的是把对照换成一个合成样本，<b>不是</b>把对照删掉：
     * 删掉之后第 3 条禁令就退化成一句「qlzg 里 0 命中」，而 0 命中与「探测器空转」在结果上无法区分
     */
    private static final String INFRA_WINDOW_SERVICE =
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/service/formdesign/"
                    + "FormDesignVersionServiceImpl.java";

    private static final String INFRA_WINDOW_DO =
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/dal/dataobject/formdesign/"
                    + "FormDesignVersionDO.java";

    /**
     * {@code QlzgTemplateVersionMapper} 上<b>全部</b>六个方法名
     *
     * <p>🔴 五个读 + 一个写（{@code switchCurrent}）。
     * 钉整份清单而不是只禁 {@code delete*}，理由见类注释第 1 条
     */
    private static final Set<String> KNOWN_MAPPER_METHODS = Set.of(
            "selectListByTemplateId",
            "selectCurrentByTemplateId",
            "selectCurrentIdByTemplateId",
            "selectByIdAcrossTenants",
            "selectMaxVersionNo",
            "switchCurrent");

    /**
     * 版本表上<b>不许出现</b>的写调用（{@code insert} 与 {@code switchCurrent} 不在列）
     *
     * <p>🔴 前六个是 MyBatis-Plus 从 {@code BaseMapperX} 继承来的，
     * 本仓一张表也没给它们开过口子，但它们在<b>编译期就是可用的</b> ——
     * 所以禁令要按名字列全。
     * {@code delete\w*} / {@code update\w*} 用通配而不是穷举，
     * 为的是把 {@code deleteBatchIds} / {@code deleteByMap} / {@code updateByIds}
     * 这类还没被用到的变体一起盖住
     */
    private static final Pattern FORBIDDEN_VERSION_WRITE = Pattern.compile(
            "\\btemplateVersionMapper\\s*\\.\\s*(delete\\w*|update\\w*|insertOrUpdate|saveOrUpdate)\\s*\\(");

    /**
     * 注入那张 Mapper 的字段声明，捕获组 1 是字段名
     *
     * <p>🔴 字段名<b>必须</b>是 {@code templateVersionMapper}：
     * 它让 {@link #FORBIDDEN_VERSION_WRITE} 那个按名字匹配的探测器<b>完备</b> ——
     * 名字钉死之后，「叫 {@code tvMapper} 然后 {@code .deleteById(...)}」这个形状压根写不出来。
     * 这一条与 {@code QlzgResourceFieldNameGuardTest} 同源，
     * 而本仓真栽过一次「{@code @Resource} 字段名撞 Bean 名导致应用起不来」
     */
    private static final Pattern MAPPER_FIELD = Pattern.compile(
            "\\bQlzgTemplateVersionMapper\\s+(\\w+)\\s*;");

    /**
     * 滚动窗口的三个标识符 —— 直接从 infra 那个样板上抄来的名字
     *
     * <p>🔴 拦的是<b>照抄</b>：一个人要给模板版本加窗口，最省事的起手式就是
     * 把 {@code FormDesignVersionServiceImpl#trimOldVersions} 整段搬过来，
     * 而那一段里这三个名字会一起过来。
     * ⚠️ 它拦不住<b>换了名字</b>的窗口，而那两个绕法各由另一条禁令兜：
     * <ul>
     *   <li>换了<b>字段名</b>、方法仍叫 {@code deleteXxx} → {@link #GENERIC_VERSION_MAPPER_DELETE}；</li>
     *   <li>换了<b>方法名</b>（比如 {@code trimToLatest100}，压根不含 delete）
     *       → {@link #theMapperDeclaresExactlyTheSixKnownMethods()}，它钉的是整份清单。
     *       🔴 这正是第 1 条禁令钉「正好六个」而不是「不许有 delete*」的全部理由</li>
     * </ul>
     */
    private static final Pattern ROLLING_WINDOW = Pattern.compile(
            "\\b(MAX_KEEP_VERSIONS|MAX_VERSIONS|trimOldVersions|deleteOldestVersions|keepVersions)\\b");

    /**
     * 「某个版本 Mapper 上的删除调用」—— 与名字无关的形状
     *
     * <p>🔴 这一条是 {@link #ROLLING_WINDOW} 的兜网：换了名字的窗口照样命中。
     * 它在 qlzg 主源里必须 <b>0 命中</b>，而在 infra 那个样板里<b>必须命中</b>
     * （阳性对照，见 {@link #detectorsStillCatchWhatTheyWereWrittenFor()}）
     */
    private static final Pattern GENERIC_VERSION_MAPPER_DELETE = Pattern.compile(
            "\\b\\w*[Vv]ersionMapper\\s*\\.\\s*delete\\w*\\s*\\(");

    /** 直接写在注解里的 DELETE 语句（本仓 qlzg 没有 XML mapper，只有 {@code @Select} / {@code @Update}） */
    private static final Pattern RAW_DELETE_SQL = Pattern.compile(
            "(?i)\\bdelete\\s+from\\s+qlzg_template_version\\b");

    /** {@code qlzg_report.template_version_id} 的写入形状 */
    private static final Pattern SET_TEMPLATE_VERSION_ID = Pattern.compile("\\bsetTemplateVersionId\\s*\\(");

    /** 接口方法声明：四空格缩进、{@code default} 开头（本仓 Mapper 的方法一律是 default） */
    private static final Pattern MAPPER_METHOD = Pattern.compile(
            "^ {4}default\\s+[\\w.<>,\\[\\]\\s]+?\\s+(\\w+)\\s*\\(");

    /** 四空格缩进、以 {@code {} 结尾、带括号 —— 本仓的方法签名一律是这个形状 */
    private static final Pattern METHOD_SIGNATURE = Pattern.compile(
            "^ {4}(?:public|protected|private)\\b.*\\(.*\\{\\s*$");

    private static final Pattern METHOD_NAME = Pattern.compile(
            "^ {4}(?:public|protected|private)\\s+(?:static\\s+|final\\s+|synchronized\\s+)*"
                    + "[\\w.<>,\\[\\]\\s]+?\\s+(\\w+)\\s*\\(");

    // ==================== 四条禁令 ====================

    @Test
    @DisplayName("#30 ④：Mapper 接口正好这六个方法（五读一写）—— 多出来的那一个通常就叫 trimXxx")
    void theMapperDeclaresExactlyTheSixKnownMethods() {
        Set<String> declared = new TreeSet<>();
        for (String line : source(VERSION_MAPPER).lines()) {
            if (isComment(line)) {
                continue;
            }
            Matcher matcher = MAPPER_METHOD.matcher(line);
            if (matcher.find()) {
                declared.add(matcher.group(1));
            }
        }

        assertEquals(new TreeSet<>(KNOWN_MAPPER_METHODS), declared,
                "🔴 这张表的纪律是「只增、不改、不删」，而它在代码里的<b>全部</b>实现方式"
                        + "就是「Service 层没有 update 方法、Mapper 层没有 delete 方法」。"
                        + "多一个方法就是多一条能改到档案的路 —— 而 {@code TEMPLATE_VERSION_IMMUTABLE} "
                        + "这个错误码拦不住它，因为它拦的是接口上的名字，不是库上的写。"
                        + "怎么改：新方法要么挪到 QlzgTemplateMapper（模板行是可变的），"
                        + "要么就别加 —— 版本行的内容在发布那一刻就定死了");
        assertTrue(declared.contains("switchCurrent"),
                "唯一的写方法不在了：那意味着「发新版」这件事本身做不到，扫描域认错了文件");
    }

    @Test
    @DisplayName("#30 ④：版本表上只许 insert 与 switchCurrent —— 任何 delete / update 都是滚掉历史版的起手式")
    void noWriteOnTheVersionTableBesidesInsertAndSwitchCurrent() {
        List<Finding> hits = new ArrayList<>();
        for (Scanned file : allQlzgSources()) {
            hits.addAll(findings(FORBIDDEN_VERSION_WRITE, file));
        }
        assertTrue(hits.isEmpty(), () -> report(
                "🔴 从 MP 继承的 deleteById / updateById 在编译期就是可用的，"
                        + "所以「Service 层不提供 update 方法」这句承诺<b>只靠评审</b>是守不住的。"
                        + "一旦有人调了它，后果不是报错而是<b>静默</b>："
                        + "库里那一行照样被改/被删、接口照样返回 200，"
                        + "而 30 年后按 template_version_id 去取当年那一版时拿到 null",
                hits,
                "把那次写删掉。真要「修正一版发错的模板」，做法是<b>再发一版</b>"
                        + "（version_no 继续递增，回滚本身有痕迹，§11.17.5 纪律 ③），"
                        + "不是把已发布的那一行改回它原来的样子"));

        // 🔴 反面兜网：与名字无关的那个形状同样必须 0 命中。
        //    只按 templateVersionMapper 这个名字查的话，
        //    「换个字段名注入同一个 Mapper」这个绕法就过去了
        List<Finding> generic = new ArrayList<>();
        for (Scanned file : allQlzgSources()) {
            generic.addAll(findings(GENERIC_VERSION_MAPPER_DELETE, file));
        }
        assertTrue(generic.isEmpty(), () -> report(
                "qlzg 主源里出现了「某个 *VersionMapper 上的 delete 调用」—— "
                        + "本模块只有 qlzg_template_version 与 qlzg_report_version 两张版本表，"
                        + "两张都是「只增不改不删」的档案表",
                generic,
                "同上：再发一版，不要删旧版"));

        List<Finding> rawSql = new ArrayList<>();
        for (Scanned file : allQlzgSources()) {
            rawSql.addAll(findings(RAW_DELETE_SQL, file));
        }
        assertTrue(rawSql.isEmpty(), () -> report(
                "有人把 DELETE 写进了注解里的原生 SQL —— 绕过 Mapper 方法名，"
                        + "于是上面两条按名字查的禁令一个都拦不到它",
                rawSql,
                "删掉那条 SQL。这张表没有任何合法的删除场景"));
    }

    @Test
    @DisplayName("#30 ④：注入那张 Mapper 的字段一律叫 templateVersionMapper —— 名字钉死了，上面那条探测器才完备")
    void theMapperIsAlwaysNamedTemplateVersionMapper() {
        List<Finding> hits = new ArrayList<>();
        for (Scanned file : allQlzgSources()) {
            for (Finding finding : findings(MAPPER_FIELD, file)) {
                Matcher matcher = MAPPER_FIELD.matcher(finding.text());
                if (matcher.find() && !"templateVersionMapper".equals(matcher.group(1))) {
                    hits.add(finding);
                }
            }
        }
        assertTrue(hits.isEmpty(), () -> report(
                "换了名字的注入会让 FORBIDDEN_VERSION_WRITE 那个按名字匹配的探测器<b>整个失效</b> —— "
                        + "它查的是 templateVersionMapper.xxx，而代码里写的是 tvMapper.deleteById(...)",
                hits,
                "把字段名改回 templateVersionMapper。这一条与 QlzgResourceFieldNameGuardTest 同源，"
                        + "而本仓真栽过一次「@Resource 字段名撞 Bean 名导致应用起不来」"));

        // 🔴 自检的反面：注入点<b>必须真的有</b>四个，否则上面那条 0 命中是空转
        int injections = 0;
        for (Scanned file : allQlzgSources()) {
            injections += count(MAPPER_FIELD, file);
        }
        assertEquals(4, injections,
                "qlzg 主源里应当正好四处注入这张 Mapper（模板设计器、报告服务、报告字段服务、规则事实装载）。"
                        + "数不对说明扫描域变了或者有人新加了一个注入点 —— "
                        + "新加的那个必须一起过一遍本守卫的四条禁令，尤其是「它要不要写这张表」");
    }

    @Test
    @DisplayName("#30 ④：qlzg 里没有任何滚动窗口，而探测器在 infra 那个活样板上【必须命中】（阳性对照）")
    void noRollingWindowAnywhereInQlzg() {
        List<Finding> hits = new ArrayList<>();
        for (Scanned file : allQlzgSources()) {
            hits.addAll(findings(ROLLING_WINDOW, file));
        }
        assertTrue(hits.isEmpty(), () -> report(
                "🔴 这几个名字来自 infra 的 FormDesignVersionDO / FormDesignVersionServiceImpl，"
                        + "那是本仓里一个<b>活的</b> 100 版滚动窗口：超了就物理删最旧的那几行。"
                        + "动态表单可以这么干（它的版本只服务于「回滚一份表单设计」），"
                        + "而模板版本<b>不能</b>：qlzg_report 指着它，它是 30 年档案的一部分",
                hits,
                "删掉。模板版本表的行数上界是「这个模板被改过多少次」，量级是几十 —— "
                        + "每次改版都要评估师重跑一遍闸 B，那是一件有成本的事，不需要窗口来兜"));

        // 🔴 阳性对照：同一个探测器拿去扫 infra 那个样板，必须命中。
        //    不命中的话，上面那句「qlzg 里 0 命中」与「探测器压根没在找对的东西」在结果上无法区分
        List<Finding> infraService = findings(ROLLING_WINDOW, source(INFRA_WINDOW_SERVICE));
        assertFalse(infraService.isEmpty(),
                "🔴 阳性对照失效：infra 的 FormDesignVersionServiceImpl 里应当扫得到滚动窗口那几个名字"
                        + "（trimOldVersions / MAX_KEEP_VERSIONS / deleteOldestVersions）。"
                        + "扫不到只有两种可能：探测器写错了，或者 infra 把那个窗口删了 —— "
                        + "后者也是事实变更，本守卫要跟着改（换成合成样本），而不是把对照删掉");
        List<Finding> infraDo = findings(ROLLING_WINDOW, source(INFRA_WINDOW_DO));
        assertFalse(infraDo.isEmpty(),
                "阳性对照失效：MAX_KEEP_VERSIONS = 100 那个常量应当就在 FormDesignVersionDO 里");
        assertFalse(findings(GENERIC_VERSION_MAPPER_DELETE, source(INFRA_WINDOW_SERVICE)).isEmpty(),
                "阳性对照失效：与名字无关的那个探测器也应当在 infra 那句 "
                        + "formDesignVersionMapper.deleteOldestVersions(...) 上命中 —— "
                        + "它是在 qlzg 这边兜「换了名字的窗口」的那张网，"
                        + "而一张从来没抓到过任何东西的网，看不出它是不是破了");
    }

    @Test
    @DisplayName("#30 ②：template_version_id 只在 createReport 里写一次 —— 发新版这件事在物理上碰不到已出的报告")
    void theReportPinsItsVersionExactlyOnceInCreateReport() {
        List<Finding> hits = new ArrayList<>();
        for (Scanned file : allQlzgSources()) {
            hits.addAll(findings(SET_TEMPLATE_VERSION_ID, file));
        }

        assertEquals(2, hits.size(), () -> report(
                "🔴 应当正好两处：QlzgReportServiceImpl#createReport（写 DO，把当前版钉进报告行）"
                        + "与 QlzgReportRespVO#of（装配 VO，读出来给前端）。"
                        + "第三处就是「有人能改一份已出报告的模板版本」—— 而那正是 #30 第 ② 步要排除的事："
                        + "报告 A 钉的是 v1，模板发到 v2 之后 A 必须<b>仍然</b>钉着 v1，"
                        + "否则三年后翻档案，A 渲染出来的是 v2 的版式，而纸上那份是 v1 的",
                hits,
                "把那一处删掉。要「换一份报告用的模板」，做法是<b>再出一份报告</b>"
                        + "（新报告钉新版），不是改旧报告钉的那一版"));

        List<String> where = hits.stream()
                .map(f -> f.fileName() + "#" + f.method())
                .sorted()
                .toList();
        assertEquals(List.of("QlzgReportRespVO.java#of", "QlzgReportServiceImpl.java#createReport"), where,
                "🔴 两处命中的<b>宿主方法</b>也要对上：写 DO 的那一处必须在 createReport 里。"
                        + "挪到任何一个 update 方法里，「报告一出生就钉死它用的那一版」这条就不成立了 —— "
                        + "而认不出宿主方法的话，本断言会退化成「正好写两次」，"
                        + "后者会放过「在别处写两次」");
        assertTrue(hits.stream().anyMatch(f -> f.fileName().equals("QlzgReportServiceImpl.java")
                        && "createReport".equals(f.method())),
                "写 DO 的那一处不在 createReport 里");
        assertTrue(hits.stream().anyMatch(f -> f.fileName().equals("QlzgReportRespVO.java")
                        && "of".equals(f.method())),
                "装配 VO 的那一处不在 QlzgReportRespVO#of 里 —— 它读的是 report.getTemplateVersionId()，"
                        + "不落库，所以它是合法的第二处");
    }

    // ==================== 自检 ====================

    @Test
    @DisplayName("自检 —— 扫描域不是空集，而且是递归通配（新加一个 service 目录会自动进来）")
    void scanDomainIsNotVacuous() {
        List<Scanned> all = allQlzgSources();
        assertTrue(all.size() >= 300,
                "qlzg 主源全树下应当至少有 300 个 .java —— 扫到 " + all.size()
                        + " 个说明递归没生效，四条禁令全是假绿");
        List<String> names = all.stream().map(Scanned::fileName).toList();
        assertTrue(names.contains("QlzgTemplateDesignServiceImpl.java"),
                "唯一会往这张表插行的那个 Service 不在扫描域里，于是「只许 insert 与 switchCurrent」会红在 0 上");
        assertTrue(names.contains("QlzgReportServiceImpl.java"),
                "写 template_version_id 的那一处不在扫描域里");
        assertTrue(names.contains("QlzgRuleFactLoader.java"),
                "递归没走到 engine/ 那一层：四个注入点之一不在域里，那条「正好四处注入」会数错");

        assertTrue(source(VERSION_MAPPER).code().contains("switchCurrent"),
                "Mapper 文件里读不到 switchCurrent —— 扫描域认错了文件");
    }

    @Test
    @DisplayName("自检 —— 四个探测器各自仍抓得住它们要抓的东西，且不误伤合法的形状（假绿比红更危险）")
    void detectorsStillCatchWhatTheyWereWrittenFor() {
        Scanned illegal = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                "        templateVersionMapper.deleteById(versionId);",
                "        templateVersionMapper.updateById(row);",
                "        tvVersionMapper.deleteOldestVersions(templateId, excess);",
                "    private QlzgTemplateVersionMapper tvMapper;",
                "    default int trimToLatest100(Long templateId) {",
                "        int excess = versions.size() - MAX_KEEP_VERSIONS;",
                "        report.setTemplateVersionId(current.getId());",
                "    @Delete(\"DELETE FROM qlzg_template_version WHERE id = #{id}\")",
                ""));
        assertEquals(2, count(FORBIDDEN_VERSION_WRITE, illegal),
                "deleteById 与 updateById 两个形状都要抓到");
        assertEquals(2, count(GENERIC_VERSION_MAPPER_DELETE, illegal),
                "换了字段名的删除也要抓到 —— 它正是那条兜网存在的理由。"
                        + "🔴 这里数出来是 2 不是 1：兜网认的是【字段名以 VersionMapper 结尾】，"
                        + "而 templateVersionMapper 自己也以它结尾，于是上面那句 deleteById 被两个探测器同时抓到。"
                        + "即兜网是 FORBIDDEN_VERSION_WRITE 在删除那一支上的超集，这是设计内的重叠："
                        + "少一条，「有人换个字段名注入同一个 Mapper 再删」就从缝里走过去");
        assertEquals(1, count(MAPPER_FIELD, illegal),
                "换了名字的注入也要抓到");
        assertEquals(2, count(ROLLING_WINDOW, illegal),
                "deleteOldestVersions 与 MAX_KEEP_VERSIONS 两处都要命中。"
                        + "⚠️ 上面那个方法名 trimToLatest100 【不在】词表里 —— 词表抄的是 infra 那套的确切名字，"
                        + "换个名字的裁剪它抓不到；兜住那个形状的是「Mapper 只许有那六个方法」那条断言"
                        + "（下面 MAPPER_METHOD 数得到它），不是这一条");
        assertEquals(1, count(SET_TEMPLATE_VERSION_ID, illegal));
        assertEquals(1, count(RAW_DELETE_SQL, illegal), "注解里的原生 DELETE 也要抓到");
        assertEquals(1, count(MAPPER_METHOD, illegal), "接口上偷偷长出来的那个 trimToLatest100 要被数到");

        Scanned legal = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                "        templateVersionMapper.insert(version);",
                "        int switched = templateVersionMapper.switchCurrent(templateId, versionId);",
                "        QlzgTemplateVersionDO row = templateVersionMapper.selectByIdAcrossTenants(id);",
                "        List<QlzgTemplateVersionDO> all = templateVersionMapper.selectListByTemplateId(id);",
                "    private QlzgTemplateVersionMapper templateVersionMapper;",
                "    default Long selectCurrentIdByTemplateId(Long templateId) {",
                "        vo.setTemplateId(report.getTemplateId());",
                ""));
        assertEquals(0, count(FORBIDDEN_VERSION_WRITE, legal),
                "insert 与 switchCurrent 一个都不许报：报了唯一那个合法的写方法，"
                        + "守卫就会逼着有人来开例外，而一个带例外的守卫，"
                        + "下一个人加第二个例外时看不出区别");
        assertEquals(0, count(GENERIC_VERSION_MAPPER_DELETE, legal));
        assertEquals(0, count(ROLLING_WINDOW, legal));
        assertEquals(0, count(SET_TEMPLATE_VERSION_ID, legal),
                "🔴 setTemplateId 不许报：qlzg_report 上 template_id 与 template_version_id "
                        + "是【两列】，前者只为列表页少一次 join，改它不动版式");
        assertEquals(0, count(RAW_DELETE_SQL, legal));
        assertEquals(1, count(MAPPER_FIELD, legal), "名字对的那一处要被数到（它是四处之一）");
        assertEquals(1, count(MAPPER_METHOD, legal), "selectCurrentIdByTemplateId 要被数到（它是六个之一）");
    }

    @Test
    @DisplayName("自检 —— 注释行一律跳过：解释禁令的那段文字不该触发禁令")
    void commentsAreSkipped() {
        Scanned synthetic = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                " * 「发布即冻结」：本表的行只增、不改、不删 —— Mapper 层不提供 delete 方法。",
                " *   绕过它的形状是 {@code templateVersionMapper.deleteById(id)}。",
                " *   🔴 本表绝不能有 infra 那个 MAX_KEEP_VERSIONS 滚动窗口。",
                " *   而 {@code private QlzgTemplateVersionMapper tvMapper;} 会让探测器失效。",
                " *   接口上不该长出 {@code default int trimToLatest100(Long templateId) {}。",
                "   // report.setTemplateVersionId(current.getId());",
                "    private Long fileId;"));
        assertEquals(0, count(FORBIDDEN_VERSION_WRITE, synthetic));
        assertEquals(0, count(GENERIC_VERSION_MAPPER_DELETE, synthetic));
        assertEquals(0, count(MAPPER_FIELD, synthetic));
        assertEquals(0, count(ROLLING_WINDOW, synthetic));
        assertEquals(0, count(SET_TEMPLATE_VERSION_ID, synthetic));
        assertEquals(0, count(MAPPER_METHOD, synthetic));
        assertFalse(isComment("    private Long fileId;"),
                "真的字段声明不能被当成注释跳掉，否则守卫整个空转");

        // 🔴 这一条对本类尤其要紧：QlzgTemplateVersionMapper 的类注释与
        //    QlzgTemplateVersionDO 的类注释都【指名道姓】地解释过这条纪律，
        //    而它们正好在扫描域里。不跳注释的话，守卫会红在解释规则的那几段文字上
        assertTrue(count(ROLLING_WINDOW, source(VERSION_MAPPER)) == 0,
                "Mapper 的类注释里写着「刻意不抄 FormDesignVersionDO 的 100 版滚动窗口」—— "
                        + "那是纪律本身，不是违反");
    }

    @Test
    @DisplayName("自检 —— 归属方法认得出来：那一行往上找到的第一个四空格缩进的签名行就是它的宿主")
    void enclosingMethodIsResolved() {
        Scanned synthetic = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                "    @Override",
                "    public Long createReport(Long subjectId, Long templateId) {",
                "        QlzgReportDO row = new QlzgReportDO();",
                "        row.setTemplateVersionId(version.getId());",
                "        return row.getId();",
                "    }",
                "",
                "    private void repointToLatestVersion(QlzgReportDO report) {",
                "        report.setTemplateVersionId(latest.getId());",
                "    }"));
        List<Finding> hits = findings(SET_TEMPLATE_VERSION_ID, synthetic);
        assertEquals(2, hits.size());
        assertEquals("createReport", hits.get(0).method());
        assertEquals("repointToLatestVersion", hits.get(1).method(),
                "认不出宿主方法的话，「template_version_id 只能在 createReport 里写」这条"
                        + "就退化成了「只能被写两次」—— 而后者会放过「把其中一次挪到一个"
                        + "专门把老报告改指到最新版的方法里」，那正是 #30 第 ② 步要排除的事");
    }

    // ==================== 机械 ====================

    private record Finding(String where, String fileName, int line, String text, String method) {
    }

    private record Scanned(String where, String fileName, List<String> lines) {
        String code() {
            return String.join("\n", lines);
        }
    }

    private static List<Finding> findings(Pattern pattern, Scanned file) {
        List<Finding> all = new ArrayList<>();
        String method = "<类体>";
        int no = 0;
        for (String line : file.lines()) {
            no++;
            if (isComment(line)) {
                continue;
            }
            if (METHOD_SIGNATURE.matcher(line).find()) {
                Matcher matcher = METHOD_NAME.matcher(line);
                method = matcher.find() ? matcher.group(1) : line.trim();
            }
            if (pattern.matcher(line).find()) {
                all.add(new Finding(file.where(), file.fileName(), no, line.trim(), method));
            }
        }
        return all;
    }

    private static int count(Pattern pattern, Scanned file) {
        return findings(pattern, file).size();
    }

    /**
     * 🔴 只认<b>整行</b>是注释的那三种形状（{@code *} / {@code //} / {@code /*}），
     * 不解析块注释的起止
     *
     * <p>够用而且不会假绿：本仓的 javadoc 一律每行以 {@code *} 开头，
     * 而字段声明、方法调用与注解永远不在 {@code *} 开头的那一行上。
     * 行尾注释（{@code foo(); // bar}）不在跳过之列 ——
     * 那种形状里出现一次 {@code deleteById} 同样是违规
     */
    private static boolean isComment(String line) {
        String trimmed = line.trim();
        return trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*");
    }

    private static Scanned source(String relative) {
        Path file = repoRoot().resolve(relative);
        // 🔴 读不到就大声报错：静默跳过等于那个文件从此无人看守，
        //    而四条禁令在它上面自动全绿 —— 那比红更难发现
        assertTrue(Files.isRegularFile(file),
                "扫描域里的文件不存在：" + file.toAbsolutePath()
                        + "。改名或挪走时必须同步改本守卫顶部的常量");
        return new Scanned(relative, relative.substring(relative.lastIndexOf('/') + 1),
                List.of(readText(file).split("\n", -1)));
    }

    /** qlzg 主源全树的 {@code .java}，见类注释「递归通配」那一段 */
    private static List<Scanned> allQlzgSources() {
        Path root = repoRoot().resolve(MODULE);
        assertTrue(Files.isDirectory(root), "扫描域目录不存在：" + root.toAbsolutePath());
        List<Path> matched = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".java"))
                    .sorted()
                    .forEach(matched::add);
        } catch (IOException e) {
            return fail("走不动 " + root.toAbsolutePath() + "：" + e);
        }
        List<Scanned> files = new ArrayList<>(matched.size());
        for (Path path : matched) {
            String relative = repoRoot().relativize(path).toString().replace('\\', '/');
            files.add(new Scanned(relative, path.getFileName().toString(),
                    List.of(readText(path).split("\n", -1))));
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

    /**
     * 从 surefire 的工作目录（模块 basedir）向上找仓库根
     *
     * <p>🔴 这一份是从 {@code QlzgCalcPathDisciplineGuardTest} 抄来的第 <b>七</b> 份拷贝。
     * 抄而不是抽公共类，理由与前六份一致：它只被测试用，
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
                    .append("  [").append(finding.method()).append("]  ")
                    .append(finding.text()).append('\n');
        }
        sb.append("怎么改：").append(howToFix);
        return sb.toString();
    }

}
