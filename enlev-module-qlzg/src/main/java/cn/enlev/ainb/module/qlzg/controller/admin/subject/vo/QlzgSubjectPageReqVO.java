package cn.enlev.ainb.module.qlzg.controller.admin.subject.vo;

import cn.enlev.ainb.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

import static cn.enlev.ainb.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;

/**
 * 管理后台 - 评估标的分页 Request VO
 *
 * <h3>🔴 刻意没有「按属性筛选」，即使 {@code qlzg_subject_index} 就是为它建的</h3>
 * 那张投影表存在的唯一理由是让「本机构所有建筑面积超过 5000㎡ 的在办标的」能用 SQL 表达。
 * 但把这件事做成一个分页参数，需要的不是一个 {@code attrKey} + 一个 {@code attrValue}，
 * 而是一整套条件构造：数值要区间、文本要模糊、枚举要多选、日期要范围，
 * 而 {@code idx_key_str} / {@code idx_key_num} 走不走得上取决于运算符 ——
 * {@code LIKE '%…%'} 直接废掉索引。
 *
 * <p>只暴露一个等值匹配的话，用户第一次筛「面积 > 5000」筛不出来，
 * 得到的结论是<b>「这个功能是坏的」</b>，而不是「这个功能只做了一半」。
 * 半成品比没有更伤，所以 MVP 的标的分页只按<b>行上的列</b>筛，
 * 属性级筛查留给 I5/I6 的监管闸口连同条件构造器一起做
 * （那一侧走 {@code QlzgSubjectIndexMapper#selectListByAttrKey}，不经这个 VO）。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估标的分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgSubjectPageReqVO extends PageParam {

    @Schema(description = "所属项目编号", example = "1024")
    private Long projectId;

    @Schema(description = "标的名称，模糊匹配", example = "101室")
    private String subjectName;

    @Schema(description = "标的类型，见 QlzgSubjectTypeEnum", example = "REAL_ESTATE")
    private String subjectType;

    @Schema(description = "创建时间区间")
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime[] createTime;

}
