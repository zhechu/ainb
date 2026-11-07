package cn.enlev.ainb.module.qlzg.service.material;

import java.time.Duration;

/**
 * 资料正文抽取 Service —— Tika 流式抽取 + SHA256 复核 + EXIF 查勘信息
 *
 * <h3>🔴 为什么抽取必须异步（§13.7.4 第 2、3 条）</h3>
 * 150 MB 的 PDF 用 Tika 同步抽正文要<b>几分钟</b>，同步 = 界面卡死。
 * 但真正的理由不是性能，是<b>产品</b>：
 * 「传完了但要等 3 分钟才能动」和「传完了，你可以先干别的，抽好了我告诉你」是两个产品。
 * 所以确认接口<b>立刻</b>返回 {@code material_id}、{@code extract_status = PENDING}，
 * 抽取在专用线程池里跑，跑完在资料面板亮一个点（§13.7.5 第 4 条，<b>不弹窗</b>打断正在填字段的人）。
 *
 * <h3>🔴 流式抽取：字节<b>不落</b> {@code byte[]}</h3>
 * {@code TikaInputStream} 直接从 {@code FileApi#getFileContentStream} 返回的流上读。
 * 反面教材就在本仓库里：{@code AiKnowledgeDocumentServiceImpl#readUrl} 用
 * {@code ByteArrayResource} 把整个文件全量入堆 —— 300 份扫描件同时入堆就是 OOM。
 *
 * <p>⚠️ 但要说清楚：<b>只有 S3 存储真的做到了流式</b>。
 * {@code FileClient#getContentStream} 的默认实现是
 * {@code new ByteArrayInputStream(getContent(path))}，也就是先把整个文件读进堆再包一层流 ——
 * DB / LOCAL / FTP / SFTP 四种存储走的都是它。「加了个流式 API」本身并不等于流式。
 * 私有化部署（多为 LOCAL）因此仍受堆大小限制，这是那个部署形态的固有代价。
 *
 * <h3>🔴 SHA256 在<b>同一条流</b>上重算，零额外 I/O</h3>
 * confirm 时存的摘要是<b>客户端的声明</b>（HEAD 响应没有 body，服务端那时算不出来；
 * 要算就得把整个对象读回来，那正是要避免的过堆）。抽取时字节本来就要流过去，
 * 顺手用 {@code DigestInputStream} 过一遍就是真实值。不一致的真因只有两种：
 * 字节在传输/存储途中变了，或者上传时选错了文件，记 WARN 并覆盖。
 *
 * <p>🔴 <b>「在同一条流上顺手算一遍」能不能成立，取决于那条流肯不肯被回退</b> ——
 * 上面刚说完 {@code FileClient#getContentStream} 的默认实现给的是
 * {@code ByteArrayInputStream}，而它 {@code markSupported()} 返回 <b>true</b>，
 * {@code FilterInputStream} / {@code DigestInputStream} 又把这个「支持」原样透传上去；
 * Tika 于是<b>不</b>自己包缓冲，直接在同一条流上做类型探测（实测一份 37273 字节的 docx
 * 被 mark/reset 了 <b>10 轮</b>），而 {@code MessageDigest} 是单向累加、回退不了 ——
 * 摘要因此吃了 <b>76209</b> 字节。正文抽取完全正常（字符数一字不差），
 * 所以它不会以「抽不出字」的形式暴露；暴露出来的是<b>每一次上传</b>都覆写掉客户端
 * 本来正确的声明、污染 {@code idx_tenant_sha256} 的秒传、并给用户写一句
 * 「请核对这份资料是不是委托方要的那一份」的假指控。S3 那一家天然免疫
 * （它的流架在 HTTP 连接上，不支持 mark）。
 * 修法是让摘要流对外宣称<b>不支持</b> mark/reset，逼 Tika 在它之上自己包缓冲；
 * 守卫是 {@code QlzgMaterialDigestStreamTest}（真的跑一遍 Tika 并比摘要），
 * 机理全文见 {@code QlzgMaterialExtractServiceImpl.EofTrackingDigestInputStream}。
 *
 * <p>🔴 但<b>超过 50 MB 的文件永不抽取</b>（{@code SKIPPED_TOO_LARGE}），
 * 所以它们的声明<b>永不被校验</b> —— 而大文件恰恰是秒传最有价值的场景。
 * 这是一个已知的、有日期的缺口，理由全文见 {@code QlzgMaterialDO#sha256}。
 *
 * <h3>🔴 不做 OCR</h3>
 * 扫描件抽不出文本是<b>正常终态</b>（{@code SUCCESS} + {@code text_content} 为空，
 * 前端显示「无可检索正文」，<b>不是</b>红色错误）。M1 下这类资料走多模态识别 ——
 * 图片直接给视觉模型，不做 OCR 中转，因为 OCR 会丢失版式信息，
 * 而产权证的关键字段恰恰依赖版式位置（§11.1.2）。
 * 所以 PDF 解析显式 {@code NO_OCR}：不依赖客户机器上装没装 Tesseract，
 * 也不会让一份 300 页的扫描件把线程池占住几十分钟。
 *
 * @author 走进新时代
 */
