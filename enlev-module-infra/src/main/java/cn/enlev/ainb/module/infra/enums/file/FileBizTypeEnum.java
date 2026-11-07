package cn.enlev.ainb.module.infra.enums.file;

import cn.hutool.core.util.StrUtil;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 文件的业务归类：{@code infra_file.biz_type} 与 {@code infra_file_usage_log.biz_type} 共用的取值集。
 *
 * <p>方案 §11.14.1 把这个枚举写作 {@code FileUsageBizType}，并把它定为取值清单的<b>唯一事实源</b>
 * （判据 6：新增一个取值必须同时出现在 §11.14.1 的表里，「以枚举为准，文档跟着改」）。
 * 类名按本仓约定加了 {@code Enum} 后缀，指的是同一个东西。
 *
 * <h3>🔴 为什么两张表共用一个取值集</h3>
 * 一张是「这个文件是什么」，一张是「这次访问是为了什么」。它们必须是同一套词，
 * 否则 {@code infra_storage_snapshot.by_biz_type}（按 {@code infra_file.biz_type} 分组聚合
 * {@code SUM(size)} 得来的存量拆分）与 {@code infra_file_usage_log}（按流量归因）
 * 在账单上对不起来 —— 客户问「这个月材料花了多少钱」时，两个数字来自两套词表。
 * 取值集一旦分叉，漏的那一半表现为<b>账单少一块且不报错</b>。
 *
 * <h3>🔴 relayWhitelisted：过堆下载路由的白名单</h3>
 * {@code GET /infra/file/{configId}/get/**} 是 {@code @PermitAll} 的，任何人拿到 URL 就能下载。
 * 方案 §1.9 B1 的修法不是「给它加鉴权」（加了鉴权它仍然是过堆中转，8 个并发 500 MB 就打爆堆），
 * 而是<b>把这条路由收窄成白名单</b>，通用下载改走 {@code POST /qlzg/file/presign-get}
 * （登录态 + 租户校验 + 权限校验 + 计量 + 60–300 秒短时效签名，前端直连对象存储）。
 *
 * <p>白名单目前只有 {@link #QLZG_SEAL} 一项，理由见 §14.4 措施 1：公章图 / 签名图必须
 * <b>服务端渲染期注入</b>，前端永远拿不到原图（只给 96 DPI 水印预览）——
 * 它们的 URL 一旦泄露等于交付一枚可复制的印章，法律责任落在机构（法第 45/48/50 条）。
 * 这是全平台唯一保留的过堆下载例外，所以它的字节数即时准确、不需要对账
 * （{@code meter_kind='RELAY'} 而不是 {@code 'INTENT'}）。
 *
 * <p>⚠️ MVP 期这一项事实上恒为空：签章模块在 I30。所以<b>不带令牌</b>的请求
 * 在这条 {@code @PermitAll} 路由上一律拿到 403（🔴 不是 404——要让探测者知道这条路存在但被拒），
 * 与部署在哪种存储上无关。这正是方案 D19⑥ / #36① 要的那句「白名单在 MVP 期为空 ⇒
 * 那条过堆下载路由对所有人返回 403」。
 *
 * <h3>🔴 第二条判据是「带一枚有效的一次性令牌」，不是「存储不支持 presign」</h3>
 * {@code FileStorageEnum#isPresignCapable()} 为 false 的存储（DB / LOCAL / FTP / SFTP）
 * <b>物理上不支持 presign</b>，没有替代通道，只能继续走中转（方案 §1.9 B4 的流量情况 ②）。
 * 但「没有替代通道」不等于「不需要凭证」：老判据把这两件事混成了一件，
 * 而私有化部署的主存储器恰恰是 LOCAL ⇒ 那一句在生产形态下<b>恒真</b> ⇒
 * 不带登录态、不带 {@code tenant-id} 就能拉到任意租户的文件（缺陷 #111，
 * 2026-11-06 实测 HTTP 200、6291 字节，且 {@code infra_file_usage_log} 照记一行 RELAY ——
 * 账单对得上，鉴权压根没发生）。
 *
 * <p>🔴 现在的分工是：能力缺失决定<b>谁来发令牌</b>（{@code FileServiceImpl#presignGetUrl}
 * 在 {@code UnsupportedOperationException} 那一刻铸一枚，短时效、一次一签、
 * 与 {@code (configId, path)} 绑死），令牌决定<b>放不放行</b>。
 * 这样 D19① 的「LOCAL 必须能回落」与 D19⑥ 的「白名单为空时对所有人 403」同时成立 ——
 * 它们在方案里是两条互相冲突的字面要求，凭证是把两者调和开的唯一办法。
 * I6 仍然会在启动时对非 S3 的 master 配置打 WARN、管理页挂横幅，
 * 且这个限制要写进售前材料。
 *
 * <h3>🔴 为什么取值由服务端写死、不接受调用方传入</h3>
 * {@code FileCreateReqVO} 里<b>没有</b> bizType 字段，值由 Service 按调用入口决定。
 * 若允许客户端指定，任何人只要在自己的上传请求里写上 {@code QLZG_SEAL}，
 * 就能把一个文件放进过堆下载的白名单，让它变成匿名可下载 ——
 * 而 {@code presignPutUrl} + {@code create} 这条前端直传路径的 create 请求体本来就是客户端拼的。
 * 与 {@code ArtifactSourceEnum} 是同一条纪律：这一列的全部价值在于<b>可信</b>。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum FileBizTypeEnum {

    /** 项目资料：查勘照片、委托方提供的权属证明与财务报表等（I1 起用） */
    QLZG_MATERIAL("QLZG_MATERIAL", "项目资料", false),

    /** 评估报告成稿与其历史版本（I4 起用） */
    QLZG_REPORT("QLZG_REPORT", "评估报告", false),

    /** 案例库佐证材料（I2 起用） */
    QLZG_CASE_EVIDENCE("QLZG_CASE_EVIDENCE", "案例佐证", false),

    /** 公章图 / 签名图。🔴 全平台唯一允许走 @PermitAll 过堆下载的取值（§14.4 措施 1，I30 起用） */
    QLZG_SEAL("QLZG_SEAL", "公章签名图", true),

    /** 报告模板与话术库素材（I4 起用） */
    QLZG_TEMPLATE("QLZG_TEMPLATE", "报告模板", false),

    /** 归档件。🔴 归档模块（I31）未开启时这一项恒为 0，账单上要能区分「模块没开」与「漏采」 */
    QLZG_ARCHIVE("QLZG_ARCHIVE", "归档件", false),

    /** 平台通用：头像、表单设计里的富文本图片、AI 生成的图片与音乐等，不属于 qlzg 任何一条业务线 */
    INFRA_COMMON("INFRA_COMMON", "平台通用", false),
    ;

    private final String bizType;
    private final String description;

    /**
     * 是否允许走 {@code @PermitAll} 的过堆下载路由（方案 §1.9 B1 的白名单）
     */
    private final boolean relayWhitelisted;

    /**
     * 按取值反查枚举，认不出来的一律按 {@link #INFRA_COMMON} 处理
     *
     * <p>不返回 null、也不抛异常：这一列在两张表上都是 {@code NOT NULL}，库里不会有 NULL；
     * 但存量行是在建列之前写入的，靠 DEFAULT 兜住，而内存里新 new 出来还没落库的 DO 会是 null。
     * 兜到 {@link #INFRA_COMMON} 是<b>朝着安全那一边兜</b>的：它不在白名单里，
     * 于是在 S3 部署下会被判 403。反过来兜到 {@link #QLZG_SEAL} 就是把不明文件放成匿名可下载。
     */
    public static FileBizTypeEnum of(String bizType) {
        for (FileBizTypeEnum item : values()) {
            if (item.bizType.equals(bizType)) {
                return item;
            }
        }
        return INFRA_COMMON;
    }

    /**
     * 🔴 按取值反查枚举，认不出来<b>直接抛</b> —— 用于「值来自调用方的 Java 代码」的写入路径
     *
     * <p>与 {@link #of} 的分工不是风格问题，是<b>错误来源不同</b>：
     * <ul>
     *   <li>{@link #of} 处理的是<b>读</b>：库里的存量行可能没有这一列，兜到 {@code INFRA_COMMON}
     *       是朝着安全那一边兜的，兜错了顶多是一次 403；</li>
     *   <li>本方法处理的是<b>写</b>：写入方的值是硬编码的常量，认不出来只能是<b>拼错了</b>
     *       （{@code QLZG_MATERAIL}）。用 {@link #of} 的话这个拼写错误会静默变成一次错误分账：
     *       文件落进 {@code INFRA_COMMON}，存储快照永远归不到 {@code QLZG_MATERIAL}，
     *       全程 200 无异常 —— 要等到客户拿着账单问「资料这一项为什么是 0」才发现。</li>
     * </ul>
     *
     * @throws IllegalArgumentException 取值不在枚举里
     */
    public static FileBizTypeEnum ofStrict(String bizType) {
        for (FileBizTypeEnum item : values()) {
            if (item.bizType.equals(bizType)) {
                return item;
            }
        }
        throw new IllegalArgumentException(StrUtil.format("未知的文件业务类型：{}", bizType));
    }

}
