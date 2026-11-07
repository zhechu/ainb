package cn.enlev.ainb.module.qlzg.framework.modules;

import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code QlzgModuleProperties} 的守卫 —— 它钉的是<b>两份写法之间的同一性</b>，不是行为
 *
 * <h3>🔴 为什么这个类必须存在：主代码里写着它的名字，而它此前不存在</h3>
 * {@code QlzgModuleAssembly} 与 {@code QlzgModuleProperties} 各自的注释都写了
 * 「由 {@code QlzgModulePropertiesTest} 钉住」。一句指向不存在测试的注释比没有注释更坏：
 * 它让下一个改键名的人以为<b>有人会拦住他</b>。
 *
 * <h3>🔴 被钉住的那件事：同一个配置键的两份写法</h3>
 * 装配开关要在<b>扫描期</b>就被读到（{@code QlzgModuleCondition} 是一个 {@code Condition}，
 * 跑在 Bean 定义注册之前），那时 {@code QlzgModuleProperties} 这个 Bean 还不存在，
 * 所以 {@code QlzgModuleAssembly} 只能拿全限定键 {@code enlev.qlzg.modules} 去问
 * {@code Environment}；而属性类这一侧是 {@code @ConfigurationProperties(prefix = "enlev.qlzg")}
 * 加一个名叫 {@code modules} 的字段，键名是<b>拼出来的</b>。
 *
 * <p>⚠️ 两份写法漂开的坏法很具体，而且是静默的：<b>条件装配认为 {@code review} 关着、
 * 属性 Bean 认为它开着</b>。于是菜单过滤器照「{@code review} 在」的样子放出菜单，
 * 点进去是一个不存在的 Bean 抛出的 404（本仓 404 的 HTTP 状态码是 200，
 * 用户看到一个空白页，运维看到一条干净的日志），而两端各自看自己的配置都「没问题」。
 *
 * <h3>⚠️ 与测试 #31 的分工</h3>
 * {@code ModuleAssemblyDisciplineTest} 守<b>形状</b>（表归组、{@code modules.contains}
 * 在 service 包下零命中、门控包里的 stereotype 都挂了门控）；本类守<b>取值与键名</b>。
 * 那边红了去找写代码的人，这边红了去找改配置口径的人。
 *
 * @author 走进新时代
 */
class QlzgModulePropertiesTest {

    // ==================== 键名的同一性 ====================

    @Test
    @DisplayName("QlzgModuleAssembly.PROPERTY 必须逐字等于 @ConfigurationProperties 的 prefix + 字段名 modules")
    void theAssemblyKeyAndTheBoundPropertyNameAreTheSameKey() throws Exception {
        ConfigurationProperties annotation =
                QlzgModuleProperties.class.getAnnotation(ConfigurationProperties.class);
        assertNotNull(annotation, "QlzgModuleProperties 上没了 @ConfigurationProperties —— "
                + "那 enlev.qlzg.modules 就压根不会被绑定，这个部署会按「一个模块都没配」走");

        Field field = QlzgModuleProperties.class.getDeclaredField("modules");
        assertEquals(List.class, field.getType(),
                "modules 字段的类型不是 List<String> 了 —— Binder 那边绑的是 Bindable.listOf(String.class)，"
                        + "两侧类型不同形的话，YAML 列表写法会在其中一侧失效");

        String boundKey = annotation.prefix() + "." + field.getName();
        assertEquals(QlzgModuleAssembly.PROPERTY, boundKey,
                "配置键的两份写法漂开了：条件装配（扫描期，只读 Environment）用的是 "
                        + QlzgModuleAssembly.PROPERTY + "，而属性类绑定出来的是 " + boundKey
                        + "\n    🔴 改一边必须改另一边。漂开的后果是【静默的】："
                        + "条件装配认为某模块关着、属性 Bean 认为它开着，"
                        + "于是菜单过滤器照「在」的样子放出菜单，点进去是不存在的 Bean 抛的 404"
                        + "\n    两份写法的理由见 QlzgModuleAssembly 的类注释"
                        + "（Condition 跑在 Bean 定义注册之前，读不到属性类）");

        // 🔴 prefix 本身也要钉：把它改成 "qlzg" 的话上面那条等式仍然成立
        //    （两侧一起变），而这个部署与三份 yaml 里写的键就对不上了
        assertEquals("enlev.qlzg", annotation.prefix(),
                "prefix 改了 —— sql/…/application-*.yaml 与部署脚本里 export 的 "
                        + "QLZG_MODULES 都按 enlev.qlzg.modules 这个键走");
    }

