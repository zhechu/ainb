package cn.enlev.ainb.module.qlzg.controller.admin.material.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 管理后台 - 秒传探测 Response VO
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 秒传探测 Response VO")
@Data
public class QlzgMaterialCheckDigestRespVO {

    @Schema(description = "同租户下是否已有内容相同的资料", requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean hit;

    @Schema(description = "文件名，原样回显请求里的那个", example = "不动产权证.pdf")
    private String fileName;

    @Schema(description = "命中时库中那份资料的字节数，供桌面端与本地文件核对；未命中时为空", example = "1048576")
    private Long fileSize;

    @Schema(description = "命中时同租户下同摘要的资料行数。⚠️ 大于 1 是正常的"
            + "（同一份文件在两个项目里各收一次），不是脏数据", example = "2")
    private Integer materialCount;

}
