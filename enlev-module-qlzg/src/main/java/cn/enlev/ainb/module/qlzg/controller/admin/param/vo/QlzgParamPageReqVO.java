package cn.enlev.ainb.module.qlzg.controller.admin.param.vo;

import cn.enlev.ainb.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

import static cn.enlev.ainb.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;

/**
 * 管理后台 - 评估参数分页 Request VO
 *
 * <h3>🔴 {@code platformLevel} 是三态，不是「筛不筛」的开关</h3>
 * {@code null} = 平台级与机构级<b>都</b>列（默认，台账要看全貌），
 * {@code true} = 只看平台级（{@code tenant_id IS NULL}），
 * {@code false} = 只看本机构自己的。
 *
 * <p>为什么必须能分开看：两者的<b>可写性不同</b>（平台级本机构改不了、删不了），
 * 混在一张列表里的话，「编辑」按钮要对每一行分别判灰 —— 而判灰的依据
 * ({@code platformLevel}) 只有在这一列能被单独筛出来时才是用户看得懂的。
 * 前端拿到的每一行都带 {@code platformLevel}，筛选框只是让它自己也能选。
 *
 * <h3>🔴 本 VO 的查询<b>必须</b>走 {@code QlzgParamMapper#selectVisiblePage}</h3>
 * 不能直接用 MP 的 {@code selectPage}：{@code tenant_id} 可空的表，
 * 租户拦截器只拼 {@code tenant_id = 当前租户}，它<b>不认识</b> NULL 那一半语义，
 * 于是平台级参数在台账里<b>一条也看不见</b> —— 而它们在四维回退里是参与命中的。
 * 表现是「测算用了一个参数，参数库里搜不到它」，
 * 这是本模块最容易被报成「数据丢了」的一类问题。
 * 完整纪律见 {@code QlzgParamMapper} 与 {@code QlzgCaseMapper} 的类注释。
 *
 * <h3>🔴 {@code categoryCode} / {@code industryCode} 是<b>精确</b>匹配，<b>不</b>混 NULL 那一半</h3>
 * 与 {@code QlzgParamLookup} 的候选查询<b>刻意相反</b>，而两边都对：
 * 候选查询回答「这次测算会用到哪些参数」—— 通用参数（{@code category_code IS NULL}）会用到，所以要 OR；
 * 台账回答「表里有哪些行让我改」—— 筛了品类就该只有这个品类的行。
 * 台账里加 OR 的后果是这个筛选框<b>说谎</b>（选了住宅却混进一堆通用行），
 * 而想看通用参数的那一半<b>再也筛不出来</b>。
 * 要看通用参数：不传品类，看返回行里的 {@code categoryCode}（null 即通用）。
 *
 * <p>🔴 也<b>不</b>为「只看通用参数」加一个 {@code genericOnly} 三态布尔：
 * {@code platformLevel} 之所以是三态，是因为两半的<b>可写性不同</b>（一个真后果）；
 * 而「通用 / 品类专属」只是一个<b>标签</b>，行上就写着。
 * 两个三态布尔组合出的四种含义里没有一种能用一句话说清，
 * 那种筛选框做出来也没人会用对。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估参数分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgParamPageReqVO extends PageParam {

    @Schema(description = "参数键，精确匹配。🔴 不做模糊：param_key 是代码读的字典键，"
            + "模糊匹配出来的半截键没有任何用处", example = "capitalization_rate")
    private String paramKey;

    @Schema(description = "参数名称，模糊匹配", example = "资本化率")
    private String paramName;

    @Schema(description = "品类码，精确匹配。🔴 空串等价于不传（eqIfPresent 用 ObjectUtil.isNotEmpty 判），"
            + "不是「筛通用参数」；要看通用参数请不传品类，然后看返回行的 categoryCode 是否为 null",
            example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    private String categoryCode;

    @Schema(description = "辖区码，精确匹配。传 000000 只看全国级", example = "330106")
    private String regionCode;

    @Schema(description = "行业码，精确匹配", example = "I71")
    private String industryCode;

    @Schema(description = "来源类型，精确匹配，见 QlzgParamSourceTypeEnum", example = "GOVERNMENT")
    private String sourceType;

    @Schema(description = "状态：1 启用 / 0 停用。不传 = 都列（停用的行也要看得见，"
            + "否则「为什么这个参数查不到了」没有答案）", example = "1")
    private Integer status;

    @Schema(description = "平台级筛选，三态：不传 = 都列，true = 只看平台级，false = 只看本机构",
            example = "true")
    private Boolean platformLevel;

    @Schema(description = "创建时间区间")
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime[] createTime;

}
