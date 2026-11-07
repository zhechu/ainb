package cn.enlev.ainb.module.infra.enums.metering;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 计量方向：{@code infra_file_usage_log.direction}。
 *
 * <p>与 {@link FileUsageActionEnum} 拆成两列的理由见那个枚举的类注释。
 * 这里只补一件容易踩的事：
 *
 * <h3>🔴 {@link #NA} 不是「忘了填」</h3>
 * {@code CONVERT} 与 {@code OCR} 发生在平台内部，字节既不进来也不出去——转换产物落盘时
 * 已经由 {@code EXPORT} 那一行计过了。所以 {@code direction='NA'} 的行<b>不参与任何一个
 * 流量口径</b>，只参与「次数 / 页数」口径。
 *
 * <p>这就是 DDL 里 {@code direction} 有 {@code NOT NULL DEFAULT 'NA'} 的原因：
 * 若让它可空，「查下行流量」的条件就得写成 {@code direction='OUT' OR direction IS NULL}
 * ——而漏掉后半句的表现是账单少一块且不报错。列上给了默认值，SQL 就能干干净净地写
 * {@code direction='OUT'}。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum FileUsageDirectionEnum {

    /** 上行：客户端 → 平台（资料上传、查勘拍照） */
    IN("IN", "上行"),

    /** 下行：平台 → 客户端（报告下载、在线预览、案例证据查看） */
    OUT("OUT", "下行"),

    /** 无方向：平台内动作（格式转换、OCR）。🔴 不计入任何流量口径 */
    NA("NA", "无方向"),
    ;

    private final String direction;
    private final String description;

    /**
     * 反查
     *
     * @return 认不出来返回 {@code null}。🔴 刻意不兜底到 {@link #NA}：
     *         {@code NA} 的语义是「这个动作本来就没有方向」，拿它兜底一个拼错的取值，
     *         等于把一笔本该计费的流量悄悄挪出所有口径。
     */
    public static FileUsageDirectionEnum of(String direction) {
        for (FileUsageDirectionEnum item : values()) {
            if (item.direction.equals(direction)) {
                return item;
            }
        }
        return null;
    }

}
