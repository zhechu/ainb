package cn.enlev.ainb.module.qlzg.controller.admin.param.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 管理后台 - 口径冻结快照 Response VO
 *
 * <h3>🔴 本 VO 的每一列都<b>来自快照行自己</b>，一个都不 join 活的 {@code qlzg_param}</h3>
 * 理由写在 {@code QlzgParamSnapshotService} 的类注释里，一句话版本：
 * 「快照 + 活表各取一半」编译得过、跑得出结果、数字还与快照一致（只要参数库没改过），
 * 于是<b>没有任何测试会红</b>；三年后参数库换了版，那份报告里的数就再也解释不了。
 *
 * <p>⚠️ 所以这里<b>刻意没有</b> {@code paramName} / {@code unit} / {@code versionNo} ——
 * 那三列只存在于活表。快照表存的是 {@code param_key} + 值 + 依据，
 * 而依据文本（{@link #basis}）里已经把版本、发布机关、生效期都写进去了，
 * 正是为了让这一行<b>不需要 join 就能自证</b>（《资产评估法》第 29 条：指针会失效，快照不会）。
 * 前端要显示「资本化率」这个中文名，去查品类的 {@code param_schema}（按 {@link #paramKey}），
 * 🔴 那是<b>显示层</b>的翻译，不参与任何判断 —— 与这里的值混着用就破了上面那条纪律。
 *
 * <h3>🔴 {@code changed} 是推出来的，{@link #changeCount} 才是原始事实</h3>
 * R35 的判据读的是「这一条口径冻结后被改过」，而它等价于 {@code changeCount > 0}。
 * 下发一个布尔是为了让前端不必自己写 {@code > 0} —— 那是判据的第二份拷贝，
 * 而它漂移时的表现是「界面上不标红，但复核照样判 BLOCK」，两边对不上，用户会以为系统坏了。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 口径冻结快照 Response VO")
@Data
public class QlzgParamSnapshotRespVO {

    @Schema(description = "编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Long id;

    @Schema(description = "所属报告编号，I3 期为空（报告归 I4），I4 成文时由 bindReport 回填", example = "1024")
    private Long reportId;

    @Schema(description = "所属测算编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "2048")
    private Long calculationId;

    @Schema(description = "冻结时命中的参数库行编号。🔴 是<b>线索</b>不是外键：那一行之后可以改、可以删，"
            + "本快照不受影响", example = "16")
    private Long paramId;

    @Schema(description = "参数键", requiredMode = Schema.RequiredMode.REQUIRED, example = "capitalization_rate")
    private String paramKey;

    @Schema(description = "冻结的数值", example = "0.0600")
    private BigDecimal frozenValueNum;

    @Schema(description = "冻结的文本值", example = "YEAR")
    private String frozenValueStr;

    @Schema(description = "冻结的复合值")
    private Map<String, Object> frozenValueJson;

    @Schema(description = "冻结那一刻的来源类型码。🔴 R36 的判据读的就是这一列，"
            + "所以它取自快照而不是活表 —— 活表上的来源类型是可以改的",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "GOVERNMENT")
    private String sourceType;

    @Schema(description = "来源类型中文名", example = "政府发布")
    private String sourceTypeDescription;

    @Schema(description = "冻结的取值依据。若确认闸上改过值，末尾会追加一段"
            + "「【本次确认时的改动】…」，🔴 是<b>追加</b>不是替换",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "杭政函〔2024〕15号 附件 2 第 3 页")
    private String basis;

    @Schema(description = "冻结时刻。🔴 同一次确认写出的几十条快照共用<b>同一个</b>时间戳",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private LocalDateTime frozenAt;

    @Schema(description = "冻结人（用户编号）", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Long frozenBy;

    @Schema(description = "冻结后再改的理由，没改过则为空", example = "本次评估对象为独栋商业，按机构内部口径上调 0.5 个百分点")
    private String changeReason;

    @Schema(description = "冻结后被改过几次。🔴 服务端 +1，不接受传入",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "0")
    private Integer changeCount;

    @Schema(description = "是否冻结后被改过（changeCount > 0）。R35 读的就是这个事实",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean changed;

    @Schema(description = "对应的 PARAM 类溯源行编号。🔴 可空但<b>不应该</b>为空："
            + "冻结时先写溯源再写快照，所以为空只可能是有人绕过 Service 直接插过库", example = "4096")
    private Long provenanceId;

}
