package cn.enlev.ainb.module.qlzg.dal.redis;

/**
 * qlzg（启凌智估）Redis Key 常量
 *
 * @author 走进新时代
 */
public interface QlzgRedisKeyConstants {

    /**
     * 单据号流水计数的<b>回落</b>计数
     *
     * KEY 格式：{@code qlzg:no:{tenantId}:{scope}:{yyyyMMdd}}
     * VALUE 格式：自增整数
     *
     * <p>🔴 只有「机构<b>没有</b>配 {@code infra_bill_template}」时才会走到这里。
     * 配了的走 {@code BillTemplateRedisDAO} 自己那把 key（{@code infra:bill_template:no:...}），
     * 两套计数互不相干 —— 这是刻意的：机构改了模板的前缀或流水位数，
     * 不该把平台默认格式的计数器一起带跑。
     *
     * <p>{@code tenantId} 段是隔离的根据：A 机构出了 0001，B 机构仍从 0001 开始。
     * 无租户上下文时为 0（定时任务、内部调用），而那条路径本就不该发业务号。
     *
     * <p>周期段直接编码在 key 里，跨天时 key 变成新的、{@code INCR} 从 1 开始，
     * 旧 key 靠 TTL 自然消亡 —— 不需要定时任务去「重置流水」。
     */
    String NO_SEQUENCE = "qlzg:no:";

    /**
     * 上传批次会话（一次拖拽 = 一批）
     *
     * KEY 格式：{@code qlzg:material:batch:{tenantId}:{batchToken}}
     * VALUE 格式：{@code QlzgMaterialUploadRedisDAO.BatchSession} 的 JSON
     *
     * <p>🔴 <b>写入后不可变</b>。批次号、项目号、发起人、声明份数上限全在签发那一刻定死，
     * 之后只读不写 —— 「已确认几份」走另一个 {@code INCR} 计数 key，
     * 这样容量判断是原子的，不需要 Lua、也不需要读改写。
     *
     * <p>🔴 为什么批次号要落 Redis 而不是直接返回给前端、让前端 confirm 时带回来：
     * 带回来的话前端就能塞一个<b>旧</b>批次号，把两次提交合并成一批 ——
     * 而 {@code qlzg_material.upload_batch_no} 这一列存在的唯一理由，
     * 就是不让「补了三次」看起来像「一次交齐」。令牌是不透明的，
     * 它指向的批次号由服务端自己保管。
     */
    String MATERIAL_BATCH = "qlzg:material:batch:";

    /**
     * 上传批次的已确认份数计数
     *
     * KEY 格式：{@code qlzg:material:batch-seq:{tenantId}:{batchToken}}
     * VALUE 格式：自增整数
     *
     * <p>🔴 单独一个 key 而不是 {@link #MATERIAL_BATCH} 里的一个字段，
     * 就是为了能用 {@code INCR}：读-改-写在并发确认下会漏计，
     * 而漏计的表现是「声明 20 份的批次实际收进来 25 份」—— 容量上限形同没设。
     *
     * <p>⚠️ 与 {@link #MATERIAL_BATCH_NO_SEQ} 是<b>两回事</b>，名字只差一个 {@code no}：
     * 本 key 数的是「这一批已经确认了几份」（分母是 {@code capacity}），
     * 那个数的是「这个项目今天发到第几批了」（分母不存在，一直涨）。
     */
    String MATERIAL_BATCH_SEQ = "qlzg:material:batch-seq:";

    /**
     * 「某项目某天已发到第几批」的<b>预留</b>计数
     *
     * KEY 格式：{@code qlzg:material:batch-no-seq:{tenantId}:{projectId}:{yyyyMMdd}}
     * VALUE 格式：自增整数
     *
     * <h3>🔴 为什么 {@code SELECT MAX(序号)} 不够，非要再加一个 Redis 计数</h3>
     * 批次号是从 {@code qlzg_material.upload_batch_no} 反查出来的（理由见
     * {@code QlzgMaterialMapper#selectMaxUploadBatchSeq}：删掉一批之后那个号仍然算被占用过）。
     * 而<b>资料行要到 confirm 才写</b>，prepare 只是把号放进 Redis 会话里 ——
     * 于是「已用到的最大序号」在 prepare 那一刻是<b>看不见本次拖拽的</b>。
     *
     * <p>两个 prepare 并发时都读到同一个 MAX，都拿到 {@code -3}。
     * {@code idx_project_batch} 不是唯一键，数据库不拦；
     * 时间线上两次拖拽并成同一个「第 3 批」——
     * 而这一列存在的唯一理由就是不让「补了两次」看起来像「一次交齐」。
     *
     * <p>⚠️ 早先的写法是「在 {@code qlzg_project} 的行锁里读 MAX」，那是<b>不够</b>的：
     * 行锁只把两个 prepare 排了个队，被数的那份状态（资料行）<b>不在锁内写入</b>，
     * 排到第二个时读出来的还是同一个 MAX。锁住了读、没锁住计数。
     * 现在改用本 key 的原子 {@code INCR} 预留，那把行锁随之删掉。
     *
     * <h3>🔴 Redis 清库不会让号重发：每次预留都拿 DB 的 MAX 抬一次地板</h3>
     * 预留脚本是 {@code counter = MAX(counter, dbMax)} 之后再 {@code INCR}，
     * 单调不减。清库后第一次 prepare 会从 DB 重新读出 MAX 并把计数器抬上去，
     * 于是<b>已落库的</b>批次号不会被重发。会丢的只有「已预留、一份都没确认」的号 ——
     * 那些号从来没进过 {@code qlzg_material}，本来就不算被占用。
     *
     * <p>⚠️ 代价是<b>跳号</b>：预留了却没确认的号不归还。刻意如此 ——
     * 并发下归还会让两个请求拿到同一个号，而重号与跳号的可见性天差地别：
     * 跳号在时间线上根本看不出来（时间线是从资料行长出来的），重号则是两次拖拽合成一次。
     */
    String MATERIAL_BATCH_NO_SEQ = "qlzg:material:batch-no-seq:";

    /**
     * 单个待确认文件的令牌
     *
     * KEY 格式：{@code qlzg:material:pending:{tenantId}:{pendingToken}}
     * VALUE 格式：{@code QlzgMaterialUploadRedisDAO.PendingFile} 的 JSON
     *
     * <p>🔴 用一段 {@code GET} + {@code DEL} 的 Lua 原子消费：令牌只能用一次。
     * 不删的话客户端重放同一个令牌就能凭空多出几行资料 ——
     * 而多出来的行会抬高缺件检测的份数、也会在附件清单里重复出现，两边都不报错。
     * （为什么不用 {@code GETDEL}：那是 Redis 6.2 的命令，理由见
     * {@link QlzgMaterialUploadRedisDAO#consumePendingFile(String)}。）
     *
     * <p>🔴 秒传命中的那一份<b>也要发令牌</b>，且不返回 {@code fileId}：
     * 返回 fileId 等于交给客户端一个可伪造的句柄 ——
     * 它可以拿这个 id 去 confirm，把一份<b>别的</b>文件挂成本项目的资料。
     */
    String MATERIAL_PENDING = "qlzg:material:pending:";

}