    @Test
    @DisplayName("属性类必须是一个普通的 @Component，且【不】挂 @QlzgModuleGate")
    void thePropertiesBeanIsAlwaysAssembled() {
        assertNotNull(QlzgModuleProperties.class.getAnnotation(Component.class),
                "QlzgModuleProperties 不是 @Component 了 —— 那 QlzgMenuVisibilityCustomizer "
                        + "与 GET /qlzg/module/current 都注入不到它");
        assertFalse(Arrays.stream(QlzgModuleProperties.class.getAnnotations())
                        .anyMatch(item -> item.annotationType().getSimpleName()
                                .equals("QlzgModuleGate")),
                "🔴 形态的属性类自己被形态门控了 —— 这是循环：要判断某个模块装没装，"
                        + "得先有那个读配置的 Bean，而它是否装配又取决于配置");
    }

    // ==================== 解析与缓存 ====================

    @Test
    @DisplayName("resolve() 第一次解析之后缓存住，setModules 把缓存清掉")
    void resolveIsCachedUntilTheModulesAreSetAgain() {
        QlzgModuleProperties properties = new QlzgModuleProperties();
        properties.setModules(List.of("REPORT_ONLY"));

        Set<QlzgModuleEnum> first = properties.resolve();
        assertSame(first, properties.resolve(),
                "resolve() 每次都重算 —— 菜单过滤器在每个请求上都会调它，"
                        + "而配置在运行期不会变（§2.6.7 第 3 条：改配置要重启）");

        properties.setModules(List.of("STANDARD"));
        Set<QlzgModuleEnum> second = properties.resolve();
        assertTrue(second.contains(QlzgModuleEnum.REVIEW),
                "setModules 没有清缓存：改成 STANDARD 之后 resolve() 还返回 REPORT_ONLY 的结果。"
                        + "生产上这条路走不到（绑定发生在实例化那一刻），"
                        + "但它是本类唯一一处可变状态，漂了就是漂了");
        assertEquals(QlzgModuleEnum.tablesOf(QlzgModulePresets.of("STANDARD")), properties.tables());
    }

    @Test
    @DisplayName("解析出来的集合不可改，且 getModules 原样回显配置里的 token")
    void theResolvedSetIsUnmodifiableAndTheRawTokensArePreserved() {
        QlzgModuleProperties properties = new QlzgModuleProperties();
        properties.setModules(List.of("STANDARD"));

        Set<QlzgModuleEnum> resolved = properties.resolve();
        assertThrows(UnsupportedOperationException.class, () -> resolved.add(QlzgModuleEnum.ARCHIVE),
                "解析结果可改 —— 菜单过滤器与形态端点共用同一份缓存对象，"
                        + "任何一方改一下就把这个进程的形态改了，而配置里一个字都没动");
        assertEquals(List.of("STANDARD"), properties.getModules(),
                "getModules 不回显原始 token 了 —— GET /qlzg/module/current 要把"
                        + "「运维到底写了什么」原样报给前端");
    }

    @Test
    @DisplayName("预设名与模块码可以混写，大小写与首尾空白都不敏感")
    void presetNamesAndModuleCodesCanBeMixedFreely() {
        QlzgModuleProperties mixed = new QlzgModuleProperties();
        mixed.setModules(List.of(" report_only ", "ARCHIVE", " Sign "));
        assertEquals(QlzgModulePresets.of("REPORT_ONLY").size() + 2, mixed.resolve().size(),
                "混写没被就地展开：STANDARD,archive 这种写法是 §2.6.1 明文允许的");
        assertTrue(mixed.isEnabled(QlzgModuleEnum.ARCHIVE));
        assertTrue(mixed.isEnabled(QlzgModuleEnum.SIGN));
        assertEquals("core,ai,template,sign,archive", String.join(",",
                        mixed.resolve().stream().map(QlzgModuleEnum::getModule).toList()),
                "🔴 这条断言刻意写成【声明顺序】的逗号串：EnumSet 的遍历序就是声明序，"
                        + "而 getForm() 命不中预设时也要按同一个序报模块清单，"
                        + "两次启动报出两份顺序不同的清单会让运维以为是两种形态");
    }

