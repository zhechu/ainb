package cn.enlev.ainb.module.infra.api.file;

import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedGetRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedUrlRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileRegisterReqDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileUsagePresignContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.io.InputStream;
import java.util.Collection;
import java.util.List;

/**
 * 文件 API 接口
 *
 * @author 芋道源码
 */
public interface FileApi {

    /**
     * 保存文件，并返回文件的访问路径
     *
     * @param content 文件内容
     * @return 文件路径
     */
    default String createFile(byte[] content) {
        return createFile(content, null, null, null);
    }

    /**
     * 保存文件，并返回文件的访问路径
     *
     * @param content 文件内容
     * @param name 文件名称，允许空
     * @return 文件路径
     */
    default String createFile(byte[] content, String name) {
        return createFile(content, name, null, null);
    }

    /**
     * 保存文件，并返回文件的访问路径
     *
     * @param content 文件内容
     * @param name 文件名称，允许空
     * @param directory 目录，允许空
     * @param type 文件的 MIME 类型，允许空
     * @return 文件路径
     */
    String createFile(@NotEmpty(message = "文件内容不能为空") byte[] content,
                      String name, String directory, String type);

    /**
     * 🔴 过堆上传 + 登记，返回<b>整行</b>文件信息（含 {@code id} / {@code configId} / {@code size}）
     *
     * <p>与 {@link #createFile(byte[], String, String, String)} 的差别不是「多几个参数」，
     * 是<b>能不能把文件挂到业务行上</b>：那个只返回 URL，业务模块拿不到 {@code id}，
     * 于是 {@code qlzg_material.file_id} 这种弱引用列根本没法填。
     *
     * <p>🔴 与 {@link #registerFile} 的分工是<b>字节在谁手里</b>：
     * {@code registerFile} 用于「客户端已经把字节直传进桶了」（presign，只有 S3 系存储能签），
     * 本方法用于「字节此刻在服务端的堆里」（DB / LOCAL / FTP / SFTP 只能走这条）。
     * 两条路都<b>能写 {@code bizType}</b>，这是刻意的 ——
     * 少了本方法的话，私有化部署下 {@code infra_file.biz_type} 永远是 {@code INFRA_COMMON}，
     * 存储账单归不了类、过堆下载白名单也命中不了，而两处都不报错。
     * 详见 {@code FileService#uploadFile} 的注释。
     *
     * <p>⚠️ 这条路<b>过堆</b>：{@code byte[]} 会整份进 JVM 堆。§1.9 的方向是把主路径搬到 presign，
     * 但非 S3 部署<b>物理上</b>没有对象存储可直传，过堆是那种部署形态的固有代价，
     * 不是可以优化掉的实现细节。所以调用方仍然要卡体量上限
     * （例如资料的 50 MB），不要把「有降级路径」当成「多大都能传」。
     *
     * @param content   文件内容
     * @param name      文件名称，允许空
     * @param directory 目录，允许空
     * @param type      文件的 MIME 类型，允许空
     * @param bizType   业务归类，取值必须是 {@code FileBizTypeEnum} 里的字面量。
     *                  🔴 由调用方 Java 代码写死，不接受任何来自 HTTP 请求体的值
     * @return 已落库的文件信息
     */
    FileRespDTO uploadFile(@NotEmpty(message = "文件内容不能为空") byte[] content,
                           String name, String directory, String type,
                           @NotEmpty(message = "业务类型不能为空") String bizType);

    /**
     * 🔴 生成预签名的上传地址 —— 直传路径的第一步
     *
     * <p>🔴 与 {@code GET /infra/file/presigned-url} 的区别是<b>谁决定目录</b>：
     * 那个端点由前端传 {@code directory}，而业务模块的目录规则是服务端的实现细节
     * （例如资料一律落 {@code qlzg/material/{projectId}}），不该让前端知道、更不该让它改。
     *
     * <p>⚠️ 只有 S3 系存储支持。其余四种（DB / LOCAL / FTP / SFTP）
     * <b>物理上没有 presign 接口</b>（§1.9 B10），会抛 {@code UnsupportedOperationException}。
     *
     * @param name      文件名
     * @param directory 目录，允许空
     * @return 预签名地址信息
     */
    FilePresignedUrlRespDTO presignPutUrl(@NotEmpty(message = "文件名不能为空") String name,
                                          String directory);

