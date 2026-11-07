package cn.enlev.ainb.module.qlzg.enums;

import java.util.Objects;

/**
 * 复核降级留痕的作用域 —— ORG / PROJECT / REPORT（三级配置里改的是哪一级）
 *
 * <h3>🔴 它决定 {@code scope_ref_id} 指向哪张表</h3>
 * {@code qlzg_review_waiver.scope_ref_id} 是 {@code NOT NULL}，但它<b>没有外键</b>，
 * 因为三级指向三张不同的表：
 * <ul>
 * <li>{@link #ORG} → {@code tenant_id}（🔴 不是 {@code qlzg_org.id}：
 *     本仓一个机构就是一个 {@code system_tenant}，没有 {@code QlzgOrgDO}）；</li>
 * <li>{@link #PROJECT} → {@code qlzg_project.id}；</li>
 * <li>{@link #REPORT} → {@code qlzg_report.id}。</li>
 * </ul>
 * 于是「同一个 bigint 列有三种含义」，而<b>只有本枚举能区分它们</b> ——
 * 这就是它值得存在而不是留一个 {@code String} 的理由：
 * 消费侧一旦写成 {@code selectById(scopeRefId)}，它会在 ORG 行上
 * 拿 {@code tenant_id} 去查项目表，查不到就当成「留痕不存在」，
 * 进而抛 {@code REVIEW_OFF_UNTRACED} —— 一份<b>有</b>留痕的报告被拦下来，
 * 而报错说它没留痕。
 *
 * <h3>🔴 另外两列的可空矩阵（DDL 原话）</h3>
 * {@code report_id}：{@code REPORT} 时非空、其余为 NULL；
 * {@code project_id}：{@code PROJECT} / {@code REPORT} 时非空。
 * 🔴 {@code REPORT} 行<b>也要填</b> {@code project_id} —— 它是
 * {@link #checkableAgainstProjectAppraisers()} 那条自检的入口，
 * 也是「这个机构有多少份报告被降级过」这类统计的分组键。
 * 漏填的后果是统计里少一批行，而统计是要拿去做续约谈判的（§11.14.2）。
 *
 * <h3>🔴 ORG 与 PROJECT 都<b>只影响之后新建的报告</b></h3>
 * §11.9.2.3：配置变更<b>不追溯</b>已存在的报告，因为
 * {@code qlzg_report.review_mode_effective} 在创建那一刻就冻结了。
 * 界面弹层必须写「仅对之后新建的报告生效，已在编制的 N 份报告不受影响」，
 * N 实时查（§11.9.2.6 第 7 条）—— 不写这句，用户会以为「关掉就能让我手上这份过」。
 *
 * @author 走进新时代
 */
public enum QlzgWaiveScopeEnum {

    /**
     * 机构级：改 {@code qlzg_org_review_config.review_mode}
     *
     * <p>🔴 入口在「系统管理 → 机构内控配置」，<b>不在</b>报告页面（§11.9.2.6 第 1 条）：
     * 走到管理界面才能改，这个「路程」本身就是防护，
     * 避免评估师在赶稿时随手关掉。
     */
    ORG("ORG", "机构"),

    /**
     * 项目级：改 {@code qlzg_project.review_mode}
     */
    PROJECT("PROJECT", "项目"),

    /**
     * 报告级：改 {@code qlzg_report.review_mode}
     *
     * <p>🔴 三级里作用域最小的一级，也是 {@link #of} 认不出取值时的回落 ——
     * 见该方法的注释。
     */
    REPORT("REPORT", "报告");

    private final String scope;
    private final String description;

    QlzgWaiveScopeEnum(String scope, String description) {
        this.scope = scope;
        this.description = description;
    }

    public String getScope() {
        return scope;
    }

    public String getDescription() {
        return description;
    }

    /**
     * 本次变更是否<b>只</b>对之后新建的报告生效
     *
     * <p>🔴 {@link #REPORT} 返回 false：它改的正是这一份报告自己的档位，
     * 所以它<b>会</b>影响已存在的报告（就是它自己）。
     * 弹层文案因此必须分两种形状，否则对 {@code REPORT} 说
     * 「已在编制的报告不受影响」是一句假话 —— 而用户刚点完确认就看到自己那份过了闸。
     */
    public boolean prospectiveOnly() {
        return this != REPORT;
    }

    /**
     * 留痕行是否填 {@code report_id}
     */
    public boolean carriesReportId() {
        return this == REPORT;
    }

    /**
     * 留痕行是否填 {@code project_id}（{@link #PROJECT} 与 {@link #REPORT} 都填）
     */
    public boolean carriesProjectId() {
        return this != ORG;
    }

    /**
     * 能不能用「操作人是不是这个项目的承办评估师」来拦这次变更
     *
     * <p>🔴 §11.9.2.7 第 3 条不做的事是「让承办评估师本人变更复核档位」，
     * 理由一句话：<b>自己关自己那份 = 自己给自己签发</b>。
     * 判据是 {@code qlzg_project.appraiser_user_ids}（json 数组，法第 27 条要求 ≥ 2 人）
     * 里含不含操作人的 {@code userId}。
     *
     * <p>⚠️ {@link #ORG} 返回 false <b>不是</b>放宽，而是这条判据在机构级<b>无法求值</b>：
     * 一个人可能同时是 A 项目的承办评估师和 B 项目的技术负责人，
     * 拿哪一个项目来判都是错的。机构级靠的是另外两道：
     * 权限点 {@code qlzg:review:config}（<b>刻意不给租户管理员</b>）
     * 与 {@code qlzg_org_appraiser.review_level = 3}（技术负责人）。
     * 把这三道写成一句 {@code if} 会看不出「机构级少了一道」，所以分开。
     */
    public boolean checkableAgainstProjectAppraisers() {
        return this != ORG;
    }

    /**
     * 按取值取枚举
     *
     * <p>🔴 认不出来时回落 {@link #REPORT}（作用域最小的一级），
     * <b>刻意不</b>套用「往严的一侧倒」那条纪律 —— 这里的「严」是<b>作用域小</b>，
     * 不是拦截多。回落 {@link #ORG} 的后果是：一行作用域写错的留痕
     * 会被 {@code requireTraced()} 当成机构级放行依据读到，
     * 于是<b>整个机构</b>之后新建的报告都不再需要自己的留痕行 ——
     * 一次数据笔误换来一个机构级的静默放行，而那正是
     * 「关拦截可以、关留痕不行」这条底线要防的事。
     *
     * <p>⚠️ {@code null} / 空白同样回落 {@link #REPORT}：
     * {@code waive_scope} 是 {@code NOT NULL} 列，读到空只可能是数据被写坏了。
     */
    public static QlzgWaiveScopeEnum of(String scope) {
        for (QlzgWaiveScopeEnum value : values()) {
            if (Objects.equals(value.scope, scope)) {
                return value;
            }
        }
        return REPORT;
    }

}
