package cn.enlev.ainb.module.qlzg.controller.admin.material.vo;

import cn.enlev.ainb.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

import static cn.enlev.ainb.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;

/**
 * 管理后台 - 评估资料分页 Request VO
 *
 * <h3>🔴 {@link #keyword} 走 FULLTEXT，不是 LIKE</h3>
 * {@code qlzg_material.text_content} 上建的是
 * {@code FULLTEXT ... WITH PARSER ngram}（脚本 10）。
 * 中文<b>必须</b>用 ngram parser：默认的 parser 按空格切词，
 * 一整句中文会被当成一个 token，{@code AGAINST('建筑面积')} 一条都搜不到。
 * 而查询侧写成 {@code LIKE '%建筑面积%'} 会让这个索引<b>完全白建</b> ——
 * mediumtext 上的 LIKE 是全表扫 + 逐行扫描几十万字，
 * 表现是「资料一多，搜索转圈十几秒」，而没人会想到是索引没用上。
 *
 * <h3>🔴 没有 {@code extJson} 相关的筛选条件</h3>
 * 理由同 {@code QlzgProjectPageReqVO}：{@code json} 列不可索引，
 * 机构自定义字段（「资料提供人」「原件 / 复印件」「是否已归还」）只在详情页可见、可导出。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估资料分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgMaterialPageReqVO extends PageParam {

    @Schema(description = "项目编号", example = "1024")
    private Long projectId;

    @Schema(description = "标的编号，可空 = 项目级资料", example = "2048")
    private Long subjectId;

    @Schema(description = "资料类别，见 QlzgMaterialCategoryEnum", example = "OWNERSHIP")
    private String category;

    @Schema(description = "清单项编码", example = "OWNERSHIP_CERT")
    private String checklistItemCode;

    /**
     * 🔴 这里出现 {@code uploadBatchNo} 是<b>对的</b>，别把它和 prepare/confirm 那件事搞混。
     *
     * <p>「前端不许指定批次号」说的是<b>写入</b>：让前端把批次号传回来，
     * 它就能传一个<b>旧的</b>号，把两次提交并成一批 —— 于是「补了三次」看起来像「一次交齐」。
     * 而本 VO 绑在 {@code GET /page} 上、<b>没有</b> {@code @RequestBody}，它只是查询条件：
     * 批次时间线上点某一批，右边就要列出这一批都传了什么。填错了最多是查不到东西，
     * 改不了任何一行。租户与数据权限照旧生效，所以它也看不到别的项目的批次。
     *
     * <p>{@code QlzgMaterialServiceImplTest#noRequestBodyVoCarriesAnUploadBatchNoField}
     * 就是按这条线画的：只扫 {@code @RequestBody} 绑定的 VO。
     */
    @Schema(description = "上传批次号（只读过滤条件，不是写入入口）", example = "1024-20261030-1")
    private String uploadBatchNo;

    @Schema(description = "抽取状态，见 QlzgExtractStatusEnum", example = "SUCCESS")
    private String extractStatus;

    @Schema(description = "归类来源，见 QlzgClassifySourceEnum", example = "MANUAL")
    private String classifySource;

    @Schema(description = "上传端：web / app / desktop", example = "web")
    private String uploaderClientType;

    @Schema(description = "文件名，模糊匹配（走 idx_project，不是全文索引）", example = "不动产权证")
    private String fileName;

    @Schema(description = "🔴 正文全文检索关键字，走 FULLTEXT ngram，见类注释", example = "建筑面积")
    private String keyword;

    @Schema(description = "创建时间区间")
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime[] createTime;

}