public interface QlzgMaterialExtractService {

    /**
     * 🔴 「一次抽取多久没有进展就算它已经死了」的阈值
     *
     * <h3>为什么必须有这一步</h3>
     * {@code claimTask} 的条件是 {@code worker_id IS NULL}，
     * 所以 JVM 崩在抽取中途（{@code kill -9}、OOM 被系统杀掉、升级重启撞上
     * {@code awaitTermination} 的 30 秒）之后，那一行的 {@code worker_id} 还挂着、
     * {@code status} 还是 RUNNING，于是 {@code claimTask} <b>永远</b>返回 0。
     * 而「重新抽取」是 I6 的 reaper 落地之前<b>唯一</b>的恢复路径
     * （见 {@code QlzgMaterialService#reExtract}），分不清「别人正在跑」与「占着的人已经死了」，
     * 就等于把那条路径堵死：用户点重新抽取，转一圈，什么都没发生，日志里连一条 WARN 都没有。
     *
     * <h3>🔴 为什么这个常量挂在接口上，而不是留在实现类里</h3>
     * 它有<b>两个</b>消费方，而这两个消费方<b>必须是同一个数</b>：
     * <ul>
     *   <li>{@link #hasLiveExtractWorker} —— 判「这份资料的抽取还有没有活人在管」，
     *       供 {@code QlzgMaterialService#reExtract} 决定要不要放行；</li>
     *   <li>实现类里 {@code claim} 抢不动时的判死 —— 供 worker 线程决定要不要强抢。</li>
     * </ul>
     * 两份拷贝会漂：放行侧写 5 分钟、抢占侧写 30 分钟的话，
     * 用户点「重新抽取」得到「已派发」，而派发出的那一次在抢占侧被判为
     * 「有活人」直接返回 —— 界面上是一次成功的重试，实际上什么都没发生。
     *
     * <p>⚠️ I1 里<b>没有</b>周期刷心跳的线程 —— {@code heartbeat_at} 只在抢占那一刻与收尾那一刻写，
     * 所以它实际上等于「开始抽取的时刻」，这个阈值也就是「一次抽取最长允许多久」。
     * 30 分钟对着三条边界（50 MB / 200 万字符 / 关掉 OCR）是极宽松的：
     * 真实的一份评估技术资料是几十秒到几分钟。
     *
     * <p>🔴 代价说清楚：阈值定短了会把<b>还在跑</b>的抽取判死，于是两个 worker 同时写同一份正文。
     * 损伤是有界的 —— 两个 worker 读的是同一个文件、写的是同一段文本，
     * 而旧 worker 的 {@code releaseWorker} 会因为 {@code WHERE worker_id = ?} 匹配不上而返回 0，
     * 不会把新 worker 的抢占信息抹掉；{@code finishTask} 同样带 {@code worker_id}，
     * 所以旧 worker 的收尾也覆盖不了新 worker 的状态（只会留一条 WARN）。
     * 宁可让「卡死」有救，也不要让「慢」变成两个 worker ——
     * 而「慢」这一侧本来就有三条边界兜着。
     */
    Duration STALE_AFTER = Duration.ofMinutes(30);

