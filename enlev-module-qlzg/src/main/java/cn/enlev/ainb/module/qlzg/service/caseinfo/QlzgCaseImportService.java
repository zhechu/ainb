package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseImportConfigRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseImportExecuteRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseImportPreviewRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseImportProgressRespVO;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;

/**
 * 案例 Excel 批量导入（§11.2.3）
 *
 * <h3>🔴 「行级错误，不整批失败」是本接口的第一约束，它决定了每一个方法的形状</h3>
 * §11.2.3 原话：「200 条里错 3 条，其余 197 条照常入库」。由此推出三件事：
 * <ol>
 *   <li><b>不能整批一个事务</b>。回滚会把那 197 条一起撤掉；</li>
 *   <li><b>行级失败不抛异常</b>。它进 {@code issues[]}，其余行继续；</li>
 *   <li><b>文件级失败必须抛</b>。表头缺列、文件读不出来、一条数据行都没有 ——
 *       这三种情况下「其余行照常入库」这句话没有对象。</li>
 * </ol>
 *
 * <p>⚠️ 第 2、3 条的分界是<b>实现纪律</b>，不是风格偏好：把文件级错误塞进某一行的
 * {@code issues[]} 里，前端会渲染成「第 2 行：缺少必需列『成交日期』」，
 * 而用户会去改第 2 行 —— 实际要改的是表头。
 *
 * <h3>🔴 为什么是五个方法而不是一个「导入」</h3>
 * 导入向导有三屏，每一屏要的东西不一样，而它们<b>不能</b>合成一次调用：
 * <ul>
 *   <li>{@link #getImportConfig} —— 第一屏：列清单、可选的案例库类型 / 数据来源 / 佐证类型，
 *       以及那段<b>必须</b>出现在第一屏的告知（整批共用一份来源说明文件、一律未核实）。
 *       前端不写死这些，否则「后端加了一列、前端下拉里没有」这件事没人会发现；</li>
 *   <li>{@link #writeTemplate} —— 第一屏那个「下载导入模板」按钮。
 *       🔴 它与 {@link #preview} / {@link #execute} 必须同一个提交：
 *       三个出口共用 {@code QlzgCaseImportColumn} 这一份列清单，
 *       而模板是用户手上那份文件的<b>来源</b> —— 模板里的表头与解析侧匹配的表头一旦漂了，
 *       表现是「用官方模板填的文件一列都识别不出来」；</li>
 *   <li>{@link #preview} —— 第二屏：解析 + 校验，<b>一个字都不写库</b>。
 *       没有它，用户要等到点「开始导入」之后才知道自己的文件里哪几行有问题，
 *       而那时 197 条已经进库了；</li>
 *   <li>{@link #execute} —— 第三屏：真正入库。≤ {@link #ASYNC_THRESHOLD} 行同步返回结果，
 *       超过则返回一个任务编号让前端轮询；</li>
 *   <li>{@link #getImportProgress} —— 轮询。🔴 用轮询不用 SSE，是 §9.2 的明确要求。</li>
 * </ul>
 *
 * <h3>🔴 台账导出<b>不在</b>这个接口上</h3>
 * {@code GET /qlzg/case/export-excel} 由 {@code QlzgCaseController} 自己装配，
 * 因为它要复用那个类里的 {@code toRespVOList}（详情、分页、导出共用的<b>唯一</b>一处装配）。
 * 放到这里就意味着再写一份装配 —— 而两份装配一定会漂，漂移的表现是
 * 「台账列表里这条案例的佐证类型显示为『合同』，导出的 Excel 里同一格是空的」，
 * 两处代码各自看着都是对的。列清单仍然是同一份
 * （{@code QlzgCaseImportColumn}），所以「导出的列 = 导入的列」这件事没有松掉。
 *
 * @author 走进新时代
 */
public interface QlzgCaseImportService {

    /**
     * 单次导入的数据行上限
     *
     * <p>🔴 与 {@code QlzgExtColumnExporter.MAX_EXPORT_ROWS} 取同一个数，但<b>不是</b>同一个约束：
     * 那个是「导出时最多写多少行」，这个是「解析时最多在内存里放多少行」。
     * 数值相同是巧合（都落在「一次请求别打爆堆」这个量级上），
     * 所以两处各自定义、互不引用 —— 引用起来的话，改一个会静默改掉另一个，
     * 而它们的合理取值区间并不重合（导出可以流式写、导入不行）。
     */
    int MAX_IMPORT_ROWS = 20000;

