package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.module.qlzg.enums.QlzgMappingBoundByEnum;
import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code qlzg_template.field_mapping} 与 {@code qlzg_template_version.field_mapping_snapshot}
 * 两列共用的<b>那一个</b> JSON 形状
 *
 * <h3>🔴 形状：{@code {"version":1,"entries":[{…}]}}</h3>
 * <pre>
 * {"version": 1,
 *  "entries": [{"placeholder": "{{building_area}}", "sign": "",
 *               "fieldKey": "building_area", "boundBy": "AUTO_KEY",
 *               "confirmed": true, "unmappedReason": null}]}
 * </pre>
 *
 * <h3>🔴 为什么带 {@code version}，而两列都是 {@code json} 类型</h3>
 * 这两列的内容要活 <b>30 年</b>（§11.17.8：归档时整份快照进 {@code qlzg_archive}）。
 * 三十年里这个形状一定会改 —— 而 {@code field_mapping_snapshot} 是<b>冻结</b>的，
 * 发布之后不再有机会跟着改。没有 {@code version} 键的话，
 * 2056 年读到一份 2026 年的快照，程序只能<b>猜</b>它是哪一版形状，
 * 而猜错的表现是「映射全丢、报告渲染成一堆空白」，不是报错。
 * 🔴 这一条与 {@code QlzgSectionSchema#schemaVersion()} 是同一个纪律的两个落点。
 *
 * <h3>🔴 为什么 {@code entries} 是<b>数组</b>而不是 {@code {占位符: 字段}} 的对象</h3>
 * 对象写法更短，但它<b>存不下三样东西</b>：
 * <ul>
 * <li>{@code boundBy} / {@code confirmed} / {@code unmappedReason} ——
 *     §11.17.3 的第 ①② 条 UX 硬要求全靠它们（可单条撤销、未映射须填原因）；</li>
 * <li>🔴 <b>同一个占位符出现多次</b>：{@code {{total_price}}} 在四十页里出现 3 次，
 *     而设计器要能指到<b>具体哪一处</b>（{@code placeholder} + 位置）。
 *     对象写法下三处会塌成一个键；</li>
 * <li>顺序。评估师在面板上看到的顺序应当是<b>文档里的顺序</b>，
 *     而 MySQL 的 {@code json} 列<b>不保序</b>（它会按键重排 ——
 *     与 {@code ext_json} 那条同一个坑，见 I29 的记录）。</li>
 * </ul>
 *
 * <h3>🔴 键名一律用<b>小驼峰</b>，而 {@code @JsonAlias} 同时收下划线</h3>
 * 库里已经写进去的 JSON 改不了（冻结列），所以<b>读</b>要宽容；
 * 而<b>写</b>只有一种形状，否则同一个事实在库里存在两种写法，
 * 30 年后没人知道该按哪一种解释。
 *
 * @author 走进新时代
 */
@Data
public class QlzgFieldMapping {

    /**
     * 🔴 当前形状版本号。改形状时<b>必须</b>递增，且旧版要仍能读，见类注释
     */
    public static final int CURRENT_VERSION = 1;

    private int version = CURRENT_VERSION;

    private List<Entry> entries = new ArrayList<>();

    /**
     * 一条映射
     *
     * <p>🔴 {@link #fieldKey} 为空 = <b>未映射</b>，而按 §11.17.3 第 ② 条，
     * 未映射<b>不禁止发布</b>，但必须填 {@link #unmappedReason}。
     * 那条「原因」不是形式主义：它进 {@code closure_detail}，
     * 而 30 年后翻档案的人要能回答「当年为什么这一处是空的」
     */
    @Data
    public static class Entry {

        /**
         * 占位符原文，<b>含花括号与语法符号</b>（{@code {{#case_table}}}）
         *
         * <p>🔴 存原文而不是存名字：这是与 {@code QlzgPlaceholder#source()} 的<b>连接键</b>，
         * 而 {@code source} 对跨 run 拆裂的占位符返回的是<b>合并后</b>的串，
         * 两边必须是同一个串才连得上
         */
        private String placeholder;

        /**
         * 语法符号，取值见 {@code QlzgPlaceholder#sign()}（空串 = 标量）。
         * 🔴 存下来是为了让闸 B 能<b>静态</b>判出「结构件用错了符号」，
         * 而不必等一次真渲染
         */
        private String sign;

        /**
         * 绑到的 {@code field_key}；空 = 未映射
         */
        @JsonAlias("field_key")
        private String fieldKey;

        /**
         * 怎么绑上的，取值见 {@link QlzgMappingBoundByEnum}
         */
        @JsonAlias("bound_by")
        private String boundBy;

        /**
         * 🔴 人工确认过了吗。仅对 {@link QlzgMappingBoundByEnum#needsConfirmation()}
         * 为 {@code true} 的那一类有意义（{@code AUTO_SIMILAR}），
         * 未确认时闸 B 阻断，理由见那个枚举的类注释
         */
        private Boolean confirmed;

        /**
         * 未映射的原因，{@link #fieldKey} 为空时<b>必填</b>
         */
        @JsonAlias("unmapped_reason")
        private String unmappedReason;

        public boolean isMapped() {
            return fieldKey != null && !fieldKey.isBlank();
        }

        public boolean isConfirmed() {
            return Boolean.TRUE.equals(confirmed);
        }

        public QlzgMappingBoundByEnum boundByEnum() {
            return QlzgMappingBoundByEnum.of(boundBy);
        }
    }

    public static QlzgFieldMapping empty() {
        return new QlzgFieldMapping();
    }

    /**
     * 从 {@code json} 列读回来的 {@code Map} 还原
     *
     * @param raw 可空（草稿模板从没跑过解析时两列都是 NULL）
     * @return 永不为 {@code null}；形状不认识时返回一份<b>空映射</b>而不是抛异常 ——
     *         🔴 抛异常的话「一份 2031 年形状的快照」会让模板详情页<b>整个打不开</b>，
     *         而正确的表现是「映射面板是空的，请重新跑一次解析」
     */
    public static QlzgFieldMapping fromMap(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            return empty();
        }
        QlzgFieldMapping mapping = JsonUtils.convertObject(raw, QlzgFieldMapping.class);
        if (mapping == null) {
            return empty();
        }
        if (mapping.version <= 0) {
            mapping.version = CURRENT_VERSION;
        }
        if (mapping.entries == null) {
            mapping.entries = new ArrayList<>();
        }
        return mapping;
    }

    /**
     * 写成 {@code json} 列要的 {@code Map}
     *
     * <p>🔴 必须走这条路，<b>不能</b>用 {@code LambdaUpdateWrapper#set} 直接塞一个对象：
     * wrapper 的 {@code set()} 不带 typeHandler 映射，{@code Map} 会被当普通参数绑进去，
     * 写进 {@code json} 列的是它的 {@code toString}（{@code {a=1}}），MySQL 会拒掉它。
     * 见 {@code QlzgTemplateMapper} 类注释里那一段
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> toMap() {
        return JsonUtils.convertObject(this, Map.class);
    }

    /**
     * 按占位符原文找那一条
     *
     * @return 找不到时返回 {@code null}（调用方按「未映射」处理）
     */
    public Entry entryOf(String placeholder) {
        if (placeholder == null) {
            return null;
        }
        for (Entry entry : entries) {
            if (placeholder.equals(entry.getPlaceholder())) {
                return entry;
            }
        }
        return null;
    }

    public String fieldKeyOf(String placeholder) {
        Entry entry = entryOf(placeholder);
        return entry == null ? null : entry.getFieldKey();
    }

    public QlzgFieldMapping put(Entry entry) {
        Entry existing = entryOf(entry.getPlaceholder());
        if (existing != null) {
            entries.set(entries.indexOf(existing), entry);
        } else {
            entries.add(entry);
        }
        return this;
    }

    /**
     * 全部<b>已映射</b>的 {@code field_key}，按首次出现顺序去重
     *
     * <p>🔴 这就是闸 B ②（反向）的右项：「品类必填字段在不在模板里有位置」
     * 问的正是这个集合含不含那个字段
     */
    public List<String> mappedFieldKeys() {
        List<String> keys = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.isMapped() && !keys.contains(entry.getFieldKey())) {
                keys.add(entry.getFieldKey());
            }
        }
        return keys;
    }

    /**
     * 未映射的条数 —— §11.17.3 第 ② 条那个「未映射 &gt; 0 就要填原因」的左项
     */
    public int unmappedCount() {
        int count = 0;
        for (Entry entry : entries) {
            if (!entry.isMapped()) {
                count++;
            }
        }
        return count;
    }

    public static Entry of(String placeholder, String sign, String fieldKey,
                           QlzgMappingBoundByEnum boundBy, boolean confirmed) {
        Entry entry = new Entry();
        entry.setPlaceholder(placeholder);
        entry.setSign(sign);
        entry.setFieldKey(fieldKey);
        entry.setBoundBy(boundBy == null ? null : boundBy.getBoundBy());
        entry.setConfirmed(confirmed);
        return entry;
    }

}
