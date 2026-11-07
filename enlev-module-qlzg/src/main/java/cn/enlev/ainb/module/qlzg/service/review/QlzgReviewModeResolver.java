package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewWaiverDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewWaiverMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.reviewrule.QlzgOrgReviewConfigMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeSourceEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWaiveScopeEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 三级复核配置解析器（§11.9.2.1）—— 报告级 &gt; 项目级 &gt; 机构级 &gt; 平台默认
 *
 * <h3>🔴 本类是从 {@code QlzgReportServiceImpl} 里<b>搬出来</b>的，不是新加的一层</h3>
 * I4 的报告创建里住着两个私有方法 {@code resolveReviewMode(project)} 与
 * {@code reviewModeSource(project)}，它们<b>只走两级</b>（项目 → 机构），
 * 且「解析出的档位」与「哪一级给的」是<b>两次独立的判断</b> ——
 * 同一个条件 {@code StrUtil.isNotBlank(project.getReviewMode())} 写了两遍。
 * 两遍的坏处不是重复，是<b>它们可以不一致</b>：
 * 改一处忘另一处的表现是「日志说来源是项目级、而档位其实取自机构级」，
 * 而那条日志正是排查「为什么这份报告是 OFF」时唯一的路标。
 *
 * <p>🔴 搬出来的第二个理由：I5-c 之后有<b>三个</b>调用方
 * （报告创建、项目级变更后的重算、报告级变更后的重算），
 * 而 {@link QlzgReviewModeEnum#of} 的注释明确把继承链的解析交给 Service 侧：
 * 「<b>不要</b>在 Service 里自己写 {@code != null ? of(x) : ADVISORY}，
 * 那会把 {@code PLATFORM_DEFAULT} 变成第二份拷贝」。
 * 三个 Service 各写一遍就是三份拷贝。
 *
 * <h3>🔴 本类<b>只读</b>，且<b>无状态</b></h3>
 * 它不写任何一列（写由 {@code QlzgReviewModeServiceImpl} 在事务里做），
 * 也不缓存上一次的结果。无状态是为了让「重新解析一次」是唯一的写法 ——
 * 与 {@code QlzgReviewEngine} 同一条纪律：
 * 缓存过的解析结果会让「配置改了但报告还按旧档位走」这个缺陷变成一个
 * 谁也说不清何时发生的漂移，而 {@code review_mode_effective}
 * 存在的全部意义就是让这件事<b>有一个确定的时刻</b>。
 *
 * <h3>⚠️ 本类<b>不</b>负责「变更后要不要重算已存在的报告」</h3>
 * 答案在 {@link QlzgWaiveScopeEnum#prospectiveOnly()}：
 * ORG / PROJECT 级的变更<b>只</b>影响之后新建的报告，
 * 所以变更路径压根不调本类去改老报告 ——
 * 顺手把它们一起重算的话，一批在编报告会在评估师不知情的情况下
 * 突然多出一道拦人的闸，而报错指着复核规则（{@code QlzgReviewWaiverMapper#revoke}
 * 的注释记着这条纪律）。
 * 🔴 唯一会重算的是 {@code REPORT} 级：它改的就是那一份报告自己。
 *
 * @author 走进新时代
 */
@Component
@QlzgModuleGate(QlzgModuleEnum.REVIEW)
public class QlzgReviewModeResolver {

    @Resource
    private QlzgOrgReviewConfigMapper qlzgOrgReviewConfigMapper;

    // 🔴 字段名带 qlzg 前缀：本模块已经因为「@Resource 字段名撞了别处的 Bean 名」起不来过一次
    @Resource
    private QlzgReviewWaiverMapper qlzgReviewWaiverMapper;

    /**
     * 解析一份报告的生效档位
     *
     * @param report  报告行，🔴 <b>可为 null</b>：创建路径上报告还没入库，
     *               此时第 ③ 级（报告级）恒为空，传 {@code null} 正是那个事实的写法。
     *               ⚠️ 非 null 时必须有 {@code id}，否则 {@code source = REPORT}
     *               那一支找不到 {@code scope_ref_id}，
     *               结果是「报告级明明配了 OFF、却解析成从项目级继承」
     * @param project 项目行，<b>不可为 null</b>（报告必属于一个项目）
     * @return 解析结果，三个组件的含义与可空性见 {@link QlzgReviewModeResolution}
     */
    public QlzgReviewModeResolution resolve(QlzgReportDO report, QlzgProjectDO project) {
        String reportLevel = report == null ? null : report.getReviewMode();
        if (StrUtil.isNotBlank(reportLevel)) {
            return resolveFrom(QlzgReviewModeSourceEnum.REPORT, reportLevel, report.getId());
        }
        return resolveFromProject(project);
    }

    /**
     * 解析链的<b>下两级</b>：项目级 → 机构级 → 平台默认（不看报告级）
     *
     * <p>🔴 它是「报告级清空本级配置、回到继承项目级」这个动作的答案来源：
     * 报告级那一列可空，清空之后这份报告的档位就是本方法算出来的那个。
     * 🔴 <b>不要</b>在 {@code QlzgReviewModeServiceImpl} 里自己写
     * {@code isNotBlank(project.getReviewMode()) ? of(...) : 机构级}：
     * 那正是本类被从 {@code QlzgReportServiceImpl} 里搬出来要消灭的第二份拷贝
     * （类注释第一条），而两份漂开的表现是「弹层说会变成 ADVISORY、
     * 下一份报告创建出来却是 OFF」。
     *
     * @param project 项目行，<b>不可为 null</b>
     */
    public QlzgReviewModeResolution resolveFromProject(QlzgProjectDO project) {
        String projectLevel = project.getReviewMode();
        if (StrUtil.isNotBlank(projectLevel)) {
            return resolveFrom(QlzgReviewModeSourceEnum.PROJECT, projectLevel, project.getId());
        }
        return resolveFromOrg();
    }

    /**
     * 解析链的<b>最下两级</b>：机构级 → 平台默认（不看项目级与报告级）
     *
     * <p>🔴 它是「项目级清空本级配置、回到继承机构级」这个动作的答案来源，
     * 理由与 {@link #resolveFromProject} 逐字相同
     */
    public QlzgReviewModeResolution resolveFromOrg() {
        // 🔴 tenantId 一律从上下文取，绝不来自请求参数：?tenantId=0 就成了
        //    「用别家机构的档位判我这份报告」，而两家的档位可以是相反的
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        String orgLevel = qlzgOrgReviewConfigMapper.selectReviewMode();
        if (StrUtil.isNotBlank(orgLevel)) {
            return resolveFrom(QlzgReviewModeSourceEnum.ORG, orgLevel, tenantId);
        }
        // 🔴 三级全空：交给 of(null) 回落 PLATFORM_DEFAULT。
        //    这里【不】写 QlzgReviewModeEnum.ADVISORY —— 那是第二份拷贝，
        //    两份漂开的表现是「新机构的报告按 ENFORCE 拦，报错指着复核规则」
        return new QlzgReviewModeResolution(QlzgReviewModeEnum.of(null),
                QlzgReviewModeSourceEnum.PLATFORM, null);
    }

    /**
     * 按某一级给的串算出档位，并找到授权它的那一行留痕
     *
     * @param scopeRefId 该级在 {@code qlzg_review_waiver.scope_ref_id} 上的取值：
     *                   REPORT→{@code report_id}、PROJECT→{@code project_id}、
     *                   ORG→{@code tenant_id}（{@link QlzgWaiveScopeEnum} 类注释第一条）
     */
    private QlzgReviewModeResolution resolveFrom(QlzgReviewModeSourceEnum source,
                                                 String configured,
                                                 Long scopeRefId) {
        QlzgReviewModeEnum mode = QlzgReviewModeEnum.of(configured);
        Long waiverId = findAuthorizingWaiver(source, scopeRefId, mode);
        return new QlzgReviewModeResolution(mode, source, waiverId);
    }

    /**
     * 找到「授权当前这个档位」的那一行留痕，找不到返回 {@code null}
     *
     * <p>🔴 判据是三条<b>同时</b>成立，少一条都会指错行：
     * <ol>
     * <li>{@link QlzgReviewWaiverDO#procedurallyRejected()} 为假 ——
     *     一次「没填理由被拒」的尝试也留在表里，而它的 {@code to_mode}
     *     同样写着 OFF。不排掉它，一次<b>失败</b>的降级就成了放行依据；</li>
     * <li>{@link QlzgReviewWaiverDO#inEffect(LocalDateTime)} 为真 ——
     *     已被恢复（{@code effective_to} 回填过）的行不再授权任何事；</li>
     * <li>{@code to_mode} 等于本次解析出的档位 ——
     *     🔴 这一条最容易漏。同一作用域下可能先后有
     *     {@code ADVISORY → OFF} 与 {@code OFF → ENFORCE} 两行，
     *     只按「最新的非拒绝行」取的话，一份 ENFORCE 报告会指向那行 OFF 留痕 ——
     *     而 {@code review_waiver_id} 是质询现场要念出来的东西，
     *     念出一行「本机构决定关闭机器复核」来解释一份<b>开着</b>复核的报告，
     *     比念不出来更坏。</li>
     * </ol>
     *
     * <p>⚠️ {@code selectListByScope} 返回的顺序是 {@code create_time DESC, id DESC}
     * （新的在前），所以取第一条命中的即可。倒序带 {@code id} 兜底的理由
     * 写在那个方法的注释里：「撤销旧行 + 插入恢复行」两步落在同一秒内。
     *
     * <p>🔴 这里<b>读的是全量再在内存里过滤</b>，不是把三个条件拼进 WHERE：
     * 索引是 {@code idx_scope_ref(waive_scope, scope_ref_id)} 两列，
     * 拼进去的额外条件命不中它。与
     * {@link QlzgReviewWaiverMapper#selectTracedCandidatesByReportId}
     * 把 {@code rejected} 留在内存里判是同一条纪律、同一个理由。
     * 一个作用域下的留痕行是个位到几十条（一次变更一行），全量读的开销不是问题。
     */
    private Long findAuthorizingWaiver(QlzgReviewModeSourceEnum source,
                                       Long scopeRefId,
                                       QlzgReviewModeEnum mode) {
        if (!source.hasWaiverRow() || scopeRefId == null) {
            return null;
        }
        QlzgWaiveScopeEnum scope = source.toWaiveScope();
        LocalDateTime now = LocalDateTime.now();
        List<QlzgReviewWaiverDO> rows = qlzgReviewWaiverMapper.selectListByScope(scope, scopeRefId);
        for (QlzgReviewWaiverDO row : rows) {
            if (row.procedurallyRejected() || !row.inEffect(now) || row.toMode() != mode) {
                continue;
            }
            return row.getId();
        }
        return null;
    }

}
