package cn.enlev.ainb.module.qlzg.dal.mysql.review;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewWaiverDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWaiveScopeEnum;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 复核降级 / 关闭留痕 Mapper —— {@code qlzg_review_waiver}
 *
 * <h3>🔴🔴 这张表归 {@code core}，所以本 Mapper <b>不许</b>挂复核模块的装配开关</h3>
 * {@code REPORT_ONLY} 退化形态下 {@code review} 模块整个不装配，
 * 而 D17② 仍要求「能记录这个机构没有装 review 模块」这个事实 ——
 * 一张记录「某模块被关掉了」的表，不能属于那个会被关掉的模块（DO 类注释第一条）。
 * 🔴 所以<b>不要</b>给本 Mapper 或它的 Service 加
 * {@code @ConditionalOnProperty(enlev.qlzg.review.enabled)} 这类门控：
 * 加了之后那个形态下留痕写不进去，而「写不进去」<b>不报错</b> ——
 * Bean 不存在，调用方要么编译期就没引用它、要么拿到一个空实现，
 * 三年后客户投诉时我们手里那一行是空的，而系统日志干干净净。
 *
 * <h3>🔴 走正常租户拦截，<b>不</b>关</h3>
 * 留痕永远是<b>某个机构自己的</b>执业决定，本表没有平台级行。
 * 🔴 {@code executeIgnore} 在这里是错的，而且错得比在别的表上更严重：
 * 读到的是别家机构「张三决定关闭复核」那一行，
 * 于是<b>别人的决定成了我方的抗辩基础</b> —— 而抗辩的全部价值就在于
 * 「这个决定是本机构的人做的」。
 *
 * <h3>🔴🔴 本 Mapper 只有<b>一个</b>写方法（{@link #revoke}），且它只回填三列</h3>
 * 新增走 {@code BaseMapperX#insert}，此外<b>不要</b>在这里补
 * {@code updateReason} / {@code updateAckText} / {@code updateToMode}，
 * 也<b>不要</b>在任何地方调 {@code deleteById} ——
 * DDL 对 {@code deleted} 列的原话就是「本表不提供新增以外的编辑与删除入口」。
 *
 * <p>🔴 理由是 {@code reason} 与 {@code ack_text} 的性质：它们是
 * 「他<b>当时</b>填的理由原文」与「他<b>当时</b>看到的告知原文」。
 * 改一个字，它就不再是原文，而我方在质询现场能说的只有
 * 「这是当时的原文」—— 一句「这是后来补的」就把整行留痕的证据价值清零。
 * 🔴 而这两列被改是<b>查不出来</b>的：{@code update_time} 会变，
 * 但没有人会去对着一张只增不改的表看 {@code update_time}。
 *
 * <h3>🔴 「恢复档位」不是 UPDATE 那一行，是<b>再插一行</b> + 回填原行三列</h3>
 * 新行是 {@code from_mode='OFF', to_mode='ENFORCE'}（同样要填 {@code reason}，
 * 因为「为什么又打开了」也是一个执业决定），
 * 原行由 {@link #revoke} 回填 {@code effective_to} / {@code revoked_by} / {@code revoked_at}。
 * 🔴 两步必须在<b>同一个事务</b>里、共用<b>同一个</b>时间戳，
 * 理由写在 {@link #revoke} 的 {@code effectiveTo} 参数上。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgReviewWaiverMapper extends BaseMapperX<QlzgReviewWaiverDO> {

    /**
     * 这份报告名下的 {@code to_mode = 'OFF'} 留痕<b>候选</b>行，{@code id} 升序
     *
     * <p>🔴 方法名刻意带 {@code Candidates}：它返回的<b>不是</b>结论。
     * 调用方（{@code reviewWaiverService.requireTraced()}）还要用
     * {@link QlzgReviewWaiverDO#procedurallyRejected()} 剔掉程序性拒绝的行、
     * 用 {@link QlzgReviewWaiverDO#inEffect(LocalDateTime)} 剔掉已撤销 / 未生效的行，
     * 剩下的才算「有留痕」。
     * 🔴 那两步<b>不能</b>挪进本方法的 WHERE，理由见下一条。
     *
     * <p>🔴🔴 {@code rejected} 与生效期<b>刻意不进</b> WHERE：
     * 索引是 {@code idx_report(report_id, to_mode)}，只有两列。
     * 把 {@code rejected = 0} 拼进去的话，MySQL 面对
     * 「一个能命中两列的索引 + 一个命不中的额外条件」通常照常走索引再回表过滤，
     * 但统计信息一变（留痕行攒到几万条之后很可能）它就改走全表扫 ——
     * 而<b>这条查询每份 OFF 档的报告定稿时都要跑一次</b>。
     * 与 {@code QlzgReviewRunMapper#selectBlockingRows} 把 {@code waived}
     * 留在内存里判是同一条纪律，同一个理由。
     *
     * <p>🔴 <b>排掉 {@code rejected = 1} 的行是必须的，不是洁癖</b>：
     * 一次「没填理由被拒」的降级尝试也留在本表里，
     * 而它的 {@code to_mode} 同样写着 {@code OFF}。
     * 不排掉它，一次<b>失败</b>的降级尝试就成了放行依据 ——
     * 而那次尝试恰恰是<b>没有</b>经过告知确认的（{@code ack_text} 是空的）。
     *
     * <p>⚠️ <b>返回空不等于「没留痕」</b>：OFF 档可能是从机构级 / 项目级继承来的，
     * 而那两种行的 {@code report_id} 按 DDL 是 NULL（见
     * {@link QlzgWaiveScopeEnum#carriesReportId()}），走 {@code idx_report} 查不到。
     * 所以 {@code requireTraced()} 的判据顺序是：
     * <ol>
     * <li>{@code qlzg_report.review_waiver_id} 非空 → {@code selectById} 校验那一行；</li>
     * <li>为空 → 本方法（报告级留痕）；</li>
     * <li>还为空 → {@link #selectListByScope} 按 ORG / PROJECT 找当前生效的 OFF 行。</li>
     * </ol>
     * 🔴 第 ① 步在 I4 之后<b>大概率是空的</b>：{@code createReport} 解析出 OFF 时
     * 只 WARN 不抛、也没写这一列（那时候留痕的写路径还不存在）。
     * 所以 ②③ 不是兜底，是<b>主路</b>；I5-c 补上创建时的写入之后 ① 才成为主路。
     *
     * @return 候选行；一份没有报告级留痕的报告返回空列表（<b>不是</b> null）
     */
    default List<QlzgReviewWaiverDO> selectTracedCandidatesByReportId(Long reportId) {
        LambdaQueryWrapperX<QlzgReviewWaiverDO> wrapper = new LambdaQueryWrapperX<>();
        // 🔴 两个条件的顺序与 idx_report 的列序一致，且【只】有这两个
        wrapper.eq(QlzgReviewWaiverDO::getReportId, reportId)
                .eq(QlzgReviewWaiverDO::getToMode, QlzgReviewModeEnum.OFF.getMode())
                .orderByAsc(QlzgReviewWaiverDO::getId);
        return selectList(wrapper);
    }

    /**
     * 某一级作用域的全部留痕，新的在前
     *
     * <p>🔴 它是「机构内控配置」页那个历史列表的数据来源，
     * 也是 {@code requireTraced()} 第 ③ 步找 ORG / PROJECT 级 OFF 行的入口。
     *
     * <p>🔴🔴 两个条件<b>都必须</b>在 WHERE 里，缺 {@code waive_scope} 会读出别人的留痕：
     * {@code scope_ref_id} 没有外键，而它的含义由 {@code waive_scope} 决定
     * （ORG→{@code tenant_id}、PROJECT→{@code project_id}、REPORT→{@code report_id}），
     * <b>三个 id 空间可以撞号</b>。只按 {@code scope_ref_id = 1} 查的话，
     * {@code tenant_id = 1} 的机构级降级、{@code project_id = 1} 的项目级降级、
     * {@code report_id = 1} 的报告级降级会一起回来 ——
     * 于是 {@code requireTraced()} 会拿「另一个项目关掉了复核」当作本项目的放行依据。
     * 🔴 顺带它也命不中 {@code idx_scope_ref(waive_scope, scope_ref_id)} 的左前缀。
     *
     * <p>🔴 <b>不</b>过滤 {@code rejected}：拒绝<b>也要</b>留痕（DDL 原话）。
     * 配置页的历史列表要显示「有一次尝试被程序性拒绝」——
     * 那正是「有人在赶稿时想关掉复核」的记录，而它比一次成功的降级<b>更</b>值得看见：
     * 成功的降级有 {@code ack_text} 兜着，被拒的那次说明有人试图绕过它。
     * 🔴 需要「只看成功的行」的调用方自己在内存里用
     * {@link QlzgReviewWaiverDO#procedurallyRejected()} 过滤，
     * <b>不要</b>为它再加一个带 {@code rejected = 0} 的方法 ——
     * 两个方法只差一个条件，下一个人会挑错那个。
     *
     * <p>🔴 倒序带 {@code id} 兜底：{@code create_time} 精度是秒（DDL 里是
     * {@code datetime} 不是 {@code datetime(3)}），而「撤销旧的 + 插入恢复行」
     * 两步落在同一秒内。只按 {@code create_time DESC} 排的话，
     * 谁在前由存储顺序决定，配置页会偶尔把「已撤销」显示成当前档位 ——
     * 与 {@code QlzgReviewMapper#selectLatestByReportId} 是同一条纪律。
     */
    default List<QlzgReviewWaiverDO> selectListByScope(QlzgWaiveScopeEnum scope, Long scopeRefId) {
        LambdaQueryWrapperX<QlzgReviewWaiverDO> wrapper = new LambdaQueryWrapperX<>();
        // 🔴 两个条件的顺序与 idx_scope_ref 的列序一致
        wrapper.eq(QlzgReviewWaiverDO::getWaiveScope, scope.getScope())
                .eq(QlzgReviewWaiverDO::getScopeRefId, scopeRefId)
                .orderByDesc(QlzgReviewWaiverDO::getCreateTime)
                .orderByDesc(QlzgReviewWaiverDO::getId);
        return selectList(wrapper);
    }

    /**
     * 撤销一行留痕 —— 🔴 本 Mapper <b>唯一</b>的写方法，且只回填三列
     *
     * <p>🔴 回填的三列是 {@code effective_to} / {@code revoked_by} / {@code revoked_at}，
     * <b>一个都不能少、一个都不能多</b>：
     * <ul>
     * <li>少 {@code effective_to}：这一行按 {@link QlzgReviewWaiverDO#inEffect}
     *     判<b>仍然生效</b>（终点为空 = 长期有效），
     *     于是「已经恢复了 ENFORCE」的机构在 {@code requireTraced()} 眼里
     *     还有一条活着的 OFF 留痕 —— 而它<b>确实</b>是活着的，因为没人写下终点；</li>
     * <li>少 {@code revoked_by} / {@code revoked_at}：档案里只有「降级到某一天为止」，
     *     答不出「谁把它改回来的」，而《资产评估法》第二十六条要的是责任落到人 ——
     *     <b>两个方向都要</b>落到人，只记降级不记恢复等于只记坏事不记改回来。</li>
     * </ul>
     * 🔴 三列在<b>同一条 UPDATE</b> 里写：分成三条语句的话，
     * 中间任何一次失败都会留下上面那种「半撤销」的行，而它<b>不报错</b>。
     *
     * <p>🔴 {@code effectiveTo} 由<b>调用方</b>给，不在这里取 {@code now()}：
     * 它必须与那条<b>新插的</b>恢复行（{@code from_mode='OFF', to_mode='ENFORCE'}）
     * 的 {@code effective_from} / {@code create_time} 是<b>同一个</b>时刻。
     * 两处各取一次 {@code now()} 会差几毫秒，于是存在一个瞬间
     * 「旧的降级已到终点、新的恢复还没生效」，
     * 而那一瞬间里创建的报告解析出来的档位<b>无从解释</b> ——
     * 30 年后调出档案，两边都对不上它。
     * （与 {@code finalizeReport} 里「时间戳给一次、三处共用」是同一条纪律。）
     *
     * <p>🔴 {@code WHERE revoked_at IS NULL} 是 CAS：返回 0 说明这一行已经撤销过了。
     * Service 要把它报出来而<b>不是</b>静默成功 —— 第二次撤销的时间戳会覆盖第一次，
     * 而「什么时候改回来的」是要拿来自证的东西，覆盖掉等于改史。
     *
     * <p>🔴 撤销<b>不</b>改任何报告的 {@code review_mode_effective}：
     * 那一列在报告创建那一刻就冻结了（{@link QlzgReviewModeEnum} 类注释第二条）。
     * 机构级 / 项目级的撤销只影响<b>之后新建</b>的报告
     * （{@link QlzgWaiveScopeEnum#prospectiveOnly()}）。
     * 🔴 所以撤销之后<b>仍然</b>会看到「档位是 OFF 的在编报告」，那不是 bug，
     * 是「已在编制的报告不受影响」这句弹层文案的兑现 ——
     * 顺手把它们一起改成 ENFORCE 的话，那些报告会在评估师不知情的情况下
     * 突然多出一道拦人的闸，而报错指着复核规则。
     *
     * @param id          留痕行编号
     * @param effectiveTo 生效终点，🔴 与恢复行的时间戳共用同一个值
     * @param revokedBy   谁改回来的（{@code user_id}）
     * @param revokedAt   什么时候改回来的，通常与 {@code effectiveTo} 同值
     * @return 实际改动行数，0 = 已撤销过（或行不存在）
     */
    default int revoke(Long id, LocalDateTime effectiveTo, Long revokedBy, LocalDateTime revokedAt) {
        LambdaUpdateWrapper<QlzgReviewWaiverDO> wrapper = new LambdaUpdateWrapper<>();
        wrapper.set(QlzgReviewWaiverDO::getEffectiveTo, effectiveTo)
                .set(QlzgReviewWaiverDO::getRevokedBy, revokedBy)
                .set(QlzgReviewWaiverDO::getRevokedAt, revokedAt)
                .eq(QlzgReviewWaiverDO::getId, id)
                .isNull(QlzgReviewWaiverDO::getRevokedAt);
        return update(null, wrapper);
    }

}
