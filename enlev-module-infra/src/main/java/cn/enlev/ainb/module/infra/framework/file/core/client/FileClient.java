package cn.enlev.ainb.module.infra.framework.file.core.client;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

/**
 * 文件客户端
 *
 * @author 芋道源码
 */
public interface FileClient {

    /**
     * 获得客户端编号
     *
     * @return 客户端编号
     */
    Long getId();

    /**
     * 上传文件
     *
     * @param content 文件流
     * @param path    相对路径
     * @return 完整路径，即 HTTP 访问地址
     * @throws Exception 上传文件时，抛出 Exception 异常
     */
    String upload(byte[] content, String path, String type) throws Exception;

    /**
     * 删除文件
     *
     * @param path 相对路径
     * @throws Exception 删除文件时，抛出 Exception 异常
     */
    void delete(String path) throws Exception;

    /**
     * 获得文件的内容
     *
     * @param path 相对路径
     * @return 文件的内容
     */
    byte[] getContent(String path) throws Exception;

    // ========== 文件元信息，目前仅 S3 支持 ==========

    /**
     * 🔴 获得文件的字节数（HEAD 一次，不读内容）
     *
     * <p>目前只有 S3 实现了它（一个 HEAD 请求）。另外四种存储（DB / LOCAL / FTP / SFTP）
     * 没有「不读字节就知道大小」的接口 —— 要知道大小就得把文件拉下来，那就等于 {@link #getContent}。
     * 这与 {@link #presignPutUrl} 是同一条能力线，不是缺陷而是物理事实。
     *
     * <p>🔴 它的直接后果是：<b>预签名直传只在 S3 系存储上可用</b>，而直传恰恰是<b>唯一</b>需要
     * 服务端 HEAD 的场景 —— 走 {@code /infra/file/upload} 那条堆内路径时，字节本来就已经在服务端手里了，
     * 直接 {@code content.length} 即可，不需要问存储。
     *
     * <p>🔴 为什么非要问存储，不用前端报的那个数：字节数是<b>上行计量的计费依据</b>。
     * 前端报的数可以被改成 0 来逃计量，而这个逃法<b>不报错、不留日志</b>，
     * 唯一的症状是月底账单少收了钱。
     *
     * @param path 相对路径
     * @return 文件字节数
     */
    default Long getFileSize(String path) {
        throw new UnsupportedOperationException("不支持的操作");
    }

    /**
     * 🔴 以流的方式获得文件内容
     *
     * <p>为什么在 {@link #getContent} 之外还要一个流式变体：Tika 抽正文必须
     * 「直接从对象存储的 InputStream 读，字节不落 {@code byte[]}」——
     * 落 {@code byte[]} 意味着 300 份扫描件同时压在堆上，
     * 而本仓已有的反面教材是 {@code AiKnowledgeDocumentServiceImpl} 里那个 {@code ByteArrayResource}。
     *
     * <p>⚠️ <b>默认实现仍然是整份进堆的</b>（用 {@code getContent} 的结果包一层
     * {@code ByteArrayInputStream}）：DB / LOCAL / FTP / SFTP 没有流式读接口。
     * 🔴 「加了个流式 API」并不等于「真的流式」，实际做到流式的<b>只有 {@code S3FileClient}</b>。
     * 而那四种存储本来也不支持预签名直传，它们的堆内压力在上传那一刻就已经发生过了，
     * 这里再包一层不会让情况变得更糟。
     *
     * <p>🔴 调用方<b>必须</b>用 try-with-resources：S3 的实现返回的是架在 HTTP 连接上的流，
     * 不关就把连接漏出池外；抽几十份之后池子耗尽，症状是「抽取任务全部超时」，
     * 而对象存储本身一切正常 —— 排查方向会完全跑偏。
     *
     * @param path 相对路径
     * @return 文件内容的输入流
     */
    default InputStream getContentStream(String path) throws Exception {
        return new ByteArrayInputStream(getContent(path));
    }

    // ========== 文件签名，目前仅 S3 支持 ==========

    /**
     * 获得文件预签名地址，用于上传
     *
     * @param path 相对路径
     * @return 文件预签名地址
     */
    default String presignPutUrl(String path) {
        throw new UnsupportedOperationException("不支持的操作");
    }

    /**
     * 生成文件预签名地址，用于读取
     *
     * <p>🔴 {@code presignId} 是这次签发的关联号（§1.9 坑 P2 的第 ③ 招）。
     * 传 {@code null} 表示「这次签发不参与流量对账」——
     * 目前只有两处这么调：上传完成后回给前端的那个访问地址，以及
     * {@code S3FileClient#upload} 自己的返回值。它们都不是「一次下载」。
     *
     * @param url 完整的文件访问地址
     * @param expirationSeconds 访问有效期，单位秒；空则用实现自己的默认值
     * @param presignId 关联号，允许空
     * @return 文件预签名地址
     */
    default String presignGetUrl(String url, Integer expirationSeconds, String presignId) {
        throw new UnsupportedOperationException("不支持的操作");
    }

}
