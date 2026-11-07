package cn.enlev.ainb.module.qlzg.dal.redis;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

/**
 * 资料上传会话的 Redis DAO —— 「一次拖拽 = 一批」这个事实的唯一存放处
 *
 * <h3>🔴 为什么这件事要放 Redis，而不是放数据库或让前端记着</h3>
 * {@code upload_batch_no} 必须服务端生成（{@link QlzgRedisKeyConstants#MATERIAL_BATCH} 的注释写了理由），
 * 于是「这一次拖拽包含哪些文件」就必须在服务端有一个<b>短命的</b>落脚点：
 * <ul>
 *   <li>放前端：客户端能改分组，「补了三次」可以被合并成「一次交齐」；</li>
 *   <li>放数据库：得建一张临时表，还要一个清理任务去收 abandoned 的行 ——
 *       而这张表<b>只在拖拽到确认之间的几分钟里有意义</b>，用 TTL 表达生命周期是免费的；</li>
 *   <li>放 Redis：TTL 天然表达「过期即消失」，{@code INCR} 天然表达「原子的容量计数」。</li>
 * </ul>
 *
 * <h3>🔴 四个 key：两份不可变数据 + 两个计数器</h3>
 * 会话与待确认文件都<b>写入后不再修改</b>，「已确认几份」与「今天发到第几批」各走一个 {@code INCR}。
 * 这样容量判断与发号都不需要读-改-写：读-改-写在并发下会漏计，
 * 而漏计的表现分别是「声明 20 份的批次实际收进来 25 份」（容量上限形同没设）
 * 与「两次拖拽在时间线上并成同一批」（{@code upload_batch_no} 形同没设）。
 *
 * <h3>⚠️ Redis 丢数据的后果，与批次号跳号是同一条取舍</h3>
 * 清库或换实例会让进行中的拖拽全部失效（{@code MATERIAL_UPLOAD_TOKEN_INVALID}），
 * 用户重新拖一次即可。已经写进 {@code qlzg_material} 的批次号<b>不受影响</b> ——
 * 那一列落在数据库里，Redis 只保管「还没落库的那一段」；
 * 而发号计数器每次预留都会拿库里的 MAX 抬一次地板（{@link #reserveUploadBatchSeq}），
 * 所以清库之后也<b>不会重发</b>一个已经落库的号。
 *
 * @author 走进新时代
 */
@Repository
public class QlzgMaterialUploadRedisDAO {

    /**
     * 上传会话的存活时长
     *
     * <p>24 小时：一次拖拽几百份大文件、跨一个午休、甚至跨一天传完都是正常节奏
     * （§11.1.1：资料本来就是分批到的）。
     * 🔴 不给更短：TTL 到期的表现是「传了一半，剩下的全报令牌失效」，
     * 而用户完全不知道自己做错了什么 —— 他只是去开了个会。
     */
    public static final Duration SESSION_TTL = Duration.ofHours(24);

    /**
     * 批次号预留计数的存活时长
     *
     * <p>2 天：周期段是 {@code yyyyMMdd}，跨天后 key 换成新的，
     * 旧 key 只需活到「不会再有人往它上面 INCR」为止。
     * 给 2 天而不是几小时，是为了容忍跨时区部署与时钟回拨
     * （与 {@code QlzgNoGenerator#FALLBACK_TTL} 同口径）。
     */
    private static final Duration BATCH_NO_SEQ_TTL = Duration.ofDays(2);

    /**
     * 🔴 「把地板抬到 DB 的 MAX」与「INCR 取号」必须是一段 Lua，不能拆成两条命令
     *
     * <p>拆成 {@code SETNX dbMax} + {@code INCR} 会漏：两个并发 prepare 各自读到不同的 DB MAX
     * （中间恰好有一批资料确认落库）时，<b>较小的那个值可能先 SETNX 成功</b>，
     * 于是发出来的号与库里已有的重号 —— 而重号正是这个 key 要防的唯一一件事。
     * 写在一段脚本里由 Redis 单线程执行，两步之间没有任何窗口。
     *
     * <p>⚠️ {@code redis.call('GET', ...)} 在 key 不存在时返回 Lua 的 {@code false}（不是 {@code nil}），
     * 所以用 {@code or '0'} 兜底；两者在 Lua 里都是假值，这一句对两种情况都成立。
     */
    private static final RedisScript<Long> RESERVE_BATCH_NO_SCRIPT = new DefaultRedisScript<>("""
            local current = tonumber(redis.call('GET', KEYS[1]) or '0')
            local floor = tonumber(ARGV[1])
            if floor > current then
                redis.call('SET', KEYS[1], floor)
            end
            local seq = redis.call('INCR', KEYS[1])
            redis.call('EXPIRE', KEYS[1], ARGV[2])
            return seq
            """, Long.class);

