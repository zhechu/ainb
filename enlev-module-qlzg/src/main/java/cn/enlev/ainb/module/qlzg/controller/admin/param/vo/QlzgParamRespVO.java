package cn.enlev.ainb.module.qlzg.controller.admin.param.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 管理后台 - 评估参数 Response VO
 *
 * <h3>🔴 {@code platformLevel} 是给前端<b>判灰</b>用的，不是展示用的</h3>
 * 它由 {@code tenantId == null} 推出。之所以不把 {@code tenantId} 直接下发：
 * 一个裸的 {@code tenantId} 字段在界面上没有可读的含义，而前端真正要做的判断是
 * 「这一行的编辑 / 删除按钮该不该灰掉」。把判断做成布尔下发，
 * 前端就不需要知道「NULL = 平台级」这条约定 ——
 * 🔴 那条约定一旦改（比如哪天平台级改用 {@code tenant_id = 0}），
 * 只改服务端这一处，200 家机构的前端不用跟着发版。
 *
 * <p>⚠️ 判灰<b>不是</b>权限控制。真正的拦截在 Service 层
 * （{@code PARAM_PLATFORM_ROW_IMMUTABLE}），前端的灰只是让那次拦截不至于被触发 ——
 * 这与「{@code enabled=0} 的语义是置灰不是消失」是同一条纪律：
 * 灰掉的按钮要能说清为什么灰（悬停给一句「平台级参数本机构不能改，请新建一条机构内部参数」），
 * 否则用户会理解成「这功能坏了」。
 *
 * <h3>🔴 {@code longTermEffective} 也是推出来的，理由同上</h3>
 * {@code effectiveUntil == 9999-12-31} 时前端该显示「长期有效」而不是一个九千多年的日期。
 * 这个哨兵值同时存在于 DDL 的 {@code DEFAULT} 与
 * {@code QlzgParamDO.EFFECTIVE_UNTIL_FOREVER} 两处（{@code QlzgParamMapperTest} 钉着它俩相等），
 * 所以前端<b>不要</b>自己写一个字面量 {@code '9999-12-31'} 来比 —— 那是第三份拷贝。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估参数 Response VO")
@Data
public class QlzgParamRespVO {

    @Schema(description = "编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Long id;

    @Schema(description = "参数键", requiredMode = Schema.RequiredMode.REQUIRED, example = "capitalization_rate")
    private String paramKey;

    @Schema(description = "参数名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "杭州市住宅资本化率")
    private String paramName;

    @Schema(description = "品类码，空 = 通用品类", example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    private String categoryCode;

    @Schema(description = "辖区码，000000 = 全国", requiredMode = Schema.RequiredMode.REQUIRED, example = "330106")
    private String regionCode;

    @Schema(description = "行业码，空 = 全行业", example = "I71")
    private String industryCode;

    @Schema(description = "数值", example = "0.0600")
    private BigDecimal valueNum;

    @Schema(description = "文本值", example = "YEAR")
    private String valueStr;

    @Schema(description = "复合值")
    private Map<String, Object> valueJson;

    @Schema(description = "单位", example = "%")
    private String unit;

    @Schema(description = "生效日期，空 = 无下界", example = "2024-01-01")
    private LocalDate effectiveFrom;

    @Schema(description = "失效日期", requiredMode = Schema.RequiredMode.REQUIRED, example = "9999-12-31")
    private LocalDate effectiveUntil;

    @Schema(description = "是否长期有效（失效日期 = 9999-12-31 哨兵值）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean longTermEffective;

    @Schema(description = "版本号", example = "杭政函〔2024〕15号")
    private String versionNo;

    @Schema(description = "取值依据", example = "杭政函〔2024〕15号 附件 2 第 3 页")
    private String basis;

    @Schema(description = "依据文件编号", example = "1024")
    private Long basisFileId;

    @Schema(description = "来源类型码", requiredMode = Schema.RequiredMode.REQUIRED, example = "GOVERNMENT")
    private String sourceType;

    @Schema(description = "来源类型中文名", requiredMode = Schema.RequiredMode.REQUIRED, example = "政府发布")
    private String sourceTypeDescription;

    @Schema(description = "能否作为 BLOCK 级规则的判据", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "true")
    private Boolean canBeBlockRule;

    @Schema(description = "发布机构", example = "杭州市人民政府")
    private String publishedBy;

    @Schema(description = "状态：1 启用 / 0 停用", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Integer status;

    @Schema(description = "是否平台级参数（tenant_id 为空）。true 时前端把编辑 / 删除判灰",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean platformLevel;

    @Schema(description = "创建者", example = "1")
    private String creator;

    @Schema(description = "创建时间", requiredMode = Schema.RequiredMode.REQUIRED)
    private LocalDateTime createTime;

    @Schema(description = "更新时间", requiredMode = Schema.RequiredMode.REQUIRED)
    private LocalDateTime updateTime;

}
