package cn.enlev.ainb.module.qlzg.controller.admin.category.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 评估品类精简 Response VO —— 供立项表单的品类下拉
 *
 * <h3>🔴 为什么带 {@code isStatutoryDefault} 与 {@code retentionYears}</h3>
 * 这两个值不是给下拉框显示的，是给「选完品类之后表单要自动填什么」用的：
 * 选了「住宅抵押」→ 是否法定评估默认勾不上、档案年限默认 15 年。
 * 前端<b>自己写一份品类到默认值的映射</b>是最容易发生的偷懒做法，
 * 而它的失效方式是静默的：平台加一个品类，前端不知道，
 * 于是那个品类的立项表单里「是否法定评估」是空的 —— 用户会随手勾一个，
 * 而 {@code is_statutory} 驱动 G-02 签字资质与档案年限（15 / 30），
 * 勾错的后果是「一份法定评估只留了 15 年档案」。
 *
 * <p>🔴 但默认值只是默认值：{@code qlzg_project.is_statutory} 可以覆盖它
 * （DDL 注释写的就是「可被 qlzg_project.is_statutory 覆盖」），
 * 因为涉国资的房产抵押是法定评估、而普通银行抵押贷不是。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估品类精简 Response VO")
@Data
public class QlzgCategorySimpleRespVO {

    @Schema(description = "品类码", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    private String categoryCode;

    @Schema(description = "品类名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "住宅抵押")
    private String categoryName;

    @Schema(description = "父品类码", example = "REAL_ESTATE_MORTGAGE")
    private String parentCode;

    @Schema(description = "对应的标的类型", requiredMode = Schema.RequiredMode.REQUIRED, example = "REAL_ESTATE")
    private String subjectType;

    @Schema(description = "该品类默认是否法定评估", requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean isStatutoryDefault;

    @Schema(description = "档案保存年限（15 / 30）", requiredMode = Schema.RequiredMode.REQUIRED, example = "15")
    private Integer retentionYears;

}
