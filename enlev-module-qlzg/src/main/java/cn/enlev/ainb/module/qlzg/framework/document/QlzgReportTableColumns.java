package cn.enlev.ainb.module.qlzg.framework.document;

import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;

import java.util.ArrayList;
import java.util.List;

/**
 * 全部结构件表格的<b>形状</b>（列集 + 固定行标签）—— 样例渲染与正式渲染<b>共用的唯一来源</b>
 *
 * <h3>🔴 为什么要有这个类：它兑现的是一句写在别处的承诺</h3>
 * {@code QlzgSampleRenderModel#sampleTable} 的注释原本写着
 * 「I4-d 改列集时，这里的样例要跟着改，两边列数差太多就是缺陷」——
 * 那是一句<b>靠人记得</b>的约定，而它的失效方式是静默的：
 * 预览里那张表 6 列、放得下，评估师据此判断「这版式能用」并发布；
 * 导出时真表 9 列，右侧三列挤出页边距被 Word 截掉，
 * 而渲染、闸 B、出稿<b>三处都不报错</b>（poi-tl 只管把数据塞进表格，
 * 表格放不放得下是 Word 的排版结果，不在任何一道检查里）。
 * 把列集提到这里，两边读同一份常量，那句约定就不需要任何人记得了。
 *
 * <h3>🔴 列名里的单位是<b>写死</b>的，与 {@code QlzgReportValueFormatter} 的口径相反</h3>
 * 取值格式化那一条契约说「除 {@code %} 外单位由模板携带」，指的是
 * {@code param_schema} 驱动的<b>标量</b>字段：标签由 {@code QlzgPlatformTemplateFactory#labelOf}
 * 拼，单位就在那儿。表格<b>没有</b>标签这一层，列名就是它唯一的单位载体，
 * 所以这里连单位一起写死（{@code 建筑面积(㎡)}、{@code 成交单价(元/㎡)}）。
 * 🔴 两边不矛盾，判据是「这一格有没有配套的标签」：
 * 有标签的，单位归标签；没标签的，单位归列名。
 *
 * <h3>🔴 用 {@code List} 而不是 {@code String[]} 暴露</h3>
 * {@code public static final String[]} 是<b>可写的</b>（数组内容不受 final 保护），
 * 一个测试或一段初始化代码改掉 {@code CASE_COLUMNS[0]}，
 * 之后<b>全部</b>渲染与预览都跟着变，而没有任何一处报错。
 * {@code List.of} 是不可变的。调用方要数组时自己 {@code toArray}。
 *
 * <h3>🔴 14 张表里有 5 张的列数<b>取决于案例个数</b>，于是「预览列数 == 导出列数」这条
 * 不变式要说清楚它到底等于什么</h3>
 * {@code case_main_table} / {@code factor_compare_table} / {@code benchmark_price_table} /
 * {@code weighted_price_table} 都是「一案例一列」（因素比较表是「一案例<b>两</b>列」：取值 + 系数），
 * 列数不可能是一个常量。所以本类给的是 {@link #columnsOf(String, int)} 这个<b>函数</b>，
 * 预览传 {@code SAMPLE_CASE_COUNT = 3}，正式渲染传<b>终选案例数</b>。
 * <p>🔴 于是那条不变式的准确表述是「预览列数 == <b>3 个案例时</b>的导出列数」，
 * 而偏离只有一个方向是安全的：
 * <ul>
 * <li>终选 <b>2</b> 个案例 → 导出比预览<b>窄</b> → 预览放得下就一定放得下 ✅</li>
 * <li>终选 <b>4</b> 个以上 → 导出比预览<b>宽</b> → 预览放得下<b>不代表</b>导出放得下 ⚠️</li>
 * </ul>
 * 取 3 而不是取一个更大的数，是因为 GB/T 50291 要求可比实例<b>不少于 3 个</b>，
 * 参照件与 {@code 住宅测算表.xlsx} 都是 3 个，而预览要回答的是「<b>典型</b>形状放不放得下」。
 * 🔴 若哪天要支持 4 个以上案例，改这里<b>一个</b>常量即可（预览会变宽、不会变窄），
 * 但<b>不要</b>改成「预览按实际案例数」—— 预览发生在测算之前，那时候还不知道终选几个。
 *
 * <h3>🔴 参照件里 5 张表用了<b>纵向合并</b>，本仓一律<b>摊平</b>，逐张记在这里</h3>
 * 既有纪律禁纵向合并（Word 跨页会把合并单元格拆开，第二页上那一格是空的，
 * 而读到那一页的人看不出这几行属于哪一组）。参照件用它的地方有五处，摊平方式各不同：
 * <ul>
 * <li>{@code case_main_table}：参照件左侧有一列纵向合并的「基本情况」分组
 *     （{@code tech.txt:526-543}）→ <b>去掉那一列</b>，22 个行标签本身就说明了分组。</li>
 * <li>{@code benchmark_price_table}：参照件左侧有「资产状况调整」纵向合并三行
 *     （{@code tech.txt:613-618}）→ 同上，去掉那一列。</li>
 * <li>{@code building_physical_table}：参照件是<b>六列</b>的「标签|值|标签|值|标签|值」网格
 *     （{@code tech.txt:87-115}），且「装修状况」纵向合并 12 行、「其他：单元门禁」还占了
 *     半格 → 摊平成<b>两列 23 行</b>。🔴 这是一处<b>明显的版式偏离</b>：六列网格是省纸的排法，
 *     两列是可读的排法，而参照件那份网格在 {@code .doc → 文本}的提取里<b>已经错位</b>
 *     （{@code tech.txt:101} 那一行多出半格），照它复刻等于照一份损坏的副本排版。</li>
 * <li>{@code location_desc_table}：参照件左侧有「位置 / 商服及同类小区 / 交通条件」三组
 *     纵向合并（{@code tech.txt:165-190}）→ 去掉那一列，11 个行标签<b>按参照件的组序</b>排列，
 *     分组信息还在顺序里。</li>
 * <li>{@code subject_result_table}：见它自己那一段。</li>
 * </ul>
 * ⚠️ <b>横向</b>合并不在禁令里（一行不会被跨页拆开），参照件里 {@code weighted_price_table}
 * 的末行用到它（评估单价横跨三列），本仓<b>也没做</b> ——
 * 理由写在 {@link #WEIGHTED_PRICE_ROWS} 上。
 *
 * <h3>🔴 {@link #columnsOf} 对词表外的表名返回 {@code null}，<b>不是</b>抛异常</h3>
 * 机构可以在自己的 Word 里写一个平台不认识的 {@code {{#我的表}}}。那种模板<b>过不了闸 B</b>
 * （第 ② 道报 {@code UNKNOWN_FIELD}、blocking），但<b>预览发生在闸 B 之前</b> ——
 * 若这里抛异常，评估师点「预览」看到的是一句栈，而不是「渲染出来长这样 + 一条待修清单」。
 * 所以调用方（{@code QlzgSampleRenderModel#sampleTable}）拿到 {@code null} 时退回一张
 * 通用样例表，让预览照常出图。
 * <p>🔴 但那条退路<b>只对词表外的名字开放</b>：{@link QlzgTemplateModelKeys#TABLE_KEYS} 里的
 * 14 个键<b>每一个</b>都必须在这里有形状，否则它就落进同一条退路、拿到一张 3 列的通用表 ——
 * 那正是本类要消灭的静默失效。这条全覆盖不变式由
 * {@code QlzgReportTableColumnsTest#everyTableKeyHasAShape} 机器化，不靠人记得。
 *
 * @author 走进新时代
 */
