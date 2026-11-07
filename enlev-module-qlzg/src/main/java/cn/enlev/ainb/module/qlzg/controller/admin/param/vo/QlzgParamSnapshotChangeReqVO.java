package cn.enlev.ainb.module.qlzg.controller.admin.param.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 管理后台 - 已冻结口径的<b>变更</b> Request VO（§11.3.2「冻结后再改」，对应 R35）
 *
 * <h3>🔴 这是 {@code qlzg_param_snapshot} 的<b>唯一</b>写入口，刻意不做整套 CRUD</h3>
 * 方案 §13.2 把这张表列进了 codegen 的 28 张表清单，照字面会生成
 * create / update / delete 三个端点。🔴 <b>不能那么做</b>：
 * 一张「冻结的口径」如果有裸的 update 端点，那么 R35（变更须留痕）
 * 就只是「其中一个入口会留痕」，而绕过它不需要任何技巧 —— 换一个端点而已。
 * 同一条论证方案自己在 §13.2 对 {@code provenance} 说过：
 * 「给它们开 CRUD = 开一个绕过闸 C / 闸 D 的 UI 入口」。
 *
 * <p>所以本表<b>没有</b> create（冻结由测算创建时在同事务内做，见
 * {@code QlzgParamSnapshotService#freeze}）、<b>没有</b> delete
 * （一份档案里的口径不能被删掉，删掉就等于「这份报告当时用了什么参数」再也说不清）。
 * 只有这一个「改值 + 必须写理由」的端点。
 *
 * <h3>🔴 {@code changeReason} 必填，而 {@code changeCount} 不接受传入</h3>
 * §11.3.2 的原话：「冻结后再改：允许，但 {@code change_reason} 必填，{@code change_count} +1，
 * 且触发 R35（BLOCK）复核 ——《评估类第 1 号》要求折现率测算原则『一经确定不得随意变更』，
 * <b>变更本身不是违规，不留痕的变更才是</b>。」
 *
 * <p>计数由服务端自增，让前端传的话它就是第三个可以被绕过的点：
 * 传 0 上来，这一行看着像从来没改过。
 *
 * <h3>🔴 改完会把绑定的测算标成 {@code STALE}（R11），这是本端点最主要的后果</h3>
 * R11 的原话是「参数快照或案例集一变，引擎自动把相关测算标 STALE ——
 * <b>这条规则的价值全在那个自动标记上</b>，规则本身只是一行判断」。
 * 不自动标的话：口径改了、测算结果还是旧数、复核时 R11 判过（因为 status 不是 STALE）、
 * 报告出稿 —— 而那份报告里的数与它声称的口径<b>不是同一套</b>。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 已冻结口径变更 Request VO")
@Data
public class QlzgParamSnapshotChangeReqVO {

    @Schema(description = "口径快照编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "4096")
    @NotNull(message = "口径快照编号不能为空")
    private Long id;

    @Schema(description = "改后的数值。三个值字段按「传了才改」处理，与参数库的写入口径一致",
            example = "0.0580")
    private BigDecimal valueNum;

    @Schema(description = "改后的文本值", example = "OBSERVE")
    @Size(max = 500, message = "文本值不能超过 500 个字符")
    private String valueStr;

    @Schema(description = "改后的复合值")
    private Map<String, Object> valueJson;

    @Schema(description = "🔴 变更理由，必填。这句话是这次变更<b>唯一</b>的留痕，"
            + "会一直躺在这份档案里（法第 29 条：15 / 30 年）",
            requiredMode = Schema.RequiredMode.REQUIRED,
            example = "委托方补充了 2025 年第四季度同类物业的实际租金台账，据此下调资本化率 0.2 个百分点")
    @NotBlank(message = "口径已冻结，再改必须写明变更理由")
    @Size(max = 500, message = "变更理由不能超过 500 个字符")
    private String changeReason;

}
