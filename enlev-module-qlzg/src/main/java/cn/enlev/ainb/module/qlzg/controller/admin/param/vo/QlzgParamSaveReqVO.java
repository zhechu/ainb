package cn.enlev.ainb.module.qlzg.controller.admin.param.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * 管理后台 - 评估参数 创建/修改 Request VO
 *
 * <h3>🔴 没有 {@code tenantId}：「这条参数属于谁」不接受前端传入</h3>
 * 与 {@code QlzgSubjectSaveReqVO} 不给 {@code subjectType} 同一条理由 ——
 * 能让前端传 {@code tenantId} 就等于能把一条机构内部参数<b>提升成平台级</b>，
 * 而平台级参数对<b>每一个</b>机构可见且优先参与四维回退。
 * 提升走的是独立的 {@code /create-platform} 端点（另一个权限点），
 * 不是本 VO 的一个字段。
 *
 * <p>⚠️ 这条不是靠「前端不渲染这个框」实现的：{@code QlzgParamDO.tenantId} 由
 * {@code TenantBaseDO} 继承而来，MP 的租户插件在 INSERT 时自动写当前租户，
 * 所以<b>普通 create 在结构上写不出 NULL</b>。真正要防的是 update：
 * {@code updateById} 的 NOT_NULL 字段策略 + 插件自动追加的 {@code WHERE tenant_id = ?}
 * 两道一起，才让「改一条平台级参数」与「把私有参数改成平台级」都不可能 ——
 * 而两者都会<b>静默影响 0 行</b>，所以 Service 层还要显式判一次并报
 * {@code PARAM_PLATFORM_ROW_IMMUTABLE}（见其注释）。
 *
 * <h3>🔴 {@code effectiveUntil} 必填，但 {@code 9999-12-31} 是<b>合法值</b></h3>
 * 方案 §10.3 的原话是「必填<b>或显式为</b> 9999-12-31」，它禁的是<b>空</b>不是<b>长期有效</b>。
 * 理由（§4.6）：基准地价三年一更，用错版本是常见退单原因。
 * 而 DDL 给这一列配了 {@code DEFAULT '9999-12-31'} ——
 * 🔴 所以<b>不能</b>把校验省掉交给默认值：默认值生效的条件是「INSERT 时这一列缺席」，
 * 而前端表单传上来的是显式 {@code null}，MP 的字段策略会把它算作「有值」写进 SET 子句，
 * 于是 DDL 默认值<b>压根不会被用到</b>，落库的是一个 NULL —— 而 NULL 会让
 * 「这条参数在基准日是否有效」不可判定（时点是四维定位键之一）。
 *
 * <h3>🔴 {@code canBeBlockRule} 可传，但 {@code sourceType=EXPERT_GUIDE} 时服务端<b>强制改成 0</b></h3>
 * §4.7 的三套法域优先级里，专家指引是第 5 级（建议性），原话是
 * 「🔴 永不升级为 BLOCK，最多 WARN」，落地方式是「代码层面不允许配 BLOCK（配置时校验，
 * 不是运行时判断）」。防的运维事故是「机构把自己的一条内部习惯配成 BLOCK，
 * 然后所有项目都出不了稿」。
 *
 * <p>⚠️ 是<b>强制改成 0</b> 而不是<b>报错拒绝</b>：这一列的值是 {@code sourceType} 的函数，
 * 让调用方自己算对等于把一条平台纪律的实现责任推给每一个前端。
 * 传了 1 就改掉并记一条 WARN —— WARN 是因为它意味着前端与后端对这条纪律的理解已经漂了，
 * 而漂移本身不会造成任何后果（值已被纠正），所以不值得打断用户。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估参数创建/修改 Request VO")
@Data
public class QlzgParamSaveReqVO {

    @Schema(description = "编号，创建时不传", example = "1")
    private Long id;

