package cn.enlev.ainb.module.infra.service.file;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedGetRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileRegisterReqDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileUsagePresignContext;
import cn.enlev.ainb.module.infra.controller.admin.file.vo.file.FileCreateReqVO;
import cn.enlev.ainb.module.infra.controller.admin.file.vo.file.FilePageReqVO;
import cn.enlev.ainb.module.infra.controller.admin.file.vo.file.FilePresignedUrlRespVO;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileDO;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.io.InputStream;
import java.util.Collection;
import java.util.List;

/**
 * 文件 Service 接口
 *
 * @author 芋道源码
 */
public interface FileService {

    /**
     * 过堆中转下载令牌的 query 参数名
     *
     * <p>🔴 定义在这里，是因为它有<b>两个</b>必须逐字一致的用法：
     * {@code FileServiceImpl#relayFallback} 拼地址、{@code FileController#getFileContent} 读参数。
     * 两边各写一个字面量的话，改一边的表现是「地址里带着令牌、服务端读不到」——
     * 每一次中转下载都 403，而 403 的文案是「该文件不允许通过此通道下载」，
     * 排查方向会整个跑到白名单上去。
     *
     * <p>⚠️ 刻意不叫 {@code presign_id}：那一个名字属于对象存储的签名，
     * 会被 {@code FileUsageReconcileJob} 拿去与 OSS 访问日志对账；
     * 中转令牌不经过对象存储、没有日志可对，混用同一个名字会让读日志的人以为它对得上。
     */
    String RELAY_TOKEN_PARAM = "relay_token";

    /**
     * 获得文件分页
     *
     * @param pageReqVO 分页查询
     * @return 文件分页
     */
    PageResult<FileDO> getFilePage(FilePageReqVO pageReqVO);

    /**
     * 保存文件，并返回文件的访问路径
     *
     * <p>业务归类按 {@link FileBizTypeEnum#INFRA_COMMON} 处理
     *
     * @param content   文件内容
     * @param name      文件名称，允许空
     * @param directory 目录，允许空
     * @param type      文件的 MIME 类型，允许空
     * @return 文件路径
     */
    default String createFile(@NotEmpty(message = "文件内容不能为空") byte[] content,
                              String name, String directory, String type) {
        return createFile(content, name, directory, type, FileBizTypeEnum.INFRA_COMMON.getBizType());
    }

    /**
     * 保存文件，并返回文件的访问路径
     *
     * <p>🔴 {@code bizType} 只能由服务端按调用入口决定，不得从请求体里取 ——
     * 它是过堆下载路由的白名单判据（{@link #isRelayDownloadAllowed}），
     * 可被写入方自己指定就等于白名单形同虚设。
     *
     * @param content   文件内容
     * @param name      文件名称，允许空
     * @param directory 目录，允许空
     * @param type      文件的 MIME 类型，允许空
     * @param bizType   业务归类，取值见 {@link FileBizTypeEnum}
     * @return 文件路径
     */
    String createFile(@NotEmpty(message = "文件内容不能为空") byte[] content,
                      String name, String directory, String type, String bizType);

    /**
     * 🔴 过堆上传 + 登记，返回<b>整行</b>文件记录
     *
     * <p>与 {@link #createFile(byte[], String, String, String, String)} 是同一件事，
     * 区别只在返回值：那个只给 URL，调用方拿不到 {@code id} / {@code configId} / {@code size}。
     *
     * <h4>🔴 为什么必须有它：非 S3 存储下，这是唯一能写 {@code biz_type} 的入口</h4>
     * {@link #createFile(FileRegisterReqDTO)}（登记）收 {@code bizType}，
     * 但它的前提是「字节已经在桶里」—— 而字节能自己进桶<b>只有 presign 直传</b>，
     * 也就是<b>只有 S3 系存储</b>。DB / LOCAL / FTP / SFTP 四种存储的字节只能过堆，
     * 而过堆那条路（{@code createFile(byte[], ...)}）在 {@code FileApi} 上<b>只返回 URL</b>，
     * 业务模块拿不到 id 就没法把文件挂到自己的业务行上。
     *
     * <p>于是缺了本方法的后果是：私有化部署（绝大多数用 LOCAL）下，
     * {@code infra_file.biz_type} <b>永远是</b> {@code INFRA_COMMON} ——
     * ① {@code infra_storage_snapshot} 永远归不到「启凌智估的资料占了多少存储」，
     * 存储账单上那部分字节全落在「公共」里；
     * ② {@link #isRelayDownloadAllowed} 的第一条白名单（{@code QLZG_SEAL}）永远命中不了。
     * 🔴 两处都<b>不报错</b>：表里有数、接口返回 200，只是数归错了类，
     * 而「归错类」要到客户对账时才会被发现。
     *
     * @param content   文件内容
     * @param name      文件名称，允许空
     * @param directory 目录，允许空
     * @param type      文件的 MIME 类型，允许空
     * @param bizType   业务归类，取值见 {@link FileBizTypeEnum}。🔴 只能由服务端按调用入口决定
     * @return 已落库的文件记录（含 {@code id} / {@code configId} / {@code size} / {@code url} / {@code path}）
     */
    FileDO uploadFile(@NotEmpty(message = "文件内容不能为空") byte[] content,
                      String name, String directory, String type, String bizType);

