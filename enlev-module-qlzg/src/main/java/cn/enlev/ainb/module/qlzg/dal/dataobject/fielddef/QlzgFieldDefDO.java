package cn.enlev.ainb.module.qlzg.dal.dataobject.fielddef;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.regex.Pattern;

/**
 * 机构自定义扩展字段定义 DO —— {@code qlzg_field_def}
 *
 * <p>🔴 这是<b>配置表</b>，不是数据表：它描述「{@code ext_json} 这个 JSON 列里允许有哪些 key」，
 * 而值落在宿主表（{@code qlzg_project} / {@code qlzg_subject} / {@code qlzg_client} /
 * {@code qlzg_material} / {@code qlzg_report}）的 {@code ext_json} 列上。
 * 一轮机构自定义字段的增删改<b>不需要发版</b>，这正是它存在的全部理由（§11.20）。
 *
 * <h3>🔴 {@code optionsJson} / {@code validateJson} 用 {@code String} 存原文，不用 typeHandler</h3>
 * 与 {@code QlzgCategoryDO} 那五个 schema 列同一条纪律，理由是一条<b>静默的数据丢失</b>：
 * 这两列的形状由<b>别处</b>定义 —— {@code options_json} 与
 * {@code infra_form_design.form_fields} 里的同名字段一致（同源才能复用属性面板），
 * {@code validate_json} 复用 {@code CrossFieldRule} 的条件模型。
 * 若把它们映射成只声明了「当前用到的那几个键」的类型化对象，
 * 那么任何一次 {@code updateById(整个 DO)} 都会把未声明的键写没：
 * 不报错、不影响本次操作，直到某个控件的 props 读不出来才发现。
 *
 * <p>所以口径是：<b>DO 层保真存原文，类型化解析放在服务层按需做</b>，写回时原样回写同一串文本。
 *
 * <h3>🔴 {@code rule_visible} 是一个「永远为 0」的列，这不是浪费</h3>
 * 它把「扩展字段不许被复核规则读」从注释里搬进了 schema —— <b>注释会被忽略，schema 不会</b>。
 * 而且它给未来留了一个<b>必须显式推翻的决定</b>：哪天真要让规则读扩展字段，
 * 改这一列的人会先撞上启动期断言（{@code QlzgStartupAssertion}）、再撞上测试 #37，
 * 而不是悄悄地绕过。
 *
 * <p>为什么这条铁律这么硬：{@code ext_json} 里的字段机构可以随时改名、停用、换控件类型，
 * 而一份报告要在 30 年后被调出来举证。让复核结论依赖这样一个字段，
 * 等到发现的时候字段早就被改名过了，历史命中记录<b>无法解释</b> ——
 * 这不是一个可以事后修的状态。
 *
 * <h3>🔴 {@code tenant_id = 0} 是平台预置行，读取要跨租户</h3>
 * 读法与 {@code QlzgCategoryMapper} 完全一致：在 <b>Mapper 的 default 方法里</b>用
 * {@code TenantUtils.executeIgnore} 包住，条件写成 {@code tenant_id IN (0, 当前租户)}，
 * 当前租户取自 {@code TenantContextHolder.getRequiredTenantId()} ——
 * 🔴 <b>绝不能来自请求参数</b>，否则 {@code ?tenantId=0} 就成了「看全平台所有机构的自建字段」。
 *
 * <p>写方法<b>不</b>关拦截，也刻意<b>不</b>把本表加进 {@code enlev.tenant.ignore-tables}：
 * 那个开关是表级的，一开就同时关掉了 INSERT 时的 {@code tenant_id} 自动填充，
 * 结果是机构自建的字段静默写成 {@code tenant_id = 0}，即「全平台可见」。
 *
 * <h3>🔴 平台预置行【一条都不种子】，这不是漏做</h3>
 * §11.20 通篇没有给出平台预置字段的清单，所以 {@code tenant_id = 0} 的 {@code qlzg_field_def}
 * 行数是 <b>0</b>，也没有对应的增量脚本。四条理由，按重要性排：
 * <ol>
 * <li><b>§11.20.2 自己的判据把它否掉了。</b>那一节判「该不该是扩展字段」问的是
 *     「改它需不需要发版」；而一行 {@code tenant_id = 0} 的预置字段恰恰<b>只能靠发版改</b>
 *     （见 {@link #platformPreset()}：不可改名、不可停用、{@code field_key} 不可改）。
 *     按它自己的判据，这种字段「本来就该是静态列」，§11.20.9 原话。</li>
 * <li><b>预置行是不可撤销的。</b>不可停用意味着一旦种下去，<b>每一个</b>机构永久多出一个字段，
 *     而所长唯一能做的是把它放着不管 —— 这正是 V5 想避免的「表单里一堆谁也填不了的行」。</li>
 * <li><b>机构填了值之后就删不掉了。</b>§11.20.5 明确禁止删字段（历史 {@code ext_json} 里的 key
 *     会变成孤儿，而那一节的生命周期表里唯一没有答案的一行正是「历史数据回填」）。
 *     所以「先种一批、以后再看」在这里等价于「永久种下」。</li>
 * <li><b>脚本纪律。</b>一个不种任何行的脚本不该叫 seed（这是脚本 08 留下的先例），
 *     而增量脚本只能往前走、不许回头改，凭空多一个空编号只会让下一个人怀疑漏跑了。</li>
 * </ol>
 * 因此 {@link #platformPreset()} 与 Mapper 里的 {@code tenant_id IN (0, 当前租户)} 是
 * <b>为将来留的形状</b>，不是当前有数据在走的分支。真要加平台字段，先回到 §11.20.2 的判据
 * 重新论证它为什么不该是静态列，再加脚本 —— 不要直接在 {@code ext_json} 上开口子。
 *
 * @author 走进新时代
 */
