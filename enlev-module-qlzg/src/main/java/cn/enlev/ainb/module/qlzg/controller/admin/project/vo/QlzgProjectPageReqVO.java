package cn.enlev.ainb.module.qlzg.controller.admin.project.vo;

import cn.enlev.ainb.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static cn.enlev.ainb.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;

/**
 * 管理后台 - 评估项目分页 Request VO
 *
 * <h3>🔴 没有 {@code extJson} 相关的筛选条件，也不会有</h3>
 * {@code ext_json} 是 MySQL 的 {@code json} 列，<b>不可索引</b>：
 * 按它筛选或排序意味着全表扫 + 每行解析 JSON。
 * 所以机构自定义字段的口径是「<b>详情页可见 + 导出到 Excel</b>」，列表页不参与。
 * 这一句必须进售前 FAQ 与合同附件 —— 客户以为「加了个自定义字段就能按它筛」，
 * 而做不到时，那是一次售前承诺的落空，不是一个技术限制的解释。
 *
 * <p>🔴 与它成对照的是 {@code qlzg_subject.attrs}：那里面标了 {@code indexed=true} 的 key
 * 会投影进 {@code qlzg_subject_index} 窄表，<b>可以</b>用 SQL 筛。
 * 两者是平台属性与机构自定义属性的分界，见 {@code QlzgSubjectDO} 的类注释。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估项目分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgProjectPageReqVO extends PageParam {

    @Schema(description = "项目编号，模糊匹配", example = "QLZG-2026")
    private String projectNo;

    @Schema(description = "项目名称，模糊匹配", example = "住宅抵押")
    private String projectName;

    @Schema(description = "委托方编号", example = "1024")
    private Long clientId;

    @Schema(description = "品类码", example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    private String categoryCode;

    @Schema(description = "项目状态，见 QlzgProjectStatusEnum", example = "MATERIAL")
    private String status;

    @Schema(description = "评估目的", example = "MORTGAGE")
    private String purpose;

    @Schema(description = "价值类型", example = "MARKET_VALUE")
    private String valueType;

    @Schema(description = "是否法定评估", example = "false")
    private Boolean isStatutory;

    @Schema(description = "项目负责人", example = "2048")
    private Long ownerUserId;

    @Schema(description = "归属部门", example = "100")
    private Long ownerDeptId;

    @Schema(description = "评估基准日区间")
    @DateTimeFormat(pattern = "yyyy-MM-dd")
    private LocalDate[] baseDate;

    @Schema(description = "创建时间区间")
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime[] createTime;

}