    /**
     * 🔴 「取值 + 删键」写成一段 Lua，而不是用 {@code GETDEL}
     *
     * <p>{@code GETDEL} 是 Redis <b>6.2</b> 才加的命令，而本仓唯一受支持的部署形态是裸机
     * {@code java -jar}，私有化环境里遇到的 Redis 常常是 5.x —— 本机开发库实测就是
     * <b>5.0.9（Windows 版）</b>。那条路径上的表现是
     * {@code ERR unknown command 'GETDEL'} → {@code InvalidDataAccessApiUsageException}
     * → 全局异常处理器翻译成「系统异常」，用户拿到一个 500；
     * 而直传分支走到这一步时<b>字节已经进桶了</b>，重传还是同一个错。
     * 要求「Redis ≥ 6.2」不是不行，但那是给部署凭空加一条硬依赖，
     * 而它换来的只是少写四行脚本。
     *
     * <p>Lua 由 Redis 单线程一次执行，{@code GET} + {@code DEL} 的原子性与 {@code GETDEL}
     * 完全等价，而脚本从 Redis 2.6 起就有 —— 与同文件的 {@link #RESERVE_BATCH_NO_SCRIPT}
     * 是同口径。key 不存在时 {@code DEL} 返回 0 且不报错，所以这里不需要 {@code if} 分支；
     * {@code GET} 取不到返回 Lua 的 {@code false}，Redis 把 {@code false} 转成 nil bulk reply，
     * Java 侧收到 {@code null}。
     */
    private static final RedisScript<String> CONSUME_PENDING_SCRIPT = new DefaultRedisScript<>("""
            local value = redis.call('GET', KEYS[1])
            redis.call('DEL', KEYS[1])
            return value
            """, String.class);

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    // ==================== 批次号发号 ====================

    /**
     * 原子地预留一个批次序号，返回该序号（从 1 开始）
     *
     * <p>🔴 这是批次号<b>唯一</b>的发号处。早先的写法是「在 {@code qlzg_project} 的行锁里
     * {@code SELECT MAX(序号) + 1}」，那是错的：行锁只把并发 prepare 排了个队，
     * 而<b>被数的那份状态（资料行）不在锁内写入</b> —— 排到第二个时读出来的还是同一个 MAX，
     * 两批拿到同一个号。锁住了读、没锁住计数。
     *
     * @param projectId 项目编号
     * @param batchDate 批次日期（服务端当天），编进 key 使跨天自然换号
     * @param dbMaxSeq  {@code QlzgMaterialMapper#selectMaxUploadBatchSeq} 读出的
     *                  「库里已用到的最大序号」，一批都没有时为 0。
     *                  🔴 它是<b>地板</b>不是<b>来源</b>：Redis 清库之后靠它把计数器抬回正确位置，
     *                  从而不会重发已落库的号；平时它比计数器小，脚本里那个 {@code if} 不会命中
     * @return 本次预留到的序号
     */
    public long reserveUploadBatchSeq(Long projectId, LocalDate batchDate, long dbMaxSeq) {
        String key = buildBatchNoSeqKey(projectId, batchDate);
        Long seq = stringRedisTemplate.execute(RESERVE_BATCH_NO_SCRIPT, List.of(key),
                String.valueOf(dbMaxSeq), String.valueOf(BATCH_NO_SEQ_TTL.toSeconds()));
        if (seq == null) {
            // 🔴 刻意不兜到 dbMaxSeq + 1：那恰好就是被修掉的那个 bug 的行为，
            //    而它发出来的号可能与库里已有的重号 —— 静默地。宁可让这一次 prepare 失败
            throw new IllegalStateException("批次序号预留失败：Redis 未返回序号（key=" + key + "）");
        }
        return seq;
    }

    // ==================== 批次会话 ====================