    /**
     * 生成文件预签名地址信息，用于上传
     *
     * @param name      文件名
     * @param directory 目录
     * @return 预签名地址信息
     */
    FilePresignedUrlRespVO presignPutUrl(@NotEmpty(message = "文件名不能为空") String name,
                                         String directory);
    /**
     * 生成文件预签名地址信息，用于读取
     *
     * <p>🔴 签发前会比对 {@code infra_file.tenant_id} 与当前登录租户，不匹配即抛
     * {@code FILE_ACCESS_DENIED}（方案 §1.9 B2）：{@code infra_file} 带 {@code @TenantIgnore}，
     * 租户插件不会替我们加条件，不显式比对就等于「不中转」变成「不鉴权」。
     *
     * <h3>🔴 这个方法就是 §11.14.1 判据 3 的实现位置：签一次发，落一行 {@code INTENT}</h3>
     * 计量<b>刻意做在这里，而不是留给各个调用方自己做</b>。判据 3 的原话是
     * 「每一次 presign-get 都必须落一行 {@code meter_kind='INTENT'}」，违反它意味着
     * 「签发了不记账 = 白送流量，而且是静默地送」。
     * 把埋点放在调用方，判据就只能靠 code review 和一条 grep 守卫来守 ——
     * 而<b>放在签发这一处，它在结构上就不可能被绕过</b>：拿不到签名 URL 就不存在这次签发，
     * 拿到了就一定有一行。这是「根本没有这个方法」那条纪律的同一个思路。
     *
     * <p>⚠️ 因此调用方<b>不要</b>再自己补一行 INTENT，那会让同一次点击在账单上出现两次。
     * 需要归因信息（{@code bizId} / {@code clientType}）就放进 {@code context}。
     *
     * <h3>🔴 存储器不支持 presign 时（DB / LOCAL / FTP / SFTP，§1.9 B10）本方法<b>不抛</b>，而是回落</h3>
     * 它以前把 {@code UnsupportedOperationException} 抛给调用方，于是全仓有<b>四个</b>
     * {@code catch} 各自写一遍「返回 {@code infra_file.url} 原值」——
     * 也就是四处各自交出一条<b>永久有效、匿名可拉、不校验租户</b>的中转地址（缺陷 #111）。
     * 现在回落在本方法内部做：铸一个一次性令牌（{@link #RELAY_TOKEN_PARAM}）拼进那条地址，
     * TTL 与直链共用同一个 60–300 秒区间，返回结果的 {@code presigned} 为 {@code false}。
     * 于是「交出一条没有令牌的中转地址」在结构上就不可能了 ——
     * 与上面那条计量纪律是同一个思路：<b>靠 code review 守的东西，迟早会被第五个调用方漏掉</b>。
     *
     * <p>⚠️ 这一支<b>不落 INTENT 行、也不给 {@code presignId}</b>：那不是失败，
     * 是能力缺失导致的回落，真正的流量会由过堆下载路由记成 {@code RELAY}
     * （而且那一支的字节数是当场实测的，比意图值更准，见 §11.14.1 采集点表）。
     * 在这里补一行的话，私有化部署下<b>每一次读文件</b>都会在账单上出现两次；
     * 而 {@code presignId} 唯一的用途是让对账 Job 关联对象存储的访问日志，
     * 中转下载压根不经过对象存储，没有日志可对。
     * 🔴 所以上面那句「拿到了 URL 就一定有一行」只对 {@code presigned = true} 成立。
     *
     * @param url 完整的文件访问地址
     * @param expirationSeconds 期望的访问有效期，单位秒。🔴 会被夹进 60–300（§1.9 坑 P2），
     *                          实际生效值在返回结果的 {@code expireSeconds} 里
     * @param context 计量上下文，🔴 必填且 {@code action} 必填
     * @return 签发结果，含 URL、是否为直链、关联号与实际有效期
     */
    FilePresignedGetRespDTO presignGetUrl(String url, Integer expirationSeconds,
                                          @Valid @NotNull(message = "计量上下文不能为空") FileUsagePresignContext context);

