package cn.enlev.ainb.module.infra.enums.metering;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 计量动作：{@code infra_file_usage_log.action}。
 *
 * <h3>🔴 为什么动作与方向是两个枚举，不是一个</h3>
 * 方案 §10.8 记着 V4 犯的错：V4 用单列 {@code usage_type}，取值 {@code UPLOAD_IN} /
 * {@code DOWNLOAD_OUT} / {@code PREVIEW_OUT}——把「做了什么」和「字节往哪走」塞进同一个枚举。
 * 后果是组合爆炸：要表达「上行的转换产物」就得再加一个值，而 {@code CONVERT} 与 {@code OCR}
 * 根本没有方向（{@link FileUsageDirectionEnum#NA}），于是枚举里出现一批方向位恒为空的取值。
 *
 * <p>拆成两列之后，出账口径可以直接按列聚合，不用解析字符串：
 * <ul>
 *   <li>下行流量 = {@code action IN ('DOWNLOAD','PREVIEW') AND direction='OUT'}（§11.14.1）</li>
 *   <li>上行流量 = {@code action='UPLOAD' AND direction='IN'}</li>
 *   <li>转换次数 = {@code action='CONVERT'}，🔴 <b>按次不按字节</b>——LibreOffice / Gotenberg
 *       是 CPU 密集型，100 页转一次的成本远高于 1 页转 100 次（§10.8 维度 ③）</li>
 * </ul>
 *
 * <p>⚠️ 加取值是<b>商业决定，不是重构</b>：§11.14.1 判据 6 要求「新增一个取值必须同时出现在
 * 采集点表里」，因为每个动作都要单独定价。悄悄加一个没人定价的动作，表现是账单上少一块、
 * 且不报错。
 *
 * <h3>🔴 {@link #getDefaultDirection()} 存在的原因：DDL 的默认值会静默吃掉一个漏填</h3>
 * {@code direction} 列是 {@code NOT NULL DEFAULT 'NA'}，这个默认值是为了让下行流量的 SQL
 * 能干净地写成 {@code direction='OUT'}（而不是 {@code ='OUT' OR IS NULL}）。
 * 但它有个副作用：调用方忘了填 {@code direction}，一行 {@code DOWNLOAD} 会安安静静地落成
 * {@code NA}，于是这笔流量既不在下行、也不在上行，<b>账单上凭空少一块，而且没有任何一处报错</b>。
 * 所以「动作 → 默认方向」的对应关系写在这里，由 Service 在漏填时补上：
 * 这是从 {@code action} 推导出来的确定值，不是猜的。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum FileUsageActionEnum {

    /** 资料上传。🔴 直传完成后由 {@code confirm-upload} 用 HEAD 取真实 size，不信前端报的数 */
    UPLOAD("UPLOAD", "上传", FileUsageDirectionEnum.IN),

    /** 下载。直下时记的是签发意图（{@link FileUsageDirectionEnum} + {@link FileUsageMeterKindEnum#INTENT}） */
    DOWNLOAD("DOWNLOAD", "下载", FileUsageDirectionEnum.OUT),

    /**
     * 在线预览。
     *
     * <p>🔴 与 {@link #DOWNLOAD} 字节数相同，但<b>必须单独一个动作</b>：委托方反复看 vs
     * 一次性取件，商业含义不同，分开才能定价（§11.14.1）。
     */
    PREVIEW("PREVIEW", "预览", FileUsageDirectionEnum.OUT),

    /** 报告导出。🔴 这是「一份」的计量锚点——渲染完成、写对象存储成功之后才落行 */
    EXPORT("EXPORT", "导出", FileUsageDirectionEnum.OUT),

    /** Word → PDF 转换。🔴 {@code direction='NA'}，产物字节已由 {@link #EXPORT} 计过，不重复计入下行 */
    CONVERT("CONVERT", "格式转换", FileUsageDirectionEnum.NA),

    /** OCR / 多模态识别。按次 + 按页（{@code page_count}），且含 token 成本，与 agent_usage_log 联合出账 */
    OCR("OCR", "文字识别", FileUsageDirectionEnum.NA),
    ;

    private final String action;
    private final String description;

    /**
     * 这个动作天然的方向
     *
     * <p>🔴 {@link #EXPORT} 记 {@code OUT} 而不是 {@code NA}：导出的产物是要发给委托方的，
     * 字节确实出了平台。它与 {@link #CONVERT} 的区别正在这里 —— 转换产物留在对象存储里，
     * 真正出去的那一次由 {@code EXPORT} 或 {@code DOWNLOAD} 计。
     */
    private final FileUsageDirectionEnum defaultDirection;

    public static FileUsageActionEnum of(String action) {
        for (FileUsageActionEnum item : values()) {
            if (item.action.equals(action)) {
                return item;
            }
        }
        return null;
    }

}
