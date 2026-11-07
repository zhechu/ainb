package cn.enlev.ainb.module.qlzg.service.project;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.module.qlzg.controller.admin.project.vo.QlzgProjectPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.project.vo.QlzgProjectSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.project.vo.QlzgProjectVoidReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;

import java.util.Collection;
import java.util.Map;

/**
 * 评估项目 Service —— §11.1.1 的立项入口
 *
 * <h3>🔴 {@code projectNo} 与 {@code status} 都不在本接口的入参里</h3>
 * 这两个字段各有一条独立的写入路径，且都<b>不经</b> {@code /update}：
 * <ul>
 *   <li>{@code projectNo}：{@code QlzgNoGenerator#generateProjectNo()}，只在 create 时写一次，
 *       之后不可改。它是委托合同、报告、档案三处交叉引用的锚点。</li>
 *   <li>{@code status}：只由 {@link #updateProjectStatus} 写，而它的调用方是<b>业务动作</b>
 *       （资料确认 → MATERIAL、开始测算 → VALUING …），不是用户。
 *       若让它走 {@code /update}，任何人都能把一个空项目一步改成 {@code ARCHIVED} ——
 *       而 {@code ARCHIVED} 是 30 年档案的入口。</li>
 * </ul>
 *
 * @author 走进新时代
 */
public interface QlzgProjectService {

    /**
     * 立项
     *
     * <p>🔴 服务端做四件前端做不了的事：发号（{@code projectNo}）、
     * 判品类可用（{@code validateCategoryUsable}）、判委托方存在（{@code validateClientExists}）、
     * 判承办人<b>去重后</b>不少于两名（法第 27 条）。
     *
     * <p>初始状态恒为 {@code INIT}，不接受入参指定。
     *
     * @return 项目编号
     */
    Long createProject(QlzgProjectSaveReqVO reqVO);

    /**
     * 修改项目
     *
     * <p>🔴 已作废（{@code VOIDED}）的项目抛 {@code PROJECT_VOIDED} —— 作废是终态且不可逆。
     *
     * <p>🔴 本方法<b>不写</b> {@code projectNo} 与 {@code status}，理由见类注释。
     * 所以它用「只更新入参携带的列」的方式落库：
     * MyBatis-Plus 的默认字段策略是 {@code NOT_NULL}，null 字段不进 UPDATE 列表。
     * ⚠️ 连带后果是<b>本方法无法把任何一列改成 NULL</b> ——
     * 需要清空某列时要另写 {@code LambdaUpdateWrapper.set(field, null)}
     * （样板见 {@code QlzgClientServiceImpl#updateClient} 的清空分支）。
     */
    void updateProject(QlzgProjectSaveReqVO reqVO);

    /**
     * 🔴 作废项目：终态、不可逆
     *
     * <p>一次写入四列：{@code status = VOIDED} + {@code void_reason} + {@code voided_at} + {@code voidedBy}。
     * 后三列是脚本 11 加的，理由见该脚本头部第一部分 ——
     * 没有它们，{@code VOIDED} 这个状态在 MVP 里根本走不到，
     * 而 {@code PROJECT_VOIDED} 与 {@code CLIENT_HAS_PROJECT} 里那句「含已作废」就都是死代码。
     *
     * <p>🔴 已经作废过的项目再作废一次是<b>幂等拒绝</b>而不是覆盖：
     * 第二次会把 {@code voided_at} / {@code voided_by} 冲成新的，
     * 于是「谁在什么时候决定不做了」这个《资产评估法》第二十六条要求的责任落点被改掉了，
     * 而改动本身没有任何痕迹。
     */
    void voidProject(QlzgProjectVoidReqVO reqVO);

    /**
     * 删除项目 —— 🔴 只允许删<b>空壳</b>
     *
     * <p>项目下挂了标的或资料时抛 {@code PROJECT_NOT_EMPTY_FOR_DELETE}，让用户改用作废。
     * 理由见该错误码的注释：{@code project_id} 是弱引用、项目是逻辑删除，
     * 所以删掉一个已经传过资料的项目之后，资料行与它们的存储字节都还在库里、还在计费，
     * 而用户在界面上再也没有入口能看到它们。
     *
     * <p>⚠️ 空壳允许删是刻意的：品类选错、委托方选错、刚建就发现填错 ——
     * 这类项目没有产生任何证据，让它以「已作废」的身份永久留在列表里只是噪音。
     */
    void deleteProject(Long id);

    /**
     * 取项目，取不到返回 null
     */
    QlzgProjectDO getProject(Long id);

    /**
     * 取项目，取不到抛 {@code PROJECT_NOT_EXISTS}
     *
     * <p>🔴 标的 Service、资料 Service 必须调这个而不是 {@link #getProject}：
     * {@code getProject} 返回 null，漏一个判空的表现是「往一个不存在的项目下挂标的」，
     * 而 {@code qlzg_subject.project_id} 是弱引用、没有外键，所以数据库不会拦。
     * 那个标的会变成孤儿 —— 界面上任何地方都看不见它，但它的字节占着存储。
     */
    QlzgProjectDO validateProjectExists(Long id);

    /**
     * 取项目并确认它还能被改动：存在 + 未作废
     *
     * <p>🔴 与 {@link #validateProjectExists} 分开，因为两者的错误码指向不同的用户动作：
     * 「不存在」让他回去检查是不是选错了项目，「已作废」让他去新建一单。
     * 合成一个码的话，一个作废项目的操作会显示成「评估项目不存在」，
     * 而用户明明在列表里看得见它。
     */
    QlzgProjectDO validateProjectModifiable(Long id);

