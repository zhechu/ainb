package cn.enlev.ainb.module.qlzg.dal.mysql.template;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateVersionDO;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collections;
import java.util.List;

/**
 * 模板不可变版本 Mapper
 *
 * <h3>🔴🔴 本 Mapper <b>只有 {@link #switchCurrent} 一个写方法，这是刻意的</b></h3>
 * 「发布 = 冻结」：版本行<b>只增</b>，永不 UPDATE、永不 DELETE
 * （{@code TEMPLATE_VERSION_IMMUTABLE}）。
 * Service 层<b>没有</b>改一个已发布版本的方法，本 Mapper 也<b>不封装</b>
 * {@code updateById} / {@code deleteById} 的任何业务变体。
 * {@code BaseMapperX} 从 MP 继承了它们，编译期拦不住 ——
 * 拦住的是<b>评审</b>：本 Mapper 里出现第二个 UPDATE 或任何一个 DELETE，
 * 都应当被当成缺陷退回。
 *
 * <p>🔴 {@code deleted} 那一列的建表注释写着「本表不提供删除入口：
 * 滚掉历史版等于让旧报告渲染不出来，守卫见测试 #30」——
 * 而 {@link #selectListByTemplateId} <b>不做</b>任何窗口截断，
 * 第 101 版发布之后第 1 版<b>仍然</b>查得到。
 * 🔴 这里刻意<b>不</b>抄 {@code FormDesignVersionDO} 的 100 版滚动窗口：
 * 报告模板要撑 30 年档案，滚掉第 1 版就等于让 2026 年的报告在 2056 年渲染不出来。
 *
 * <p>🔴 {@link #switchCurrent} 是<b>唯一</b>的例外，而它例外得有理由：
 * {@code is_current} 不是版本的<b>内容</b>，它是一个<b>指针</b>。
 * 「哪一版是当前版」必须能被改，否则发新版这件事本身做不到。
 * 它改的列<b>只有这一列</b> ——
 * {@code file_id} / {@code field_mapping_snapshot} / {@code section_schema_snapshot}
 * / {@code placeholder_closure_detail} / {@code change_note} 一律不动。
 *
 * <h3>🔴🔴 本 Mapper 的方法<b>都不做可见性判定</b>，调用方必须先过
 * {@code QlzgTemplateMapper#selectVisibleById}</h3>
 * 所有方法都包了 {@link TenantUtils#executeIgnore}，
 * 因为<b>平台公共模板的版本行也是 {@code tenant_id = 0}</b> ——
 * 不关拦截的话，机构连自己正在用的那两个预置模板的版本列表都读不到，
 * 表现是「模板详情页的版本历史是空的」，HTTP 200、无异常。
 *
 * <p>🔴 关掉拦截之后，{@code ?templateId=} 就成了「读<b>任意</b>机构的模板版式」。
 * 而模板里携带的正是 §11.17.10 说的「执业习惯与免责声明措辞」。
 * 所以<b>每一个</b>调用方都要先用 {@code selectVisibleById} 建立可见性，
 * 再拿它的 {@code id} 调本 Mapper。这条写在<b>这里</b>而不是每个调用点上，
 * 因为调用点会有七八个（详情页、版本历史、成文、闸 B、归档、回滚……），
 * 而漏一个就是一个跨机构读取。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgTemplateVersionMapper extends BaseMapperX<QlzgTemplateVersionDO> {

    /**
     * 一个模板的<b>全部</b>版本，按 {@code version_no} 降序（最新在前）
     *
     * <p>🔴 不截断、不分页，见类注释（30 年档案）。
     * 一个模板的版本数是「这个模板被改过多少次」，量级是几十，
     * 不是几千 —— 每次改版都要评估师重跑闸 B，那是一件有成本的事。
     *
     * <p>🔴 走 {@code idx_template_current (template_id, is_current)} 的前缀。
     */
    default List<QlzgTemplateVersionDO> selectListByTemplateId(Long templateId) {
        if (templateId == null) {
            return Collections.emptyList();
        }
        return TenantUtils.executeIgnore(() -> selectList(
                new LambdaQueryWrapperX<QlzgTemplateVersionDO>()
                        .eq(QlzgTemplateVersionDO::getTemplateId, templateId)
                        .orderByDesc(QlzgTemplateVersionDO::getVersionNo)));
    }

    /**
     * 当前版
     *
     * <p>🔴 与 {@code qlzg_template.current_version_id} <b>互为校验</b>：
     * 两者指向的不是同一行时，成文用的是 {@code current_version_id}
     * （因为 {@code qlzg_report} 记的是它），而版本历史页高亮的是 {@code is_current} ——
     * 于是「页面上标着当前版的那一版」与「报告实际用的那一版」不是同一版，
     * 而两处都不报错。
     * 🔴 所以发布时三处写（{@code qlzg_template.current_version_id}、
     * 新版的 {@code is_current=1}、旧版的 {@code is_current=0}）
     * <b>必须在同一个事务里</b>，对账方法见 {@link #selectCurrentIdByTemplateId}。
     *
     * @return 没有当前版时返回 {@code null}（模板建了但一版都没发）
     */
    default QlzgTemplateVersionDO selectCurrentByTemplateId(Long templateId) {
        if (templateId == null) {
            return null;
        }
        return TenantUtils.executeIgnore(() -> selectOne(
                new LambdaQueryWrapperX<QlzgTemplateVersionDO>()
                        .eq(QlzgTemplateVersionDO::getTemplateId, templateId)
                        .eq(QlzgTemplateVersionDO::getIsCurrent, true)));
    }

    /**
     * 当前版的<b>编号</b>，供 {@code qlzg_template.current_version_id} 对账用
     *
     * <p>🔴 与 {@link #selectCurrentByTemplateId} 刻意分成两个方法：
     * 对账只需要一个 {@code Long}，而那一行带着
     * {@code section_schema_snapshot}（整棵章节树的 JSON，几十 KB）。
     * 🔴 启动期断言与测试 #30 都要跑这个对账，
     * 而「为了对账把一个模板的全部版本快照捞回来」会让断言本身变成性能问题。
     *
     * <p>🔴 所以本方法<b>自己发一条只投影 {@code id} 的 SQL</b>，
     * 不复用 {@link #selectCurrentByTemplateId} 再取 {@code getId()} ——
     * 复用的话上面那段理由就是一句空话（MP 照样把整行连同两个 JSON 列读回来），
     * 而「分成两个方法」这件事看起来做了、实际什么也没省下。
     */
    default Long selectCurrentIdByTemplateId(Long templateId) {
        if (templateId == null) {
            return null;
        }
        LambdaQueryWrapperX<QlzgTemplateVersionDO> wrapper =
                new LambdaQueryWrapperX<QlzgTemplateVersionDO>()
                        .eq(QlzgTemplateVersionDO::getTemplateId, templateId)
                        .eq(QlzgTemplateVersionDO::getIsCurrent, true);
        wrapper.select(QlzgTemplateVersionDO::getId);
        QlzgTemplateVersionDO row = TenantUtils.executeIgnore(() -> selectOne(wrapper));
        return row == null ? null : row.getId();
    }

    /**
     * 按<b>编号</b>取一版，跨租户（{@code tenant_id = 0} 的平台公共模板也取得到）
     *
     * <p>🔴 <b>不</b>用从 MP 继承的 {@code selectById}：本表的平台公共模板版本行
     * 是 {@code tenant_id = 0}，而租户拦截器会给 {@code selectById} 补上
     * {@code AND tenant_id = 当前租户} —— 于是机构<b>看得见</b>平台模板
     * （{@code QlzgTemplateMapper#selectVisibleById} 显式关了拦截），
     * 却在拿它的版本时得到 {@code null}。
     * 表现是「模板列表里有『住宅抵押估价技术报告』，一点成文就报模板版本不存在」，
     * 而<b>每一个</b>新机构的第一份报告都撞这一条。
     *
     * <p>🔴 名字里带 {@code AcrossTenants} 是为了让调用点自己说清它在做什么。
     * 按类注释的规矩，<b>调用方必须先过 {@code QlzgTemplateMapper#selectVisibleById}</b>
     * 建立可见性，本方法不做任何判定 —— 它只是「把那一行读出来」。
     */
    default QlzgTemplateVersionDO selectByIdAcrossTenants(Long id) {
        if (id == null) {
            return null;
        }
        return TenantUtils.executeIgnore(() -> selectById(id));
    }

    /**
     * 当前最大版本号，没有版本时返回 {@code 0}
     *
     * <p>🔴 返回 {@code 0} 而不是 {@code null}，理由与
     * {@code QlzgReportVersionMapper#selectMaxVersionNo} 相同。
     *
     * <p>🔴 <b>只增不回退</b>：回滚一个模板是「把历史版本的内容
     * <b>重新发布</b>成一个新的当前版」，{@code version_no} 继续往上涨。
     * 把 {@code version_no} 设回去会让回滚这件事本身<b>不留痕迹</b>，
     * 而「谁把这个模板退回了哪一版」正是审计对象（§11.17.5 纪律 ③）。
     */
    default Integer selectMaxVersionNo(Long templateId) {
        if (templateId == null) {
            return 0;
        }
        LambdaQueryWrapperX<QlzgTemplateVersionDO> wrapper =
                new LambdaQueryWrapperX<QlzgTemplateVersionDO>()
                        .eq(QlzgTemplateVersionDO::getTemplateId, templateId)
                        .orderByDesc(QlzgTemplateVersionDO::getVersionNo)
                        .last("LIMIT 1");
        wrapper.select(QlzgTemplateVersionDO::getVersionNo);
        QlzgTemplateVersionDO row = TenantUtils.executeIgnore(() -> selectOne(wrapper));
        return row == null || row.getVersionNo() == null ? 0 : row.getVersionNo();
    }

    /**
     * 🔴 把「当前版」指针切到新的一版 —— 本表唯一的写方法，见类注释
     *
     * <p>🔴🔴 <b>一条 SQL</b> 而不是「先把全部置 0、再把新的置 1」两条：
     * 两条之间如果事务被打断（连接池超时、进程被 kill），
     * 库里会留下<b>零个</b>或<b>两个</b>当前版 ——
     * 零个的表现是「成文时取不到模板」，两个的表现是
     * {@code selectCurrentByTemplateId} 抛 {@code TooManyResultsException}
     * （模板详情页打不开，报错指着 MyBatis 而不是指着数据）。
     * 一条 {@code SET is_current = (id = ?)} 在 InnoDB 里是原子的，
     * 任何时刻都<b>恰好</b>一个当前版。
     *
     * <p>🔴 {@code WHERE template_id = ?} 必须带上：
     * 少了它，这一句会把<b>全库所有模板</b>的当前版都改掉。
     * 而那在测试里是看不出来的（测试库里通常只有一个模板）。
     *
     * @param templateId    模板编号，必填
     * @param newVersionId  新的当前版编号，必填
     * @return 实际改动行数（该模板的版本总数）。🔴 返回 0 意味着
     *         {@code templateId} 下没有任何版本行 —— 那是「还没发过版就想切当前版」，
     *         调用方<b>必须</b>判它，否则 {@code qlzg_template.current_version_id}
     *         会指向一个不存在的版本，而成文时取模板会拿到 {@code null}
     */
    default int switchCurrent(Long templateId, Long newVersionId) {
        if (templateId == null || newVersionId == null) {
            return 0;
        }
        return TenantUtils.executeIgnore(() -> update(null,
                new LambdaUpdateWrapper<QlzgTemplateVersionDO>()
                        .setSql("is_current = (id = {0})", newVersionId)
                        .eq(QlzgTemplateVersionDO::getTemplateId, templateId)));
    }

}