    /**
     * 创建文件
     *
     * @param createReqVO 创建信息
     * @return 编号
     */
    Long createFile(FileCreateReqVO createReqVO);

    /**
     * 🔴 登记一个<b>字节已经在存储里</b>的文件 —— 预签名直传的记账入口
     *
     * <p>与 {@link #createFile(FileCreateReqVO)} 的区别只有一处，但那一处是安全边界：
     * 本方法<b>收 {@code bizType}</b>，而那个方法刻意不收、一律写成 {@code INFRA_COMMON}。
     * 理由是那个方法对前端开放（{@code POST /infra/file/create}，请求体整个由客户端拼），
     * 而 {@code biz_type} 是过堆下载白名单的判据 —— 客户端能自己写 {@code QLZG_SEAL}
     * 就等于把自己的文件挂上了匿名下载路由。
     * 本方法只在模块间调用，{@code bizType} 来自调用方的 Java 代码，所以可以收。
     *
     * <p>🔴 不登记 {@code bizType} 的后果是<b>账单少一边</b>而不是报错：
     * {@code infra_storage_snapshot.by_biz_type} 按 {@code infra_file.biz_type} 聚合 {@code SUM(size)}，
     * 直传上来的资料若落成 {@code INFRA_COMMON}，就永远归不到 {@code QLZG_MATERIAL}。
     *
     * @param registerReqDTO 登记信息，🔴 {@code size} 必须是服务端 HEAD 回来的值，不是前端报的
     * @return 文件编号
     */
    Long createFile(@Valid FileRegisterReqDTO registerReqDTO);

    FileDO getFile(Long id);

    /**
     * 🔴 批量取文件，只返回<b>存在且当前租户可见</b>的行
     *
     * <p>与 {@link #getFile(Long)} 刻意不同：那个方法对跨租户抛 {@code FILE_ACCESS_DENIED}，
     * 这个方法对跨租户<b>只是不返回</b>。三条理由：
     * <ol>
     *   <li>批量存在性校验的自然形状就是「返回看得见的」，缺失集合由调用方自己算；</li>
     *   <li>对跨租户抛错会<b>泄露别的租户的 fileId 是否存在</b>——「查不到」不泄露任何信息；</li>
     *   <li>调用方要的是自己那条能点明 id 的业务错误码
     *       （例如标的的权属附件、资料的 {@code file_id}），infra 的通用错误码帮不上忙。</li>
     * </ol>
     *
     * <p>🔴 所以<b>不要</b>拿它当「这些 id 都存在吗」的校验用：
     * 它刻意不抛，少一个 id 就少一个 entry，调用方看不出是「不存在」还是「不是你的」。
     * 需要区分时，自己拿返回的 keySet 与入参做差集。
     *
     * @param ids 文件编号集合
     * @return 可见的文件列表
     */
    List<FileDO> getVisibleFileList(Collection<Long> ids);

    /**
     * 删除文件
     *
     * @param id 编号
     */
    void deleteFile(Long id) throws Exception;

    /**
     * 批量删除文件
     *
     * @param ids 编号列表
     */
    void deleteFileList(List<Long> ids) throws Exception;

    /**
     * 🔴 获得文件的字节数（HEAD 一次，不读内容）
     *
     * <p>只有 S3 系存储实现了它，其余四种会抛 {@code UnsupportedOperationException}
     * —— 而它们本来也不支持预签名直传，所以这个组合在实际路径上走不到。
     * 见 {@code FileClient#getFileSize} 里的完整理由。
     *
     * <p>🔴 存在的唯一目的是给计量提供一个<b>不可被前端改写</b>的字节数。
     *
     * @param configId 配置编号
     * @param path     文件路径
     * @return 文件字节数
     */
    Long getFileSize(Long configId, String path);