public final class QlzgReportTableColumns {

    /** 案例对比类表格的第一列。参照件逐字用的就是「项目」（{@code tech.txt:525 / 609 / 627}） */
    private static final String COL_ITEM = "项目";

    /** 因素比较表的第一列 */
    private static final String COL_FACTOR = "因素";

    /** 因素比较表里估价对象自己那两列（参照件的第五列叫「估价对象」，{@code tech.txt:558}） */
    private static final String COL_SUBJECT_VALUE = "估价对象取值";
    private static final String COL_SUBJECT_COEFFICIENT = "估价对象系数";

    /**
     * 案例对比表 {@code {{#case_table}}} 的列
     *
     * <p>🔴 「修正后单价」取自<b>引擎冻结的</b> {@code output_snapshot.steps[]}
     * 里 {@code code = "case_<案例编号>"} 那一步的 {@code output}，
     * <b>不是</b>在这里重算一遍修正链 —— 重算就是市场比较法的第二份实现，
     * 而两份实现漂开的表现是「报告正文里的修正后单价与计算成果表 Excel 里的那一格
     * 差一位小数」，两边都好好的、谁也看不出矛盾（与
     * {@code QlzgCalcSheetExporter} 里「数值一律取冻结口径」是同一条纪律）。
     *
     * <p>🔴 案例编号就是 {@code qlzg_case.id}，与 {@code QlzgCaseMatchDO#caseId}
     * 的注释、{@code QlzgCalcSheetExporter} 的案例 sheet 同一个口径。
     * {@code qlzg_case} <b>没有</b>一个给人看的业务编号列，
     * 所以纸面上印的是主键 —— 那不好看，但它是唯一能让人回到案例行的东西。
     *
     * <p>🔴 这张表是<b>一案例一行</b>，而 {@link #CASE_MAIN_ROWS} 那张是<b>一案例一列</b>。
     * 两张表都在报告里，方向相反，不要合并也不要互相复用构造器
     */
    public static final List<String> CASE_COLUMNS = List.of(
            "案例编号", "坐落", "成交日期", "建筑面积(㎡)", "成交单价(元/㎡)", "修正后单价(元/㎡)");

    /**
     * 测算过程表 {@code {{#calc_table}}} 的列
     *
     * <p>🔴 一行 = 引擎的一步（{@code output_snapshot.steps[]} 的一个元素）：
     * 「参数」取 {@code label}、「取值」取 {@code output}、「说明」取 {@code formula_text}。
     * 三个键都在冻结快照里，所以这张表<b>可以</b>在 30 年后重渲染出来 ——
     * 这正是 §11.17.8 要求 {@code section_schema_snapshot} 与 {@code file_id}
     * 一起归档的同一个理由。
     */
    public static final List<String> CALC_COLUMNS = List.of(
            "测算方法", "参数", "取值", "说明");

