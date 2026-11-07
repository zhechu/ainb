package cn.enlev.ainb.module.qlzg.controller.admin.material.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理后台 - 资料上传确认 Request VO
 *
 * <h3>🔴 每个文件调用一次，不是每批调用一次</h3>
 * 一批 20 份里有 1 份的字节没传完，按批确认就只能整批失败；
 * 按份确认则那 1 份单独列出、单独重试（§13.7.5 第 2 条「失败的文件单独列出，一键重试那一个」）。
 * 代价是请求数多，而一次拖拽本来就要传 20 份字节，多 19 个轻量 POST 不在一个量级上。
 *
 * <h3>🔴 没有 {@code projectId}：它从令牌里取</h3>
 * 令牌（{@link #token}）在 prepare 时就已经绑定了项目。再让前端传一遍项目号，
 * 就多出一个「令牌是 A 项目的、projectId 填了 B 项目」的可能，
 * 而这两者不一致时服务端只能二选一 —— 选哪个都是错的。
 * 同一件事不要有两个来源。
 *
 * <h3>🔴 没有 {@code surveyTime} / {@code surveyLocation}：这两列不从表单取</h3>
 * 查勘时间/位置的证明力来自「它是设备当时定的」。做成表单字段，
 * 它就从<b>证据</b>退化成<b>陈述</b> —— 而 R17「查勘记录齐备」判的正是这一列有没有值，
 * 判一个用户随手填的日期，等于这条规则不存在。
 * 这两列由抽取任务从图片 EXIF 里取（{@code DateTimeOriginal} / GPS），取不到就留空。
 *
 * <p>⚠️ 也因此<b>不留</b>「移动端通道可以传」的后门字段：一个标着「Web 端忽略」的字段，
 * 就是将来某天被人接上、而接上的那次改动看不出任何异常的字段。
 * 移动端二轮已移出 MVP（§13.5），真回来的时候它自己走 EXIF 同一条路（拍照即写入），
 * 不需要服务端多开一个可信度更低的入口。
 *
 * <h3>⚠️ {@code category} / {@code checklistItemCode} 都可以留空</h3>
 * §11.1.3 的交互是「先把文件拖进来，再在左边列表里多选、右边点类别按钮」，
 * 也就是<b>上传与归类是两个动作</b>。所以 confirm 时通常什么都不填，
 * 之后走 {@code PUT /qlzg/material/classify} 批量归类。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 资料上传确认 Request VO")
@Data
public class QlzgMaterialConfirmReqVO {

    @Schema(description = "prepare 返回的单项令牌（uploadToken 或 reuseToken），一次性",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "a1b2c3d4e5f60718293a4b5c6d7e8f90")
    @NotEmpty(message = "上传令牌不能为空")
    private String token;

    @Schema(description = "所属标的编号，留空 = 项目级资料（委托合同、承诺函等）", example = "2048")
    private Long subjectId;

    @Schema(description = "资料类别，见 QlzgMaterialCategoryEnum，留空 = 尚未归类", example = "OWNERSHIP")
    @Size(max = 32, message = "资料类别长度不能超过 32 个字符")
    private String category;

    @Schema(description = "清单项编码，留空 = 不属于清单里的任何一项（委托方多给的说明函也必须能存）",
            example = "OWNERSHIP_CERT")
    @Size(max = 64, message = "清单项编码长度不能超过 64 个字符")
    private String checklistItemCode;

    @Schema(description = "备注", example = "委托方提供复印件，原件已核验")
    @Size(max = 500, message = "备注长度不能超过 500 个字符")
    private String remark;

}
