package cn.enlev.ainb.module.qlzg.controller.admin.client.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

/**
 * 管理后台 - 委托方新增 / 修改 Request VO
 *
 * <h3>🔴 {@link #idCardNo} 与 {@link #contactMobile} 是三态，不是「空就不传」</h3>
 * <ul>
 *   <li>{@code null}（前端不提交这个键）= <b>不修改</b>，保留库里已有的密文；</li>
 *   <li>{@code ""}（提交空串）= <b>清空</b>；</li>
 *   <li>非空 = <b>覆盖</b>为新值。</li>
 * </ul>
 *
 * <p>为什么需要三态：{@link QlzgClientRespVO} 返回的是<b>掩码</b>，编辑表单拿不到明文。
 * 若把「null 与空串同等对待」，就再也无法清空一个填错的手机号；
 * 若把「空串当成不修改」，则用户删掉输入框内容点保存，界面上看着清空了、库里还在 ——
 * 这正是那种「用户说系统不听话、日志里一切正常」的 bug。
 *
 * <p>🔴 实现上不能用 {@code BeanUtils.toBean(reqVO, DO)} 一把覆盖，
 * 必须在 Service 里显式判 null。所以这两列<b>不参与</b> DO 的整体更新。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 委托方新增 / 修改 Request VO")
@Data
public class QlzgClientSaveReqVO {

    @Schema(description = "编号，修改时必填", example = "1024")
    private Long id;

    @Schema(description = "委托方名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "杭州启凌资产评估有限公司")
    @NotBlank(message = "委托方名称不能为空")
    @Size(max = 255, message = "委托方名称不能超过 255 个字符")
    private String clientName;

    @Schema(description = "委托方类型，见 QlzgClientTypeEnum", requiredMode = Schema.RequiredMode.REQUIRED, example = "ENTERPRISE")
    @NotBlank(message = "委托方类型不能为空")
    private String clientType;

    @Schema(description = "统一社会信用代码（企业类型）", example = "91330100MA2XXXXX0X")
    @Size(max = 64, message = "统一社会信用代码不能超过 64 个字符")
    private String unifiedSocialCreditCode;

    @Schema(description = "🔴 身份证号。null 不修改 / 空串清空 / 非空覆盖，见类注释", example = "330106199001011234")
    @Size(max = 32, message = "身份证号格式不正确")
    private String idCardNo;

    @Schema(description = "联系人姓名", example = "张三")
    @Size(max = 64, message = "联系人姓名不能超过 64 个字符")
    private String contactName;

    @Schema(description = "🔴 联系电话。null 不修改 / 空串清空 / 非空覆盖，见类注释", example = "13800138000")
    @Size(max = 32, message = "联系电话格式不正确")
    private String contactMobile;

    @Schema(description = "联系地址", example = "浙江省杭州市西湖区")
    @Size(max = 255, message = "联系地址不能超过 255 个字符")
    private String address;

    @Schema(description = "是否同为报告使用人", example = "true")
    private Boolean isReportUser;

    @Schema(description = "备注")
    @Size(max = 500, message = "备注不能超过 500 个字符")
    private String remark;

    @Schema(description = "机构自定义扩展字段，key 集合由 qlzg_field_def（entity_type=QLZG_CLIENT）决定。"
            + "🔴 传 null = 本次不动这一块（更新时旧值保留）；传 {} = 全部清空。"
            + "三态语义与 idCardNo / contactMobile 一致，但实现不同：那两个是「空串清空」"
            + "（因为它们是标量列，MP 的 NOT_NULL 策略写不出 NULL），"
            + "这里是「空对象清空」（{} 本身非 null，能进 UPDATE 的 SET 清单）",
            example = "{\"client_grade\":\"A\"}")
    private Map<String, Object> ext;

}