    /**
     * 估价方法适用性分析表的列（参照件 {@code tech.txt:470} / {@code result.txt:521}
     * 两份逐字相同，是 14 张表里<b>唯一</b>一处两份参照件的表头完全一致的）
     *
     * <p>🔴 行<b>不是</b>由数据决定的：四种方法<b>一律出一行</b>（含不适用的），
     * 顺序由 {@link #METHOD_APPLICABILITY_ORDER} 定，理由写在
     * {@link QlzgTemplateModelKeys#TABLE_METHOD_APPLICABILITY} 上
     */
    public static final List<String> METHOD_APPLICABILITY_COLUMNS = List.of(
            "估价方法", "理论上是否适用", "客观上是否适用", "选取/不选取的理由");

    /**
     * 估价方法适用性分析表的<b>行序</b>：市场比较法 / 收益法 / 假设开发法 / 成本法
     *
     * <p>🔴 这个顺序<b>不是</b> {@link QlzgValuationMethodEnum} 的声明顺序 ——
     * 那份枚举里是 MARKET_COMPARISON / INCOME_APPROACH / <b>COST / HYPOTHETICAL_DEVELOPMENT</b>，
     * 后两个是反的。这里按<b>参照件</b>（{@code tech.txt:470} 与 {@code result.txt:521}
     * 两份逐字相同）排，也就是「先说为什么选它、再说为什么不用它、最后两个都不用的排一起」：
     * 比较法（本次采用）→ 收益法（理论可用、客观不用）→ 假设开发法（前提不成立）→ 成本法（取不到指标）。
     *
     * <h3>🔴 为什么必须在这里定，而不是让两个消费方各自 {@code values()} 遍历</h3>
     * 这张表有<b>两个</b>产出方：{@code QlzgSampleRenderModel}（模板设计器的预览字节，
     * 存进 {@code qlzg_template_version.sample_render_file_id}）与正式成文的装配器。
     * 而<b>预览 == 终稿</b>是本仓一条已经写进多处的不变式
     * （列集提到本类、{@code Delivery} 枚举、{@code requiredSignOf} 由 {@code TABLE_KEYS} 派生，
     * 都是为它做的）。
     * <p>行序分岔的失效形状是<b>纯视觉的</b>：两张表各自看都完全正常
     * （四行、四列、每行都有理由），只有把预览与终稿并排摊开才发现
     * 成本法与假设开发法换了位置。而评估师据预览判断的正是「这一版式能不能用」。
     * <p>🔴 所以 {@code QlzgSampleRenderModel} 的样例<b>遍历这份清单</b>，
     * 装配器也遍历它 —— 顺序只有<b>一个</b>来源。
     *
     * <p>🔴 刻意<b>不含</b> {@code REPLACEMENT_COST} / {@code INTANGIBLE_COST} 等其余取值：
     * {@link QlzgValuationMethodEnum} 有 28 个值，而这张表要的是「本次评估<b>考虑过</b>的
     * 房地产估价方法」。MVP 只有四个方法有测算实现（枚举的第三个构造参数<b>不是</b>
     * 「已实现」标志，四个 MVP 方法那一列一律是 {@code false}，含义是「属房地产」），
     * 于是这张表的行集与「四种方法一律出一行」这条既有契约<b>恰好是同一份清单</b>。
     * 加方法时要同时改这里与 {@code QlzgReportTableBuilder#methodApplicabilityTable} 的断言。
     */
    public static final List<QlzgValuationMethodEnum> METHOD_APPLICABILITY_ORDER = List.of(
            QlzgValuationMethodEnum.MARKET_COMPARISON,
            QlzgValuationMethodEnum.INCOME_APPROACH,
            QlzgValuationMethodEnum.HYPOTHETICAL_DEVELOPMENT,
            QlzgValuationMethodEnum.COST);

    /**
     * 估价师签名表的列（参照件 {@code result.txt:613}）
     *
     * <p>🔴 参照件在这一行上写的是「姓&nbsp;名」「签&nbsp;名」（中间塞了空格做视觉对齐），
     * 本仓<b>不塞</b>：Word 的表格列宽由内容决定，塞空格是让文本去干排版该干的事，
     * 而一旦有人改了列宽，那些空格就变成了看得见的错位。
     * <p>🔴 「签名」那一列<b>永远是空的</b>（手签，签章功能在 I30），
     * 但仍要占一列 —— 去掉它的话，打印出来的报告没有留给估价师签字的地方，
     * 而《房地产估价规范》要求签名<b>在报告上</b>
     */
    public static final List<String> APPRAISER_SIGN_COLUMNS = List.of(
            "姓名", "注册号", "签名", "签名日期");

