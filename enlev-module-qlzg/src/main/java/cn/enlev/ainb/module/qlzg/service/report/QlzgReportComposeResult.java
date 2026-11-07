package cn.enlev.ainb.module.qlzg.service.report;

import java.util.List;

/**
 * 成文（M0）与下载成稿这两个动作的返回形状
 *
 * <h3>🔴 为什么成文<b>不</b>抛「还有占位符没填」</h3>
 * 未填的格子在渲染产物里是一个看得见的 {@code 【缺值】field_key}（见
 * {@link QlzgReportRenderModel#MARK_MISSING}），而它<b>只有成文之后才存在</b>。
 * 若成文在「有缺值」时就抛，评估师永远看不到那份 Word，
 * 于是「哪几格缺、缺在正文的哪个位置」只能靠字段清单去猜 ——
 * 而 {@code 【缺值】} 这个标记当初被发明出来，正是为了替代这种猜。
 * <p>所以这里的口径是：<b>成文照做、把缺几处如实报回来</b>，
 * 拦下出稿的是定稿（I4-e）那一步的 {@code REPORT_PLACEHOLDER_REMAINING}。
 * 🔴 这不是「先放过去、后面再拦」的松弛：{@link Composed#placeholderRemaining()}
 * 与 {@link WordFile#placeholderRemaining()} 两处都带着这个数，
 * 前端在成文成功的那一条提示里就要说出来。
 *
 * <h3>🔴 {@link Composed#reserved()} 是 D15⑥ 的兑现点</h3>
 * 模板声明了公章位 / 签名位而成文<b>刻意不给数据</b>（签章在 I30），
 * 渲染产物上那两处是留白。不吭声的话，评估师下载下来发现公章没了，
 * 会认为是平台把他的模板弄坏了 —— 所以要带回来一句话让界面说清楚。
 *
 * @author 走进新时代
 */
public final class QlzgReportComposeResult {

    private QlzgReportComposeResult() {
    }

    /**
     * 一次成文的结果
     *
     * @param reportId             报告编号
     * @param reportNo             报告号（印在纸上的那一个）
     * @param wordFileId           新产出的 docx 在 {@code infra_file} 里的编号
     * @param fileName             下载时的文件名
     * @param url                  读取地址
     * @param presigned            🔴 {@code false} = 非 S3 存储，{@code url} 是中转路由而不是直链
     * @param expireSeconds        直链的有效秒数；中转路由时为 {@code null}（它不过期）
     * @param placeholderRemaining 出稿期闸 B 数出来的残留占位符个数，{@code > 0} 时定稿会被拦
     * @param missing              取不到值的模型键（渲染成 {@code 【缺值】} 或 {@code 【未映射】}）
     * @param reserved             模板里声明了、而 I30 之前刻意不给数据的键（三个签章位）
     * @param replacedFileId       被本次成文替换掉的那一份 docx 的编号，可空
     */
    public record Composed(Long reportId, String reportNo, Long wordFileId, String fileName,
                           String url, Boolean presigned, Integer expireSeconds,
                           Integer placeholderRemaining, List<String> missing,
                           List<String> reserved, Long replacedFileId) {
    }

    /**
     * 已成稿的 docx 的读取地址
     *
     * @param finalized            🔴 这份报告是否已定稿。{@code false} 时下载到的是一份<b>草稿</b>，
     *                             界面上必须说出来 —— 草稿与定稿在纸面上长得一样，
     *                             而「把草稿当定稿交出去」是执业事故
     * @param placeholderRemaining 同上，草稿期这个数可能 {@code > 0}
     */
    public record WordFile(Long reportId, String reportNo, Long wordFileId, String fileName,
                           Long fileSize, String url, Boolean presigned, Integer expireSeconds,
                           Boolean finalized, Integer placeholderRemaining) {
    }

}
