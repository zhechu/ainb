package cn.enlev.ainb.module.qlzg.controller.admin.review.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 管理后台 - <b>项目级</b>复核档位变更 Request VO
 *
 * <h3>🔴 项目级是三级里<b>可空 = 继承机构级</b>的一级，所以它有<b>四种</b>动作</h3>
 * 改成 ENFORCE / ADVISORY / OFF，以及「清空本级配置、回到继承」
 * （{@link QlzgReviewModeSaveReqVO#INHERIT}）。
 * 🔴 第四种靠关键字表达而不是靠传空白：{@code reviewMode} 上的 {@code @NotBlank}
 * 是三级共用的，为一个作用域放开它，另外两个作用域就失去了「不填档位」
 * 这道最基础的拦截，而放开注解之后补在 Service 层的那道校验，
 * 下一个人改代码时看不见。
 *
 * <h3>⚠️ 「回到继承」<b>不是</b>一次降级，但它仍然要留痕</h3>
 * 因为它会改变这个项目之后新建报告的档位：机构是 OFF、本项目原来钉着 ENFORCE，
 * 清空之后本项目就跟着变成 OFF 了 —— 那是一次<b>实际的</b>控制放松。
 * 🔴 所以别为了「它不是降级」就跳过留痕。
 * 而留痕行的 {@code to_mode} 写的是<b>解析后</b>的档位（不是 {@code INHERIT}），
 * 于是档案里如实记下「ENFORCE → OFF」这个结果
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 项目级复核档位变更 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgProjectReviewModeSaveReqVO extends QlzgReviewModeSaveReqVO {

    @Schema(description = "项目编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "项目编号不能为空")
    private Long projectId;

}
