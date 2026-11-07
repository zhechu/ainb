package cn.enlev.ainb.module.infra.controller.admin.datamodel.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 业务表前缀规则 Response VO
 *
 * <p>🔴 <b>这个出口存在的全部理由是消灭「前后端各一份前缀名单」。</b>
 * 此前 {@code DataModelForm.vue} 里硬编码着 {@code /^biz_[a-z0-9_]*[a-z0-9]$/}，
 * 而 {@code enlev.data-model.table-prefix} 是可配的 —— 于是把 yaml 改成
 * {@code qlzg_app_,biz_} 之后（V5 D18 ② 的验收动作），后端放行、<b>前端仍然拦下</b>，
 * 用户在表单里连提交按钮都点不到，界面上没有任何一处提示这是前缀白名单的问题。
 *
 * <p>🔴 与既有的 {@code /list-system-table-prefix} 是<b>两个方向、不能合并</b>：
 * 那一份是<b>反向黑名单</b>（框架表前缀，前端用它禁用删除按钮），
 * 本份是<b>正向白名单</b>（业务表前缀，前端用它校验新建时的表名）。
 * 合成一个接口会让调用方分不清「命中了意味着禁止」还是「命中了意味着允许」，
 * 而这两者恰好是相反的。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 业务表前缀规则 Response VO")
@Data
public class DataModelTablePrefixRespVO {

    @Schema(description = "建表白名单：新建的表名必须以其中任意一个开头",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "[qlzg_app_, biz_]")
    private List<String> businessPrefixes;

    @Schema(description = "是否强制建表白名单。为 false 时前端不应校验表名前缀",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean tablePrefixEnforced;

    @Schema(description = "禁止物理 DROP 的前缀：命中则删表接口一律拒绝，且界面上不给 DROP 入口",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "[qlzg_app_]")
    private List<String> dropForbiddenPrefixes;

}
