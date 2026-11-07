package cn.enlev.ainb.module.qlzg.dal.dataobject.template;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgPlaceholderClosureStatusEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 报告模板的<b>不可变</b>版本 DO —— {@code qlzg_template_version}（§11.17.5）
 *
 * <h3>🔴 三条版本纪律</h3>
 * <ol>
 * <li><b>发布即冻结</b>：本表的行<b>只增、不改、不删</b> ——
 *     Service 层<b>不提供 update 方法</b>，Mapper 层<b>不提供 delete 方法</b>
 *     （与 {@code QlzgProvenanceMapper} 的原文快照同一套纪律）；</li>
 * <li>🔴🔴 {@code qlzg_report} 记 {@code template_version_id}，<b>不是</b> {@code template_id} ——
 *     「整个模板子系统最重要的一行代码」，见 {@link QlzgTemplateDO} 类注释；</li>
 * <li>🔴 <b>回滚 = 把某个历史版重新发布为新的当前版</b>（{@link #versionNo} 继续递增），
 *     <b>不是把 version_no 改回去</b>。版本号单调递增，<b>回滚本身有痕迹</b> ——
 *     一份报告的版式在某个时点变回了三个月前的样子，
 *     而档案上看不出这件事发生过，那比改坏版式更糟。</li>
 * </ol>
 *
 * <h3>🔴 本表<b>绝不能</b>有 {@code infra_form_design_version} 那个 100 版滚动窗口</h3>
 * 动态表单的版本表有最多 100 版的窗口（infra 的 {@code FormDesignVersionDO#MAX_KEEP_VERSIONS}），超了删最旧的。
 * 模板版本是 <b>30 年档案的一部分</b>，{@code qlzg_report} 指着它，
 * 删了历史报告就<b>再也渲染不出来</b>。
 * 🔴 这条要写成断言（测试 #30 第 ④ 条：发到第 101 版，第 1 版<b>必须还在</b>）。
 *
 * <h3>🔴 归档时本行要<b>整体快照</b>进 {@code qlzg_archive}（§11.17.8，随 I31）</h3>
 * 30 年后要能重新渲染出当年那份报告，需要三样东西同时还在：
 * ① 当年的 {@code qlzg_report_field} 全字段值；② 🔴 <b>当年的模板 docx 原件</b>；
 * ③ 当年的 {@code field_mapping}。
 * V3 只归档了 ① 和渲染成品 docx —— 而成品 docx 是「渲染<b>结果</b>」，
 * <b>改一个字段就再也复现不出来了</b>。
 * 🔴 所以 {@link #fileId} 必须<b>进 {@code file_manifest}</b>，与其他归档件同等对待，
 * <b>不能只存一个指向本表的外键</b> —— 外键会随表清理而悬空。
 * 八类溯源（§11.8.1）因此新增一项来源类型：{@code TEMPLATE}。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_template_version", autoResultMap = true)
@KeySequence("qlzg_template_version_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgTemplateVersionDO extends TenantBaseDO {

    private Long id;

    /**
     * 所属模板，弱引用 {@code qlzg_template.id}
     */
    private Long templateId;

    /**
     * 🔴 版本号，<b>单调递增、永不回收</b>
     *
     * <p>唯一键 {@code uk_template_version (template_id, version_no)}。
     * 🔴 回滚也走递增，见类注释纪律 3
     */
    private Integer versionNo;

    /**
     * 🔴 该版的 {@code .docx} 原件，归档时一并快照
     *
     * <p>🔴 <b>独立文件，不与其他版共享</b>：{@code infra_file} 的引用计数会阻止物理清理，
     * 而两版共用一个 {@code file_id} 的话，「这一版的原件是哪一份」就取决于
     * 谁先删 —— 30 年尺度上这是必然要问的问题
     */
    private Long fileId;

    /**
     * 🔴 冻结这一版的占位符 ↔ 字段映射（{@code TEMPLATE_VERSION_IMMUTABLE}：发布后不可改）
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> fieldMappingSnapshot;

    /**
     * 🔴 冻结这一版的章节树，含 {@code clause_ref}
     *
     * <p>即发布那一刻 {@code qlzg_category.section_schema} 的完整 JSON。
     * §5.9.7 的同一条纪律：品类的章节定义也会改版，
     * 不冻结的话 30 年后按新版章节树去解释旧报告，章节会对不上
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> sectionSchemaSnapshot;

    /**
     * 🔴 该版实例化自哪一版 {@code qlzg_category.section_schema}（脚本 17 补的列）
     *
     * <p>⚠️ 与 {@link #sectionSchemaSnapshot} <b>不重复</b>：JSON 快照里也有
     * {@code schema_version} 这个键，但要按它筛「哪些模板版本还绑在 1.0 上」
     * 就得写 {@code JSON_EXTRACT}，而那走不了索引。
     * 品类章节树一升级，这条查询是「通知哪些机构改模板」的<b>唯一</b>入口，
     * 它必须是能跑的
     */
    private String sectionSchemaVersion;

    /**
     * 🔴 公章位与签名位（脚本 17 之前就在）
     *
     * <p>存<b>相对比例</b>（页宽 / 页高的百分比，0–1），不存绝对 mm：
     * 换纸张、换打印机、换 LibreOffice 版本，绝对坐标全废，相对比例还活着。
     * 🔴 机构一改页边距，所有存绝对毫米的签章位就全错位了，
     * 而错位的公章压在正文上，是评审会上一眼就能看见的形式瑕疵
     *
     * <p>🔴 <b>MVP 期这些位置一律留空</b>：{@code sign} 模块随 I30 交付（三轮要求 6），
     * 但 D15 第 ⑥ 条要求「设了公章位但 {@code sign} 模块未装 → 发布<b>不报错</b>，
     * 导出时该位留空并在导出日志里明示『公章位已预留，签章功能在 I30』」。
     * 🔴 <b>模板比功能活得久</b> —— 模板不能因为某个可选模块没装就作废
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> sealPosition;

    /**
     * 🔴 该版的<b>样例渲染件</b>（脚本 17 补的列）
     *
     * <p>发布时用样例数据真渲染出来的那一份（docx 或转出的图片/PDF）。两个用途：
     * <ul>
     * <li>设计器第 ④ 步的预览就是它 —— 🔴 <b>预览必须是真渲染，不是 HTML 模拟</b>：
     *     HTML 模拟出来的版式和 Word 差得很远（分页位置、表格断行、页眉页脚全不一样），
     *     评估师一眼就能看出来，<b>然后就不信这个工具了</b>；</li>
     * <li>归档时直接引用，<b>30 年后不用重渲染</b>就能比对版式。</li>
     * </ul>
     * 🔴 它同时是闸 B 第 ③ 道（渲染预演）的<b>输入</b>：扫它里面残留的
     * {@code &#123;&#123;} / {@code &#125;&#125;}，那是唯一能抓住跨 run 拆裂的一道
     */
    private Long sampleRenderFileId;

    /**
     * 闸 B 三态，取值见 {@link QlzgPlaceholderClosureStatusEnum}
     */
    private String placeholderClosureStatus;

    /**
     * 逐个未闭合占位符的明细
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Map<String, Object>> placeholderClosureDetail;

    /**
     * 发布人
     */
    private Long publishedBy;

    /**
     * 发布时间
     */
    private LocalDateTime publishedAt;

    /**
     * 是否为当前版。🔴 与 {@code qlzg_template.current_version_id} 互为校验，
     * 见 {@link QlzgTemplateDO#getCurrentVersionId()}
     */
    private Boolean isCurrent;

    /**
     * 本版变更说明
     *
     * <p>🔴 §11.17.5 要求 {@code change_reason} <b>必填</b>（模板改版会影响后续所有报告的版式，
     * 无理由的改版是事故源）。本列在 DDL 里可空，必填由 Service 强制，
     * 且<b>只强制 {@code version_no > 1}</b>：第 1 版没有「改」，
     * 逼评估师为它编一句变更说明，他会写「初始版本」，
     * 而一句所有人都写同一句话的必填项等于没有这一项
     */
    private String changeNote;

}
