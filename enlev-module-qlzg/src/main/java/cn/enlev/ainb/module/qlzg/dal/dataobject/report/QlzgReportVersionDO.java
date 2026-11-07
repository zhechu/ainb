package cn.enlev.ainb.module.qlzg.dal.dataobject.report;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;
import java.util.Map;

/**
 * 报告版本 DO —— {@code qlzg_report_version}
 *
 * <h3>🔴 一行 = 一次定稿，而<b>定稿之后不改原件</b></h3>
 * {@code SIGNED} / {@code ARCHIVED}（乃至 MVP 的 {@code FINALIZED}）之后
 * 不存在「编辑」这个动作，需要改就<b>新建一行</b>、旧行永久保留
 * （§9.4 纪律 1，《资产评估法》第二十九条的档案完整性要求）。
 * 🔴 所以本表与 {@code qlzg_provenance} / {@code qlzg_template_version}
 * 是同一条纪律：<b>Service 不提供 update，Mapper 不封装 delete</b>。
 * {@code BaseMapperX} 从 MP 继承了它们，编译期拦不住 ——
 * 拦住的是评审：本表的 Mapper 里出现任何一个 UPDATE 或 DELETE，
 * 都应当被当成缺陷退回，而不是当成「新需求」。
 *
 * <p>🔴 这条纪律<b>无条件成立</b>，与 {@code archive} 模块开不开无关：
 * {@code archive} 关闭时到不了 {@code ARCHIVED}，
 * 「旧版本永久保留」就退化为「本表不物理删除」—— 而后者不需要任何模块。
 *
 * <h3>🔴 {@link #snapshotJson} 是「15 / 30 年后还能复现」的那一半</h3>
 * 另一半是 {@code qlzg_report.template_version_id}：
 * 快照存<b>值</b>，模板版本存<b>版式</b>。缺任何一半都复现不出来 ——
 * 只有值没有版式，渲染不出那份 Word；只有版式没有值，版式是空的。
 *
 * <p>🔴 这一列是 {@code longtext} 而<b>不是</b> {@code json}，是刻意的：
 * 没有任何查询需要伸进它里面（{@code JSON_EXTRACT} 一次也用不上），
 * 它只被整份读出、交给渲染器；
 * 而 {@code json} 列会在<b>每次写入</b>时让 MySQL 解析并规范化一遍整份快照
 * （一份报告几百个字段，几十 KB），换来的是零收益。
 * 🔴 反过来，{@link #diffFromPrev} 是 {@code json}，因为它要被前端按
 * {@code field_key} 逐项取用。
 *
 * <h3>🔴 {@link #chainHashAtVersion} 在 MVP 期恒为 {@code null}，这不是漏做</h3>
 * 链式哈希固化的是<b>审批链</b>，而三级人审（{@code workflow} 模块）随 I30 交付 ——
 * 没有人审就没有链可固。
 * 🔴 列<b>现在</b>就建好，理由与 {@code qlzg_report.pdf_file_id} 相同：
 * 改一张已有几百万行的表要停机，而这一列的语义（「本版审批链的哈希终值」）
 * 不会因为等到 I30 而变。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_report_version", autoResultMap = true)
@KeySequence("qlzg_report_version_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgReportVersionDO extends TenantBaseDO {

    private Long id;

    /**
     * 所属报告，弱引用 {@code qlzg_report.id}，{@code NOT NULL}
     *
     * <p>🔴 与 {@code qlzg_report.current_version_id} 互相指得回来，
     * 两次写在<b>同一个事务</b>里。
     */
    private Long reportId;

    /**
     * 版本号，{@code uk_report_version(report_id, version_no)} 唯一
     *
     * <p>🔴 <b>只增不回退</b>。回滚一个模板是「把历史版本重新发布成一个新的当前版」，
     * 报告版本同理 —— 回退 {@code version_no} 会让回滚这件事本身<b>不留痕迹</b>，
     * 而「谁把这份报告退回了哪一版」正是审计对象。
     */
    private Integer versionNo;

    /**
     * 🔴 整份报告的字段全量快照，见类注释
     *
     * <p>🔴 存的是<b>值 + 来源 + 溯源编号</b>，不是渲染后的文本：
     * 渲染后的文本在 {@link #wordFileId} 那个文件里，
     * 而文件是要能被重新渲染出来的（30 年后 Word 版本换了、字体没了，
     * 靠的是「值 + 版式」而不是「当年那个 docx 的字节」）。
     * 🔴 两样都留：文件留字节，本列留结构。
     */
    private String snapshotJson;

    /**
     * 该版 Word 文件，弱引用 {@code infra_file.id}
     */
    private Long wordFileId;

    /**
     * 该版 Excel 文件，弱引用 {@code infra_file.id}
     */
    private Long excelFileId;

    /**
     * 该版 PDF 文件，🔴 MVP 恒为 {@code null}（Word→PDF 归 I7）
     */
    private Long pdfFileId;

    /**
     * 🔴 与上一版的单元格级 diff，前端红标显示
     *
     * <p>形状是<b>数组</b>：{@code [{field_key, old_value, new_value, old_source, new_source}]}。
     * 🔴 用 {@code List<Map>} 而不是 {@code Map<fieldKey, ...>}：
     * 同一个 {@code field_key} 在一份报告里可以出现<b>多次</b>
     * （技术报告与结果报告里都有「评估结论」，正文与表格里都有建筑面积），
     * 用 map 的话后一次会<b>覆盖</b>前一次，而 diff 少一项是不报错的。
     *
     * <p>🔴 {@code old_source} / {@code new_source} 与两个值同等重要：
     * 「值从 120 万变成 130 万」与「值从 120 万变成 130 万、
     * 且来源从 CALC 变成 MANUAL」是两件严重程度完全不同的事 ——
     * 后者意味着有人手改了一个本该由测算给出的数。
     * 只存值的 diff 抓不到这一层。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Map<String, Object>> diffFromPrev;

    /**
     * 本版变更摘要，{@code varchar(500)}
     *
     * <p>🔴 由 Service 强制<b>必填</b>，且<b>只对 {@code version_no > 1} 要求</b> ——
     * 第 1 版没有「变更」，强制它只会让所有人写「初始版本」，
     * 而一个所有人都写同一句话的字段等于没有字段。
     * 与 {@code qlzg_template_version.change_note} 是同一条纪律、同一句话。
     */
    private String changeSummary;

    /**
     * 该版本的审批链哈希终值，🔴 MVP 期恒为 {@code null}，见类注释
     */
    private String chainHashAtVersion;

}