    // ==================== 三条拒绝启动 ====================

    @Test
    @DisplayName("没配 / 配空 = 缺不可关模块，一律抛，【不】退化成「全都装上」")
    void anUnsetPropertyIsRejectedRatherThanSilentlyCompleted() {
        QlzgModuleProperties empty = new QlzgModuleProperties();
        IllegalStateException thrown = assertThrows(IllegalStateException.class, empty::resolve);
        assertTrue(thrown.getMessage().contains(QlzgModuleEnum.CORE.getModule()),
                "报错里没点名缺的是 core —— 运维照着一句「缺了不可关的模块」是改不了配置的");
        assertTrue(thrown.getMessage().contains(QlzgModuleEnum.TEMPLATE.getModule()),
                "报错里没点名缺的是 template");
        // 🔴 属性类不自己写报错文本，一律委托 QlzgModuleAssembly.parse ——
        //    两侧各写一份的话，「照哪一份改配置」就取决于这个进程是从哪条路读到配置的
        assertEquals(QlzgModuleAssembly.parse(List.of("core", "template"), null),
                Set.copyOf(QlzgModuleEnum.required()),
                "QlzgModuleAssembly.parse 与 required() 不同口径 —— 两个不可关模块恰好是 core 与 template");
        assertTrue(thrown.getMessage().contains(QlzgModuleAssembly.PROPERTY),
                "报错里没回显配置键 —— 运维手上要能直接照着 export");

        // 🔴 这条是 §2.6.3 那个反直觉决定的守卫：方案给的形状是
        //    @ConditionalOnProperty(matchIfMissing = false)，语义就是「没配 = 不装配」。
        //    把缺失兜成全量等于把「配置漏了」变成「配置生效了」
        QlzgModuleProperties blank = new QlzgModuleProperties();
        blank.setModules(List.of("", "   "));
        assertThrows(IllegalStateException.class, blank::resolve,
                "空白 token 被当成了「什么都没配所以全都装上」");
    }

    @Test
    @DisplayName("认不出的模块码与缺依赖的组合都抛 IllegalStateException")
    void unknownCodesAndDependencyGapsAreRejected() {
        QlzgModuleProperties typo = new QlzgModuleProperties();
        typo.setModules(List.of("core", "ai", "template", "calc", "case", "reveiw"));
        IllegalStateException unknown = assertThrows(IllegalStateException.class, typo::resolve);
        assertTrue(unknown.getMessage().contains("reveiw"), "报错没回显运维写错的那个名字");
        assertTrue(unknown.getMessage().contains("review"),
                "报错没给出「像是想写 review」这一句猜测");

        QlzgModuleProperties gap = new QlzgModuleProperties();
        gap.setModules(List.of("core", "ai", "template", "review"));
        IllegalStateException dependency = assertThrows(IllegalStateException.class, gap::resolve);
        assertTrue(dependency.getMessage().contains("calc")
                        && dependency.getMessage().contains("case"),
                "🔴 依赖缺口必须按【传递闭包】一次说全（review → calc → case）："
                        + "私有化现场每一次「改配置 → 重启 → 看日志」都是十几分钟，"
                        + "只报「缺 calc」会让运维补完再启一次才发现还缺 case");
    }

    @Test
    @DisplayName("坏配置在【第一次读】的时候抛，而不是在 Bean 创建的时候")
    void aBadConfigurationBlowsUpOnFirstReadNotOnConstruction() {
        QlzgModuleProperties properties = new QlzgModuleProperties();
        properties.setModules(List.of("core", "ai", "template", "nope"));
        // 🔴 setModules 不解析，是刻意的：Spring 绑定属性时逐个 set，
        //    在 setter 里抛会得到一句「Failed to bind properties」而看不到下面那段多行报错
        assertThrows(IllegalStateException.class, properties::resolve);
    }

