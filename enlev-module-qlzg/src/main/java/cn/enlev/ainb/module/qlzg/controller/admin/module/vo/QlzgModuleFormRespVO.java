package cn.enlev.ainb.module.qlzg.controller.admin.module.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 管理后台 - 当前<b>部署形态</b> Response VO
 *
 * <h3>🔴 这个端点存在的理由是「关掉的功能要自己说清楚关掉了」</h3>
 * 菜单过滤（§2.6.3 第 3 条）能让关掉的功能<b>消失</b>，但消失与「本来就没有」
 * 在用户眼里是同一件事 —— 一个用惯了标准版的评估师调到 {@code REPORT_ONLY} 的部署上，
 * 会发现左侧少了三个菜单，而他的第一反应是「权限被谁改了」，
 * 于是去提工单。一句常驻的「本部署为 REPORT_ONLY 形态，
 * 机器复核 / 测算 / 案例库未安装」比一次工单便宜。
 *
 * <h3>⚠️ 前端<b>不许</b>拿本 VO 当业务判据</h3>
 * 「这个项目要不要弹法定告知」走 {@code GET /qlzg/project/statutory-notice}，
 * 那条判据在后端。让前端按 {@code modules} 自己推的话，判据就有两份，
 * 而客户完全可以要一个预设之外的组合（§2.6.1：形态不是枚举，是模块集合），
 * 前端写死的 {@code if (form === 'REPORT_ONLY')} 在那种部署上直接失效
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 启凌智估当前部署形态 Response VO")
@Data
public class QlzgModuleFormRespVO {

    @Schema(description = "形态名。命中四个预设之一就报预设名（STANDARD / REPORT_ONLY / "
            + "REPORT_SIGN / FULL），命不中照实报模块清单",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "REPORT_ONLY")
    private String form;

    @Schema(description = "🔴 是不是退化形态（判据：core 之外缺了 MVP 已交付的任一可选模块）。"
            + "true 时法定评估业务要走告知 + 勾选（D17 ⑦）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean degraded;

    @Schema(description = "已装配的模块码，按枚举声明顺序",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "[core, ai, template]")
    private List<String> modules;

    @Schema(description = "🔴 没装配的模块码，格式「模块码（交付迭代）」。"
            + "给常驻横幅用：一个还没交付的模块（workflow 属 I30）与一个被关掉的模块"
            + "在用户眼里都是「没有」，但只有后者需要解释",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "[calc(I4), case(I3), review(I5)]")
    private List<String> absentModules;

    @Schema(description = "🔴 上面那一份里【MVP 已交付、因而关掉之后行为真的变了】的那几个的中文名，"
            + "按枚举声明顺序。横幅要念的就是这一份，不是 absentModules —— "
            + "模块码是给实施人看的英文串，评估师读到 calc 什么都得不到。"
            + "⚠️ 它刻意不含 workflow / sign / archive / progress：那四个在 MVP 期还没有 Bean，"
            + "把它们列进「本部署未安装」等于向客户承诺一个任何部署都没有的功能",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "[测算, 案例库, 机器复核]")
    private List<String> absentDeliveredNames;

}
