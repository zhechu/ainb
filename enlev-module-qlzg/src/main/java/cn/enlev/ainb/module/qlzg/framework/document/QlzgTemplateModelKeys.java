package cn.enlev.ainb.module.qlzg.framework.document;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 渲染模型里<b>非字段</b>键的词表 —— 也就是「不是 {@code field_key}、但模板里可以写」的那些名字
 *
 * <h3>🔴 为什么要有这张表</h3>
 * 闸 B 的第 ② 道（反向）要判「模板里每个占位符都映射到了一个 {@code field_key}」。
 * 但 {@code {{?sections}}} / {@code {{#case_table}}} / {@code {{@seal_image}}} 这三类
 * <b>本来就不是</b> {@code field_key}：它们是平台提供的<b>结构件</b>，
 * 数据由成文引擎按报告内容组装，不走 {@code qlzg_report_field}。
 * 没有这张表的话，凡是用了区块对、表格或公章位的模板<b>一律判成 UNKNOWN_FIELD</b>，
 * 于是「永远发布不了」—— 而 V5 §11.17.2 明写这四种语法都要支持。
 *
 * <h3>🔴 键名不是本仓发明的，逐个对得上 V5 §11.17.2 那张表 —— <b>表格那一行除外</b></h3>
 * <ul>
 * <li>区块对「章节循环、特别事项多条」→ {@code sections} / {@code special_items}</li>
 * <li>表格「案例对比表、测算过程表」→ {@code case_table} / {@code calc_table}</li>
 * <li>图片「公章、签名、区位图、查勘照片」→ {@code seal_image} / {@code sign_image} /
 *     {@code qifeng_image} / {@code location_map} / {@code survey_photo}</li>
 * </ul>
 * 🔴 查勘照片是<b>单张</b>一个 {@code @}；多张走区块对套图片，不要指望一个键渲出一组图。
 *
 * <p>🔴 <b>表格键有 14 个，其中 12 个来自参照件而不是 §11.17.2。</b>
 * §11.17.2 给的是「表格」这一个<b>语法类别</b>加两个<b>示例</b>键名，
 * 它没有、也不可能列全一份法定报告要几张表 —— 那取决于交付物长什么样。
 * 照 §11.17.2 只做两张表的后果是具体的：参照件（{@code C:\tmp\tech.txt}）里
 * 「可比实例主要情况表」「可比因素比较及修正表」「求取比准价格表」「求取评估价格表」
 * 「估价方法适用性分析表」「建筑物 / 土地实物状况表」「房屋登记状况表」「权益状况表」
 * 「区位状况描述表」「估价对象基本状况及评估结果一览表」「注册房地产估价师签名表」
 * 这 12 张在纸上<b>压根不存在</b>，而模板发布成功、闸 B 三查全绿、Word 照排 ——
 * <b>少一张表不报错</b，只有拿参照件逐节对照时才看得见。
 * 所以判「要不要一个键」的依据是<b>参照件里有没有这张表</b>，不是「§11.17.2 列没列它」。
 *
 * <h3>🔴 图片类在 I30 之前一律<b>不给数据</b>，这是刻意的</h3>
 * 签章（签名图 / 公章图 / 骑缝章）排在 I30，不在 MVP。不给数据的结果是 poi-tl 的
 * {@code ClearHandler} 把它<b>清空</b>：预览里留白、正式渲染里也留白，<b>两边一模一样</b>。
 * 这正是 D15⑥ 要的形状 —— 「模板声明了公章位、发布不许报错、导出留空并记录
 * 『公章位已预留，签章功能在 I30』」。
 * 🔴 所以<b>不要</b>为了让预览好看而塞一张假公章图：那会让评估师以为签章已经做了，
 * 而定稿导出时它又消失了。
 *
 * <h3>⚠️ 已知的一处放宽：区块<b>项</b>的键被扁平并进了词表</h3>
 * {@code {{?sections}}} 里面的 {@code {{section_title}}} 不是顶层键，
 * 它是循环项的属性（poi-tl 拿循环项当上下文求值）。精确的做法是记住每个占位符
 * 落在哪个区块里，只在区块内允许项键 —— 本仓<b>没做</b>，而是把项键直接并进了
 * {@link #structuralNames()}。代价是：把 {@code {{section_title}}} 写在区块<b>外面</b>
 * 也能过闸 B，渲染时被清空、纸上留一块空白，而闸 B 的三道<b>都发现不了</b>
 * （留白不是残留，见 {@link QlzgDocxRenderer}）。
 *
 * <p>🔴 为什么现在不做精确作用域：I4 交付的两份平台公共模板由
 * {@code QlzgPlatformTemplateFactory} 从 {@code section_schema} 生成，<b>不含区块对</b>；
 * 而设计器右侧是「点一下插入」的字段树，评估师不会手打一个项键到区块外面。
 * 等真有机构模板用了区块对、并且出现了一次误插，再把作用域补进
 * {@link QlzgPlaceholderScanner}（它的 {@code occurrences()} 已经是文档顺序，
 * 按 {@code ?} 入栈、{@code /} 出栈就能还原）。
 *
 * @author 走进新时代
 */
public final class QlzgTemplateModelKeys {

    /** 区块对：章节循环 */
    public static final String BLOCK_SECTIONS = "sections";

    /** 区块对：特别事项多条（披露段那种条数不定的清单） */
    public static final String BLOCK_SPECIAL_ITEMS = "special_items";

    /** 表格：案例对比表（数据来自 {@code qlzg_case_match}）。一案例一行 */
    public static final String TABLE_CASE = "case_table";

    /** 表格：测算过程表（数据来自 {@code qlzg_calc_result}） */
    public static final String TABLE_CALC = "calc_table";

    /**
     * 表格：可比实例主要情况表（参照件 {@code tech.txt:524} 那张表题）
     *
     * <p>🔴 形状是「一因素一行、三案例三列」的<b>转置</b>，与 {@link #TABLE_CASE}
     * （一案例一行）方向<b>相反</b>，所以它<b>不能</b>复用那张表的构造器 ——
     * 参照件要的是「三个实例的每一项属性并排比」，评估师据此判断实例可不可比。
     *
     * <p>🔴 行数是 <b>22</b>，参照件那张表是 <b>24</b> 行（{@code tech.txt:526-552}）：
     * 少的两行是「可比实例位置图」与「可比实例外观」，它们在参照件里装的是<b>照片</b>。
     * 表格构造器的契约是 {@code String[][]}（纯文本），塞不进去；
     * 留着它们的后果是纸上永久多两行空格子，而客户读到空格子的第一反应是
     * 「这份报告没做完」。逐行清单见 {@code QlzgReportTableColumns#CASE_MAIN_ROWS}
     */
    public static final String TABLE_CASE_MAIN = "case_main_table";

    /**
     * 表格：可比因素比较及修正表（参照件 <b>5 张</b>：{@code tech.txt:557 / 566 / 575 /
     * 590 / 600} 分别是交易情况修正 / 市场状况调整 / 权益状况调整 / 区位状况调整 /
     * 实物状况调整的表题行）
     *
     * <p>数据来自 {@code qlzg_case_adjustment}（逐案系数）+ {@code qlzg_subject.attrs}。
     * 🔴 这一张是<b>因素级修正模型在纸上的主要交付物</b>：53 行因素 ×
     * （3 案例的取值与系数 + 对象自身的取值与系数）+ 分组小标题行 + 5 个类别合计行
     *
     * <p>⚠️ 参照件把这张表<b>拆成 5 张小表</b>，本仓刻意合成<b>一张</b>：5 张意味着
     * 5 个模型键、5 组列定义、5 次「预览列数 == 导出列数」的不变式维护，
     * 而内容是同一份 {@code qlzg_case_adjustment} 按 {@code factor_group} 分组。
     * 🔴 这是一处<b>刻意偏离</b>，对照参照件时不要当 BUG 去「修」
     */
    public static final String TABLE_FACTOR_COMPARE = "factor_compare_table";

    /**
     * 表格：求取比准价格表（参照件 {@code tech.txt:609} 那个表头，4 列<b>无</b>估价对象列）
     *
     * <p>🔴 单元格是<b>文本</b> {@code 100/103} 而不是数值 {@code 0.9709} ——
     * 与参照件一致，也顺带化解「快照里存的是 0.9709、纸上要写 103」这个双数字问题
     */
    public static final String TABLE_BENCHMARK_PRICE = "benchmark_price_table";

    /**
     * 表格：求取评估价格表（参照件 {@code tech.txt:627} 那个表头）
     *
     * <p>三个实例按权数加权出标的单价（参照件是 1/3 ×3 → 9845 元/㎡）。
     * 🔴 它与 {@link #TABLE_BENCHMARK_PRICE} <b>不是同一张表</b>：
     * 那张算的是<b>每个实例</b>修正后的单价，这张算的是三个实例<b>加权后</b>的标的单价。
     * 🔴 这一张的末行在参照件里是一个<b>横跨三列的横向合并格</b>（{@code tech.txt:630}
     * 「估价对象评估单价」= 9845，后面没有别的格子）。本仓<b>没做</b>这个合并：
     * 值是写在<b>第一个</b>案例列、其余两列留空。
     * <p>🔴 理由不是「横向合并被禁」（既有纪律禁的是<b>纵向</b>合并 —— Word 跨页会把
     * 合并单元格拆开，而横向合并的一行不会被拆；{@link #TABLE_SUBJECT_RESULT} 在参照件里
     * 用的正是纵向合并，那一张因此被重新设计成竖表）。真正的理由是它<b>会破一条更重要的不变式</b>：
     * 表格构造器与样例模型之间的契约是 {@code String[][]}，而 poi-tl 的合并要另外传
     * {@code MergeCellRule}；真表一旦带合并规则，<b>样例表也必须带同一条规则</b>，
     * 否则「预览看到的形状 == 导出的形状」就只在这一张表上破了 ——
     * 而那条不变式正是 {@code QlzgReportTableColumns} 整个类存在的理由。
     * 为一个格子的视觉效果换掉它，不值。详见 {@code QlzgReportTableColumns#WEIGHTED_PRICE_ROWS}
     */
    public static final String TABLE_WEIGHTED_PRICE = "weighted_price_table";

    /**
     * 表格：估价方法适用性分析表（参照件 {@code tech.txt:470} / {@code result.txt:521}
     * 两处都有，列是「估价方法 | 理论上是否适用 | 客观上是否适用 | 选取/不选取的理由」）
     *
     * <p>🔴 四种方法<b>一律出一行</b>，包括「不适用」的那几种 ——
     * 参照件里成本法与假设开发法两行的理由各写了 4-5 行字。
     * 只印选中的那一种的话，读者看不出「为什么不用收益法」，
     * 而《房地产估价规范》要求说明<b>选用与不选用</b>的理由
     */
    public static final String TABLE_METHOD_APPLICABILITY = "method_applicability_table";

    /**
     * 表格：估价对象基本状况及评估结果一览表
     *
     * <p>🔴 参照件的结果报告里这张表<b>出现两次</b>：一次在致估价委托人函
     * （{@code result.txt:46} 的表题）里，一次在估价结果确定（{@code result.txt:587}）里；
     * 技术报告只在估价结果确定那里有一次（{@code tech.txt:645}）。
     * 同一个键渲两次是 poi-tl 的正常行为（同名占位符逐个替换），
     * 所以两处都写 {@code {{#subject_result_table}}} 即可，<b>不要</b>为函里那次另起一个键
     */
    public static final String TABLE_SUBJECT_RESULT = "subject_result_table";

    /**
     * 表格：估价师签名表（参照件 {@code result.txt:613} 那个表头：
     * 姓名 | 注册号 | 签名 | 签名日期，数据来自 {@code qlzg_org_appraiser}）
     *
     * <p>🔴 只出<b>表格与文字</b>。「签名」那一列在参照件里是<b>空白</b>的
     * （手签），本仓也留空 —— 签名图走 {@link #IMAGE_SIGN}，公章走 {@link #IMAGE_SEAL}，
     * 签章功能在 I30，在此之前它们被 {@code ClearHandler} 清空、预览与终稿一致
     */
    public static final String TABLE_APPRAISER_SIGN = "appraiser_sign_table";

    /**
     * 表格：建筑物实物状况表（参照件 {@code tech.txt:87-115}，<b>23</b> 行）
     *
     * <p>🔴 参照件把 23 个属性排在一张<b>六列网格</b>里（一行三对「标签|值」），
     * 本仓摊平成<b>两列 23 行</b> —— 与禁纵向合并同源（那张网格里「装修状况」纵向合并了 12 行，
     * 「其他：单元门禁」还占了半格，{@code tech.txt:101} 那一行的提取文本<b>是错位的</b>）。
     * 逐行清单见 {@code QlzgReportTableColumns#BUILDING_PHYSICAL_ROWS}
     */
    public static final String TABLE_BUILDING_PHYSICAL = "building_physical_table";

    /**
     * 表格：土地实物状况表（参照件 {@code tech.txt:59} / {@code result.txt:377} 起，7 行）
     *
     * <p>🔴 两份参照件这张表的第三行<b>措辞不同</b>：技术报告叫「使用权面积（㎡）」
     * （{@code tech.txt:59-78}），结果报告只叫「面积」（{@code result.txt:377-394}），
     * 其余六行逐字相同。取<b>技术报告</b>那一份，因为它点明了这个面积是<b>使用权</b>面积 ——
     * 而参照件自己就在这个点上出过事：{@code result.txt:383} 写
     * 「分摊土地使用权面积为8.39平方米」，{@code :311} 又写「共用宗地面积161114.14平方米」，
     * 两个数差四个数量级，读者分不清哪一个是这一格该填的。措辞写清楚就不需要读者去猜
     */
    public static final String TABLE_LAND_PHYSICAL = "land_physical_table";

    /**
     * 表格：房屋登记状况表（参照件 {@code tech.txt:127} / {@code result.txt:303} 起，12 行）
     *
     * <p>🔴 逐字照《不动产权证书》的记载事项：不动产权证书号 / 权利人 / 共有情况 / 座落 /
     * 不动产单元号 / 权利类型 / 权利性质 / 用途 / 面积 / 使用期限 / 权利其他状况 / 附记。
     * 「权利其他状况」是<b>一格散文</b>（参照件把分摊土地面积、房屋结构、专有建筑面积、
     * 分摊建筑面积、总层数、所在层数、共有人及其证书号全塞在这一格里），
     * 所以<b>不要</b>为其中任何一项单开一行或一个键
     */
    public static final String TABLE_HOUSE_REGISTER = "house_register_table";

    /**
     * 表格：权益状况表（参照件 {@code result.txt:322} 那个表头：项目 | 权益状况）
     *
     * <p>🔴 这一张<b>只在结果报告里</b>，技术报告把同样的内容写成散文
     * （{@code tech.txt:147-156}：土地所有权状况 / 土地利用现状 / 房屋所有权状况 /
     * 房屋利用现状 / 他项权利设立情况）。两处<b>不要合并成一个键</b> ——
     * 一份产物要表、另一份要散文，而 {@code selectNodes} 已经按产物类型分流了
     */
    public static final String TABLE_EQUITY = "equity_table";

    /** 表格：区位状况描述表（参照件 {@code tech.txt:165} 起，11 行，带纵向分组标签） */
    public static final String TABLE_LOCATION_DESC = "location_desc_table";

    /**
     * 全部<b>表格</b>键。🔴 符号由这张清单派生（见静态块），<b>不是</b>逐个 {@code put}
     *
     * <p>为什么派生而不是逐个写：符号写错的失效形状是本仓最难查的一类 ——
     * {@code QlzgPlatformTemplateFactory#placeholder} 的符号<b>取自本表</b>，
     * 闸 B 的 {@code WRONG_SIGN} 也是拿模板里的符号与<b>本表</b>比，
     * 于是「两边一起错」时闸 B <b>全绿</b>，而 poi-tl 抛的是 {@code RenderException}
     * （裹着 {@code ClassCastException}），<b>不走</b> {@code ValidErrorHandler}，
     * 报错指向渲染器不指向键名。派生之后「表键却没有 {@code #}」这个状态
     * 在结构上就写不出来
     *
     * <p>🔴 清单里的<b>每一个</b>键都必须在 {@link QlzgReportTableColumns} 里有一份列集：
     * 少了的话 {@code QlzgSampleRenderModel#sampleTable} 会给它一张 3 列的通用样例表，
     * 而真表可能是 9 列 —— 预览放得下、导出溢出，正是 {@link QlzgReportTableColumns}
     * 类注释里那个「三处检查都不报错」的静默失效
     */
    public static final List<String> TABLE_KEYS = List.of(
            TABLE_CASE, TABLE_CALC,
            TABLE_CASE_MAIN, TABLE_FACTOR_COMPARE, TABLE_BENCHMARK_PRICE, TABLE_WEIGHTED_PRICE,
            TABLE_METHOD_APPLICABILITY, TABLE_SUBJECT_RESULT, TABLE_APPRAISER_SIGN,
            TABLE_BUILDING_PHYSICAL, TABLE_LAND_PHYSICAL,
            TABLE_HOUSE_REGISTER, TABLE_EQUITY, TABLE_LOCATION_DESC);

    /** 图片：机构公章。🔴 I30 之前不给数据，导出留白 */
    public static final String IMAGE_SEAL = "seal_image";

    /** 图片：签名。🔴 I30 之前不给数据，导出留白 */
    public static final String IMAGE_SIGN = "sign_image";

    /** 图片：骑缝章。🔴 I30 之前不给数据，导出留白 */
    public static final String IMAGE_QIFENG = "qifeng_image";

    /** 图片：区位图 */
    public static final String IMAGE_LOCATION_MAP = "location_map";

    /** 图片：查勘照片（单张）。多张要写成区块对套 {@code {{@survey_photo}}} */
    public static final String IMAGE_SURVEY_PHOTO = "survey_photo";

    /**
     * 报告级标量：机构名。🔴 §11.17.1 的边界表把「页眉页脚内容来源（机构名 / 报告编号 / 页码）」
     * 划给<b>平台</b>，所以这三个键必须由平台供值，而不能指望品类字典里有它们 ——
     * 实测 {@code param_schema} 的 42 项与 {@code section_schema} 的 70 项里
     * <b>一个都没有</b>。少了这三个键，平台自己生成的预置模板会<b>过不了闸 B ①</b>
     *
     * <p>📌 封面的估价师署名行（{@link #REPORT_APPRAISER_NAMES}）与它们<b>同一条</b>道理：
     * 平台结构件供值，不指望品类字典声明
     */
    public static final String REPORT_ORG_NAME = "org_name";

    /** 报告级标量：报告编号（{@code qlzg_report.report_no}，发号器生成、机构内唯一） */
    public static final String REPORT_NO = "report_no";

    /** 报告级标量：报告标题（{@code qlzg_report.title}） */
    public static final String REPORT_TITLE = "report_title";

    /**
     * 报告级标量：注册房地产估价师署名，封面第 4 行
     *
     * <p>形状是<b>每人一行</b>的「姓名（注册号：…）」，行间用 {@code \n} 连接
     * —— poi-tl 会把它渲成真正的 {@code <w:cr/>}，与参照件封面一致。
     * 🔴 行的顺序 = {@code qlzg_project.appraiser_user_ids} 的<b>列表顺序</b>
     * （那个字段的 javadoc：「用 {@code List} 不用 {@code Set}：列表顺序就是报告署名的顺序」），
     * 与签名表 <b>同一条</b>规则、<b>同一份</b>装配结果
     *
     * <p>🔴 它与 {@link #TABLE_APPRAISER_SIGN} <b>不是同一件事，不要合并成一个键</b>：
     * 技术报告的正文<b>没有</b>签名表（参照件止于「七、估价机构」的机构名 + 日期），
     * 它的估价师只出现在<b>封面</b>上；结果报告两处都有。
     * 合并的话要么技术报告少一行法定记载事项，要么结果报告多印一遍
     */
    public static final String REPORT_APPRAISER_NAMES = "appraiser_names";

    /**
     * 报告级标量的清单
     *
     * <p>🔴 它们被并进结构件词表，所以<b>不需要</b>在 {@code field_mapping} 里绑字段 ——
     * 值由成文引擎从 {@code qlzg_report} / 机构行 / {@code qlzg_project} /
     * {@code qlzg_org_appraiser} 上直接取，不走 {@code qlzg_report_field}。
     *
     * <p>🔴 <b>封面上那六行里只有两行是标量</b>（{@code report_title} 与
     * {@code appraiser_names}），另外四行里的「估价委托人」与「估价报告出具日期」
     * <b>刻意用已有的字段名</b>（{@code client_name} / {@code report_date}，
     * 分别是 S01 与 S13 声明的 {@code field_key}），不进这张清单。
     * 理由是 {@code QlzgReportRenderModel#putText} <b>先</b>查标量、查到就返回，
     * 而 {@code build} 收的是 {@code scan.distinct()}（poi-tl 会把同名占位符的
     * <b>所有</b>出现一起替换）—— 于是给 {@code client_name} 再开一个标量，
     * 后果不是「封面多一处取值」，而是<b>S01 那个输入框静默失效</b>：
     * 评估师照旧填得进去、字段行照旧存下来、复核照旧全绿，
     * 而纸上（封面与 S01 正文两处）印的都是平台从 {@code qlzg_client} 取的那一个值。
     * <p>📌 用字段名的收益是<b>结构上不可能分叉</b>：一个名字一个值，
     * 封面与正文由同一次替换产出。代价是评估师要自己填那两格
     * （本仓<b>没有</b>「报告字段从项目行预填」这个机制，实测
     * {@code QlzgReportServiceImpl} 里没有任何一处 insert 字段行）——
     * 填不上就是 {@code 【缺值】}，R55 拦定稿，是响的。
     * 那笔预填是 I4/I5 的活，不该由封面顺带做掉。
     *
     * <p>🔴 <b>另有一个已知的缝，今天没有闸拦</b>：机构自建字段（{@code qlzg_field_def}）
     * 若起名撞上这四个标量之一，后果与上面<b>同形</b> —— 它那个输入框静默失效。
     * 闸 B 抓不到它：{@code allowedNames} 是<b>并集</b>（撞上时两边都算合法），
     * 而 {@code checkForward:174} 见到结构件就只查符号、<b>不查映射</b>。
     * 要拦就是给闸 B 加一条「声明的 {@code field_key} 不得是结构件名」，
     * 那会牵连机构自建模板的<b>发布</b>路径（存量模板可能早就撞上了，一加就再也发不出去），
     * 所以留给 I20（自定义字段）一起做，<b>不要</b>在报告版式这一批里顺手加
     *
     * <p>🔴 页码<b>不在</b>这张清单里：它由 Word 自己的 {@code PAGE} 域算，
     * 与 §11.17.1 那句「目录域由 Word 自己更新，平台不生成目录」是同一条道理 ——
     * 平台不知道渲染完会分几页，而 Word 知道
     *
     * <p>🔴 顺序 = 封面上从上到下的行序（{@code org_name} 在页眉、不在封面），
     * 改这张清单就是改封面的排版，不是改一个集合
     */
    public static final List<String> REPORT_SCALARS = List.of(
            REPORT_ORG_NAME, REPORT_NO, REPORT_TITLE, REPORT_APPRAISER_NAMES);

    /** {@code {{?sections}}} 的循环项里可以用的键 */
    public static final List<String> SECTION_ITEM_KEYS =
            List.of("section_code", "section_title", "section_body", "clause_ref");

    /** {@code {{?special_items}}} 的循环项里可以用的键 */
    public static final List<String> SPECIAL_ITEM_KEYS = List.of("item_title", "item_body");

    /**
     * 名字 → 它要求的符号。🔴 写这张表而不是各判各处，是为了让「符号写错」能在
     * <b>闸 B 静态</b>阶段就说清楚：{@code {{#sections}}} 会在渲染时抛
     * {@code RenderException}（区块对的名字喂给了表格策略），
     * 而评估师看到的是一句「渲染失败」，不会知道是符号写错了。
     */
    private static final Map<String, String> SIGNS = new LinkedHashMap<>();

    static {
        SIGNS.put(BLOCK_SECTIONS, "?");
        SIGNS.put(BLOCK_SPECIAL_ITEMS, "?");
        // 🔴 表格的符号一律由 TABLE_KEYS 派生，理由见那张清单的注释：
        //    逐个 put 的话「加了一个表键却忘了 put」与「put 错了符号」两种写法都编译得过，
        //    而后者的后果是闸 B 全绿、渲染抛 RenderException
        for (String key : TABLE_KEYS) {
            SIGNS.put(key, "#");
        }
        SIGNS.put(IMAGE_SEAL, "@");
        SIGNS.put(IMAGE_SIGN, "@");
        SIGNS.put(IMAGE_QIFENG, "@");
        SIGNS.put(IMAGE_LOCATION_MAP, "@");
        SIGNS.put(IMAGE_SURVEY_PHOTO, "@");
        for (String key : SECTION_ITEM_KEYS) {
            SIGNS.put(key, QlzgPlaceholder.SIGN_TEXT);
        }
        for (String key : SPECIAL_ITEM_KEYS) {
            SIGNS.put(key, QlzgPlaceholder.SIGN_TEXT);
        }
        for (String key : REPORT_SCALARS) {
            SIGNS.put(key, QlzgPlaceholder.SIGN_TEXT);
        }
    }

    private QlzgTemplateModelKeys() {
    }

    /**
     * 全部结构件名字（含区块项键）—— 闸 B 第 ② 道把它并进「允许的名字」里
     */
    public static Set<String> structuralNames() {
        return SIGNS.keySet();
    }

    public static boolean isStructural(String name) {
        return name != null && SIGNS.containsKey(name);
    }

    /**
     * 这个名字要求的符号
     *
     * @return {@code "?"} / {@code "#"} / {@code "@"} / {@code ""}；不是结构件时返回 {@code null}
     */
    public static String requiredSignOf(String name) {
        return name == null ? null : SIGNS.get(name);
    }

    /**
     * I30 之前<b>刻意不给数据</b>的那些键（三个签章位）
     *
     * <p>🔴 发布时要照着这张清单往 {@code placeholder_closure_detail} 里记一句
     * 「公章位已预留，签章功能在 I30」（D15⑥），而不是不吭声地留白 ——
     * 不吭声的话，评估师导出报告发现公章没了，会认为是平台把他的模板弄坏了。
     */
    public static List<String> reservedUntilSignIteration() {
        return List.of(IMAGE_SEAL, IMAGE_SIGN, IMAGE_QIFENG);
    }

}
