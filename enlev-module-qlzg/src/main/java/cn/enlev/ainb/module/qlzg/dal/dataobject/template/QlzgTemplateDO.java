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
 * 报告模板 DO —— {@code qlzg_template}（<b>当前版</b>，可变）
 *
 * <h3>🔴 本表存「当前版」，{@link QlzgTemplateVersionDO} 存不可变历史版</h3>
 * 一个模板一行，改版<b>不</b>新建 {@code qlzg_template} 行 ——
 * 新建行的话「这个机构的住宅抵押模板」就变成多行，
 * 而报告列表页那一列「用的是哪个模板」会指向其中随便一行。
 *
 * <h3>🔴🔴 {@code qlzg_report} 记的是 {@code template_version_id}，不是本表的 id</h3>
 * §11.17.5 的原话：「这一条是整个模板子系统最重要的一行代码」。
 * {@link #id} 在报告行上只用于列表页展示「用的是哪个模板」，
 * <b>渲染与复现一律看 {@code template_version_id}</b>。
 * 记 {@code template_id} 的话，模板改版后「这份历史报告用的是哪一版模板」就<b>永久丢失</b>，
 * 30 年后无法复现当年的版式（《资产评估法》第 29 条的档案要求）。
 *
 * <h3>🔴 {@link #orgId} 为 {@code NULL} = 平台公共模板</h3>
 * 与 {@code tenant_id = 0} 是<b>同一件事的两个记法</b>：{@code org_id} 记归属机构，
 * {@code tenant_id} 记可见域。读取走脚本 03 头部约定 7 的口径
 * （「本租户的 ∪ 平台的」）。
 * 🔴 MVP 交付 <b>2 份</b>公共模板：住宅抵押估价<b>技术报告</b>与<b>结果报告</b>
 * （§11.17.4）—— 一次评估出两份 Word，不是一份。
 *
 * <h3>🔴 机构模板是<b>复制</b>出来的，不是继承</h3>
 * §11.17.10 负面清单：「模板继承」听起来很省，实际上会让机构的报告版式
 * 在我们不知情的时候改变 —— 在 30 年档案的语境下这是事故。<b>复制，不继承。</b>
 * 所以「从公共模板复制为机构模板」这条路径要做得最顺：
 * 大部分机构的真实需求是「在你们模板上改个抬头、改两段免责声明」，
 * 不是从零排 40 页。
 *
 * <h3>🔴 平台管什么、不管什么（§11.17.1 的边界表，要写进实施手册）</h3>
 * <table border="1">
 * <tr><th>平台管</th><th>平台不管（一律以 Word 为准）</th></tr>
 * <tr><td>章节<b>存在与否</b>与<b>顺序</b>（绑 {@code section_schema} 与 R01–R48）</td>
 *     <td>字体、字号、行距、段前段后距</td></tr>
 * <tr><td>占位符与 {@code field_key} 的绑定关系</td>
 *     <td>表格样式、边框、单元格边距</td></tr>
 * <tr><td>页眉页脚的<b>内容来源</b>（机构名、报告编号、页码）</td>
 *     <td>页边距、纸张、装订线</td></tr>
 * <tr><td>公章位 / 签名位 / 骑缝章位的<b>相对坐标</b></td>
 *     <td>目录的样式（目录域由 Word 自己更新，平台不生成目录）</td></tr>
 * </table>
 * 🔴 这条边界的产品判断是「<b>Word 就是设计器，我们不做网页版 Word</b>」：
 * 评估师的需求<b>不是</b>「在网页里做模板」，<b>是</b>「我的模板能被平台用」。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_template", autoResultMap = true)
@KeySequence("qlzg_template_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgTemplateDO extends TenantBaseDO {

    /**
     * {@code tenant_id} 为这个值时表示平台公共模板（§11.17.4 那两个预置模板就是这类行）
     *
     * <p>🔴 与 {@code QlzgReviewRuleDO#TENANT_ID_PLATFORM} 是同一个约定，
     * 但<b>刻意各留一份常量</b>：两张表的「平台行」是两件独立的事，
     * 共用一个常量会让「改掉其中一个」看起来像「两个都改了」。
     *
     * <p>🔴 与 {@link #orgId} 是「同一件事的两个记法」，两列必须一起写、
     * 由 Service 派生：{@code tenant_id} 决定<b>读不读得到</b>
     * （约定 7 的 {@code tenant_id IN (0, 当前租户)}），
     * {@code org_id} 记<b>归属</b>。
     * 一行 {@code tenant_id = 0} 而 {@code org_id = 某机构} 的模板，
     * 所有机构都看得见、而它其实是某一家按自己的执业习惯与免责声明写的 ——
     * §11.17.10 明写「不做模板市场、不跨机构共享」的理由正是
     * 「机构模板携带执业习惯与免责声明措辞，等于商业泄漏」。
     * 🔴 而这一行<b>不报错</b>，它看起来就是一条正常的平台模板。
     */
    public static final Long TENANT_ID_PLATFORM = 0L;

    private Long id;

    /**
     * 模板名称
     */
    private String templateName;

    /**
     * 适用品类码，弱引用 {@code qlzg_category.category_code}
     *
     * <p>🔴 闸 B 的正反两道都以它为前提：正向查「模板里的占位符在不在
     * <b>这个品类</b> {@code section_schema} 的 field 清单里」，
     * 反向查「<b>这个品类</b>的必填 field 在不在模板里有位置」。
     * 所以品类码填错的表现不是报错，是闸 B 恒 FAILED 且明细里
     * 全是「平台不认识的占位符」—— 评估师会去改自己的 Word，越改越坏
     */
    private String categoryCode;

    /**
     * 交付物类型，取值见 {@link cn.enlev.ainb.module.qlzg.enums.QlzgReportTypeEnum}
     *
     * <p>🔴 一次评估出<b>两份</b> Word：给评审会的技术报告（约 40 页）与
     * 给委托方的结果报告（约 2 页）。两份各绑一个 {@code qlzg_template_version}，
     * 所以本列<b>必须存在</b>：缺了它，{@code createReport(reportType, templateId)}
     * 的两个参数各走各的、谁也不查谁，于是拿技术报告的模板去出结果报告
     * <b>完全可行</b> —— 报告建出来了、章节实例化了、渲染也成功了，
     * 委托方收到的是一份 40 页的技术报告。<b>全链条没有一处报错。</b>
     *
     * <p>🔴 库里这一列是 {@code NOT NULL} 且<b>刻意无默认值</b>（脚本 18）：
     * 给了 {@code DEFAULT 'TECHNICAL'} 的话，漏写这一列的 INSERT 会静默变成技术报告模板，
     * 而「结果报告模板被建成了技术报告模板」是一个<b>内容正确、类型错误</b>的交付物，
     * 任何测试都抓不到。不给默认值，漏写就在 INSERT 那一刻炸在写代码的人手上。
     *
     * <p>🔴 {@code CALC_SHEET} <b>不允许</b>出现在本列：计算成果表是 Excel
     * （fastexcel + 真公式 {@code =案例表!C5}），不走 docx 模板，
     * 见 §11.17.10 的负面清单「Excel 模板设计器」。
     */
    private String reportType;

    /**
     * 🔴 归属机构，{@code NULL} = 平台公共模板，见类注释
     */
    private Long orgId;

    /**
     * 当前版的 {@code .docx} 文件，弱引用 {@code infra_file.id}
     *
     * <p>🔴 <b>权威版本在 {@code qlzg_template_version.file_id}</b>，
     * 本列只是给列表页快速取用（不然列表页每一行都要 join 一次版本表）。
     * 两处不一致时以版本表为准。
     */
    private Long fileId;

    /**
     * 当前版本号<b>文本</b>
     *
     * <p>⚠️ 与 {@code qlzg_template_version.version_no}（{@code int}，单调递增）
     * <b>不是一回事</b>：本列是给人看的（机构自己的版式编号，比如「2026 修订版」），
     * 那一列是给档案用的。两列都要有，因为 30 年后要复现的是<b>序号</b>，
     * 而评估师在界面上认的是<b>自己起的那个名</b>
     */
    private String versionNo;

    /**
     * 🔴 Word 占位符 ↔ {@code field_key} 的<b>双向</b>映射
     *
     * <p>正向用于渲染；反向用于「点 Word 里的位置 → 定位到左栏字段」的编辑体验
     * （§11.6.4）。
     *
     * <p>🔴 形状必须现在就为 I26 的「模板迁移助手」留好
     * （存量模板批量转 {@code field_mapping}：同名字段自动绑 + 人工兜底），
     * 否则 I26 要改表。
     *
     * <p>⚠️ 🔴 本列是 JSON <b>对象</b>，而 MySQL 的 {@code json} 列会按键长升序重排。
     * 这里<b>无害</b>：映射按键取值，不按键序读。
     * 但设计器三栏工作台里「模板里扫出的占位符」那一列的<b>显示顺序</b>
     * 必须来自 docx 里的文档顺序（解析时记下的序号），<b>不能</b>来自本列的键序 ——
     * 否则评估师看到的清单每存一次就换一次顺序，
     * 而他会认为平台把他的模板打乱了
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> fieldMapping;

    /**
     * 🔴 绑定它实例化自哪一版 {@code qlzg_category.section_schema}
     *
     * <p>品类的章节树改版必须升 {@code schema_version}（脚本 06 的纪律），
     * 本列就是那个「升了之后谁还没跟上」的判据：
     * 品类当前是 {@code RE_MORTGAGE_RES-2.0} 而模板绑的是 {@code -1.0}，
     * 说明这份模板的章节结构是旧的，设计器要提示重新校验
     */
    private String sectionSchemaVersion;

    /**
     * 🔴 章节 ↔ {@code qlzg_standard_clause.clause_ref} 的映射（§11.17.7）
     *
     * <p>评估行业模板的特殊之处，通用低代码模板<b>没有这个概念</b>。两个用途：
     * <ul>
     * <li>报告里「依据《房地产估价规范》第 X.X.X 条」的引用<b>由模板声明，不由 AI 生成</b>。
     *     🔴 AI 编条款号是这个领域最危险的幻觉 —— 编错一个条款号，
     *     报告在评审会上被当场否掉，且<b>无法通过复核规则发现</b>
     *     （规则不知道正确条款号是什么）；</li>
     * <li>G-04 准则有效性校验（I19）顺着这张映射反查「哪些模板引用了即将废止的条款」，
     *     提前通知机构改模板，而不是等出报告时才 BLOCK。
     *     🔴〔2026〕5/6/7 号三份准则 2027-01-01 同时生效（§4.5），
     *     那天早上所有引用旧条款的模板会一起失效。</li>
     * </ul>
     *
     * <p>🔴 MVP 只<b>存</b>映射、不做校验（{@code qlzg_standard_clause} 在 I19 才有数据），
     * 但列必须现在就建 —— 否则 I19 要给几十家机构的几百份模板<b>手工补数据</b>
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> clauseBoundSections;

    /**
     * 支持 M0 / M1 / M2 哪几档，取值为 {@code QlzgWorkModeEnum} 的档位码
     *
     * <p>🔴 用 {@code List} 而不是三个 {@code boolean} 列：加第四档时
     * 前者是数据变化，后者是改表
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> supportsMode;

    /**
     * 🔴 闸 B 左移的静态校验结果，取值见 {@link QlzgPlaceholderClosureStatusEnum}
     *
     * <p>🔴 只有 {@code PASSED} 允许发布。校验内容三道，见那个枚举的类注释
     */
    private String placeholderClosureStatus;

    /**
     * 逐个未闭合占位符的明细
     *
     * <p>🔴 存<b>明细</b>不是存条数：设计器三栏工作台的「未映射」那一筐读的就是它，
     * 而「未映射 2 条」与「哪 2 条」是两个完全不同的可用性
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Map<String, Object>> placeholderClosureDetail;

    /**
     * 是否已发布。🔴 未发布的模板不能用来出报告（{@code TEMPLATE_NOT_PUBLISHED}）
     */
    private Boolean isPublished;

    /**
     * 发布人
     */
    private Long publishedBy;

    /**
     * 发布时间
     */
    private LocalDateTime publishedAt;

    /**
     * 被使用次数
     *
     * <p>🔴 与 {@code qlzg_phrase.usage_count}、{@code qlzg_account_mapping.usage_count}
     * 是同一个「越用越准」机制的展示端：模板列表按它排，机构自己最常用的那份排最前
     */
    private Integer usageCount;

    /**
     * 🔴 指向 {@link QlzgTemplateVersionDO} 的当前版
     *
     * <p>🔴 与 {@code qlzg_template_version.is_current} <b>互为校验</b>：
     * 两者不一致就说明发布事务没有原子地做完（改了这边没改那边）。
     * 发布必须在<b>一个事务里</b>把「新版 {@code is_current=1}、
     * 旧版 {@code is_current=0}、本列指向新版」三件事一起写完
     */
    private Long currentVersionId;

}
