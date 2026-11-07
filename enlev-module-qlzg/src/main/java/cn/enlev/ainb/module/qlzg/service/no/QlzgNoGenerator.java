package cn.enlev.ainb.module.qlzg.service.no;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.infra.api.billtemplate.BillTemplateApi;
import cn.enlev.ainb.module.qlzg.dal.redis.QlzgRedisKeyConstants;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.BILL_TEMPLATE_NOT_EXISTS;

/**
 * qlzg 单据号发生器
 *
 * <h3>🔴 四类号，两套机制，分界是「号里要不要带业务主键」</h3>
 * <ul>
 *   <li>{@link #generateProjectNo()} / {@link #generateTaskNo()}：<b>前缀 + 日期 + 流水</b>，
 *       与业务主键无关 → 走 infra 的 {@link BillTemplateApi}（方案 §10.2 line 3471
 *       明写「由 infra 发号器生成」）。机构配了模板就用机构的编号制度，
 *       没配就回落平台默认格式。</li>
 *   <li>{@link #generateReportNo(String)}：同上，但<b>回落格式里多一段品类码</b>
 *       （列注释要求「含品类与年份段」）。🔴 机构自己配了模板时那一段<b>拼不进去</b>，
 *       因为 {@code BillTemplateApi#generate} 只吃一个 code —— 这是一处<b>已记录的降级</b>，
 *       细节在该方法的注释里。</li>
 *   <li>{@link #formatUploadBatchNo(Long, LocalDate, long)}：
 *       {@code {projectId}-{yyyyMMdd}-{序号}}，<b>号里嵌了项目主键</b> →
 *       {@code BillTemplateApi.generate(code)} 只吃一个 code、传不进 projectId，用不了。
 *       序号由 {@code QlzgMaterialUploadRedisDAO#reserveUploadBatchSeq} 原子预留，
 *       {@code QlzgMaterialMapper#selectMaxUploadBatchSeq} 只提供 Redis 丢失后的地板。</li>
 * </ul>
 *
 * <h3>🔴 为什么必须有回落，而不是「模板不存在就报错」</h3>
 * {@code infra_bill_template} 是<b>按租户隔离</b>的（{@code uk_tenant_code}），
 * 平台没法给未来的租户预置模板。若把「模板不存在」直接抛给用户，
 * 那么每一个新机构在能用「立项」之前，都必须先由管理员去建一条单据模板 ——
 * 而报错信息是「单据模板不存在」，一个评估机构的管理员<b>不会知道</b>那说的是立项。
 * 这类 bug 的表现是「新装的环境点立项就失败，日志里没有一句和评估有关的话」。
 *
 * <p>🔴 回落只吃 {@code BILL_TEMPLATE_NOT_EXISTS}。<b>{@code BILL_TEMPLATE_DISABLED} 必须原样抛出</b>：
 * 那是管理员<b>主动</b>关掉的，静默回落到平台格式等于替他撤销了这个决定，
 * 而他会从「我们机构的编号制度怎么变了」这件事上完全找不到原因。
 *
 * <h3>🔴 跳号是有意的取舍，不做回滚归还</h3>
 * 号在事务提交前就已消耗，业务 SQL 失败导致回滚时该号即跳过。
 * 归还在并发下会让两个请求拿到同一个号 —— <b>重号的代价远大于跳号</b>
 * （重号在 {@code uk_tenant_project_no} 上是硬失败，在 {@code task_no} 上是两条任务共用一个号）。
 * 这与 infra {@code BillTemplateRedisDAO} 的既有取舍一致。
 *
 * @author 走进新时代
 */
@Component
@Slf4j
public class QlzgNoGenerator {

    /**
     * 机构自定义「项目编号」规则的单据模板编码
     */
    public static final String BILL_CODE_PROJECT = "QLZG_PROJECT_NO";

    /**
     * 机构自定义「任务编号」规则的单据模板编码
     */
    public static final String BILL_CODE_TASK = "QLZG_TASK_NO";

    /**
     * 机构自定义「报告编号」规则的单据模板编码
     */
    public static final String BILL_CODE_REPORT = "QLZG_REPORT_NO";

    /**
     * 报告编号回落格式的前缀
     */
    private static final String REPORT_FALLBACK_PREFIX = "RP";

