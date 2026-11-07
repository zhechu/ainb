package cn.enlev.ainb.module.qlzg.controller.admin.client.vo;

import cn.enlev.ainb.framework.desensitize.core.slider.annotation.IdCardDesensitize;
import cn.enlev.ainb.framework.desensitize.core.slider.annotation.MobileDesensitize;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 管理后台 - 委托方 Response VO
 *
 * <h3>🔴 {@link #idCardNo} 与 {@link #contactMobile} 一律脱敏返回，没有「查看完整值」的端点</h3>
 * 脱敏发生在 <b>Jackson 序列化</b>那一步（{@code @DesensitizeBy} 里嵌了
 * {@code @JsonSerialize(using = StringDesensitizeSerializer.class)}），
 * 所以它同时挡住了三条泄露路径：浏览器、网络抓包、以及 {@code infra_api_access_log.response_body}
 * —— {@code ApiAccessLogFilter} 抓的是<b>已经写出去</b>的字节，那时值已经是掩码了。
 *
 * <p>🔴 反过来，若在 DO 上打这两个注解是<b>无效</b>的：DO 不是响应体，
 * 而且它还会让「服务层拿明文做等值查重」这条路径一起被掩掉。
 * 脱敏注解只该出现在 RespVO 上。
 *
 * <p>🔴 不提供「按 id 取完整身份证号」的端点。理由不是省事，是这一类读取<b>本身就应当留痕</b>：
 * 《个人信息保护法》第 51 条要求的是访问控制 + 可追溯，一个只有 {@code @PreAuthorize} 的明文端点
 * 只做到了前者 —— 它能回答「谁有权看」，回答不了「谁在什么时候为了哪个项目看了」。
 * 要做就得连审计日志一起做，那是独立的一件事，不该顺手塞进 CRUD。
 *
 * <p>⚠️ 因此编辑表单的行为是：这两个输入框<b>留空表示不修改</b>，
 * 占位符显示掩码值，要改就整串重输。契约见 {@link QlzgClientSaveReqVO}。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 委托方 Response VO")
@Data
public class QlzgClientRespVO {

    @Schema(description = "编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long id;

    @Schema(description = "委托方名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "杭州启凌资产评估有限公司")
    private String clientName;

    @Schema(description = "委托方类型，见 QlzgClientTypeEnum", requiredMode = Schema.RequiredMode.REQUIRED, example = "ENTERPRISE")
    private String clientType;

    @Schema(description = "委托方类型的中文描述，由 QlzgClientTypeEnum 给出。"
            + "🔴 与 QlzgProjectRespVO#statusDescription、QlzgSubjectRespVO#subjectTypeDescription "
            + "是同一条纪律：中文映射只有枚举这一份事实源，前端再存一份就是第二份拷贝，"
            + "而它漂移时界面上显示的是裸的 ENTERPRISE，不报错", example = "企业")
    private String clientTypeDescription;

    @Schema(description = "统一社会信用代码（企业类型）", example = "91330100MA2XXXXX0X")
    private String unifiedSocialCreditCode;

    @Schema(description = "🔴 身份证号，脱敏返回", example = "330106**********34")
    @IdCardDesensitize
    private String idCardNo;

    @Schema(description = "联系人姓名", example = "张三")
    private String contactName;

    @Schema(description = "🔴 联系电话，脱敏返回", example = "138****8000")
    @MobileDesensitize
    private String contactMobile;

    @Schema(description = "联系地址", example = "浙江省杭州市西湖区")
    private String address;

    @Schema(description = "是否同为报告使用人（→ R21 委托人及使用人非空）", example = "true")
    private Boolean isReportUser;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "机构自定义扩展字段的<b>原始值</b>。🔴 显示名与可选值从 "
            + "GET /qlzg/field-def/list?entityType=QLZG_CLIENT 取，渲染顺序按那份清单的 sort 排"
            + "（ext_json 是 MySQL 的 json 列，存储时会重排键序）。库里没有值时是 {}，不是 null",
            example = "{\"client_grade\":\"A\"}")
    private Map<String, Object> ext;

}