    /**
     * 预检时最多解析多少行
     *
     * <p>🔴 比 {@link #MAX_IMPORT_ROWS} 小两个数量级是刻意的：预检的结果要<b>整个</b>
     * 塞进一个 HTTP 响应里（每行都带自己的 {@code issues}），
     * 20000 行的预检响应是几十 MB 的 JSON，浏览器渲染不动。
     * 500 行足以让人看清「这份文件的表头对不对、格式对不对」——
     * 而预检要回答的正是这两个问题，不是「这 20000 行里有几行错」。
     *
     * <p>⚠️ 所以预检的 {@code rowsTruncated = true} <b>不是</b>错误：
     * 它说的是「后面的行没看，但前 500 行的口径与后面是一样的」。
     */
    int MAX_PREVIEW_ROWS = 500;

    /** 单个文件的体量上限（MB） */
    int MAX_IMPORT_FILE_SIZE_MB = 10;

    /**
     * 超过这个行数就走异步（{@code qlzg_task}，前端轮询）
     *
     * <p>§11.2.3 写的是「> 50 行走 qlzg_task」。
     *
     * <p>🔴 判据是<b>行数</b>不是字节数：一个 500 KB 的 xlsx 能装 20000 行稀疏数据，
     * 一个 8 MB 的也可能只有 200 行（备注列写满了）。按字节数判的话，
     * 前者会走同步路径 —— 在 HTTP 请求线程里插 20000 行，网关早就超时了，
     * 而库里的行还在继续插。
     */
    int ASYNC_THRESHOLD = 50;

    /**
     * 探测「要不要走异步」时读多少行
     *
     * <p>🔴 必须是 {@link #ASYNC_THRESHOLD} + 1，不能是 {@link #ASYNC_THRESHOLD}：
     * {@code ImportSheetReader} 的 {@code stopped} 只在「收满之后又读到一行<b>非空</b>数据」时
     * 才置位，所以一个正好 51 行的文件读满 51 行时 {@code stopped} 仍是 {@code false}。
     * 多读一行才能把「正好 50 行」与「51 行及以上」分开。
     *
     * <p>⚠️ 由此，调用方的判据必须是<b>两个条件一起看</b>：
     * {@code truncated || rows.size() > ASYNC_THRESHOLD}。只看其中一个都会静默丢数据，
     * 完整的两个方向写在 {@code QlzgCaseImportParser#probe} 的注释里。
     */
    int PROBE_ROWS = ASYNC_THRESHOLD + 1;

    /**
     * 明细（{@code issues}）最多存多少条
     *
     * <p>🔴 计数<b>不受它影响</b>：{@code failedCount} / {@code warningCount} 永远是全量，
     * 被截断的只是明细清单（{@code issuesTruncated = true} 说明这件事）。
     *
     * <p>⚠️ 取 2000 是两头权衡的结果：
     * <ul>
     *   <li>不设上限的话，一份 20000 行、每行三列硬过滤都留空的文件会产出 60000 条明细，
     *       约 15 MB —— 而这 15 MB 要<b>写进</b> {@code qlzg_task.result_json} 一个 JSON 列，
     *       再由轮询接口读回来；</li>
     *   <li>取 200 的话错误报告 Excel 里只有 200 行标红，
     *       用户改完这 200 行再导一次，又拿到下一批 200 行 ——
     *       那不是「行级错误」，那是把一次导入拆成三十次。</li>
     * </ul>
     * 2000 条约 500 KB：轮询期间 {@code result} 是 {@code null}（只有终态才写），
     * 所以这 500 KB 实际只被读一到两次。
     */
    int ISSUE_LIMIT = 2000;

    /**
     * 每多少行写一次进度与心跳
     *
     * <p>🔴 分块的真正理由是<b>指纹只能在建好 DO 之后算</b>：
     * {@code QlzgCaseFingerprint.of} 收的是一个 {@code QlzgCaseDO}，
     * 它读的是四个<b>归一化之后</b>的值（见 {@code QlzgCaseServiceImpl#buildRow} 末尾那句注释）。
     * 于是「建 DO → 算指纹 → 查重」这三步必须一起做完才能插，
     * 而一次性对 20000 行做完就是把 20000 个 DO 全留在堆上（20–40 MB）。
     *
     * <p>取 500 与 {@code QlzgCaseMapper.FINGERPRINT_IN_CHUNK} 相同，
     * 所以一块正好是一条 SQL（那一侧内部也会分块，但用不到第二次）。
     * 一份 20000 行的文件约 40 次进度更新，轮询侧看着是平滑的。
     */
    int INSERT_CHUNK = 500;