    /**
     * 报告编号里品类段的长度上限
     *
     * <p>🔴 算出来的，不是拍的：{@code qlzg_report.report_no} 是 {@code varchar(64)}，
     * 而回落格式是 {@code RP{品类}-{yyyyMMdd}-{4位流水}}，
     * 除品类之外固定占 2 + 1 + 8 + 1 + 4 = 16。
     * {@code qlzg_category.category_code} 是 {@code varchar(64)}，
     * 所以机构自编的品类码<b>会</b>超长，必须截断 —— 而截断在这里是<b>安全</b>的，
     * 理由只有一条：流水号是按「机构 + 天」发的、<b>不</b>按品类分桶，
     * 于是同一天里两条品类码前 48 位相同的报告仍然拿到不同的流水。
     * 🔴 若将来把流水改成按品类分桶，这一句立刻变成重号，两处都不报错。
     */
    private static final int REPORT_CATEGORY_SEGMENT_MAX = 48;

    private static final DateTimeFormatter PERIOD_FORMATTER = DateTimeFormatter.BASIC_ISO_DATE;

    /**
     * 回落计数的存活时长
     *
     * <p>2 天：周期段是 {@code yyyyMMdd}，跨天后 key 就换新的，
     * 旧 key 只需活到「不会再有人往它上面 INCR」即可。
     * 给 2 天而不是几小时，是为了容忍跨时区部署与时钟回拨。
     */
    private static final Duration FALLBACK_TTL = Duration.ofDays(2);

    @Resource
    private BillTemplateApi billTemplateApi;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 生成项目编号
     *
     * <p>🔴 <b>不接受前端传入</b>。凡是「用来证明某件事发生过几次」的编号，
     * 都不能由客户端指定 —— 客户端能指定就能伪造，而这一列的全部价值就在于不可伪造。
     *
     * <p>唯一性由 {@code uk_tenant_project_no(tenant_id, project_no)} 兜底。
     * 🔴 该唯一键<b>不含 deleted</b>，所以作废 / 删除的项目号<b>永久占用、不得复用</b> ——
     * 与 R04「报告编号唯一性查全库，含 VOIDED」是同一条纪律。
     */
    public String generateProjectNo() {
        return generate(BILL_CODE_PROJECT, "PJ", 4);
    }

    /**
     * 生成任务编号
     *
     * <p>⚠️ {@code qlzg_task} 上<b>没有</b> {@code task_no} 的唯一键（只有 {@code uk_idempotency}）。
     * 所以 Redis 计数一旦丢失（清库、换实例）当天会从头开始，可能产出一个重复的 {@code task_no}。
     * 后果限于「两条任务在界面上显示同一个号」，不影响执行与计费，故不加唯一键；
     * 若将来 {@code task_no} 要作为对外追溯凭证，先补 {@code uk_tenant_task_no}。
     */
    public String generateTaskNo() {
        return generate(BILL_CODE_TASK, "TK", 6);
    }

