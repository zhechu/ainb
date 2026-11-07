package cn.enlev.ainb.module.qlzg.dal.dataobject.report;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgSectionContentModeEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 报告章节实例 DO —— {@code qlzg_report_section}
 *
 * <h3>🔴 本表是 {@code qlzg_category.section_schema} 的<b>实例化</b>，不是它的拷贝</h3>
 * 立项那一步（§11.6.1）按标的所属品类的 {@code section_schema} 把这棵树
 * 一行一行落进本表：{@code nodes[]} → {@code parent_id IS NULL} 的行，
 * {@code nodes[].children[]} → 挂在父行上的行。
 * 🔴 <b>实例化</b>与<b>拷贝</b>的差别在于「之后谁说了算」：
 * 品类改了 schema（比如 2027-01-01 三个新准则同时生效），
 * <b>已经建出来的报告章节树不动</b> —— 那份报告是按当时的准则出的，
 * 让它跟着改等于篡改历史。新的报告才按新 schema 实例化。
 * 模板侧同理，靠 {@code qlzg_template_version.section_schema_snapshot} 冻结。
 *
 * <h3>🔴 {@link #clauseRef} 是 G-04 的判定对象，而它是<b>准则条款号</b>不是准则名</h3>
 * 形如「中评协〔2018〕35号 第十四条(六)」。G-04 逐个校验有效性：
 * 引用<b>已废止</b>准则 → BLOCK；即将在使用期内<b>失效</b> → WARN + 提示新文号。
 * 🔴 存整串而不是拆成「文号 + 条 + 款」三列，是因为准则的层级写法不统一
 * （GB/T 50291 用的是「8.0.2」这种数字段号，〔2018〕35号 用的是「第十四条(六)」），
 * 拆列就得为每一种标准写一个解析器，而解析失败的表现是「G-04 少查一节」。
 * 校验时按 {@code qlzg_standard_clause} 反查，那张表存的也是整串。
 *
 * <h3>🔴 {@link #schemaPath} 用<b>码路径</b>，不用下标路径</h3>
 * 形如 {@code S07/S07-1}，而不是 {@code $.nodes[6].children[0]}。
 * 下标路径在品类 schema <b>插入</b>一个节点之后会全体错位 ——
 * 而 {@code sort} 用 10 的倍数正是为了「给品类子节留插入位」，
 * 也就是说插入是<b>预期会发生</b>的。错位之后每一条 path 都仍指向某个存在的节点，
 * 只是<b>不是原来那个</b>，而这类错误在界面上表现为「章节的准则引用对不上」，
 * 排查方向会整个跑到准则库上去。
 *
 * <h3>🔴 {@link #wordBookmark} 是 M2 局部改写的前提，而 MVP 期<b>没有人写它</b></h3>
 * M2 只重写一个章节时靠它定位到 Word 里的位置（I9）。
 * 原先这里写着「MVP 期由模板解析写入」，那是一句<b>假话</b>：
 * I4-b 的模板解析早已交付，而它写的是 {@code qlzg_template_version} 的占位符清单，
 * 从头到尾没有回填过本表这一列（{@code updateWordBookmark} 至今<b>零调用</b>，
 * 见 {@code QlzgReportSectionMapper} 的类注释）。{@link #renderStatus} 同理。
 *
 * <p>⚠️ 于是「列现在就要写」那句理由<b>仍然成立、但没有兑现</b>：
 * 书签是模板 docx 里的物理标记，解析模板时不记下来，
 * I9 就得回头重新解析一遍所有机构的模板 ——
 * 而那些模板可能已经被机构自己改过、版本号也升过了。
 * 🔴 这笔欠账记在 I9（M2 局部改写）名下，不要在别的迭代里顺手补：
 * 补它意味着给已发布的模板版本重新解析一遍并回填<b>历史</b>章节行，
 * 那是一次数据迁移，不是一次功能开发。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_report_section", autoResultMap = true)
@KeySequence("qlzg_report_section_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgReportSectionDO extends TenantBaseDO {

    private Long id;

    /**
     * 所属报告，弱引用 {@code qlzg_report.id}，{@code NOT NULL}
     *
     * <p>🔴 本列<b>不可空</b>，与 {@code qlzg_calculation} /
     * {@code qlzg_calc_result} / {@code qlzg_provenance} /
     * {@code qlzg_param_snapshot} 那四张（脚本 15 放开为可空）<b>刻意相反</b>：
     * 那四张的行在 I3 就产生了、而报告行要到 I4 才有，所以必须可空 + {@code bindReport} 回填。
     * 章节树是<b>立项那一步</b>实例化的，那一刻报告行已经在了 ——
     * 脚本 15 第 1 节正是用这一点论证「report 行的诞生点在 I4」。
     * 🔴 所以本表<b>没有</b> {@code bindReport}，也不该有：
     * 一个能把章节挂到别的报告上的方法，正好能把一份已导出报告的章节搬到另一份上去。
     */
    private Long reportId;

    /**
     * 父章节，弱引用本表 {@code id}，可空 = 主干节点
     */
    private Long parentId;

    /**
     * 章节码，如 {@code S07} / {@code S07-1}，来自 {@code section_schema} 节点的 {@code code}
     *
     * <p>🔴 R20 的 expr 直接点名了两个码：
     * {@code sections.S07A.textLen > 0 && sections.S07B.textLen > 0}。
     * 🔴 注意那<b>不是</b>本表的 {@code S07-1} / {@code S07-2} ——
     * R20 判的是「抵押住宅报告必须有『估价对象变现能力分析』与
     * 『抵押风险提示』两节」，那两个码由品类的抵押专属子节声明。
     * 改品类 schema 里那两个节点的 {@code code}，就会让 R20 <b>恒为假</b>
     * （事实根取不到值 → {@code REVIEW_RULE_FACT_MISSING} → 整次复核 FAILED），
     * 而这是 R20 <b>已经</b> {@code enabled=1} 的情况下发生的。
     */
    private String sectionCode;

    /**
     * 章节标题，来自 {@code section_schema} 节点的 {@code title}
     *
     * <p>🔴 <b>不</b>由渲染时的 Word 文档反填：标题的事实源是品类 schema，
     * 而 Word 里那个标题是模板作者打的字，两者可能不一致 ——
     * 不一致时以 schema 为准（模板要在闸 B 的反向检查里被要求补上），
     * 反填会让「模板少写了一节标题」这件事自动消失。
     */
    private String sectionTitle;

    /**
     * 🔴 准则条款号，见类注释
     */
    private String clauseRef;

    /**
     * 🔴 在 {@code qlzg_category.section_schema} 里的<b>码路径</b>，见类注释
     *
     * <p>主干节点是 {@code S07}，子节点是 {@code S07/S07-1}。
     * 🔴 层级只有两层（{@code nodes[]} 与 {@code nodes[].children[]}），
     * 所以路径最多两段 —— 但<b>不要</b>据此把列改成两个字段
     * （{@code parentCode} + {@code code}）：那样「按路径反查 schema 节点」
     * 就得在 Java 里重新拼一次，而拼错的表现与下标错位一样是静默的。
     */
    private String schemaPath;

    /**
     * 章节层级，主干为 1、子节为 2，来自 {@code section_schema} 节点的 {@code level}
     */
    private Integer level;

    /**
     * 同级顺序，来自 {@code section_schema} 节点的 {@code sort}
     *
     * <p>🔴 {@code idx_report_sort (report_id, sort)} 就是本列的主查询路径 ——
     * 渲染与复核清单都按它排。
     * 🔴 沿用 schema 里的 10 的倍数（10 / 20 / … / 71 / 72），<b>不要</b>重排成 1,2,3：
     * 重排之后「在 S03 与 S04 之间插一节」就得把后面全部行的 sort 都改一遍，
     * 而那是一次跨行的 UPDATE，会把「章节树只增不改」这条纪律破掉。
     */
    private Integer sort;

    /**
     * 内容来源，取值为 {@link QlzgSectionContentModeEnum} 的四档之一
     *
     * <p>🔴 {@code NOT NULL DEFAULT 'STATIC'}。M0 最常见的是 {@code MIXED}
     * （静态文本 + 话术 + 字段值），见枚举的类注释 ——
     * 记成 {@code PHRASE} 会丢掉「有多少字是评估师手写的」，
     * 而那是 I26 决定「该往话术库补什么」的唯一依据。
     */
    private String contentMode;

    /**
     * 渲染状态
     *
     * <p>🔴 <b>MVP 恒为 NULL</b>，见类注释那一段。于是这里的 NULL <b>不能</b>读成
     * 「这一节还没渲染过」—— 一份已定稿、已交付、明明有 Word 文件的报告，
     * 它的每一节在这一列上同样是 NULL。读成「还没渲染过」是一句假话，
     * 而它会以「章节清单上每一节都写着未渲染」的形状出现在界面上
     *
     * <p>🔴 刻意<b>不</b>建成枚举：它的取值由渲染引擎（I4-d）决定，
     * 而引擎在 MVP 只有一种（poi-tl）。等 Word→PDF（I7）进来之后
     * 会有第二种渲染器、各自的状态，那时再抽枚举 ——
     * 现在抽，抽出来的是一套只有一个实现的接口。
     */
    private String renderStatus;

    /**
     * 🔴 Word 里的书签名，见类注释
     */
    private String wordBookmark;

}
