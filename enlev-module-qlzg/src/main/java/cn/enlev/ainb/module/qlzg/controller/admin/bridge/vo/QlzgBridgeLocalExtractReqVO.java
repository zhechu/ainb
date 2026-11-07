package cn.enlev.ainb.module.qlzg.controller.admin.bridge.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理后台 - LocalBridge 本地抽取 Request VO
 *
 * <h3>🔴 这一项的降级不是「不支持」，是服务端抽取</h3>
 * 五项能力里只有它这样（方案 §13.4.4 第 2 条、§5.4 那张「只留接口不做实现」的表）。
 * 桌面端的价值是<b>文件根本不上传</b>：几百份扫描件在本机 OCR + 解析，
 * 只回传几百字节的脱敏结构化字段（§13.4.3 ④）。Web 端做不到「不上传」，
 * 但「抽取」本身服务端一直能干（Tika，I1-d）—— 所以答复必须是
 * 「调 {@code /qlzg/material/re-extract}」，而不是「当前端不支持」。
 *
 * <h3>🔴 {@code nativeResult} 在 MVP 期被<b>刻意忽略并记一条 WARN</b>，不落库</h3>
 * 它是客户端自报的抽取结果。落进 {@code qlzg_material.text_content} 就等于
 * 让八类溯源里的 {@code MATERIAL} 那一类去引用一段服务端从没见过的文本 ——
 * 而溯源弹层承诺的是「点开看到原文快照」（D8 ③）。
 * 一段我们没读过的原文，快照出来是空的，而空快照与「这份资料没有正文」长得一样。
 * I23 要真用它，得连 {@code extractTerminal} 一起改成「客户端抽取」并另设校验，
 * 那是 I23 的事，不是现在顺手存下来。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - LocalBridge 本地抽取 Request VO")
@Data
public class QlzgBridgeLocalExtractReqVO {

    @Schema(description = "资料编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "2048")
    @NotNull(message = "materialId 不能为空")
    private Long materialId;

    @Schema(description = "本机抽取的结果。🔴 MVP 期不消费（见类注释），"
            + "只有 I23 的桌面端会填它")
    private NativeResult nativeResult;

    @Schema(description = "管理后台 - 本机抽取结果")
    @Data
    public static class NativeResult {

        @Schema(description = "页数", example = "12")
        private Integer pageCount;

        @Schema(description = "抽取出的正文。🔴 桌面端只回传<b>脱敏后</b>的结构化字段，"
                        + "整段正文原则上不出本机（§13.4.3 ④）",
                example = "不动产权证号：浙（2026）杭州市不动产权第 0000000 号")
        private String text;

        @Schema(description = "抽出的字段，JSON 串（键为 qlzg_field_def.field_key）", example = "{}")
        @Size(max = 8192, message = "fieldsJson 长度不能超过 8192 个字符")
        private String fieldsJson;

    }

}
