package cn.enlev.ainb.module.qlzg.dal.dataobject.subject;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgSubjectTypeEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 评估标的 DO —— {@code qlzg_subject}
 *
 * <h3>🔴 {@link #attrs} 是多态属性的唯一落点，不给每种标的类型建表</h3>
 * 方案 §2.4 预留决策 #2。十种 {@link QlzgSubjectTypeEnum} 各有自己的一套属性，
 * 各建一张表会得到十张只有几百行的窄表，而「一个项目里既有房产又有设备」
 * 立刻需要 UNION 十张表。
 *
 * <p>代价是 JSON 里的字段无法用 SQL 索引。处置是 {@code qlzg_subject_index} 窄表投影：
 * 哪些 key 进投影由 {@code qlzg_category.param_schema} 里 {@code indexed=true} 决定，
 * 🔴 且在保存 {@code attrs} 的<b>同一个事务</b>里重投影。
 *
 * <p>🔴 为什么必须同事务、不能异步：异步会让「刚改完属性立刻跑复核」读到旧投影，
 * 而这类 bug 的表现是「规则判定莫名其妙」—— 规则没错、数据看着也对、
 * 只有投影是上一版的。这类问题极难定位，而它会在演示现场出现。
 *
 * <h3>🔴 {@code attrs} 与 {@code ext_json} 是两列，判据一句话：改它需不需要发版</h3>
 * {@code attrs} = 平台定义、所有机构一致的品类属性（事实源 {@code qlzg_category.param_schema}，
 * 改一个 key 要发版）；{@code ext_json} = 机构自定义（事实源 {@code qlzg_field_def}，加一个 key 不发版）。
 * 后者<b>永远不进投影、永远不被规则读</b>（§11.20.4，I29-c 的启动期硬断言守着）。
 * 两列并存的完整理由与说明的正本见 {@code QlzgClientDO#extJson}。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_subject", autoResultMap = true)
@KeySequence("qlzg_subject_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgSubjectDO extends TenantBaseDO {

    private Long id;

    /**
     * 所属项目，关联 {@code qlzg_project.id}
     */
    private Long projectId;

    /**
     * 标的名称
     */
    private String subjectName;

    /**
     * 标的类型，枚举 {@link QlzgSubjectTypeEnum}
     */
    private String subjectType;

    /**
     * 🔴 多态属性，全部落这里
     *
     * <p>房地产：{@code {land_area, building_area, usable_area_ratio, right_type(出让·划拨),
     * purpose, floor, orientation, structure, built_year, land_expiry_date,
     * location(坐落，STRING), geo_location{lng,lat}, community_name, district_code}}；
     * 股权：{@code {registered_capital, shareholding[], is_listed, stock_code, industry_code}}；
     * 设备：{@code {device_name, model, manufacturer, purchase_date, spec}}。
     *
     * <p>🔴 <b>{@code location} 与 {@code geo_location} 是两个不同的 key，不是一个键的两种写法</b>
     * （脚本 03 的列注释把 {@code location{lng,lat>} 写成了一个键，已由脚本 11 §6 更正）。
     * 事实源是脚本 06：{@code location} 是「坐落」、{@code type=STRING}、要进投影；
     * {@code geo_location} 才是经纬度、{@code type=GEO}、{@code indexed=false}。
     * 把两者当成一个的后果是<b>静默</b>的：坐落是一段中文地址（「XX市XX区XX路1号」），
     * 归一化时按 GEO 解析会报「要的是 {lng, lat}」，看着像前端传错了格式；
     * 而反过来把经纬度存进 {@code location}，R33 的 {@code ST_Distance_Sphere}
     * 拿到一段中文地址，召回层的空间距离<b>整层失效</b> —— 而它失效的表现是
     * 「案例排序不太对」，不是一条错误。
     *
     * <p>🔴 用 {@code Map<String, Object>} 而不是强类型 VO：
     * 品类的属性集合是<b>数据</b>（{@code qlzg_category.param_schema}），不是代码。
     * 给它写一个 Java 类等于把「加一个品类」变成「发一次版」，
     * 而这正是本平台要卖的反面（§8.1 五要素）。
     * 校验由 {@code param_schema} 驱动，落 {@code SUBJECT_ATTR_INVALID}，
     * 具体规则见 {@code QlzgSubjectAttrsProcessor}。
     *
     * <p>🔴 {@code right_type}（出让 / 划拨）在这里而不是单独一列，
     * 但它是案例召回第 3 层的<b>硬过滤</b>字段 —— 划拨地的价格口径完全不同。
     * 所以它必须被 {@code param_schema} 标成 {@code indexed=true}，否则召回层读不到它。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> attrs;

    /**
     * 权属证明文件 ID 列表，弱引用 {@code infra_file.id}
     *
     * <p>→ R25「权属依据齐备」
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Long> ownershipFileIds;

    /**
     * 账面价值
     *
     * <p>资产基础法要用；与评估值差异较大时须在报告中说明。
     */
    private BigDecimal bookValue;

    /**
     * 一项目多标的时的顺序
     */
    private Integer sort;

    /**
     * 机构自定义扩展字段，事实源 {@code qlzg_field_def}
     *
     * <p>🔴 与 {@link #attrs} 并存的判据一句话：<b>改它需不需要发版</b>。
     * {@code attrs} 的 key 来自 {@code qlzg_category.param_schema}（平台资产，改一个要发版），
     * 其中 {@code indexed=true} 的会进 {@code qlzg_subject_index} 投影、被 R01–R48 读到；
     * 本列的 key 来自 {@code qlzg_field_def}（机构资产，加一个不发版），
     * <b>永远不进投影、永远不被规则读</b>。说明的正本见 {@code QlzgClientDO#extJson}。
     *
     * <p>🔴 所以「机构想加一个参与判定的属性」这个需求<b>做不到</b>，而且做不到是设计目标：
     * 能做到的话，「机构自己改一个配置就能让复核规则改判」就成立了，
     * 而那种改判在报告上不留痕迹。这类属性只能由平台加进品类 schema 并发版。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> extJson;

}