    @Schema(description = "参数键。🔴 开放字典，只能从品类 param_schema 声明过的键里选，不要手打",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "capitalization_rate")
    @NotBlank(message = "参数键不能为空")
    @Size(max = 64, message = "参数键不能超过 64 个字符")
    private String paramKey;

    @Schema(description = "参数名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "杭州市住宅资本化率")
    @NotBlank(message = "参数名称不能为空")
    @Size(max = 128, message = "参数名称不能超过 128 个字符")
    private String paramName;

    @Schema(description = "品类码。留空 = 通用品类（对任何品类都可命中，具体度低于指定品类的那一行）",
            example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    @Size(max = 64, message = "品类码不能超过 64 个字符")
    private String categoryCode;

    @Schema(description = "辖区码。🔴 必填：全国级请显式填 000000，留空的行是死行（IN 对 NULL 恒为假）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "330106")
    @NotBlank(message = "辖区码不能为空：全国级参数请显式填 000000")
    @Size(max = 32, message = "辖区码不能超过 32 个字符")
    private String regionCode;

    @Schema(description = "行业码（国民经济行业分类）。留空 = 全行业", example = "I71")
    @Size(max = 32, message = "行业码不能超过 32 个字符")
    private String industryCode;

    @Schema(description = "数值。与文本值、复合值三者至少填一个", example = "0.0600")
    private BigDecimal valueNum;

    @Schema(description = "文本值。与数值、复合值三者至少填一个", example = "YEAR")
    @Size(max = 500, message = "文本值不能超过 500 个字符")
    private String valueStr;

    @Schema(description = "复合值（如基准地价修正系数表）。与数值、文本值三者至少填一个")
    private Map<String, Object> valueJson;

    @Schema(description = "单位", example = "%")
    @Size(max = 32, message = "单位不能超过 32 个字符")
    private String unit;

    @Schema(description = "生效日期。留空 = 无下界（任何基准日都算已生效）", example = "2024-01-01")
    private LocalDate effectiveFrom;

    @Schema(description = "失效日期。🔴 必填，长期有效请显式填 9999-12-31，不要留空",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "9999-12-31")
    @NotNull(message = "失效日期不能为空：长期有效请显式填 9999-12-31")
    private LocalDate effectiveUntil;

    @Schema(description = "版本号（维度④）。同一具体度上多行时按它取最新", example = "杭政函〔2024〕15号")
    @Size(max = 32, message = "版本号不能超过 32 个字符")
    private String versionNo;

    @Schema(description = "取值依据：哪个文件、哪一页、哪次测算。R25「取价依据」与 R36 都读它",
            example = "杭政函〔2024〕15号《关于公布杭州市区基准地价的通知》附件 2 第 3 页")
    @Size(max = 1000, message = "取值依据不能超过 1000 个字符")
    private String basis;

    @Schema(description = "依据文件编号，→ infra_file.id", example = "1024")
    private Long basisFileId;

    @Schema(description = "来源类型，见 QlzgParamSourceTypeEnum：STANDARD / GOVERNMENT / EXPERT_GUIDE / "
            + "ORG_INTERNAL / MARKET。🔴 EXPERT_GUIDE 时 canBeBlockRule 会被服务端强制改成 0",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "GOVERNMENT")
    @NotBlank(message = "来源类型不能为空")
    @Size(max = 16, message = "来源类型不能超过 16 个字符")
    private String sourceType;

    @Schema(description = "能否作为 BLOCK 级规则的判据。专家指引类会被强制改成 0（§4.7 优先级 5 永不升 BLOCK）",
            example = "true")
    private Boolean canBeBlockRule;

    @Schema(description = "发布机构", example = "杭州市人民政府")
    @Size(max = 128, message = "发布机构不能超过 128 个字符")
    private String publishedBy;

    @Schema(description = "状态：1 启用 / 0 停用。停用的行退出四维回退，但保留在库里（快照的 param_id 还指着它）",
            example = "1")
    private Integer status;

}
