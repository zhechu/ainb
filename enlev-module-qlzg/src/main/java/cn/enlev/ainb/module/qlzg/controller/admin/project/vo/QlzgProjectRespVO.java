package cn.enlev.ainb.module.qlzg.controller.admin.project.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 管理后台 - 评估项目 Response VO
 *
 * <h3>🔴 名称类字段由服务端解析，不让前端拿 id 再去查</h3>
 * {@link #clientName} / {@link #categoryName} / {@link #ownerUserName} / {@link #appraiserUsers}
 * 都是在 Controller 里<b>批量</b>解析后填进来的（一次 {@code IN} 查询，不是逐行查）。
 *
 * <p>为什么不让前端自己查：列表页一行有 1 个委托方 + 1 个品类 + 1 个负责人 + N 个承办人，
 * 20 行就是 60+ 次请求。前端常见的省事写法是「只解析第一页可见的那几个」，
 * 于是滚动加载出来的行显示成一串数字 id —— 而那种页面没人会当成 bug 报，
 * 只会被当成「这产品做得糙」。
 *
 * <h3>🔴 {@link #appraiserUsers} 是有序列表，不是 Map</h3>
 * {@code qlzg_project.appraiser_user_ids} 的顺序就是<b>报告署名的顺序</b>
 * （见 {@code QlzgProjectDO} 该字段的注释）。用 {@code Map<Long, String>} 表达会把这个顺序丢掉
 * —— JSON 对象的键序不保证，前端 {@code Object.keys()} 拿到的是插入序，
 * 而后端 {@code HashMap} 的插入序与 {@code List} 的顺序无关。
 * 后果是「报告上第二署名和第三署名换了个位置」，而这个错<b>不会报错</b>，
 * 只会在客户拿到纸质报告之后被发现。
 *
 * <h3>🔴 {@link #statusDescription} 由枚举给出，不做成前端字典</h3>
 * {@code QlzgProjectStatusEnum} 是状态的唯一事实源。前端再存一份中文映射就是第二份拷贝，
 * 而它会漂移：新增一个状态时前端忘了加，界面上显示的是裸的 {@code VOIDED}。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估项目 Response VO")
@Data
public class QlzgProjectRespVO {

    @Schema(description = "编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long id;

    @Schema(description = "🔴 项目编号，服务端发号器生成，机构内唯一，立项后不可改",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "PJ202610300001")
    private String projectNo;

    @Schema(description = "项目名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "西湖区某住宅小区住宅抵押评估")
    private String projectName;

    @Schema(description = "委托方编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "2048")
    private Long clientId;

    @Schema(description = "委托方名称，服务端解析", example = "某商业银行杭州分行")
    private String clientName;

    @Schema(description = "品类码", requiredMode = Schema.RequiredMode.REQUIRED, example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    private String categoryCode;

    @Schema(description = "品类名称，服务端解析", example = "住宅抵押")
    private String categoryName;

    @Schema(description = "评估目的", example = "MORTGAGE")
    private String purpose;

    @Schema(description = "价值类型", example = "MARKET_VALUE")
    private String valueType;

    @Schema(description = "🔴 评估基准日", requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-10-30")
    private LocalDate baseDate;

    @Schema(description = "报告日", example = "2026-11-30")
    private LocalDate reportDate;

    @Schema(description = "🔴 是否法定评估（→ G-02 签字资质、档案年限 15 / 30）", example = "false")
    private Boolean isStatutory;

    @Schema(description = "🔴 是否证券业务（→ 闸 G-01）", example = "false")
    private Boolean isSecuritiesBusiness;

    @Schema(description = "🔴 是否涉国资（→ 闸 G-05…G-08）", example = "false")
    private Boolean isStateOwned;

    @Schema(description = "委托合同文件编号（弱引用 infra_file.id，文件被删也保留原值）", example = "4096")
    private Long contractFileId;

    @Schema(description = "评估收费", example = "18000.00")
    private BigDecimal feeAmount;

    @Schema(description = "归属部门编号", example = "100")
    private Long ownerDeptId;

    @Schema(description = "项目负责人编号", example = "2048")
    private Long ownerUserId;

    @Schema(description = "项目负责人姓名，服务端解析", example = "张三")
    private String ownerUserName;

    @Schema(description = "🔴 承办评估专业人员 ID 列表，顺序即报告署名顺序", example = "[2048, 2049]")
    private List<Long> appraiserUserIds;

    @Schema(description = "🔴 承办评估专业人员（有序，顺序即报告署名顺序，见类注释）")
    private List<Appraiser> appraiserUsers;

    @Schema(description = "项目状态，见 QlzgProjectStatusEnum", requiredMode = Schema.RequiredMode.REQUIRED, example = "INIT")
    private String status;

    @Schema(description = "项目状态的中文描述，由 QlzgProjectStatusEnum 给出", example = "已立项")
    private String statusDescription;

    @Schema(description = "🔴 程序是否受限（→ R26 强制披露）", example = "false")
    private Boolean procedureLimited;

    @Schema(description = "受限情况、处理方式及对结论的影响")
    private String procedureLimitReason;

    @Schema(description = "🔴 项目级复核档位，空 = 继承机构级配置", example = "ENFORCE")
    private String reviewMode;

    @Schema(description = "作废理由，仅 status = VOIDED 时非空")
    private String voidReason;

    @Schema(description = "作废时刻")
    private LocalDateTime voidedAt;

    @Schema(description = "作废人编号")
    private Long voidedBy;

    @Schema(description = "作废人姓名，服务端解析", example = "李四")
    private String voidedByName;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "机构自定义扩展字段的<b>原始值</b>，key 是 qlzg_field_def.field_key。"
            + "🔴 显示名、控件、可选值一律从 GET /qlzg/field-def/list 取，本接口不重复给一份。"
            + "🔴 渲染顺序也必须按那份清单的 sort 排，不能按本对象的键顺序 —— "
            + "ext_json 是 MySQL 的 json 列，存储时会按键长与字节序重排，"
            + "写进去的顺序读回来就没了（与 qlzg_subject.attrs 同一个坑）。"
            + "库里没有值时是 {}，不是 null", example = "{\"inner_risk_level\":\"HIGH\"}")
    private Map<String, Object> ext;

    /**
     * 承办人 / 负责人 / 作废人的姓名载体
     *
     * <p>🔴 刻意做成<b>有序列表的元素</b>而不是 {@code Map}，理由见外层类注释。
     */
    @Schema(description = "评估人员简要信息")
    @Data
    public static class Appraiser {

        @Schema(description = "用户编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "2048")
        private Long userId;

        @Schema(description = "用户昵称。🔴 用户被删除或不在本机构可见范围时为 null，前端要能显示成「已离岗（2048）」"
                        + "而不是空白——署名位置空着会让人以为报告没有第二署名",
                example = "张三")
        private String nickname;

    }

}
