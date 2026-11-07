package cn.enlev.ainb.module.qlzg.controller.admin.material.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 管理后台 - 资料正文 Response VO
 *
 * <h3>🔴 单独一个端点，不并进资料详情</h3>
 * {@code text_content} 是 {@code mediumtext}，一份 PDF 抽出来几十万字很常见。
 * 并进详情的话，资料列表页每一次分页都会把 20 份资料的<b>全文</b>拖过网络、拖进 JVM 堆、
 * 再被 Jackson 序列化一遍发给前端（前端还不用它）。
 * DO 上那一列标了 {@code select = false}，就是为了让常规查询根本拿不到它。
 *
 * <h3>⚠️ 这个端点的存在理由是「抽取结果必须看得见」</h3>
 * 只有 {@code extract_status} 与 {@code extract_error} 的话，
 * 「抽出来了、但抽出来的是乱码 / 只抽到了页眉页脚」这种失败是<b>完全隐形</b>的：
 * 状态是 SUCCESS，没有错误信息，而全文检索永远搜不到这份资料里的任何词。
 * 评估师只会觉得「搜索不好用」。
 *
 * <h3>🔴 {@code paragraphCount} 不是装饰</h3>
 * {@code qlzg_provenance.locator} 的段落序号指的就是这一列切出来的段落
 * （I6 接）。所以正文<b>不是缓存</b> —— 重新抽取会改变段落序号，
 * 进而让已归档报告的溯源指错位置。抽取只在资料首次入库时做一次。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 资料正文 Response VO")
@Data
public class QlzgMaterialTextRespVO {

    @Schema(description = "资料编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "4096")
    private Long id;

    @Schema(description = "文件名快照", requiredMode = Schema.RequiredMode.REQUIRED, example = "不动产权证.pdf")
    private String fileName;

    @Schema(description = "抽取状态，见 QlzgExtractStatusEnum", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "SUCCESS")
    private String extractStatus;

    /**
     * 抽取是否已到终态 —— 与 {@code QlzgMaterialRespVO#extractTerminal} 同一个事实
     *
     * <p>🔴 正文面板尤其需要它：{@code textContent} 为 null 有四种原因
     * （排队中 / 正在抽 / 太大跳过 / 失败），前两种要继续转圈、后两种要给结论。
     * 前端自己按状态码判就会在加状态时漏掉一种，而漏掉「非终态」那一支的表现是
     * <b>把还在抽的资料显示成「没有正文」</b>，用户会以为这份是扫描件。
     */
    @Schema(description = "🔴 抽取是否已到终态。为 false 时 textContent 一定是 null 且应当继续等，"
            + "不要显示成「没有正文」", requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean extractTerminal;

    @Schema(description = "抽取失败原因", example = "PDF 已加密，无法解析")
    private String extractError;

    @Schema(description = "🔴 段落数 = 溯源定位（I6）的分母。没有正文时是 0 而不是 null",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "312")
    private Integer paragraphCount;

    @Schema(description = "抽取出的正文。⚠️ 可能很大，前端不要无条件渲染。"
            + "🔴 为 null 表示「还没有正文」——还在排队 / 正在抽 / 太大跳过 / 抽取失败，"
            + "具体是哪一种看 extractStatus，不要一律显示成红色错误："
            + "扫描件抽不出文本（SUCCESS + 空正文）是正常终态")
    private String textContent;

}
