package cn.enlev.ainb.module.qlzg.dal.mysql.reviewrule;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgOrgReviewConfigDO;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;

/**
 * 机构级复核配置 Mapper
 *
 * <h3>🔴 本 Mapper 的写方法<b>只有</b> {@link #casReviewMode}，且它<b>刻意</b>是一个 CAS</h3>
 * I4 期这里只有 {@link #selectReviewMode()} 一个读方法，类注释写着「别在这里补 update」——
 * 那句话防的是一个<b>裸的</b> {@code updateReviewMode(...)}：改档位的权限点是
 * {@code qlzg:review:config}、只有技术负责人能改，还要同时写
 * {@code statutory_lock_notice_at} 与一行 {@code qlzg_review_waiver} 留痕，
 * 一个裸的更新方法存在的当天就会有人用它绕过留痕，
 * 而「机构关闭了机器复核却没有记录」是我方<b>唯一</b>的抗辩基础缺失。
 *
 * <p>I5-c 把写路径补上了，但纪律换了形状而不是取消：
 * <ul>
 * <li>唯一调用方是 {@code QlzgReviewModeService}，它在<b>同一个事务</b>里
 *     先撤销旧留痕、再插一行新留痕、最后才调本方法 —— 三者要么全成要么全不成；</li>
 * <li>{@code WHERE review_mode = 旧值} 让它成为一次 CAS：返回 0 就是有人抢先改过了，
 *     Service 报 {@code REVIEW_MODE_CONFIG_CONCURRENT}。少了这半句，
 *     两个人同时改机构档位会各自成功一次，而留痕表里会留下<b>两行</b>
 *     都在生效期内、{@code to_mode} 相反的记录，
 *     {@code QlzgReviewModeResolver} 挑哪一行取决于 {@code create_time} 的秒级顺序。</li>
 * </ul>
 * 🔴 所以<b>仍然不要</b>在这里补第二个写方法（{@code updateRemark} /
 * {@code clearStatutoryNotice} 之类）：每一个能单独改本表一列的方法，
 * 都是一条绕过留痕的路。
 *
 * <h3>🔴 走正常租户拦截，<b>不</b>关</h3>
 * {@code tenant_id} 是 {@code NOT NULL DEFAULT 0}，而本表<b>没有</b>平台级行 ——
 * 复核档位是每个机构自己的执业决定，不存在「平台替所有机构定的档位」
 * （平台默认值住在 {@code QlzgReviewModeEnum#PLATFORM_DEFAULT} 这个常量里，
 * 不住在本表里）。
 * 🔴 所以这里 {@code executeIgnore} 是<b>错的</b>：关掉了就会读到别的机构的档位，
 * 而两家的档位可以相反（一家 ENFORCE、一家 OFF）。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgOrgReviewConfigMapper extends BaseMapperX<QlzgOrgReviewConfigDO> {

    /**
     * 当前机构的复核档位 —— 三级配置的<b>第 ①</b> 级
     *
     * <p>🔴 返回 {@code null} 的含义是「本机构<b>没有</b>配置行」，
     * 由调用方交给 {@code QlzgReviewModeEnum#of} 回落
     * {@code PLATFORM_DEFAULT}（ADVISORY）。
     * 🔴 <b>不要</b>在这里回落成 ENFORCE：那会把「新机构还没配过」
     * 变成「每一份报告都按最严档拦」，而报错指着复核规则、不指着缺配置。
     *
     * <p>⚠️ I4 版本这里另写了一条只 {@code select} 一列的查询，
     * I5-c 改成复用 {@link #selectCurrent()}：两个方法各写一遍
     * {@code selectOne} 的话，「一租户多机构」那个形态出现时
     * 只有一处会响亮地失败，而另一处静默取到第一行 ——
     * 于是报告创建按 A 机构的档位跑、配置页显示 B 机构的档位，两处都返回 200。
     * 多取回来的那几个列（{@code remark} 等）在本表这个行宽下不是开销。
     *
     * <p>⚠️ 用 {@code selectOne} 而<b>不</b>用 {@code selectFirstOne}：
     * {@code uk_org} 保证每机构一行，而这两个方法都不按 {@code org_id} 过滤
     * （理由见 DO 的字段注释）。真出现两行时 MP 会抛
     * 「One record is expected, but the query result is multiple records」，
     * 而那正是<b>要的</b>—— 它说明「一租户多机构」的形态已经出现，
     * 取第一行会静默读到另一个机构的档位，两家的档位可以是相反的
     * （一家 ENFORCE、一家 OFF）。
     *
     * @return 档位串；没有配置行时返回 {@code null}
     */
    default String selectReviewMode() {
        QlzgOrgReviewConfigDO config = selectCurrent();
        return config != null ? config.getReviewMode() : null;
    }

    /**
     * 当前机构的整行配置，供<b>配置页</b>读（要 {@code id} 做 CAS、要
     * {@code statutory_lock_notice_at} 判「告知弹过没有」）
     *
     * <p>🔴 与 {@link #selectReviewMode} 共用同一条 {@code selectOne} 语义，
     * 于是「一租户多机构」这个形态出现时两个方法<b>一起</b>响亮地失败 ——
     * 分成两套写法的话，会出现「报告创建按 A 机构的档位跑、配置页显示 B 机构的档位」，
     * 而两处都返回 200
     *
     * @return 整行；没有配置行时返回 {@code null}
     */
    default QlzgOrgReviewConfigDO selectCurrent() {
        LambdaQueryWrapperX<QlzgOrgReviewConfigDO> wrapper = new LambdaQueryWrapperX<>();
        // 🔴 不带任何条件：租户拦截器会自己拼 tenant_id = ?
        return selectOne(wrapper);
    }

    /**
     * 🔴 改机构级档位（CAS），并在<b>首次</b>配置时写告知时间
     *
     * <p>🔴 {@code statutoryLockNoticeAt} 传 {@code null} = <b>不写这一列</b>，
     * 语义是「告知已经弹过了，别覆盖第一次那个时刻」。
     * 那一列记的是「首次配置时弹过法定告知」这件事发生的时间，
     * 覆盖掉之后它就变成「最近一次弹的时间」，
     * 而 V5 撤掉硬锁、改成「告知 + 勾选 + 留痕」的整个论证
     * 依赖的是「机构<b>第一次</b>做这个决定时被告知过」。
     *
     * <p>🔴 {@code WHERE review_mode = 旧值}（{@code expectedMode} 为 {@code null} 时
     * 是 {@code review_mode IS NULL}，只会发生在配置行存在但那一列被写坏的情况）
     * 是 CAS，理由见类注释第一条
     *
     * @param id                     配置行编号，由 {@link #selectCurrent()} 取
     * @param expectedMode           期望的旧值
     * @param reviewMode             新值
     * @param updatedBy              操作人 {@code user_id}。🔴 与留痕行的
     *                               {@code waived_by} 是同一个值但<b>各写各的列</b>：
     *                               本表只有一行、会被反复覆盖，
     *                               而「谁在什么时候关的」这个问题的答案在留痕表里，
     *                               不在这里 —— 所以别把这一列当成责任落点来读
     * @param statutoryLockNoticeAt  首次配置时给当前时刻，其余给 {@code null}
     * @return 实际改动行数，0 = 档位已被别人改过（或行不存在）
     */
    default int casReviewMode(Long id, String expectedMode, String reviewMode,
                              Long updatedBy, LocalDateTime statutoryLockNoticeAt) {
        if (id == null) {
            return 0;
        }
        LambdaUpdateWrapper<QlzgOrgReviewConfigDO> wrapper = new LambdaUpdateWrapper<>();
        wrapper.set(QlzgOrgReviewConfigDO::getReviewMode, reviewMode)
                .set(QlzgOrgReviewConfigDO::getUpdatedBy, updatedBy);
        if (statutoryLockNoticeAt != null) {
            wrapper.set(QlzgOrgReviewConfigDO::getStatutoryLockNoticeAt, statutoryLockNoticeAt);
        }
        wrapper.eq(QlzgOrgReviewConfigDO::getId, id);
        if (expectedMode == null) {
            wrapper.isNull(QlzgOrgReviewConfigDO::getReviewMode);
        } else {
            wrapper.eq(QlzgOrgReviewConfigDO::getReviewMode, expectedMode);
        }
        return update(null, wrapper);
    }

    /**
     * 首次配置时插入一行（{@code org_id} = 当前租户）
     *
     * <p>🔴 与 {@link #casReviewMode} 分开：插入没有「旧值」可以 CAS，
     * 而并发插入靠 {@code uk_org} 硬失败兜住 —— 撞键时抛
     * {@code DuplicateKeyException}，Service 把它翻译成
     * {@code REVIEW_MODE_CONFIG_CONCURRENT} 而不是让它冒成「系统异常」。
     * 🔴 <b>不要</b>改成「先查、没有就插」之外再加一层 {@code try} 静默吞掉：
     * 两个技术负责人同时首次配置，一个的档位会被另一个覆盖，
     * 而两行留痕都写着「我把档位从 ADVISORY 改成了 X」—— 其中一行是假的。
     *
     * @return 新行的 {@code id}
     */
    default Long insertCurrent(Long orgId, String reviewMode, Long updatedBy,
                               LocalDateTime statutoryLockNoticeAt) {
        QlzgOrgReviewConfigDO row = new QlzgOrgReviewConfigDO();
        row.setOrgId(orgId);
        row.setReviewMode(reviewMode);
        row.setUpdatedBy(updatedBy);
        row.setStatutoryLockNoticeAt(statutoryLockNoticeAt);
        insert(row);
        return row.getId();
    }

}
