package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseEvidenceUploadRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCasePageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import jakarta.validation.Valid;
import org.springframework.web.multipart.MultipartFile;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 可比案例 Service —— §11.2.2 三屏 30 秒通道 + §1.4 三个强制配套
 *
 * <h3>🔴 本接口<b>没有</b>「核实」与「提升为共享库」两个方法，这不是漏了</h3>
 * <ul>
 *   <li><b>核实</b>（把 {@code is_verified} 从 0 改成 1）：打分表里这一项值 10 分，
 *       而「核实」与「录入」必须是两个人两个动作 —— 放在编辑表单上就是一个复选框，
 *       勾它的人正是录它的人。要做就得连「谁核实的、依据什么核实」一起留痕，
 *       那是独立的一件事。MVP 期手动录入的案例恒为未核实，
 *       而 §1.4 明确写了「未核实的手动案例不参与 AI 排序，<b>但可被人工选用</b>」——
 *       后半句保证了它不会因此变成死数据。</li>
 *   <li><b>提升为共享库</b>（把 {@code tenant_id} 改成 NULL）：需要机构管理员权限并留痕
 *       （{@code CASE_TENANT_PROMOTE_NOT_ALLOWED}），不能通过普通修改完成。
 *       MVP 期<b>不提供</b>这个动作：一条未核实的私有案例被提升上去，
 *       全平台的召回结果都会跟着变，而提升它的那个人不需要为别家机构的报告负责。</li>
 * </ul>
 *
 * <h3>🔴 也没有 Excel 导入方法</h3>
 * 导入（§11.2.3）的行级校验、指纹去重与异步任务是 I2-d，
 * 它会<b>复用</b>本接口的校验逻辑但走另一条写入路径
 * （整批共用一份来源说明文件、{@code source_type = IMPORT}）。
 * 所以本接口的方法签名里刻意不带「批量」的形状 ——
 * 带的话导入就会顺手把 200 条塞进 {@code createCase} 循环调用，
 * 而那样每一条都会各自查一次数据源、各自算一次指纹，
 * 且行级错误没法收集（异常会中断整批）。
 *
 * <p>🔴 复用点是<b>唯一一个</b>方法 {@link #buildImportRow}：它跑与 {@code createCase}
 * <b>完全相同</b>的那一份业务校验与装配，但<b>不写库</b>、把 DO 交回去。
 * 「校验逻辑复用」如果不落成一个具体的方法，落地形态就一定是
 * 导入那边把 {@code createCase} 抄一遍 —— 而两份装配一定会漂
 * （{@code QlzgCaseController#toRespVOList} 的注释里写着同一句话）。
 *
 * @author 走进新时代
 */
public interface QlzgCaseService {

    /**
     * 🔴 一批导入<b>共用</b>的四个字段，且四样都<b>已经在批次层面校验过</b>
     *
     * <p>为什么要单独一个类型、而不是让导入侧把它们塞进 {@code SaveReqVO}：
     * 这四样<b>不来自文件</b>（文件里那六列只读列会被忽略，见
     * {@code QlzgCaseImportColumn} 的类注释），而 {@code SaveReqVO} 是「一行」的形状。
     * 塞进去的话「谁负责校验」这件事就没有归属了：
     * {@link #buildImportRow} 会照着 {@code createCase} 那份逻辑再校验一遍，
     * 于是 {@code resolveEvidenceFileId} 里的 {@code fileApi.getFileList}
     * 会为<b>同一个</b> {@code evidenceFileId} 被查 20000 次。
     *
     * <p>🔴 所以约定是：这四个值由 {@code QlzgCaseImportServiceImpl} 在<b>批次层面</b>
     * 各校验一次（文件级错误，直接抛），{@link #buildImportRow} 拿到之后
     * <b>不再校验、直接落到行上</b>。契约写在类型上而不是写在注释里 ——
     * 传不进一个没校验过的批次，因为构造它的地方只有一处。
     *
     * @param caseKind       这批案例的案例库类型。🔴 它是召回的<b>硬前提</b>：
     *                       写错一个字母，这批案例照样入库、台账里照样看得见，
     *                       而任何项目都召回不到它们，且没有一处会报错
     * @param sourceId       这批案例共用的数据来源（{@code qlzg_case_source} 的一行）
     * @param evidenceFileId 这批案例共用的「来源说明文件」。§11.2.3：
     *                       批量导入<b>无法逐条附证据</b>，所以整批共用一份
     * @param evidenceKind   那份来源说明文件的佐证类型，枚举 {@code QlzgEvidenceKindEnum}
     */
    record ImportBatch(String caseKind, Long sourceId, Long evidenceFileId, String evidenceKind) {
    }

    /**
     * 创建案例（§11.2.2 屏 3 的「保存」与「保存并继续录下一条」都走这里）
     *
     * <p>🔴 四个字段由服务端决定，不接受入参：{@code enteredBy} / {@code enteredAt}
     * （从登录上下文取）、{@code isVerified}（恒 {@code 0}）、{@code fingerprint}
     * （由 {@code QlzgCaseFingerprint} 算）。理由见 {@code QlzgCaseSaveReqVO} 的类注释。
     *
     * <p>🔴 {@code tenant_id} 由租户拦截器填成当前租户 → 落进<b>本机构私有库</b>。
     * 这是 §1.4 配套 ③：未核实的手动案例不进平台共享库，
     * 它既是全平台数据质量的底线，也是这家机构花钱积累、竞争对手拿不走的资产。
     *
     * @return 编号
     */
    Long createCase(@Valid QlzgCaseSaveReqVO reqVO);

    /**
     * 🔴 造一行<b>导入用</b>的 DO：跑与 {@link #createCase} 完全相同的校验与装配，但<b>不写库</b>
     *
     * <p>为什么是「造好交回去」而不是「直接插」：§11.2.3 要求<b>行级错误、不整批失败</b>，
     * 而收集行级错误的唯一办法是让校验<b>抛出来之后由调用方接住</b>、记下、继续下一行。
     * 写成 {@code importCase(List)} 的话，要么整批一个事务（一行错全批回滚，与要求相反），
     * 要么在 Service 内部收集错误 —— 后者会把「错误报告的形状」这件属于导入层的事
     * 拽进案例 Service，而它的调用方（同步路径 / 异步 worker）需要的形状并不一样。
     *
     * <p>🔴 三样东西与 {@code createCase} 相同且同样不接受入参：
     * {@code enteredBy} / {@code enteredAt}（从登录上下文取，整批是同一个录入人）、
     * {@code isVerified}（恒 {@code 0}）、{@code fingerprint}（由 {@code QlzgCaseFingerprint} 算）。
     * 第四样 {@code sourceType} 恒为 {@code IMPORT}，理由见 {@code QlzgCaseImportColumn} 的
     * {@code SOURCE_TYPE} 那一条：一行一个来源类型的话，同一批 200 条里会混着
     * 声称自己是 API 抓来的行，而那些行躲开 R47 也躲开闸 G-10。
     *
     * <p>🔴 {@code tenant_id} 同样不赋值：交给拦截器填成当前租户 → 本机构私有库（§1.4 配套 ③）。
     * 未核实的案例进平台共享库的话，全平台的召回结果都会跟着变，
     * 而导它进来的那个人不需要为别家机构的报告负责。
     *
     * <p>⚠️ 异步路径上调用它之前<b>必须</b>先建立租户上下文与登录上下文
     * （{@code TenantUtils.execute} + {@code SecurityFrameworkUtils} 那一套），
     * 否则 {@code enteredBy} 取不到会抛 {@code CASE_ENTER_CONTEXT_MISSING} ——
     * 而那一条错误的文案说的是「定时任务或内部调用误触发了这条路径」，
     * 对一次由用户点出来的导入来说是<b>误导</b>。
     *
     * @param reqVO 只含<b>文件里那几列</b>的入参；批次共用的四样从 {@code batch} 取，
     *              所以 {@code reqVO} 上的 {@code caseKind} / {@code sourceId} /
     *              {@code evidenceFileId} / {@code evidenceKind} 一律<b>被忽略</b>
     * @param batch 整批共用的四样，<b>必须先过 {@link #validateImportBatch}</b>，
     *              见 {@link ImportBatch}
     * @return 装配好、可直接 {@code insert} 的 DO
     */
    QlzgCaseDO buildImportRow(QlzgCaseSaveReqVO reqVO, ImportBatch batch);

    /**
     * 🔴 批次层面的校验：一批只跑一次，所以 {@link #buildImportRow} 能逐行省掉这些查询
     *
     * <p>校验三样（{@code caseKind} 不在这里，理由见下）：
     * <ol>
     *   <li><b>数据源存在且本机构可见</b>。{@code buildRow} 对导入行是直接把
     *       {@code batch.sourceId()} 塞进 DO 的、不查库。少这一步的后果<b>不是报错</b>：
     *       案例照样入库，而报告里印出来的是<b>别人家</b>数据源的署名文本
     *       （那段文本由 {@code qlzg_case_source.attribution_required} 逐字生成，闸 G-10）；</li>
     *   <li><b>来源说明文件存在且本机构可见</b>。与人工录入那一条走同一个
     *       {@code requireVisibleEvidenceFile}，所以「佐证材料不得超过 N MB」这类
     *       将来会加的检查只有一处；</li>
     *   <li><b>佐证类型认得</b>。可选值清单是手写在文案里的，两处各写一份的话，
     *       加一个枚举值时漏掉的那一处会继续把合法值报成不认识。</li>
     * </ol>
     *
     * <p>⚠️ {@code caseKind} <b>不在这里校验</b>：判它要靠「本机构可见的品类里
     * 出现过哪些 {@code case_kind}」这份清单，而那份清单由
     * {@code QlzgCaseImportServiceImpl#getImportConfig} 派生给前端做下拉 ——
     * 校验与下拉必须是同一份，否则用户从下拉里选出来的值会被拒。
     * 所以那一条留在导入 Service 里，与派生它的代码放在一起。
     *
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         {@code CASE_IMPORT_SOURCE_REQUIRED} / {@code CASE_IMPORT_EVIDENCE_REQUIRED} /
     *         {@code CASE_SOURCE_NOT_EXISTS}，或佐证材料 / 佐证类型不合法
     */
    void validateImportBatch(ImportBatch batch);

    /**
     * 更新案例
     *
     * <p>🔴 语义是<b>整行替换</b>（可编辑列全量按入参写，入参为空的列写成 SQL NULL），
     * 不是「传什么改什么」。理由：三屏向导的编辑态提交的是<b>整张表单</b>，
     * 而「用户删掉了还原价」与「用户没碰还原价」在这张表单上是同一个形状（都是空）——
     * 与委托方那两个脱敏列不同，这里没有「拿不到原值所以留空」的情形，
     * 所以不需要三态。
     *
     * <p>🔴 五样东西改不了，且改不了这件事<b>写在这个方法的实现里</b>而不是靠拦截器兜：
     * {@code tenant_id}（提升为共享库要单独的动作）、{@code source_type} 与 {@code source_id}
     * （改了会翻转适用哪条披露路径：R47 还是闸 G-10，而已经出稿的报告里嵌的是当时那条）、
     * {@code entered_by} 与 {@code entered_at}（披露文本逐字引用它们，
     * 改掉就等于把一份合规证据变成伪证）、{@code is_verified}（见接口注释）。
     *
     * <p>🔴 平台共享库的行（{@code tenant_id IS NULL}）改不了也删不了
     * （{@code CASE_SHARED_ROW_IMMUTABLE}）。
     */
    void updateCase(@Valid QlzgCaseSaveReqVO reqVO);

    /**
     * 删除案例
     *
     * <p>🔴 已被召回结果引用时抛 {@code CASE_REFERENCED_BY_MATCH}，让用户改用修改 ——
     * 已出稿报告的正文按名次引用了它（《资产评估法》第二十九条：档案保存不少于 30 年）。
     */
    void deleteCase(Long id);

    /**
     * 取当前机构<b>可见</b>的案例（私有 + 共享），取不到返回 {@code null}
     */
    QlzgCaseDO getCase(Long id);

    /**
     * 取当前机构<b>可见</b>的案例，取不到抛 {@code CASE_NOT_EXISTS}
     *
     * <p>🔴 召回面板（I2-c）、终选（I3）、披露生成（I4）都必须走这个方法：
     * 少写一个判空的表现是报告里那条案例的各项修正因子全是空白，
     * 而它是<b>能出稿的</b> —— 没有规则会去判「案例存不存在」。
     */
    QlzgCaseDO validateCaseExists(Long id);

    /**
     * 台账分页。🔴 默认跨私有库与共享库，{@code tenantScope} 只是再收窄，不是可见性开关
     */
    PageResult<QlzgCaseDO> getCasePage(QlzgCasePageReqVO reqVO);

    /**
     * 批量取案例，返回 {@code id -> DO}
     *
     * <p>🔴 只给召回面板与终选列表拼展示字段用，<b>不要</b>拿它做存在性校验 ——
     * 它刻意不抛，少一个 id 就少一个 entry。校验一律走 {@link #validateCaseExists}。
     */
    Map<Long, QlzgCaseDO> getCaseMap(Collection<Long> ids);

    /**
     * 小区名自动补全（§11.2.2 屏 1）
     *
     * <p>🔴 补全源是<b>本机构 + 共享库里已出现过的小区名</b>，不是外部字典，
     * 且<b>不强制</b>从列表里选。两条理由都见
     * {@code QlzgCaseMapper#selectCommunityNameSuggestions} 的注释。
     *
     * @param keyword 已输入的前缀，空则返回空列表
     * @param limit   返回条数上限，可空（默认 20，上限 50）
     */
    List<String> suggestCommunityNames(String keyword, Integer limit);

    /**
     * 🔴 生成 R47 的来源披露文本 —— §1.4 三个强制配套里的<b>配套 ①</b>
     *
     * <p>给屏 3 用：<b>保存之前</b>就要让评估师看到这段文本并确认，
     * 而不是等成稿时才由 R47 报一个 BLOCK。
     * 事后才告诉他「你选的案例缺披露」，他手上已经有一份写好的报告要改；
     * 事前让他确认，这一步的代价是读两行字。
     *
     * <p>🔴 收 {@code SaveReqVO} 而不是 {@code id}：屏 3 的那一刻这一行还没入库。
     * 入库之后再从 {@code QlzgCaseRespVO#disclosureText} 取，两处用的是<b>同一个</b>
     * 生成器（{@code QlzgCaseDisclosureBuilder}），所以文本一定一致 ——
     * 这与 §11.9.1「{@code preview} 与 {@code commit} 必须用同一份规则」是同一条纪律。
     *
     * @param enteredByNickname 录入人昵称。预览时传<b>当前登录用户</b>的昵称
     *                          （还没入库，取不到 {@code enteredBy}）
     * @return 披露文本；{@code sourceType} 不是 {@code MANUAL} 时返回 {@code null}
     */
    String buildDisclosureText(QlzgCaseSaveReqVO reqVO, String enteredByNickname);

    /**
     * 🔴 上传一份佐证材料，返回它的<b>文件编号</b>（§11.2.2 屏 2 / §11.2.3 的来源说明文件）
     *
     * <p>为什么这个方法在本接口上、而不是让前端直接用 infra 的文件接口：
     * {@code POST /infra/file/upload} <b>只返回 URL</b>，拿不到 {@code infra_file.id}，
     * 而 {@code evidence_file_id} 要的就是那个编号；「presign 直传 + /infra/file/create」
     * 那条路虽然返回编号，却落不下正确的 {@code biz_type}（它刻意不收这个字段），
     * 于是存储账单里「案例佐证」永远是 0 且不报错。完整推理写在
     * {@code QlzgCaseEvidenceUploadRespVO} 的类注释里。
     *
     * <p>🔴 {@code bizType} 由本方法<b>写死</b>成 {@code FileBizTypeEnum.QLZG_CASE_EVIDENCE}，
     * 不接受任何来自请求的值 —— 允许客户端指定的话，任何人只要在上传请求里写上
     * {@code QLZG_SEAL}，就能把一个文件放进 {@code @PermitAll} 的过堆下载白名单，
     * 让它变成匿名可下载。
     *
     * <p>⚠️ 这条路<b>过堆</b>（{@code byte[]} 整份进 JVM 堆）。DB / LOCAL / FTP / SFTP
     * 四种存储物理上没有 presign 接口，过堆是那种部署形态的固有代价。
     * 所以体量上限由本方法自己卡（{@code MAX_EVIDENCE_FILE_SIZE_MB}），
     * 且<b>刻意小于</b> {@code spring.servlet.multipart.max-file-size}：
     * 超过 Spring 那道时抛的是 {@code MaxUploadSizeExceededException}，
     * 它没有 qlzg 错误码、前端只能显示「系统异常」。
     *
     * @param file 佐证材料（截图 / 合同 / 中介证明 / 拍卖成交确认书 / 历史报告）
     * @return 文件编号与展示信息
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         {@code CASE_EVIDENCE_FILE_EMPTY} / {@code CASE_EVIDENCE_FILE_TOO_LARGE}，
     *         或读流失败
     */
    QlzgCaseEvidenceUploadRespVO uploadEvidence(MultipartFile file);

}
