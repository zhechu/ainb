package cn.enlev.ainb.module.qlzg.dal.dataobject.material;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgClassifySourceEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgExtractStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgMaterialCategoryEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 评估资料 DO —— {@code qlzg_material}
 *
 * <h3>🔴 V5 更正 ①：没有 {@code isRequired} / {@code missingFlag} 两列</h3>
 * V4 在<b>资料行</b>上放了一个「缺件」标记，这在语义上就是错的：
 * 缺件是「应有清单 − 已到清单」的<b>集合差</b>（§11.1.4），
 * 🔴 它的主体是清单项，不是资料行 —— 一行已经存在的资料不可能「自己是缺的」。
 *
 * <p>更严重的是它是一个<b>会过期的物化副本</b>：删掉一份资料、或改了
 * {@code qlzg_category.material_checklist}，那个 flag 就与集合差的结果不一致，
 * 而没有任何机制会发现这种不一致（它不报错，它只是让 R17 判错）。
 * <b>这正是 §11.21.1 用来否定「人工打点进度表」的那个论证，V4 自己在资料表上犯了一次。</b>
 *
 * <p>🔴 可执行形式：缺件清单 = {@code material_checklist} 里条件成立的 {@code item_code} 集合
 * <b>减去</b> {@link #checklistItemCode} 的非空集合。查询期计算，不落库。
 *
 * <h3>🔴 V5 更正 ②：{@link #uploadBatchNo} 由服务端生成，不接受前端传入</h3>
 * 详见该字段的注释。
 *
 * <h3>🔴 {@link #textContent} 标了 {@code select = false}</h3>
 * 这一列是 {@code mediumtext}，一份 PDF 抽出来几十万字很常见。
 * 不关掉的话，资料列表页每一次分页都会把 20 份资料的<b>全文</b>拖过网络、拖进 JVM 堆、
 * 再被 Jackson 序列化一遍发给前端（前端还不用它）。
 * 只有全文检索与溯源定位需要它，走 Mapper 里的专用查询。
 *
 * <h3>🔴 {@link #extJson} 装的是登记行的附加属性，不是查勘要点</h3>
 * 后者载体是一条独立记录，走低代码动态表单。判据与说明见那个字段的注释。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_material", autoResultMap = true)
@KeySequence("qlzg_material_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgMaterialDO extends TenantBaseDO {

    private Long id;

    /**
     * 所属项目，关联 {@code qlzg_project.id}
     */
    private Long projectId;

    /**
     * 所属标的，关联 {@code qlzg_subject.id}
     *
     * <p>🔴 可空 = <b>项目级</b>资料（如委托合同、承诺函），它不属于任何单个标的。
     * 一个项目多标的时，权属证明必须落到具体标的上，否则附件清单汇编不出「哪个证对应哪套房」。
     */
    private Long subjectId;

    /**
     * 文件编号，弱引用 {@code infra_file.id}（查不到落 {@code MATERIAL_FILE_MISSING}）
     */
    private Long fileId;

    /**
     * 文件名快照
     *
     * <p>🔴 存快照不存引用：{@code infra_file.name} 后来被改了，
     * 资料清单里显示的仍应是<b>收进来时</b>的那个名字。
     * 30 年后翻档案，「当时收的是什么」比「现在那个文件叫什么」重要。
     */
    private String fileName;

    /**
     * 文件大小（字节）
     *
     * <p>🔴 由服务端 HEAD 对象存储取得，<b>不信前端报的数</b> ——
     * 它是上行流量计量的口径（§1.9 第三步），前端报的数能被改成 0 来逃计量。
     */
    private Long fileSize;

    /**
     * 🔴 文件内容的 SHA256（小写十六进制 64 位）
     *
     * <p>秒传去重的判据（§13.7.2 ③ / {@code POST /qlzg/material/check-digest}）。
     * 查询路径走 {@code idx_tenant_sha256(tenant_id, sha256)}。
     * 🔴 {@code tenant_id} 打头是刻意的：跨租户命中会得到「记录在、下载 403」的悬空资料行
     * （{@code FileService#presignGetUrl} 会校验 {@code infra_file.tenant_id}）。
     *
     * <h3>🔴 更正：这一列在 confirm 时存的是<b>客户端的声明</b>，不是服务端算出来的事实</h3>
     * 本注释与脚本 10 的列注释原先都写着「由服务端在 confirm 时用 HEAD 拿到的字节流算」——
     * 🔴 <b>HEAD 响应没有 body</b>，这句话在物理上不成立。要在服务端算摘要就必须把整个对象读回来，
     * 而那正是 §1.9 / 三轮要求 5 要避免的「过堆」：300 份扫描件同时压进 JVM 堆。
     * 所以这一列的真实口径是：
     * <ol>
     *   <li><b>confirm 时</b>存客户端声明的摘要，立刻可用 —— 这样下一次上传的秒传能命中；</li>
     *   <li><b>抽取任务</b>在同一条 Tika 流上重算一次并覆盖它（零额外 I/O，字节本来就在流过去）。
     *       不一致时记 WARN 并写进 {@link #extractError} —— 真因只有两种：字节在传输/存储途中
     *       变了，或者上传时选错了文件。
     *       🔴 「在同一条流上重算」这句话能不能成立，取决于那条摘要流<b>对外宣称不支持
     *       mark/reset</b>：底层是 {@code ByteArrayInputStream}（LOCAL / DB / FTP / SFTP
     *       四种存储都是）时它本来是支持的，Tika 的类型探测会在同一条流上来回跳，
     *       而 {@code MessageDigest} 回退不了 —— 实测一份 37273 字节的 docx 被摘要成
     *       76209 字节的产物，正文照抽、只有这一列是错的，于是<b>每一次上传</b>都会
     *       覆写掉客户端本来正确的声明、并给用户写一句假指控。
     *       守卫是 {@code QlzgMaterialDigestStreamTest}，机理全文见
     *       {@code QlzgMaterialExtractServiceImpl.EofTrackingDigestInputStream}；</li>
     *   <li>🔴 超过 50 MB 的文件（{@code SKIPPED_TOO_LARGE}）<b>永不抽取，所以声明永不被校验</b>。
     *       而大文件恰恰是秒传最有价值的场景（同一套楼盘照片包在多个项目间复用）。
     *       这是一个已知的、有日期的缺口。</li>
     * </ol>
     *
     * <h3>🔴 为什么这不算一个安全洞</h3>
     * 伪造摘要能做到的事，被 {@code idx_tenant_sha256} 的租户前缀限制在<b>同租户之内</b>：
     * 它最多让一份资料行指向本机构的另一个文件 —— 而同一个员工要达成同样的效果，
     * 直接上传一份改过的 PDF 更省事。
     * 🔴 <b>{@code sha256} 是一个去重优化，不是一个防伪控制。</b>
     * 真正的防伪控制在溯源快照（I6）、链式哈希（I30）与归档（I31）。
     *
     * <p>⚠️ 与 {@link #fileSize} 的区别要说清楚：字节数<b>可以</b>用一次 HEAD 廉价地核实，
     * 而它又是上行计量的计费依据，所以那一列走的是服务端事实、不信前端；
     * 摘要核实不了，所以只能存声明 + 事后覆盖。两列的可信级别不同，别互相类推。
     */
    private String sha256;

    private String mimeType;

    /**
     * 资料类别，枚举 {@link QlzgMaterialCategoryEnum}
     *
     * <p>🔴 M0 下人工下拉，M1 下 AI 归类，<b>写的是同一列</b>。
     * 区分靠 {@link #classifySource}，不靠「AI 归类另存一列」——
     * 后者会让下游每个消费方都要写「优先读 AI 那列、为空回落人工那列」，
     * 而漏写一处就表现为「这份资料在归类面板里是财务、在附件清单里是其他」。
     *
     * <p>🔴 归类<b>永远不许用文件名匹配</b>：委托方传的文件叫
     * {@code 扫描件_20261026.pdf} 是常态，叫 {@code 合同.pdf} 而内容是承诺函也是常态。
     */
    private String category;

    /**
     * 归类置信度（decimal 5,4）
     *
     * <p>🔴 {@link QlzgClassifySourceEnum#MANUAL} 下必须为 {@code NULL}，不是 {@code 1.0000}：
     * 「人工判的」和「AI 判的且 100% 确定」是两件事，
     * 后者在 M1 下是要被抽样复核的，前者不用。
     * M1 下低于 0.8 回落人工。
     */
    private BigDecimal classifyConfidence;

    /**
     * 归类来源，枚举 {@link QlzgClassifySourceEnum}
     */
    private String classifySource;

    /**
     * Tika 抽取的正文，供全文检索与溯源定位
     *
     * <p>🔴 {@code qlzg_provenance.locator} 的段落序号就指这里 —— 所以这一列<b>不是缓存</b>，
     * 重新抽取会改变段落序号，进而让已归档报告的溯源指错位置。
     * 抽取只在资料首次入库时做一次；要重抽必须连带处理已有溯源记录。
     *
     * <p>🔴 检索侧只能用 {@code MATCH ... AGAINST}（{@code ft_text_content} 是
     * {@code WITH PARSER ngram} 的 FULLTEXT 索引），用 {@code LIKE '%x%'} 等于这个索引白建。
     *
     * <p>🔴 {@code select = false} 的理由见类注释。
     */
    @TableField(select = false)
    private String textContent;

    /**
     * 🔴 正文抽取状态，枚举 {@link QlzgExtractStatusEnum}
     *
     * <p>🔴 与 {@code qlzg_task.status} 是两件事：那个说「执行跑到哪了」，
     * 这个说「这份资料现在有没有正文可用」。
     * 前端「解析中…」的判据是<b>本列</b>，不是任务表 ——
     * 任务行会被 reaper 清理、会因重试产生多行，而资料面板要的是当前事实。
     */
    private String extractStatus;

    /**
     * 抽取失败原因（{@code MATERIAL_EXTRACT_FAILED} 的第二个占位符）
     *
     * <p>🔴 刻意不复用 {@code qlzg_task.error_msg}，理由同 {@link #extractStatus}。
     */
    private String extractError;

    /**
     * 页数（OCR 按页计费 → {@code infra_file_usage_log.page_count}）
     */
    private Integer pageCount;

    /**
     * 🔴 对应 {@code qlzg_category.material_checklist} 里的 {@code item_code}
     *
     * <p>🔴 <b>可空 = 这份资料不属于清单里的任何一项</b>（例如委托方多给的一份说明函）。
     * 这类资料必须能存，且必须在附件清单里出现 —— 「不在清单上」不等于「不该收」。
     *
     * <p>填了一个清单里不存在的码 → {@code MATERIAL_CHECKLIST_ITEM_UNKNOWN}。
     * 这条校验不能省：填错的码会让集合差<b>同时</b>算错两边
     * （它既没补上真正缺的那项，又多出一个不存在的已到项），而两边都不报错。
     */
    private String checklistItemCode;

    /**
     * 查勘位置：经纬度 + 地址逆解析（§11.1.5 移动端查勘三列之一）
     *
     * <p>🔴 移动端上报，<b>不可编辑</b>：查勘位置的证明力来自「它是设备当时定的」，
     * 一旦允许在 Web 端改，它就从证据退化成陈述。要更正就重传一张带位置的照片。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> surveyLocation;

    /**
     * 查勘时间（§11.1.5 三列之二）
     *
     * <p>🔴 与 {@code createTime} 不同：前者是<b>站在标的现场的那一刻</b>，
     * 后者是「什么时候传上来的」。R17 判「查勘记录齐备」看的是本列。
     */
    private LocalDateTime surveyTime;

    /**
     * 🔴 上传端：{@code web} / {@code app} / {@code desktop}（§11.14 计量埋点 {@code client_type}）
     *
     * <p>取值同 {@code FileUsageClientTypeEnum}。
     *
     * <p>🔴 「服务端判定」这句话要说准确，否则读起来像一个做不到的承诺：
     * 服务端<b>无法</b>从密码学上知道对面是哪一端。这里的含义是
     * <b>不从请求体、也不从任何用户可编辑的业务字段里取</b>，
     * 而是取客户端框架在传输层设的身份（{@code User-Agent} + {@code terminal} 请求头），
     * 判定逻辑在 {@code QlzgClientTypeResolver}。
     * 这与 {@code infra_file.biz_type} 是同一条纪律 —— 这一列的价值在于<b>不是用户随手填的</b>，
     * 不在于不可伪造。要伪造它得改客户端，而改客户端的人已经能做更直接的事了。
     *
     * <p>⚠️ MVP 期 {@code app} 恒为空（移动端在二轮已移出 MVP，§13.5），
     * 但列与埋点照建：将来补埋点等于<b>历史数据永久缺一块</b>（§13.5.2 第 2 条）。
     */
    private String uploaderClientType;

    /**
     * 🔴 上传批次号，格式 {@code {projectId}-{yyyyMMdd}-{序号}}
     *
     * <p>V4 的数据模型里「后续补齐」这个动作是<b>隐形的</b>：没有批次列，
     * UI 无法区分「一次交齐」和「补了三次」，评估师自己也说不清哪份资料是哪天进来的（§0.1-2）。
     *
     * <p>🔴 <b>由服务端生成，不接受前端传入</b>。否则「补了三次」可以被前端合并成「一次交齐」，
     * 而这一列存在的唯一理由就是不让这件事发生。
     * 序号由 Redis 原子预留（{@code QlzgMaterialUploadRedisDAO#reserveUploadBatchSeq}），
     * 库里已落库的 MAX 只当 Redis 丢失后的<b>地板</b>。
     * 🔴 不能直接拿 {@code SELECT MAX(序号) + 1} 发号：资料行要到 confirm 才写，
     * prepare 这一刻的 MAX 看不见本次拖拽，并发两批会拿到同一个序号，
     * 而 {@code idx_project_batch} 不是唯一键 —— 数据库不拦，时间线上两次拖拽并成一批。
     *
     * <p>🔴 它与「定稿后补料披露」的判定依据是<b>两个东西，不能互相替代</b>：
     * 本列是给<b>人</b>看的分组（「第 2 批，2026-10-26 补传 3 份」），
     * {@code createTime} vs {@code qlzg_report.finalized_at} 是给<b>规则</b>用的时间戳（R28）。
     */
    private String uploadBatchNo;

    private String remark;

    /**
     * 机构自定义扩展字段，事实源 {@code qlzg_field_def}
     *
     * <p>🔴 说明的正本在 {@code QlzgClientDO#extJson}。本表装的是
     * 「资料提供人」「收件日期」「原件 / 复印件」「是否已归还」这一类<b>登记行的附加属性</b>。
     *
     * <p>🔴 一次查勘有 20 个要点，那种<b>载体是一条独立记录</b>的东西<b>不走这里</b>，
     * 走低代码动态表单（{@code infra_form_design} + {@code qlzg_app_survey}，I2）。
     * 判据一句话：这些要点将来要不要<b>逐条</b>被查询、被排序、被单独授权？
     * 要，就是一条记录；不要，就是本列里的一个键。
     * 机械保证在定义层：{@code widget_type = group} 直接拒绝
     * （{@code EXT_FIELD_USE_FORM_DESIGN}），所以扩展字段<b>配不出</b>子表。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> extJson;

}
