package cn.enlev.ainb.module.infra.api.metering;

import cn.enlev.ainb.module.infra.api.metering.dto.FileUsageLogCreateReqDTO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * 文件计量 API 接口 —— {@code infra_file_usage_log} 的<b>唯一</b>对外写入口
 *
 * <h3>🔴 只有 create，没有 update / delete / 查询</h3>
 * 这不是「约定不要调」，是<b>根本没有这些方法</b>（§10.8）。
 * 客户对账单有异议时，必须能拿出「当时就是这么记的」；
 * 一个能被改的计量表，拿出来也证明不了任何事。
 * 唯一的例外是 I6 的 {@code FileUsageReconcileJob}（回填 {@code actual_bytes} / {@code meter_kind}），
 * 它走 infra 内部的 Service，🔴 方法名里必须带 {@code reconcile} 以便 §11.14.1 判据 2 的 grep 能单独找出它。
 *
 * <h3>🔴 为什么不做成拦截器 / AOP，让调用方什么都不用写</h3>
 * §1.9 的整个方向是把文件流量从「服务端中转」搬到「presign 直传直下」，
 * 而拦截器只能看见<b>过堆的那一部分</b> —— 也就是恰好漏掉主路径。
 * 照 B6 字面去做，会得到一个「上线即失效」的采集点：它照样在跑、照样在记日志，
 * 所以看起来是好的，而账单上直传的那部分永远是 0。
 *
 * <h3>🔴 调用方必须与业务在同一个事务里调</h3>
 * §11.14.1 纪律 ①：计量失败就让业务一起回滚。
 * 这个实现<b>不吞异常、也不开新事务</b>。听起来激进，但反过来更糟 ——
 * 「先成功后补记」意味着补不上的那笔流量<b>永久免费且不留痕迹</b>：
 * 一次数据库抖动导致的上传失败用户可以重试，一笔悄悄没记上的流量永远追不回来。
 *
 * @author 走进新时代
 */
public interface FileUsageApi {

    /**
     * 记一条计量流水
     *
     * <p>🔴 {@code storageKind} 由本方法按 {@code configId} 解析，不接受调用方传入；
     * {@code userId} / {@code deptId} 留空时取当前登录用户（部门是<b>快照</b>，不做事后 join）。
     *
     * @param reqDTO 流水内容
     * @return 流水编号
     */
    Long createFileUsageLog(@Valid @NotNull(message = "计量流水不能为空") FileUsageLogCreateReqDTO reqDTO);

}