    /**
     * 生成报告编号 —— {@code RP{品类码}-{yyyyMMdd}-{4位流水}}（回落格式）
     *
     * <p>🔴 <b>不接受前端传入</b>，理由与 {@link #generateProjectNo()} 逐字相同，
     * 而报告编号比项目编号更要紧：它印在法定报告的封面上，
     * 是质询现场与档案检索的<b>主键</b>。
     *
     * <h4>🔴 「含品类与年份段」只有回落格式能做到，这是一处<b>已记录的降级</b></h4>
     * {@code qlzg_report.report_no} 的列注释要求号里带品类与年份，
     * 而 {@link BillTemplateApi#generate} <b>只吃一个 code</b>、传不进品类 ——
     * 机构自己配的编号制度<b>没法</b>由平台替它拼上品类段。
     * 🔴 于是本方法在「机构配了模板」时<b>原样返回</b>模板的输出，
     * <b>不</b>在前面拼品类：机构模板里通常已经有年份与流水，
     * 再拼一段会得到一个带两个年份的号，而那看起来像是模板写错了。
     * 品类段因此只在<b>回落</b>格式里存在。这一条要写进 I4-d 的接口文档，
     * 否则机构配了模板之后会问「编号里怎么没有品类了」。
     *
     * <h4>🔴 流水按「机构 + 天」分桶，<b>不</b>按品类分桶</h4>
     * 这是品类段可以被<b>截断</b>的唯一理由（见 {@link #REPORT_CATEGORY_SEGMENT_MAX}）。
     * 按品类分桶的话，两个前 48 位相同的品类码会在同一天发出同一个号，
     * 而 {@code uk_tenant_report_no} 会硬失败 —— 报错指向唯一键，
     * 排查方向会跑到「谁重复提交了」上去。
     *
     * <p>🔴 唯一性由 {@code uk_tenant_report_no(tenant_id, report_no)} 兜底，
     * 而该唯一键<b>不含 deleted</b>：作废（VOIDED）与逻辑删除的报告号
     * <b>永久占用、不得复用</b>，这正是 R04「报告编号唯一性查全库，含 VOIDED」要的。
     * ⚠️ 所以 Redis 计数丢失后重号是<b>可能</b>的，插入会抛 {@code DuplicateKeyException} ——
     * 🔴 调用方<b>必须</b>把它翻译成 {@code REPORT_NO_DUPLICATE}，
     * 不能让它以「系统异常」的样子冒出来（评估师看不懂，而重试一次就好了）。
     *
     * @param categoryCode 品类码，取自 {@code qlzg_project.category_code}
     *                     （🔴 不是 {@code qlzg_subject}：那张表<b>没有</b>品类列，
     *                     品类挂在项目上、一个项目下所有标的共用同一个品类。
     *                     写「取自 qlzg_subject.category_code」的旧注释会让人去标的上找这一列，
     *                     找不到之后最可能的动作是给 {@code qlzg_subject} 补一列 ——
     *                     而两列品类必然有一天不一致，那份报告用的是哪一列取决于代码里的读取顺序）
     */
    public String generateReportNo(String categoryCode) {
        String fromTemplate = tryBillTemplate(BILL_CODE_REPORT);
        if (fromTemplate != null) {
            return fromTemplate;
        }
        long seq = nextFallbackSequence(REPORT_FALLBACK_PREFIX);
        return REPORT_FALLBACK_PREFIX + categorySegment(categoryCode)
                + "-" + today() + "-" + pad(seq, 4);
    }

    /**
     * 拼上传批次号：{@code {projectId}-{yyyyMMdd}-{序号}}
     *
     * <p>🔴 本方法<b>只做格式化，不发号</b>。序号由
     * {@code QlzgMaterialUploadRedisDAO#reserveUploadBatchSeq} 原子预留。
     *
     * <h4>🔴 为什么发号落在 Redis 而不是「{@code SELECT MAX(序号) + 1}」</h4>
     * 早先正是后一种写法（还配了一把 {@code qlzg_project} 的行锁），而它是<b>错的</b>：
     * 资料行要到 {@code confirm} 才写，所以 {@code prepare} 这一刻读到的 MAX
     * <b>看不见本次拖拽</b> —— 两个并发 prepare 读到同一个 MAX 就发出同一个号。
     * 那把行锁只把两个 prepare 排了个队，被数的那份状态不在锁内写入，
     * 排到第二个时读出来的还是同一个 MAX。锁住了读、没锁住计数。
     *
     * <p>{@code idx_project_batch} <b>不是</b>唯一键，所以重号不会报错，
     * 它只会让资料面板上「第 2 批」出现两次、让「补了三次」看起来像「补了两次」。
     * 这一列存在的唯一理由就是不让这件事发生。
     *
     * <h4>🔴 那「Redis 计数丢失后从 1 重新开始」怎么办</h4>
     * 这是当初否决 Redis INCR 的理由，而它有一个现成的解法：
     * {@code reserveUploadBatchSeq} 每次预留都把计数器与库里已落库的 MAX 取大者，
     * 于是 Redis 清库之后计数器会被<b>抬回</b>正确位置，已落库的号不会被重发。
     * 会丢的只有「已预留、一份都没确认」的那几个号 —— 也就是跳号，
     * 而跳号在时间线上<b>不可见</b>（时间线是从资料行长出来的）。
     *
     * @param projectId 项目编号
     * @param date      批次日期（服务端当天，不是前端传的）
     * @param seq       序号，从 1 开始
     */
    public String formatUploadBatchNo(Long projectId, LocalDate date, long seq) {
        // 🔴 位数不够时直接输出更长的号，不截断 —— 截断必然产生重复号
        return uploadBatchPrefix(projectId, date) + "-" + seq;
    }

