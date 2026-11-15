package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 管理后台 - 报告字段值 批量保存 Response VO
 *
 * <h3>🔴 {@code succeeded} 只有两个取值：{@code total} 或 {@code 0}</h3>
 * 没有「90 格里写成了 61 格」这种状态。判据不在这里，在
 * {@code QlzgReportFieldServiceImpl#saveFieldValueBatch} 的两段式实现里
 * （先<b>只读</b>地把全部条目校验一遍，一条不落再写），此处只声明它的后果：
 * <ul>
 *   <li>{@code failures} 非空 ⇒ 这一批<b>一格都没有落库</b>，改完直接重发整批即可，
 *       不需要挑出「已经成功的那些」；</li>
 *   <li>所以前端<b>不要</b>把 {@code succeeded} 当成进度条的分子来渲染
 *       「成功 61 / 失败 29」—— 那个形状不存在，渲染出来会骗人。</li>
 * </ul>
 *
 * <h3>🔴 本端点<b>不抛错</b>，HTTP 一律 200，body 的 {@code code} 也一律 0</h3>
 * 被拒的格子在 {@code failures} 里，不在异常里。理由是「收集<b>全部</b>错误再一次性返回」
 * 这一条本身：抛第一个错就退化成逐个试，而一次批量要等半分钟。
 * <p>⚠️ 于是取证脚本<b>不能</b>用 {@code %{http_code}} 判成败（本应用对所有错误都返回 200），
 * 也不能只看 body 的 {@code code == 0} —— 要读 {@code failures} 的长度
 *
 * <h3>⚠️ 有一段失败<b>仍然</b>会以异常的形式逃出去</h3>
 * 校验阶段是只读的，所以它拒得干净；而<b>写入阶段</b>（建溯源行那几处）
 * 一旦抛错，这一批会整体回滚并返回一个 {@code code != 0} 的响应体。
 * 那不是「部分成功」，是「全部没成功、且响着报出来了」
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 报告字段值批量保存 Response VO")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class QlzgReportFieldBatchSaveRespVO {

    @Schema(description = "本次提交的格子总数", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "90")
    private Integer total;

    @Schema(description = "🔴 成功写下的格子数。只有两个取值：等于 total，或 0",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "90")
    private Integer succeeded;

    @Schema(description = "被拒的格子清单。非空时 succeeded 恒为 0，且这一批一格都没有落库",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "[]")
    private List<Failure> failures;

    /**
     * 一条被拒的格子
     *
     * @param index    它在请求 {@code items} 里的下标（从 0 起），
     *                 🔴 是<b>下标</b>不是格子的编号 —— 新建的那一格此刻还没有编号
     * @param fieldKey 哪一格。带上它是为了让界面能直接说「建筑面积那一格不行」，
     *                 而不是让评估师去数下标
     * @param code     错误码。与逐格保存时抛出的那一个是<b>同一个</b>
     *                 （批量不开第二套判据，见 {@code saveFieldValueBatch} 的注释）
     * @param msg      同一句话。逐格保存时它在 {@code CommonResult.msg} 里，
     *                 批量时搬进这一格
     */
    @Schema(description = "一条被拒的格子")
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Failure {

        @Schema(description = "在请求 items 里的下标，从 0 起",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "7")
        private Integer index;

        @Schema(description = "字段键", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "building_area")
        private String fieldKey;

        @Schema(description = "错误码，与逐格保存时抛出的那一个相同",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "1042008019")
        private Integer code;

        @Schema(description = "错误说明", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "闸 A：这一格是数值，来源不能是 AI")
        private String msg;

    }

}
