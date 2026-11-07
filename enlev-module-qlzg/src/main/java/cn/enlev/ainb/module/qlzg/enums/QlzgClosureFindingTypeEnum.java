package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 闸 B（占位符闭合校验，§11.17.6）的<b>一条发现</b>属于哪一类
 *
 * <h3>🔴 为什么要有这个枚举，而不是让每条发现只带一句中文</h3>
 * {@code placeholder_closure_detail} 是一个 JSON 列，会被<b>三个</b>消费者读：
 * <ul>
 * <li>模板设计器（I4-g）要按类型分组显示 —— 阻断项红条、非阻断项黄条；</li>
 * <li>{@code QlzgReportServiceImpl#resolvePublishableVersion} 要在成文时把明细拼进报错；</li>
 * <li>I26 的「模板迁移助手」要按类型判断一份旧模板能不能自动搬过来。</li>
 * </ul>
 * 🔴 三个消费者都按中文串分派的话，改一个字就同时弄坏三处，而<b>改字的人只会跑自己那一处</b>。
 *
 * <h3>🔴🔴 本枚举<b>刻意不带</b>「这一类是不是阻断项」这个属性</h3>
 * {@code blocking} 存在<b>每一条发现上</b>（{@code QlzgClosureFinding}），不从类型推。
 * 🔴 理由是<b>时间</b>而不是灵活：{@code placeholder_closure_detail} 随版本冻结、
 * 随归档活 30 年（§11.17.8）。若阻断性由类型推出来，那么今天改一次政策，
 * <b>2026 年写下的那一份明细在 2056 年就会被按 2056 年的政策重新解释</b> ——
 * 而档案要回答的恰恰是「<b>当年</b>凭什么放行」。
 * 🔴 所以当年判定的结果要<b>写死在那一行里</b>。
 *
 * <p>「未映射」因此被拆成 {@link #UNMAPPED_NO_REASON}（阻断）与
 * {@link #UNMAPPED_WITH_REASON}（不阻断）两个类型：
 * §11.17.3 第 ② 条要求「未映射 &gt; 0 时发布是<b>需填原因</b>而不是禁用按钮」，
 * 而这个差别必须在明细里看得出来。
 *
 * <h3>🔴 三态口径：{@code PASSED} 而不是 {@code CLOSED}</h3>
 * §19.2 的 D15 验收项里写的 {@code CLOSED} 是<b>笔误</b>，§11.17.6 已声明以它为准。
 * 取值见 {@link QlzgPlaceholderClosureStatusEnum}。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgClosureFindingTypeEnum {

    // ==================== 闸 B ① 正向 ====================

    /**
     * 映射到了一个<b>不在允许词表里</b>的 {@code field_key}
     *
     * <p>允许词表 = 品类 {@code param_schema} 的键 ∪ {@code section_schema} 声明的键
     * ∪ {@code QlzgTemplateModelKeys} 的平台结构件。
     * 🔴 后果不是报错而是<b>一块空白</b>：渲染时那个键在模型里不存在，
     * poi-tl 的默认 {@code ClearHandler} 会把它<b>静默清空</b>，
     * 于是法定报告的正文里少一句话，而纸面上看不出少过
     */
    UNKNOWN_FIELD("UNKNOWN_FIELD", "映射到了品类字段清单之外的键"),

    /**
     * 渲染器<b>认不出来</b>的占位符（名字里有连字符、花括号里有空格……），会原样印在报告上
     *
     * <p>🔴 这一类<b>在渲染之前就能静态判出来</b>（{@code QlzgPlaceholder#rendererVisible()}
     * 为 {@code false}），所以不必等闸 B ③。而等到 ③ 才发现的代价是：
     * 评估师要先等一次真渲染（几秒到十几秒）才知道自己写错了个连字符
     */
    INVISIBLE_PLACEHOLDER("INVISIBLE_PLACEHOLDER", "渲染器认不出来，会原样印在纸上"),

    /**
     * 平台结构件用错了语法符号（写成 {@code {{#sections}}} 而不是 {@code {{?sections}}}）
     *
     * <p>🔴 单独成一类而不是并进 {@link #UNKNOWN_FIELD}：
     * 前者的修法是「去映射面板换个字段」，后者的修法是「在 Word 里改一个字符」，
     * 而提示语必须说清是哪一个 —— 说错了他会去改错的地方，改完还是红的
     */
    WRONG_SIGN("WRONG_SIGN", "结构件的语法符号用错了"),

    /**
     * 未映射，<b>且没有填原因</b>
     *
     * <p>🔴 §11.17.3 第 ② 条：未映射数 &gt; 0 时发布是「<b>需填原因</b>」而不是「禁用按钮」。
     * 禁用按钮的话评估师会去把占位符从 Word 里删掉 —— 而那个占位符可能是
     * 「本节由评估师手工撰写」的有意留白，删掉之后模板就再也长不回那句话了
     */
    UNMAPPED_NO_REASON("UNMAPPED_NO_REASON", "未映射到字段，且没有填写原因"),

    /**
     * 未映射，<b>但填了原因</b> —— 🔴 <b>非阻断</b>
     *
     * <p>🔴 这一类<b>刻意也要写进</b> {@code placeholder_closure_detail}：
     * §11.17.3 第 ② 条的原话是「原因进 {@code closure_detail}」，
     * 而那份明细随版本冻结、随归档活 30 年（§11.17.8）。
     * 30 年后翻档案的人要能回答「当年这一处为什么是空的」，
     * 而不填进库的话，那个原因只存在过在评估师点发布那一瞬间的浏览器里
     *
     * <p>🔴 读明细时按 {@code blocking} 键分流：本类恒为 {@code false}，
     * 所以它<b>不计入</b> {@code TEMPLATE_PLACEHOLDER_NOT_CLOSED} 报错文本里那个数
     */
    UNMAPPED_WITH_REASON("UNMAPPED_WITH_REASON", "未映射到字段，已填写原因"),

    /**
     * {@link #AUTO_SIMILAR} 那一类映射<b>还没被人工确认</b>，见 {@code QlzgMappingBoundByEnum} 类注释
     */
    SIMILAR_NOT_CONFIRMED("SIMILAR_NOT_CONFIRMED", "按相似度推测的映射还没有人工确认"),

    // ==================== 闸 B ② 反向 ====================

    /**
     * 品类的<b>必填</b>字段在模板里<b>没有位置</b>
     *
     * <p>🔴 这一道抓的是「渲染出来必填项是空的」——
     * 不在发布期抓的话，R13–R30 会在<b>出稿期</b>才炸，浪费一整轮。
     *
     * <p>🔴🔴 按交付物类型分派的是<b>「哪些字段算必填」这个集合</b>，不是阻断性：
     * 技术报告（四十页）要 16 个必填字段全都有位置，
     * 而结果报告（给委托方的两页纸）只承载结论，要的是 {@code REPORT_FIELD}
     * 那一档的 6 个（评估总价 / 单价 / 大写 / 基准日 / 报告日 / 有效期）——
     * 把标的属性那 10 个也要求进两页纸的话，<b>结果报告模板永远发布不了</b>。
     * 🔴 但只要落在该交付物的必填集里，缺一个就<b>阻断</b>：
     * 一份没有评估总价的结果报告，内容再漂亮也是废的
     */
    MISSING_REQUIRED_FIELD("MISSING_REQUIRED_FIELD", "品类必填字段在模板里没有位置"),

    /**
     * 一条<b>启用中的拦截规则</b>要读某一节的正文，而模板没给那一节留位置
     *
     * <p>🔴 与 {@link #MISSING_REQUIRED_FIELD} 分开成两类，因为两者的<b>事实源不同</b>：
     * 那一类读的是品类 {@code param_schema} 里 {@code required = true} 的项，
     * 而这一类读的是<b>规则表</b>（{@code QlzgRuleDemandedSections}）。
     * 两批键<b>几乎不重叠</b> —— R20/R25/R27 要的那十五个键
     * （变现能力五项、四类依据、评估假设两项）一个都不在 {@code param_schema} 里，
     * 它们只由 {@code section_schema} 的 {@code field_keys} 声明，
     * 所以只有 {@code MISSING_REQUIRED_FIELD} 一道的闸 B <b>抓不到它们</b>。
     *
     * <p>🔴 抓不到的后果不是「少一句话」，是一份<b>永远定不了稿</b>的报告：
     * 那一节在模板里没有位置 ⟹ 渲染出来恒为空 ⟹ 读它的规则对每一份报告恒命中 BLOCK
     * ⟹ 闸 C 在 ENFORCE 档下拦住定稿。而评估师在作业台上<b>修不了它</b>：
     * 章节树是发布那一刻冻结的快照，版本行不可变。
     * 平台自己生成的结果报告模板就是这个形状（实测闸 B PASSED、发布成功、
     * 报告 {@code block_count = 10}），而 §11.17.4 把「从公共模板复制再改」
     * 标成要做得最顺的那条路 —— 它在第一步就断掉。
     *
     * <p>🔴 一条发现对应<b>一格</b>（{@code fieldKey} 就是那一格），
     * 与 {@link #MISSING_REQUIRED_FIELD} 的粒度一致；
     * 而「整节一个位置都没有」那种（判据是 {@code textLen > 0} 的节）
     * 只出<b>一条</b>、{@code fieldKey} 为 {@code null} ——
     * 那种节要求的是「至少一格有位置」，缺的不是某一格而是整节，
     * 按格报会把一件事说成五件
     */
    MISSING_RULE_DEMANDED_SECTION("MISSING_RULE_DEMANDED_SECTION",
            "启用中的拦截规则要读的章节，在模板里没有位置"),

    // ==================== 章节树 ====================

    /**
     * {@code section_schema} 的 {@code sort} 交叉（子节越过了下一个主干节）
     *
     * <p>🔴 取值来自 {@code QlzgSectionSchema#sortViolations()}。
     * 它<b>不是</b>占位符问题，但必须在同一个时刻报出来：
     * 「扁平按 sort 升序就是文档顺序」这个前提一旦破了，
     * 渲染出来的报告会把「市场比较法」排在「实地查勘」<b>之后</b>，
     * 而<b>没有任何一处会报错</b>
     */
    SECTION_SORT_VIOLATION("SECTION_SORT_VIOLATION", "章节树的 sort 顺序交叉"),

    // ==================== 闸 B ③ 渲染预演 ====================

    /**
     * 用样例数据<b>真渲染</b>那一次失败了
     *
     * <p>🔴 最常见的原因是符号喂错了数据类型（往 {@code {{#case_table}}} 里塞了一个字符串），
     * poi-tl 抛 {@code RenderException} 包着 {@code ClassCastException}。
     * 它<b>不经过</b> {@code ValidErrorHandler}，所以换 handler 既抓不到也压不住
     */
    RENDER_FAILED("RENDER_FAILED", "样例渲染失败"),

    /**
     * 渲染产物里<b>残留</b>着占位符
     *
     * <p>🔴 这是<b>唯一</b>能抓住「静态两道都过了、渲染出来还是不对」那一批的一道，
     * 也是 §11.17.3 第 ③ 条把「真渲染预览」列为<b>校验手段</b>而不只是体验的原因。
     * 🔴 按<b>出现次数</b>记而不是去重：一个残留在四十页里印了 12 次，
     * 就是 12 处要改，去重会把它报成一处
     */
    RENDER_RESIDUAL("RENDER_RESIDUAL", "渲染产物里残留着占位符"),

    // ==================== 发布时记下的非阻断事实 ====================

    /**
     * 模板声明了一个<b>预留到 I30</b> 的签章位（公章 / 签名 / 骑缝章）
     *
     * <p>🔴 这一类<b>永远不阻断</b>，而它必须<b>写进明细</b>，理由是 D15 第 ⑥ 条：
     * 「设了公章位但 {@code sign} 模块未装 → 发布不报错，导出时该位留空并在导出日志里明示
     * 『公章位已预留，签章功能在 I30』」。
     * 只打一条日志的话，那句明示<b>活不过这次发布</b> ——
     * 而 {@code placeholder_closure_detail} 随版本行冻结、随归档活 30 年（§11.17.8）。
     * 2056 年翻档案的人看见一份没有公章的报告，要能回答「当年就知道这里会有一个章吗」，
     * 答案是「知道，这一行记着」。
     *
     * <p>🔴 名字取自 {@code QlzgTemplateModelKeys#reservedUntilSignIteration()}，
     * 不在这里再抄一份清单：抄两份的话，I30 落地时改掉一处、忘掉另一处，
     * 表现是「签章功能已经上了，而发布还在记『预留到 I30』」—— 一句永远不会自己消失的谎话
     */
    SEAL_RESERVED("SEAL_RESERVED", "签章位已预留，签章功能在 I30"),
    ;

    private final String type;
    private final String description;

    public static QlzgClosureFindingTypeEnum of(String type) {
        for (QlzgClosureFindingTypeEnum item : values()) {
            if (item.type.equals(type)) {
                return item;
            }
        }
        return null;
    }

}
