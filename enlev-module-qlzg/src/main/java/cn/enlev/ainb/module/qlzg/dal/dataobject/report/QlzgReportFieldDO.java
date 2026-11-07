package cn.enlev.ainb.module.qlzg.dal.dataobject.report;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldKindEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldSourceTypeEnum;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 报告字段 DO —— {@code qlzg_report_field}（🔴 全系统最核心的一张表）
 *
 * <h3>🔴 一行 = 报告正文里的一个值，而这一行<b>同时</b>是四个东西的交汇点</h3>
 * <ol>
 * <li><b>渲染</b>的输入：{@link #placeholder} 是模板 docx 里的 {@code {{x}}}，
 *     {@code value_*} 是要填进去的东西；</li>
 * <li><b>闸 A</b> 的判定对象：{@link #sourceType} = AI 且 {@link #fieldKind} ≠ TEXT → 拒绝写入；</li>
 * <li><b>R16</b> 的判定对象：{@link #isMarked} = 1 且 {@link #isConfirmed} = 0 → BLOCK，不许出稿；</li>
 * <li><b>溯源</b>的锚点：{@link #provenanceId} 指向那条「这个数是哪来的」。</li>
 * </ol>
 * 🔴 这四件事共用一张表不是省事，而是它们<b>必须同时成立</b>：
 * 拆成「值表 + 标红表」之后，「这个红标属于哪个值」要靠外键对，
 * 而对不上的表现是「值改了、红标还挂在旧值上」，前端照样标红，
 * 评估师确认的是一个<b>已经不存在</b>的数。
 *
 * <h3>🔴 四态存值：{@link #valueStr} / {@link #valueNum} / {@link #valueDate} / {@link #valueJson}</h3>
 * 一行<b>只填一态</b>，由 {@link #fieldKind} 决定是哪一态
 * （TEXT→str，AMOUNT/RATE/AREA/COUNT→num，DATE→date，复合→json）。
 * 🔴 不用一列 {@code varchar} 存所有值，是因为 R06 的 expr 里有 {@code math.abs(...)} ——
 * 从字符串现转的话，「1,200,000.00」与「1200000」会被当成两个不同的值，
 * 而它们在报告上是同一个数。
 * 🔴 也不用一张 EAV 表，是因为一份报告有几百个字段，
 * 渲染时要一次取回全部并按 {@link #placeholder} 建 map —— 一次查询与几百次查询的差别。
 *
 * <p>🔴 <b>「只填一态」是 Service 层的领域规则，DB 拦不住</b>：
 * 四列都可空，同时填两列在库里完全合法。
 * 判据写在 {@code QlzgReportFieldServiceImpl#validateValueShape}（I4-b）：
 * 跨态的诉求本来就是「换一个字段」，不是「改一个字段」。
 * 与 {@code QlzgParamSnapshotService#changeFrozenValue} 是同一条纪律、同一句话。
 *
 * <h3>🔴🔴 四态列挂着 {@code FieldStrategy.ALWAYS}，所以本 DO 的
 * {@code updateById} <b>必须</b>是「读出来改完再写回去」</h3>
 * ALWAYS 的意思是「这一列<b>无论是否为 null 都进 SET 清单</b>」，
 * 而它在这里是必需的：一态换成另一态（TEXT 改 AMOUNT）时，
 * 旧那一态必须被写成 {@code NULL}，而 MP 的默认策略 NOT_NULL
 * 会<b>跳过</b>所有 null 字段 —— 于是「清掉旧值」静默地什么都不做，
 * 库里同时留着 {@code value_str='120万'} 与 {@code value_num=1200000}，
 * 渲染取哪一态取决于代码里的判断顺序，而两处都不报错。
 * （与 {@code QlzgParamDO} 的 {@code valueNum} / {@code valueStr} / {@code valueJson}
 * 是同一条处置。）
 *
 * <p>🔴 代价是：<b>任何</b>一次 {@code updateById(new QlzgReportFieldDO())} 只设了
 * {@code id} 与 {@code isConfirmed} 的写法，会把四态值<b>全部清成 NULL</b>。
 * 所以「确认一个红标」这类<b>不碰值</b>的写，一律走
 * {@code QlzgReportFieldMapper#markConfirmed}（{@code LambdaUpdateWrapper}，
 * 它<b>不看</b> {@code updateStrategy}），不走 {@code updateById}。
 * 🔴 这两个通道并存是刻意的，混用的后果是「点一次确认，那个值没了」，
 * 而报告正文上那一项会渲染成空白。
 *
 * <h3>🔴 {@link #fieldKey} 的合法集合是「{@code param_schema} 的 key ∪ {@code section_schema}
 * （含 children）声明的 {@code field_keys}」</h3>
 * 这是脚本 06 第 757 行写死的口径，也是闸 B 正向检查的判据。
 * 🔴 不在这两个集合里的 key 一律拒：允许的话，机构能通过「加一个字段」
 * 把任意文本塞进报告正文，而那段文本<b>没有</b>准则条款号背书、
 * 也不会被任何一条 R 规则读到（{@code ext_json} 那一路是同一件事的另一个入口，
 * 而它被 I29-c 的启动期断言堵死了）。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_report_field", autoResultMap = true)
@KeySequence("qlzg_report_field_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgReportFieldDO extends TenantBaseDO {

    private Long id;

    /**
     * 所属报告，弱引用 {@code qlzg_report.id}，{@code NOT NULL}
     *
     * <p>🔴 不可空，理由与 {@code QlzgReportSectionDO#reportId} 相同：
     * 字段行是立项那一步随章节树一起实例化的，那一刻报告行已经在了。
     * 所以本表<b>没有</b> {@code bindReport}。
     */
    private Long reportId;

    /**
     * 所属章节，弱引用 {@code qlzg_report_section.id}，可空
     *
     * <p>🔴 可空是对的：有些字段不属于任何一节（报告编号、评估基准日、机构名 ——
     * 它们在 Word 的页眉或首页表格里）。
     * 🔴 但<b>页眉页脚里的字段仍要进本表</b>，即使 {@code section_id} 为空：
     * 「报告编号」写错是一份要作废的报告，而它必须有溯源。
     * 与模板侧的口径<b>刻意不同</b> —— {@code HeaderFooterPolicy} 渲染的
     * 页眉页脚<b>不进</b>模板的字段清单（它们不属于评估结论，
     * 收进去会污染闸 B 的反向检查），但<b>进</b>本表。
     * 🔴 两边不一致是有理由的，别「顺手对齐」：
     * 闸 B 问的是「模板里的占位符有没有对应的字段定义」，
     * 本表问的是「这份报告里每一个值是谁给的」。
     */
    private Long sectionId;

    /**
     * 🔴 字段键，合法集合见类注释
     */
    private String fieldKey;

    /**
     * 🔴 字段种类，取值为 {@link QlzgReportFieldKindEnum} 的六档之一，{@code NOT NULL DEFAULT 'TEXT'}
     *
     * <p>🔴 闸 A 靠它判定：{@code source_type=AI} 且本列 ≠ TEXT → 抛
     * {@code GATE_A_NUMERIC_LEAK}。AI 不许产出数字，
     * 数字只能来自测算 / 抽取 / 人工。
     * <p>🔴 <b>是抛错，不是警告</b>：没有任何一条复核规则能抓住 AI 编出来的金额 ——
     * R07 比的是大写与小写，而两者都由同一个错数生成；
     * R09 比的是离散度，而三个方法都用同一个编出来的参数时离散度照样在 20% 以内。
     */
    private String fieldKind;

    /**
     * 字符串值，{@code varchar(2000)}，{@code field_kind=TEXT} 时填这一态
     *
     * <p>🔴 ALWAYS，见类注释那段。
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String valueStr;

    /**
     * 数值值，{@code decimal(24,8)}，{@code AMOUNT/RATE/AREA/COUNT} 时填这一态
     *
     * <p>🔴 精度 8 位小数是为了单价（元/㎡）与比率都能原样存下，
     * 而 {@code qlzg_calc_result.final_value} 也是高精度列 ——
     * 两边精度不一致的话，报告上的数与结果确定页上的数会在第 6 位分岔，
     * 而 R07（大写小写一致性）比的是<b>取整之后</b>的大写，抓不到这一位。
     *
     * <p>🔴 ALWAYS，见类注释那段。
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private BigDecimal valueNum;

    /**
     * 日期值，{@code DATE} 时填这一态
     *
     * <p>🔴 用 {@code LocalDate} 而不是 {@code LocalDateTime}：
     * 评估基准日、成交日期、查勘日期都是<b>日</b>粒度，
     * 而 R32 的判据是「成交日与基准日相差多少<b>天</b>」——
     * 带上时分秒之后，同一天里两个时刻相减会得到 0.5 天，
     * 取整方向不同就会让 400 天的案例时而命中时而不命中，
     * 而 R32 是 WARN，表现为「同一条案例两次召回给的警示不一样」。
     *
     * <p>🔴 ALWAYS，见类注释那段。
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDate valueDate;

    /**
     * 复合值，{@code field_kind} 之外的结构化内容（可比案例表、修正系数链）
     *
     * <p>🔴 这一态是给 {@code {{#table_key}}}（poi-tl 的
     * {@code DynamicTableRenderPolicy}）与 {@code {{?sections}}…{{/sections}}}
     * 块用的 —— 它们要的是一组行，不是一个标量。
     * <p>⚠️ 本列是 MySQL {@code json}，会按键长升序重排。
     * 表格的<b>行序</b>必须来自 JSON <b>数组</b>（数组不重排），
     * 不能来自对象的键序。
     *
     * <p>🔴 ALWAYS，见类注释那段。
     */
    @TableField(typeHandler = JacksonTypeHandler.class, updateStrategy = FieldStrategy.ALWAYS)
    private Map<String, Object> valueJson;

    /**
     * 🔴 值的来源，取值为 {@link QlzgReportFieldSourceTypeEnum} 的<b>七</b>档之一
     *
     * <p>🔴 三档作业模式（M0 / M1 / M2）共用这一列。
     * 🔴 脚本 04 的列注释只列了六档（漏了 {@code PARAM}），脚本 17 修正注释；
     * 漏掉的后果是<b>少一个红标</b>（跨辖区回退取来的参数不标红），
     * 而不是报错 —— 见枚举的类注释。
     */
    private String sourceType;

    /**
     * 来源记录 ID，多态外键：话术 ID / 测算 ID / 参数快照 ID / 资料字段 ID
     *
     * <p>🔴 指向哪张表由 {@link #sourceType} 决定，所以<b>两列必须一起读</b>。
     * 只按 {@code source_ref_id} 查会把不同表里同号的行混在一起 ——
     * 与 {@code qlzg_provenance.source_id} 同一条纪律。
     *
     * <p>🔴 {@code MANUAL} 时为 {@code null} 是对的（没有来源记录，来源就是评估师本人，
     * 而他在 {@code creator} 列里）。
     *
     * <p>🔴 ALWAYS：一个字段从 {@code CALC} 改回 {@code MANUAL} 时，
     * 本列必须被清成 {@code NULL}。留着旧 id 的后果是「这个值来自第 8192 号测算」
     * 这句话还在，而值已经是人手打的了 —— 溯源指向一个<b>与它无关</b>的行。
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long sourceRefId;

    /**
     * 溯源编号，弱引用 {@code qlzg_provenance.id}，可空
     *
     * <p>🔴 与 {@link #sourceRefId} <b>不是</b>同一件事：
     * 后者是「这个值从哪一行数据来」，前者是「这个值的<b>证据</b>在哪」。
     * 一次测算（{@code sourceRefId}）可以产生好几条溯源
     * （参数回退路径、案例来源、算式），而报告字段只挂<b>那一条</b>最直接的。
     * 🔴 合并这两列的后果：质询现场问「这个资本化率的依据是什么」，
     * 系统只能回答「来自第 8192 号测算」—— 那是一句<b>没法验证</b>的话。
     *
     * <p>🔴 ALWAYS，理由与 {@link #sourceRefId} 相同（改来源时要能清掉旧证据）。
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long provenanceId;

    /**
     * 🔴 是否需要人工确认标红（设计原则 #5）
     *
     * <p>🔴 {@link #sourceType} ∈ {AI, DEFAULT} 时<b>强制</b>为 1，
     * 判据是 {@link QlzgReportFieldSourceTypeEnum#isMarked()}，
     * 由 Service 写、<b>不接受前端提交</b> ——
     * 让调用方自己决定标不标红，等于让他自己决定 R16 触发不触发
     * （与 {@code qlzg_calc_result.deviation_rate} 不许前端提交是同一条理由）。
     *
     * <p>🔴 {@code PARAM} 是<b>条件</b>标红（跨辖区回退才标），
     * 所以它不在 {@code isMarked()} 里，那一支由 Service 单独判 ——
     * 见枚举的类注释。
     */
    private Boolean isMarked;

    /**
     * 🔴 是否已人工确认。{@link #isMarked} = 1 且本列为 0 → R16 BLOCK，不许出稿
     *
     * <p>🔴 「标红但没确认」是 AI 内容进入法定报告的<b>唯一</b>通道，必须堵死。
     * {@code idx_mark_unconfirmed (is_marked, is_confirmed)} 就是 R16 扫这一对用的。
     *
     * <p>🔴 确认动作要同时写 {@link #confirmedBy} 与 {@link #confirmedAt}，
     * 三次写在同一个事务里 —— 只翻本列的话，
     * 「这个红标是谁确认的」永远没有答案，而那句话是质询现场必问的。
     */
    private Boolean isConfirmed;

    /**
     * 确认人，用户编号
     *
     * <p>🔴 <b>不</b>用 {@code creator} / {@code updater} 代替：
     * 确认是一个<b>独立的执业动作</b>，做它的人通常不是填这个值的人
     * （填值的是评估师，确认的是项目负责人）。
     * 让 {@code updater} 兼职的话，任何一次无关的列更新都会把确认人改掉，
     * 而 {@code update_time} 的语义本来就是「最后一次被碰」。
     */
    private Long confirmedBy;

    /**
     * 确认时间
     */
    private LocalDateTime confirmedAt;

    /**
     * Word 占位符名，闸 B 扫描用
     *
     * <p>🔴 {@code qlzg_report.placeholder_remaining} 数的就是本列里没被闭合的。
     * 🔴 与 {@link #fieldKey} <b>通常</b>相同，但<b>不必</b>相同：
     * 模板作者可以在 docx 里写 {@code {{建筑面积}}}，
     * 而 {@code field_mapping} 把它映射到 {@code building_area}。
     * 两列并存正是为了让这种模板能用 —— 只留一列的话，
     * 机构必须把 Word 里所有中文占位符改成英文键名，
     * 而那是「模板设计器」的活儿，不是评估师的活儿（§11.17.9 那 2.7 KLOC 买的就是这个）。
     *
     * <p>🔴 跨 run 拆分的坑（Word 把 {@code {{} 与 {@code }}} 分到两个 run 里）
     * 在<b>模板解析</b>时处理，处理结果写进 {@code qlzg_template_version}
     * 的闸 B 明细，不在本表。本表存的是<b>规整之后</b>的名字。
     */
    private String placeholder;

    /**
     * 顺序
     *
     * <p>🔴 {@code idx_section (section_id, sort)} 是「一节里的字段按什么顺序渲染」的主路径。
     * 顺序的事实源是<b>模板 docx 里占位符出现的先后</b>，不是 {@code field_keys} 数组的下标 ——
     * 数组下标是品类作者排的，而评估师读的是 Word。
     */
    private Integer sort;

}
