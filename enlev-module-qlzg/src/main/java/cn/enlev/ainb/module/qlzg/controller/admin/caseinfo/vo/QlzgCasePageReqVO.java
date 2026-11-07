package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo;

import cn.enlev.ainb.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static cn.enlev.ainb.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;

/**
 * 管理后台 - 可比案例分页 Request VO
 *
 * <h3>🔴 这个分页<b>默认跨私有库与共享库</b>，与 {@code qlzg_case} 的可空 {@code tenant_id} 同源</h3>
 * 台账页要回答的是「我手上有哪些案例可用」，而可用的包括平台共享库那些。
 * 所以可见性条件由 {@code QlzgCaseMapper#applyVisibility} 统一给，
 * 本 VO 的 {@link #tenantScope} 只是一个<b>再收窄</b>的筛选项，
 * 而不是可见性开关 —— 传 {@code PRIVATE} 是在「私有 + 共享」里挑私有那一半，
 * 传任何值都不可能看到别的机构的私有案例。
 *
 * <h3>🔴 刻意不提供「按录入人昵称」与「按数据源名称」筛选</h3>
 * 两列都是<b>服务端拼出来的展示字段</b>（{@code enteredByNickname} / {@code sourceName}），
 * 库里存的是编号。要按名字筛就得先查用户表 / 数据源表拿编号再 {@code IN} ——
 * 而 {@code system_users} 是跨模块的，昵称还可能重复。
 * 界面上放一个筛不準的框比不放更坏：用户输「张」得到空列表，
 * 会以为张三一条案例都没录过。要筛就用录入人编号，或者去数据源管理页按源筛。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 可比案例分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgCasePageReqVO extends PageParam {

    @Schema(description = "案例库类型，精确匹配", example = "REAL_ESTATE_TRANSACTION")
    private String caseKind;

    @Schema(description = "归属筛选：PRIVATE 只看本机构私有库 / SHARED 只看平台共享库 / "
            + "留空两者都看。🔴 任何取值都看不到别的机构的私有案例", example = "PRIVATE")
    private String tenantScope;

    @Schema(description = "来源类型，见 QlzgCaseSourceTypeEnum", example = "MANUAL")
    private String sourceType;

    @Schema(description = "数据源编号", example = "1")
    private Long sourceId;

    @Schema(description = "城市码", example = "330100")
    private String cityCode;

    @Schema(description = "区县码", example = "330106")
    private String districtCode;

    @Schema(description = "小区名，模糊匹配", example = "城市花园")
    private String communityName;

    @Schema(description = "坐落地址，模糊匹配", example = "文一西路")
    private String address;

    @Schema(description = "用途", example = "住宅")
    private String purpose;

    @Schema(description = "权利性质", example = "出让")
    private String rightType;

    @Schema(description = "是否已核实", example = "false")
    private Boolean isVerified;

    @Schema(description = "成交日期区间")
    @DateTimeFormat(pattern = "yyyy-MM-dd")
    private LocalDate[] transactionDate;

    @Schema(description = "创建时间区间")
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime[] createTime;

}
