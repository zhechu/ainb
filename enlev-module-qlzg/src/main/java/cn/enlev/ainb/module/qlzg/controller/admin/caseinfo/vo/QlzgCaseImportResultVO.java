package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 案例导入的<b>结果</b>（§11.2.3）—— 同步路径直接返回，异步路径存进
 * {@code qlzg_task.result_json} 再由轮询取回
 *
 * <h3>🔴 这一个类型同时是三种东西，所以它的字段名就是 json 的键名</h3>
 * <ol>
 *   <li>同步执行（≤ 50 行）的响应体；</li>
 *   <li>异步执行写进 {@code qlzg_task.result_json} 的那份明细；</li>
 *   <li>轮询回来之后 {@code QlzgCaseImportProgressRespVO.result} 的类型。</li>
 * </ol>
 *
 * <p>🔴 读写 {@code result_json} 靠 {@code JsonUtils} <b>往返</b>，不靠手拼键名：
 * 手拼 {@code map.put("failedCount", …)} 会让键名成为字段名的<b>第二份拷贝</b>，
 * 而改字段名时那份拷贝不跟着动。表现是轮询回来那一位恒为 {@code null}，
 * 前端把「失败了 3 条」显示成「失败了 0 条」—— 而任务状态是 {@code SUCCESS}，
 * 于是整件事看起来完全正常。
 *
 * <h3>🔴 计数<b>必须</b>对得上，这是本 VO 唯一的硬不变量</h3>
 * <pre>
 *   processedCount = insertedCount + skippedCount + failedCount
 *   total          = processedCount            （仅当状态已到终态）
 * </pre>
 * 服务端在装配完就断言这两条（不是让前端去加）。理由：
 * 「200 条里错 3 条，其余 197 条照常入库」这句话是 §11.2.3 的<b>验收标准</b>，
 * 而它成立的唯一可观测证据就是这三个数加起来等于总数。
 * 少算一条的表现是用户去台账里数，数出 196 条，然后怀疑系统吞了他的数据 ——
 * 而吞数据这件事<b>没有任何一处会报错</b>。
 *
 * <h3>🔴 {@link #issues} 有上限，且 {@link #issuesTruncated} 必须如实置位</h3>
 * 一份 2 万行的文件全错就是 2 万条明细，塞进一列 json 会撑爆行
 * （MySQL 的 {@code max_allowed_packet} 默认 64 MB，但一列 json 读回来要在堆里展开）。
 * 上限是 {@code QlzgCaseImportService.ISSUE_LIMIT}，它同时也作为 {@link #issueLimit}
 * 回给前端 —— 🔴 <b>不要</b>在前端另写一个数字，两份拷贝里前端那份不会跟着改，
 * 于是「还剩多少条没显示」算出来是负的。
 * 设了上限就必须说清楚截断了 —— 静默截断的表现是「用户改完那 2000 条再导，又冒出 2000 条新的」，
 * 而他会以为系统在挤牙膏。
 *
 * <p>⚠️ 计数（{@link #failedCount} 等）是<b>全量</b>的，不受上限影响。
 * 所以上限截掉的只是明细，不是事实：用户知道有 5000 条失败，也拿得到前 2000 条的具体位置，
 * 剩下的按前 2000 条的规律去改（同一份文件里错误往往是同一种）。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 案例导入结果")
@Data
public class QlzgCaseImportResultVO {

    @Schema(description = "文件里的数据行数", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "200")
    private Integer total;

    @Schema(description = "🔴 已经处理完的行数。异步执行途中它小于 total（这就是进度条的分子），"
            + "到终态时等于 total", requiredMode = Schema.RequiredMode.REQUIRED, example = "200")
    private Integer processedCount;

    @Schema(description = "入库了几条", requiredMode = Schema.RequiredMode.REQUIRED, example = "197")
    private Integer insertedCount;

    @Schema(description = "🔴 跳过几条（库里已有一条同指纹的）。与 failedCount 分开："
            + "跳过【不是】失败，把它算进失败的话「一份文件导两次」第二次会显示 200 条错误，"
            + "用户会以为第一次没导进去，然后再导一次",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "0")
    private Integer skippedCount;

    @Schema(description = "失败几条（任何阶段：解析 / 注解校验 / 业务校验 / 入库）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "3")
    private Integer failedCount;

    @Schema(description = "🔴 WARNING 级问题的条数。警告不影响入库，所以它【不】参与上面那个不变量："
            + "一条行可以既入了库又带着两条警告",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "12")
    private Integer warningCount;

    @Schema(description = "🔴 明细被截断了吗。见类注释——静默截断比报错更坏",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean issuesTruncated;

    @Schema(description = "明细的上限，取自 QlzgCaseImportService.ISSUE_LIMIT。"
            + "🔴 前端要用<b>这一个</b>值，不要自己写死：写死的那份不会跟着后端改",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "2000")
    private Integer issueLimit;

    @Schema(description = "逐条明细（ERROR / WARNING / SKIPPED 三种级别混在一起，按 level 区分），"
            + "按 Excel 行号升序，最多 issueLimit 条。"
            + "🔴 前端用它渲染成可下载的错误报告 Excel（错误单元格标红 + 批注）："
            + "rowNo 定位行、columnLetter 定位格、message 进批注、rawValue 供对照",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<QlzgCaseImportIssueVO> issues;

}
