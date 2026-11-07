package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 项目状态：{@code qlzg_project.status}
 *
 * <h3>🔴 这个枚举里有三个值属于「可以被整块关掉的模块」</h3>
 * {@link #REVIEWING} 属 {@code workflow}、{@link #SIGNED} 属 {@code sign}、
 * {@link #ARCHIVED} 属 {@code archive}。方案 §2.6 的退化形态允许机构不买这三块
 * （三轮要求 6：「有些评估机构本身就有自己的执业系统，可能这些功能不走我们平台」），
 * 于是这三个状态在 {@code REPORT_ONLY} 形态下<b>根本不存在</b>。
 *
 * <p>🔴 由此推出 I5 那条最贵的纪律（§11.10.2 纪律 ④ / 架构守卫 A3）：
 * <b>门禁绝不能挂在可能被关掉的模块所拥有的状态上</b>。
 * V4 把闸 C 挂在 {@code DRAFT → PENDING_REVIEW}，而 {@code PENDING_REVIEW} 属 workflow ——
 * 模块关掉时那个状态不存在，门禁也就跟着没了，<b>而且是静默地没了</b>。
 * V5 改挂 {@code DRAFT → FINALIZED}。
 *
 * <p>⚠️ 本枚举刻意<b>不</b>提供「下一个状态是什么」的方法：
 * 合法迁移集合取决于当前部署装了哪些模块，那是 §2.6 的 {@code QlzgModuleProperties}
 * 与报告状态机（I4）的事。把迁移表写死在这里，等于让一个 {@code core} 的枚举
 * 替可关模块做决定 —— 那正是上面那条纪律要防的形状。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgProjectStatusEnum {

    /** 已立项，还没有任何资料 */
    INIT("INIT", "已立项"),

    /** 资料收集中。缺件清单非空即停在这一档（§11.1.4 的集合差，查询期算） */
    MATERIAL("MATERIAL", "资料收集"),

    /** 现场查勘 */
    SURVEY("SURVEY", "现场查勘"),

    /** 测算中 */
    VALUING("VALUING", "测算"),

    /** 成稿中 */
    REPORTING("REPORTING", "成稿"),

    /** 🔴 三级审核中。属 {@code workflow} 模块，模块未装时这个状态不会出现 */
    REVIEWING("REVIEWING", "审核中"),

    /** 🔴 已签发。属 {@code sign} 模块，模块未装时这个状态不会出现 */
    SIGNED("SIGNED", "已签发"),

    /** 🔴 已归档。属 {@code archive} 模块，模块未装时这个状态不会出现 */
    ARCHIVED("ARCHIVED", "已归档"),

    /**
     * 已作废。
     *
     * <p>🔴 终态且不可逆：命中后任何改动都抛 {@code PROJECT_VOIDED}。
     * 刻意不做成逻辑删除 —— 作废的项目仍然要能在档案与统计里查到，
     * 而 {@code deleted=1} 会让它从所有列表里消失，包括「本机构今年作废了几单」这个问题。
     */
    VOIDED("VOIDED", "已作废"),
    ;

    private final String status;
    private final String description;

    public static QlzgProjectStatusEnum of(String status) {
        for (QlzgProjectStatusEnum item : values()) {
            if (item.status.equals(status)) {
                return item;
            }
        }
        return null;
    }

}
