package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

/**
 * 管理后台 - 案例数据来源新增 / 修改 Request VO
 *
 * <h3>🔴 {@code tenant_id} 不在本 VO 里，一行都不能有</h3>
 * {@code tenant_id = 0} 是「平台预置数据源」，那是发版级别的动作
 * （走 DDL 种子脚本），不是界面上能勾的一个复选框。
 * 收了这个字段就等于让任一机构的普通用户造一行全平台可见的数据源，
 * 而 {@code license_scope} 里可能写着「禁止转授权」——
 * 别家机构照着用它去调 API，违约的是平台。
 *
 * <h3>🔴 {@link #sourceCode} 建了就不能改</h3>
 * 它是<b>跨表用裸 varchar 引用</b>的（导入模板的「数据源」列填的是码不是 id，
 * 因为 id 在每个环境都不一样，而模板是跨环境流转的）。
 * 改了码，已经发出去的模板全部失效，而失效的表现是
 * {@code CASE_SOURCE_NOT_EXISTS}「数据源不存在」—— 用户会去查权限、查网络，
 * 不会想到是有人改了码。要换码就新建一个、把旧的停用。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 案例数据来源新增 / 修改 Request VO")
@Data
public class QlzgCaseSourceSaveReqVO {

    @Schema(description = "编号，修改时必填", example = "1024")
    private Long id;

    @Schema(description = "🔴 来源码，全局唯一（唯一键不含 tenant_id）。建了不能改，见类注释",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "ALI_AUCTION")
    @NotBlank(message = "来源码不能为空")
    @Size(max = 64, message = "来源码不能超过 64 个字符")
    private String sourceCode;

    @Schema(description = "来源名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "阿里拍卖")
    @NotBlank(message = "来源名称不能为空")
    @Size(max = 128, message = "来源名称不能超过 128 个字符")
    private String sourceName;

    @Schema(description = "数据源性质，见 QlzgCaseProviderTypeEnum。"
            + "🔴 取值集合与 qlzg_case.source_type（QlzgCaseSourceTypeEnum）不同："
            + "这里有 GOVERNMENT 而没有 IMPORT，两个枚举不能合并，理由见 QlzgCaseProviderTypeEnum 的类注释",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "PUBLIC_DISCLOSURE")
    @NotBlank(message = "数据源性质不能为空")
    @Size(max = 32, message = "数据源性质不能超过 32 个字符")
    private String sourceType;

    @Schema(description = "数据接口编号，→ infra_data_interface.id。"
            + "sourceType=THIRD_PARTY_API 时必填", example = "1")
    private Long apiInterfaceId;

    @Schema(description = "原始来源直链的 URL 模板。🔴 只存一个域名首页等于没存——"
            + "质询时要给得出具体那一页", example = "https://sf.taobao.com/item_detail.htm?id={id}")
    @Size(max = 500, message = "URL 模板不能超过 500 个字符")
    private String originUrlPattern;

    @Schema(description = "🔴 许可方要求的强制署名文本，可直接进报告的成品文本。"
            + "报告附件必须自动带出（→ 闸 G-10 / R47）：靠评估师记得手写，第一次交付就会漏，"
            + "而漏的后果是违约，不是不好看",
            example = "Source: DealStats, ⟨year⟩ (Portland, OR: BVR, LLC)")
    @Size(max = 500, message = "强制署名文本不能超过 500 个字符")
    private String attributionRequired;

    @Schema(description = "授权范围与是否禁止转授权（→ 闸 G-10）", example = "{\"sublicense\":false}")
    private Map<String, Object> licenseScope;

    @Schema(description = "更新频率。本迭代只存不判：判定规则要先有真实的更新失败数据才写得准",
            example = "DAILY")
    @Size(max = 32, message = "更新频率不能超过 32 个字符")
    private String updateFrequency;

    @Schema(description = "状态：0 停用 / 1 启用。留空按启用处理。"
            + "🔴 停用不删行：已经引用了这个数据源的历史案例仍然要能显示出处", example = "1")
    private Integer status;

}