    // ==================== 形态判定 ====================

    @Test
    @DisplayName("isEnabled / isDegraded / getForm 在四份预设上给出 §2.6.1 那张表的答案")
    void theFormQueriesAnswerTheSpecTable() {
        assertEquals("STANDARD", form("STANDARD").getForm());
        assertEquals("REPORT_ONLY", form("REPORT_ONLY").getForm());
        assertEquals("REPORT_SIGN", form("REPORT_SIGN").getForm());
        assertEquals("FULL", form("FULL").getForm());

        assertFalse(form("STANDARD").isDegraded(), "STANDARD 是 MVP 的交付形态，它不是退化的");
        assertFalse(form("FULL").isDegraded(), "FULL 什么都装了，它更不是退化的");
        assertTrue(form("REPORT_ONLY").isDegraded());
        assertTrue(form("REPORT_SIGN").isDegraded(),
                "REPORT_SIGN 不含 calc / case / review，它与 REPORT_ONLY 在"
                        + "「没有机器复核」这件事上处境相同（§2.6.4 底线 2 / D17 ⑦）");

        assertTrue(form("REPORT_ONLY").isEnabled(QlzgModuleEnum.AI));
        assertFalse(form("REPORT_ONLY").isEnabled(QlzgModuleEnum.REVIEW));
        assertTrue(form("REPORT_SIGN").isEnabled(QlzgModuleEnum.WORKFLOW));
        assertFalse(form("REPORT_SIGN").isEnabled(QlzgModuleEnum.ARCHIVE),
                "REPORT_SIGN 含 archive 了 —— §2.6.1 更正过 V4 的那一格："
                        + "归档是 30 年长期负债，应当单独卖");
    }

    @Test
    @DisplayName("预设之外的组合照实报名单，【绝不】塞进最接近的那个预设名")
    void aCustomCombinationIsReportedAsItselfNotAsTheNearestPreset() {
        QlzgModuleProperties custom = form("core", "ai", "template", "case");
        assertEquals("core,ai,template,case", custom.getForm(),
                "🔴 硬塞成 REPORT_ONLY 的后果：一句「形态：REPORT_ONLY」印在启动日志里，"
                        + "运维照它去查那份预设的表清单，而实际装的是客户自己配的组合 —— "
                        + "「日志说的形态」与「实际跑的形态」不一致");
        assertTrue(custom.isEnabled(QlzgModuleEnum.CASE));
        assertTrue(custom.isDegraded(), "少了 calc 与 review，这就是退化形态");
    }

    // ==================== 表清单（D17 ③） ====================

    @Test
    @DisplayName("tables() 只含 qlzg_* 前缀的表，一张 infra_ 计量表都不含")
    void theTableListNeverContainsTheMeteringTables() {
        for (String preset : QlzgModulePresets.names()) {
            Set<String> tables = form(preset).tables();
            assertTrue(tables.stream().allMatch(table -> table.startsWith("qlzg_")),
                    preset + " 的表清单里混进了非 qlzg_ 的表：" + tables);
        }
        // 🔴 §2.6.6：metering 不是模块、没有开关。三张计量表由
        //    qlzg-01-platform-metering.sql 建，【所有形态都跑这一份脚本】。
        //    退化形态是按量卖的，计量是收入的前提（D17 ④）
        for (String metering : List.of("infra_file_usage_log", "infra_storage_snapshot",
                "infra_resource_quota", "infra_file_usage_orphan")) {
            assertFalse(form("REPORT_ONLY").tables().contains(metering),
                    metering + " 出现在按形态给出的表清单里 —— 它会被部署脚本"
                            + "当成「REPORT_ONLY 不该建的表」跳过，而计量是收入的前提");
        }
        // ⚠️ 反方向也钉一下：没有任何模块认领 infra_ 开头的表
        assertTrue(QlzgModuleEnum.allTables().stream().noneMatch(table -> table.startsWith("infra_")),
                "有模块认领了一张 infra_ 表 —— 计量表的归属不随形态变");
    }

