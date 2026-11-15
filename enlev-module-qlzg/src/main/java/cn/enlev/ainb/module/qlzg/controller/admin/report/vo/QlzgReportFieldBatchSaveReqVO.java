package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 管理后台 - 报告字段值 批量保存 Request VO
 *
 * <h3>为什么要有这个端点</h3>
 * 一份住宅抵押报告要填约 <b>90</b> 格，而 {@code /field/save} 一格一次请求，
 * 实测 22 格 <b>7.99 秒</b>。D-6 记的就是这件事：不是「慢一点」，
 * 是评估师在出稿期要盯着进度条等半分钟以上，而这段时间里他一格也改不了。
 *
 * <h3>🔴 它<b>不是</b>「把 90 次校验合成一次」</h3>
 * 每一条都走<b>完整</b>的 {@code saveFieldValue} 校验链，
 * 闸 A（AI 不许产数字）一格都不许跳过。
 * 为性能把闸 A 挪到批量之外，等于给 90 个格子开一个数值泄漏后门 ——
 * 而本仓没有任何一条复核规则能抓住 AI 编出来的数字
 * （R07 比的是大写与小写，两者由同一个错数生成；R09 比的是离散度，
 * 三个方法用同一个编出来的参数时离散度照样在 20% 以内）。
 * 这句话由 {@code QlzgReportFieldWritePathGuardTest} 登记。
 *
 * <h3>🔴 {@code reportId} 只认外层这一个，它会<b>覆盖</b>每条 item 里的同名列</h3>
 * 一条批量请求跨两份报告是没有业务意义的形状（成文、复核、定稿都以一份报告为单位），
 * 而「跨报告搬值」正是 {@code updateField} 里那句归属校验唯一在防的事。
 * 覆盖比拒绝更省事，也不比拒绝松：被覆盖成外层那个编号之后，
 * 键不属于本报告的模板会被 {@code requireFieldKeyKnown} 拒、
 * 编号属于别的报告会被 {@code REPORT_FIELD_NOT_IN_REPORT} 拒 —— 两条都是响的。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 报告字段值批量保存 Request VO")
@Data
public class QlzgReportFieldBatchSaveReqVO {

    @Schema(description = "所属报告编号。本批全部条目一律归这一份报告",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "报告编号不能为空")
    private Long reportId;

    /**
     * 🔴 上限 <b>200</b> 不是随手写的：{@code markComposeStale} 会 {@code updateById}
     * 报告行，于是整批在一条事务里<b>一直握着 {@code qlzg_report} 那一行的行锁</b>，
     * 期间同一份报告的成文 / 定稿全部排队。按实测每格 0.36 秒算，
     * 200 格约 72 秒 —— 已经是一份报告一次能填完的量（约 90 格）的两倍多。
     * 要更大就得分批，而不该把锁握得更久
     */
    @Schema(description = "要保存的格子。顺序即 failures.index 的口径",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotEmpty(message = "至少要保存一格")
    @Size(max = 200, message = "一次批量保存不能超过 200 格，请分几批提交")
    @Valid
    private List<QlzgReportFieldSaveReqVO> items;

}
