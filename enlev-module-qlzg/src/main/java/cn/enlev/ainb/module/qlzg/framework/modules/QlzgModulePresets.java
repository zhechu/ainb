package cn.enlev.ainb.module.qlzg.framework.modules;

import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 四种交付形态的<b>预设</b> —— §2.6.1 那张表的代码形态
 *
 * <h3>🔴 预设是「模块集合的一份别名」，不是形态枚举</h3>
 * §2.6.1 的原话：「<b>形态不是枚举，是模块集合。</b>{@code STANDARD} / {@code REPORT_ONLY} /
 * {@code REPORT_SIGN} / {@code FULL} 只是四份<b>预设</b>（写在 {@code QlzgModulePresets} 常量里，
 * 方便配置和文档），代码里真正判定的是『某个模块在不在集合里』。
 * 🔴 这样客户可以要 {@code core, ai, template, case}（有自己系统但想要案例库）
 * 这种预设之外的组合，<b>不需要我们发版</b>。」
 *
 * <p>所以本类<b>只提供展开</b>（预设名 → 模块集合），<b>不提供</b>反向归类
 * （模块集合 → 预设名）。反向归类会诱使调用方写
 * {@code if (presetOf(modules) == REPORT_ONLY)} —— 那正是 §2.6.1 要避免的形态枚举，
 * 而且它对预设之外的组合无话可说。
 * ⚠️ 唯一需要「这套组合叫什么」的地方是<b>日志与界面</b>，
 * 那里用 {@link #describe(Set)}：命中预设就报预设名，命不中就照实报模块清单，
 * <b>绝不</b>把没命中的组合硬塞进最接近的那个预设名里。
 *
 * <h3>🔴 V5 相对 V4 的两处更正，都在这里落地</h3>
 * <ol>
 *   <li><b>补了 {@link #STANDARD}</b>。V4 把 {@code REPORT_ONLY}（{@code core, ai, template}）
 *       标成「= MVP 形态」，§2.6.1 说这是<b>错的</b>：「MVP 当然包含测算（I4）与案例库（I3），
 *       也包含机器复核（I5）——它是 {@code REPORT_ONLY} 的超集」。
 *       🔴 分清这两个概念直接影响排期：<b>MVP 范围</b>是排期问题（做完 I0–I6+I29
 *       能交付 {@code core, ai, template, calc, case, review}），
 *       <b>交付形态</b>是销售配置问题（在这个集合里再关掉几个）。
 *       好消息是两者恰好兼容 —— {@code REPORT_ONLY} 是 MVP 模块集的<b>真子集</b>，
 *       所以 MVP 交付当天就能同时卖两种形态。</li>
 *   <li><b>{@link #REPORT_SIGN} 改成含 {@code workflow}、不含 {@code archive}</b>。
 *       V4 那份是 {@code core, ai, template, sign, archive} —— §2.6.1 指出它
 *       「<b>买了签章却没买审核</b>，而签章的前提是有人审过（闸 D 的语义就是
 *       『未经人触发不得签章』，§1.7 ④）」；归档则是 30 年长期负债，应当单独卖。</li>
 * </ol>
 *
 * <h3>🔴 {@code metering} 不在任何一份预设里，因为它没有开关</h3>
 * §2.6.6：三张计量表由 {@code qlzg-01-platform-metering.sql} 建，
 * <b>所有形态都跑这一份脚本</b>。退化形态是按量卖的，计量是收入的前提（D17 ④）。
 *
 * <h3>🔴 {@code progress} 连 {@link #FULL} 都不含</h3>
 * §2.6.1 的 {@code FULL} 那一格逐字写的是
 * {@code core, ai, template, calc, case, review, workflow, sign, archive} —— 九个，没有 {@code progress}。
 * 这不是漏写：{@code progress} 是三轮要求 8 新加的模块（I32），
 * 而 {@code FULL} 那一行说的是「I31 可交付」。<b>照抄文档，不要顺手补上</b>；
 * I32 落地时再由那个迭代决定要不要把它加进 {@code FULL}。
 *
 * @author 走进新时代
 */
public final class QlzgModulePresets {

    /**
     * 完整平台：全都在。卖给「要从资料到 30 年归档全流程」的机构，🔴 I31 才可交付
     */
    public static final String FULL = "FULL";

    /**
     * 🔴 标准平台 = <b>MVP 的交付物</b>。卖给没有自己系统的中小评估机构（§3.5 的主目标客户）：
     * 资料 → 案例 → 测算 → 成文 → <b>机器复核</b> → 定稿导出，
     * 人审 / 签章 / 归档由客户自己做。🔴 I6 末（M-2）可交付
     */
    public static final String STANDARD = "STANDARD";

    /**
     * AI 报告生成器（二轮要求 11 的原话场景）：传资料 → 生成报告 → 下载。
     * 卖给「已有自己系统、只缺 AI 成文能力」的机构。
     * 🔴 同样 I6 末可交付 —— 它是 {@link #STANDARD} 的<b>真子集</b>，不需要额外开发
     */
    public static final String REPORT_ONLY = "REPORT_ONLY";

    /**
     * 生成 + 三级人审 + 签章。卖给「已有系统、但缺电子签章能力」的机构，🔴 I30 才可交付
     */
    public static final String REPORT_SIGN = "REPORT_SIGN";

    private static final Map<String, Set<QlzgModuleEnum>> PRESETS;

    static {
        Map<String, Set<QlzgModuleEnum>> presets = new LinkedHashMap<>();
        presets.put(FULL, setOf(QlzgModuleEnum.CORE, QlzgModuleEnum.AI, QlzgModuleEnum.TEMPLATE,
                QlzgModuleEnum.CALC, QlzgModuleEnum.CASE, QlzgModuleEnum.REVIEW,
                QlzgModuleEnum.WORKFLOW, QlzgModuleEnum.SIGN, QlzgModuleEnum.ARCHIVE));
        presets.put(STANDARD, setOf(QlzgModuleEnum.CORE, QlzgModuleEnum.AI, QlzgModuleEnum.TEMPLATE,
                QlzgModuleEnum.CALC, QlzgModuleEnum.CASE, QlzgModuleEnum.REVIEW));
        presets.put(REPORT_ONLY, setOf(QlzgModuleEnum.CORE, QlzgModuleEnum.AI, QlzgModuleEnum.TEMPLATE));
        presets.put(REPORT_SIGN, setOf(QlzgModuleEnum.CORE, QlzgModuleEnum.AI, QlzgModuleEnum.TEMPLATE,
                QlzgModuleEnum.WORKFLOW, QlzgModuleEnum.SIGN));
        PRESETS = Collections.unmodifiableMap(presets);
    }

    private QlzgModulePresets() {
    }

    /**
     * 预设名 → 模块集合；不是预设名返回 {@code null}
     *
     * <p>🔴 大小写不敏感：{@code enlev.qlzg.modules=report_only} 是运维在
     * {@code start.sh} 里手打的，写成小写不该得到一个「未知模块」的启动失败
     */
    public static Set<QlzgModuleEnum> of(String name) {
        if (name == null) {
            return null;
        }
        return PRESETS.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(name.trim()))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
    }

    /** 全部预设名，按 §2.6.1 那张表的行序（FULL / STANDARD / REPORT_ONLY / REPORT_SIGN） */
    public static List<String> names() {
        return List.copyOf(PRESETS.keySet());
    }

    /** 某个预设展开成的模块码逗号串，给部署脚本的注释与报错信息用 */
    public static String modulesOf(String name) {
        Set<QlzgModuleEnum> preset = of(name);
        if (preset == null) {
            return null;
        }
        return preset.stream().map(QlzgModuleEnum::getModule).collect(Collectors.joining(","));
    }

    /**
     * 这套模块组合叫什么 —— 给日志与界面用
     *
     * <p>🔴 命中预设就报预设名，命不中<b>照实报模块清单</b>，绝不硬塞进最接近的预设名。
     * 一句「形态：REPORT_ONLY」印在启动日志里，运维就会照它去查那份预设的表清单，
     * 而实际装配的是客户自己配的 {@code core, ai, template, case} ——
     * 于是「日志说的形态」与「实际跑的形态」不一致，
     * 而那正是 §2.6.7 第 3 条要防的「两年后没人知道哪种形态是测过的」
     */
    public static String describe(Set<QlzgModuleEnum> modules) {
        return PRESETS.entrySet().stream()
                .filter(entry -> entry.getValue().equals(modules))
                .map(Map.Entry::getKey)
                .findFirst()
                .orElseGet(() -> modules.stream()
                        .map(QlzgModuleEnum::getModule)
                        .collect(Collectors.joining(",")));
    }

    /**
     * 🔴 这套组合是不是<b>退化</b>的：MVP 已交付的可选模块里有任何一个没装配
     *
     * <p>「退化」的判据刻意<b>不是</b>「不等于 STANDARD」：
     * {@code FULL} 也不是 {@code STANDARD}，但它什么都装了、什么都没退化。
     *
     * <p>这个判定的用处是 §2.6.4 底线 2 与 D17 ⑦：法定评估业务遇上退化形态时，
     * 界面必须出红色警示区、必须勾选 {@code statutory_acknowledged}。
     * 而 {@code REPORT_SIGN}（不含 {@code calc} / {@code case} / {@code review}）
     * <b>是</b>退化的 —— 它没有机器复核，与 {@code REPORT_ONLY} 在这件事上处境相同。
     *
     * <p>🔴 判据刻意<b>写成显式的三个模块，而不是「按 deliveredIn 推」</b>：
     * 推导式在 I30 交付 {@code workflow} 的那一天会<b>自动</b>把 {@code STANDARD}
     * 判成退化（它不含 workflow），于是每一个标准平台部署的法定项目
     * 都开始弹一个「你用的是退化形态」的红色警示区 —— 而它不是。
     * 一个会自动改变既有部署合规文案的判据，必须在每次扩容时被人重新判断一次，
     * 所以这里写死。<b>I30 / I31 / I32 落地时要回来看这一行。</b>
     *
     * <p>⚠️ {@code ai} 不在其中，虽然它的 {@code deliveredIn} 是 MVP 内的 I9：
     * 九步管线要 I9 才交付，MVP 期 {@code ai} 模块<b>一个 Bean 都没有</b>，
     * 关掉它不改变任何可观察行为（成文退回 §11.6 的 M0，而 M0 本来就是合法工作模式，
     * 由 {@code WorkModeM0IT} 守着）。四份预设都含 {@code ai}，所以这条只对自定义组合生效
     */
    public static boolean degraded(Set<QlzgModuleEnum> modules) {
        return MVP_OPTIONAL.stream().anyMatch(item -> !modules.contains(item));
    }

    /**
     * 本形态下「<b>装了却没有</b>」的那几个模块 —— 按枚举声明顺序（CALC → CASE → REVIEW）
     *
     * <p>🔴 与 {@link #degraded} 共用 {@link #MVP_OPTIONAL} 这一个常量，所以两者<b>不可能</b>漂开：
     * {@code degraded(modules)} 恒等于 {@code !absentDelivered(modules).isEmpty()}
     * （{@code QlzgModulePresetsTest} 对四个预设与几个自定义组合各断一次）。
     * 分成两份判据的坏法很具体：横幅说「本部署没有机器复核」而 {@code degraded} 是 {@code false}，
     * 于是立项表单不弹红色警示区、不要求勾选 —— 而那句横幅刚刚承认了这个部署没有复核
     *
     * <p>⚠️ 它<b>刻意不含</b> {@code workflow} / {@code sign} / {@code archive} / {@code progress}：
     * 那四个在 MVP 期还没有 Bean（理由见 {@link #MVP_OPTIONAL}）。把它们列进
     * 「本部署未安装」那句话里，等于向客户承诺一个<b>任何部署都没有</b>的功能，
     * 而 §2.6.4 底线 4 与三轮要求 6 说的是相反的话：I31 交付之前售前材料
     * 不得出现「档案合规」「30 年可举证」
     *
     * @param modules 本部署装配的模块集合
     * @return 缺席的、MVP 已交付的可选模块；标准形态与 FULL 下是空清单
     */
    public static List<QlzgModuleEnum> absentDelivered(Set<QlzgModuleEnum> modules) {
        return MVP_OPTIONAL.stream().filter(item -> !modules.contains(item)).toList();
    }

    /**
     * MVP 期<b>真的有 Bean</b>、因而关掉之后行为真的会变的三个可选模块
     *
     * <p>⚠️ {@code workflow}（I30）/ {@code sign}（I30）/ {@code archive}（I31）/
     * {@code progress}（I32）在 MVP 期都还没有 Bean —— {@code sign} 甚至刻意
     * <b>不存在</b> {@code SignProvider} 这个类型（D14 ②）。它们缺席不算退化
     */
    private static final Set<QlzgModuleEnum> MVP_OPTIONAL =
            Collections.unmodifiableSet(EnumSet.of(QlzgModuleEnum.CALC, QlzgModuleEnum.CASE,
                    QlzgModuleEnum.REVIEW));

    private static Set<QlzgModuleEnum> setOf(QlzgModuleEnum... items) {
        return Collections.unmodifiableSet(EnumSet.copyOf(Arrays.asList(items)));
    }

}