@TableName("qlzg_field_def")
@KeySequence("qlzg_field_def_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgFieldDefDO extends TenantBaseDO {

    /**
     * 🔴 平台预置字段的 {@code tenant_id}：所有机构可见、不可停用、{@code field_key} 不可改
     */
    public static final Long TENANT_ID_PLATFORM = 0L;

    /**
     * {@code field_key} 的合法形状
     *
     * <p>🔴 首字符必须是小写字母，这一条顺带把「{@code _} 前缀留给平台内部用」变成了机械保证：
     * 机构<b>创建不出</b>以 {@code _} 开头的 key，不需要另写一条前缀黑名单。
     *
     * <p>🔴 上限 62 而不是 63：{@code ^[a-z]} 已经吃掉一个字符，
     * 而列宽是 {@code varchar(64)}。写成 {@code {1,63}} 的话最长能凑出 64 字符，
     * 正好卡在列宽上 —— 不报错，但再想在 key 里加一个字就截断了，
     * 而截断后的 key 与历史数据里的对不上，表现是「字段值莫名消失」。
     */
    public static final Pattern FIELD_KEY_PATTERN = Pattern.compile("^[a-z][a-z0-9_]{1,62}$");

    /**
     * {@link #ruleVisible} 唯一合法的值。出现 {@link #RULE_VISIBLE_FORBIDDEN} 就拒绝启动
     */
    public static final Integer RULE_VISIBLE_NEVER = 0;

    /**
     * {@link #ruleVisible} 的非法值，见类注释第三条
     */
    public static final Integer RULE_VISIBLE_FORBIDDEN = 1;

    private Long id;

    /**
     * 宿主实体类型，取值见 {@code QlzgEntityTypeEnum}，只有 5 个
     */
    private String entityType;

    /**
     * 🔴 {@code ext_json} 里的 key。形状见 {@link #FIELD_KEY_PATTERN}
     *
     * <p>🔴 <b>创建后不可改</b>：改了等于让历史数据里的这个 key 变成孤儿 ——
     * 而 §11.20.5 的生命周期表里唯一没有答案的一行正是「历史数据回填」。
     * 界面上这一项是<b>灰的 + tooltip 写明「创建后不可修改」</b>，
     * 🔴 不是隐藏（隐藏会被理解成「这功能坏了」）。
     */
    private String fieldKey;

    /**
     * 界面显示名，<b>可改</b>
     *
     * <p>🔴 改名不会篡改已出的报告：poi-tl 的渲染发生在出稿时、结果固化在 docx 里。
     * 也正因为可改，服务端报错文案一律用本列而<b>不用</b> {@link #fieldKey} ——
     * 用户看到的是「『内部风险等级』为必填项」，不是「『risk_level』为必填项」。
     */
    private String fieldLabel;

    /**
     * 控件类型
     *
     * <p>🔴 取值必须是 {@code form-widget-contracts.json}（contractVersion 2）里
     * {@code supported=true} 的那 55 个之一，<b>不新造词表</b>。两个理由：
     * ① 新造一套等于让设计器与渲染器分叉，而仓里已经证明连现有的那一份副本都在漂移；
     * ② 词表同源，字段管理界面就能直接复用 {@code FormWidgets/} 的属性面板，不必自建字段编辑器。
     *
     * <p>🔴 {@code group}（子表）虽然在契约里是 {@code supported=true}，但<b>在这里一律拒绝</b>
     * （{@code EXT_FIELD_USE_FORM_DESIGN}）：它落的是独立明细表 + 外键，
     * 让它在 JSON 列里跑等于往一个 JSON 里塞一张表 ——
     * 而 JSON 里的表不能被 join、不能被导成 Excel 的第二个 sheet、不能被 30 年后的档案读取器理解。
     *
     * <p>🔴 改它<b>只允许同族</b>（{@code input}↔{@code textarea}、{@code inputNumber}↔{@code slider}、
     * {@code select}↔{@code radio}），跨族一律抛 {@code FIELD_DEF_WIDGET_INCOMPATIBLE}。
     * 判据取自契约里的 {@code valueType} 与 {@code storage}，不是硬编码一张族表 ——
     * 硬编码的那一份会与契约漂移，而漂移的表现是「明明是同族却被拒」或「换了族却放过」。
     */
    private String widgetType;

    /**
     * 是否必填
     *
     * <p>🔴 前端只做 UX，<b>权威校验在服务端</b>（{@code QlzgExtFieldValidator}）。
     * 不做服务端校验的话，一个 {@code curl} 就能存下一份缺了所长必填项的项目，
     * 而这份项目会在 30 年后被调出来举证。
     *
     * <p>⚠️ 🔴 <b>不要给本字段手写 {@code isRequired()}</b>：Lombok 对 {@code Boolean} 包装类型
     * 生成的是 {@code getRequired()}，再手写一个 {@code isRequired()} 会让 Jackson 的
     * {@code POJOPropertiesCollector} 把 {@code required} 认成「有 ignorals 且未显式包含」，
     * 于是<b>整个属性被摘掉</b>（序列化与反序列化两个方向一起失效）。
     * 要加便捷方法就换一个不在 accessor 形状上的名字。
     */
    private Boolean required;

    /**
     * 控件的选项 / props，JSON 原文
     *
     * <p>🔴 形状与 {@code infra_form_design.form_fields} 里的同名字段一致（同源才能复用属性面板）
     */
    private String optionsJson;

    /**
     * 服务端权威校验规则，JSON 原文
     *
     * <p>🔴 形状复用 {@code CrossFieldRule}：取它的 {@code must}（一个
     * {@code LogicRule.ConditionGroup}）与 {@code message}，求值交给
     * {@code LogicRuleEvaluator#matches} —— <b>不新写一套求值器</b>。
     * 另写一套的结果是「设计器里配的规则与扩展字段的规则行为不一致」，
     * 而这两处面向的是同一个机构管理员。
     */
    private String validateJson;

    /**
     * 表单与 Excel 导出的列顺序
     *
     * <p>🔴 导出的列头顺序<b>就是</b>本列，不是 id 也不是创建时间：
     * 机构把「客户分级」调到第一位，导出来的 Excel 就该第一位是它。
     */
    private Integer sort;

    /**
     * 渲染场景，取值见 {@code QlzgFieldSceneEnum}：FORM / DETAIL / BOTH
     */
    private String scene;

    /**
     * 🔴🔴 恒为 {@link #RULE_VISIBLE_NEVER}，且<b>没有任何界面能把它改成 1</b>。见类注释第三条
     */
    private Integer ruleVisible;

    /**
     * 是否进 Excel 导出
     *
     * <p>🔴 导出是扩展字段<b>唯一的批量出口</b>：{@code ext_json} 不可索引，
     * 列表页不能按它筛选或排序（§11.20.9）。一个只能在详情页看见的字段，
     * 对所长来说等于不存在 —— 他要的是把全所项目导出来在 Excel 里筛。
     */
    private Boolean exportable;

    /**
     * 🔴 停用不物删
     *
     * <p>30 年档案里的报告可能引用了这个字段。软停用后表单不再出现，
     * 但<b>详情页仍然显示历史值并标注「（已停用字段）」</b>，导出也仍然带 ——
     * 「值还在、字段没了」会让调阅档案的人以为数据丢了。
     *
     * <p>🔴 本表<b>不提供物理删除入口</b>，与 §13.2 不给 {@code qlzg_review_waiver}
     * 开新增 / 编辑 / 删除是同一条纪律：留痕只能读，不能改。
     */
    private Boolean enabled;

    /**
     * 这一行是不是平台预置的
     *
     * <p>🔴 方法名刻意不叫 {@code isPlatform()}：见 {@link #required} 上那条 Jackson 警告。
     * 这里是 {@code Long}，不受那条影响，但同一份文件里两种口径更容易被下一个人抄错。
     */
    public boolean platformPreset() {
        return TENANT_ID_PLATFORM.equals(getTenantId());
    }

    /**
     * 这一行是否应该出现在表单 / 导出里
     *
     * <p>🔴 与 {@link #platformPreset()} 一样避开 accessor 形状。
     * 停用的行<b>仍然要能查出来</b>（详情页显示历史值要用），
     * 所以「列可见字段」与「列全部字段」是两个不同的查询，不是一个带过滤参数的查询 ——
     * 后者迟早有人把 {@code onlyEnabled=false} 的结果直接喂给表单。
     */
    public boolean usable() {
        return Boolean.TRUE.equals(enabled);
    }

}
