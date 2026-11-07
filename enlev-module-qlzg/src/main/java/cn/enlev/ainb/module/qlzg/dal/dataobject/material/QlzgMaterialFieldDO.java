package cn.enlev.ainb.module.qlzg.dal.dataobject.material;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 从资料抽取的结构化字段 DO —— {@code qlzg_material_field}
 *
 * <h3>🔴 {@link #confirmed} 是闸 A 的前置：未确认的抽取值不得进 {@code qlzg_report_field}</h3>
 * 这一条不是「建议人工过一眼」，是<b>唯一</b>的防线：OCR / AI 把「建筑面积 128.56 ㎡」
 * 读成「128.96 ㎡」时没有任何机制会发现 —— 数字合法、单位对得上、量级也正常。
 * 让它直接进报告字段，等于把一次识别错误变成一份盖章的评估报告。
 *
 * <p>🔴 所以 {@code confirmed} 没有「批量确认」入口，与 {@code GATE_C_REDLINE}
 * 拒绝「一键全部采纳」是同一条纪律的两个落点。
 *
 * <h3>🔴 三列存值（str / num / date），一个 key 只填其中一列</h3>
 * 与 {@code qlzg_subject_index} 同构。不合并成一列 {@code varchar} 的理由也一样：
 * 「面积 > 100」这种判定要能用 SQL 表达，塞进字符串就得让规则引擎去解析，
 * 那正是 §1.6 铁律 1 要防的事。
 *
 * <h3>🔴 没有 {@code extJson} 字段</h3>
 * 本表不在 {@code ext_json} 的五张表清单里（脚本 03 头部约定 4）。
 * 抽取字段是平台定义的结构化事实，机构自定义属性挂在资料行本身。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_material_field", autoResultMap = true)
@KeySequence("qlzg_material_field_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgMaterialFieldDO extends TenantBaseDO {

    /**
     * 抽取来源：人工录入
     */
    public static final String EXTRACT_SOURCE_MANUAL = "MANUAL";

    /**
     * 抽取来源：OCR
     */
    public static final String EXTRACT_SOURCE_OCR = "OCR";

    /**
     * 抽取来源：AI
     */
    public static final String EXTRACT_SOURCE_AI = "AI";

    private Long id;

    /**
     * 所属资料，关联 {@code qlzg_material.id}
     */
    private Long materialId;

    /**
     * 字段 key
     *
     * <p>🔴 与 {@code qlzg_category.param_schema} 的 {@code key} 同一个码空间 ——
     * 抽取出来的 {@code building_area} 要能直接落到 {@code qlzg_subject.attrs.building_area}，
     * 中间不允许有一次「名字对不上同一个东西」的映射。
     * 脚本 06 的自检 4.5 就是在守这个闭包。
     */
    private String fieldKey;

    private String fieldValueStr;

    /**
     * 数值值。🔴 全程 {@link BigDecimal}，不用 double（D5）
     */
    private BigDecimal fieldValueNum;

    private LocalDate fieldValueDate;

    /**
     * 所在页码 → {@code qlzg_provenance.locator}
     */
    private Integer pageNo;

    /**
     * 🔴 页内坐标，前端高亮定位用
     *
     * <p>溯源要能「点一下就跳到原文那一块」，否则「八类溯源」在用户眼里只是一段文字，
     * 而一段文字是没法核对的。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> bbox;

    /**
     * 抽取来源：{@link #EXTRACT_SOURCE_MANUAL} / {@link #EXTRACT_SOURCE_OCR} / {@link #EXTRACT_SOURCE_AI}
     *
     * <p>🔴 {@code MANUAL} 时 {@link #confirmed} 应当直接为 1：人工录入本身就是确认动作。
     * 让录入人再点一次「确认」是在制造无意义的点击，而它会让「未确认」这个状态失去信号价值。
     */
    private String extractSource;

    /**
     * 抽取置信度。🔴 {@code MANUAL} 下为 NULL，理由同
     * {@code QlzgMaterialDO#classifyConfidence}
     */
    private BigDecimal confidence;

    /**
     * 🔴 是否已人工确认，见类注释
     */
    private Boolean confirmed;

    /**
     * 确认人（{@code system_users.id}）
     *
     * <p>🔴 与 {@link #confirmedAt} 一起构成「责任落到人」（法第 26 条）。
     * 只有 {@code confirmed=1} 而没有这两列，就无法回答「谁把这个数放进报告的」。
     */
    private Long confirmedBy;

    private LocalDateTime confirmedAt;

}