    /**
     * 在<b>当前部署形态</b>下，把项目声明为法定评估业务需不需要先勾选告知（D17 ⑦）
     *
     * <p>🔴 这是给<b>前端</b>问的：它要在渲染表单时决定「要不要出现那块不可关闭的红色警示区
     * 与那个勾选框」。标准形态（装配了 {@code review} 模块）下恒为 {@code false} ——
     * 那时法定项目的告知发生在<b>改复核档位</b>那一刻，不在立项这一步，
     * 两处都要勾一遍只会把勾选框训练成条件反射。
     *
     * <p>🔴 判据与写路径上的那道闸<b>共用一个私有方法</b>
     * （{@code QlzgProjectServiceImpl#degradedStatutoryAckNeeded}），
     * 因为漂开的表现是静默的：前端不问就不弹、用户没勾、提交上来被拦，
     * 用户看到一个「我什么都没做却报错」的表单
     *
     * @param projectId 项目编号；<b>传 null 表示新建</b>
     * @return {@code true} = 必须先勾选告知，否则 {@code create} / {@code update}
     *         会抛 {@link cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants#REVIEW_WAIVER_ACK_REQUIRED}
     */
    boolean isStatutoryAckRequired(Long projectId);

    /**
     * 🔴 推进项目状态 —— 状态<b>唯一</b>的写入入口
     *
     * <p>调用方是业务动作，不是用户：资料确认 → {@code MATERIAL}（I1-d）、
     * 开始测算 → {@code VALUING}（I3）、成稿 → {@code REPORTING}（I4）。
     *
     * <p>🔴 已作废的项目不允许被推进（抛 {@code PROJECT_VOIDED}）。
     *
     * <p>⚠️ 本方法<b>不校验迁移是否合法</b>（例如不允许 {@code ARCHIVED → INIT}）：
     * 合法迁移集合取决于当前部署装了哪些模块 —— {@code REVIEWING} / {@code SIGNED} /
     * {@code ARCHIVED} 三个状态属可被整块关掉的 {@code workflow} / {@code sign} / {@code archive}
     * （§2.6 退化形态），把迁移表写死在 core 层等于让 core 替可关模块做决定。
     * 迁移表在 I4 的报告状态机里，见 {@code QlzgProjectStatusEnum} 的类注释。
     *
     * @param status 目标状态，必须是 {@code QlzgProjectStatusEnum} 里的值
     */
    void updateProjectStatus(Long id, String status);

    /**
     * 🔴 写「受限程序」标记 —— {@code qlzg_project.procedure_limited} <b>唯一</b>的写入入口
     *
     * <p>受限程序 = 因为资料或案例不足，评估程序被限制了（例如比较法只召回到 2 条可比案例，
     * 触发了 R48 的三段披露）。V5 把它做成<b>项目级</b>的一个布尔，
     * 而不是报告级的一段文字，理由是这个标记要能被列表页筛出来
     * （「本机构今年出过多少份受限程序的报告」是质询现场的第一个问题）。
     *
     * <p>🔴 调用方是 <b>I3 落测算那一次</b>，不是导入案例、不是打开召回面板。
     * 判据来自 {@code QlzgCaseRecallRespVO} 的 {@code procedureLimitedRequired} ——
     * 召回面板<b>只给建议</b>，写不写由评估师「用这几条案例测算」这个动作决定。
     * 面板一打开就写的话，一个只是看了看召回结果、最后改用了收益法的项目
     * 会被永久标成受限程序，而这个标记<b>没有界面能改回去</b>。
     *
     * <p>🔴 {@code limited=false} 时<b>照写</b>，不是「只写 true」。
     * 理由：同一个项目可以先用比较法（受限）、再补一条案例重算（不受限），
     * 第二次要把标记清掉。只写 true 的话这个标记变成单向棘轮，
     * 而一个清不掉的标记会让评估师学会<b>一开始就不点比较法</b>。
     *
     * @param id      项目编号，必填
     * @param limited 是否受限
     * @param reason  受限理由（{@code procedure_limit_reason}）。
     *                🔴 {@code limited=true} 而理由为空时<b>不抛</b>，只记一条 WARN ——
     *                理由是这段文字由召回结果拼出来，拼不出来是代码问题不是用户问题，
     *                而拦住它等于让评估师算不出这个数
     */
    void markProcedureLimited(Long id, boolean limited, String reason);

    /**
     * 批量取项目，返回 {@code id -> DO} 的映射，缺失的 id 不出现在结果里
     *
     * <p>🔴 与 {@code QlzgClientService#getClientMap} 是同一条约定，两条理由也一样：
     * 返回 Map 而不是 List，是因为调用方（标的列表页的「所属项目」列）要按行的
     * {@code projectId} 去取，而 {@code IN} 查询的返回顺序由数据库决定；
     * 「按下标对位」这个错法在两三个项目时是对的，数据多了才错，
     * 表现是列表页的项目名与行内容对不上 —— 没人会当成 bug 报，只会觉得产品做得糙。
     *
     * <p>🔴 只给列表页拼装用，<b>不要</b>拿它做「这些项目都存在吗」的校验：
     * 它刻意不抛，少一个 id 就少一个 entry，调用方看不出区别。
     * 校验一律走 {@link #validateProjectExists} / {@link #validateProjectModifiable}。
     */
    Map<Long, QlzgProjectDO> getProjectMap(Collection<Long> ids);

    PageResult<QlzgProjectDO> getProjectPage(QlzgProjectPageReqVO reqVO);

}