    /**
     * 🔴 以流的方式获得文件内容 —— 本接口<b>唯一</b>一个读文件内容的方法
     *
     * <p>调用方有两个：Tika 抽正文，以及 {@code FileController#getFileContent} 那条过堆中转路由
     * （§1.9 B4 的「边写边计数」）。
     *
     * <p>🔴 这里<b>刻意没有</b>一个返回 {@code byte[]} 的兄弟方法（原先有，叫 {@code getFileContent}，
     * 已随 B4 一起删掉）。留着它的后果是「过堆」永远有一个现成的、名字更顺手的入口，
     * 而下一个人不会去读 §1.9 再决定用哪个 —— 8 个并发 500 MB 打爆 2–4 GB 的堆，
     * 而<b>没有流式就没有准确的字节计数点</b>，性能与计量是同一个改动。
     * 要拿完整字节请自己 {@code IoUtil.readBytes}，那样至少在调用处看得见「聚成数组」这个动作。
     *
     * <p>🔴 调用方<b>必须</b>用 try-with-resources。S3 的实现返回的是架在 HTTP 连接上的流，
     * 不关就把连接漏出池外；抽几十份之后池子耗尽，症状是「抽取任务全部超时」，
     * 而对象存储本身一切正常。
     *
     * <p>⚠️ 非 S3 存储的返回仍然是整份进堆的（见 {@code FileClient#getContentStream}）。
     *
     * @param configId 配置编号
     * @param path     文件路径
     * @return 文件内容的输入流
     */
    InputStream getFileContentStream(Long configId, String path) throws Exception;

    /**
     * 获得文件
     *
     * @param configId 配置编号
     * @param path     文件路径
     * @return 文件
     */
    FileDO getFileByConfigIdAndPath(Long configId, String path);

    /**
     * 这条过堆下载路由，能不能把 {@code configId + path} 指向的文件吐出去？
     *
     * <p>{@code GET /infra/file/{configId}/get/**} 是 {@code @PermitAll} 的：任何人拿到 URL 就能下载，
     * 且 {@code @TenantIgnore} 意味着连租户上下文都没有。启凌智估方案 §1.9 B1 的修法不是
     * 「给它加鉴权」—— 加了鉴权它仍然是过堆中转，8 个并发 500 MB 就能打爆 2–4 GB 的堆；
     * 而是<b>把这条路由收窄成白名单</b>，通用下载改走 {@code POST /qlzg/file/presign-get}
     * （登录态 + 租户校验 + 权限校验 + 计量 + 短时效签名，前端直连对象存储）。
     *
     * <p>白名单只有两条：
     * <ol>
     *   <li>{@code biz_type} 在白名单里（目前只有 {@link FileBizTypeEnum#QLZG_SEAL}）——
     *       公章图 / 签名图必须服务端渲染期注入，前端永远拿不到原图，
     *       它们的 URL 一旦泄露等于交付一枚可复制的印章（§14.4 措施 1）。
     *       ⚠️ MVP 期签章模块（I30）还没做，所以这一条事实上恒不命中；</li>
     *   <li>请求带着一个<b>有效的一次性令牌</b>（{@link #RELAY_TOKEN_PARAM}）——
     *       令牌只能由 {@link #presignGetUrl} 在「介质不支持 presign」时铸，
     *       而那一个方法在铸之前已经过了登录态、租户比对、权限点、用途、反查认领方五道闸。
     *       🔴 核销是<b>破坏性</b>的：返回 true 的同时令牌就没了（一次一签，#35④）。</li>
     * </ol>
     *
     * <h3>🔴 第二条以前写的是「存储器不支持 presign 就放行」，那是一个跨租户的匿名下载洞</h3>
     * 老判据<b>只看介质、不看请求</b>：只要 master 是 DB / LOCAL / FTP / SFTP，
     * 它就对整个部署<b>恒真</b>，于是白名单形同不存在。
     * 实测（2026-11-06，证据 {@code _logs/d19-relay.txt}）：不带任何身份、也不带 {@code tenant-id}，
     * 直接打一份<b>别的租户</b>的评估报告 docx 的中转地址 —— HTTP 200、6291 字节真的出去了。
     * 方案 D19⑥ 与测试 #36① 要的是「对所有人返回 403」，那一次实测直接判不成立。
     *
     * <p>🔴 但<b>不能</b>把老的第二条一删了事：{@code AbstractFileClient.formatFileUrl} 决定了
     * 那四种存储写入 {@code infra_file.url} 的就是这条中转路由，两个前端都在未鉴权的
     * {@code <img src>} / {@code <a href>} / {@code window.open} 里直接加载它。
     * 删掉的表现是<b>私有化部署下所有图片与报告全部裂开</b>，而且不报任何错
     * （方案 D19① 把「回落过堆」写成了必须成立的行为）。
     * 所以修法是换判据而不是删判据：令牌走 query 参数，
     * 浏览器原生发起的请求带得上它 —— 这也正是不能改成「给这条路加鉴权」的原因，
     * 本仓的登录态在 {@code Authorization} 头上，{@code <img src>} 带不上。
     *
     * <p>返回 false 时调用方应当回 <b>403</b>，🔴 不是 404 —— 要让探测者知道这条路存在但被拒，
     * 也让越权尝试在访问日志里留下可判读的痕迹。
     *
     * @param configId   配置编号
     * @param path       URL 解码之后的文件路径，🔴 必须与 {@code infra_file.path} 同源：
     *                   令牌绑定的就是 {@code (configId, path)} 这个二元组
     * @param file       该路径对应的文件记录，🔴 允许为 null（库里有字节、没有记录），
     *                   此时第一条无从判、只剩令牌那一条 —— 判据必须能在记录缺失时照常工作，
     *                   否则「没登记过的文件」反而比登记过的更开放
     * @param relayToken {@link #RELAY_TOKEN_PARAM} 参数的原值，允许为 null
     * @return 是否允许走中转下载
     */
    boolean isRelayDownloadAllowed(Long configId, String path, FileDO file, String relayToken);

