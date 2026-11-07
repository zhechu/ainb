package cn.enlev.ainb.module.infra.controller.admin.file.vo.file;

import cn.enlev.ainb.module.infra.framework.file.core.utils.FilePathUtils;
import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.ToString;
import org.springframework.web.multipart.MultipartFile;

@Schema(description = "管理后台 - 上传文件 Request VO")
@Data
public class FileUploadReqVO {

    @Schema(description = "文件附件", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "文件附件不能为空")
    // 🔴 不能进 toString：MultipartFile 的 toString 是 identity hash，每个请求都不同。
    //    凡是把它折进 Key 的机制（DefaultRateLimiterKeyResolver、幂等的两个解析器）
    //    都会因此每次拿到一个新 Key —— 限流永远不触发、幂等永远判不出重复，而且不报错。
    //    ⚠️ 本端点挂的是 UserRateLimiterKeyResolver，它的 Key 已经不看参数了，
    //    所以这一行现在只是【防复发】：别因为「加了也没用」就删掉它。详见 StrUtils#joinMethodArgs
    @ToString.Exclude
    private MultipartFile file;

    @Schema(description = "文件目录", example = "XXX/YYY")
    private String directory;

    @AssertTrue(message = "文件目录不正确")
    @JsonIgnore
    public boolean isDirectoryValid() {
        return isDirectoryValid(directory);
    }

    public static boolean isDirectoryValid(String directory) {
        return FilePathUtils.isDirectoryValid(directory);
    }

}
