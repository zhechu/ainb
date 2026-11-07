package cn.enlev.ainb.module.qlzg.controller.admin.client.vo;

import cn.enlev.ainb.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

import static cn.enlev.ainb.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;

/**
 * 管理后台 - 委托方分页 Request VO
 *
 * <h3>🔴 没有「身份证号 / 联系电话」两个查询条件</h3>
 * 这两列是<b>列级加密</b>存的（{@code EncryptTypeHandler}，AES/ECB）。
 * 加密只发生在<b>参数绑定</b>那一步，而 {@code LambdaQueryWrapperX.like} 拼的是
 * {@code #{ew.paramNameValuePairs.MPGENVAL1}}，<b>不过</b> typeHandler ——
 * 于是明文拿去比密文，永远查不到。
 *
 * <p>更糟的是它<b>不报错</b>：接口返回 200、{@code list} 为空、{@code total} 为 0，
 * 用户看到的是「这个客户不存在」，而实际是「这个功能根本没实现」。
 * 所以这里<b>刻意不提供</b>这两个筛选框 —— 前端也不该渲染它们。
 *
 * <p>等值查询可以做（AES/ECB 是确定性的，服务层先 {@code EncryptTypeHandler.encrypt(明文)}
 * 再比），模糊查询做不了。委托方查重走的就是等值那条路，见 {@code QlzgClientServiceImpl}。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 委托方分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgClientPageReqVO extends PageParam {

    @Schema(description = "委托方名称，模糊匹配", example = "杭州启凌")
    private String clientName;

    @Schema(description = "委托方类型，精确匹配，见 QlzgClientTypeEnum", example = "ENTERPRISE")
    private String clientType;

    @Schema(description = "统一社会信用代码，精确匹配", example = "91330100MA2XXXXX0X")
    private String unifiedSocialCreditCode;

    @Schema(description = "联系人姓名，模糊匹配", example = "张")
    private String contactName;

    @Schema(description = "是否同为报告使用人", example = "true")
    private Boolean isReportUser;

    @Schema(description = "创建时间区间")
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime[] createTime;

}
