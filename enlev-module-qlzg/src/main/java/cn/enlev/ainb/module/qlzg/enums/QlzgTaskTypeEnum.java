package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 任务类型：{@code qlzg_task.type}
 *
 * <h3>🔴 I1 只用到 {@link #EXTRACT}，其余取值先把号占住</h3>
 * 增量脚本 10 补的正是这一条：03 的 COMMENT 列了 8 种类型却漏了 {@code EXTRACT}，
 * 而 §13.7.4 第 2 条明写「抽取走异步任务（{@code qlzg_task} type={@code EXTRACT}）」。
 *
 * <h3>🔴 项目进度与任务进度不能共用一张表</h3>
 * §0.5 判断 8：项目进度是<b>业务阶段</b>（立项 → 资料 → 查勘 → 测算 → 成稿 …），
 * 是已有事实的只读投影（{@code qlzg_progress_stage}，I32）；
 * 本表是<b>执行分片</b>。批量出 300 份报告时会产生 1 个 {@link #BATCH_GENERATE} 父行
 * + 300 个 {@link #BATCH_SHARD} 子行，若两者共表，项目进度条会被 300 个分片推着乱跳。
 *
 * <h3>🔴 轮询而非 SSE</h3>
 * 无人值守批量场景下客户端会断开重连，而 SSE 重连在本项目是<b>刻意禁用</b>的
 * （Web 端 {@code resumeRoute.ts} 的 {@code executionResumeHint} 注释：onerror 必须抛异常，
 * 否则自动无限重连 ⟹ 反复提交反复计费，§1.5 坑③）。
 * 所以进度<b>只能轮询本表</b>，别在这里加推送通道。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgTaskTypeEnum {

    /** 🔴 资料正文抽取（§13.7.4，I1）。一个资料行一个任务，失败可重试 */
    EXTRACT("EXTRACT", "资料正文抽取"),

    /** 单份报告生成 */
    SINGLE_GENERATE("SINGLE_GENERATE", "单份生成"),

    /** 批量生成的父任务（§1.5 的分片模型，刻意不新建 qlzg_batch_job 表） */
    BATCH_GENERATE("BATCH_GENERATE", "批量生成（父）"),

    /** 批量生成的子任务，{@code parent_id} 指向父行，{@code subject_id} 是分片键 */
    BATCH_SHARD("BATCH_SHARD", "批量生成（分片）"),

    /** 案例 Excel 批量导入（> 50 行走异步，§11.2.3） */
    IMPORT_CASE("IMPORT_CASE", "案例导入"),

    /** 归档（{@code archive} 模块，I31） */
    ARCHIVE("ARCHIVE", "归档"),

    /** 导出（Word / Excel / 附件汇编） */
    EXPORT("EXPORT", "导出"),

    /** 精度回填待办（M1/M2 的人工反馈闭环） */
    FEEDBACK("FEEDBACK", "精度回填"),

    /** 🔴 标的属性投影重建。改了 {@code qlzg_category.param_schema} 的 {@code indexed} 之后要跑 */
    REINDEX("REINDEX", "标的投影重建"),
    ;

    private final String type;
    private final String description;

    public static QlzgTaskTypeEnum of(String type) {
        for (QlzgTaskTypeEnum item : values()) {
            if (item.type.equals(type)) {
                return item;
            }
        }
        return null;
    }

}
