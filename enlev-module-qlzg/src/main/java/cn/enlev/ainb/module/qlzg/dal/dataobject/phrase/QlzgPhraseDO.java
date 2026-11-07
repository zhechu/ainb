package cn.enlev.ainb.module.qlzg.dal.dataobject.phrase;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgPhraseReviewStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgPhraseSourceEnum;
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
 * 话术 DO —— {@code qlzg_phrase}（🔴 M0 还能「快」的关键机制）
 *
 * <h3>🔴 话术是 M0 唯一能替代「AI 写段落」的东西</h3>
 * §11.6.6 列了 M0 <b>做不到</b>的四件事，其中「自动写段落」归 M2（I9），
 * 而 M0 的替代方案就是本表：把机构写好的、带准则条款号的段落存起来，
 * 按标的属性<b>自动排到最前</b>，评估师点一下就插进正文。
 * 🔴 这不是「文本片段库」—— 它是 §20 里唯一能把「一份报告的工时」
 * 从 3 天压到 4 小时的机制，也是「越用越便宜」的落点。
 *
 * <h3>🔴 {@link #content} 用<b>单</b>花括号 {@code {field_key}}，模板用<b>双</b>花括号</h3>
 * 两套语法<b>刻意不同</b>，而混用会产生一个很难认的 bug：
 * <ul>
 * <li>模板 docx 里是 {@code {{building_area}}}（poi-tl 原生语法，§11.17.2）；</li>
 * <li>话术正文里是 {@code {building_area}}（本模块自己的替换语法，插入时替换成标的的字段值）。</li>
 * </ul>
 * 🔴 评估师从模板里<b>复制</b>一段带 {@code {{x}}} 的文字进话术库是很自然的操作，
 * 而朴素的 {@code content.replace("{building_area}", "1200")} 会把
 * {@code {{building_area}}} 变成 {@code {1200}} ——
 * 多出来的那对花括号是 poi-tl 的定界符，被吃掉一半之后，
 * 渲染出来的报告正文里印着一个 <b>{@code {1200}}</b>。
 * 🔴 处置在 I4-c 的替换器：只替换<b>恰好一层</b>花括号、且整段匹配的键，
 * 遇到 {@code {{...}}} 一律<b>原样保留并报一条 WARN</b>（提示「这里可能是从模板复制来的」）。
 * 静默替换与静默保留都是错的：前者产出 {@code {1200}}，后者让评估师以为占位符生效了。
 *
 * <h3>🔴 {@link #triggerExpr} 的匹配在 <b>Java</b> 里做，不在 SQL 里做</h3>
 * §11.6.2 的打分公式要求「命中键数 × 10」排第一，
 * 而 {@code JSON_CONTAINS} 用不上索引 —— 按品类 + 章节先把候选集捞回来
 * （走 {@code idx_candidate}），再在内存里逐条比对 {@code triggerExpr}。
 * 🔴 启动时把全部话术的 {@code triggerExpr} 反序列化成 {@code Map} 缓存，
 * 变更时失效。56 条种子 × 十几家机构，量级完全放得下。
 *
 * <h3>🔴 打分公式只在一处，本 DO <b>不</b>提供 {@code scoreBonus()}</h3>
 * 五项（命中键数 ×10、{@code ln(usage_count+1)} ×3、本机构 +5、
 * {@code FROM_AI_EDITED} +2、未审核 −1000）全部由 I4-c 的打分器实现。
 * 拆到 DO 上的后果是「一个公式写在五个地方」，
 * 而权重改漏一处的表现是<b>排序悄悄变了</b>，不报错、也没有测试会红。
 *
 * <h3>🔴 排序结果<b>必须可解释</b></h3>
 * §11.6.2 要求候选列表能回答「为什么它排第一」：
 * 「因为：权利类型=划拨 · 目的=抵押 · 本机构用过 37 次」。
 * 🔴 一个只给分不给理由的排序，评估师不会信 ——
 * 而他不信的结果是<b>自己搜</b>，那本表就白建了。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_phrase", autoResultMap = true)
@KeySequence("qlzg_phrase_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgPhraseDO extends TenantBaseDO {

    /**
     * {@code tenant_id} 为这个值时表示平台公共话术（56 条种子灌的就是这类行）
     *
     * <p>🔴 与 {@code QlzgReviewRuleDO#TENANT_ID_PLATFORM} 是同一个约定，
     * 但<b>刻意各留一份常量</b>：两张表的「平台行」是两件独立的事，
     * 共用一个常量会让「改掉其中一个」看起来像「两个都改了」。
     */
    public static final Long TENANT_ID_PLATFORM = 0L;

    private Long id;

    /**
     * 话术名称，{@code varchar(255)}，{@code NOT NULL}
     *
     * <p>🔴 它是候选列表里<b>唯一</b>能被扫读的东西 ——
     * 评估师在 14 节 × 若干条话术里找一条，靠的是名字而不是正文。
     * 所以名字要写「划拨土地使用权限制」而不是「话术 3」。
     */
    private String phraseName;

    /**
     * 挂在哪个品类，可空 = 通用，弱引用 {@code qlzg_category.category_code}
     *
     * <p>🔴 存的是<b>码</b>不是 id，与 {@code qlzg_param.category_code} 同一条口径：
     * 码空间全局唯一（{@code uk_category_code} 不含 {@code tenant_id}），
     * 而 id 在每个环境都不一样 —— 话术是要<b>随种子脚本跨环境流转</b>的。
     */
    private String categoryCode;

    /**
     * 挂在哪个章节位置，可空 = 不限，弱引用 {@code section_schema} 节点的 {@code code}
     *
     * <p>🔴 与 {@code qlzg_report_section.section_code} 是同一个码空间
     * （{@code S07-1} 这种）。
     * 🔴 可空的话这条话术在<b>所有</b>章节的候选列表里都出现 ——
     * 那是「通用话术」的正确语义，不是漏填。
     * 但一条既无品类又无章节的话术，等于在每一个候选列表里都占一行，
     * 而 56 条种子里<b>没有</b>这种行。
     */
    private String sectionCode;

    /**
     * 🔴 话术正文，{@code text}，支持单花括号 {@code {field_key}} 占位符，见类注释
     */
    private String content;

    /**
     * 引用的准则条款号，{@code varchar(64)}，可空，如「〔2018〕35 号 第二十条」
     *
     * <p>🔴 它是<b>弱引用</b>，不是 {@code qlzg_standard_clause} 的外键 ——
     * 后者归 I30（准则与监管已移出 MVP，号段 1-042-013 先占住）。
     * 弱引用的代价是「条款号写错不会报错」，收益是<b>现在就能用</b>：
     * 话术是 M0 唯一能替代「AI 写段落」的东西（见类注释），
     * 而一段没有条款号的免责声明在质询现场等于没写。
     * 等 I30 落地之后再把它换成真外键，届时存量行要做一次校验回填。
     *
     * <p>🔴 与 {@code QlzgPhraseSourceEnum#FROM_AI_EDITED} 上那条注释指的是同一列
     * （{@code clause_ref}），而这一列在 {@code qlzg-07-seed-rules.sql} 里
     * <b>并不存在</b> —— 那个脚本第 644 行还引用了一个同样不存在的
     * {@code phrase_type=DISCLOSURE}。两列都由脚本 19 补 / 明确不补：
     * {@code clause_ref} 补上（本字段），{@code phrase_type} <b>不补</b> ——
     * 它只服务于「把 {@code QlzgCaseDisclosureBuilder} 的模板搬进话术库」那件事，
     * 而那件事已推迟（两处披露文本现在都是 Java 常量、能正常工作，
     * 且搬过来之后 {@code review_status} 得先是 {@code APPROVED} 才进得了候选，
     * 平台无权自己批准，见 {@code QlzgPhraseMapper#markReviewed}）。
     */
    private String clauseRef;

    /**
     * 从 {@link #content} 里解析出的占位符清单
     *
     * <p>🔴 <b>发布时解析，运行时不重算</b>：解析结果要与「这个 {@code field_key}
     * 在品类 schema 里存不存在」一起校验（{@code PHRASE_TRIGGER_EXPR_INVALID} 那一族），
     * 而校验只在写路径上做。运行时重算的话，品类 schema 改了之后
     * 一条老话术会<b>突然</b>开始报「未知占位符」，而它昨天还是好的。
     *
     * <p>🔴 用 {@code List<String>} 而不是 {@code Set}：顺序有语义
     * （正文里第一次出现的顺序），而 MySQL 的 {@code json} 数组保序、对象不保序。
     * 去重在 Java 侧做。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> placeholders;

    /**
     * 🔴 触发条件，如 {@code {"right_type":"划拨","usage":"住宅"}}
     *
     * <p>🔴 键是<b>标的属性的 {@code field_key}</b>（{@code qlzg_category.param_schema}
     * 里 {@code indexed=true} 的那些），值是<b>字面量</b>，语义是「全部相等才命中」。
     *
     * <p>🔴 建表脚本 05 给这一列的 COMMENT 举的例子是 {@code {"purpose":"抵押"}}，
     * 而 {@code purpose} <b>压根不在 {@code param_schema} 里</b>（实测住宅抵押品类 42 项、
     * {@code indexed=true} 的 16 项，两处都没有它）—— 那个例子教的正是一个
     * <b>会恒不命中</b>的键，也就是下一段警告的那个失败模式。脚本 19 已把 COMMENT 改过来。
     * 🔴 <b>不支持</b>运算符、区间、或关系 —— 那是复核规则 {@code expr}
     * 的活儿（aviator），话术只需要「这条讲划拨、这条讲抵押」这一层。
     * 给它加表达式的后果是：一个机构能在话术库里写出一段
     * <b>不经复核规则审查</b>就进入法定报告正文的条件逻辑。
     *
     * <p>🔴 键写错（品类 schema 里不存在）时<b>不报错、恒不命中</b> ——
     * 这是本列最危险的失败模式：话术还在库里、列表里还看得见，
     * 但永远排不到前面。所以校验落在<b>写路径</b>上（I4-c），
     * 判据是「{@code trigger_expr} 的每个键都必须在
     * {@code param_schema} 的 {@code indexed} 键集合里」。
     *
     * <p>⚠️ 本列是 MySQL {@code json} 对象，会按键长升序重排。
     * 这里<b>无害</b>：命中判定是逐键比对，不看键序。
     * 但「因为：权利类型=划拨 · 目的=抵押」这句解释文本的顺序
     * 应当来自<b>品类 schema 里键的声明顺序</b>，不能来自本列的键序 ——
     * 否则同一组条件在不同话术上会显示成不同的顺序，
     * 而评估师会以为它们是两种不同的条件。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> triggerExpr;

    /**
     * 基础排序分，{@code NOT NULL DEFAULT 0}
     *
     * <p>🔴 它是打分公式里<b>唯一</b>由人给的一项，也是 {@code idx_candidate}
     * 的第四列（品类 + 章节 + 审核状态 + 基础分）—— 也就是说
     * 「命中键数」这些动态项算出来之前，DB 已经能给出一个<b>粗排</b>。
     * 🔴 粗排<b>不是</b>最终顺序：最终顺序在 Java 里按五项重算。
     * 只取粗排的话，「本机构用过 37 次」这个最强的信号就丢了
     * （设计原则 #12：私有数据优先）。
     */
    private Integer scoreBase;

    /**
     * 🔴 质量闸，取值为 {@link QlzgPhraseReviewStatusEnum} 的三档之一
     *
     * <p>🔴 只有 {@code APPROVED} 进候选（{@code PHRASE_NOT_APPROVED}）。
     * 未审核的话术不会污染报告 —— 而话术是<b>直接进法定报告正文</b>的，
     * 它没有 R16 那道「标红 + 人工确认」的保护（{@code source_type=PHRASE}
     * <b>不</b>标红，见 {@code QlzgReportFieldSourceTypeEnum}）。
     * 🔴 所以本列是话术进入报告的<b>唯一</b>一道闸，不能只靠前端不显示。
     */
    private String reviewStatus;

    /**
     * 审核人（技术负责人）
     *
     * <p>🔴 审核流归 I26，但这两列<b>必须现在</b>就写：
     * 等 I26 再补，MVP 期审核过的那批话术就永久缺了「谁批的」，
     * 而话术是直接进法定报告的文本 —— 质询现场问
     * 「这段免责声明是谁写的、谁批的」，答不上来是形式瑕疵。
     */
    private Long reviewedBy;

    /**
     * 审核时间
     */
    private LocalDateTime reviewedAt;

    /**
     * 🔴 可空 = 平台公共话术；非空 = 机构自有话术（打分公式里「本机构 +5」读的就是它）
     *
     * <p>🔴🔴 与 {@code tenant_id = 0} 是「同一件事的两个记法」，
     * 而两列<b>必须一起写、由 Service 派生，不接受各自独立提交</b>：
     * <ul>
     * <li>{@code tenant_id} 决定<b>读不读得到</b>（约定 7：查询条件是
     *     {@code tenant_id IN (0, 当前租户)}，因为拦截器会在外层再拼一个等值条件）；</li>
     * <li>{@code org_id} 决定<b>排不排得前</b>（打分公式的第三项）。</li>
     * </ul>
     * 🔴 两列不一致的后果是最坏的那一种：一行 {@code tenant_id = 0}
     * 而 {@code org_id = 某机构} 的话术，<b>所有</b>机构都看得见，
     * 而它在每一家的候选列表里都<b>排不到前面</b>（因为「本机构」永远不等于它）——
     * 一条对所有人生效、对所有人都不显眼的话术，没人会去查它为什么排第 9。
     * 🔴 派生规则（I4-c）：写平台行时两列一起置
     * （{@code tenant_id = 0}、{@code org_id = null}）；
     * 写机构行时 {@code org_id} 取当前机构、{@code tenant_id} 由拦截器自动填。
     */
    private Long orgId;

    /**
     * 🔴 命中次数（次级排序），{@code NOT NULL DEFAULT 0}
     *
     * <p>🔴 「命中」的定义是<b>被插入过一份报告</b>，不是「在候选列表里被看见过」。
     * 计在前者的话，一条排在第一但从没被用的话术会一直排第一 —— 那是自我强化。
     *
     * <p>🔴 与 {@code qlzg_account_mapping.usage_count} 是同一个「越用越准」机制。
     * 🔴 自增要写成 {@code usage_count = usage_count + 1} 而不是先读后写：
     * 两个评估师同时插入同一条话术，先读后写会丢掉一次，
     * 而丢的那一次是<b>静默</b>的（{@code ln(x+1)} ×3 的曲线上少 0.001 分）。
     * 单次丢不影响排序，但它是「计数不可信」的开始 ——
     * 而本列的<b>全部</b>价值就在于可信。
     */
    private Integer usageCount;

    /**
     * 来源，取值为 {@link QlzgPhraseSourceEnum} 的两档之一，{@code NOT NULL DEFAULT 'MANUAL'}
     *
     * <p>🔴 关键词是「<b>改好</b>」而不是「生成」：AI 的原始输出<b>不许</b>入库。
     * 理由是 {@code source_type=PHRASE} 的字段<b>不</b>标红（R16 抓不到它），
     * 所以「AI 原文直接进话术库」是一条能让 AI 文本<b>绕过</b>标红机制
     * 进入此后每一份报告的通道 —— 而话术库是要跨报告复用的，
     * 一次污染是永久的。
     */
    private String source;

    /**
     * 这一行是不是平台公共话术（56 条种子就是这类行）
     *
     * <p>🔴 它是 {@link #orgId} 那条「两列必须一起写」纪律的<b>读侧</b>判据：
     * 平台行的正文与审核状态<b>不可改</b>（§11.17.10 保留的路径是复制成机构自有的），
     * 而这堵墙现在由<b>租户拦截器</b>砌着 ——
     * {@code QlzgPhraseMapper#markReviewed} 与 {@code #updateContentAndResetReview}
     * 刻意<b>不</b>关拦截，于是对 {@code tenant_id = 0} 的行恒命中 0 行、返回 0、<b>不报错</b>。
     * Service 要把那个 0 翻译成「平台话术不可修改，请复制一份再改」，
     * 而翻译之前得先知道这一行<b>是不是</b>平台行 —— 用的就是本方法。
     *
     * <p>🔴 方法名刻意不叫 {@code isPlatform()}：Lombok 给 {@code boolean} 字段生成的
     * accessor 也叫 {@code isXxx()}，两种形状混在同一份 DO 里，
     * 下一个人很容易以为这是个字段而去找 {@code platform} 那一列。
     * 与 {@code QlzgFieldDefDO#platformPreset()} 同一个命名。
     */
    public boolean platformPreset() {
        return TENANT_ID_PLATFORM.equals(getTenantId());
    }

}