    /**
     * 🔴 登记一个<b>字节已经在存储里</b>的文件 —— 直传路径的第二步
     *
     * <p>为什么不复用 {@link #createFile}：那个收 {@code byte[]}，语义是「服务端把字节写进存储再记账」。
     * 直传的语义恰好相反 —— 客户端自己把字节写进了存储，服务端只需补一行记录。
     * 让直传走 {@code createFile} 就得把已经躺在桶里的文件再拉回来读一遍，
     * 300 份扫描件同时压堆，正是 §13.7 要避免的场景。
     *
     * <p>🔴 这是唯一能写 {@code biz_type} 的文件入口，而 {@code biz_type} 是
     * 过堆下载白名单的判据 —— 所以它<b>只走模块间调用</b>，
     * 对应的 HTTP 端点 {@code POST /infra/file/create} 刻意不收这个字段。
     *
     * @param registerReqDTO 登记信息
     * @return 文件编号
     */
    Long registerFile(@Valid FileRegisterReqDTO registerReqDTO);

    /**
     * 🔴 批量取文件，只返回<b>存在且当前租户可见</b>的行，映射成 DTO
     *
     * <p>不存在的 id 与跨租户的 id <b>都只是不出现</b>，不抛异常。
     * 🔴 所以不要拿它当「这些 id 都存在吗」的校验用 —— 它刻意不抛，
     * 少一个 id 就少一个 entry，调用方看不出是「不存在」还是「不是你的」。
     * 需要区分时自己拿返回的 id 集合与入参做差集，报自己的业务错误码。
     *
     * <p>🔴 对跨租户不抛是刻意的：抛 {@code FILE_ACCESS_DENIED} 会泄露
     * 别的租户的 fileId 是否存在，而「查不到」不泄露任何信息。
     *
     * @param ids 文件编号集合
     * @return 可见的文件列表
     */
    List<FileRespDTO> getFileList(Collection<Long> ids);

    /**
     * 🔴 获得文件的字节数（HEAD 一次，不读内容）—— 给计量提供不可被前端改写的字节数
     *
     * <p>只有 S3 系存储实现了它。前端报的字节数可以被改成 0 来逃计量，
     * 而这个逃法不报错、不留日志，唯一的症状是月底账单少收了钱。
     *
     * @param configId 配置编号
     * @param path     文件路径
     * @return 文件字节数
     */
    Long getFileSize(@NotNull(message = "配置编号不能为空") Long configId,
                     @NotEmpty(message = "文件路径不能为空") String path);

    /**
     * 🔴 以流的方式获得文件内容，供 Tika 抽正文用
     *
     * <p>🔴 调用方<b>必须</b>用 try-with-resources。S3 的实现返回的是架在 HTTP 连接上的流，
     * 漏关就把连接漏出池外；抽几十份之后池子耗尽，症状是「抽取任务全部超时」，
     * 而对象存储本身一切正常 —— 排查方向会完全跑偏。
     *
     * <p>⚠️ 非 S3 存储的返回仍然是整份进堆的。
     *
     * @param configId 配置编号
     * @param path     文件路径
     * @return 文件内容的输入流
     */
    InputStream getFileContentStream(@NotNull(message = "配置编号不能为空") Long configId,
                                     @NotEmpty(message = "文件路径不能为空") String path) throws Exception;

    /**
     * 生成文件预签名地址，用于读取
     *
     * <p>🔴 这一次调用<b>同时</b>是一笔计量：内部会落一行 {@code meter_kind='INTENT'}
     * 的流水（§11.14.1 判据 3）。调用方<b>不要</b>再自己补一行，
     * 那会让同一次点击在账单上出现两次。
     *
     * <p>🔴 存储器不支持 presign 时（DB / LOCAL / FTP / SFTP，§1.9 B10）本方法<b>不抛</b>，
     * 而是<b>当场回落</b>：铸一枚短时效、一次一签、与 {@code (configId, path)} 绑死的中转令牌，
     * 返回「中转路由 + {@code ?relay_token=…}」，同时 {@code presigned = false}。
     * 调用方<b>不要</b>自己 catch {@link UnsupportedOperationException} 再兜一个裸 url ——
     * 裸 url 在那条 {@code @PermitAll} 的路由上就是<b>跨租户匿名可下载</b>（缺陷 #111）。
     * 回落做在签发这一处，是为了让「发一个没有令牌的中转地址」在结构上不可能。
     *
     * <p>⚠️ 回落那一支<b>不落任何行</b>——那是能力回落，不是一次失败的签发；
     * 真实字节数由中转路由在拷完之后记成 {@code RELAY}，比这里能给的意图值更准。
     * 所以「调一次就有一行」只对 {@code presigned = true} 成立。
     *
     * @param url               完整的文件访问地址
     * @param expirationSeconds 访问有效期，单位秒；会被夹进 {@code [60, 300]}，实际生效值见返回对象
     * @param context           计量上下文，至少要给出 {@code action}
     * @return 签名地址 + presign 唯一号 + 实际生效的有效期 + 是否为对象存储直链
     */
    FilePresignedGetRespDTO presignGetUrl(@NotEmpty(message = "URL 不能为空") String url,
                                          Integer expirationSeconds,
                                          @Valid @NotNull(message = "计量上下文不能为空") FileUsagePresignContext context);

}
