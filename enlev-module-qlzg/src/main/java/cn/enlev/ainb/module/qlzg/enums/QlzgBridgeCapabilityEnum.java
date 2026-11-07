package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * LocalBridge 的五项本机能力，以及每一项在 Web 端的降级去向（方案 §9.6 / §13.4.4 第 2 条）
 *
 * <h3>🔴 这一份枚举就是 D14 ① 那句「契约签名一致」的载体</h3>
 * 桌面端（I23，Electron）与 Web 端调的是<b>同一组</b> {@code /qlzg/bridge/**} 端点、
 * 收的是<b>同一个</b> {@code QlzgBridgeCapabilityRespVO}。差别只在 {@code nativeSupported}
 * 与客户端拿到它之后走哪条路：I23 之前恒为 {@code false}，客户端照着
 * {@link #getDegradeEndpoint()} 去调已有的那个端点；I23 之后桌面端把它翻成 {@code true}，
 * 而<b>后端一行不改</b>（D14 ③）。
 *
 * <h3>🔴 降级去向不是「都返回不支持」，五项各不相同</h3>
 * 方案 §13.4.4 那张表把 Web 降级版逐个写明了：{@code webkitdirectory} / 服务端抽取 /
 * 分片直传 / 提示装中间件 / 浏览器下载。其中 {@link #LOCAL_EXTRACT} 尤其不能写成「不支持」——
 * 服务端抽取（Tika，I1-d 已落地）是<b>真能干</b>的，只是干在本机还是服务端的差别。
 * 把五项一律答成「当前端不支持」的后果是：评估师在 Web 端连资料正文都抽不出来，
 * 而实际上那个功能一直好好的，只是入口被这句答复挡住了。
 *
 * <h3>🔴 {@link #SIGN_WITH_UKEY} 的理由必须点名 I30，不能写成「请用桌面端」</h3>
 * 签章随 {@code sign} 模块在 I30 才定义（D14 ②：MVP 根本没有 {@code SignProvider}），
 * 而 I23 的桌面端<b>排在 I30 之后</b>（§15.2 I23 行）。所以这一项在 MVP 期
 * 装桌面端也没有——答复里若写「请用桌面端」，用户装完发现还是没有，
 * 而这句话是从我们自己的接口里出来的。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgBridgeCapabilityEnum {

    /**
     * 整目录扫入。Web 降级版 = {@code <input webkitdirectory>}，I1-f-3 已落地
     * （前端 {@code views/qlzg/material/folderFlatten.ts}）
     */
    DIRECTORY_SCAN("directory-scan", "整目录扫入",
            "webkitdirectory", "浏览器目录选择器",
            "/admin-api/qlzg/material/prepare",
            "本机目录枚举要桌面端（I23）。Web 端用 <input webkitdirectory> 选整个文件夹，"
                    + "浏览器会把 webkitRelativePath 填好，前端拍平成清单后调 /qlzg/material/prepare —— "
                    + "后端看到的与桌面端扫出来的是同一个请求，所以这一项在 Web 端是可用的，不是「不支持」。"),

    /**
     * 本地 OCR + 解析 + 抽字段。Web 降级版 = <b>服务端</b>抽取（Tika，I1-d）
     */
    LOCAL_EXTRACT("local-extract", "本地抽取（OCR + 解析 + 抽字段）",
            "server-extract", "服务端抽取",
            "/admin-api/qlzg/material/re-extract",
            "在本机抽取要桌面端（I23），它的价值是几百份扫描件根本不必上传、只回传几百字节的脱敏字段。"
                    + "Web 端的降级不是「不支持」而是服务端抽取：资料已经上传，"
                    + "调 /qlzg/material/re-extract 由服务端跑 Tika，结果落 qlzg_material.text_content。"
                    + "两者的差别是文件搬不搬运，不是能不能抽。"),

    /**
     * 分片上传（片号 + 总片数 + 逐片 SHA256）。Web 降级版 = presign 单次直传
     */
    CHUNK_UPLOAD("chunk-upload", "分片流式上传",
            "presign-put", "预签名单次直传",
            "/admin-api/qlzg/material/prepare",
            "分片与断点续传要桌面端（I23）。Web 端走 presign-put 单次直传：/qlzg/material/prepare "
                    + "签发地址，浏览器 PUT 字节直连对象存储、不过服务端堆（D10 ⑥ 验的就是这一条）。"
                    + "代价是传到一半断网要整份重传 —— MVP 接受这个代价，"
                    + "因为直传 1 GB 本身是通的（D10 ①），而断点续传是体验项不是能力项。"),

    /**
     * UKey 签章（PKCS#11 + SM2 国密）。🔴 MVP 没有任何降级实现
     */
    SIGN_WITH_UKEY("sign-with-ukey", "UKey 硬件签章",
            "none", "无",
            null,
            "签章功能在 I30 才定义（连同 SignProvider 接口本身），MVP 期没有任何实现 —— "
                    + "注意这不是「装了桌面端就有」：桌面端在 I23，而 I23 刻意排在 I30 之后，"
                    + "因为一个没有任何实现的接口不是抽象、是占位符（D14 ②）。"
                    + "MVP 的合规路径是客户自己打印、手签、盖章：《资产评估法》第 28 条下这是完整的执业动作。"),

    /**
     * 本机文件直读（用本机 Office 打开，不走对象存储）。Web 降级版 = 浏览器下载
     */
    REPORT_FILE("report-file", "本机文件直读（调起本机 Office）",
            "browser-download", "浏览器下载",
            "/admin-api/qlzg/report/word-url",
            "调起本机 Word / WPS 要桌面端（I23）。Web 端调 /qlzg/report/word-url 拿 presign-get 直链，"
                    + "浏览器直接下载、不过服务端堆，然后用户自己双击打开。"
                    + "差别只在「少一次落盘」，产物是同一份字节、同一个 sha256。"),
    ;

    /** 端点路径的最后一段，也是能力码。🔴 与 §9.6 那张表逐字一致 */
    private final String capability;
    private final String description;

    /**
     * Web 降级方式的机器码
     *
     * <p>🔴 {@code none} 只有 {@link #SIGN_WITH_UKEY} 一个取值。客户端要按它分支，
     * 所以它必须是稳定的枚举串而不是那句中文理由
     */
    private final String degradeTo;
    private final String degradeToName;

    /**
     * 降级要调的那个<b>已有</b>端点；{@code null} = 没有降级实现
     *
     * <p>🔴 这一列是「后端不为桌面端改一行代码」（D14 ③）能成立的原因：
     * 降级指向的全是 I1 / I6 已经落地并且已经端到端验过的端点，
     * bridge 自己<b>不</b>再实现一遍同样的事 —— 实现两遍就有两个真相，
     * 而「两个上传入口」正是 §11.1.1 三轮要求 2 花力气合并掉的东西
     */
    private final String degradeEndpoint;

    /** 人读的理由。🔴 必须说清「该做什么」，不能只说「不行」 */
    private final String reason;

}