    /**
     * 估价对象基本状况及评估结果一览表的列
     *
     * <p>🔴 <b>这张表是重新设计的，不是照参照件抄的</b>，三条理由：
     * <ol>
     * <li>参照件的形状需要<b>纵向合并</b>：房屋坐落 / 产权人 / 不动产权证书号这三项
     *     描述的是<b>标的</b>，对每一个价值项目都一样，所以参照件把它们竖向合并
     *     （{@code tech.txt:647-652}、{@code result.txt:48-52}）。纵向合并在本仓是禁的。</li>
     * <li>两份参照件的提取文本在这一处<b>都是坏的</b>：{@code result.txt:51} 那一行
     *     把「已抵押担保债权价值」挤进了产权人那一列，{@code tech.txt:653} 的抵押价值行
     *     少了两格。照着坏的副本复刻，得到的是坏的表。</li>
     * <li>摊平成横向的话是 <b>8 列</b>（价值项目 / 坐落 / 产权人 / 证书号 / 建筑面积 /
     *     分摊土地面积 / 单价 / 总价），竖版 A4 一定挤出页边距 ——
     *     而溢出<b>正是本类存在要防的那件事</b>。</li>
     * </ol>
     * ⇒ 改成与另外五张描述表同形的<b>两列竖表</b>：一属性一行，永不溢出、无需合并、
     * 且承载的信息一项不少（还多了参照件写在散文里的「评估总价大写」）。
     * ⚠️ 所以它<b>不再是一张「一览表」的形状</b>，而是一张清单 ——
     * 表题仍叫参照件那个名字（{@code 估价对象基本状况及评估结果一览表}），
     * 阶段 6 逐节对照时不要把这个形状差异当 BUG。
     */
    public static final List<String> SUBJECT_RESULT_COLUMNS = List.of(COL_ITEM, "内容");

    /** 建筑物实物状况表的列。🔴 参照件是六列网格，摊平理由见类注释那一段 */
    public static final List<String> BUILDING_PHYSICAL_COLUMNS = List.of(COL_ITEM, "建筑物实物状况");

    /** 土地实物状况表的列（参照件 {@code tech.txt:59} 起，无表头行，这两列是本仓补的） */
    public static final List<String> LAND_PHYSICAL_COLUMNS = List.of(COL_ITEM, "土地实物状况");

    /** 房屋登记状况表的列（参照件 {@code tech.txt:127} 起，无表头行） */
    public static final List<String> HOUSE_REGISTER_COLUMNS = List.of(COL_ITEM, "房屋登记状况");

    /**
     * 权益状况表的列
     *
     * <p>🔴 这一张的表头是<b>参照件自带的</b>（{@code result.txt:322} 逐字就是
     * 「项目 | 权益状况」），不是本仓补的 —— 14 张表里只有它、
     * {@link #METHOD_APPLICABILITY_COLUMNS}、{@link #APPRAISER_SIGN_COLUMNS}
     * 与三张案例对比表有参照件表头可依
     */
    public static final List<String> EQUITY_COLUMNS = List.of(COL_ITEM, "权益状况");

    /** 区位状况描述表的列。🔴 参照件是「分组|项目|内容」三列，摊平理由见类注释那一段 */
    public static final List<String> LOCATION_DESC_COLUMNS = List.of(COL_ITEM, "区位状况");

    /**
     * 可比实例主要情况表的<b>行标签</b>（参照件 {@code tech.txt:526-552}）
     *
     * <p>🔴 参照件有 <b>24</b> 行，本仓只取 <b>22</b> 行：少的两行是
     * 「可比实例位置图」（{@code tech.txt:531}）与「可比实例外观」（{@code :532}）——
     * 那两格在参照件里装的是<b>照片</b>，而本类的契约是 {@code String[][]}（纯文本），
     * 塞不进去。留着它们的后果是纸上永久多两行空格子，
     * 而客户读到空格子的第一反应是「这份报告没做完」。
     * <p>🔴 案例照片属于<b>资料/附件</b>那条路（{@code qlzg_material}），不属于这张表；
     * 真要在纸上出图，走 {@code {{@survey_photo}}} 那类图片占位符，
     * 且要先有案例照片的存图通路 —— 那不在本次范围里。
     * <p>⚠️ 行标签里的括号一律用<b>半角</b>（{@code 建筑面积(㎡)}），
     * 与 {@link #CASE_COLUMNS} 一致；参照件用的是全角。
     * 两种都能读，但同一份报告里必须只有一种，而既有列集已经定了半角。
     */
    public static final List<String> CASE_MAIN_ROWS = List.of(
            "楼盘名称", "地址", "用途", "楼层", "建筑面积(㎡)", "户型", "建筑类型",
            "结构", "朝向", "室内装修", "建成年代", "土地性质", "权属情况",
            "成交总价(元)", "成交单价(元/㎡)", "成交日期",
            "交易方式", "付款方式", "融资条件", "交易税费负担", "交易目的", "信息来源");

    /**
     * 求取评估价格表的<b>行标签</b>（参照件 {@code tech.txt:628-630}，逐字照抄）
     *
     * <p>🔴 末行「估价对象评估单价(元/㎡)」在参照件里是<b>一个横跨三列的合并格</b>
     * （{@code tech.txt:630}：9845 后面没有别的格子）。本仓<b>不做</b>这个横向合并，
     * 而是把值写在<b>第一个</b>案例列、其余两列留空。
     * <p>为什么不做：本类与 {@code QlzgReportTableBuilder} 之间的契约是 {@code String[][]}，
     * 而 poi-tl 的合并要另外传一个 {@code MergeCellRule}。一旦真表带合并规则，
     * <b>样例表也必须带同一条规则</b>，否则「预览看到的形状 == 导出的形状」这条不变式
     * 就在这一张表上破了 —— 而它恰好是本类存在的理由。
     * 为一个格子的视觉效果去换掉整条不变式，不值。
     * <p>⚠️ 留空的两格在 Word 里读作「这一行只有一个值」，配上行标签不会有歧义。
     * 阶段 6 对照参照件时这一处会不一样，<b>不是 BUG</b>。
     */
    public static final List<String> WEIGHTED_PRICE_ROWS = List.of(
            "比准价格(元/㎡)", "根据相似程度分别取权数", "估价对象评估单价(元/㎡)");