    /**
     * 签发一个批次会话
     *
     * @param batchToken 服务端生成的不透明令牌
     * @param session    会话内容，🔴 写入后不可变
     */
    public void saveBatchSession(String batchToken, BatchSession session) {
        String key = buildBatchKey(batchToken);
        stringRedisTemplate.opsForValue().set(key, JsonUtils.toJsonString(session), SESSION_TTL);
    }

    public BatchSession getBatchSession(String batchToken) {
        String value = stringRedisTemplate.opsForValue().get(buildBatchKey(batchToken));
        return value != null ? JsonUtils.parseObject(value, BatchSession.class) : null;
    }

    /**
     * 原子地占一个名额，返回占用后的序号（从 1 开始）
     *
     * <p>🔴 调用方拿返回值与 {@link BatchSession#getCapacity()} 比：超过就是本批已满。
     * 序号本身<b>不回滚</b>（超限时也不 {@code DECR}）——
     * 回滚会让并发下的两次「超限」都以为自己占到了同一个名额。
     * 代价是计数可能虚高，而虚高的方向是<b>更早地拒绝</b>，是安全那一边。
     */
    public long nextConfirmSeq(String batchToken) {
        String key = buildBatchSeqKey(batchToken);
        Long seq = stringRedisTemplate.opsForValue().increment(key);
        // 🔴 每次都续期：进程在 INCR 与 EXPIRE 之间崩溃会留下一个永不过期的 key
        stringRedisTemplate.expire(key, SESSION_TTL);
        return seq != null ? seq : 1L;
    }

    // ==================== 待确认文件 ====================

    /**
     * 登记一个待确认的文件，返回它的一次性令牌
     */
    public void savePendingFile(String pendingToken, PendingFile pendingFile) {
        stringRedisTemplate.opsForValue().set(buildPendingKey(pendingToken),
                JsonUtils.toJsonString(pendingFile), SESSION_TTL);
    }

    /**
     * 🔴 原子地消费一个待确认令牌，取不到返回 null
     *
     * <p>令牌只能用一次。不删的话重放同一个令牌就能凭空多出几行资料，
     * 而多出来的行会抬高缺件检测的份数、也会在附件清单里重复出现 —— 两边都不报错。
     * 取值与删键为什么是一段 Lua（而不是 {@code GETDEL}）见
     * {@link #CONSUME_PENDING_SCRIPT} 的注释。
     *
     * <p>⚠️ 消费发生在业务事务<b>之内</b>，所以事务回滚时令牌已经没了、资料行也没落库，
     * 用户需要重新拖一次。这是刻意的取舍：反过来（提交后再删）一旦删除失败，
     * 令牌就变成可重放的，而重放的后果是<b>静默</b>多出资料行 ——
     * 「让用户多拖一次」远比「让库里多几行谁也说不清的资料」便宜。
     */
    public PendingFile consumePendingFile(String pendingToken) {
        String value = stringRedisTemplate.execute(CONSUME_PENDING_SCRIPT,
                List.of(buildPendingKey(pendingToken)));
        return value != null ? JsonUtils.parseObject(value, PendingFile.class) : null;
    }

    // ==================== key 拼装 ====================

    private String buildBatchKey(String batchToken) {
        return QlzgRedisKeyConstants.MATERIAL_BATCH + tenantId() + ":" + batchToken;
    }

    private String buildBatchSeqKey(String batchToken) {
        return QlzgRedisKeyConstants.MATERIAL_BATCH_SEQ + tenantId() + ":" + batchToken;
    }

    private String buildBatchNoSeqKey(Long projectId, LocalDate batchDate) {
        return QlzgRedisKeyConstants.MATERIAL_BATCH_NO_SEQ + tenantId() + ":" + projectId + ":" + batchDate;
    }

    private String buildPendingKey(String pendingToken) {
        return QlzgRedisKeyConstants.MATERIAL_PENDING + tenantId() + ":" + pendingToken;
    }

    /**
     * 🔴 当前租户编号
     *
     * <p>令牌本身是随机 UUID，理论上跨租户猜中的概率可以忽略；
     * 把 {@code tenantId} 编进 key 不是为了防猜测，是为了<b>隔离</b>：
     * 无租户上下文时归到 0，那条路径本就不该发起上传。
     */
    private Object tenantId() {
        Long tenantId = TenantContextHolder.getTenantId();
        return tenantId != null ? tenantId : 0L;
    }