    /**
     * 心跳超过这个时长没更新，就判这个 worker 失联
     *
     * <p>🔴 比 {@code QlzgMaterialExtractService.STALE_AFTER}（30 分钟）短得多，
     * 因为两者的「一次心跳之间在干什么」完全不同：抽取那边是 Tika 解析一份 50 MB 的 PDF，
     * 中间<b>没有</b>心跳点；导入这边每 {@link #INSERT_CHUNK} 行就打一次，
     * 一块是 500 次单行 INSERT + 一条 IN 查询，正常几秒就完。
     *
     * <p>⚠️ 2 分钟仍然留了很大的余量：它要盖住的是「一块正好赶上一次数据库慢查询 / GC 停顿」。
     * 定得太短的后果比太长严重得多 —— 判死一个还活着的 worker，
     * 于是同一批行被两个线程同时插，而 {@code uk_tenant_fingerprint} 会让后到的那一批
     * 全部撞唯一键（会被算成「跳过」，所以不脏数据，但计数会莫名其妙）。
     */
    Duration IMPORT_STALE_AFTER = Duration.ofMinutes(2);

    /**
     * 一次导入的全部入参
     *
     * @param file           数据文件（.xlsx）
     * @param caseKind       案例库类型。🔴 <b>不在文件里</b>，是批次参数：
     *                       整批 200 条写同一个 {@code case_kind}，
     *                       而它是召回的硬前提（写错一个字母，这批案例照样入库、
     *                       台账里照样看得见，而任何项目都召回不到它们）
     * @param sourceId       整批共用的数据来源
     * @param evidenceFileId 整批共用的「来源说明文件」
     * @param evidenceKind   那份来源说明文件的佐证类型
     * @param importToken    🔴 前端在<b>选中文件的那一刻</b>生成的一个 UUID，
     *                       在「预检 → 开始导入」两步里保持不变。
     *                       <p>为什么必须由前端给、不能服务端按内容算：
     *                       与报告生成不同，<b>重新导入同一份文件是一个合法动作，
     *                       而且结果合法地不一样</b>（第二次全部被标成「跳过」）。
     *                       纯内容派生的幂等键会把第一次那个 SUCCESS 任务原样返回，
     *                       用户看到「成功 0 条、跳过 200 条」会以为什么都没发生。
     *                       <p>⚠️ 文件摘要<b>也在</b>幂等键里，所以前端就算把令牌
     *                       写成「整个页面会话共用一个」，换一份文件仍然会得到一个新任务。
     *                       <p>🔴 令牌按<b>每次尝试</b>生成而不是按每次请求生成，
     *                       这件事前端做错的话不会有任何报错：双击「开始导入」
     *                       会建出两个任务行，但指纹查重 + {@code uk_tenant_fingerprint}
     *                       保证<b>不会有重复案例</b>，代价只是两行任务与一份看不懂的计数。
     */
    // 🔴 刻意不挂 jakarta 校验注解：这个记录不是 @RequestBody，没有任何一处会去验它，
    //    挂上去只是让读代码的人以为「必填」已经被框架守住了。
    //    六个字段的必填与合法性由 execute 显式判，各自落一个具体的错误码
    record ImportRequest(MultipartFile file,
                         String caseKind,
                         Long sourceId,
                         Long evidenceFileId,
                         String evidenceKind,
                         String importToken) {
    }

    /**
     * 导入向导第一屏要的全部东西（列清单、可选项、上限、那段必须出现的告知）
     *
     * <p>🔴 前端<b>不写死</b>这里的任何一项。写死的话「后端加了一列」与
     * 「后端把某个佐证类型停用了」都不会在前端表现出来，
     * 而用户拿到的模板与他看到的说明是两份东西。
     */
    QlzgCaseImportConfigRespVO getImportConfig();

