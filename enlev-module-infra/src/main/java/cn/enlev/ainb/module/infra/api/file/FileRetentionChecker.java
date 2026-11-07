package cn.enlev.ainb.module.infra.api.file;

import java.util.Collection;
import java.util.Map;

/**
 * 文件<b>保留期 / 引用</b>检查扩展点（方案 §5.2 B9 第 ① 步、§11.12 闸 G-09）
 *
 * <p>infra 定义、业务模块实现。删除文件之前 {@code FileServiceImpl} 会把待删的 id 逐个交给
 * 容器里<b>全部</b>实现过一遍，任何一个说「锁着」就整批不删。
 *
 * <h3>🔴 为什么要有这个扩展点，而不是在 infra 里直接查业务表</h3>
 * {@code infra_file} 是全平台共用的字节仓库，它<b>不知道</b>自己存的是头像、表单附件，
 * 还是一份要保存 30 年的法定评估档案 —— 那个语义长在业务模块的表里
 * （{@code qlzg_archive.retain_until}、{@code qlzg_report.status}）。
 * 让 infra 去 join 业务表会把依赖方向反过来（{@code infra → qlzg}），
 * 而 §5.4 定的是 {@code qlzg → infra} 单向。SPI 是让「语义在业务侧、动作在 infra 侧」
 * 唯一不违反那条方向的写法。
 *
 * <h3>🔴 为什么返回 Map 而不是直接抛异常</h3>
 * 两个理由，都不是风格问题：
 * <ol>
 *   <li>{@code deleteFileList} 是<b>批量</b>入口。让实现自己抛的话，它只报得出遇到的第一个，
 *       用户改完再提交又撞上第二个 —— 而返回「锁着的那些 id → 各自的原因」，
 *       infra 可以一次性把全部原因摆出来。</li>
 *   <li>抛什么异常、用哪个错误码是<b>infra 的口径</b>（{@code FILE_RETENTION_LOCKED}）。
 *       让每个实现自己抛，等于让每个业务模块各造一个错误码与一句措辞，
 *       而这句话是要给客户的合规人员看的。</li>
 * </ol>
 *
 * <h3>⚠️ 实现的三条纪律</h3>
 * <ul>
 *   <li><b>只读</b>。这里不是事务边界，写库会让「检查一下能不能删」变成一次副作用。</li>
 *   <li><b>查不到就当作不锁</b>，不要抛。抛出来的异常会变成一次 500，
 *       而 500 在删除入口上的表现是「删不掉、也不知道为什么」——
 *       比一条说清了原因的 {@code FILE_RETENTION_LOCKED} 难排查得多。
 *       🔴 但这条<b>不</b>等于「出错就放行」：实现内部真的炸了应该让它炸到
 *       {@code FileServiceImpl} 外面去，那是一次响的失败；
 *       「本模块管的那些表里没有这个 id」才是正常的不锁。</li>
 *   <li><b>宁可多锁</b>。B9 的代价是不对称的：多锁一次，用户看到的是一句
 *       「这份文件在档案保留期内」，他能去查；少锁一次，销毁的是一份法定档案
 *       （法第 29 条 30 年，第 50 条罚则是机构停业 6–12 个月 + 违法所得 1–5 倍罚款），
 *       而对象存储的删除<b>不可撤销</b>。</li>
 * </ul>
 *
 * @author 走进新时代
 * @see cn.enlev.ainb.module.infra.service.file.FileService#deleteFile(Long)
 * @see cn.enlev.ainb.module.infra.service.file.FileService#deleteFileList(java.util.List)
 */
public interface FileRetentionChecker {

    /**
     * 这批 id 里，哪些被本模块锁着
     *
     * @param fileIds 待删的 {@code infra_file.id}，<b>非空</b>（调用方已经过滤过空集合）
     * @return 锁着的 {@code fileId → 给人看的原因}；一个都不锁时返回<b>空 Map</b>，
     *         🔴 不要返回 {@code null} —— 调用方直接遍历它，返回 null 就是一次 NPE，
     *         而 NPE 在删除入口上表现成 500，把「锁着」这件事整个盖掉
     */
    Map<Long, String> findLockedFiles(Collection<Long> fileIds);

}
