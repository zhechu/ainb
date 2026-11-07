package cn.enlev.ainb.module.qlzg.controller.admin.bridge.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理后台 - LocalBridge UKey 签章 Request VO
 *
 * <h3>🔴 这一项在 MVP 期<b>没有降级实现</b>，是五项里唯一一个</h3>
 * 答复里的 {@code degradeTo} 是 {@code none}、{@code degradeEndpoint} 是 {@code null}。
 * 理由必须点名 I30 而不是「请用桌面端」：签章连同 {@code SignProvider} 接口本身
 * 都在 I30 定义（D14 ②：MVP 根本没有这个接口），而桌面端在 I23、<b>刻意排在 I30 之后</b>
 * （§15.2 I23 行）。写「请用桌面端」的后果是用户装完发现还是没有，
 * 而这句话是从我们自己的接口里出来的。
 *
 * <h3>🔴 MVP 的合规路径不是「等我们做签章」</h3>
 * 客户自己打印、手签、盖章、自行归档，在《资产评估法》第 28 条下是<b>完整的执业动作</b>
 * （D1 ⑤）。平台少的是「替客户保管 30 年并证明没被改」这项<b>服务</b>，不是合规。
 * 所以这一项答「不支持」不影响 MVP 出货，界面上也不该把它渲染成一个坏掉的功能。
 *
 * <h3>⚠️ {@code signType} / {@code signHash} 两列在 MVP 第一版就在库里</h3>
 * 方案 §13.4.4 第 3 条：{@code qlzg_sign.sign_type} 与 {@code sign_hash} 从第一版就建、
 * {@code sign_file_id} 允许空。列先建是因为「将来补埋点等于历史数据永久缺一块」，
 * 与 {@code client_type} 同一条理由 —— 但 MVP 期那张表<b>恒为空</b>，
 * 因为没有任何一处写入方（I30 才有）。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - LocalBridge UKey 签章 Request VO")
@Data
public class QlzgBridgeSignReqVO {

    @Schema(description = "报告编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "4096")
    @NotNull(message = "reportId 不能为空")
    private Long reportId;

    @Schema(description = "签章方式。🔴 必须支持 SM2 国密（信创场景必需，§13.4.4 第 3 条）",
            example = "UKEY_SM2")
    @Size(max = 32, message = "signType 长度不能超过 32 个字符")
    private String signType;

    @Schema(description = "被签名的摘要（对报告 word 字节的 SHA256）",
            example = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08")
    @Size(max = 64, message = "signHash 长度不能超过 64 个字符")
    private String signHash;

    @Schema(description = "UKey 序列号。🔴 走 PKCS#11，实现方式待 §13.4.1 那个核实项决定"
            + "（Electron 原生 addon 或 localhost 中间件客户端）", example = "UK-2026-000123")
    @Size(max = 64, message = "ukeySerial 长度不能超过 64 个字符")
    private String ukeySerial;

}