    /**
     * 把导入模板写进响应（§11.2.3「模板下载」）
     *
     * <p>🔴 {@code caseKind} 在这里只做两件事：校验它在本机构可见的品类里出现过、
     * 以及给文件名取个能认出来的标签。它<b>不</b>改变列集合 ——
     * 「按品类动态生成表头」这件事<b>刻意不做</b>，完整的结构理由写在
     * {@code QlzgCaseImportColumn} 的类注释里（{@code case_kind → 品类}不是一个函数，
     * 住宅抵押与住宅转让共用一个案例库类型，按品类的权重反推列会得到两份互相冲突的答案）。
     *
     * <p>⚠️ 但校验<b>不能</b>省：不校验的话 {@code ?caseKind=XXX} 会生成一个
     * 文件名叫「案例导入模板-XXX.xlsx」的模板，用户照着填完 200 条，
     * 到 {@link #execute} 才被 {@code CASE_IMPORT_CASE_KIND_UNKNOWN} 拒掉 ——
     * 那时他已经填完了。
     *
     * @param response 响应
     * @param caseKind 案例库类型，必填
     * @throws java.io.IOException                                     写响应失败
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         {@code CASE_IMPORT_CASE_KIND_UNKNOWN}
     */
    void writeTemplate(HttpServletResponse response, String caseKind) throws IOException;

    /**
     * 预检：解析 + 三层校验，<b>一个字都不写库</b>
     *
     * <p>🔴 三层与 {@link #execute} 走的是<b>同一份代码</b>（{@code QlzgCaseImportParser}
     * → {@code jakarta.validation.Validator} → {@code QlzgCaseService#buildImportRow}），
     * 所以预检说「这一行没问题」而执行时失败，只可能来自后两层
     * （查重、插入）—— 那两层要读库，预检刻意不读。
     *
     * @param file     数据文件
     * @param caseKind 案例库类型，<b>可空</b>。给了它就按真实口径跑注解校验；
     *                 没给的话 {@code caseKind} 那一条约束会被跳过 ——
     *                 它是批次参数、不在文件里，不跳过就会对每一行都报同一句话
     * @return 预检结果，最多 {@link #MAX_PREVIEW_ROWS} 行明细
     */
    QlzgCaseImportPreviewRespVO preview(MultipartFile file, String caseKind);

    /**
     * 真正入库
     *
     * <p>🔴 ≤ {@link #ASYNC_THRESHOLD} 行时在<b>请求线程里</b>跑完并把结果带回来；
     * 超过则建一个 {@code qlzg_task}（{@code type = IMPORT_CASE}）、把<b>文件字节</b>
     * 交给 {@code qlzgImportExecutor}，立刻返回任务编号让前端轮询。
     *
     * <p>⚠️ 交给 worker 的是字节而不是解析好的行，两个理由（都写在
     * {@code QlzgCaseImportParser#parse(byte[], int)} 的注释里）：
     * 解析后的行在堆上是源文件的十几倍，而队列容量会把那个倍数再乘一遍；
     * 且 {@code MultipartFile} 在请求结束之后就<b>失效</b>了（容器删临时文件），
     * 异步线程去读会得到一个 {@code FileNotFoundException} —— 而那是在 200 已经返回之后。
     *
     * @return {@code async = false} 时 {@code result} 直接就是结果；
     *         {@code async = true} 时 {@code result} 为 {@code null}，
     *         要用 {@code taskId} 去 {@link #getImportProgress} 拿
     */
    QlzgCaseImportExecuteRespVO execute(ImportRequest request);

    /**
     * 轮询一个导入任务的进度
     *
     * <p>🔴 顺带做<b>惰性失联回收</b>：任务处于 {@code RUNNING} 而心跳停在
     * {@link #IMPORT_STALE_AFTER} 之前，就把它判成 {@code FAILED} 并落库。
     * I6 的 reaper 落地之前，这是唯一的恢复路径；
     * 而没有它的话，一次实例重启会让前端<b>永远</b>转圈（那个任务再也没有人会去收尾）。
     *
     * <p>⚠️ 回收用的是带 {@code worker_id} 与 {@code status} 的 CAS 更新，
     * 所以「回收的同时那个 worker 其实还活着并且跑完了」不会把 SUCCESS 覆盖成 FAILED ——
     * 反过来（活着的 worker 收尾时）也一样，它的 {@code finishTask} 同样带 CAS。
     *
     * @param taskId 任务编号
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         {@code TASK_NOT_EXISTS} / {@code CASE_IMPORT_TASK_TYPE_MISMATCH}
     */
    QlzgCaseImportProgressRespVO getImportProgress(Long taskId);

}
