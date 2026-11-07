package cn.enlev.ainb.module.qlzg.dal.dataobject.project;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgProjectStatusEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 评估项目 DO —— {@code qlzg_project}
 *
 * <h3>🔴 {@link #projectNo} 由服务端发号器生成，不接受前端传入</h3>
 * 与 {@code qlzg_material.upload_batch_no} 是同一条纪律的两个实例：
 * <b>凡是「用来证明某件事发生过几次」的编号，都不能由客户端指定。</b>
 * 项目编号在机构内唯一（{@code uk_tenant_project_no}），是委托合同、报告、档案三处交叉引用的锚点，
 * 让前端填就等于让前端决定「这两单是不是同一单」。
 *
 * <h3>🔴 三个 {@code is_*} flag 是闸口的输入，不是描述性字段</h3>
 * {@link #isStatutory} → G-02 签字资质（法第 28 条：两名以上评估师承办）与档案年限（15 / 30）；
 * {@link #isSecuritiesBusiness} → G-01 证券备案办法第 3 条八类；
 * {@link #isStateOwned} → G-05…G-08 国资闸口。
 * 立项时强制声明，<b>不允许留空后补</b> —— 留空的项目会一路跑到出稿才发现资质不够，
 * 而那时报告已经写完了。
 *
 * <p>⚠️ 但 {@code is_statutory} 是<b>客户自己填的 flag</b>，所以 V5 撤回了 V4 的
 * 「{@code is_statutory=1} 时代码强制复核档位为 ENFORCE」那条硬锁
 * （错误码 {@code REVIEW_MODE_LOCKED_STATUTORY} 编号保留不复用）：
 * 硬锁只拦住诚实的人，想绕的填 0 即可，<b>它是剧场不是控制</b>。
 * 真正的约束是「不可关闭的告知 + 必须勾选确认 + {@code ack_text} 逐字快照 + 一次一行留痕」
 * （{@code qlzg_review_waiver}，I5）。
 *
 * <h3>🔴 {@link #extJson} 与 {@code reviewMode} 那类静态列是两种东西</h3>
 * 静态列由平台定义、改一个要发版、规则读得到；扩展字段由机构定义、加一个不发版、
 * 规则<b>永远</b>读不到。判据与说明见 {@code QlzgClientDO#extJson}（正本）。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_project", autoResultMap = true)
@KeySequence("qlzg_project_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgProjectDO extends TenantBaseDO {

    private Long id;

    /**
     * 项目编号，机构内唯一。🔴 服务端发号器生成，不接受前端传入
     */
    private String projectNo;

    /**
     * 项目名称
     */
    private String projectName;

    /**
     * 委托方编号，关联 {@code qlzg_client.id}
     */
    private Long clientId;

    /**
     * 品类码，关联 {@code qlzg_category.category_code}
     *
     * <p>🔴 引用的是<b>裸 varchar 码</b>而不是 id：{@code qlzg_project} / {@code qlzg_task} /
     * {@code qlzg_phrase} / {@code qlzg_feedback} / {@code qlzg_progress_stage} 全都这么引用，
     * 所以 {@code category_code} 的唯一键<b>不含 tenant_id</b>（码空间必须全局唯一，
     * 否则 {@code category_code='X'} 在跨表 join 时是歧义的）。
     */
    private String categoryCode;

    /**
     * 评估目的（字典项）
     *
     * <p>🔴 命中国资 12 号令第 6 条的经济行为会自动触发国资闸口 G-05…G-08，
     * 所以它不是自由文本。
     */
    private String purpose;

    /**
     * 价值类型：市场价值 / 抵押价值 / 清算价值 / 投资价值 / 在用价值 …
     *
     * <p>→ R24「须给理由与定义」
     */
    private String valueType;

    /**
     * 🔴 评估基准日
     *
     * <p>必填（{@code PROJECT_BASE_DATE_REQUIRED}）。它决定两件事：
     * ① 参数快照取哪一版（{@code qlzg_param_snapshot} 的口径冻结）；
     * ② 准则有效性判定的比对时点（G-04）。
     * 国资项目还从它起算 8 个月核准窗口（12 号令第 14 条 → 闸 G-06）。
     *
     * <p>🔴 测算路径上的时间<b>只能从这里取</b>，不得用 {@code System.currentTimeMillis()}
     * —— 那是 D5「同输入两次跑结果 bit 级一致」的第 3 条硬约束（测试 #42 会扫源码断言）。
     */
    private LocalDate baseDate;

    /**
     * 报告日。→ R30；也是 G-04 准则有效性校验的比对时点
     */
    private LocalDate reportDate;

    /**
     * 🔴 是否法定评估（法第 3 条）。立项时强制声明
     */
    private Boolean isStatutory;

    /**
     * 🔴 是否命中证券备案办法第 3 条八类 → 闸 G-01
     */
    private Boolean isSecuritiesBusiness;

    /**
     * 🔴 是否涉及国有资产 → 闸 G-05…G-08
     */
    private Boolean isStateOwned;

    /**
     * 委托合同文件，弱引用 {@code infra_file.id}（〔2017〕33 号）
     *
     * <p>🔴 弱引用是刻意的：不建外键、不级联删除。文件被删掉之后本列<b>照样保留原值</b>，
     * 否则账上会出现一个空洞，而空洞是<b>无法与「本来就没这份合同」区分</b>的。
     */
    private Long contractFileId;

    /**
     * 评估收费。🔴 与 §1.9 的计量成本一起构成单项目毛利
     */
    private BigDecimal feeAmount;

    /**
     * 归属部门（数据权限过滤用，{@code idx_owner_dept}）
     */
    private Long ownerDeptId;

    /**
     * 项目负责人
     */
    private Long ownerUserId;

    /**
     * 🔴 承办评估专业人员 ID 列表，长度必须 ≥ 2
     *
     * <p>法第 27 条 → R13；不足时抛 {@code PROJECT_APPRAISER_TOO_FEW}。
     * 法定评估还要求其中至少两名是持证「评估师」（法第 28 条 → G-02，
     * {@code APPRAISER_NOT_QUALIFIED_FOR_STATUTORY}）—— 那是 I1 之后
     * {@code qlzg_org_appraiser} 落地时才能判的，本列只存 id。
     *
     * <p>🔴 用 {@code List} 不用 {@code Set}：列表顺序就是报告署名的顺序。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Long> appraiserUserIds;

    /**
     * 项目状态，枚举 {@link QlzgProjectStatusEnum}
     *
     * <p>🔴 其中 REVIEWING / SIGNED / ARCHIVED 三个值属于可被整块关掉的模块，
     * 所以<b>不要</b>把任何门禁挂在它们上面（架构守卫 A3）。
     */
    private String status;

    /**
     * 🔴 程序是否受限（〔2018〕35 号第七条）
     *
     * <p>→ R26 强制披露；R48（案例召回 1–2 条）也走这里。
     */
    private Boolean procedureLimited;

    /**
     * 受限情况、处理方式及对结论的影响
     *
     * <p>🔴 三段都要写，R26 校验非空 → {@code PROJECT_PROCEDURE_LIMIT_REASON_REQUIRED}。
     * 只写「程序受限」四个字等于没写 —— 监管要看的是「你怎么处理的、对结论有什么影响」。
     */
    private String procedureLimitReason;

    /**
     * 🔴 项目级复核档位：ENFORCE / ADVISORY / OFF
     *
     * <p>可空 = 继承机构级配置（{@code qlzg_org_review_config}）；非空则覆盖。
     * 这是三级可配置的第 ② 级（§11.9.2.1，I5 落地）。
     *
     * <p>⚠️ I1 只建列不实现档位逻辑 —— 复核引擎在 I5。
     */
    private String reviewMode;

    /**
     * 作废原因。仅 {@code status = VOIDED} 时非空，由 Service 层强制非空白
     *
     * <p>🔴 列本身可空是刻意的：未作废的项目是绝大多数，给它们存一个空字符串是噪音。
     * 「可空 ⇒ 可以不填」这件事由 {@code voidProject} 挡住，不由 DDL 挡。
     *
     * <p>🔴 为什么不复用 {@code TenantBaseDO} 的 {@code update_time} / {@code updater}：
     * 那两列要能替代，前提是「VOIDED 的行此后永不再被触碰」这个<b>没人强制的不变量</b>。
     * 而任何一个未来会碰这一行的批处理（计量汇总、档案年限回填）都会静默地把
     * 「谁在什么时候作废的」变成「谁最后碰过它」—— 而它是法第 26 条的责任锚点，
     * 要跟着档案活 30 年。两个可空列换一个隐含不变量，值。
     */
    private String voidReason;

    /**
     * 作废时间。与 {@link #voidReason} / {@link #voidedBy} 同一次写入，三列要么全空要么全有
     */
    private LocalDateTime voidedAt;

    /**
     * 作废操作人。🔴 存 user_id 而不是复用 {@code updater}，理由同 {@link #voidReason}
     */
    private Long voidedBy;

    /**
     * 机构自定义扩展字段，事实源 {@code qlzg_field_def}
     *
     * <p>🔴 「三个永远」「为什么字段名与 VO 上的 {@code ext} 不同名」「历史数据怎么回填」
     * 三件事写在 {@code QlzgClientDO#extJson} 的注释里，那里是正本。
     *
     * <p>项目是机构的<b>管理单元</b>，每家的立项口径都不一样（所长批号 / 招投标编号 / 回款状态），
     * 所以这一列在五个宿主里被用得最多 —— 也正因为如此，它是「加字段不发版」这个卖点
     * 唯一能被立刻验证的地方。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> extJson;

}