    /**
     * 求取比准价格表的<b>首行</b>标签
     *
     * <p>🔴 这张表<b>不在</b> {@link #fixedRowLabelsOf} 的清单里（它返回空），因为中间那 5 行
     * 的标签来自<b>冻结快照</b>的 {@code steps[].label} —— 与 {@code calc_table} 印的是同一批标签，
     * 于是「测算过程表里那一步叫什么」与「比准价格表里那一行叫什么」不可能分岔。
     * 但首尾两行的标签是<b>固定的</b>，所以在这里声明，
     * 由 {@code QlzgReportTableBuilder#benchmarkPriceTable} 与
     * {@code QlzgSampleRenderModel#dataRows} 共读一份。
     */
    public static final String BENCHMARK_FIRST_ROW = "实例可比价格(元/㎡)";

    /**
     * 求取比准价格表的<b>末行</b>标签
     *
     * <p>⚠️ 它与 {@link #WEIGHTED_PRICE_ROWS} 的第 0 项<b>文本相同</b>（参照件里就是同一个词），
     * 但刻意<b>不共用</b>一个常量：那是两张不同的表（这张算每个实例修正后的单价，
     * 那张算三个实例加权后的标的单价），共用一个常量会让「改一张表的行名」静默改掉另一张
     */
    public static final String BENCHMARK_LAST_ROW = "比准价格(元/㎡)";

    /**
     * 土地实物状况表的<b>行标签</b>（参照件 {@code tech.txt:59-78}，7 行）
     *
     * <p>🔴 两份参照件这张表的行集<b>不同</b>：结果报告（{@code result.txt:377-394}）
     * 第三行叫「面积」而技术报告叫「使用权面积（㎡）」。取<b>技术报告</b>那一份，
     * 因为它点明了这个面积是<b>使用权</b>面积 —— 而参照件自己就在这个点上出过事：
     * {@code result.txt:383} 写「分摊土地使用权面积为8.39平方米」，
     * {@code :311} 又写「共用宗地面积161114.14平方米」，两个数差四个数量级，
     * 读者分不清哪一个是这一格该填的。列名写清楚就不需要读者去猜。
     */
    public static final List<String> LAND_PHYSICAL_ROWS = List.of(
            "估价对象", "四至", "使用权面积(㎡)", "形状", "规划及限制条件",
            "地形、地势、水文、土壤及工程地质", "开发程度");

    /**
     * 建筑物实物状况表的<b>行标签</b>（参照件 {@code tech.txt:87-115}，<b>23</b> 行）
     *
     * <p>🔴 参照件把 23 个属性排在一张<b>六列网格</b>里（一行三对「标签|值」），
     * 本仓摊平成 23 行两列，理由见类注释。摊平时做了两处<b>归并</b>：
     * <ul>
     * <li>参照件的「装修状况」是一个纵向合并的分组，下挂「公共通道装修」与「室内装修」
     *     两个子标签（{@code tech.txt:104 / 107}）→ 这里直接出两行，行标签就是那两个子标签。
     *     🔴 与 20 个新描述属性里的 {@code decoration_public_area} 一一对应。</li>
     * <li>参照件 {@code tech.txt:101} 那一行把「其他：单元门禁」塞进了第六列的半格里
     *     （提取文本在这一行<b>是错位的</b>）→ 这里出独立的一行「其他设施设备」，
     *     对应 {@code facility_other}。</li>
     * </ul>
     * <p>🔴 参照件<b>没有</b>「开间进深 / 内墙 / 顶棚 / 门窗 / 楼地面」这些独立行 ——
     * 它们全在 {@code tech.txt:107-114} 那<b>一个</b>「室内装修」格子里当散文写。
     * 所以这里<b>不要</b>为它们各加一行（原计划的未决项列错了，已在纠正 23 里更正）。
     */
    public static final List<String> BUILDING_PHYSICAL_ROWS = List.of(
            "建筑结构", "建成年代", "利用现状", "建筑成新率",
            "建筑类型", "所在楼层/总楼层", "楼房平面形状",
            "总单元数", "单元户数", "户型结构",
            "外墙", "朝向", "临街状况",
            "小区定位", "平面布置", "层高",
            "维护保养", "设施设备", "其他设施设备",
            "公共通道装修", "室内装修",
            "物业管理", "装修成新率");

