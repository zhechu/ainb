package cn.enlev.ainb.module.qlzg.controller.admin.material.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.Map;

/**
 * 管理后台 - 修改一份资料的扩展字段 Request VO
 *
 * <h3>🔴 为什么要单独一个接口，而不是给资料加一个通用的 update</h3>
 * {@code qlzg_material} 现在<b>没有</b>通用修改入口，这是刻意的：一行资料的事实
 * （是哪份文件、属于哪个项目 / 标的、什么时候传的、第几批）都由上传与归类两条路径写入，
 * 而这两条路径各自带着自己的不变量 —— {@code /confirm} 要发批次号、要落抽取状态，
 * {@code /classify} 要按 ids 批量改且要留 {@code classify_source} 痕迹。
 * 开一个「什么都能改」的 {@code /update} 等于让这些不变量退化成
 * 「靠调用方记得别改那几列」，而 {@code fileId} 被改掉的表现是
 * <b>附件清单里那份文件换成了另一份，编号、批次、披露全都还在</b> —— 不报错。
 *
 * <p>所以这里只开一个<b>窄到只能改扩展字段</b>的口子。{@code ext_json} 是
 * 唯一一个「机构自己定义的、与任何规则与溯源都无关的」列（见 {@code QlzgClientDO#extJson}），
 * 改它不可能破坏上面那些不变量。
 *
 * <h3>🔴 入参 {@code ext} 为 null 时<b>照样清空</b>，与宿主三张表的语义相反</h3>
 * 项目 / 标的 / 委托方的 SaveReqVO 上 {@code ext == null} 表示「本次不动这一块」，
 * 因为那是一个<b>全量</b>保存接口，前端可能只提交了改动的部分。
 * 而本接口的<b>全部</b>职责就是写这一块，请求里没带值只能理解成「清空」——
 * 若也当成「不动」，这个接口就没有任何办法把扩展字段清空了，
 * 而「清空」在资料这一侧是真实需求（登错了提供人，改回没有）。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 修改资料扩展字段 Request VO")
@Data
public class QlzgMaterialUpdateExtReqVO {

    @Schema(description = "资料编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "资料编号不能为空")
    private Long id;

    @Schema(description = "机构自定义扩展字段的全量值。🔴 本接口是<b>整块覆盖</b>："
            + "没出现在这里的 key 会被删掉。传 null 或 {} 都是清空",
            example = "{\"provider\":\"委托方\",\"is_original\":true}")
    private Map<String, Object> ext;

}
