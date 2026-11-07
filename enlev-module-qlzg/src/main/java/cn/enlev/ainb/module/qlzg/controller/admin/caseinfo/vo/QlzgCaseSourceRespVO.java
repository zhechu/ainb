package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 管理后台 - 案例数据来源 Response VO
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 案例数据来源 Response VO")
@Data
public class QlzgCaseSourceRespVO {

    @Schema(description = "编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long id;

    @Schema(description = "来源码，全局唯一", requiredMode = Schema.RequiredMode.REQUIRED, example = "ALI_AUCTION")
    private String sourceCode;

    @Schema(description = "来源名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "阿里拍卖")
    private String sourceName;

    @Schema(description = "数据源性质，见 QlzgCaseProviderTypeEnum", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "PUBLIC_DISCLOSURE")
    private String sourceType;

    @Schema(description = "数据源性质的中文描述", example = "公开披露")
    private String sourceTypeDescription;

    @Schema(description = "数据接口编号", example = "1")
    private Long apiInterfaceId;

    @Schema(description = "原始来源直链的 URL 模板", example = "https://sf.taobao.com/item_detail.htm?id={id}")
    private String originUrlPattern;

    @Schema(description = "🔴 许可方要求的强制署名文本（→ 闸 G-10 / R47 报告附件自动带出）",
            example = "Source: DealStats, ⟨year⟩ (Portland, OR: BVR, LLC)")
    private String attributionRequired;

    @Schema(description = "授权范围与是否禁止转授权", example = "{\"sublicense\":false}")
    private Map<String, Object> licenseScope;

    @Schema(description = "更新频率", example = "DAILY")
    private String updateFrequency;

    @Schema(description = "状态：0 停用 / 1 启用", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Integer status;

    @Schema(description = "🔴 是不是平台预置行（tenant_id = 0）。预置行机构不能改也不能停用，"
            + "它的授权范围与署名文本是合同条款——改一处就是替全平台改合同", example = "false")
    private Boolean platformPreset;

    @Schema(description = "🔴 本机构能不能改这一行。给前端置灰用，理由同 platformPreset", example = "true")
    private Boolean editable;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

}
