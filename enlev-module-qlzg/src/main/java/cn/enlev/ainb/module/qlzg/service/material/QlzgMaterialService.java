package cn.enlev.ainb.module.qlzg.service.material;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialBatchRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialCheckDigestReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialCheckDigestRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialClassifyReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialConfirmReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialConfirmRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialMissingRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialParagraphRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialPrepareReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialPrepareRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialReadUrlRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialTextRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialUpdateExtReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import jakarta.validation.Valid;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 评估资料 Service —— 上传、秒传、批次、归类、缺件、抽取、读取
 *
 * <h3>🔴 「整包上传」与「分批上传」是同一条路径，不是两个接口</h3>
 * 三轮要求 2 / §11.1.1：整包上传只是分批上传的<b>一个特例</b> ——
 * 第一批就把全部文件传完而已。做成两个入口（一个「整包」、一个「单个」）的话，
 * 评估师会<b>攒到资料齐了才上传</b>，那是一次性的 150 MB 等待；
 * 而 §13.7.4 那条「让评估师先干活」的纪律只对第一批生效就足够了 ——
 * 他先传查勘照片（3 MB）就能开始录案例、填参数，第二天再补产权证（80 MB）。
 *
 * <p>🔴 也因此前端只有<b>一个拖拽区</b>：拖一个文件是它，拖一个文件夹也是它
 * （{@code webkitdirectory} 是 {@code LocalBridge/directory-scan} 的 Web 降级版）。
 *
 * <h3>🔴 计量与业务在同一个事务里（§11.14.1 纪律 ①）</h3>
 * {@link #confirmUpload} 里那条 {@code FileUsageApi#createFileUsageLog} 调用
 * <b>不</b>开新事务、<b>不</b>被 try-catch 包住。计量写失败就让整笔确认一起回滚 ——
 * 「资料收进来了、账上没这一笔」是<b>永久免费且无痕</b>的，
 * 而「确认失败了、用户重试一次」只是多一次点击。
 *
 * <h3>⚠️ 抽取是异步的，本接口只负责把任务落库并踢一脚</h3>
 * 见 {@code QlzgMaterialExtractService}。
 *
 * @author 走进新时代
 */
public interface QlzgMaterialService {

    // ==================== 上传：prepare → 直传 → confirm ====================

    /**
     * 🔴 一次拖拽调用一次：查重（秒传）+ 签发直传地址 + <b>服务端发批次号</b>
     *
     * <p>批次号由 Redis 原子预留（{@code QlzgMaterialUploadRedisDAO#reserveUploadBatchSeq}），
     * 库里已落库的最大序号只当<b>地板</b>用。
     * 🔴 不能用「{@code SELECT MAX(序号) + 1}」发号：资料行要到 confirm 才写，
     * 于是 prepare 这一刻的 MAX 看不见本次拖拽，两个并发 prepare 会发出同一个号 ——
     * 而 {@code idx_project_batch} <b>不是唯一键</b>，数据库不拦。
     * 后果不是报错，是资料面板的时间线上两次拖拽并成同一个「第 3 批」，
     * 于是「补了两次」看起来像「一次交齐」。
     *
     * <p>⚠️ 早先在这里加过一把 {@code qlzg_project} 的行锁（{@code selectByIdForUpdate}），
     * 那是<b>不够</b>的：锁只把两个 prepare 排了个队，被数的那份状态不在锁内写入，
     * 排到第二个时读出来的还是同一个 MAX。锁住了读、没锁住计数。那把锁现已删掉。
     *
     * <p>⚠️ 预留了号但一份都没确认（用户关掉页面）就是<b>跳号</b>。刻意不做归还：
     * 并发下归还会让两个请求拿到同一个号，重号的代价远大于跳号，
     * 而跳号在时间线上<b>不可见</b>（时间线是从资料行长出来的）。
     *
     * @param reqVO 项目 + 文件清单
     * @return 批次令牌、批次号、逐文件结果（秒传命中项带 {@code reuseToken}，其余带 {@code uploadToken} + 直传地址）
     */
    QlzgMaterialPrepareRespVO prepareUpload(@Valid QlzgMaterialPrepareReqVO reqVO);

    /**
     * 🔴 每个文件调用一次：落 {@code infra_file}（直传时）+ 落 {@code qlzg_material} + 记计量 + 建抽取任务
     *
     * <p>按份确认而不是按批：一批 20 份里有 1 份没传完，按批确认只能整批失败，
     * 按份确认则那 1 份单独列出、单独重试（§13.7.5 第 2 条）。
     *
     * <p>🔴 令牌是<b>一次性</b>的，取出即销毁（实现在 {@code QlzgMaterialUploadRedisDAO}）。
     * 重放会凭空多出资料行 —— 缺件检测的计数被抬高、附件清单里同一份文件出现两次，
     * 而这两者都<b>不报错</b>。
     *
     * <p>⚠️ 令牌在事务<b>内</b>被消费，所以事务回滚时令牌也已经没了、资料行也没有。
     * 用户重拖一次即可。刻意不做「提交成功后再删令牌」：那样删除失败会让令牌可重放，
     * 而重放是<b>静默</b>多行。「让用户多拖一次」远比「让库里多几行谁也说不清的资料」便宜。
     *
     * @param reqVO 单项令牌 + 归类信息（都可以留空，§11.1.3 的交互是先传后归类）
     * @return 资料编号、批次号、抽取状态、本批进度
     */
    QlzgMaterialConfirmRespVO confirmUpload(@Valid QlzgMaterialConfirmReqVO reqVO);

    /**
     * 🔴 中转上传：字节走服务端，用于<b>非 S3 存储</b>（DB / LOCAL / FTP / SFTP）
     *
     * <p>与 {@link #confirmUpload} 消费<b>同一个</b>一次性令牌，产出的也是<b>同一张</b>
     * {@code qlzg_material} 行 —— 区别只在字节此刻在谁手里：
     * 直传路径上字节已经在桶里（服务端只需 HEAD 一次拿字节数），
     * 中转路径上字节在这次请求的堆里（服务端自己写进存储）。
     *
     * <p>🔴 <b>这不是第二条产品路径</b>，是同一个动作在另一种部署形态下的实现。
     * §11.1.1 的「上传能力清单」明写 presign 直传是主路径、另有降级实现；
     * 而 {@code FileClient#presignPutUrl} 在非 S3 存储上<b>物理上</b>抛
     * {@code UnsupportedOperationException} —— 没有对象存储，就没有「让浏览器自己把字节送进桶」这条路。
     * 私有化部署（绝大多数用 LOCAL）天天走本方法，所以它<b>不是</b>异常分支。
     *
     * <p>🔴 为什么不改成「前端 POST 到 {@code /infra/file/upload} 拿到 fileId、再拿 fileId 来 confirm」：
     * 那需要在 {@code QlzgMaterialConfirmReqVO} 上加一个 {@code fileId} 字段，
     * 而那个字段一旦存在，客户端就能填<b>任意</b>一个 id ——
     * 把一份<b>别的</b>文件挂成本项目的资料。跨租户有 {@code FileApi#getFileList} 挡着，
     * 但同租户下「把 A 项目的文件挂到 B 项目」是挡不住的，
     * 而它的表现是缺件检测判过、附件清单里出现一份不属于本项目的文件，两边都不报错。
     * 令牌是服务端签发的、一次性的、且<b>从不</b>下发 fileId，这条路就没有。
     *
     * <p>⚠️ 刻意<b>不收</b>归类字段（{@code category} / {@code checklistItemCode} / {@code subjectId}）：
     * §11.1.3 的交互是「先把文件拖进来，再在左边多选、右边点类别按钮」——
     * <b>上传与归类是两个动作</b>。multipart 请求里塞一组可选业务字段，
     * 结果是两套入参口径（中转路径能带、直传路径也能带），
     * 而其中一套迟早会漂移。归类一律走 {@link #classifyMaterials}。
     *
     * @param token {@link #prepareUpload} 发出的单项令牌。🔴 <b>先消费令牌、后判其它</b>：
     *              反过来做的话，一个失败的请求会把令牌留着，
     *              而用户可以拿<b>另一份</b>字节去试同一个令牌 ——
     *              落库的 {@code file_name} / {@code sha256} 来自 prepare 时的声明，
     *              于是资料行上写着一个与字节对不上的名字，两边都不报错
     * @param file  文件字节。🔴 体量上限就是 {@code spring.servlet.multipart.max-file-size}，
     *              由 Spring 在<b>进入本方法之前</b>兜住，所以这里没有第二次检查 ——
     *              再写一个同判据的检查，它的条件永远为假。
     *              ⚠️ 这也意味着这条路<b>传不了大文件</b>：私有化部署（LOCAL 存储）要收
     *              一份 150 MB 的 PDF，正解是给那个部署配上对象存储走直传，
     *              不是把 multipart 上限抬到 200 MB —— 抬上去等于让每个并发上传都在堆里放 200 MB，
     *              而那正是 §1.9 B11 要修的洞
     * @return 与 {@link #confirmUpload} 完全相同的响应
     */
    QlzgMaterialConfirmRespVO uploadRelay(String token, MultipartFile file);


    /**
     * 🔴 秒传探测：只读，<b>不发令牌、不发 fileId</b>
     *
     * <p>给桌面客户端用（§13.7.2 ③）：它要在本地算摘要、切片之前先问一句「库里有没有」。
     * 让它为此调 {@link #prepareUpload} 的代价是<b>白发一个批次号</b>。
     *
     * @param reqVO sha256
     * @return 是否命中 + 命中那份的字节数与行数
     */
    QlzgMaterialCheckDigestRespVO checkDigest(@Valid QlzgMaterialCheckDigestReqVO reqVO);

    // ==================== 归类 ====================

    /**
     * 🔴 人工批量归类：写 {@code category} + {@code checklist_item_code}，
     * 并把 {@code classify_source} 置 {@code MANUAL}、{@code classify_confidence} 置 <b>NULL</b>
     *
     * <p>🔴 置信度必须能写成 SQL NULL，所以实现走 {@code LambdaUpdateWrapper.set(..., null)}，
     * <b>不能</b>用 {@code updateById} —— MP 默认的字段策略是 NOT_NULL，
     * 它写不进 NULL。用 {@code updateById} 的后果是：一份原先 AI 归类（置信度 0.93）的资料
     * 被人工改判之后，{@code classify_source} 变成了 {@code MANUAL}、
     * 而 {@code classify_confidence} 还留着 0.93 ——
     * M1 的抽样复核会把<b>人的判断</b>当成<b>模型的判断</b>去复核，
     * 而这两个数在库里都合法，没有任何机制发现它们矛盾。
     *
     * @return 实际更新的行数。🔴 可能<b>小于</b> {@code ids.size()}（跨租户 / 已删除的行不在结果里），
     *         所以不要返回 {@code true} 把这个差吞掉
     */
    Integer classifyMaterials(@Valid QlzgMaterialClassifyReqVO reqVO);

    // ==================== 扩展字段（I29） ====================

    /**
     * 🔴 改这一行资料的<b>扩展字段</b>，整块覆盖
     *
     * <p>为什么单开一个窄口，而不是给资料加一个通用 {@code update}：
     * {@code qlzg_material} 上<b>每一个</b>现存的写路径都各自扛着一条不变量 ——
     * {@link #confirmUpload} 发批次号并落抽取状态、{@link #classifyMaterials}
     * 按 ids 批量改并<b>必须</b>留下 {@code classify_source} 的痕迹、
     * {@link #reExtract} 要把 {@code retry_count} 归零。
     * 加一个「想改什么改什么」的入口，等于把这些不变量降级成
     * 「调用方记得别动那几列」—— 而改了 {@code fileId} 是<b>不报错</b>的：
     * 附件清单里那份文件被悄悄换成另一份，批次号、披露块、正文与溯源全都还指着旧的编号。
     *
     * <p>{@code ext_json} 是这张表上唯一一个「机构自己定义、与规则判定和溯源都无关」的列
     * （三个「永远」见 {@code QlzgClientDO#extJson}），改它不可能碰坏上面任何一条，
     * 所以只有它有窄口。
     *
     * <p>🔴 {@code reqVO.ext == null} 在这里的含义是<b>清空</b>，与三个宿主 Save VO 相反
     * （那三处 {@code null} = 不动这一块）。理由：宿主接口是整单保存、前端可能只提交改动的部分，
     * 而本接口<b>整件事就是写这一块</b>，没带值只可能是「清掉」。
     * 若也按「不动」处理，就没有任何办法把一份资料的扩展字段清空 ——
     * 而清空是真需求（提供人录错了、原件已归还要把标记撤掉）。
     *
     * @param reqVO 资料编号 + 扩展字段（{@code null} / {@code {}} 都表示清空）
     */
    void updateMaterialExt(@Valid QlzgMaterialUpdateExtReqVO reqVO);

    // ==================== 抽取 ====================

    /**
     * 🔴 手动（重）抽取正文
     *
     * <p>存在的理由有两个，都不是「顺手加个功能」：
     * <ol>
     *   <li><b>抽取失败要能重试</b>。{@code qlzg_task.retry_count} 上限 2 次（§11.13.3），
     *       用完之后任务停在 {@code FAILED}，没有手动入口的话这份资料<b>永远</b>没有正文，
     *       全文检索永远搜不到它 —— 而资料列表里它看起来是好的。</li>
     *   <li>🔴 <b>兜住「踢丢了」的那一脚</b>。确认事务提交后、异步任务被线程池接住之前，
     *       JVM 崩了 / 线程池 Abort 了 / 派发时没有租户上下文，这一份就永远没人抽，
     *       资料面板显示一个永远转不完的「解析中…」。
     *       I6 会有按 {@code heartbeat_at} 超时判死的 reaper 与清扫 Job，
     *       <b>在那之前这是唯一的恢复手段</b>。</li>
     * </ol>
     *
     * <p>🔴 「是不是终态」看 {@code qlzg_material.extract_status}（已经加载在手上，不多查一趟），
     * 但「非终态」<b>不等于</b>「正在抽」—— 这一支必须再去问
     * {@code QlzgMaterialExtractService#hasLiveExtractWorker}，三种情况要分开：
     * <ul>
     *   <li>{@code PENDING} 而任务行上没人占着 = 派发被线程池拒了 / 派发时没有租户上下文 /
     *       JVM 崩在派发之前。<b>放行</b> —— 否则这份资料永远转圈，而且一个按钮都点不动；</li>
     *   <li>{@code RUNNING} 且心跳新鲜 = 真的有人在抽。<b>拒绝</b>
     *       （{@code MATERIAL_EXTRACT_IN_PROGRESS}）。重派出的那一次会在 {@code claimTask} 上
     *       抢不到而静默返回，界面上却是一次成功的重试；</li>
     *   <li>{@code RUNNING} 但心跳早于 {@code STALE_AFTER} = 占着它的 worker 已经失联
     *       （{@code kill -9} / OOM 被系统杀掉）。<b>放行</b>。</li>
     * </ul>
     * 🔴 判活看任务行的 {@code worker_id} + {@code heartbeat_at}，
     * <b>不是资料行的 {@code update_time}</b>：后者会被人工归类、改查勘信息这类无关更新刷新，
     * 用它判活会把<b>正在跑</b>的抽取误判成死的（同 {@code QlzgTaskMapper#selectStaleRunningList}
     * 的纪律，§11.18.4，测试 #26）。
     *
     * <p>🔴 放行之后先把任务的 {@code retry_count} 归零（{@code resetForManualRetry}）：
     * 自动重试上限管的是<b>机器自己</b>反复撞同一堵墙，不管人点的那一次。
     * 不归零的话，三次瞬时故障就把这个按钮永久按死，用户唯一的出路是删掉重传 ——
     * 而重传换的是一个新的 {@code material_id}，已经引用旧 id 的缺件覆盖与披露块全部指空。
     *
     * <p>🔴 终态里只有 {@code FAILED} 能重抽。{@code SUCCESS} 与 {@code SKIPPED_TOO_LARGE}
     * 抛 {@code MATERIAL_EXTRACT_NOT_RETRYABLE}，理由分别是：
     * <ul>
     *   <li>{@code SUCCESS} —— 正文<b>不是缓存</b>：{@code qlzg_provenance.locator}
     *       的段落序号指的就是它（I6），重抽会让已归档报告的溯源指向别的段落。
     *       要更正内容，正确的动作是删掉这份资料重新上传；</li>
     *   <li>{@code SKIPPED_TOO_LARGE} —— 文件没变小，重跑得到同一个结果。
     *       这份资料仍可正常下载与归档，只是搜不到里面的字。</li>
     * </ul>
     * 🔴 这两条必须<b>显式</b>抛出来，不能静默返回：{@code extract} 见到任务已是
     * {@code SUCCESS} 就直接返回（同一条溯源理由），所以静默的表现是
     * 「点了重新抽取、什么都没发生」，而用户会一直点下去。
     *
     * @param id 资料编号
     */
    void reExtract(Long id);

    // ==================== 读取 ====================

    /**
     * 取资料，不存在返回 null
     */
    QlzgMaterialDO getMaterial(Long id);

    /**
     * 取资料并确认存在，不存在抛 {@code MATERIAL_NOT_EXISTS}
     */
    QlzgMaterialDO validateMaterialExists(Long id);

    PageResult<QlzgMaterialDO> getMaterialPage(QlzgMaterialPageReqVO reqVO);

    /**
     * 项目下的全部资料，按批次 + 收进时间升序
     *
     * <p>🔴 不分页：附件清单汇编与「定稿后补料」披露都要<b>全量</b>，
     * 少一份资料不会报错，只会在报告交出去之后被客户发现。
     */
    List<QlzgMaterialDO> getMaterialListByProjectId(Long projectId);

    /**
     * 🔴 上传批次时间线（资料面板左侧那一列）
     *
     * <p>由资料行按 {@code upload_batch_no} 分组算出来，<b>没有批次表</b> ——
     * 另建一张就多出一个「批次的份数与资料行数不一致」的状态，
     * 那个状态没有任何机制会发现，它只是让面板上的数字对不上。
     */
    List<QlzgMaterialBatchRespVO> getBatchList(Long projectId);

    /**
     * 取正文 + 它的段落数
     *
     * <p>{@code text_content} 在 DO 上标了 {@code select = false}，常规查询拿不到它。
     * 存在的理由是「抽取结果必须看得见」：只有状态与错误信息的话，
     * 「抽出来了、但抽出来的是乱码」这种失败<b>完全隐形</b> ——
     * 状态是 SUCCESS、没有错误，而全文检索永远搜不到这份资料里的任何词。
     *
     * <p>🔴 返回<b>装配好的 VO</b> 而不是裸字符串，是为了让 {@code paragraphCount}
     * 只有这一个产地。它是溯源定位（I6）的分母，而分段规则封在
     * {@link QlzgTextParagraphs} 里；若在 Controller 里现算，
     * 将来「搜索命中片段」那个端点会再算一遍 —— 两套分段规则都不报错，
     * 表现是溯源面板说「第 12 段」而打开的正文里第 12 段是另一段话。
     */
    QlzgMaterialTextRespVO getMaterialText(Long id);

    /**
     * 🔴 取<b>切好段、带序号</b>的正文 —— 溯源段落选择器的取数口（I6-b）
     *
     * <p>与 {@link #getMaterialText} 走的是<b>同一份</b>分段实现
     * （{@link QlzgTextParagraphs}），所以那一条「两套分段规则都不报错」的警告
     * 在这里<b>不</b>成立：本方法只是把那一份实现的结果连序号一起下发，
     * 没有第二套规则。分开的是<b>形状</b>不是<b>口径</b>。
     *
     * <p>🔴 存在的理由：段落序号是 {@code qlzg_provenance.locator} 的落点，
     * 而前端<b>不许</b>自己 split。让前端拿着 {@code textContent} 自己切的话，
     * 选择器上显示的「第 12 段」与落库的 {@code s12} 就是两套编号 ——
     * 两个数都合法、都不报错，只有三年后翻档案的人会发现指错了位置。
     *
     * @param id 资料编号
     * @return 分段结果，无正文时 {@code paragraphs} 是空列表而不是 null
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException 资料不存在
     */
    QlzgMaterialParagraphRespVO getParagraphs(Long id);

    /**
     * 🔴 取读取地址，并记一条下行计量
     *
     * <p>为什么不把 url 直接放进 {@code QlzgMaterialRespVO}：
     * ① S3 直链有时效，列表一次发 20 个地址，用户点到第 18 个时可能已过期；
     * ② <b>下行流量必须在点击那一刻计量</b>，列表返回的 20 个地址里 19 个永远不会被点；
     * ③ 非 S3 存储根本没有直链（{@code FileClient#presignGetUrl} 抛 {@code UnsupportedOperationException}），
     * 此时回落成「服务端中转路由 + 一次性 {@code relay_token}」—— 🔴 那是私有化部署的<b>常态</b>，
     * 不是异常路径，而且它<b>同样会过期</b>（返回的 {@code expireSeconds} 两种形态都有值）。
     *
     * @param id 资料编号
     * @return 读取地址 + 是否直链 + 有效期
     */
    QlzgMaterialReadUrlRespVO getReadUrl(Long id);

    // ==================== 缺件检测（§11.1.4 → R17） ====================

    /**
     * 🔴 缺件检测：{@code material_checklist} 里条件成立的项 <b>减去</b> 已到的项，查询期算
     *
     * <p>不是纯粹的集合差 —— {@code min_count} 让「传了 2 张查勘照片、清单要求 4 张」
     * <b>仍然是缺件</b>。
     *
     * <p>🔴 结果<b>不落库</b>。V4 在资料行上放过 {@code missing_flag}，
     * 那是一个会过期的物化副本，理由全文见 {@link QlzgMaterialDO} 的类注释。
     *
     * @param projectId 项目编号
     * @return 缺件清单（含法规依据）；齐备时 {@code missingItems} 为空列表
     */
    QlzgMaterialMissingRespVO getMissingItems(Long projectId);

    // ==================== 定稿后补料（R28 披露块） ====================

    /**
     * 🔴 定稿之后补入的资料 —— 报告「特别事项说明」披露块的数据来源
     *
     * <p>判定基准是 {@code create_time > finalized_at}，🔴 <b>不是</b> {@code upload_batch_no}。
     * 用批次号判会漏掉「同一批里既有定稿前的、也有定稿后的」——
     * 而一次拖拽 20 份跨过定稿时刻，恰恰是最容易发生的。
     *
     * <p>⚠️ {@code qlzg_report} 要到 I4 才有实现，所以本方法在 I1 只被测试调用，
     * 由 {@code QlzgMaterialDisclosureBuilder} 拼成披露文本，I4 把它接进报告引擎。
     * 🔴 刻意<b>不</b>提前把 {@code finalizedAt} 藏进某个默认值里 ——
     * 「拿不到定稿时刻就不披露」与「这个项目没有定稿后补料」在报告上是同一句话，
     * 而前者是错的。
     *
     * @param projectId   项目编号
     * @param finalizedAt 🔴 <b>首次</b>定稿时刻（{@code qlzg_report.finalized_at} 只写一次、永不更新）
     * @return 定稿后补入的资料，按收进时间升序
     */
    List<QlzgMaterialDO> getPostFinalizeMaterials(Long projectId, LocalDateTime finalizedAt);

    // ==================== 删除 ====================

    /**
     * 删除资料（逻辑删除）
     *
     * <p>🔴 <b>不</b>连带删 {@code infra_file}，也<b>不</b>连带删计量行：
     * <ul>
     *   <li>计量行是<b>只追加</b>的收费依据，删行等于账上有空洞，
     *       而空洞是无法与「本来就没这笔」区分的（§10.8）。</li>
     *   <li>文件字节真实占着存储，且<b>已经计过费</b>。删掉资料行之后
     *       {@code infra_storage_snapshot} 仍会把这些字节算进存量 ——
     *       这是对的：客户确实占了那么多空间。</li>
     * </ul>
     *
     * <p>🔴 删掉一批资料之后，那一批的批次号<b>仍然被占用</b>：
     * {@code selectMaxUploadBatchSeq} 刻意用不生效逻辑删除的手写 {@code @Select}，
     * 否则下一次上传会重新拿到「第 3 批」，时间线上就出现两个「第 3 批」。
     *
     * @param id 资料编号
     */
    void deleteMaterial(Long id);

}
