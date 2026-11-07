package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 标的类型：{@code qlzg_subject.subject_type}
 *
 * <h3>🔴 多态属性一律进 {@code attrs} JSON，不给每种类型建一张表</h3>
 * 方案 §2.4 的预留决策 #2。房地产要 {@code land_area / right_type / orientation}，
 * 股权要 {@code registered_capital / stock_code}，设备要 {@code model / manufacturer} ——
 * 十种类型各建一张表会得到十张只有几百行的窄表，而「一个项目里既有房产又有设备」
 * 立刻需要一个联合查询把十张表 UNION 起来。
 *
 * <p>代价是 JSON 里的字段无法用 SQL 索引，处置是 {@code qlzg_subject_index} 窄表投影：
 * 哪些 key 进投影由 {@code qlzg_category.param_schema} 里 {@code indexed=true} 决定，
 * 保存 {@code attrs} 的<b>同一个事务</b>里重投影（§10.2 的注释写了为什么不能异步：
 * 异步会让「刚改完属性立刻跑复核」读到旧投影，而这类 bug 的表现是「规则判定莫名其妙」，极难定位）。
 *
 * <h3>🔴 {@code attrs} 与 {@code ext_json} 是两列，判据只有一句：改它需不需要发版</h3>
 * {@code attrs} 是平台定义、所有机构一致的品类属性（改一个 key 要发版）；
 * {@code ext_json} 是机构自定义（加一个 key 不发版）。
 * 后者<b>永远不进投影、永远不被规则读</b>（§11.20.4，启动期硬断言）。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgSubjectTypeEnum {

    /** 房地产。MVP 的主战场（住宅抵押估价） */
    REAL_ESTATE("REAL_ESTATE", "房地产"),

    /** 股权 */
    EQUITY("EQUITY", "股权"),

    /** 企业整体价值（资产基础法 / 收益法） */
    ENTERPRISE("ENTERPRISE", "企业"),

    /** 机器设备 */
    DEVICE("DEVICE", "设备"),

    /** 无形资产（专利、商标、著作权） */
    INTANGIBLE("INTANGIBLE", "无形资产"),

    /** 🔴 数据资产。财政部《企业数据资源相关会计处理暂行规定》之后新增的法域 */
    DATA_ASSET("DATA_ASSET", "数据资产"),

    /** 矿业权。🔴 进度阶段清单里有「现场核查 + 储量核实」，与房地产不同（§11.21） */
    MINING_RIGHT("MINING_RIGHT", "矿业权"),

    /** 森林资源资产 */
    FOREST("FOREST", "森林资源"),

    /** 土地使用权（出让 / 划拨，两者的价格口径完全不同 → 召回第 3 层硬过滤） */
    LAND_USE_RIGHT("LAND_USE_RIGHT", "土地使用权"),

    /** 金融工具 */
    FINANCIAL_INSTRUMENT("FINANCIAL_INSTRUMENT", "金融工具"),
    ;

    private final String type;
    private final String description;

    public static QlzgSubjectTypeEnum of(String type) {
        for (QlzgSubjectTypeEnum item : values()) {
            if (item.type.equals(type)) {
                return item;
            }
        }
        return null;
    }

}