    /**
     * 房屋登记状况表的<b>行标签</b>（参照件 {@code tech.txt:127-144} /
     * {@code result.txt:303-318}，两份<b>行集完全一致</b>，12 行）
     *
     * <p>🔴 逐字照《不动产权证书》的记载事项，<b>一行不多一行不少</b>：
     * 这张表的作用是让读者拿权证逐项核对，多一行就有一项对不上权证。
     * <p>🔴 「权利其他状况」是<b>一格散文</b> —— 参照件把分摊土地使用权面积、房屋结构、
     * 专有建筑面积、分摊建筑面积、总层数、所在层数、共有人及其证书号<b>全塞在这一格里</b>
     * （{@code tech.txt:138-143}）。所以<b>不要</b>为其中任何一项单开一行
     * （尤其是「分摊建筑面积 24.36」，它只在这格散文里出现，不是一个独立属性）。
     */
    public static final List<String> HOUSE_REGISTER_ROWS = List.of(
            "不动产权证书号", "权利人", "共有情况", "座落", "不动产单元号",
            "权利类型", "权利性质", "用途", "面积", "使用期限",
            "权利其他状况", "附记");

    /**
     * 权益状况表的<b>行标签</b>（参照件 {@code result.txt:323-336}，9 行）
     *
     * <p>🔴 参照件左侧还有「权属证明登记情况 / 其他权益情况」两个纵向合并的分组，
     * 摊平后去掉；9 个行标签<b>保持参照件的顺序</b>（前三个属权证登记、后六个属其他权益），
     * 分组信息仍在顺序里。
     * <p>🔴 这一张<b>只在结果报告里</b>。技术报告把同样的内容写成散文
     * （{@code tech.txt:147-156}），所以两处<b>不要合并成一个键</b>。
     * <p>⚠️ 参照件在这张表里有一处<b>真实缺陷</b>：{@code result.txt:327} 与 {@code :335-336}
     * 都把「单独所有、共同共有、按份共有」三个<b>互斥</b>选项一起印了出来
     * （模板占位符没择一）。这正是新规则 <b>R54</b> 要抓的形状 ——
     * 我们的表<b>照结构不照缺陷</b>：一格只印一个选项，择一由字段值决定。
     */
    public static final List<String> EQUITY_ROWS = List.of(
            "用途", "土地使用权", "共有情况",
            "用益物权", "担保物权", "租赁或占用情况",
            "拖欠税费情况", "查封等形式限制权利情况", "权属清晰情况");

    /**
     * 区位状况描述表的<b>行标签</b>（参照件 {@code tech.txt:165-203}，11 行）
     *
     * <p>🔴 顺序<b>就是</b>参照件左侧那三个纵向合并分组（位置 / 商服及同类小区 / 交通条件）
     * 的展开序，加上后面三个不带分组的行（城市基础设施状况 / 公共服务设施 / 周围环境和景观）。
     * 摊平掉分组列之后，顺序是<b>唯一</b>还留着分组信息的东西，所以<b>不要重排</b>。
     * <p>🔴 结果报告的区位状况<b>不用这张表</b>：{@code result.txt:346-365} 写的是
     * 六段散文（位置 / 交通 / 环境条件 / 区域繁华程度 / 基础设施条件 / 公用设施条件）。
     * 这一张只出现在技术报告里。
     */
    public static final List<String> LOCATION_DESC_ROWS = List.of(
            "坐落及方位", "与相关场所的距离", "商业繁华度", "住宅小区",
            "道路等级及路网条件", "公共交通及对内交通状况", "交通管制情况", "停车方便程度",
            "城市基础设施状况", "公共服务设施", "周围环境和景观");

    /**
     * 估价对象基本状况及评估结果一览表的<b>行标签</b>
     *
     * <p>🔴 这份清单是<b>本仓设计的</b>（参照件那张表的两份提取文本都是坏的，
     * 见 {@link #SUBJECT_RESULT_COLUMNS}），但<b>每一行都能在参照件里找到出处</b>：
     * 前七行是「基本状况」（坐落 / 产权人 / 证书号见 {@code result.txt:48-49} 的表头，
     * 建筑面积与分摊土地面积见 {@code result.txt:579}、价值时点见 {@code :584}、
     * 币种见 {@code tech.txt:646} 的「币种:人民币」），
     * 后六行是「评估结果」（四个价值项目见 {@code result.txt:51-53} 与
     * {@code tech.txt:651-653}，单价见 {@code result.txt:585}，
     * 大写见 {@code tech.txt:642-643}）。
     * <p>🔴 顺序<b>刻意是「先状况后结果」</b>，与表题「基本状况<b>及</b>评估结果」一致。
     * <p>🔴 「已抵押担保债权价值」与「其他法定优先受偿款」两行<b>即使为 0 也要出</b>：
     * 抵押价值 = 假定无法定优先受偿权的市场价值 − 法定优先受偿款
     * （{@code result.txt:67-68} 那句公式），读者要能看见减数是 0 而不是看不见减数。
     * 参照件在这一点上做对了（{@code tech.txt:651-652} 两行都印了 0），照抄。
     */
    public static final List<String> SUBJECT_RESULT_ROWS = List.of(
            "房屋坐落", "产权人", "不动产权证书号",
            "建筑面积(㎡)", "分摊土地使用权面积(㎡)", "价值时点", "币种",
            "市场价值(万元)", "已抵押担保债权价值(万元)", "其他法定优先受偿款(万元)",
            "抵押价值(万元)", "评估单价(元/㎡)", "评估总价大写");

