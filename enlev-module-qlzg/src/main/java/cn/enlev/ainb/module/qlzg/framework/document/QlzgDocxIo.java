package cn.enlev.ainb.module.qlzg.framework.document;

import com.deepoove.poi.config.Configure;
import org.apache.poi.xwpf.usermodel.XWPFDocument;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * docx 字节与 {@link XWPFDocument} 之间的两个方向，以及 poi-tl 语法约定的唯一读出口
 *
 * <h3>🔴 为什么要单独一个类，而不是各处自己 {@code new XWPFDocument(stream)}</h3>
 * 三个消费者（占位符扫描、闸 B 的渲染预演、I4-d 的成文渲染）都要做同一件事：
 * 从 {@code infra_file} 拿到字节 → 开成文档 → 用完关掉。
 * 各自写的话，漏掉 {@code close()} 的那一处不会立刻出事 ——
 * POI 的 {@code XWPFDocument} 底下是一个 {@code OPCPackage}，
 * 不关就是把 zip 的文件句柄留在进程里。上传几十个模板之后
 * 症状是「打不开新的 docx」，而排查方向会跑到存储上去。
 *
 * <p>🔴 所以这里<b>只提供</b>「开了就必须自己关」的 {@link #open(byte[])}，
 * 不提供「帮你关」的包装方法：一个返回 {@code XWPFDocument} 的方法
 * 配上 try-with-resources 的调用方，是本仓能拿到的最不容易漏的形状。
 *
 * @author 走进新时代
 */
public final class QlzgDocxIo {

    /**
     * 🔴 docx 的 MIME 类型。上传 {@code infra_file} 时要写它，
     * 写错的表现是浏览器把下载下来的模板当成 zip 打开
     */
    public static final String DOCX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    public static final String DOCX_EXTENSION = ".docx";

    private QlzgDocxIo() {
    }

    /**
     * 从字节打开。🔴 调用方<b>必须</b> try-with-resources
     *
     * @throws IOException 字节不是合法的 docx（损坏、其实是 .doc、其实是 zip 别的用途）。
     *                     🔴 这条一定要抛出来而不是返回 {@code null}：
     *                     评估师上传错文件是常事，而「模板解析不出来」与
     *                     「模板里没有占位符」是两种完全不同的处置
     */
    public static XWPFDocument open(byte[] content) throws IOException {
        if (content == null || content.length == 0) {
            throw new IOException("docx 内容为空");
        }
        try (InputStream in = new ByteArrayInputStream(content)) {
            return new XWPFDocument(in);
        }
    }

    /**
     * 写回字节。🔴 本方法<b>不关闭</b>文档，调用方通常还要接着用它
     */
    public static byte[] toBytes(XWPFDocument document) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        document.write(out);
        return out.toByteArray();
    }

    /**
     * poi-tl 的语法配置 —— 扫描器与渲染器<b>共用</b>的唯一读出口
     *
     * <p>🔴 为什么不能让两边各调一次 {@code Configure.createDefault()}：
     * 哪天有人为了躲开与 Word 域代码冲突而把某一边的前后缀改成 {@code ${}}，
     * 扫描器仍按 {@code {{}}} 扫、渲染器按 {@code ${}}} 渲，
     * <b>两边都不报错</b>，而设计器会告诉评估师「占位符全部闭合」，
     * 产出的报告里全是没被替换的 {@code {{字段名}}}。
     * 那是法定文件上的形式瑕疵，评审会直接退回。
     *
     * <p>🔴 每次返回<b>新</b>实例，不缓存：{@code Configure} 的
     * {@code plugin()} / {@code customPolicy()} 是<b>可变</b>的（往内部 Map 里塞），
     * 缓存一个静态单例就等于让「某个调用方加了一条自定义策略」污染全部渲染，
     * 而这种污染跨请求、跨线程，表现是「同一份模板有时渲得出有时渲不出」。
     * 新建的代价是几个小 Map，相对于一次 docx 解析可以忽略。
     *
     * <p>🔴 用的是<b>默认</b>配置，一个字面量都不改。默认里有一条必须知道的性质：
     * {@code ValidErrorHandler} 是 {@code ClearHandler}（实测 {@code Configure} 构造器），
     * 于是<b>模型里缺一个键 → 那个占位符被清空</b>，既不原样留着、也不抛异常。
     * 「忘了给值」因此在预览与正式渲染里都表现为<b>一块空白</b>，而法定报告上的空白
     * 是要被评审会问的。发现它靠的是闸 B 的 ①② 两道静态校验
     * （占位符 ↔ field_key 双向闭合）与出稿期的字段完整性检查，
     * <b>不是靠渲染器</b>，也不是靠渲染后扫残留（清空之后纸上没有残留可扫）。
     *
     * <p>🔴 而<b>类型不匹配</b>走的是另一条路：给 {@code {{#case_table}}} 喂一个 String，
     * 抛的是 {@code RenderException}（里面裹着 {@code ClassCastException}），
     * 它发生在 render 阶段、<b>不经过</b> {@code ValidErrorHandler}，
     * 所以换成 {@code AbortHandler} 也拦不到它、换成 {@code DiscardHandler} 也放不掉它。
     * 这条实测（{@code QlzgDocxRendererTest}）是「渲染模型必须<b>按符号</b>构造」的依据：
     * {@code #} 要 {@code TableRenderData}、{@code @} 要 {@code PictureRenderData}、
     * {@code ?} 要 {@code List}，给错就是整份报告渲不出来。
     */
    public static Configure poiTlConfigure() {
        return Configure.createDefault();
    }

}