    /**
     * 上传批次号的前缀：{@code {projectId}-{yyyyMMdd}}
     *
     * <p>🔴 单独一个方法，是因为它<b>必须与 {@link #formatUploadBatchNo} 逐字节一致</b>：
     * {@code QlzgMaterialMapper#selectMaxUploadBatchSeq} 用
     * {@code upload_batch_no LIKE CONCAT(prefix, '-%')} 数当天已用到的序号，
     * 而那个 prefix 是调用方传进去的。两边由不同代码拼的话，
     * 一处改了格式（比如把日期改成带横线）另一处没改，
     * LIKE 就<b>一行都匹配不上</b> —— MAX 恒为 0、序号恒为 1，
     * 于是当天每一批都叫「第 1 批」。数据库不会拦（{@code idx_project_batch} 不是唯一键），
     * 而资料面板的时间线正是靠这一列区分「一次交齐」与「补了三次」。
     *
     * <p>让 {@code formatUploadBatchNo} 也走本方法，这个一致性就不靠人记着了。
     *
     * @param projectId 项目编号
     * @param date      批次日期
     */
    public String uploadBatchPrefix(Long projectId, LocalDate date) {
        return projectId + "-" + date.format(PERIOD_FORMATTER);
    }

    private String generate(String billCode, String fallbackPrefix, int digits) {
        String fromTemplate = tryBillTemplate(billCode);
        if (fromTemplate != null) {
            return fromTemplate;
        }
        return fallbackPrefix + today() + pad(nextFallbackSequence(fallbackPrefix), digits);
    }

    /**
     * 走机构的单据模板
     *
     * @return 机构配了模板则返回模板生成的号；未配置返回 {@code null}（由调用方回落）
     *
     * <p>🔴 只吃 {@code BILL_TEMPLATE_NOT_EXISTS}，其余原样抛出，
     * 特别是 {@code BILL_TEMPLATE_DISABLED} —— 见类注释。
     */
    private String tryBillTemplate(String billCode) {
        try {
            return billTemplateApi.generate(billCode);
        } catch (ServiceException ex) {
            if (!Objects.equals(ex.getCode(), BILL_TEMPLATE_NOT_EXISTS.getCode())) {
                throw ex;
            }
            log.debug("[tryBillTemplate][单据模板({}) 未配置，回落平台默认格式]", billCode);
            return null;
        }
    }

    /**
     * 报告编号里的品类段
     *
     * <p>🔴 超长时<b>截断</b>而不是抛错：{@code report_no} 是 {@code varchar(64)}，
     * 截断之所以安全，全赖流水按天分桶（见 {@link #REPORT_CATEGORY_SEGMENT_MAX}）。
     *
     * <p>🔴 为空时<b>只 WARN 不抛</b>：一份报告不该因为编号里少了品类段而创建失败，
     * 而 {@code qlzg_subject.category_code} 是 {@code NOT NULL}，
     * 走到这里为空说明上游已经出了问题 —— 那句话要留在日志里，
     * 但不能让「建报告」这个动作替它承担失败。
     */
    private String categorySegment(String categoryCode) {
        if (categoryCode == null || categoryCode.isBlank()) {
            log.warn("[categorySegment][品类码为空，报告编号里省略品类段]");
            return "";
        }
        String code = categoryCode.trim();
        return code.length() <= REPORT_CATEGORY_SEGMENT_MAX
                ? code : code.substring(0, REPORT_CATEGORY_SEGMENT_MAX);
    }

    private String today() {
        return LocalDate.now().format(PERIOD_FORMATTER);
    }

    private long nextFallbackSequence(String scope) {
        String period = today();
        String key = QlzgRedisKeyConstants.NO_SEQUENCE + tenantId() + ":" + scope + ":" + period;
        Long seq = stringRedisTemplate.opsForValue().increment(key);
        // 🔴 每次都续期而不是只在首次创建时设置：若进程在 INCR 与 EXPIRE 之间崩溃，
        //    只设一次会留下一个永不过期的 key，一年攒下 365 个
        stringRedisTemplate.expire(key, FALLBACK_TTL);
        return seq != null ? seq : 1L;
    }

    private Long tenantId() {
        Long tenantId = TenantContextHolder.getTenantId();
        return tenantId != null ? tenantId : 0L;
    }

    private String pad(long seq, int digits) {
        String value = String.valueOf(seq);
        return value.length() >= digits ? value : "0".repeat(digits - value.length()) + value;
    }

}
