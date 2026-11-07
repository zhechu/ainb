package cn.enlev.ainb.module.qlzg.dal.mysql.archive;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.archive.QlzgArchiveDO;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;

/**
 * 档案归档 Mapper
 *
 * <h3>🔴🔴 本 Mapper <b>只读</b>，这是刻意的</h3>
 * {@code QlzgArchiveDO} 的类注释写了：本表不提供删除与修改入口，
 * 因为 {@code retain_until} 是那个 30 年的到期日，
 * 而<b>一条能被 UPDATE 的保留期等于没有保留期</b> ——
 * 把它改成昨天，任何删除检查都会放行。
 *
 * <p>🔴 所以这里<b>不封装</b> {@code updateById} / {@code deleteById} 的任何业务变体。
 * {@code BaseMapperX} 从 MP 继承了它们，编译期拦不住 ——
 * 拦住的是<b>评审</b>：本 Mapper 里出现任何一个 UPDATE 或 DELETE，
 * 都应当被当成缺陷退回，而不是当成「新需求」。
 * 归档行的写入（I31 交付）也应当只走 {@code insert}，
 * 而 {@code insert} 之后那一行就再也不该被本模块碰。
 *
 * <h3>🔴 本表 {@code tenant_id} 是 {@code NOT NULL DEFAULT 0}，走正常租户拦截</h3>
 * 一份档案是某个机构的法定义务，没有平台共享的档案。
 * 于是 {@link #selectListInRetention} 查到的天然就是<b>本机构</b>的锁 ——
 * 这与 {@code FileServiceImpl#validateFileTenant} 是同一件事的两端：
 * 那边保证你只能删自己租户的文件，这边保证你自己租户的档案也删不掉。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgArchiveMapper extends BaseMapperX<QlzgArchiveDO> {

    /**
     * 仍在保留期内的归档行（{@code retain_until >= today}）
     *
     * <h3>🔴 判据是 {@code >=}，这里<b>刻意偏离</b>方案 §11.12 line 5053 的字面写法</h3>
     * V5 第 ① 步的原话是「命中且 {@code retain_until > today} → 抛」。
     * 而 {@code > today} 在到期日<b>当天</b>就把这份档案放出去了：
     * {@code retain_until = 2056-11-03} 的那一行，在 2056-11-03 当天不满足 {@code > today}，
     * 于是那一天删它是「合规」的 —— 而 G-09 同一行写的是
     * 「{@code retain_until} <b>未到期</b>，任何删除/清理任务都必须跳过这些文件」，
     * 「保存至 11 月 3 日」的那一天显然还没过完。
     *
     * <p>🔴 两个方向的代价不对称，所以取 {@code >=}：
     * <ul>
     *   <li>{@code >=} 错了 —— 一份档案多锁一天。清理任务第二天照跑，没有任何人受损。</li>
     *   <li>{@code >} 错了 —— 30 年法定档案在最后一天被物理删除，
     *       对象存储的删除<b>不可撤销</b>，而第 50 条的罚则是机构停业 6–12 个月。</li>
     * </ul>
     * B9 整条的立意就是「失败必须落在安全的那一侧」，这里按同一个立意取 {@code >=}。
     * <p>⚠️ 这是<b>有记录的偏离</b>，不是笔误：改回 {@code >} 之前先回答上面那一句
     * 「到期日当天算不算未到期」，而答案不在代码里、在法务口径里。
     *
     * <p>⚠️ 走的是 {@code idx_retain_until}（脚本 05 为「保留期扫描 job」建的那一个）。
     * 🔴 但 {@link QlzgArchiveDO#getFileManifest()} 是 {@code json} 列，
     * <b>没有</b>办法在 SQL 里按它过滤（MySQL 的 JSON 函数在这里既走不了索引、
     * 也让「清单里有哪些 file_id」这个判据从代码里搬到 SQL 字符串里）。
     * 所以形状是「按到期日把行捞回来、在 Java 里解析清单」：
     * 在保留期内的归档行是一个<b>小集合</b>（一份报告一行），
     * 而删除文件是一个<b>低频</b>动作，这个组合下捞回来解析是划算的。
     *
     * <p>🔴 {@code select} 只挑四列：判定要 {@code retain_until} 与 {@code file_manifest}，
     * 报错要说得出是哪一份档案（{@code archive_no} 与 {@code report_id}）。
     * {@code migration_history} 同样是 {@code json}，而它与本判定无关 ——
     * 30 年尺度上那一列会长到几十条搬迁记录，整行取回来是白白的传输。
     *
     * @param today 今天，由调用方给（🔴 不在这里 {@code LocalDate.now()}：
     *              判据里的「今天」必须与调用方其它时间判定同源，
     *              否则一次跨零点的调用会在两个地方读到不同的日期）
     * @return 仍在保留期内的归档行，按 {@code retain_until} 升序
     */
    default List<QlzgArchiveDO> selectListInRetention(LocalDate today) {
        if (today == null) {
            return Collections.emptyList();
        }
        // 🔴 不写成 new LambdaQueryWrapperX<...>().ge(...)：
        //    LambdaQueryWrapperX 只把 in / eq / orderByDesc / last 等几个方法重写成返回自己，
        //    ge 不在其中（只有 geIfPresent）—— 它返回父类 LambdaQueryWrapper，
        //    赋值给 X 那一支编译不过。所以这里先建对象、再逐个调用，不接返回值
        LambdaQueryWrapperX<QlzgArchiveDO> wrapper = new LambdaQueryWrapperX<>();
        wrapper.ge(QlzgArchiveDO::getRetainUntil, today);
        wrapper.select(QlzgArchiveDO::getId, QlzgArchiveDO::getReportId,
                QlzgArchiveDO::getArchiveNo, QlzgArchiveDO::getRetainUntil,
                QlzgArchiveDO::getFileManifest);
        wrapper.orderByAsc(QlzgArchiveDO::getRetainUntil);
        return selectList(wrapper);
    }

}
