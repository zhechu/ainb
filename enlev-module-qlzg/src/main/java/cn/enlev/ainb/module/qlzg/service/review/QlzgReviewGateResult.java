package cn.enlev.ainb.module.qlzg.service.review;

/**
 * 一次<b>已落库</b>的复核运行的结果 —— {@link QlzgReviewGateService} 内部两步之间的传值
 *
 * <h3>🔴 本 record 存在的唯一理由是「未清零条数必须在那次运行的事务<b>里面</b>算」</h3>
 * 闸 C 的落库刻意跑在 {@code PROPAGATION_REQUIRES_NEW} 里，
 * 好让「被 BLOCK 拦下的那一次定稿」也在档案里留下一行
 * （理由写在 {@link QlzgReviewGateService} 的类注释上）。
 * 而外层 {@code finalizeReport} 的事务是 MySQL 默认的 {@code REPEATABLE READ}：
 * 它的读视图在第一条查询时就固定了，<b>看不见</b>内层事务随后提交的行。
 * 于是「先落库、回到外层再 {@code selectBlockingRows} 数一遍」这个写法
 * 会数到 <b>0</b> —— 一份有 12 条未清零 BLOCK 的报告照样定稿，
 * 全程 200 无异常，而库里那 12 行明细好端端躺着。
 *
 * <p>🔴 这类缺陷在现场<b>极难复现</b>：把隔离级别改成 {@code READ COMMITTED}
 * 它就好了，而没有人会怀疑是隔离级别。所以判据必须在这里就算完、
 * 只把<b>数字</b>传出去，不把「回去再查一次」这个动作留给调用方。
 *
 * @param reviewId           新写的那一行 {@code qlzg_review} 的 id，
 *                           即 {@code qlzg_report.gate_c_bypassed_run_id} 要填的值
 * @param blockCountUnwaived 🔴 <b>未清零</b>的 BLOCK 条数（已豁免的不计），
 *                           闸 C 的判据就是它，<b>不是</b> {@code qlzg_review.block_count}
 *                           （那一列是<b>命中数</b>，含已豁免的，见
 *                           {@code QlzgReviewDO#getBlockCount()}）
 * @author 走进新时代
 */
public record QlzgReviewGateResult(Long reviewId, int blockCountUnwaived) {

    public QlzgReviewGateResult {
        if (reviewId == null) {
            throw new IllegalArgumentException("reviewId 不得为 null：落库那一步必须已经拿到"
                    + "新行的 id，否则 gate_c_bypassed_run_id 无从回填");
        }
        if (blockCountUnwaived < 0) {
            throw new IllegalArgumentException("blockCountUnwaived = " + blockCountUnwaived
                    + "，负数只可能是「命中数减去结转数」这类算术写错了 —— "
                    + "而闸 C 的判据是 > 0，一个负数会静默放行");
        }
    }

}