    /**
     * 异步派发一次抽取
     *
     * <p>🔴 <b>永不抛异常</b>：调用方是「确认事务提交之后」的那一脚，
     * 那时候资料行已经落库、用户已经看到「传完了」。这时抛出去，
     * 用户看到的是一个失败提示，而实际上资料<b>已经收进来了</b> ——
     * 他会重传一次，于是同一份文件在项目里出现两行。
     * 派发失败只记 ERROR，绝不向调用方抛。
     *
     * <p>🔴 队列满（{@code RejectedExecutionException}）时会把资料行改写成
     * {@code FAILED} + 一句具体的 {@code extract_error}，而不是让它停在 {@code PENDING}：
     * 停在 {@code PENDING} 的表现是资料面板上<b>永远</b>转圈，而 {@code PENDING} 与
     * {@code RUNNING} 都是非终态，「重新抽取」原本会因为「正在进行中」而拒绝 ——
     * 于是那份资料既抽不出来、又不允许重抽，日志里只有一条 ERROR。
     * 改成 {@code FAILED} 之后用户看到的是一个可以点的按钮。
     *
     * <p>⚠️ 没有租户上下文那一支<b>改不了</b>（MP 的租户拦截器会拼出 {@code tenant_id = null}），
     * 它确实会停在 {@code PENDING}，靠 {@link #hasLiveExtractWorker} 放行。
     *
     * <p>🔴 提交时捕获当前租户上下文并在 worker 线程里重建：
     * {@code TenantContextHolder} 是 ThreadLocal，异步线程里是空的，
     * 而 {@code QlzgMaterialDO} / {@code QlzgTaskDO} 都继承 {@code TenantBaseDO} ——
     * 没有租户上下文的话查询会拼出 {@code tenant_id = null}，一条都查不到，
     * 表现是「资料传上去了、但永远显示解析中」。
     *
     * @param materialId 资料编号
     */
    void dispatchAsync(Long materialId);

    /**
     * 同步执行一次抽取（worker 线程里跑的就是它）
     *
     * <p>🔴 幂等：任务靠 {@code idempotency_key = "EXTRACT:" + materialId} 定位，
     * 抢占靠 {@code claimTask} 的 DB CAS。抢不到（返回 0）就直接返回 ——
     * 说明已经有人在抽了。<b>必须检查影响行数</b>，否则两个实例会同时写同一份正文，
     * 而这一步不会有任何报错。
     *
     * <p>⚠️ 本方法<b>不</b>吞异常之外的错误：抽取失败会写
     * {@code extract_status = FAILED} + {@code extract_error}，然后正常返回。
     * 它不向调用方抛，因为调用方是线程池，抛出去只会变成一条没人看的日志。
     *
     * @param materialId 资料编号
     */
    void extract(Long materialId);