    private QlzgReportTableColumns() {
    }

    /**
     * 第 {@code index} 个案例在纸上的名字：实例A、实例B、实例C……
     *
     * <p>🔴 用「实例A/B/C」而不是「案例一/二/三」，因为<b>参照件的每一张表、
     * 以及脚本 42 的每一句话术都用前者</b>（{@code tech.txt:556}
     * 「实例A、B、C均为正常交易，故不必修正。」）。
     * 表格与正文用两套称呼的后果是读者要在脑子里做映射，而这映射不写在任何地方。
     *
     * <p>超过 26 个案例时回落成「实例27」这种数字形式 —— 参照件与规范都只要求 3 个，
     * 26 个以上不会发生，但回落必须<b>可读</b>而不是抛异常或印出 {@code 实例[}。
     */
    public static String caseLabel(int index) {
        if (index < 0) {
            return COL_ITEM;
        }
        return index < 26 ? "实例" + (char) ('A' + index) : "实例" + (index + 1);
    }

    /**
     * 「一案例一列」那四张表的列集：{@code 项目 | 实例A | 实例B | …}
     *
     * @param caseCount 终选案例数。{@code <= 0} 时返回<b>只有一列</b>的清单 ——
     *                  那是「这份报告没有终选案例」这个业务事实的形状，
     *                  与 {@code QlzgReportTableBuilder} 的「空数据给只有表头的表」是同一条纪律。
     *                  🔴 不要在这里兜成 3 列：兜了的话一张空表看起来是好的，
     *                  而评估师不会去做终选
     */
    public static List<String> caseCompareColumns(int caseCount) {
        List<String> columns = new ArrayList<>(Math.max(caseCount, 0) + 1);
        columns.add(COL_ITEM);
        for (int i = 0; i < caseCount; i++) {
            columns.add(caseLabel(i));
        }
        return List.copyOf(columns);
    }

    /**
     * 可比因素比较及修正表的列集：一案例<b>两</b>列（取值 + 系数），末尾再加估价对象自己两列
     *
     * <p>3 个案例时是 <b>9</b> 列：因素 | 实例A取值 | 实例A系数 | 实例B取值 | 实例B系数 |
     * 实例C取值 | 实例C系数 | 估价对象取值 | 估价对象系数。
     *
     * <p>🔴 「取值」与「系数」<b>必须并排</b>，不能把所有取值放一起、所有系数放一起：
     * 这张表是给评审看「凭什么这一项修正 2%」的，判据是<b>两个实例的取值差</b>与
     * <b>由此得出的系数</b>，两者隔了 53 行的话就没人能对着看。
     * <p>🔴 估价对象那两列<b>在末尾</b>而不是在开头（参照件 {@code tech.txt:558} 也在末尾）：
     * 修正的方向是「把实例调成标的的样子」，所以标的在右边是<b>结论</b>那一侧。
     */
    public static List<String> factorCompareColumns(int caseCount) {
        List<String> columns = new ArrayList<>(Math.max(caseCount, 0) * 2 + 3);
        columns.add(COL_FACTOR);
        for (int i = 0; i < caseCount; i++) {
            String label = caseLabel(i);
            columns.add(label + "取值");
            columns.add(label + "系数");
        }
        columns.add(COL_SUBJECT_VALUE);
        columns.add(COL_SUBJECT_COEFFICIENT);
        return List.copyOf(columns);
    }

    /**
     * 这张表在 {@code caseCount} 个案例下的列集
     *
     * @param tableKey  {@link QlzgTemplateModelKeys#TABLE_KEYS} 里的一个键
     * @param caseCount 终选案例数，只对那五张案例对比表有意义，其余表<b>忽略</b>它
     * @return 列集；{@code tableKey} 不是本仓认识的表名时返回 {@code null}
     *         （🔴 不抛异常，理由见类注释最后一段）
     */
    public static List<String> columnsOf(String tableKey, int caseCount) {
        if (tableKey == null) {
            return null;
        }
        return switch (tableKey) {
            case QlzgTemplateModelKeys.TABLE_CASE -> CASE_COLUMNS;
            case QlzgTemplateModelKeys.TABLE_CALC -> CALC_COLUMNS;
            case QlzgTemplateModelKeys.TABLE_CASE_MAIN,
                 QlzgTemplateModelKeys.TABLE_BENCHMARK_PRICE,
                 QlzgTemplateModelKeys.TABLE_WEIGHTED_PRICE -> caseCompareColumns(caseCount);
            case QlzgTemplateModelKeys.TABLE_FACTOR_COMPARE -> factorCompareColumns(caseCount);
            case QlzgTemplateModelKeys.TABLE_METHOD_APPLICABILITY -> METHOD_APPLICABILITY_COLUMNS;
            case QlzgTemplateModelKeys.TABLE_SUBJECT_RESULT -> SUBJECT_RESULT_COLUMNS;
            case QlzgTemplateModelKeys.TABLE_APPRAISER_SIGN -> APPRAISER_SIGN_COLUMNS;
            case QlzgTemplateModelKeys.TABLE_BUILDING_PHYSICAL -> BUILDING_PHYSICAL_COLUMNS;
            case QlzgTemplateModelKeys.TABLE_LAND_PHYSICAL -> LAND_PHYSICAL_COLUMNS;
            case QlzgTemplateModelKeys.TABLE_HOUSE_REGISTER -> HOUSE_REGISTER_COLUMNS;
            case QlzgTemplateModelKeys.TABLE_EQUITY -> EQUITY_COLUMNS;
            case QlzgTemplateModelKeys.TABLE_LOCATION_DESC -> LOCATION_DESC_COLUMNS;
            default -> null;
        };
    }

