package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 案例佐证材料上传的响应 —— 屏 2（§11.2.2）与导入向导的「来源说明文件」共用
 *
 * <h3>🔴 为什么要有这么一个端点，而不是让前端走 {@code POST /infra/file/upload}</h3>
 * 那个端点<b>只返回 URL 字符串</b>，而 {@code qlzg_case.evidence_file_id} 要的是
 * {@code infra_file.id}。前端拿不到编号，{@code CASE_EVIDENCE_REQUIRED} 就永远填不上 ——
 * 手动录入的案例一条都存不进去。
 *
 * <p>⚠️ 另一条看起来可行的路是「presign 直传 + {@code POST /infra/file/create}」
 * （后者确实返回编号）。它<b>不能用</b>，理由写在 {@code FileBizTypeEnum} 的类注释里：
 * {@code FileCreateReqVO} 刻意不收 {@code bizType}，值由 Service 按调用入口决定，
 * 于是这条路落库的文件一律是 {@code INFRA_COMMON}。后果不报错：
 * {@code infra_storage_snapshot.by_biz_type} 里「案例佐证」这一项永远是 0，
 * 客户问「案例库占了多少存储」时没有人答得上来。
 *
 * <p>🔴 所以本端点在服务端把 {@code bizType} 写死成
 * {@code FileBizTypeEnum.QLZG_CASE_EVIDENCE}，走 {@code FileApi#uploadFile}
 * （过堆 + 登记，返回整行）。那是唯一能同时拿到编号与正确归类的入口。
 *
 * <h3>🔴 不给 {@code url} 以外的下载地址，也不给预签名读地址</h3>
 * {@link #url} 是<b>规范地址</b>，私有桶下它直接访问是 403。要读字节走 I6 的
 * {@code POST /qlzg/file/presign-get}（登录态 + 租户校验 + 计量 + 短时效签名）。
 * 这里把它发出去只是为了让前端能显示「传上来的是哪一份」，不是拿来当 {@code <img src>} 的。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 案例佐证材料上传 Response VO")
@Data
public class QlzgCaseEvidenceUploadRespVO {

    @Schema(description = "🔴 文件编号。填进 QlzgCaseSaveReqVO.evidenceFileId 的就是它",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "2048")
    private Long fileId;

    @Schema(description = "文件名（原样，未做任何语义解析）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "贝壳成交截图-万科城市花园.png")
    private String fileName;

    @Schema(description = "字节数。给界面显示「1.2 MB」用，不参与任何校验", example = "1258291")
    private Long fileSize;

    @Schema(description = "规范访问地址。⚠️ 私有桶下直接访问是 403，读字节走 presign-get",
            example = "https://oss.example.com/qlzg/case-evidence/xxx.png")
    private String url;

}
