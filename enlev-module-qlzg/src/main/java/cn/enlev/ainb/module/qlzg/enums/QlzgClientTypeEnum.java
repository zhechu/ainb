package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 委托方类型：{@code qlzg_client.client_type}
 *
 * <h3>🔴 为什么 {@link #COURT} 要单独立一个值，而不是并进 {@link #GOVERNMENT}</h3>
 * 司法鉴定业务的委托方是法院，而它的执业口径与政府委托<b>不一样</b>：
 * 承诺函的措辞、资料清单里的「裁定书」项、以及查勘时间与设备记录的可质询性
 * （§11.1.5 那条「EXIF 可伪造，一律以服务端接收时间为准，留痕而不是采信」的纪律
 * 在司法场景下才会真被人问）。
 * 并进 GOVERNMENT 的话，这些差异只能靠 {@code ext_json} 里一个机构自定义字段表达，
 * 而 {@code ext_json} 不可索引、规则引擎永远读不到它（§11.20.4 铁律 1）——
 * 于是「司法项目必须做某件事」这条规则在技术上写不出来。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgClientTypeEnum {

    /** 个人。🔴 {@code id_card_no} 列级加密存，且不进日志 */
    PERSON("PERSON", "个人"),

    /** 企业。统一社会信用代码落在 {@code unified_social_credit_code} */
    ENTERPRISE("ENTERPRISE", "企业"),

    /** 政府 */
    GOVERNMENT("GOVERNMENT", "政府"),

    /** 🔴 法院（司法鉴定委托方）。见类注释：与政府委托的执业口径不同，不能合并 */
    COURT("COURT", "法院"),
    ;

    private final String type;
    private final String description;

    public static QlzgClientTypeEnum of(String type) {
        for (QlzgClientTypeEnum item : values()) {
            if (item.type.equals(type)) {
                return item;
            }
        }
        return null;
    }

}
