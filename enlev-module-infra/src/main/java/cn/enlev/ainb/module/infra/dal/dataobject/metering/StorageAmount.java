package cn.enlev.ainb.module.infra.dal.dataobject.metering;

import lombok.Data;

/**
 * 「某个分组键 → 字节数」的聚合结果
 *
 * <p>不是表，是 {@code FileMapper} 那几个 {@code SUM(size) ... GROUP BY} 查询的 resultType。
 * 两个分组维度（{@code biz_type} / {@code storage}）返回的形状完全一样，
 * 所以共用一个类型，而不是造两个只有一列不同的类。
 * 合计与文件数走的是各自的标量查询（{@code Long}），不经过这个类。
 *
 * <p>🔴 用显式 {@code AS name} / {@code AS bytes} 别名，不靠 {@code map-underscore-to-camel-case}：
 * 别名是查询自己声明的契约，配置项是全局的、别人可以改。
 *
 * @author 走进新时代
 */
@Data
public class StorageAmount {

    /**
     * 分组键
     *
     * 按 {@code biz_type} 分组时是 {@code QLZG_MATERIAL} 这类字符串；
     * 按存储介质分组时是 {@code FileStorageEnum} 的存储值（{@code "20"} 表示 S3），
     * 🔴 刻意返回原始数字而不是在 SQL 里翻译成 {@code "S3"} ——
     * 枚举是 Java 侧的事实源，让 SQL 也维护一份中文名就是第二份拷贝，两边会各自漂移。
     * 找不到对应配置（{@code config_id} 悬空）时为 {@code "-1"}，由调用方归到 UNKNOWN。
     */
    private String name;

    /**
     * 字节数
     *
     * 🔴 SQL 侧一律包了 {@code COALESCE(SUM(size), 0)}：空分组返回的是 NULL 而不是 0，
     * 而 {@code Long} 字段拿到 NULL 之后，调用方少写一个判空就是一个 NPE ——
     * 在一个每天凌晨跑的定时任务里，NPE 的表现是「这个月的存储没采样」，不是「报错」。
     */
    private Long bytes;

}
