package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 管理后台 - 因素级修正明细<b>批量保存</b> Request VO
 *
 * <h3>🔴 一次提交<b>整个网格</b>，而不是一格一次</h3>
 * 住宅品类一个标的是 212 格（53 项因素 × 对象自身 + 3 个案例）。
 * 逐格 PUT 就是 212 次 HTTP + 212 个事务：
 * 除了慢，更要紧的是<b>中途失败会留下半张网格</b> ——
 * 评估师刷新页面看到的是「填了一半」的状态，而他无法知道哪些格子已经落库、
 * 哪些是浏览器里的旧值，只能重填一遍（而重填的那些格子可能已经被别人改过）。
 * 一个事务里写完，失败就是<b>整批没写</b>，页面状态与库里状态永远一致。
 *
 * <h3>🔴 格子的身份是 {@code (subjectId, caseId, factorKey)}，<b>没有 id 字段</b></h3>
 * 这三列<b>就是</b>唯一键 {@code uk_subject_case_factor}。
 * 带 id 的话前端传一个别人的 id 就能改到<b>另一行</b>上去
 * （租户拦截器会补 {@code tenant_id}，所以跨租户改不动，
 * 但<b>同一租户内</b>另一个标的、另一个案例的那一格是能改的），
 * 而校验过的 {@code factorKey} 与真正被改的那一行的 {@code factor_key} 不是同一个 ——
 * 于是「区间校验」校的是 A 格、写进去的是 B 格。
 * 按唯一键解析的话，客户端<b>说得出</b>的身份与<b>改得动</b>的行只有一个对应关系。
 *
 * <h3>⚠️ 本接口只 <b>upsert</b>，从不删除</h3>
 * 提交里没出现的那些行<b>原样保留</b>。这是刻意的：
 * 一次提交只覆盖「本次终选的那几个案例」，而库里可能还留着
 * 上一批被换掉的案例的明细（评估师换了可比案例，旧行不该被顺手抹掉 ——
 * 换回来是常事，而抹掉之后那 53 格要重填）。
 * 未被终选的行不进算式（{@code loadCoefficients} 只收终选案例）、
 * 也不上纸（渲染按 {@code case_match} 的终选名单走），所以留着是无害的。
 * 🔴 要清掉一整个案例的明细请走 I15 的案例管理页，不要指望这个接口。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 因素级修正明细批量保存 Request VO")
@Data
public class QlzgCaseAdjustmentSaveBatchReqVO {

    @Schema(description = "标的编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "900")
    @NotNull(message = "标的编号不能为空：因素明细是【某个标的】的执业判断，"
            + "同一条案例对不同标的的修正系数不一样")
    private Long subjectId;

    @Schema(description = "本次要写入的那些格子", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotEmpty(message = "至少要提交一格因素明细")
    @Valid
    private List<Item> items;

    /**
     * 网格里的一格
     *
     * <p>🔴 {@link #coefficient} 为 {@code null} 的含义是<b>清空</b>，不是「不改」：
     * 网格是一次性整批提交的，前端手里有全部 212 格的当前值，
     * 「这一格是空的」与「这一格没提交」在整批语义下是同一件事。
     * 清空是合法的 —— 聚合方按「无差异 = 100」补位，与填 100 在算术上等价。
     * ⚠️ 但它在<b>纸面上</b>不等价：那一行照样印在因素表里，
     * 所以 Mapper 的更新必须走「显式 SET 清单」（MP 的 {@code NOT_NULL} 策略
     * 会让 {@code updateById} 静默跳过 null 字段，前端显示已清空、库里还是旧值）。
     */
    @Schema(description = "因素明细的一格")
    @Data
    public static class Item {

        @Schema(description = "案例编号；0 表示估价对象自身那一列（它的系数只能是 100 或空）",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "55")
        @NotNull(message = "案例编号不能为空：估价对象自身那一列请用 0，"
                        + "不能用 null —— 唯一索引把每个 NULL 都当成互不相等，"
                        + "于是同一格可以被插入任意多次，而聚合只能取其中一条")
        private Long caseId;

        @Schema(description = "因素键，必须是品类 param_schema 里声明了 factor_group 的那一项",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "location_orientation")
        @NotBlank(message = "因素键不能为空")
        @Size(max = 64, message = "因素键最长 64 个字符（factor_key 的列宽）")
        private String factorKey;

        @Schema(description = "修正系数，100 制。🔴 null = 清空（聚合时按无差异补 100）",
                example = "102")
        private BigDecimal coefficient;

        @Schema(description = "估价对象在这一项上的取值，展示用文本", example = "南")
        @Size(max = 255, message = "估价对象取值最长 255 个字符（subject_value 的列宽）")
        private String subjectValue;

        @Schema(description = "案例在这一项上的取值，展示用文本", example = "东南")
        @Size(max = 255, message = "案例取值最长 255 个字符（case_value 的列宽）")
        private String caseValue;

        @Schema(description = "取值理由 / 判断说明", example = "正南>东南>西南>正东>东北>正北/正西>西北")
        @Size(max = 500, message = "判断说明最长 500 个字符（judgement_note 的列宽）")
        private String judgementNote;

        @Schema(description = "取值参照的版本化参考表编码。🔴 MVP 一律留空",
                example = "ref_floor_price_diff_city")
        @Size(max = 64, message = "参考表编码最长 64 个字符（ref_table_code 的列宽）")
        private String refTableCode;

    }

}
