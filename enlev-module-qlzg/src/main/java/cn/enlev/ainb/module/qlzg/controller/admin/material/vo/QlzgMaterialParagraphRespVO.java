package cn.enlev.ainb.module.qlzg.controller.admin.material.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 管理后台 - 资料<b>分段正文</b> Response VO —— 溯源段落选择器的取数口（I6-b）
 *
 * <h3>🔴 为什么不让前端自己 {@code split}</h3>
 * 段落序号是 {@code qlzg_provenance.locator} 的落点，而切分规则全平台只有一份实现
 * （{@code QlzgTextParagraphs}，理由写在它的类注释里）。
 * 前端另切一份的后果不是报错，是<b>两个都合法的编号指向不同的文字</b>：
 * 选择器上显示「第 12 段：本证载房屋建筑面积 128.60 平方米」，
 * 落进库里的 {@code s12} 却在平台的规则下是另一段话 ——
 * 三年后翻档案的人对着资料数到第 12 段，看到的不是报告上那个数的出处。
 * 所以这个端点返回的<b>就是</b>要落库的那一份切分结果，编号与文字一起下发。
 *
 * <h3>🔴 与 {@code /text} 端点刻意分开，不合并成一个</h3>
 * 合并的形状必然是「同一个 VO，{@code textContent} 与 {@code paragraphs} 二选一有值」——
 * 而「同一列在一条读路径上有值、在另一条上恒为 null」正是本模块刚栽过的那一类缺陷
 * （{@code QlzgProvenanceMapper#selectListByReportId} 漏投影 {@code create_time}），
 * 它两个端点都返回 200、类型检查与单测全绿。
 * 分成两个 VO 之后，「这一列该不该有值」在编译期就是确定的。
 *
 * <h3>⚠️ 段号从 <b>1</b> 开始</h3>
 * {@code QlzgTextParagraphs} 返回列表的下标 0 对应第 1 段，
 * 而对外展示与落库的序号一律是 {@code 下标 + 1}。
 * 档案里出现「s0」会让翻档案的人以为漏了一段。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 资料分段正文 Response VO")
@Data
public class QlzgMaterialParagraphRespVO {

    @Schema(description = "资料编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "4096")
    private Long id;

    @Schema(description = "文件名快照。🔴 溯源定位符的前半截就是它（「不动产权证.pdf s12」）——"
            + "清单端点刻意不 join 资料表，光一个 s12 说不出是哪份文件",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "不动产权证.pdf")
    private String fileName;

    @Schema(description = "抽取状态，见 QlzgExtractStatusEnum", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "SUCCESS")
    private String extractStatus;

    /**
     * 抽取是否已到终态 —— 与 {@code QlzgMaterialTextRespVO#extractTerminal} 同一个事实
     *
     * <p>🔴 选择器尤其需要它：{@code paragraphs} 为空有两种完全不同的处置 ——
     * 非终态是「还在抽，等一下再来」，终态是「这份资料没有可检索正文，选不了段」。
     * 前端自己按状态码判就会在加状态时漏掉一种，
     * 而漏掉「非终态」那一支的表现是把还在抽的资料显示成「扫描件」，
     * 评估师会去翻纸质原件，而系统过两分钟自己就抽出来了
     */
    @Schema(description = "🔴 抽取是否已到终态。为 false 时 paragraphs 一定是空列表且应当继续等，"
            + "不要显示成「这份资料没有正文」", requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean extractTerminal;

    @Schema(description = "抽取失败原因", example = "PDF 已加密，无法解析")
    private String extractError;

    @Schema(description = "段落总数 = 溯源定位的分母，与 paragraphs 的长度恒等",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "312")
    private Integer paragraphCount;

    @Schema(description = "按平台分段规则切出的段落，序号从 1 开始、升序。"
            + "🔴 无正文时是空列表而不是 null", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<Paragraph> paragraphs;

    /**
     * 一段正文 + 它的序号
     *
     * <p>🔴 {@code text} 是 {@code QlzgTextParagraphs} 切出来的<b>那一份</b>字面形状，
     * 服务端在它之上<b>不再</b>做任何加工，前端也<b>不许</b>再加工：
     * 它会被原样写进 {@code qlzg_provenance.snapshot_text}。
     * 前端为了排版好看折叠一次空白、或把中文引号换成英文引号，
     * 选择器上看到的与落库的那一份就差了一点 ——
     * 而差的那一点在质询现场叫「与原件不符」，没有第二种解释
     */
    @Schema(description = "管理后台 - 资料的一段正文")
    @Data
    public static class Paragraph {

        @Schema(description = "段落序号，从 1 开始。🔴 落进 locator 的就是这个数",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "12")
        private Integer no;

        @Schema(description = "这一段的正文，服务端切出来是什么就是什么。"
                + "🔴 前端渲染时用 pre-wrap 照原样显示，不要 v-html、不要再格式化",
                requiredMode = Schema.RequiredMode.REQUIRED,
                example = "本证载房屋建筑面积 128.60 平方米，规划用途为住宅。")
        private String text;

    }

}
