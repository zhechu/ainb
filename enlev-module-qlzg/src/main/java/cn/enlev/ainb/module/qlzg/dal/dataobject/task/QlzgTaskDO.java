package cn.enlev.ainb.module.qlzg.dal.dataobject.task;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgTaskInterruptStateEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgTaskStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgTaskTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWorkModeEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 作业任务 DO —— {@code qlzg_task}（含批量分片）
 *
 * <h3>🔴 {@link #status} 与 {@link #interruptState} 是<b>两列不是一列</b></h3>
 * {@code status} 说「任务跑到哪了」（执行者的事实），
 * {@code interruptState} 说「用户想让它停」（请求者的意图）。
 * 合成一列的代价是丢信息：{@code RUNNING + REQUESTED}（正在跑、已被要求停）
 * 与 {@code INTERRUPTED}（已经停了）在单列模型里无法区分，
 * 而前者<b>还在计费</b>、后者不会。
 *
 * <h3>🔴 进度是<b>轮询</b>的，不是 SSE</h3>
 * 无人值守批量场景下客户端会断开重连，而 SSE 重连在本项目是<b>刻意禁用</b>的
 * （Web 端 {@code resumeRoute.ts} 的 {@code executionResumeHint} 注释里写着这条纪律：
 * {@code fetchEventSource} 的 onerror 必须抛异常，否则自动无限重连 ⟹ 反复提交反复计费，§1.5 坑③）。
 * 所以批量进度只能轮询本表 —— {@link #progress} 与 {@link #heartbeatAt} 就是为轮询存在的。
 *
 * <h3>🔴 批量分片不新建 {@code qlzg_batch_job} 表</h3>
 * {@link #parentId} 自引用即可（§1.5 的分片模型）。
 * 新建一张表要同时维护两套状态机、两套 reaper、两套进度聚合，
 * 而两套状态机之间的不一致<b>没有</b>任何一种报错形式。
 *
 * <h3>🔴 没有 {@code extJson} 字段</h3>
 * 本表不在 {@code ext_json} 的五张表清单里（脚本 03 头部约定 4）。
 * 任务是执行记录，不是业务主数据，机构自定义属性挂在项目 / 标的 / 资料上。
 *
 * <h3>🔴 {@link #errorMsg} 与 {@link #resultJson} 是两列，各管一件事</h3>
 * {@code errorMsg} 是<b>一句话</b>，回答「整件任务为什么没跑完」；
 * {@code resultJson} 是<b>结构化明细</b>，回答「这批里哪几行不行、为什么」。
 * 拿前者装后者只有两种写法，两种都错：截断（用户看到的错到某一行就没了，
 * 而<b>没有任何一处</b>说后面还有）或只写条数（系统本来已经算出了列名与原因，只是没地方放）。
 * 而 §11.2.3 明写行级错误要能「带行号 + 列名 + 原因回传」并渲染成可下载的错误报告。
 *
 * <p>⚠️ 同步路径（≤ 50 行）不需要 {@code resultJson}：明细直接在 HTTP 响应体里返回。
 * 但异步路径的响应体与请求体之间隔着一次轮询，明细必须有地方<b>存下来</b>——
 * 否则「超过 50 行之后突然看不到错误明细」，而这件事不会报错。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_task", autoResultMap = true)
@KeySequence("qlzg_task_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgTaskDO extends TenantBaseDO {

    private Long id;

    /**
     * 任务编号
     *
     * <p>🔴 服务端发号，不接受前端传入。理由同 {@code qlzg_material.uploadBatchNo}：
     * 凡是「用来证明某件事发生过几次」的编号，都不能由客户端指定。
     */
    private String taskNo;

    /**
     * 所属项目
     *
     * <p>可空：{@link QlzgTaskTypeEnum#REINDEX} 这类平台级任务不挂在某个项目下。
     */
    private Long projectId;

    /**
     * 任务类型，枚举 {@link QlzgTaskTypeEnum}
     */
    private String type;

    /**
     * 🔴 批量子任务指向父任务
     */
    private Long parentId;

    /**
     * 标的编号，<b>分片键</b>
     */
    private Long subjectId;

    /**
     * 🔴 作业档位，取值为 {@link QlzgWorkModeEnum} 的三档之一（§9.2）
     *
     * <p>🔴 与 {@code qlzg_report.mode} 是<b>同一套取值</b>，权威在那个枚举上 ——
     * 本类原先另写了三个 {@code MODE_M*} 字符串常量，I4 起删掉，
     * 否则「任务记的档位」与「报告记的档位」是两份字面量，
     * 而 D2 的验收 SQL 正是 {@code mode = 'M0' AND token_cost = 0}。
     *
     * <p>🔴 退化形态开关的落点：M0 档的任务<b>一个 AI token 都不许消耗</b>，
     * 所以 {@link #tokenQuota} 在 M0 下应为 0 而不是 NULL ——
     * NULL 是「没设上限」，0 是「上限就是 0」，两者在熔断判定里含义相反。
     */
    private String mode;

    /**
     * 任务状态，枚举 {@link QlzgTaskStatusEnum}
     */
    private String status;

    /**
     * 进度 0–100，供前端轮询
     */
    private Integer progress;

    /**
     * 🔴 发起端：{@code web} / {@code app} / {@code desktop}（§9.6）
     */
    private String clientType;

    /**
     * 🔴 无人值守续跑令牌（§1.8 ④）
     *
     * <p>批处理跑到一半进程被杀，重启用这个令牌接着跑而不是从头再来 ——
     * 从头再来会<b>再计一次费</b>。
     */
    private String resumeToken;

    /**
     * 批量并发度，默认 3（§1.5）
     *
     * <p>🔴 <b>本列目前只写不读</b>：两个派发点（{@code QlzgMaterialExtractServiceImpl#ensureTask}、
     * {@code QlzgCaseImportServiceImpl#ensureTask}，两者都是各自文件里唯一一处 {@code setConcurrency}）
     * 都固定写 1，全仓没有任何一处 {@code getConcurrency()}。
     * 它是「这一趟是按什么并发度派发的」的<b>事后描述</b>，不是吞吐旋钮 ——
     * 改它不会让导入变快，别拿它调性能。
     *
     * <p>⚠️ 真正的并发度由<b>专用池</b>决定，不在这里也不在 yaml：
     * 抽取走 {@code qlzgExtractExecutor}（core 2 / max 4 / 队列 200 / AbortPolicy），
     * 案例导入走 {@code qlzgImportExecutor}（core = max = 2 / 队列 10 / AbortPolicy），
     * 两者都是直接 {@code executor.execute(...)} 注入使用、<b>不经 {@code @Async}</b>。
     * 顺带一句：{@code spring.task.execution.*} 在本仓是<b>完全失效</b>的（没有任何人读它），
     * 而 {@code @Async} 的默认池是 {@code EnlevAsyncAutoConfiguration#taskExecutor()}，
     * <b>不是</b> {@code BpmFlowableConfiguration} 那个 {@code applicationTaskExecutor}。
     */
    private Integer concurrency;

    /**
     * 🔴 本次任务的 token 预算上限，派发前查 {@code infra_resource_quota} 校验
     *
     * <p>🔴 与租户配额是两层：本列触发的是 {@code METERING_CAP_EXCEEDED}（单份报告熔断），
     * 配额触发的是 {@code QUOTA_EXCEEDED}（机构配额用尽）。
     * 两个错误码<b>不能混</b>：触发点、处置方式、能否续跑全都不同，客户端必须能按码分流。
     */
    private Long tokenQuota;

    /**
     * 已用 token（从 {@code agent_usage_log} 汇总回填）
     */
    private Long tokenUsed;

    /**
     * 失败原因
     *
     * <p>🔴 <b>不要</b>拿它当「这份资料为什么没有正文」的展示来源 ——
     * 那是 {@code qlzg_material.extract_error}。任务行会被 reaper 清理、会因重试产生多行。
     */
    private String errorMsg;

    /**
     * 结果明细，JSON。与 {@link #errorMsg} 的分工见类注释
     *
     * <p>🔴 用 {@code Map<String, Object>} 而不是某个具体的结果 VO：
     * 这一列的<b>形状随 {@link #type} 变</b>——案例导入装的是
     * {@code QlzgCaseImportResultVO}（{@code total / processedCount / insertedCount /
     * skippedCount / failedCount / warningCount / issuesTruncated / issueLimit / issues[]}），
     * 将来的批量分片装的是别的东西。声明成具体类型等于把通用的任务表钉死在某一条业务线上，
     * 而 {@code QlzgCategoryDO} 那五个 schema 列用 {@code String} 存原文是同一个理由的另一次出现
     * （内容不归本表所有）。
     *
     * <p>🔴 读写两端各自与一个<b>类型化</b>的 VO 转换，转换靠 JSON 往返而不是手拼键名：
     * 手拼 {@code map.put("failedCount", …)} 会让键名成为字段名的<b>第二份拷贝</b>，
     * 而改字段名时那份拷贝不跟着动 —— 表现是轮询回来那一位恒为 {@code null}，
     * 前端把「失败了 3 条」显示成「失败了 0 条」，而任务状态是 {@code SUCCESS}，
     * 于是整件事看起来完全正常。往返一次的成本是一次轮询一次序列化，可以忽略。
     *
     * <p>⚠️ {@code issues} 有上限（{@code QlzgCaseImportService.ISSUE_LIMIT}）
     * 且 {@code issuesTruncated} 必须如实置位。
     * 明细本身也要设上限（一份 2 万行的文件全错就是 2 万条明细，塞进一列 json 会撑爆行），
     * 而设了上限就必须说清楚截断了 —— 与 {@code QlzgExtColumnExporter.MAX_EXPORT_ROWS}
     * 配 {@code X-Export-Truncated} 是同一条纪律的两个出口。
     * 计数（{@code failedCount} 等）是<b>全量</b>的，不受那个上限影响。
     *
     * <p>🔴 {@code @TableName} 上必须带 {@code autoResultMap = true}，否则
     * {@code @TableField(typeHandler = …)} 在<b>查询</b>方向上不生效 ——
     * MyBatis-Plus 只有走它自动生成的 resultMap 时才会应用 typeHandler。
     * 少了这一位的表现是：写进去是对的（insert / update 走的是另一条路径），
     * 读回来 {@code resultJson} 恒为 {@code null}，于是轮询接口永远报「结果还没有」，
     * 而任务状态已经是 {@code SUCCESS} —— 前端按状态判定已完成、按结果判定还没好，转圈不停。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> resultJson;

    /**
     * 🔴 已重试次数，上限默认 2，超过标 {@link QlzgTaskStatusEnum#FAILED}，不无限重试（§11.13.3）
     *
     * <p>无限重试 + 每次重试都计费 = 一个能把机构配额烧穿的循环。
     */
    private Integer retryCount;

    /**
     * 🔴 抢占该分片的实例标识，DB CAS 用（§11.13.2 #1）
     *
     * <p>多实例部署时靠 {@code UPDATE ... SET worker_id = ? WHERE id = ? AND worker_id IS NULL}
     * 抢占，不用分布式锁：锁会过期，而过期的锁 + 还在跑的任务 = 两个实例同时写一份报告。
     */
    private String workerId;

    /**
     * 🔴 {@code sha256(batch_id ‖ subject_id ‖ template_id ‖ param_snapshot_id)}，唯一索引
     *
     * <p>重复派发直接返回已有任务（§11.13.2 #3）。
     * 🔴 用户双击「开始生成」不该产生两份报告、更不该计两次费 ——
     * 而前端禁用按钮<b>不是</b>控制，网络重试、代理重发、用户开两个标签页都绕得过它。
     */
    private String idempotencyKey;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    /**
     * 🔴 中断意图，取值为 {@link QlzgTaskInterruptStateEnum} 的五档之一（§11.18.3）。
     * 与 {@link #status} 是两列，理由见类注释
     */
    private String interruptState;

    /**
     * 谁按的停止（权限点 {@code qlzg:task:interrupt}，§11.18.7）
     *
     * <p>🔴 三列（谁 / 什么时候 / 为什么）一起构成留痕。
     * 只记「任务被中断了」不足以回答监管的追问：
     * 「这份报告为什么少了一个标的」——「有人按了停止」不是答案，「谁按的、为什么」才是。
     */
    private Long interruptRequestedBy;

    private LocalDateTime interruptRequestedAt;

    private String interruptReason;

    /**
     * 🔴 分片心跳
     *
     * <p>🔴 <b>reaper 的判据是 {@link #workerId} + 本列，不是 {@code updateTime}</b>
     * （§11.18.4，测试 #26）：{@code updateTime} 会被任何一次无关的字段更新刷新，
     * 用它判活会把<b>正在跑</b>的分片误判成死的，然后 reaper 把它抢过来重跑 ——
     * 两个实例同时写同一份报告。
     */
    private LocalDateTime heartbeatAt;

    /**
     * 中断后临时区还没清干净的标记，由 Quartz job 兜底扫（§11.18.5）
     *
     * <p>🔴 中断是<b>异步</b>的（执行者要跑完当前分片才停），
     * 所以「已经停了」和「临时文件已经清了」是两个时刻。
     * 中间那段如果没人管，对象存储里就留下一批永远不被引用、永远计着存储费的字节。
     */
    private Boolean cleanupPending;

}