    /**
     * 过堆中转的<b>单次下载上限</b>（字节）—— 方案 §1.9 B4
     *
     * <p>默认 200 MB，可用 {@code enlev.infra.file-relay.max-download-mb} 配。
     * 单位刻意是 <b>MB 而不是字节</b>：这个值要写进部署脚本，而一个把 {@code 200}
     * 当成字节的笔误会让所有下载都超限，症状是「一个字节都没吐就 413」，
     * 排查方向会跑到存储权限上去。
     *
     * <p>🔴 上限判据要分<b>事前</b>与<b>事中</b>两道，理由见
     * {@code FileTypeUtils#copyCounting} 的方法注释（一句话：事中已经改不了状态码了，
     * 而防的也不是 OOM，是出口流量成本）。
     *
     * @return 单次上限，恒为正数
     */
    long getRelayMaxDownloadBytes();

    /**
     * 落一行 {@code meter_kind='RELAY'} 的<b>实测</b>计量（方案 §1.9 坑 P1 的另一半）
     *
     * <p>🔴 必须在字节<b>已经写完之后</b>调用，传的是实际计数值，不是库里声明的 {@code size}。
     * RELAY 与 INTENT 的差别就在这里：INTENT 是「签发了一次读取意图」（用户可能没点、
     * 可能只 Range 取了前 1 MB），RELAY 是「字节真的过了这台 JVM」—— 反而更准，
     * 所以它不需要对账，{@code FileUsageReconcileJob} 只处理 INTENT 行。
     *
     * <p>⚠️ 与 {@link #presignGetUrl} 的计量有一处<b>刻意的不对称</b>：那边计量失败会
     * 让签发一起失败（不写行就等于白送流量，而白送是静默的），🔴 这边调用方必须<b>吞掉</b>异常。
     * 因为这里的字节<b>已经出去了</b>，抛出去只会让一次成功的下载在客户端表现为失败 ——
     * 用户会重下一次，流量翻倍，而计量仍然没落上。
     *
     * <p>⚠️ {@code file == null}（库里有字节、没有记录）或 {@code tenant_id} 无从确定时
     * <b>不落行、只 WARN</b>：{@code file_id} 与 {@code tenant_id} 都是 NOT NULL，
     * 硬落一行的唯一办法是编一个归属，那是把「统计不出来」换成「统计错了」，
     * 而后者更难发现（§10.8）。
     *
     * @param file       文件记录，允许为 null（此时不计量）
     * @param bytes      实际写出的字节数
     * @param durationMs 本次拷贝耗时（毫秒），落在 {@code duration_ms} 上供排查慢下载
     */
    void recordRelayDownload(FileDO file, long bytes, long durationMs);

}