    // ==================== 值对象 ====================

    /**
     * 一次拖拽的批次会话，🔴 写入后不可变
     */
    @Data
    public static class BatchSession {

        /** 项目编号 */
        private Long projectId;

        /** 服务端发出去的批次号，格式 {@code {projectId}-{yyyyMMdd}-{序号}} */
        private String uploadBatchNo;

        /** 批次日期（服务端当天） */
        private LocalDate batchDate;

        /** 发起人。confirm 时比对，防止 A 拖的批次被 B 确认进去 */
        private Long userId;

        /**
         * 🔴 本批声明的份数上限 = 拖入那一刻的 {@code files.length}
         *
         * <p>它是批次号不可伪造的关键：上限在<b>拖入那一刻</b>就定死了，
         * 那时客户端还不知道自己会不会有第二次拖拽。
         * 想通过「先声明一个很大的上限」把两次提交合并成一批是可以的，
         * 但那样时间线上会明明白白写着「声明 10000 份、实到 3 份」—— 🔴 可见，而不是静默。
         */
        private Integer capacity;

        /**
         * 发起本次拖拽的客户端类型（{@code web} / {@code app} / {@code desktop}）
         *
         * <p>🔴 在 prepare 时判定一次、confirm 时沿用，不重新判定：
         * 同一次拖拽的 20 个 confirm 请求理论上可能来自不同的 UA（代理、重试），
         * 让它们落进同一批却是不同的 {@code uploader_client_type}，
         * 时间线上就会出现「第 2 批 · web 传了 15 份、desktop 传了 5 份」这种没人能解释的行。
         */
        private String clientType;
    }

    /**
     * 一个待确认的文件，🔴 写入后不可变、只能被消费一次
     */
    @Data
    public static class PendingFile {

        /** 待确认的类型：需要真的上传 */
        public static final String KIND_UPLOAD = "UPLOAD";
        /** 待确认的类型：秒传命中，复用已有对象 */
        public static final String KIND_REUSE = "REUSE";

        /** 所属批次令牌 */
        private String batchToken;

        /** 在本次拖拽里的下标，从 0 开始。仅用于把响应与请求对位 */
        private Integer index;

        /** {@link #KIND_UPLOAD} 或 {@link #KIND_REUSE} */
        private String kind;

        /** 项目编号 */
        private Long projectId;

        /** 发起人 */
        private Long userId;

        /** 文件名（原始名，不做任何语义解析） */
        private String fileName;

        /** MIME 类型，允许空 */
        private String mimeType;

        /**
         * 🔴 {@link #KIND_REUSE} 时有值：秒传命中的那个文件编号
         *
         * <p>🔴 这个 id <b>从不</b>下发给前端。前端拿到的只有本令牌 ——
         * 下发 id 等于交出一个可伪造的句柄，客户端能拿它去 confirm，
         * 把一份<b>别的</b>文件挂成本项目的资料。
         */
        private Long fileId;

        /** 🔴 {@link #KIND_UPLOAD} 时有值：预签名返回的存储配置编号 */
        private Long configId;

        /** 🔴 {@link #KIND_UPLOAD} 时有值：对象 key */
        private String path;

        /** 🔴 {@link #KIND_UPLOAD} 时有值：规范访问地址（预签名返回的那个，infra 登记时会去签名参数） */
        private String url;

        /**
         * 客户端声明的 SHA256（小写十六进制 64 位），允许空
         *
         * <p>🔴 这是<b>声明</b>，不是事实：直传的字节服务端没读过，
         * 读一遍就等于把 §1.9 / 三轮要求 5 要避开的「过堆」重新引回来。
         * 抽取任务会在<b>同一条 Tika 流上</b>重算一次并覆盖它（零额外 I/O），
         * 不一致时记 WARN 并写进 {@code extract_error}。
         * 超过 50 MB 的文件不抽取，所以那一份的声明<b>永远不会被校验</b> ——
         * 而大文件恰恰是秒传最有价值的场景。这是一个已知的、有日期的缺口，理由见
         * {@code QlzgMaterialDO#sha256} 的注释。
         */
        private String sha256;

        /** 客户端声明的字节数。🔴 仅用于展示，<b>不作为计量依据</b> —— 计量走服务端 HEAD */
        private Long declaredSize;
    }

}
