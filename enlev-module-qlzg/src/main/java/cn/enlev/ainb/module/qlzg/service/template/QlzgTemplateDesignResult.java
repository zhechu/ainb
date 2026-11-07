package cn.enlev.ainb.module.qlzg.service.template;

import java.util.List;

/**
 * 模板设计器三个动作的<b>返回形状</b>
 *
 * <h3>🔴 为什么是 Service 层的 record，而不是直接返回 RespVO</h3>
 * 与本仓的 {@code QlzgCaseRecallResult} 同一条理由：Service 的返回值要能被
 * <b>测试直接断言</b>，而 RespVO 是给前端的形状（带 {@code @Schema}、带脱敏注解、
 * 字段名跟着界面文案走）。让 Service 返回 RespVO 的话，
 * 「闸 B 报了几条阻断项」这条断言就要穿过一层为界面服务的命名，
 * 而界面改一次文案，测试就得跟着改一次。
 *
 * <p>🔴 Controller 负责把这两个 record 抄成 VO，那一段抄写<b>不带任何判断</b> ——
 * 判断都在这里做完了。抄写里出现 {@code if} 就是分层错了的信号。
 *
 * @author 走进新时代
 */
public final class QlzgTemplateDesignResult {

    private QlzgTemplateDesignResult() {
    }

    /**
     * 「上传并解析」与「保存映射」两个动作的共同返回值
     *
     * <p>🔴 两者返回同一个形状是刻意的：§11.17.3 第 ② 条要的是
     * 「未映射 &gt; 0 时<b>当场</b>告诉他」，而评估师改一次绑定就是一次「当场」——
     * 保存映射之后返回的东西必须与刚上传完时一样完整，
     * 否则他改完一条只看见「保存成功」，不知道还剩几条没绑，
     * 于是要再点一次「重新解析」，而重新解析会重跑自动映射。
     *
     * @param templateId          模板编号
     * @param fileId              本次解析的那一份 docx 的文件编号
     * @param fileName            它的文件名（给人看，也供下载）
     * @param fileUrl             🔴 下载地址（已按存储类型决定是直链还是中转路由），
     *                            评估师要「下载下来在 Word 里改」，这是设计器的主路径
     * @param presigned           🔴 {@code false} = 非 S3 存储，{@code fileUrl} 是中转路由。
     *                            给它的理由与 {@link Preview#presigned()} 逐字相同：
     *                            直链会<b>过期</b>，而设计器面板是评估师一开就是一整天的页面 ——
     *                            他中午解析、下午点「下载模板」，拿到的是 S3 的一段
     *                            {@code AccessDenied} XML，而界面上什么提示都没有。
     *                            前端要按它决定是「直接 {@code window.open}」还是「先重新取一次地址」
     * @param expireSeconds       地址有效期，{@code presigned} 为 {@code false} 时无意义
     * @param suggestions         映射面板的行，按<b>文档顺序</b>
     * @param closure             闸 B ①② 的结论（🔴 不含 ③，③ 要真渲染，在预览与发布时才跑）
     * @param autoMappedRatePercent 🔴 自动映射率（百分比整数），§11.17.3 第 ① 条要的那个数。
     *                            它<b>必须由后端算</b>：前端自己数的话，
     *                            「结构件算不算一条」这个口径就会前后端各一份。
     *                            🔴 分子是「平台<b>不需要人再做决定</b>就绑对的行数」，
     *                            所以 {@code AUTO_SIMILAR} 那一档（预填了候选、但没确认）
     *                            <b>不算</b>：算进去的话这个数字会虚高，
     *                            而 D15 第 ⑤ 条验收时评估师数的是「我到底还要点几下」
     */
    public record Parse(Long templateId, Long fileId, String fileName, String fileUrl,
                        boolean presigned, int expireSeconds,
                        List<QlzgTemplateAutoMapper.Suggestion> suggestions,
                        QlzgClosureResult closure, int autoMappedRatePercent) {
    }