    /**
     * 这张表的<b>固定行标签</b>；行不来自一份「标签 → 值」清单时返回<b>空清单</b>
     *
     * <p>🔴 14 张表分成三类，而这个分类<b>就是</b>本方法的存在理由：
     * <ul>
     * <li><b>8 张形状固定</b>（本方法返回非空）：行标签是<b>词表</b>，
     *     与数据无关，缺值就印 {@code 【缺值】}。样例渲染可以直接拿这些标签当第一列，
     *     于是预览里<b>看得见真实的行标签宽度</b> —— 而「标签列够不够宽」
     *     正是竖表最容易出的版式问题（「地形、地势、水文、土壤及工程地质」13 个字）。</li>
     * <li><b>5 张行由数据决定</b>（返回空）：{@code case_table}（一行一个案例）、
     *     {@code calc_table}（一行一个引擎步）、{@code factor_compare_table}
     *     （一行一个因素项，来自 {@code param_schema}）、{@code benchmark_price_table}
     *     （一行一个修正链步，来自<b>冻结快照</b>）、{@code appraiser_sign_table}
     *     （一行一个估价师）。</li>
     * <li>🔴 <b>1 张两头都不是</b>：{@code method_applicability_table}。它的<b>行集是词表</b>
     *     （{@link #METHOD_APPLICABILITY_ORDER}，四种方法一律出一行，与数据无关），
     *     但<b>格子不是</b>「一个标签对一个值」—— 一行要合四处来源
     *     （方法名来自枚举、两个「是否适用」来自一个 {@code ENUM} 报告字段、理由来自另一个
     *     {@code STRING} 报告字段）。所以它走 {@code QlzgReportTableBuilder#methodApplicabilityTable}
     *     而不是 {@code labelTable}，本方法对它返回空清单。
     *     ⚠️ 把它归进上面那两类都会错：归进「形状固定」会让 {@code labelTable} 拿到一份
     *     两列清单而这张表是<b>四列</b>（{@code IllegalArgumentException("不是两列竖表")}）；
     *     归进「行由数据决定」会让下一个人以为<b>没跑过的方法不用出行</b> ——
     *     而 GB/T 50291 要求<b>不选用的方法也要说明理由</b>，参照件的成本法与假设开发法
     *     各写了 4～5 行。</li>
     * </ul>
     * <p>🔴 {@code benchmark_price_table} 的中间五行<b>刻意不写死在这里</b>，
     * 而是取冻结快照 {@code output_snapshot.steps[]} 的 {@code label}：
     * 那份 label 同时也是 {@code calc_table} 印的东西，两处同源才不会分岔。
     * ⚠️ 顺带记一处<b>已知不一致</b>：{@code MarketComparisonMethod.CHAIN} 的标签是
     * 「交易情况修正 / 市场状况修正 / 区位修正 / 实物修正 / 权益修正」，
     * 而参照件的小表标题是「交易情况<b>修正</b> / 市场状况<b>调整</b> / 权益状况<b>调整</b> /
     * 区位状况<b>调整</b> / 实物状况<b>调整</b>」—— 用词不同、<b>顺序也不同</b>
     * （参照件把权益放在区位之前）。本仓一律按 {@code CHAIN} 的顺序与用词，
     * 因为那张表要描述的是<b>实际施加的算式</b>，而算式的顺序是
     * {@code chain_step 1..5}（脚本 06），改它就是改计算口径。
     * 阶段 6 对照时这一处顺序会不一样，<b>不是 BUG</b>。
     */
    public static List<String> fixedRowLabelsOf(String tableKey) {
        if (tableKey == null) {
            return List.of();
        }
        return switch (tableKey) {
            case QlzgTemplateModelKeys.TABLE_CASE_MAIN -> CASE_MAIN_ROWS;
            case QlzgTemplateModelKeys.TABLE_WEIGHTED_PRICE -> WEIGHTED_PRICE_ROWS;
            case QlzgTemplateModelKeys.TABLE_LAND_PHYSICAL -> LAND_PHYSICAL_ROWS;
            case QlzgTemplateModelKeys.TABLE_BUILDING_PHYSICAL -> BUILDING_PHYSICAL_ROWS;
            case QlzgTemplateModelKeys.TABLE_HOUSE_REGISTER -> HOUSE_REGISTER_ROWS;
            case QlzgTemplateModelKeys.TABLE_EQUITY -> EQUITY_ROWS;
            case QlzgTemplateModelKeys.TABLE_LOCATION_DESC -> LOCATION_DESC_ROWS;
            case QlzgTemplateModelKeys.TABLE_SUBJECT_RESULT -> SUBJECT_RESULT_ROWS;
            default -> List.of();
        };
    }

}
