package cn.enlev.ainb.module.infra.api.file.dto;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 「读取用预签名地址」的签发结果
 *
 * <h3>🔴 为什么不是一个裸 {@code String}</h3>
 * 签发一次读取地址会产生<b>四个</b>必须一起传出去的事实，少任何一个都会在别处静默出错：
 * <ol>
 *   <li>{@link #url} —— 前端拿去直连对象存储，或（非 S3 介质）拿去打过堆中转路由；</li>
 *   <li>{@link #presignId} —— 🔴 必须原样写进那行 {@code meter_kind='INTENT'} 的计量流水。
 *       漏了它，{@code FileUsageReconcileJob} 就关联不回对象存储的访问日志，
 *       {@code actual_bytes} 永远是 NULL、账单永远标「暂估」，而<b>没有任何一处会报错</b>
 *       （§11.14.1 判据 4 守的就是这条链）；</li>
 *   <li>{@link #expireSeconds} —— 🔴 <b>服务端夹过之后的实际值</b>，不是调用方传进来的那个。
 *       §1.9 坑 P2 要求 TTL 落在 60–300 秒，而调用方历史上写的是 3600。
 *       如果只返回 URL，调用方就会把自己那个 3600 报给前端，
 *       于是「前端以为还能用、其实早就 403」—— 用户点第二次才发现，
 *       而界面上一切正常。返回夹过的值，这个不一致在形状上就不可能出现。</li>
 *   <li>{@link #presigned} —— 拿到的是哪一种地址。前端据此决定要不要提示「这个地址会过期」，
 *       以及要不要把地址存下来复用（🔴 两种都不能存，见该字段的注释）。</li>
 * </ol>
 *
 * <p>返回一个对象而不是加几个 out 参数，也是为了让「调了签发却把 {@code presignId} 丢掉」
 * 在代码审查里显眼：四个字段摆在一起，只用第一个是需要解释的。
 *
 * @author 走进新时代
 */
@Data
@Accessors(chain = true)
public class FilePresignedGetRespDTO {

    /**
     * 读取地址。
     *
     * <p>{@link #presigned} 为 {@code true} 时它是对象存储的直链（字节不过服务端）；
     * 为 {@code false} 时它是<b>带一次性令牌</b>的过堆中转地址
     * （{@code {domain}/admin-api/infra/file/{configId}/get/{path}?relay_token=…}）。
     * 两种都能直接交给 {@code window.open} / {@code <img src>} —— 🔴 这正是中转令牌
     * 走 query 参数而不是走请求头的原因：浏览器原生发起的请求带不上 {@code Authorization}
     */
    private String url;

    /**
     * 🔴 本次签发的唯一号，一次一签、绝不复用
     *
     * <p>调用方<b>必须</b>把它写进计量流水的 {@code presign_id} 列。
     * 它同时以 {@code response-cache-control} 覆盖参数的形式出现在 {@link #url} 的 query 里
     * （私有桶），对象存储的访问日志因此带得上它 —— 这是对账能关联回来的全部前提
     *
     * <p>⚠️ {@link #presigned} 为 {@code false} 时<b>恒为 {@code null}</b>：
     * 中转地址不经过对象存储，没有访问日志可对账，
     * 而那一次下载会由中转路由自己记成一行 {@code meter_kind='RELAY'}（字节数是当场实测的）。
     * 🔴 这一支刻意<b>不落 INTENT 行</b>：落了就是同一次点击在账单上出现两次
     */
    private String presignId;

    /**
     * 🔴 地址的实际有效秒数（已被服务端夹进 60–300）
     *
     * <p>前端要用它来决定「多久之后必须重新签发」，所以这里给的<b>必须是真值</b>。
     * 🔴 两种形态<b>都有值</b>：直链的 TTL 由对象存储的签名兑现，
     * 中转令牌的 TTL 由 Redis 的 key 过期兑现，两者用的是同一个
     * {@code FileServiceImpl#clampPresignExpire}。
     * 所以前端判「要不要提示用户这个地址会过期」的条件是 {@code expireSeconds != null}，
     * <b>不是</b> {@code presigned}
     */
    private Integer expireSeconds;

    /**
     * {@code true} = 对象存储直链（S3 兼容存储）；
     * {@code false} = 过堆中转地址（DB / LOCAL / FTP / SFTP，物理上没有 presign，方案 §1.9 B10）
     *
     * <p>🔴 默认 {@code false}，即<b>朝安全那一边兜</b>：漏设的表现是前端把一条直链
     * 当成中转地址显示（多一句过期提示），而不是把一条中转地址当成直链
     * （于是用户以为「不过期」，把地址存下来第二天再点）
     *
     * <p>⚠️ 这个字段<b>不是</b>「成功与否」：{@code false} 是能力回落，
     * 私有化部署（多为 LOCAL）天天走它。把它当成错误报给用户，
     * 等于告诉客户他的部署坏了 —— 方案 D19① 的原话是
     * 「这是存储介质的物理事实，不是缺陷」
     */
    private boolean presigned;

}
