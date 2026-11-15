package cn.enlev.ainb.module.qlzg.dal.dataobject.report;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWorkModeEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 评估报告 DO —— {@code qlzg_report}
 *
 * <h3>🔴🔴 {@link #templateVersionId} 不是 {@code templateId}，这是整个模板子系统最重要的一行</h3>
 * {@link #templateId} <b>只</b>供列表页显示「用的是哪个模板」，
 * 渲染与复现一律看 {@link #templateVersionId}（§11.17.5）。
 * 记 {@code template_id} 的后果是「这份历史报告当时用的是哪一版模板」<b>永久丢失</b> ——
 * 模板会继续改版，而报告要在 15 / 30 年后原样复现（《资产评估法》第二十九条）。
 * 🔴 这个错误<b>不报错</b>：拿 {@code template_id} 去取当前版本，
 * 照样能渲染出一份 Word，只是它<b>不是当年那一份</b>。
 *
 * <h3>🔴 {@link #status} 只有三个取值，状态迁移的唯一入口是 Service 的一个方法</h3>
 * MVP 交付主线 {@code DRAFT → 闸 C → FINALIZED}；
 * {@code PENDING_REVIEW} / {@code REVIEW_L1|L2|L3_PASSED} / {@code SIGNED} / {@code ARCHIVED}
 * 是 {@code workflow} / {@code sign} / {@code archive} 三个可选模块的尾巴（I30 / I31）。
 * 🔴 架构守卫 A3 会全仓 grep 这几个字面量：它们<b>只允许</b>出现在那三个包路径下，
 * 出现在 {@code core} / {@code review} 里就是违规。
 * 所以 {@link QlzgReportStatusEnum} 刻意只声明三个值，
 * 完整的八个在 I30 随 {@code workflow} 模块一起落。
 * <p>🔴 <b>不许</b>由 Controller 直接 update {@code status} 列 ——
 * 闸 C 就挂在那个唯一的迁移方法里，「闸不能被绕过」是靠这个实现的，
 * 不是靠前端不显示按钮。
 *
 * <h3>🔴 {@link #tokenCost} 与 {@link #mode} 是 D2 验收的判定对象</h3>
 * D2（自动 + 人工）要跑一句 SQL：{@code mode='M0' AND token_cost=0}，
 * 外加 {@code agent_usage_log} 里这个 {@code reportId} 的记录数为 0。
 * 🔴 所以这两列<b>必须显式写</b>，不能靠列默认值 ——
 * 靠默认值的话，「M0 报告没写 mode」与「M0 报告写了 M0」在库里长得一样，
 * 但前者一旦哪天有人给列换了默认值就全体变卦，而 D2 那句 SQL 会<b>静默地</b>查不出行。
 * 判据与取值见 {@link QlzgWorkModeEnum}（它是 {@code mode} 的唯一权威）。
 *
 * <h3>🔴 {@link #aiTokenCap} 是「创建时快照」，之后不随配置变</h3>
 * 与 {@link #reviewModeEffective} 同一条理由：上限若跟着配置走，
 * 一份跑到一半的报告会在管理员调小上限的那一刻<b>突然</b>超限，
 * 而它已经烧掉的 token 是不可退的。检查点在 M2 九步管线的步与步之间，
 * 超限抛 {@code METERING_CAP_EXCEEDED}（🔴 <b>不是</b> {@code QUOTA_EXCEEDED}，
 * 两个错误码不能混：前者是「这一份报告超了」，后者是「这个机构没额度了」，
 * 处置分别是「换个档位重跑」与「去充值」）。
 * 🔴 M0 恒不触发本列（一次 AI 调用都没有），但列是 {@code NOT NULL}，
 * 所以创建时也要按档位算出一个数写进去。
 * <p>🔴 <b>M0 就是写 {@code 0}，这是定下来的口径，不是随手填的</b>：
 * 0 的含义正是「这一份报告一个 token 都不许烧」，而那就是 M0 的定义 ——
 * 于是 D2 的判据（{@code mode='M0' AND token_cost=0}）在<b>数据层</b>多出一道闸：
 * 将来任何一处给 M0 报告偷偷加了一次 AI 调用，它先撞上限、再撞 {@code token_cost}，两道都响。
 * <p>🔴 前提是 <b>{@link #mode} 创建之后不可改</b>：「一份 M0 报告改成 M1 重跑」
 * 会让这个 0 变成一颗定时炸弹（立刻超限，报错指着计量而不是指着「这行是 I4 填的 0」），
 * 而它同时也是 D2 证据链的破口 —— 一份 {@code mode='M1'} 的报告
 * 却在 {@code agent_usage_log} 里没有记录，两种解释都很难看。
 * 所以换档位的正确形状是<b>新建一份报告</b>，本列随新行重新快照；
 * 🔴 那条不可变的强制由 {@code QlzgReportLifecycleDisciplineGuardTest} 全仓 grep 守着：
 * {@code QlzgReportDO#setMode} 只允许出现在 {@code createReport} 里那一处。
 * 用守卫而不是用「不写更新入口」来守，是因为「没有入口」是一条<b>会被下一个需求打破</b>
 * 的现状（「加个改档位的下拉框」听起来无害），而守卫会在它被打破的那一刻变红。
 * <p>⚠️ M1 / M2 的上限是「标准单次成本 × 2.5」（E 档 OPEN_API × 2.0），
 * 而<b>「标准单次成本」这个数在库与代码里都还没有出处</b>
 * （它是《商业模式设计 V5》§3 的概念，{@code qlzg_org_review_config} 也没有这一列），
 * 所以那两档的算法归 I8 / I9；在那之前本列只有 0 这一种取值。
 *
 * <h3>🔴 {@link #finalizedAt} 只写一次，永不更新</h3>
 * 写法是 {@code UPDATE ... SET finalized_at=? WHERE finalized_at IS NULL}。
 * 用「首次」而不是「最近一次」：「报告已经交出去了、资料还在动」这个执业风险
 * 从第一次定稿就开始了；用最近一次会把「第一版交出后、第二版前补的资料」漏掉，
 * 而那恰恰是最需要披露的一批（R28 / §11.1.1）。
 * 修订产生的新版本时间戳在 {@code qlzg_report_version.create_time} 里。
 *
 * <h3>🔴 {@link #extJson} 永远不进投影、永远不被规则读</h3>
 * 事实源是 {@code qlzg_field_def}（{@code entity_type=QLZG_REPORT}），
 * 判据一句话：<b>改它需不需要发版</b>。说明的正本见 {@code QlzgClientDO#extJson}，
 * 启动期硬断言（I29-c）守着「规则 expr 不得引用 ext 路径」。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_report", autoResultMap = true)
@KeySequence("qlzg_report_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgReportDO extends TenantBaseDO {

    private Long id;

    /**
     * 报告编号，{@code varchar(64)}，{@code uk_tenant_report_no(tenant_id, report_no)} 机构内唯一
     *
     * <p>🔴 由 {@code QlzgNoGenerator#generateReportNo()} 生成，<b>不接受前端传入</b>。
     * 凡是「用来证明某件事发生过几次」的编号都不能由客户端指定 ——
     * 客户端能指定就能伪造，而 R04（报告编号唯一性查全库、含 VOIDED）
     * 判的正是这一列。
     *
     * <p>🔴 该唯一键<b>不含 {@code deleted}</b>，所以作废 / 删除的报告号
     * <b>永久占用、不得复用</b> —— 与 {@code uk_tenant_project_no} 同一条纪律。
     */
    private String reportNo;

    /**
     * 所属项目，弱引用 {@code qlzg_project.id}，{@code NOT NULL}
     */
    private Long projectId;

    /**
     * 标的编号，弱引用 {@code qlzg_subject.id}，{@code NOT NULL}
     *
     * <p>🔴 与 {@link #projectId} 并存不是冗余：一个项目可以有多个标的
     * （一揽子抵押），而报告是<b>按标的</b>出的。
     * 结果确定行（{@code qlzg_calc_result}）也是按标的查的 ——
     * 出稿时「这个标的当前生效的结论」走
     * {@code QlzgCalcResultMapper#selectLatestBySubjectId}，
     * 🔴 <b>不</b>走 {@code qlzg_calculation.result_value}。
     */
    private Long subjectId;

    /**
     * 模板编号，弱引用 {@code qlzg_template.id}，🔴 <b>仅供列表页展示</b>
     *
     * <p>🔴 可空，而 {@link #templateVersionId} 不可空。
     * 渲染、复现、闸 B 一律看后者，见类注释。
     * 本列存在的唯一理由是列表页少一次 join。
     */
    private Long templateId;

    /**
     * 🔴🔴 模板版本编号，弱引用 {@code qlzg_template_version.id}，{@code NOT NULL}
     *
     * <p>见类注释第一段。
     *
     * <p>🔴 {@code idx_template_version} 就是为本列建的：
     * 模板要删要改之前必须先跑「这一版被哪些报告用了」，
     * 而答案是「用了就不能删」—— 版本行<b>只增不改不删</b>，
     * 与本表的 {@code template_version_id} 一起构成 30 年可复现的两半。
     */
    private Long templateVersionId;

    /**
     * 交付物类型，取值为 {@link QlzgReportTypeEnum} 的三档之一，{@code NOT NULL}
     *
     * <p>🔴 一次评估出<b>两份</b> Word（技术报告 + 结果报告），
     * 所以 §11.17.4 要求平台预置<b>两个</b>公共模板，不是一个。
     * {@code CALC_SHEET} 不走 docx 模板（它要真公式），见枚举。
     */
    private String reportType;

    /**
     * 报告标题，{@code varchar(255)}，{@code NOT NULL}
     */
    private String title;

    /**
     * 🔴 报告状态，取值为 {@link QlzgReportStatusEnum} 的三档之一，见类注释
     *
     * <p>🔴 列是 {@code varchar(32)}，为的是 I30 能直接写进
     * {@code PENDING_REVIEW} / {@code REVIEW_L3_PASSED} 这些更长的值而不用改表。
     * 「枚举是全集、迁移边按模块装配」（§9.4 纪律 4）说的是<b>数据</b>要能读懂，
     * 而这一点由列宽保证，不由 Java 枚举保证。
     */
    private String status;

    /**
     * 🔴 作废理由，服务层强制<b>非空白</b>；未作废的行是 {@code null}
     *
     * <p>🔴 §9.4 纪律 2 的原话是「因为『为什么作废』本身就是审计对象」。
     * 报告作废比项目作废更常见（编号打错、品类选错、委托方换主体要重出、
     * 定稿后发现结论有误），而 R04 的唯一性<b>查全库含 VOIDED</b> ——
     * 作废号永久占用、不得复用。所以「这个号为什么被吃掉」这个问题
     * 只能靠本列回答：应用日志会轮转，而这一列要撑 30 年。
     *
     * <p>🔴 三列（{@link #voidReason} / {@link #voidedAt} / {@link #voidedBy}）
     * 要么全空要么全有，由 {@code QlzgReportServiceImpl#voidReport} 一次写入保证。
     * 与 {@code QlzgProjectDO} 的同名三列是同一个形状 —— 两张宿主的「作废」
     * 在库里长得不一样，比缺列更难认。
     */
    private String voidReason;

    /**
     * 作废时刻。🔴 刻意<b>不复用</b> {@code update_time}
     *
     * <p>「VOIDED 之后这一行再也不会被改」是一条<b>没有任何机制保证</b>的隐式不变量：
     * 将来任何一个批量任务（计量汇总、档案年限回填、I31 的归档扫描）碰了这一行，
     * 「谁在什么时候作废的」就悄悄变成了「谁在什么时候最后碰的」，
     * 而这两列是《资产评估法》第二十六条要求的责任落点。
     */
    private LocalDateTime voidedAt;

    /**
     * 作废操作人（{@code system_users.id}）。🔴 存 user_id 而不是复用 {@code updater}，
     * 理由同 {@link #voidedAt}
     */
    private Long voidedBy;

    /**
     * 当前版本号，从 1 开始
     *
     * <p>🔴 与 {@code qlzg_template_version.version_no} 是<b>两套</b>号，别混：
     * 本列数的是「这份报告改过几次」，那一列数的是「这个模板发过几版」。
     * 一份报告可能从头到尾都用模板的第 3 版，也可能中途换了模板 ——
     * 🔴 中途换模板时本列<b>不</b>重置，因为报告版本的历史是它自己的。
     */
    private Integer versionNo;

    /**
     * 当前版本，弱引用 {@code qlzg_report_version.id}，可空
     *
     * <p>🔴 <b>第一次</b>定稿之前为 {@code null}（还没有任何一版被冻结）；
     * 退回修订之后<b>继续指着上一次交付的那一版</b>，不清空 ——
     * 那正是评估师要对照着改的东西。
     * 它与 {@code qlzg_report_version} 那一行的 {@code version_no}
     * 必须互相指得回来，两次写在<b>同一个事务</b>里 ——
     * 与 {@code QlzgTemplateDO#currentVersionId} 同一条纪律。
     */
    private Long currentVersionId;

    /**
     * 🔴 作业档位，取值为 {@link QlzgWorkModeEnum} 的三档之一，见类注释
     *
     * <p>🔴 MVP 恒写 {@code M0}，且<b>显式</b>写，不靠列默认值。
     */
    private String mode;

    /**
     * Word 交付物文件，弱引用 {@code infra_file.id}，可空
     *
     * <p>🔴 出稿（{@code FINALIZED}）之前可以为空 —— 草稿阶段允许「只填字段、还没渲染」。
     * 闸 A 会在出稿那一刻拦掉空值。
     */
    private Long wordFileId;

    /**
     * Excel 测算成果表文件，弱引用 {@code infra_file.id}，可空
     *
     * <p>🔴 由 I3-e 的 {@code QlzgCalcSheetExporter} 产出
     * （fastexcel + 注解模型 + 真公式 + 单元格级溯源批注），
     * 而 {@link #reportType} 的 {@code CALC_SHEET} 就是给它一个归属。
     */
    private Long excelFileId;

    /**
     * PDF 交付物文件，🔴 MVP 恒为 {@code null}
     *
     * <p>§7.6：Word→PDF 依赖 LibreOffice / Gotenberg，不在 MVP 内，归 I7。
     * 🔴 列<b>现在</b>就建好，是为了让客户从 MVP 升级到 I7 时不需要改表 ——
     * 而改一张已有几百万行的报告表，是要停机的。
     */
    private Long pdfFileId;

    /**
     * 🔴 本报告消耗的 token 成本，{@code decimal(12,6)}，{@code NOT NULL DEFAULT 0}
     *
     * <p>🔴 M0 恒为 0，见类注释。它是 D2 验收的判定列之一，
     * 与 {@code agent_usage_log} 的记录数、{@link #mode} 三者必须同时成立。
     */
    private BigDecimal tokenCost;

    /**
     * 🔴 单份报告的 token 上限，创建时按档位快照，见类注释
     */
    private Integer aiTokenCap;

    /**
     * 🔴 首次进入 {@code FINALIZED} 的时刻，只写一次、永不更新，见类注释
     */
    private LocalDateTime finalizedAt;

    /**
     * 最近一次复核运行，弱引用 {@code qlzg_review.id}（脚本 05 建表），可空
     *
     * <p>🔴 「最近一次」而不是「全部」：全部在 {@code qlzg_review} 里按
     * {@code report_id} 查得到，本列只是让报告详情页少一次查询。
     * I5 交付求值器之前恒为 {@code null}。
     */
    private Long reviewId;

    /**
     * 🔴 报告级复核档位，可空 = 继承项目级；取值为 {@link QlzgReviewModeEnum}
     *
     * <p>🔴 三级配置（机构 → 项目 → 报告）的第 ③ 级，也是<b>最后</b>一级。
     */
    private String reviewMode;

    /**
     * 🔴 报告创建时解析三级配置的结果，之后永不随配置变更而变，见类注释
     *
     * <p>🔴 与 {@link #reviewMode} <b>不是一列的两份拷贝</b>：
     * 前者是「报告自己声明了什么」（可空 = 我没声明，听项目的），
     * 后者是「所以实际生效的是什么」（永不为空，一旦写下就是历史事实）。
     * 只留后者的话，「机构当初是怎么配的」查不出来；
     * 只留前者的话，闸 C 每次都要重算三级继承 —— 而重算的结果会随配置漂移。
     */
    private String reviewModeEffective;

    /**
     * 复核降级留痕，弱引用 {@code qlzg_review_waiver.id}（脚本 05 建表），可空
     *
     * <p>🔴 {@link #reviewModeEffective} 为 {@code OFF} 时<b>必非空</b>，
     * 缺了抛 {@code REVIEW_OFF_UNTRACED}。断言在 I5 的
     * {@code reviewWaiverService.requireTraced()}，但列<b>现在</b>就要写 ——
     * 等 I5 再补，已经产出的那批 OFF 报告就永久缺了留痕，而缺留痕不报错。
     */
    private Long reviewWaiverId;

    /**
     * 🔴 是否走了非 ENFORCE 通道，{@code ADVISORY} 与 {@code OFF} 都是 1
     *
     * <p>🔴 由 {@link QlzgReviewModeEnum#bypassesGateC()} 从
     * {@link #reviewModeEffective} 派生，<b>不接受前端提交</b> ——
     * 让调用方自己填这一列，等于让他自己决定闸 C 拦不拦。
     */
    private Boolean gateCBypassed;

    /**
     * 放行时那一次 {@code qlzg_review} 的 id，可空
     *
     * <p>🔴 {@link #gateCBypassed} 为真且 {@code ADVISORY} 档时<b>应当</b>非空 ——
     * ADVISORY 是「规则照跑、只是不拦」，跑过就有那一次运行。
     * {@code OFF} 档时为 {@code null} 是对的（规则没跑），
     * 它的留痕在 {@link #reviewWaiverId} 上。
     * 🔴 两档在 {@link #gateCBypassed} 上同为真、在这里分岔，
     * 所以这两列<b>不能</b>互相推导。
     */
    private Long gateCBypassedRunId;

    /**
     * 签章记录，弱引用 {@code qlzg_sign.id}，🔴 MVP 恒为 {@code null}（签章归 I30）
     */
    private Long signId;

    /**
     * 归档记录，弱引用 {@code qlzg_archive.id}，🔴 MVP 恒为 {@code null}（归档归 I31）
     */
    private Long archiveId;

    /**
     * 🔴 剩余未闭合占位符数，{@code > 0} 则闸 B 阻断出稿（{@code REPORT_PLACEHOLDER_REMAINING}）
     *
     * <p>🔴 数的是 {@code qlzg_report_field.placeholder} 这一列里没被闭合的
     * （模板里有 {@code {{x}}} 而字段清单里没有 x，或反过来）。
     * 闸 B 的三道检查（正向 / 反向 / 真渲染）见
     * {@code QlzgPlaceholderClosureStatusEnum} 的类注释 ——
     * 🔴 那三道是对<b>模板</b>的，本列是对<b>这一份报告</b>的：
     * 模板闸 B 过了，报告仍可能因为「这个标的没有某个字段值」而留下未闭合的占位符。
     * 两者都拦，缺一个的表现都是「客户拿到的 Word 上印着
     * {@code {{building_area}}}」。
     *
     * <p>🔴 {@code NULL} = 这一份产物<b>还没被数过</b>（新建、还没成文），
     * {@code 0} = 数过了且一个都不剩。三列这套语义的来由、以及定稿闸对 {@code NULL}
     * <b>不放行</b>（{@code REPORT_COMPOSE_COUNTS_UNMEASURED}）的理由，
     * 集中写在 {@link #placeholderScanHits} 那一节。
     * <p>⚠️ 但本列<b>不被</b>脚本 31 清成 {@code NULL}：它是三列里唯一一列自脚本 04 建表起就在的，
     * 成文那一次 UPDATE 一直无条件写它，所以 {@code word_file_id} 非空的行上它<b>基本</b>是真值 ——
     * 清它等于把唯一一份确实知道的测量也丢掉。唯一的例外是成文于 I5-b 之前的行
     * （那次 UPDATE 是 I5-b 加的），而那一批必然也在脚本 21 / 23 之前，
     * 后两列一律是 {@code NULL}，闸是「任一为空即拦」，照样拦得住。
     */
    private Integer placeholderRemaining;

    /**
     * 🔴 成文时用 {@code QlzgPlaceholderScanner} 对<b>渲染产物</b>扫出的占位符出现次数，
     * {@code NULL} 表示这一份产物<b>从来没被扫过</b>
     *
     * <p>它是 R10 的<b>第二个</b>判据：{@code report.placeholderRemaining == 0
     * && report.placeholderScanHits == 0}，对应 V5 §11.9 R10 判定要点的两半
     * （「{@code placeholder_remaining == 0}，且全文扫 {@code \{\{?[\w.]+\}?\}} 无残留」）。
     *
     * <h4>🔴 为什么两个探测器都要留</h4>
     * {@link #placeholderRemaining} 数的是 {@code QlzgDocxRenderer.residuals()}，
     * 它认的是 <b>poi-tl 的语法</b>；本列数的是 scanner 的 B 遍，
     * 认的是<b>人眼看得见的 {@code &#123;&#123;} / &#125;&#125;} 配对</b>。
     * 两套是<b>互不相同</b>的识别逻辑，而 {@code QlzgPlaceholderScanner} 的类注释
     * 已经实测出前者的盲区：{@code &#123;&#123;building-area&#125;&#125;}（连字符）、
     * {@code &#123;&#123; right_type &#125;&#125;}（空格）、
     * {@code &#123;&#123;building_area&#125;}（少一个右括号）三者 poi-tl <b>都扫不到</b>，
     * 渲染后原样印在法定报告上，且不抛异常、不打日志。
     * 🔴 所以 {@link #placeholderRemaining} 单独为 0 <b>不能</b>证明纸上没有占位符。
     *
     * <h4>🔴 为什么持久化而不是在复核期重扫</h4>
     * 复核期重扫要把已出稿的 docx 从对象存储读回来再开一次 {@code XWPFDocument}。
     * 让规则引擎依赖文件存储是错的：复核本该是纯库内计算，
     * 一旦要下载文件，「预览」这个动作的耗时与失败面就与存储可用性命绑在一起了 ——
     * 而预览是评估师<b>边写边改</b>时随时要跑的那一个（§11.9.1 末尾那段）。
     *
     * <h4>🔴 三列的 {@code NULL} 语义集中写在这一节 —— {@code NULL} 是「没数过」，不是 0</h4>
     * 本列由脚本 21 后加，加列时是 {@code NOT NULL DEFAULT 0}。于是那个脚本跑下去的<b>那一刻</b>，
     * 库里已经存在的每一行都拿到一个<b>看起来像测量结果</b>的 0，
     * 而它们的 docx 从来没被 scanner 扫过。脚本 23 补 {@link #valueMissingCount} 时
     * 又踩了同一个坑，而它自己的第 2.2 节把这一批存量的处置交给了 I6 —— 就是脚本 31 与本节。
     *
     * <p>🔴 那个假 0 会一路放行，<b>全程 200 无异常</b>：定稿的闸 B 原先写的是
     * {@code == null ? 0}，R10 的事实装载写的是 {@code zeroIfNull(...)}，
     * 两边都替它宣称「干净」；一份纸上印着 {@code {{building-area}}}
     * 或「【缺值】total_price」的报告就此定稿，到 I31 还要被归档 15 / 30 年。
     *
     * <p>🔴 所以脚本 31 把三列都放开成<b>可空</b>：{@code NULL} = 没有这一份产物的测量记录，
     * {@code 0} = 测过了、一个都没有。定稿闸对 {@code NULL} <b>不放行</b>
     * （{@code REPORT_COMPOSE_COUNTS_UNMEASURED}），出路只有<b>重新成文一次</b> ——
     * {@code QlzgReportMapper#updateComposeCounts} 无条件把这几列一次 UPDATE 写完，
     * 所以成文之后 {@code NULL} 必然消失，不需要任何人工判断。
     *
     * <p>📌 脚本 43 又并进来两列（{@link #emptyPlaceholderCount} / {@link #markMissingCount}，
     * R55 的两个判据），它们<b>生下来就可空</b>，所以本节这套 {@code NULL} / {@code 0} 的语义
     * 对<b>五列</b>同时成立，那两列的注释里就不再抄一遍。
     * 🔴 而它们的存量行是 {@code NULL}（不是脚本 21 / 23 那种假 0），后果<b>更重</b>：
     * 装载器同样走 {@code zeroIfNull}，而 R55 的 expr 是 {@code == 0}，
     * 于是「没测过」与「纸上干净」在 env 里长得一模一样，R55 会对全部存量报告<b>恒绿</b>。
     * 这两列因此<b>必须</b>一起进定稿那道 NULL 闸，缺一列就是一个静默的恒绿 BLOCK。
     *
     * <p>⚠️ 代价，而且是<b>刻意</b>接受的：脚本 31 分不清「脚本 21 之后成文、真的数出 0」
     * 与「脚本 21 之前成文、0 是 DEFAULT」（{@link #composeStale} 与 {@link #wordFileId}
     * 对两种行都一样，{@code qlzg_report_version} 的时间戳也没有可比的基线 ——
     * 脚本什么时候在哪个库上跑过，没人记），所以它把存量行的<b>后两列一律</b>清成 {@code NULL}，
     * 少数几份确实干净的报告在界面上会从「0 个」变成「—」。
     * 两个方向里只有一个是安全的：把「没数过」显示成「0 个」会让界面与闸<b>一起</b>放行
     * 一份可能印着半成品的法定报告（不可逆的合规事故），
     * 而反过来只是少说一句我们已经知道的话 ——
     * 且已经 {@code FINALIZED} 的行不再有任何闸读这三列（定稿只走 {@code DRAFT} 那一条边），
     * 还是 {@code DRAFT} 的行本来就要重新成文才能定稿。
     *
     * <p>⚠️ 新建（还没成过文）的报告上这几列也都是 {@code NULL}，不是 0：
     * 一份还不存在的 Word 上没有东西可数，说「0 个」等于宣称数过了。
     * 前端 {@code valueMissingText} / {@code placeholderRemainingText} 对 {@code null}
     * 一律返回破折号（那两个分支在脚本 31 之前是<b>不可达</b>的，因为列是 {@code NOT NULL}），
     * 而定稿走不到这里 —— 它先被 {@code REPORT_WORD_FILE_MISSING} 拦下。
     *
     * <p>⚠️ R10 的事实装载<b>仍然</b>是 {@code zeroIfNull(...)}，脚本 31 刻意没改它：
     * 诚实的改法是换成 {@code -1} 这个「看得出来的假值」（与同一个 loader 里
     * {@code report.reportToBaseDays} 缺日期时给 -1 的既有手法一致），R10 就会 BLOCK 而不是恒过；
     * 但 R10 的 {@code message_template} 会把那个数原样渲进命中说明，
     * 评估师读到的是「仍有 -1 个模板占位符未闭合」，而他要找的其实不是占位符、
     * 是「这份产物没被扫过」—— 改文案就要动脚本 07 的 48 条种子，
     * 而那份种子被 {@code QlzgSeedRulePinTest} 钉住。留着它的后果可控：
     * 闸 B 已经 fail closed，这类报告<b>定不了稿</b>；R10 在预览下仍然显示通过，
     * 而评估师一旦照报错重新成文，三列就都有真值了，那个绿勾也就名副其实了。
     *
     * <p>📌 脚本 21 第 2 节补的列。在此之前 scanner 在成文流程里
     * <b>只被用来扫模板</b>，从没扫过产物 —— 它算出来的东西被丢掉了。
     * 脚本 31 把它改成可空，并清掉存量行上那个假 0。
     */
    private Integer placeholderScanHits;

    /**
     * 🔴 成文时<b>取不到值</b>的模型键个数，{@code NULL} 表示这一份产物<b>从来没被数过</b>。
     * 它们在渲染产物上显示为 {@code 【缺值】field_key} 或 {@code 【未映射】占位符名}
     *
     * <h4>🔴 为什么闸 B 那两个计数器<b>数不到</b>它，于是必须有第三个</h4>
     * {@code QlzgReportRenderModel} 刻意把缺值标记写成<b>不带花括号</b>的形状，理由写在它的类注释里：
     * 带了花括号的话「缺值」与「渲染器没认出来的占位符」会混成同一个数，
     * 而两者的修法完全不同（前者去填值，后者去改模板）。
     * 那个决定是对的 —— 但它的<b>代价</b>是闸 B 的两个探测器
     * （{@link #placeholderRemaining} 认 poi-tl 语法、{@link #placeholderScanHits} 认花括号配对）
     * <b>都认不出它</b>。于是 {@code QlzgReportRenderModel.Result#missing()} 在成文流程里
     * 曾经<b>只被 log.warn、从不落库</b>，后果是：
     * <p>一份 {@code total_price} / {@code unit_price} / {@code building_area} 三格全空的报告，
     * 成文之后两个占位符计数都是 0 → R10 的 expr 通过 → 定稿的闸 B 那一道通过 →
     * 一份纸上印着「【缺值】total_price」的法定报告被定稿、被归档 30 年，<b>全程无异常</b>。
     *
     * <h4>🔴 为什么它是一道<b>闸</b>而不是一条<b>规则</b></h4>
     * 做成规则的话它就跟着复核档位一起松掉了，而 {@code QlzgReportServiceImpl#finalizeReport}
     * 里那条注释已经把边界说清了：「ADVISORY / OFF 档下 R10 不拦人，
     * 而出稿期的闸 B 是产品自己的闸，不该跟着机构的复核配置一起松掉」。
     * 缺值同理，而且更硬 —— 机构可以把复核降到 ADVISORY，
     * 但<b>没有任何一种机构内控配置</b>应该允许交付一份印着「【缺值】」的报告。
     * <p>⚠️ 也<b>不</b>并进 R10：R10 的文案是「仍有 N 个模板占位符未闭合，请搜『{{』」，
     * 而缺值那一份纸上<b>一个花括号都没有</b>，评估师照提示搜不到任何东西。
     *
     * <p>🔴 数的是<b>去重后的模型键</b>，不是纸面出现次数：一个 {@code {{建筑面积}}}
     * 在四十页里出现十次只算 1。作为闸的判据这没有影响（{@code > 0} 即拦），
     * 但界面文案<b>不要</b>说成「纸上有 N 处」—— 给评估师看的是
     * {@code QlzgReportComposeRespVO#missing} 那份<b>名字清单</b>，这个数只是「有几件事要做」。
     *
     * <p>⚠️ 它含<b>两类</b>，与 {@code Result#missing} 的注释一致：已映射但取不到值的（记
     * {@code field_key}）与根本没映射的（记占位符名）。两类的修法不同，
     * 但在「这份报告能不能交出去」这个问题上答案相同，所以合成一个计数。
     *
     * <p>⚠️ {@code NULL} = 这一份产物<b>从来没被数过缺值</b>，{@code 0} = 数过了且一格都不缺，
     * 定稿闸对 {@code NULL} <b>不放行</b>。这一整套语义、它的来由（脚本 23 同样用了
     * {@code NOT NULL DEFAULT 0}，存量行于是拿到一个假 0）、脚本 31 清存量行的代价，
     * 以及为什么 R10 那一侧<b>没有</b>跟着改，全部集中写在
     * {@link #placeholderScanHits} 那一节 —— 两列踩的是同一个坑，理由不抄两遍。
     *
     * <p>📌 脚本 23 补的列；脚本 31 把它改成可空并清掉存量行上的假 0。
     */
    private Integer valueMissingCount;

    /**
     * 🔴 成文产物上印出来的<b>空占位符</b>处数：冒号后面紧跟句读（{@code 实际查勘地址为：。}）。
     * {@code NULL} 表示这一份产物<b>从来没被数过</b>
     *
     * <h4>🔴 为什么 {@link #valueMissingCount} 数不到它</h4>
     * 那一列数的是<b>模型键</b>：某一格在 {@code qlzg_report_field} 里没有值。
     * 而参照件里那处 {@code 实际查勘地址为：。} 的模型值<b>不是空的</b> ——
     * 它是一整句话术，句尾那个位置本来就该由别的字段补上，而那个字段没被绑进来。
     * 于是模型侧一切正常、纸上留了一个空位，
     * 🔴 而这正是「交付给客户的报告在自己内部说谎」那一族里最不像缺陷的一种：
     * 它连一个标记都没印，读者只会以为是排版漏了一行。
     *
     * <p>🔴 判据是<b>纸面</b>的（在渲染产物上数标点形状），不是模型的。
     * 刻意<b>不</b>判「段落以冒号结尾」：{@code 评估假设如下：} 是完全合法的写法，
     * 判它会让每一份报告都命中，而一条恒红的检查会被要求关掉。
     * 扫描器是 {@code QlzgRenderResidueScanner}，与 {@link #markMissingCount} 同一趟。
     *
     * <p>⚠️ {@code NULL} 与 {@code 0} 的区别、以及定稿闸对 {@code NULL} 不放行这一整套语义，
     * 集中写在 {@link #placeholderScanHits} 那一节 —— 五列踩的是同一个坑，理由不抄两遍。
     *
     * <p>📌 脚本 43 补的列，R55（BLOCK）读它。在此之前纸面上的空占位符
     * <b>既不拦定稿、也没有任何一条规则看它</b>。
     */
    private Integer emptyPlaceholderCount;

    /**
     * 🔴 成文产物上 {@code 【缺值】} 与 {@code 【未映射】} 两个标记的<b>纸面出现次数</b>。
     * {@code NULL} 表示这一份产物<b>从来没被数过</b>
     *
     * <h4>🔴 与 {@link #valueMissingCount} 的差别不是重复，是<b>取样面</b></h4>
     * 那一列数的是<b>去重后的模型键个数</b>，而 {@code QlzgReportRenderModel#putTable}
     * <b>只在整张表为 null / 空时</b>才往 {@code missing} 里加一条 ——
     * 🔴 于是一张 22 行、其中 9 格印着 {@code 【缺值】} 的表，对那一列的贡献是 <b>0</b>。
     * 14 张表里 8 张是标签驱动的，而 {@code QlzgReportTableBuilder} 的 javadoc 承诺
     * 「键写错就印【缺值】，R55（BLOCK）会抓住」—— 本列就是让那句承诺成立的那一半。
     *
     * <p>🔴 所以本列<b>必须</b>数表格单元格（含嵌套表），只扫段落的话那句承诺仍然是空的。
     * 这也是它与 {@link #placeholderScanHits} 不合并的理由：那一个认花括号、
     * 这两个标记刻意<b>不是</b>花括号形状（理由写在 {@code QlzgReportRenderModel} 的类注释里），
     * 于是两个探测器在纸上找的是完全不同的东西。
     *
     * <p>⚠️ 数的是<b>出现次数</b>不是「有几格」：同一个标记在四十页里出现十次就是 10。
     * 与 {@link #valueMissingCount} 刻意不同口径 —— 那一列回答「有几件事要做」，
     * 这一列回答「纸上有几处要改」，而 R55 的命中说明是给评估师拿着去 Word 里找的。
     *
     * <p>⚠️ {@code NULL} 与 {@code 0} 的区别见 {@link #placeholderScanHits} 那一节。
     *
     * <p>📌 脚本 43 补的列，R55（BLOCK）读它。
     */
    private Integer markMissingCount;

    /**
     * 🔴 成文之后字段值<b>又改过</b>：{@code 0} 那份 Word 就是库里的值，{@code 1} 不是
     *
     * <p>改字段值置 1（{@code QlzgReportFieldServiceImpl} 的
     * {@code insertField} / {@code updateField}，即 {@code saveFieldValue} 的两半，
     * {@code insertPhrase} 经它一并覆盖），成文成功置 0，
     * 定稿要求它是 0（{@code REPORT_COMPOSE_STALE}）。
     * 🔴 {@code confirmField} <b>不</b>置 1：采纳一个标红不改值，
     * 渲染出来的是同一个字。
     *
     * <p>🔴 没有这一列的话，定稿的那几道闸会<b>全绿</b>而交付物在说谎：
     * 评估师成文 → 看到 Word 里某个数不对 → 回左栏改了那一格 → 直接点定稿。
     * 此时 {@link #wordFileId} 指向的是<b>改之前</b>渲染的那份 docx，
     * {@link #placeholderRemaining} 也是那一次扫出来的 0 ——
     * 纸上的数与 {@code qlzg_report_field} 里的值不是同一个，而全程 200 无异常，
     * 界面上那份 Word 的下载按钮照常亮着。
     *
     * <p>🔴 I5 的 R07（中文大写与数字一致）<b>抓不到</b>它：R07 比的是同一份
     * docx 里的两处，两处都来自那次陈旧的渲染，自洽得很。
     *
     * <p>⚠️ 刻意<b>不用</b>「改值就把 {@link #wordFileId} 清成 NULL」这个替代方案：
     * 清了之后评估师连「我刚才看到的那一份」都下载不到了，
     * 而他要做的恰恰是对着那一份找哪里不对；
     * 且清列会让 {@code infra_file} 里那一行变成没有任何宿主引用的孤儿，
     * I6 的对账会把它报出来。
     */
    private Boolean composeStale;

    /**
     * 🔴 机构自定义属性，见类注释最后一段
     *
     * <p>典型键：「报告使用限制备注」「内部归档号」「是否需要英文版」。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> extJson;

}
