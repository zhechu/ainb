package cn.enlev.ainb.module.infra.dal.redis.file;

import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.enlev.ainb.module.infra.dal.redis.RedisKeyConstants;
import jakarta.annotation.Resource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;

/**
 * 过堆中转下载令牌的 Redis DAO（方案 §1.9 B1 / B10，缺陷 #111 的修法）
 *
 * <h3>🔴 这个令牌是「非 S3 存储下唯一的授权凭证」</h3>
 * {@code GET /infra/file/{configId}/get/**} 是 {@code @PermitAll} + {@code @TenantIgnore} 的，
 * 全仓唯一一条既不要登录、又忽略租户、还能吐字节的路由。
 * 而 DB / LOCAL / FTP / SFTP 四种存储<b>物理上没有 presign</b>
 * （{@code FileClient#presignGetUrl} 直接 {@code throw UnsupportedOperationException}），
 * 于是私有化部署下<b>每一次下载都要走它</b> —— 这不是异常分支，是那种部署的常态。
 *
 * <p>此前的白名单第二条写的是「存储器不支持 presign 就放行」，
 * 而它<b>只看介质、不看请求</b>：本机 master 是 LOCAL ⇒ 那一条恒真 ⇒
 * 白名单形同不存在。实测（2026-11-06，证据 {@code _logs/d19-relay.txt}）：
 * 不带任何身份、也不带 {@code tenant-id}，直接打一份<b>别的租户</b>的评估报告 docx 的中转地址，
 * HTTP 200、6291 字节真的出去了。而方案 D19⑥ / 测试 #36① 要的是「对所有人返回 403」。
 *
 * <p>修法不是把第二条删掉（那等于让私有化部署下所有图片与报告全部裂开，
 * 见 {@code FileServiceImplTest#testIsRelayDownloadAllowed_非S3存储放行} 的注释），
 * 而是把它从「按介质放行」换成「<b>按令牌放行</b>」：
 * 令牌只能由 {@code FileServiceImpl#presignGetUrl} 铸，而那一个方法在铸之前已经过了
 * 登录态、租户比对、权限点、用途、反查认领方五道闸 —— 拿到令牌就等于已经被授权过一次。
 *
 * <h3>🔴 与 S3 预签名同构：短 TTL + 一次一签</h3>
 * TTL 由 {@code FileServiceImpl#clampPresignExpire} 夹进 60–300 秒（§1.9 坑 P2），
 * 与直链同一个区间；核销是<b>用后即焚</b>，所以同一个令牌第二次使用被拒（#35④）。
 * 两条合起来才是「URL 被转发到微信群之后还能被陌生人下载多久」的上界 ——
 * 光有 TTL 没有一次一签，300 秒内可以拉无数次；光有一次一签没有 TTL，令牌永不过期。
 *
 * <h3>🔴 key 里【刻意不含】租户段</h3>
 * 隔壁 {@code BillTemplateRedisDAO} 的每个 key 都带 {@code tenantId}，本类不带，
 * 因为铸令牌与销令牌发生在<b>两个不同的租户上下文</b>里：
 * 铸的那一侧有登录人（{@code TenantContextHolder} 有值），
 * 销的那一侧在 {@code @TenantIgnore} + {@code @PermitAll} 的路由上（<b>恒为空</b>）。
 * 带上租户段的表现是「本机一切正常、真机上每一次中转下载都 403」——
 * 单元测试里两侧上下文一致，压根复现不出来。
 * 隔离不靠 key 前缀，靠绑定值里的 {@code (configId, path)}：它唯一确定一个对象，
 * 而那个对象的归属租户在铸令牌时已经比对过了。
 *
 * @author 走进新时代
 */
@Repository
public class FileRelayTokenRedisDAO {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 铸一个令牌
     *
     * @param configId 文件所在的存储配置编号
     * @param path     文件在桶里的路径，🔴 必须是 {@code infra_file.path} 的原值：
     *                 中转路由那一边拿到的是 URL 解码之后的路径，
     *                 而它正是靠这个值去 {@code selectLatestByConfigIdAndPath} 的，
     *                 两侧不同源就会「铸得出来、销不掉」
     * @param ttl      存活时长，由调用方夹进 60–300 秒，🔴 必须为正
     *                 （{@code opsForValue().set} 对非正的 timeout 直接抛
     *                 {@code IllegalArgumentException}）
     * @return 令牌串，调用方拼进中转地址的 {@code relay_token} query 参数
     */
    public String mint(Long configId, String path, Duration ttl) {
        String token = IdUtil.fastSimpleUUID();
        // value 只给运维用 redis-cli 肉眼核对，判据一律走 key（理由见 RedisKeyConstants）
        stringRedisTemplate.opsForValue().set(buildKey(token, configId, path),
                configId + "\n" + path, ttl);
        return token;
    }

    /**
     * 用后即焚地核销一个令牌
     *
     * <p>🔴 一条 {@code DEL} 同时兑现「持有」与「绑定一致」两件事，
     * 所以它是原子的：并发拿同一个令牌来打，只有一个请求能拿到 {@code true}。
     *
     * @return 令牌有效且绑定一致（并已销毁）时为 {@code true}
     */
    public boolean consume(String token, Long configId, String path) {
        // 🔴 三个入参任意为空都直接拒：空令牌拼出来的 key 会命中「铸给某个空路径的令牌」，
        //    而 configId 为 null 时字符串拼出来是 "null"，两者都不是「查不到」而是「查错东西」
        if (StrUtil.isEmpty(token) || configId == null || StrUtil.isEmpty(path)) {
            return false;
        }
        return Boolean.TRUE.equals(stringRedisTemplate.delete(buildKey(token, configId, path)));
    }

    private static String buildKey(String token, Long configId, String path) {
        return RedisKeyConstants.FILE_RELAY_TOKEN
                + DigestUtil.sha256Hex(token + "\n" + configId + "\n" + path);
    }

}
