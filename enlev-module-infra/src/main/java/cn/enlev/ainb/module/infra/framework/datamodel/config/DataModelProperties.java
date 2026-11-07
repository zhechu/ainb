package cn.enlev.ainb.module.infra.framework.datamodel.config;

import cn.enlev.ainb.module.infra.framework.datamodel.core.SqlSafeGuard;
import cn.hutool.core.util.StrUtil;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 数据模型的规范配置
 *
 * 这里配的都是<b>建模规范</b>（别把库搞乱），不是防注入（别把库搞坏）。
 * 后者在 {@link cn.enlev.ainb.module.infra.framework.datamodel.core.SqlSafeGuard}
 * 里是硬编码的、不可关闭的。
 *
 * <p>本类的每一项都可关，是因为规范要能落到<b>存量不一致</b>的库上：
 * 老项目接入时先关掉前缀与命名约束跑起来，再逐步收敛。
 * 但<b>默认全开</b> —— 新库应当一开始就是规范的。
 *
 * <p>⚠️ 所有规范只作用于<b>新建</b>路径。{@code importTables} 导入存量表一律放行，
 * 否则库里本就存在的 {@code test_demo_*}、{@code qrtz_*} 全部导不进来。
 *
 * @author 走进新时代
 */
@ConfigurationProperties(prefix = "enlev.data-model")
@Validated
@Data
public class DataModelProperties {

    /**
     * 是否强制业务表前缀
     */
    private Boolean tablePrefixEnforced = true;

    /**
     * 业务表前缀，<b>多值</b>
     *
     * 与「框架表前缀黑名单」是两回事：黑名单防的是撞上框架表（反向），
     * 本项是正向白名单，让业务表在库里一眼可辨。二者都要过。
     *
     * <p>🔴 <b>为什么是列表而不是单个 String</b>（V5 §5.9.1 F2）：平台自己就有两类业务表，
     * 而它们的归属完全不同 —— {@code biz_} 是通用的动态表单表，{@code qlzg_app_} 是启凌智估的
     * 「动态表单绑定表」（整张表都是机构自己的台账，见 V5 D18 ⑨；它还额外禁物理 DROP，
     * 见 {@code SqlSafeGuard.DROP_FORBIDDEN_PREFIXES}）。单值前缀下二者只能取其一：
     * 取 {@code biz_} 则启凌智估的表建不出来，取 {@code qlzg_app_} 则通用表建不出来 ——
     * 而「那就把 table-prefix-enforced 关掉」等于这道白名单不存在，
     * 库里会重新长出 {@code abc}、{@code t1}、{@code yonghubiao}。
     *
     * <p>⚠️ yaml 里两种写法都认：{@code table-prefix: biz_,qlzg_app_}（逗号分隔的单值，
     * V5 D18 ② 的验收形状就是这一种）与 {@code table-prefix: [biz_, qlzg_app_]}。
     * 🔴 归一化只在 {@link #resolveTablePrefixes()} 里做一次，不在各调用点做 ——
     * 多一处归一化就多一处「两个调用点对同一份配置理解不同」的机会，
     * 而那种分歧的表现是「后端放行、前端拦下」这类最难受的半通状态（V5 测试 #33 ④）。
     *
     * <p>🔴 <b>顺序有意义：第一项是「拿不准就用它」的通用前缀。</b>
     * agent 的生成后校验器（{@code DataModelCreateValidator}）在表名不合规时要给出一个
     * <b>本身合法</b>的建议名 —— 随便挑一项虽然也合法，但挑到 {@code qlzg_app_} 就等于
     * 替用户建了一张禁物理 DROP 的启凌智估台账表。所以第一项经
     * {@code DataModelApi.TableConstraintsRespDTO.suggestedTablePrefix} 显式下发，
     * 而不是让调用方自己 {@code get(0)}（那样这个顺序约定就没有任何一处写着了）。
     */
    private List<String> tablePrefix = new ArrayList<>(List.of("biz_", SqlSafeGuard.QLZG_APP_PREFIX));

    /**
     * 是否强制 snake_case 命名
     *
     * 关掉后仍会走 {@code SqlSafeGuard} 的标识符白名单（字母数字下划线），
     * 只是不再要求全小写 —— 即 {@code myTableName} 这类驼峰会被放行。
     */
    private Boolean snakeCaseEnforced = true;

    /**
     * 是否强制索引名前缀（唯一索引 uk_、普通索引 idx_）
     */
    private Boolean indexPrefixEnforced = true;

    /**
     * 单表字段数上限，0 表示不限制
     *
     * 超过这个数通常说明该拆表了。人工建表手速有限，天然不会失控；
     * 接口调用方（尤其是带重试循环的）没有这个限制，所以要有配额。
     */
    private Integer maxColumnCount = 100;

    /**
     * 单租户的数据模型数量上限，0 表示不限制
     *
     * 🔴 <b>默认不限制，是刻意的。</b>这一项与其它规范不同：命名、前缀那些只作用于新建，
     * 存量表不受影响；而本项按<b>总数</b>算，存量直接决定还能不能建新表。
     *
     * <p>实测本地库租户 1 已有 286 个模型 —— 若默认给个 200，升上去的第一反应就是
     * 「所有人都建不了表了」，而他们什么都没做错。
     *
     * <p>所以默认放开，**接入 AI 等带重试循环的调用方之前再按实际情况显式配一个上限**。
     * 那才是这条配额真正要防的场景。
     */
    private Integer maxTableCount = 0;

    /**
     * 归一化后的<b>生效</b>前缀清单：逗号拆分 → 去空白 → 去重
     *
     * <p>🔴 名字刻意不叫 {@code getTablePrefixes()}：那会被 Spring 的绑定器当成一个名为
     * {@code prefixes} 的可绑定属性（只读集合属性会被「合并」而不是替换），
     * 也会被 Jackson 当成一个多余的响应字段。它是一份<b>派生视图</b>，不是配置项本身，
     * 所以用动词命名，与 {@code getTablePrefix()}（yaml 里的原始值）区分开。
     *
     * <p>🔴 去重不是洁癖：{@code List} 字段带默认值时，Spring 对集合属性是<b>合并</b>语义
     * （yaml 里的元素追加到默认值之后，而不是整体替换）。真发生合并时，
     * {@code qlzg_app_} 会出现两次 —— 而它同时是 {@code SqlSafeGuard.DROP_FORBIDDEN_PREFIXES}
     * 的判据来源，重复项会让「下发给前端的白名单」与「后端实际比对的那一份」长度不同，
     * 于是 V5 测试 #33 ④ 的相等断言会红在一个没人能一眼看懂的地方。
     */
    public List<String> resolveTablePrefixes() {
        if (tablePrefix == null) {
            return List.of();
        }
        return tablePrefix.stream()
                .filter(StrUtil::isNotBlank)
                .flatMap(item -> Arrays.stream(item.split(",")))
                .map(String::trim)
                .filter(StrUtil::isNotBlank)
                .distinct()
                .toList();
    }

}
