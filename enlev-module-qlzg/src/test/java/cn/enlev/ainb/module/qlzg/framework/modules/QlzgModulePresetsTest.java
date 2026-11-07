package cn.enlev.ainb.module.qlzg.framework.modules;

import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 四份<b>形态预设</b>与「退化」判据的守卫 —— §2.6.1 那张表
 *
 * <h3>🔴 本类钉的是<b>数字</b>，不是行为</h3>
 * 四份预设各自的模块清单是<b>销售配置</b>：客户签的合同上写的就是这几个字。
 * 改一格不会有任何测试变红、不会有任何功能坏掉，
 * 而它会让「卖出去的形态」与「装出来的形态」不一致 ——
 * 那种不一致要到实施现场才暴露，暴露的形式是
 * 「客户买了标准平台，装完发现没有案例库」。
 * 所以这里把 §2.6.1 逐格抄下来，改动必须是有意的
 *
 * <h3>🔴 四个预设各跑一次依赖校验</h3>
 * {@code QlzgModuleEnum#dependencies()} 的注释点名了这件事：
 * {@code CALC → CASE}、{@code REVIEW → CALC}（按传递闭包）。
 * 四条边都是既成事实（硬注入），所以「预设自己违反依赖」的表现是
 * <b>启动失败</b>，而且失败信息说的是「缺一块依赖」——
 * 运维会去查客户是不是手改过配置，而实际上是我们自己发版发坏了。
 * 那是一段会把人指错方向的报错，只能在这里提前拦住
 *
 * <h3>⚠️ 与 {@code ModuleAssemblyDisciplineTest}（测试 #31）分工</h3>
 * 那里守的是<b>形状</b>（表归组、开关只在装配层、门控覆盖），
 * 这里守的是<b>取值</b>（四份清单、退化判据、describe 的口径）。
 * 两者都不跑业务，但红了之后的处置人不同：#31 红了去找写代码的人，
 * 这里红了去找改配置口径的人
 *
 * @author 走进新时代
 */
class QlzgModulePresetsTest {

    // ==================== §2.6.1 那张表，逐格抄下来 ====================

    @Test
    @DisplayName("§2.6.1：STANDARD = core,ai,template,calc,case,review —— MVP 的交付物")
    void standardIsTheMvpDelivery() {
        assertEquals(codes(QlzgModuleEnum.CORE, QlzgModuleEnum.AI, QlzgModuleEnum.TEMPLATE,
                        QlzgModuleEnum.CALC, QlzgModuleEnum.CASE, QlzgModuleEnum.REVIEW),
                QlzgModulePresets.modulesOf(QlzgModulePresets.STANDARD),
                """
                        🔴 STANDARD 是 MVP 的交付物（§15.1：I0–I6 + I29 做完能交付的形态）。
                        V4 曾把 REPORT_ONLY 标成「= MVP 形态」，§2.6.1 说那是错的：
                        「MVP 当然包含测算（I4）与案例库（I3），也包含机器复核（I5）」。
                        ⚠️ 分清这两个概念直接影响排期：MVP【范围】是排期问题，
                        交付【形态】是销售配置问题（在这个集合里再关掉几个）""");
    }

    @Test
    @DisplayName("§2.6.1：REPORT_ONLY = core,ai,template，而且是 STANDARD 的【真子集】")
    void reportOnlyIsAProperSubsetOfStandard() {
        Set<QlzgModuleEnum> only = QlzgModulePresets.of(QlzgModulePresets.REPORT_ONLY);
        assertEquals(codes(QlzgModuleEnum.CORE, QlzgModuleEnum.AI, QlzgModuleEnum.TEMPLATE),
                QlzgModulePresets.modulesOf(QlzgModulePresets.REPORT_ONLY));

        Set<QlzgModuleEnum> standard = QlzgModulePresets.of(QlzgModulePresets.STANDARD);
        assertTrue(standard.containsAll(only), "REPORT_ONLY 不是 STANDARD 的子集");
        assertFalse(only.containsAll(standard), "REPORT_ONLY 与 STANDARD 相等了 —— 那就不是两份预设");
        // 🔴 「真子集」这件事的商业含义：MVP 交付当天就能同时卖两种形态，不需要额外开发
        assertEquals(3, difference(standard, only).size(),
                "REPORT_ONLY 相对 STANDARD 关掉的应当恰好是 calc / case / review 三个");
        assertEquals(codes(QlzgModuleEnum.CALC, QlzgModuleEnum.CASE, QlzgModuleEnum.REVIEW),
                joined(difference(standard, only)),
                "REPORT_ONLY 关掉的不是那三个 MVP 已交付的可选模块");
    }

    @Test
    @DisplayName("§2.6.1：REPORT_SIGN = core,ai,template,workflow,sign —— V5 相对 V4 的那处更正")
    void reportSignContainsWorkflowAndNotArchive() {
        assertEquals(codes(QlzgModuleEnum.CORE, QlzgModuleEnum.AI, QlzgModuleEnum.TEMPLATE,
                        QlzgModuleEnum.WORKFLOW, QlzgModuleEnum.SIGN),
                QlzgModulePresets.modulesOf(QlzgModulePresets.REPORT_SIGN),
                """
                        🔴 V4 那一份是 core,ai,template,sign,archive，§2.6.1 指出它
                        「买了签章却没买审核」，而签章的前提是有人审过
                        （闸 D 的语义就是「未经人触发不得签章」，§1.7 ④）。
                        归档则是 30 年长期负债，应当单独卖。
                        ⚠️ 所以这一格里 workflow 与 sign 必须同时在，archive 必须不在""");
    }

    @Test
    @DisplayName("§2.6.1：FULL = 九个，🔴 刻意不含 progress")
    void fullIsNineModulesWithoutProgress() {
        Set<QlzgModuleEnum> full = QlzgModulePresets.of(QlzgModulePresets.FULL);
        assertEquals(9, full.size(),
                "FULL 应当是九个模块：core,ai,template,calc,case,review,workflow,sign,archive");
        assertFalse(full.contains(QlzgModuleEnum.PROGRESS), """
                🔴 §2.6.1 的 FULL 那一格逐字写的是九个，【没有】progress，这不是漏写。
                progress 是三轮要求 8 新加的模块（I32），而 FULL 那一行说的是「I31 可交付」。
                照抄文档，不要顺手补上 —— I32 落地时再由那个迭代决定要不要把它加进来。
                ⚠️ 顺手补上的后果不是「多装一个模块」：progress 在 MVP 期一个 Bean 都没有，
                装它没有任何可观察效果，而 FULL 的表清单会因此多一张 qlzg_progress_stage……
                不对，那张表本来就归 CORE。真正的后果是【口径漂了】：
                部署文档、销售合同与代码三处对「完整平台是什么」给出三个答案""");
        assertEquals(QlzgModuleEnum.values().length - 1, full.size(),
                "枚举里的模块数变了而 FULL 没跟着变。加一个新模块时必须显式决定它进不进 FULL —— "
                        + "而「显式决定」的方式就是让本条断言先红一次");
    }

    @Test
    @DisplayName("§2.6.6：metering 不是模块 —— 计量没有开关，四份预设里都不该出现它")
    void meteringIsNotAModule() {
        assertNull(QlzgModuleEnum.of("metering"),
                "🔴 有人给计量加了一个模块开关。§2.6.6：三张计量表由 qlzg-01-platform-metering.sql 建，"
                        + "【所有形态都跑这一份脚本】。退化形态是按量卖的，计量是收入的前提（D17 ④）—— "
                        + "能关掉计量的形态等于能白用");
        assertTrue(Arrays.stream(QlzgModuleEnum.values())
                        .noneMatch(item -> item.getTables().stream()
                                .anyMatch(table -> table.startsWith("infra_"))),
                "有模块认领了 infra_ 开头的计量表。它们不是 qlzg_*，"
                        + "不归任何模块，由 qlzg-01 建、所有形态都跑");
    }

    // ==================== 四个预设各跑一次依赖校验 ====================

    @Test
    @DisplayName("四个预设都满足 CALC→CASE / REVIEW→CALC 的传递闭包 —— 违反的表现是启动失败")
    void everyPresetSatisfiesTheDeclaredDependencies() {
        for (String name : QlzgModulePresets.names()) {
            Set<QlzgModuleEnum> preset = QlzgModulePresets.of(name);
            // 🔴 parse 会跑依赖校验，缺口非空就抛。这里要的正是「不抛」
            Set<QlzgModuleEnum> parsed = QlzgModuleAssembly.parse(List.of(name), name);
            assertEquals(preset, parsed, "预设名 " + name + " 展开后与它自己不一致");
        }
    }

    @Test
    @DisplayName("§2.6.1 举的那个预设之外的组合（core,ai,template,case）是合法的，不需要发版")
    void aCustomCombinationOutsideThePresetsIsLegal() {
        Set<QlzgModuleEnum> parsed = QlzgModuleAssembly.parse(
                List.of("core", "ai", "template", "case"), "core,ai,template,case");
        assertEquals(codes(QlzgModuleEnum.CORE, QlzgModuleEnum.AI, QlzgModuleEnum.TEMPLATE,
                QlzgModuleEnum.CASE), joined(parsed));
        // 🔴 而它【不】叫 REPORT_ONLY：describe 命不中预设时必须照实报模块清单
        assertEquals("core,ai,template,case", QlzgModulePresets.describe(parsed),
                "🔴 describe 把一个预设之外的组合硬塞进了最接近的预设名。"
                        + "一句「形态：REPORT_ONLY」印在启动日志里，运维就会照它去查那份预设的表清单，"
                        + "而实际装配的是客户自己配的四个模块 —— "
                        + "「日志说的形态」与「实际跑的形态」不一致，"
                        + "那正是 §2.6.7 第 3 条要防的「两年后没人知道哪种形态是测过的」");
    }

    @Test
    @DisplayName("「要复核但不要测算」被拦下，而且一次说全传递闭包上的每一个缺口")
    void dependencyGapsAreReportedTransitivelyInOneShot() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> QlzgModuleAssembly.parse(List.of("core", "ai", "template", "review"),
                        "core,ai,template,review"));
        // 🔴 两条都要在：REVIEW → CALC 是直接边，REVIEW → CASE 是闭包出来的。
        //    只报第一条的话，运维补上 calc 之后再启动一次才发现还缺 case ——
        //    私有化现场每一次「改配置 → 重启 → 看日志」都是十几分钟
        assertTrue(e.getMessage().contains("review 需要 calc"),
                "报错里没有直接边那条缺口：" + e.getMessage());
        assertTrue(e.getMessage().contains("review 需要 case"),
                "报错里没有传递闭包那条缺口 —— 只查直接边的话运维要重启两次才知道缺什么："
                        + e.getMessage());

        IllegalStateException onlyCalc = assertThrows(IllegalStateException.class,
                () -> QlzgModuleAssembly.parse(List.of("core", "ai", "template", "calc"),
                        "core,ai,template,calc"));
        assertTrue(onlyCalc.getMessage().contains("calc 需要 case"),
                "CALC → CASE 这条边没被拦住：" + onlyCalc.getMessage());
    }

    // ==================== 三种失败都要响亮 ====================

    @Test
    @DisplayName("未知模块码一律抛，绝不静默当成「关着」—— 拼错 review 会得到一个没有复核的平台")
    void anUnknownModuleCodeIsRejectedWithAGuess() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> QlzgModuleAssembly.parse(List.of("core", "ai", "template", "calc", "case", "reveiw"),
                        "core,ai,template,calc,case,reveiw"));
        assertTrue(e.getMessage().contains("reveiw"), "报错里没有回显那个认不出的名字");
        assertTrue(e.getMessage().contains("review"),
                "报错里没有给出最像的合法模块码。运维在私有化现场手上只有这一段日志，"
                        + "「像是想写 review」这一句省掉的是十几分钟一次的重启循环");
        assertTrue(e.getMessage().contains(QlzgModuleAssembly.PROPERTY),
                "报错里没有配置键，运维不知道该改哪一项");
    }

    @Test
    @DisplayName("缺不可关模块一律抛，🔴 刻意不兜成「全都装上」")
    void missingRequiredModulesAreRejectedRatherThanSilentlyCompleted() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> QlzgModuleAssembly.parse(List.of("ai", "template", "calc", "case", "review"),
                        "ai,template,calc,case,review"));
        assertTrue(e.getMessage().contains("core"), "报错里没说缺的是 core");

        IllegalStateException empty = assertThrows(IllegalStateException.class,
                () -> QlzgModuleAssembly.parse(List.of(), null),
                "🔴 一个都没配时兜成了「全都装上」。§2.6.3 给的形状是 "
                        + "@ConditionalOnProperty(matchIfMissing = false)，它的语义就是「没配 = 不装配」；"
                        + "把缺失兜成全量等于把「配置漏了」变成「配置生效了」，"
                        + "那是私有化现场最难排的一类故障");
        assertTrue(empty.getMessage().contains("core") && empty.getMessage().contains("template"),
                "两个不可关模块都缺时，报错只说全了其中一个：" + empty.getMessage());
    }

    // ==================== 退化判据 ====================

    @Test
    @DisplayName("退化判据：STANDARD 与 FULL 不退化，REPORT_ONLY 与 REPORT_SIGN 退化")
    void degradedIsJudgedByTheThreeModulesThatActuallyHaveBeansInMvp() {
        assertFalse(QlzgModulePresets.degraded(QlzgModulePresets.of(QlzgModulePresets.STANDARD)),
                "STANDARD 被判成退化了。它是 MVP 的交付形态，什么都装了");
        assertFalse(QlzgModulePresets.degraded(QlzgModulePresets.of(QlzgModulePresets.FULL)),
                "🔴 FULL 被判成退化了 —— 判据写成「不等于 STANDARD」就会这样。"
                        + "FULL 什么都装了、什么都没退化，而它一旦被判成退化，"
                        + "每一个完整平台部署的法定项目都会弹一个「你用的是退化形态」的红色警示区");
        assertTrue(QlzgModulePresets.degraded(QlzgModulePresets.of(QlzgModulePresets.REPORT_ONLY)),
                "REPORT_ONLY 没被判成退化。它没有机器复核，D17 ⑦ 要求红色警示区 + 勾选确认");
        assertTrue(QlzgModulePresets.degraded(QlzgModulePresets.of(QlzgModulePresets.REPORT_SIGN)),
                "🔴 REPORT_SIGN 没被判成退化。它不含 calc / case / review，"
                        + "与 REPORT_ONLY 在「没有机器复核」这件事上处境相同（§2.6.4 底线 2）");
    }

    @Test
    @DisplayName("退化判据刻意不含 ai —— MVP 期 ai 模块一个 Bean 都没有，关掉它不改变任何可观察行为")
    void turningOffAiAloneIsNotDegraded() {
        Set<QlzgModuleEnum> withoutAi = EnumSet.of(QlzgModuleEnum.CORE, QlzgModuleEnum.TEMPLATE,
                QlzgModuleEnum.CALC, QlzgModuleEnum.CASE, QlzgModuleEnum.REVIEW);
        assertFalse(QlzgModulePresets.degraded(withoutAi),
                "只关掉 ai 被判成退化了。九步管线要 I9 才交付，MVP 期 ai 一个 Bean 都没有，"
                        + "关掉它成文退回 §11.6 的 M0 —— 而 M0 本来就是合法工作模式");
        // 🔴 而关掉那三个里的任何一个都算退化，逐个验，不靠 EnumSet 的顺序
        for (QlzgModuleEnum one : List.of(QlzgModuleEnum.CALC, QlzgModuleEnum.CASE,
                QlzgModuleEnum.REVIEW)) {
            Set<QlzgModuleEnum> minus = EnumSet.copyOf(
                    QlzgModulePresets.of(QlzgModulePresets.STANDARD));
            minus.remove(one);
            assertTrue(QlzgModulePresets.degraded(minus),
                    "关掉 " + one.getModule() + " 没被判成退化 —— 它在 MVP 期真的有 Bean，"
                            + "关掉之后行为真的会变");
        }
        // 🔴 同理：I30/I31/I32 那四个在 MVP 期没有 Bean，缺席不算退化
        Set<QlzgModuleEnum> mvpOnly = EnumSet.of(QlzgModuleEnum.CORE, QlzgModuleEnum.AI,
                QlzgModuleEnum.TEMPLATE, QlzgModuleEnum.CALC, QlzgModuleEnum.CASE,
                QlzgModuleEnum.REVIEW);
        assertFalse(QlzgModulePresets.degraded(mvpOnly),
                "MVP 的六个模块被判成退化了 —— 判据里混进了 workflow / sign / archive / progress。"
                        + "🔴 判据刻意写成显式的三个模块而不是「按 deliveredIn 推」："
                        + "推导式在 I30 交付 workflow 的那一天会【自动】把 STANDARD 判成退化，"
                        + "于是每一个标准平台部署的法定项目都开始弹红色警示区。"
                        + "一个会自动改变既有部署合规文案的判据，必须每次扩容时被人重新判断一次");
    }

    @Test
    @DisplayName("absentDelivered 与 degraded 是同一份判据的两种形状 —— 恒等式逐个组合验一遍")
    void absentDeliveredNeverDisagreesWithDegraded() {
        // 🔴 恒等式：degraded(m) == !absentDelivered(m).isEmpty()。
        //    两者共用 MVP_OPTIONAL 这一个常量，所以它本该恒成立；逐个组合验一遍是为了
        //    在有人把其中一份改成「按 deliveredIn 推」的那一刻红掉 —— 那时横幅会说
        //    「本部署没有机器复核」而 degraded 是 false，于是立项表单不弹红色警示区、
        //    不要求勾选，而横幅刚刚承认了这个部署没有复核（D17 ⑦ / §2.6.4 底线 2）
        List<Set<QlzgModuleEnum>> forms = new ArrayList<>();
        for (String name : QlzgModulePresets.names()) {
            forms.add(QlzgModulePresets.of(name));
        }
        // §2.6.1 举的那个预设之外的组合，以及「只关一个」的三个变体
        forms.add(EnumSet.of(QlzgModuleEnum.CORE, QlzgModuleEnum.AI, QlzgModuleEnum.TEMPLATE,
                QlzgModuleEnum.CASE));
        for (QlzgModuleEnum one : List.of(QlzgModuleEnum.CALC, QlzgModuleEnum.CASE,
                QlzgModuleEnum.REVIEW)) {
            Set<QlzgModuleEnum> minus = EnumSet.copyOf(
                    QlzgModulePresets.of(QlzgModulePresets.STANDARD));
            minus.remove(one);
            forms.add(minus);
        }

        for (Set<QlzgModuleEnum> form : forms) {
            List<QlzgModuleEnum> absent = QlzgModulePresets.absentDelivered(form);
            assertEquals(QlzgModulePresets.degraded(form), !absent.isEmpty(),
                    "absentDelivered 与 degraded 对 " + QlzgModulePresets.describe(form)
                            + " 给出了相反的答案（absent = " + absent + "）");
        }

        // 🔴 顺序就是枚举声明顺序（CALC → CASE → REVIEW），横幅照它念
        assertEquals(List.of(QlzgModuleEnum.CALC, QlzgModuleEnum.CASE, QlzgModuleEnum.REVIEW),
                QlzgModulePresets.absentDelivered(
                        QlzgModulePresets.of(QlzgModulePresets.REPORT_ONLY)),
                "REPORT_ONLY 的缺席清单不是枚举声明顺序 —— 横幅上三个功能名的顺序会随"
                        + " EnumSet 的实现细节漂动，而那句文案是要截图进交付文档的");
        assertTrue(QlzgModulePresets.absentDelivered(
                        QlzgModulePresets.of(QlzgModulePresets.STANDARD)).isEmpty(),
                "STANDARD 有缺席模块，它是 MVP 的交付形态");

        // 🔴 中文名要能直接印在横幅上：模块码（calc）是英文串，评估师读到它什么都得不到。
        //    这一条也是「前端不许另建一份码 → 中文字典」的替代物
        assertEquals(List.of("测算", "案例库", "机器复核"),
                QlzgModulePresets.absentDelivered(QlzgModulePresets.of(QlzgModulePresets.REPORT_ONLY))
                        .stream().map(QlzgModuleEnum::getName).toList(),
                "QlzgModuleEnum 里那三个模块的中文名变了 —— GET /qlzg/module/current 的"
                        + " absentDeliveredNames 直接取它，横幅会跟着改口");
    }

    // ==================== describe / of / names ====================

    @Test
    @DisplayName("describe 命中预设就报预设名，命不中照实报模块清单")
    void describeReportsThePresetNameOnlyOnAnExactHit() {
        assertEquals("STANDARD",
                QlzgModulePresets.describe(QlzgModulePresets.of(QlzgModulePresets.STANDARD)));
        assertEquals("REPORT_ONLY",
                QlzgModulePresets.describe(QlzgModulePresets.of(QlzgModulePresets.REPORT_ONLY)));
        assertEquals("core,template",
                QlzgModulePresets.describe(EnumSet.of(QlzgModuleEnum.CORE, QlzgModuleEnum.TEMPLATE)),
                "命不中任何预设时没有照实报模块清单");
    }

    @Test
    @DisplayName("of 大小写不敏感并 trim —— 预设名是运维在 start.sh 里手打的")
    void presetLookupIsCaseInsensitiveAndTrimmed() {
        assertEquals(QlzgModulePresets.of("REPORT_ONLY"), QlzgModulePresets.of("report_only"),
                "🔴 写成小写得到一个「未知模块」的启动失败，而它只是大小写不同");
        assertEquals(QlzgModulePresets.of("REPORT_ONLY"), QlzgModulePresets.of("  Report_Only  "));
        assertNull(QlzgModulePresets.of("STANDARDISH"));
        assertNull(QlzgModulePresets.of(null));
    }

    @Test
    @DisplayName("names 的顺序就是 §2.6.1 那张表的行序 —— 报错信息与部署脚本的注释都按它排")
    void namesFollowTheRowOrderOfTheSpecTable() {
        assertEquals(List.of("FULL", "STANDARD", "REPORT_ONLY", "REPORT_SIGN"),
                QlzgModulePresets.names());
    }

    @Test
    @DisplayName("预设名可以与模块码混写（STANDARD,archive）—— 就地展开，不是二选一")
    void presetNamesAndModuleCodesCanBeMixed() {
        Set<QlzgModuleEnum> parsed = QlzgModuleAssembly.parse(List.of("STANDARD", "archive"),
                "STANDARD,archive");
        Set<QlzgModuleEnum> expected = EnumSet.copyOf(
                QlzgModulePresets.of(QlzgModulePresets.STANDARD));
        expected.add(QlzgModuleEnum.ARCHIVE);
        assertEquals(expected, parsed,
                "混写没有就地展开。运维在 start.sh 里写 STANDARD,archive 是「标准平台加归档」的意思，"
                        + "只认一种写法的后果是「yaml 里能写、export 不能写」这类说不清的差别");
    }

    // ==================== 工具 ====================

    private static String codes(QlzgModuleEnum... items) {
        return joined(EnumSet.copyOf(Arrays.asList(items)));
    }

    /** 按枚举声明顺序拼模块码 —— 与 {@code QlzgModulePresets#modulesOf} 同一口径 */
    private static String joined(Set<QlzgModuleEnum> modules) {
        return Arrays.stream(QlzgModuleEnum.values())
                .filter(modules::contains)
                .map(QlzgModuleEnum::getModule)
                .reduce((a, b) -> a + "," + b)
                .orElse("");
    }

    private static Set<QlzgModuleEnum> difference(Set<QlzgModuleEnum> from, Set<QlzgModuleEnum> minus) {
        Set<QlzgModuleEnum> result = EnumSet.copyOf(from);
        result.removeAll(minus);
        return result;
    }

}