    /**
     * 判「这份资料的正文抽取，此刻还有没有活着的 worker 在管」
     *
     * <p>🔴 这个方法存在的唯一理由是让 {@code reExtract} 能<b>放行卡死的那一支</b>。
     * 资料行的 {@code extract_status} 只有五个值，而「非终态」有两个完全不同的含义：
     * <ul>
     *   <li>{@code RUNNING} + 心跳新鲜 = <b>真的有人在抽</b>，此时重派只会得到
     *       「已被别的 worker 抢走」，界面上却是一次成功的重试；</li>
     *   <li>{@code PENDING}（派发被拒 / 没有租户上下文 / JVM 崩在派发之前）、
     *       或 {@code RUNNING} 但心跳早于 {@link #STALE_AFTER} = <b>已经没人管了</b>，
     *       此时不放行就是永久卡死。</li>
     * </ul>
     * 只看 {@code extract_status} 分不清这两者，而分不清的代价是「重试按钮永远点不动」，
     * 且不报任何错。
     *
     * <p>🔴 判据是 {@code qlzg_task} 的 {@code worker_id} + {@code heartbeat_at}，
     * <b>不是资料行的 {@code update_time}</b>：{@code update_time} 会被任何一次无关的
     * 字段更新刷新（人工归类、改查勘信息），用它判活会把正在跑的抽取误判成死的。
     * 与 {@code QlzgTaskMapper#selectStaleRunningList} 是同一条纪律（§11.18.4，测试 #26）。
     *
     * <p>🔴 放行是<b>安全</b>的，因为它与 {@code claim} 里的 {@code isBlockedByDeadWorker}
     * 是<b>同一个谓词、同一个 {@link #STALE_AFTER}</b>：这里说「死了」，抢占侧也会说「死了」
     * 并强制释放；这里说「活着」，抢占侧也抢不动。两侧永远一致，
     * 不会出现「放行侧说死了、抢占侧说活着」那种「界面提示已重新派发、实际什么都没发生」的组合。
     * 至于把还在跑的判成死的那一侧损伤，见 {@link #STALE_AFTER} 的注释（有界，且 CAS 兜着）。
     *
     * @param materialId 资料编号
     * @return true 表示确实有 worker 占着它，调用方应当拒绝重派
     */
    boolean hasLiveExtractWorker(Long materialId);

    /**
     * 人工点「重新抽取」时，把这份资料的抽取任务清回「一轮全新的首次尝试」
     *
     * <p>🔴 归零的是 {@code retry_count}。不归零的话，
     * {@code MAX_RETRY_COUNT}（2）撞满之后 {@code extract} 会立刻再写一次
     * 「已重试到上限」，于是那个按钮<b>永久</b>按死 —— 而用户唯一的出路是删掉资料重传，
     * 重传换的是一个新的 {@code material_id}，已经引用旧 id 的缺件覆盖、
     * 定稿披露块、乃至 I6 的 {@code qlzg_provenance} 全部指空。
     * 上限要防的是「无限重试 × 每次都计费」把配额烧穿，人在环里点一次不构成那个循环。
     *
     * <p>顺带清掉 {@code worker_id} / {@code started_at} / {@code finished_at} /
     * {@code heartbeat_at} / {@code error_msg} / {@code progress}，并把 {@code status} 打回
     * {@code PENDING}：{@code extract} 靠 {@code status != PENDING} 判「这是一次重试」，
     * 打回 PENDING 就等于告诉它「按首次算」。
     *
     * <p>🔴 中断那四列（{@code interrupt_state} 与谁 / 什么时候 / 为什么）<b>刻意不动</b>：
     * 它们是给监管追问留的痕，而 I1 的抽取任务本来也没有中断入口。
     *
     * <p>🔴 <b>只能在 {@link #hasLiveExtractWorker} 返回 false 之后调用</b>。
     * 这两步之间不是原子的，所以实现里带了 {@code worker_id} 的 CAS：
     * 真在这期间被别人抢到了就放弃归零（影响行数 0，记 WARN），
     * 否则会把一个正在跑的任务的抢占信息抹掉 —— 而抹掉的表现是那个 worker 的
     * {@code releaseWorker} / {@code finishTask} 全部匹配不上，任务被永久占住。
     *
     * @param materialId 资料编号。任务行还不存在时静默返回（没派发过，没有额度可归零）
     */
    void resetForManualRetry(Long materialId);

}
