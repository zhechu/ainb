package cn.enlev.ainb.module.qlzg.controller.admin.material.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 管理后台 - 评估资料 Response VO
 *
 * <h3>🔴 没有 {@code url} / {@code downloadUrl} 字段</h3>
 * 读取一律走 {@code GET /qlzg/material/read-url}，理由有三层：
 * <ol>
 *   <li><b>S3 的直链是有时效的</b>。列表页 20 行一次返回 20 个签名地址，
 *       用户滚到第 18 行再点，签名可能已经过期 —— 表现是「有时候能下载、有时候 403」，
 *       而这两者都与资料本身无关。</li>
 *   <li><b>下行流量必须在点击那一刻计量</b>（{@code DOWNLOAD} / {@code OUT}）。
 *       列表一返回就把 20 个地址发出去，其中 19 个永远不会被点 ——
 *       按签发的地址计量会把没发生的流量记进账单，按点击计量则必须有一个「点击」的入口。</li>
 *   <li>🔴 <b>非 S3 存储根本没有直链可给</b>（DB / LOCAL / FTP / SFTP 走服务端中转，
 *       {@code FileClient#presignGetUrl} 抛 {@code UnsupportedOperationException}，
 *       由 {@code FileServiceImpl} 接住后改铸一次性中转令牌）。
 *       统一到一个端点，这个分叉只在一处处理。</li>
 * </ol>
 *
 * <h3>🔴 没有 {@code textContent}</h3>
 * DO 上那一列标了 {@code select = false}（{@code mediumtext}，一份 PDF 抽出来几十万字），
 * 常规查询根本拿不到它。整篇正文走 {@code GET /qlzg/material/text}；
 * 全文检索的命中片段是后续的事（I6），届时也<b>不许</b>把整列塞进本 VO ——
 * 列表页带全文的表现是「资料一多，翻页转圈十几秒」，而没人会想到是这一列。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估资料 Response VO")
@Data
public class QlzgMaterialRespVO {

    @Schema(description = "编号", example = "4096")
    private Long id;

    @Schema(description = "所属项目编号", example = "1024")
    private Long projectId;

    @Schema(description = "所属项目编号（展示用）", example = "QLZG-2026-0001")
    private String projectNo;

    @Schema(description = "所属标的编号，为空 = 项目级资料", example = "2048")
    private Long subjectId;

    @Schema(description = "所属标的名称（展示用）", example = "XX市XX区XX路1号1幢101室")
    private String subjectName;

    @Schema(description = "文件编号，弱引用 infra_file.id", example = "8192")
    private Long fileId;

    @Schema(description = "🔴 文件名快照（收进来时的名字，不随 infra_file 改名而变）", example = "不动产权证.pdf")
    private String fileName;

    @Schema(description = "文件大小（字节），服务端 HEAD 取得", example = "1048576")
    private Long fileSize;

    @Schema(description = "🔴 SHA256。confirm 时是客户端声明、抽取任务会用实际字节覆盖，见 DO 注释",
            example = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08")
    private String sha256;

    @Schema(description = "MIME 类型", example = "application/pdf")
    private String mimeType;

    @Schema(description = "资料类别，见 QlzgMaterialCategoryEnum；为空 = 尚未归类", example = "OWNERSHIP")
    private String category;

    @Schema(description = "资料类别中文名", example = "权属证明")
    private String categoryDescription;

    @Schema(description = "🔴 归类置信度。人工归类时必为 null，不是 1.0000", example = "0.9300")
    private BigDecimal classifyConfidence;

    @Schema(description = "归类来源，见 QlzgClassifySourceEnum；尚未归类时为空", example = "MANUAL")
    private String classifySource;

    @Schema(description = "🔴 正文抽取状态，见 QlzgExtractStatusEnum", example = "SUCCESS")
    private String extractStatus;

    @Schema(description = "抽取状态的中文描述，由 QlzgExtractStatusEnum 给出。"
            + "🔴 与 categoryDescription、QlzgProjectRespVO#statusDescription 是同一条纪律："
            + "中文映射的事实源只有枚举。Web 端另有一份 EXTRACT_STATUS_OPTIONS，"
            + "那一份被 constants.spec.ts 钉着与枚举逐项对齐，不是无人看守的拷贝；"
            + "而【导出】走不到前端那份映射，所以服务端这一份是必须的", example = "已抽取")
    private String extractStatusDescription;

    /**
     * 抽取是否已到终态 —— {@code QlzgExtractStatusEnum#isTerminal()} 的投影
     *
     * <p>🔴 把这一列发出去，是为了让「哪些状态算跑完了」这件事<b>只有一处定义</b>。
     * 那个枚举方法的注释写的就是「即前端不该再显示『解析中…』」，可前端调不到 Java 方法；
     * 不投影出去，前端就得自己抄一份 {@code ['PENDING','RUNNING'].includes(status)}。
     * 抄了之后的坏法很具体：哪天枚举里加一个 {@code RETRY_WAITING}，
     * 后端认为它非终态（还要转圈、还能重抽），而前端那份集合里没有它 ——
     * 于是<b>不转圈</b>、看着像已经跑完了，「重新抽取」按钮也不亮，
     * 这份资料就永久卡死在界面上，而日志里一切正常。
     *
     * <p>⚠️ 终态<b>不等于</b>成功：FAILED 与 SKIPPED_TOO_LARGE 同样是终态。
     * 所以「能不能重抽」不是本列的反面，而是 {@code !extractTerminal || FAILED}
     * （理由见 {@code QlzgMaterialServiceImpl#reExtract}：非终态且 worker 已失联的
     * 也要放行，否则卡死的资料一个按钮都点不动）。
     */
    @Schema(description = "🔴 抽取是否已到终态（FAILED / SKIPPED_TOO_LARGE / SUCCESS 都算）。"
            + "前端「解析中…」的判据是它的反面，不要自己按状态码抄一份",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean extractTerminal;

    @Schema(description = "抽取失败原因", example = "PDF 已加密，无法解析")
    private String extractError;

    @Schema(description = "页数", example = "12")
    private Integer pageCount;

    @Schema(description = "清单项编码；为空 = 不属于清单里的任何一项", example = "OWNERSHIP_CERT")
    private String checklistItemCode;

    @Schema(description = "清单项名称（展示用）；品类 schema 里已无此项时退回编码本身", example = "不动产权证")
    private String checklistItemName;

    @Schema(description = "🔴 查勘位置（经纬度 + 地址逆解析）。由 EXIF 取得，不可编辑",
            example = "{\"lat\":30.2741,\"lng\":120.1551,\"address\":\"杭州市西湖区\"}")
    private Map<String, Object> surveyLocation;

    @Schema(description = "🔴 查勘时间 = 站在现场的那一刻，与 createTime（什么时候传上来）不是一回事")
    private LocalDateTime surveyTime;

    @Schema(description = "上传端：web / app / desktop", example = "web")
    private String uploaderClientType;

    @Schema(description = "🔴 上传批次号，服务端发出", example = "1024-20261030-3")
    private String uploadBatchNo;

    @Schema(description = "备注", example = "委托方提供复印件，原件已核验")
    private String remark;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "机构自定义扩展字段的<b>原始值</b>（资料提供人 / 收件日期 / 原件或复印件 / 是否已归还）。"
            + "🔴 显示名与可选值从 GET /qlzg/field-def/list?entityType=QLZG_MATERIAL 取，"
            + "渲染顺序按那份清单的 sort 排。🔴 这一列<b>只能通过 "
            + "PUT /qlzg/material/update-ext 写</b>：/classify 是按 ids 批量改归类、"
            + "/confirm 是上传时落行，两个都不是「改一行资料」的通用入口。库里没有值时是 {}，不是 null",
            example = "{\"provider\":\"委托方\"}")
    private Map<String, Object> ext;

}
