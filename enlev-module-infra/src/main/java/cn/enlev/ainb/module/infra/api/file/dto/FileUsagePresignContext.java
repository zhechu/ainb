package cn.enlev.ainb.module.infra.api.file.dto;

import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 签发「读取用预签名地址」时的计量上下文 —— presign-get 意图计量的输入
 *
 * <h3>🔴 为什么需要一个上下文对象，而不是给 {@code presignGetUrl} 再加两个参数</h3>
 * 签发这件事的入参会随计量口径一起长（现在是 {@code action} + {@code bizId}，
 * I6 之后还可能有 {@code clientType} / {@code priceSnapshot}）。每长一个就改一次
 * {@code FileService} → {@code FileApi} → 三个调用方 → 三个测试的签名，
 * 而漏改的表现是<b>编译不过</b>——这算好的；真正的风险是有人图省事
 * 去调那个不带上下文的重载，于是这一次签发<b>一行计量都没有</b>，
 * 全程 200、无异常、无日志，月底账单少一块。
 * 收成一个对象之后，「不带上下文的签发」在形状上就显得可疑，而不是显得省事。
 *
 * <h3>🔴 {@code action} 的两种来源，与它们各自的护栏</h3>
 * §11.14.1 的原话是「{@code action} 由调用方声明、服务端按用途校验」。
 * 本仓有两类调用方，护栏不同，<b>不能混为一谈</b>：
 * <ul>
 *   <li><b>服务端内部调用方</b>（资料的 {@code /read-url}、报告成文、模板设计器）：
 *       用途在自己的 Java 代码里<b>写死</b> —— 资料面板上那一下就是 {@code PREVIEW}，
 *       报告导出取件就是 {@code DOWNLOAD}。它没有「声明」这回事，所以也不需要校验。</li>
 *   <li><b>通用直下端点</b>（{@code POST /qlzg/file/presign-get}）：用途<b>只能</b>由请求声明，
 *       因为「点开预览」与「下载取件」在服务端是同一条路由、同一个文件、同样的字节数，
 *       物理上无从区分 —— 而 §11.14.1 的采集点表把这两件事列成了<b>两行、两个价</b>。
 *       所以它的护栏是「按文件的 {@code biz_type} 校验这个声明合不合法」
 *       （{@code QlzgFileAccessServiceImpl#POLICIES}），
 *       🔴 校验<b>不是</b>可选项：不校验的话，把每一次批量取件都声明成 {@code PREVIEW}
 *       就能落进便宜的那一档，而两行都在库里、都合法，没有任何机制发现它被填错了。</li>
 * </ul>
 *
 * <p>🔴 于是「不许来自 HTTP 请求体」这句话只对<b>其余字段</b>成立：
 * {@code fileId} / {@code bizType} / {@code bytes} / {@code storageKind}
 * <b>不在本对象里</b>，它们由 infra 按 URL 反查 {@code infra_file} 自己取，
 * 调用方给不出、也不该给。前端报的字节数可以被改成 0 来逃计量，
 * 而这个逃法不报错、不留日志（{@code FileApi#getFileSize} 的注释里已经记过一次这个教训）。
 * {@code bizId} 同理不由前端给：通用端点是<b>反查</b>出认领方的
 * （由 {@code fileId} 去找资料 / 报告 / 案例行），前端传一个 {@code bizId} 进来
 * 等于把授权判据交给调用方声明，而声明错了不报错 —— 只是把别人项目里的文件签了出去。
 *
 * @author 走进新时代
 */
@Data
@Accessors(chain = true)
public class FileUsagePresignContext {

    /**
     * 这次签发的用途，🔴 必填
     *
     * <p>刻意不给默认值：默认值等于允许调用方不表态，而 {@code DOWNLOAD} 与 {@code PREVIEW}
     * 在账单上是两行、两个价。不填就在 infra 侧响亮地失败，而不是静默落成一个猜的值。
     */
    private String action;

    /**
     * 业务主键（project_id / report_id / report_share_id），归因用，允许空
     *
     * <p>⚠️ 分享链接的外部访问要填 {@code qlzg_report_share.id} 而不是 report_id，
     * 这样「哪条分享链接带来了多少流量」可以直接聚合（§11.14.1）。
     * 本类不校验这件事——它无从校验，infra 不认识 qlzg 的表。
     */
    private Long bizId;

    /**
     * 客户端类型，允许空（空则由 {@code FileUsageLogServiceImpl} 兜成 WEB）
     *
     * <p>取值见 {@code FileUsageClientTypeEnum}。🔴 这个值来自<b>请求头</b>，
     * 也就是来自客户端、可被伪造——所以它只能用于「按端看趋势」，
     * <b>不能作为定价或限额的判据</b>。真正的判据是登录态与租户。
     */
    private String clientType;

    public static FileUsagePresignContext of(FileUsageActionEnum action) {
        return new FileUsagePresignContext().setAction(action.getAction());
    }

    public static FileUsagePresignContext of(FileUsageActionEnum action, Long bizId) {
        return of(action).setBizId(bizId);
    }

}