    /**
     * 「预览」的返回值 —— §11.17.3 第 ③ 条：<b>预览必须是真渲染</b>
     *
     * @param templateId    模板编号
     * @param fileId        渲染产物的文件编号
     * @param fileName      渲染产物的文件名
     * @param url           下载地址
     * @param presigned     🔴 {@code false} = 非 S3 存储，{@code url} 是中转路由而不是直链。
     *                      前端要按它决定「能不能直接 {@code window.open}」
     * @param expireSeconds 地址有效期，{@code presigned} 为 {@code false} 时无意义
     * @param closure       闸 B ③（渲染预演）的结论
     */
    public record Preview(Long templateId, Long fileId, String fileName, String url,
                          boolean presigned, int expireSeconds, QlzgClosureResult closure) {
    }

    /**
     * 「发布」的返回值
     *
     * @param templateId  模板编号
     * @param versionId   🔴 新版本的编号 —— 它就是 {@code qlzg_report.template_version_id}
     *                    将来要记的那个数，前端拿到它可以立刻显示「第 N 版已发布」
     * @param versionNo   新版本号（单调递增，回滚也走递增）
     * @param closure     闸 B 三道的结论。<b>发布成功时它一定 {@code passed()}</b>，
     *                    仍然返回是给前端一个「本次校验了什么」的回执。
     *                    🔴 <b>回滚返回的是 {@code QlzgClosureResult.pending()}</b>：
     *                    回滚<b>不重跑</b>闸 B（它复制的是那一版当年冻结的结论，
     *                    而「当年凭什么放行」只能由当年那份明细回答，见 §11.17.8），
     *                    于是这里没有一个「本次校验」可以回执。
     *                    前端要看那一版的结论，读版本行的
     *                    {@code placeholder_closure_status} / {@code _detail}
     * @param reserved    🔴 预留到 I30 的签章位名字（D15 第 ⑥ 条）。发布<b>不</b>因此报错，
     *                    但界面上要说一句「公章位已预留，签章功能在 I30」，
     *                    否则评估师会以为平台把他的公章位弄丢了
     */
    public record Published(Long templateId, Long versionId, Integer versionNo,
                            QlzgClosureResult closure, List<String> reserved) {
    }

    /**
     * 「给我一份 docx 的下载地址」—— 草稿行与版本行<b>共用这一个形状</b>
     *
     * <h3>🔴 为什么要有这个动作：设计器的主路径是「下载下来在 Word 里改」</h3>
     * §11.17.4 的口径是平台<b>不代改</b> docx（占位符写法错了只给建议、不自动改文件，
     * 因为代改会让评估师手里那份 Word 与库里那份不一致，而他下一次上传自己的版本
     * 会把平台的修改整个覆盖掉、且不知道覆盖掉了什么）。
     * 于是「下载 → 在 Word 里改 → 重新上传」是唯一的路，
     * 而 {@link Parse#fileUrl()} 只在<b>刚解析完那一刻</b>的返回值里有：
     * 设计器是评估师一开就是一整天的页面，他上午解析、下午才想起来要改一个符号，
     * 那时手上已经没有地址了 —— 而直链还会过期。
     * 🔴 闸 B 那三类阻断项（渲染器认不出、语法符号错、必填字段没位置）的处置动作
     *    全都是「去 Word 里改」，没有这个动作它们就是三句<b>做不到的建议</b>。
     *
     * @param templateId    模板编号
     * @param fileId        要下载的那一份文件的编号（草稿行或版本行的 {@code file_id}）
     * @param fileName      文件名
     * @param url           下载地址
     * @param presigned     🔴 {@code false} = 非 S3 存储，{@code url} 是中转路由而不是直链。
     *                      与 {@link Preview#presigned()} 逐字同义
     * @param expireSeconds 地址有效期，{@code presigned} 为 {@code false} 时无意义
     * @param frozen        🔴 {@code true} = 这一份是<b>版本行上冻结的原件</b>，
     *                      不是草稿。界面上要说清楚：改冻结件是没有意义的
     *                      （版本行不可变，改了也不会生效），要改得先复制成新模板
     */
    public record Download(Long templateId, Long fileId, String fileName, String url,
                           boolean presigned, int expireSeconds, boolean frozen) {
    }

}
