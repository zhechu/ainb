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
 * <h3>🔴 键名不是本仓发明的，逐个对得上 V5 §11.17.2 那张表</h3>
 * <ul>
 * <li>区块对「章节循环、特别事项多条」→ {@code sections} / {@code special_items}</li>
 * <li>表格「案例对比表、测算过程表」→ {@code case_table} / {@code calc_table}</li>
 * <li>图片「公章、签名、区位图、查勘照片」→ {@code seal_image} / {@code sign_image} /
 *     {@code qifeng_image} / {@code location_map} / {@code survey_photo}</li>
 * </ul>
 * 🔴 查勘照片是<b>单张</b>一个 {@code @}；多张走区块对套图片，不要指望一个键渲出一组图。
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

    /** 表格：案例对比表（数据来自 {@code qlzg_case_match}） */
    public static final String TABLE_CASE = "case_table";

    /** 表格：测算过程表（数据来自 {@code qlzg_calc_result}） */
    public static final String TABLE_CALC = "calc_table";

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
     */
    public static final String REPORT_ORG_NAME = "org_name";

    /** 报告级标量：报告编号（{@code qlzg_report.report_no}，发号器生成、机构内唯一） */
    public static final String REPORT_NO = "report_no";

    /** 报告级标量：报告标题（{@code qlzg_report.title}） */
    public static final String REPORT_TITLE = "report_title";

    /**
     * 报告级标量的清单
     *
     * <p>🔴 它们被并进结构件词表，所以<b>不需要</b>在 {@code field_mapping} 里绑字段 ——
     * 值由成文引擎从 {@code qlzg_report} 与机构行上直接取，不走 {@code qlzg_report_field}。
     * 🔴 页码<b>不在</b>这张清单里：它由 Word 自己的 {@code PAGE} 域算，
     * 与 §11.17.1 那句「目录域由 Word 自己更新，平台不生成目录」是同一条道理 ——
     * 平台不知道渲染完会分几页，而 Word 知道
     */
    public static final List<String> REPORT_SCALARS =
            List.of(REPORT_ORG_NAME, REPORT_NO, REPORT_TITLE);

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
        SIGNS.put(TABLE_CASE, "#");
        SIGNS.put(TABLE_CALC, "#");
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
