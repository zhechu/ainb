package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 可以挂扩展字段的宿主实体 —— {@code qlzg_field_def.entity_type}
 *
 * <p>方案 §11.20 里叫 {@code EntityTypeDef}，这里按本模块的命名口径叫 {@code QlzgEntityTypeEnum}。
 *
 * <h3>🔴 只有 5 个值，加第 6 个之前必须先给那张表加 {@code ext_json} 列</h3>
 * 这不是「先加上、以后再说」的枚举：每个值都对应一张<b>真实存在的 JSON 列</b>，
 * 而 {@code ext_json} 必须在建表时就在（§10.10 纪律 5）。事后给一张已上线的表加 JSON 列，
 * 要同时处理「既有行的默认值」「规则引擎的字段解析」和
 * 「历史报告要不要回填扩展字段」—— 最后这一问<b>没有答案</b>（§11.20.5）。
 *
 * <h3>🔴 为什么恰好是这 5 张，而不是 48 张 {@code qlzg_} 表都加</h3>
 * 判据是「<b>这行数据是不是人填的</b>」：项目 / 标的 / 委托方 / 资料 / 报告都是评估师手工录入的，
 * 「机构想多记几笔」这个需求 95% 落在这里。其余的要么是<b>系统算出来的</b>
 * （{@code qlzg_calc_result} / {@code qlzg_provenance} / {@code qlzg_subject_index}），
 * 要么是<b>从属数据</b>（{@code qlzg_report_section} / {@code qlzg_review_waiver}）——
 * 系统算出来的东西机构没有理由加字段，而从属数据加字段等于给
 * 「绕过闸 C / 改历史版」开一个界面入口。
 *
 * <h3>🔴 {@code QLZG_CATEGORY} 刻意不在里面</h3>
 * 品类定义是<b>平台资产</b>（改一个 key 要发版），机构自定义属性挂在项目 / 标的上才有语义。
 * 见 {@code QlzgCategoryDO} 的类注释。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgEntityTypeEnum {

    /** 评估项目 —— 机构的<b>管理单元</b>，每家的立项口径都不一样（所长批号 / 招投标编号 / 回款状态） */
    PROJECT("QLZG_PROJECT", "评估项目"),

    /**
     * 评估标的
     *
     * <p>🔴 这张表<b>同时有</b> {@code attrs} 与 {@code ext_json} 两列，不是重复设计。
     * 判据一句话：<b>改它需不需要发版</b>。{@code attrs} 是平台定义的品类属性
     * （事实源 {@code qlzg_category.param_schema}，改一个 key 要发版，
     * 且 {@code indexed=true} 的会进 {@code qlzg_subject_index} 投影、被 R01–R48 读到）；
     * {@code ext_json} 是机构自定义（事实源 {@code qlzg_field_def}，加一个 key 不发版，
     * <b>永远不进投影、永远不被规则读</b>）。
     */
    SUBJECT("QLZG_SUBJECT", "评估标的"),

    /** 委托方 —— 主数据是<b>机构私有资产</b>，字段差异最大（客户分级 / 合作年限 / 是否关联方） */
    CLIENT("QLZG_CLIENT", "委托方"),

    /**
     * 资料登记行上的<b>附加属性</b>（资料提供人 / 收件日期 / 原件或复印件 / 是否已归还）
     *
     * <p>🔴 一次查勘有 20 个要点，那种<b>载体是一条独立记录</b>的东西走动态表单
     * （{@code infra_form_design} + {@code qlzg_app_survey}，I2），不走这里。
     * 判据见 §11.20.8，机械保证是 {@code widget_type = group} 直接拒绝
     * （{@code EXT_FIELD_USE_FORM_DESIGN}）。
     */
    MATERIAL("QLZG_MATERIAL", "评估资料"),

    /**
     * 报告 —— 封面与披露段要带机构自定义标识（报告使用限制备注 / 内部归档号）
     *
     * <p>🔴 <b>I29 只接线了前 4 个宿主，这一个刻意留着</b>：{@code qlzg_report.ext_json}
     * 这一列在库里已经建好（脚本 04），而 {@code QlzgReportDO} 要等 I4 才存在。
     * 所以现在这个枚举值能用（字段管理页能为报告配字段、定义层也认），
     * 但配出来的字段<b>没有地方显示</b>。
     *
     * <p>🔴 I4 落报告 DO 时必须补三样，缺一不可：DO 上的 {@code extJson} 字段
     * （{@code @TableField(typeHandler = JacksonTypeHandler.class)}）、
     * 成稿与改版路径上的一次 {@code QlzgExtFieldValidator#normalize}、
     * 以及 RespVO 装配处的 {@code extJson → ext}。
     * 忘了的表现是「配了、填了、保存 200，报告上找不到」——
     * MyBatis 对 DO 上不存在的属性不报错，它只是不写那一列。
     */
    REPORT("QLZG_REPORT", "评估报告"),
    ;

    /**
     * 落在 {@code qlzg_field_def.entity_type} 里的串
     *
     * <p>🔴 与 {@link #name()} 差一个 {@code QLZG_} 前缀，所以<b>不要</b>用
     * {@code valueOf(entityType)} 解析入参 —— 那会把库里的合法值判成非法。
     * 一律走 {@link #of(String)}。
     */
    private final String type;

    private final String description;

    public static QlzgEntityTypeEnum of(String type) {
        for (QlzgEntityTypeEnum item : values()) {
            if (item.type.equals(type)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 这个实体类型上到底有没有 {@code ext_json} 列可写
     *
     * <p>🔴 存在这个方法是为了让「枚举值 ↔ 物理列」这层对应关系有一处可断言的地方：
     * 加第 6 个枚举值而忘了加列，表现是「字段管理页能配、宿主表单能填、
     * 保存返回 200，刷新之后整块扩展字段没了」—— MyBatis 对 DO 上不存在的属性
     * 不会报错，它只是不写那一列。
     *
     * <p>⚠️ 它判的是<b>列</b>，不是<b>通路</b>：{@link #REPORT} 现在返回 {@code true}
     * （列在，DO 不在），所以「配得出来、暂时填不进去」这一个口子是开着的，
     * 由 I4 关掉。刻意<b>不</b>在这里加临时闸门 —— 那种「I4 要记得删掉」的判断
     * 比缺口本身更容易被忘。
     */
    public static boolean isSupported(String type) {
        return of(type) != null;
    }

}