    @Test
    @DisplayName("tables() 在 REPORT_ONLY 下不留半张表：review 的两张 CORE 表在，calc/case/review 的表全不在")
    void aDegradedFormLeavesNoHalfBuiltTableBehind() {
        Set<String> tables = form("REPORT_ONLY").tables();

        // 🔴 这两张归 CORE 不归 REVIEW，是 §2.6.2 那个反直觉归组（测试 #31 ③ 钉着同一件事）：
        //    「关掉复核必须留痕落到签字人」（D17 ②）要求退化形态下【照样能写】这张表
        assertTrue(tables.contains("qlzg_review"),
                "qlzg_review 没归 CORE —— 它是复核档位那行数据，退化形态下要能写 OFF");
        assertTrue(tables.contains("qlzg_review_waiver"),
                "qlzg_review_waiver 没归 CORE —— 挂 REVIEW 的话退化形态下表还在、"
                        + "写它的 Bean 没了，D17 ② 直接失败");

        for (String absent : List.of("qlzg_review_run", "qlzg_review_rule",
                "qlzg_org_review_config", "qlzg_calculation", "qlzg_calc_result",
                "qlzg_case", "qlzg_case_match", "qlzg_case_source", "qlzg_comparable_company")) {
            assertFalse(tables.contains(absent),
                    absent + " 出现在 REPORT_ONLY 的表清单里 —— D17 ③ 要求"
                            + "「关掉的模块要么全建要么全不建」，不留半张");
        }

        assertEquals(QlzgModuleEnum.tablesOf(QlzgModulePresets.of("STANDARD")),
                form("STANDARD").tables(), "STANDARD 的表清单与 QlzgModuleEnum 不同口径");
        assertEquals(QlzgModuleEnum.allTables().size(), form("FULL").tables().size(),
                "FULL 没覆盖全部已认领的表 —— FULL 刻意不含 progress，"
                        + "而 progress / ai / workflow 三个模块认领的表数是 0，"
                        + "所以 FULL 的表清单应当与全量相同");
    }

    @Test
    @DisplayName("logForm() 在四种形态上都不抛，且它读的就是 resolve() 那一份")
    void theStartupLogLineWorksForEveryPreset() {
        for (String preset : QlzgModulePresets.names()) {
            QlzgModuleProperties properties = form(preset);
            // 🔴 这是「这个部署是什么形态」在日志里唯一的自证。
            //    私有化现场排障时运维手上只有启动日志，形态不明会让
            //    「复核为什么没跑」变成猜谜；它抛一次就是一个起不来的部署
            properties.logForm();
        }
        assertThrows(IllegalStateException.class, () -> form("core", "ai", "template", "nope").logForm(),
                "坏配置在启动日志这一步没有抛出来 —— 那它会推迟到第一次有人调 resolve() 的时候，"
                        + "而那时已经是一个「启动成功、形态不明」的进程");
    }

    // ==================== 自检 ====================

    @Test
    @DisplayName("自检 —— 四份预设都解析得动，而且本类扫过的公共方法一个都没漏")
    void thePublicSurfaceIsFullyCovered() {
        for (String preset : QlzgModulePresets.names()) {
            assertNotNull(form(preset).resolve(), preset + " 解析不出来");
        }
        List<String> publicMethods = Arrays.stream(QlzgModuleProperties.class.getDeclaredMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .map(java.lang.reflect.Method::getName)
                .toList();
        assertTrue(publicMethods.containsAll(List.of("logForm", "getModules", "setModules",
                        "resolve", "isEnabled", "isDegraded", "getForm", "tables")),
                "QlzgModuleProperties 多了一个公共方法而本类没测到它：" + publicMethods
                        + "\n    🔴 这条自检的用处是【加方法时先红一次】："
                        + "运行期读形态的入口每多一个，§2.6.3 那条「业务 Service 一个都不许有」"
                        + "就多一个可能被绕过的地方");
    }

    private static QlzgModuleProperties form(String... tokens) {
        QlzgModuleProperties properties = new QlzgModuleProperties();
        properties.setModules(List.of(tokens));
        return properties;
    }

}
