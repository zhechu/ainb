package cn.enlev.ainb.module.qlzg.service.project;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.common.util.collection.CollectionUtils;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.module.qlzg.controller.admin.project.vo.QlzgProjectPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.project.vo.QlzgProjectSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.project.vo.QlzgProjectVoidReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.material.QlzgMaterialMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.project.QlzgProjectMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.subject.QlzgSubjectMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgEntityTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgProjectStatusEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.client.QlzgClientService;
import cn.enlev.ainb.module.qlzg.service.fielddef.QlzgExtFieldValidator;
import cn.enlev.ainb.module.qlzg.service.no.QlzgNoGenerator;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewModeResolver;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewWaiverService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.*;

/**
 * 评估项目 Service 实现
 *
 * <h3>🔴 为什么这里注入的是两个 <b>Mapper</b> 而不是两个 Service</h3>
 * {@link QlzgSubjectMapper} 与 {@link QlzgMaterialMapper} 只被用来<b>数个数</b>
 * （删除前的空壳判定、改品类前的空壳判定）。
 * 注入 Service 会成环：{@code QlzgSubjectServiceImpl} 要调
 * {@link QlzgProjectService#validateProjectExists}，而这里反过来要它 ——
 * 字段注入的循环依赖<b>只在某些启动顺序下</b>才炸成 {@code BeanCurrentlyInCreationException}，
 * 也就是说它会在一台机器上起得来、在另一台起不来。Mapper 没有依赖，构不成环。
 * 同一条理由见 {@code QlzgClientServiceImpl} 注入 {@link QlzgProjectMapper} 处的注释。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgProjectServiceImpl implements QlzgProjectService {

    /**
     * 法第 27 条：承办评估专业人员不得少于两名
     *
     * <p>🔴 这个数字<b>不进</b> {@code expr_params}，与 R26 的「三段」同源：
     * 它是法条写死的，不是行业惯例（对照 R48 的 {@code minCases = 3}，那是惯例，可调）。
     */
    private static final int APPRAISER_MIN_COUNT = 2;

    @Resource
    private QlzgProjectMapper projectMapper;

    @Resource
    private QlzgSubjectMapper qlzgSubjectMapper;

    @Resource
    private QlzgMaterialMapper materialMapper;

    @Resource
    private QlzgClientService clientService;

    @Resource
    private QlzgCategoryService categoryService;

    @Resource
    private QlzgNoGenerator noGenerator;

    @Resource
    private QlzgExtFieldValidator qlzgExtFieldValidator;

    /**
     * 🔴 <b>只当「机器复核这个模块装没装」的信号用，一次都不调</b>
     *
     * <p>退化形态（{@code REPORT_ONLY} / {@code REPORT_SIGN}）下 {@code review} 模块整个不装配，
     * 于是 {@code QlzgReviewModeResolver} 这个 {@code @QlzgModuleGate(REVIEW)} 的 Bean 不存在，
     * 而 {@code qlzg_org_review_config} 这张表也<b>不建</b>（D17 ③）。
     * 判据落在 Bean 存在性上而不是读 {@code enlev.qlzg.modules} 这个字符串，
     * 是 §2.6.3 第 2 条的要求；用 {@code ObjectProvider} 而不是
     * {@code @Autowired(required = false)} 的理由与 {@code QlzgReportServiceImpl} 里那段逐字相同
     */
    @Resource
    private ObjectProvider<QlzgReviewModeResolver> reviewModeResolverProvider;

    /**
     * 🔴 属 {@code core}，<b>不</b>跟着 {@code review} 一起消失（D17 ②），
     * 所以它是退化形态下唯一还能写 {@code qlzg_review_waiver} 的入口
     */
    @Resource
    private QlzgReviewWaiverService reviewWaiverService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createProject(QlzgProjectSaveReqVO reqVO) {
        clientService.validateClientExists(reqVO.getClientId());
        categoryService.validateCategoryUsable(reqVO.getCategoryCode());
        if (reqVO.getBaseDate() == null) {
            throw exception(PROJECT_BASE_DATE_REQUIRED);
        }
        List<Long> appraiserUserIds = validateAndDedupAppraisers(reqVO.getAppraiserUserIds());
        validateProcedureLimit(reqVO);
        boolean degradedStatutoryAck = requireDegradedStatutoryAck(reqVO, null);

        QlzgProjectDO project = BeanUtils.toBean(reqVO, QlzgProjectDO.class);
        // 🔴 清掉入参里的 id：Save VO 上带 id 是给修改用的，BeanUtils 会照抄。
        //    带着 id 去 insert 等于让只握有 qlzg:project:create 权限的人
        //    指定主键覆盖任意一行（MP 的 insert 在 id 非空时不会重新发号）
        project.setId(null);
        project.setAppraiserUserIds(appraiserUserIds);
        // 🔴 这两个字段刻意不在 Save VO 里，见该 VO 的类注释
        project.setProjectNo(noGenerator.generateProjectNo());
        project.setStatus(QlzgProjectStatusEnum.INIT.getStatus());
        // 🔴 负责人 / 归属部门留空时取当前登录用户：数据权限按 owner_dept_id 过滤，
        //    留空的项目会掉出所有人的可见范围（除了超管），表现是「刚建的项目找不到了」
        if (project.getOwnerUserId() == null) {
            project.setOwnerUserId(SecurityFrameworkUtils.getLoginUserId());
        }
        if (project.getOwnerDeptId() == null) {
            project.setOwnerDeptId(SecurityFrameworkUtils.getLoginUserDeptId());
        }
        // 🔴 归一化在 insert 之前，理由与 QlzgSubjectServiceImpl 的 attrs 同一条：
        //    扩展字段不合法就该整个请求失败，而不是先落一行项目再回滚 ——
        //    那样 auto_increment 会白跳一号，而号段跳空在排查「这一行是谁建的」时是干扰项。
        //    而 BeanUtils 复制不过去（VO 叫 ext、DO 叫 extJson），所以这里必须显式赋值
        project.setExtJson(qlzgExtFieldValidator.normalize(
                QlzgEntityTypeEnum.PROJECT.getType(), reqVO.getExt(), null));
        try {
            projectMapper.insert(project);
        } catch (DuplicateKeyException ex) {
            // 🔴 唯一能撞的唯一键是 uk_tenant_project_no(tenant_id, project_no)。
            //    发号走 Redis INCR（或 infra 发号器，它也是 Redis 计数），
            //    所以撞号只在 Redis 数据丢失后同一天内重新从 1 开始时发生 ——
            //    罕见，但不处理的话用户看到的是一句「系统异常」，
            //    而正确的动作（再提交一次，会拿到新号）他猜不到。
            log.warn("[createProject][项目编号({}) 撞了 uk_tenant_project_no，多半是 Redis 计数丢失]",
                    project.getProjectNo(), ex);
            throw exception(PROJECT_NO_DUPLICATE, project.getProjectNo());
        }
        // 🔴 留痕必须在 insert 【之后】：这一行的 scope_ref_id / project_id 都是项目主键，
        //    而主键由上面那次 insert 生成。同一个事务里，所以项目回滚它也回滚 ——
        //    那是对的：不存在的项目不该有一行「立项人确认过告知」
        if (degradedStatutoryAck) {
            reviewWaiverService.recordDegradedStatutoryAck(project.getId());
        }
        return project.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateProject(QlzgProjectSaveReqVO reqVO) {
        QlzgProjectDO existing = validateProjectModifiable(reqVO.getId());
        clientService.validateClientExists(reqVO.getClientId());
        categoryService.validateCategoryUsable(reqVO.getCategoryCode());
        if (reqVO.getBaseDate() == null) {
            throw exception(PROJECT_BASE_DATE_REQUIRED);
        }
        List<Long> appraiserUserIds = validateAndDedupAppraisers(reqVO.getAppraiserUserIds());
        validateProcedureLimit(reqVO);
        validateCategoryChangeAllowed(existing, reqVO.getCategoryCode());
        boolean degradedStatutoryAck = requireDegradedStatutoryAck(reqVO, existing);

        QlzgProjectDO updateObj = BeanUtils.toBean(reqVO, QlzgProjectDO.class);
        updateObj.setAppraiserUserIds(appraiserUserIds);
        // 🔴 ext == null 表示「本次不动扩展字段」，此时不 set —— MP 的 NOT_NULL 字段策略
        //    会让这一列压根不出现在 SET 清单里，旧值原样保留。
        //    而 ext 非 null、归一化后是空 Map 时必须照样 set：那是「用户把扩展字段全清空了」，
        //    不写的话旧值留在库里，表现是「明明清空了、保存也成功了，刷新之后又回来了」
        if (reqVO.getExt() != null) {
            // 🔴 第三个参数是库里现值：停用的字段不在表单里渲染、前端交不上来，
            //    不带过去就会被这次整列覆盖删掉（详见 QlzgExtFieldValidator#carryOverReadOnly）
            updateObj.setExtJson(qlzgExtFieldValidator.normalize(
                    QlzgEntityTypeEnum.PROJECT.getType(), reqVO.getExt(), existing.getExtJson()));
        }
        // 🔴 updateObj 里没有 projectNo / status / voidReason / reviewMode 四个键
        //    （Save VO 不含这些字段），加上 MP 的 NOT_NULL 字段策略，所以 updateById 天然不会碰它们。
        //    这是「状态只有一个写入入口」这条纪律在物理层的兜底。
        //    ⚠️ reviewMode 那一条是 I5 才补上的：此前它在 Save VO 里，于是 BeanUtils 会照抄，
        //    项目能被钉成 OFF 而一行留痕都不写 —— 其下报告定稿时抛 REVIEW_OFF_UNTRACED，
        //    报错指着报告、出路却在项目上，而那份授权压根不存在。
        //    由 QlzgReviewModeWritePathGuardTest 钉住，别再把它加回去。
        projectMapper.updateById(updateObj);
        // 🔴 与 createProject 里那一处同一条：同一个事务、同一种留痕，
        //    只是这里项目主键已经在手上（validateProjectModifiable 读出来的 existing）
        if (degradedStatutoryAck) {
            reviewWaiverService.recordDegradedStatutoryAck(reqVO.getId());
        }
    }

    /**
     * 退化形态下承接<b>法定评估业务</b>的告知闸（D17 ⑦ / 测试 #32 ②），返回要不要补留痕
     *
     * <p>🔴 三条判据，缺一条这个闸就有洞：
     * <ol>
     * <li><b>本部署没有装配机器复核</b>。装了就整个跳过 —— 标准形态下法定项目的告知
     *     发生在<b>改复核档位</b>那一刻（{@code QlzgReviewModeService}），
     *     立项这一步再要一次勾选，用户会在两份长得几乎一样的告知之间连点两次「我确认」，
     *     而<b>一个被训练成条件反射的勾选框等于没有勾选框</b>。</li>
     * <li><b>本次请求把项目声明成法定评估业务</b>。</li>
     * <li><b>而且这是一次「从非法定变成法定」</b>（{@code existing} 为 null = 新建，也算）。
     *     🔴 这一条是 update 路径上的洞的补法：项目已经声明为法定、
     *     知情确认行也已经在立项那一刻写过了，此后每一次改委托方 / 改品类 / 改承办人
     *     都<b>不</b>该再要一次勾选。判据落在库里的 {@code is_statutory} 而不是去查留痕行，
     *     是因为「这一列已经是 1」与「那一行已经写过」在本类的事务里是同一件事的两面，
     *     而前者不需要一次查询。</li>
     * </ol>
     *
     * <p>🔴 未勾选时<b>直接抛</b>，<b>不</b>走 {@code assertProcedurallyCompleteAndTrace} 那套
     * 「先写一行拒绝留痕再抛」：那条纪律要的是一个 {@code project_id}，
     * 而新建路径上此刻<b>还没有</b>项目行 —— 写一行 {@code scope_ref_id = null} 的拒绝留痕
     * 会撞 {@link QlzgReviewWaiverRecord} 构造器里的断言，
     * 而为了绕过它去先发一个号再回滚，代价是把 auto_increment 白跳一号（本项目一贯避免）。
     * ⚠️ 于是这里只留一条 {@code log.warn}：「有人在退化形态下试图不确认告知就立法定项目」
     * 这个信号运维看得到，但它<b>不进</b>档案。这与改档位那条路不同，
     * 那条路上项目已经在库里、拒绝留痕写得下去，所以它照写
     *
     * @param reqVO    本次请求
     * @param existing 库里的现值；<b>新建时传 null</b>
     * @return {@code true} = 调用方在项目落库之后要补一行 PROJECT 级知情确认留痕
     */
    private boolean requireDegradedStatutoryAck(QlzgProjectSaveReqVO reqVO, QlzgProjectDO existing) {
        if (!degradedStatutoryAckNeeded(reqVO.getIsStatutory(), existing)) {
            return false;
        }
        if (!Boolean.TRUE.equals(reqVO.getStatutoryAcknowledged())) {
            log.warn("[requireDegradedStatutoryAck][本部署没有装配机器复核模块，"
                    + "项目({}) 声明为法定评估业务但未勾选告知确认，已拒绝]",
                    existing == null ? reqVO.getProjectName() : existing.getProjectNo());
            throw exception(REVIEW_WAIVER_ACK_REQUIRED);
        }
        return true;
    }

    @Override
    public boolean isStatutoryAckRequired(Long projectId) {
        return degradedStatutoryAckNeeded(Boolean.TRUE,
                projectId == null ? null : validateProjectExists(projectId));
    }

    /**
     * 「在当前部署形态下，把 {@code is_statutory} 设成 {@code true} 需不需要勾选告知」
     *
     * <p>🔴 抽出来是给<b>两个</b>调用方共用的：写路径上的
     * {@link #requireDegradedStatutoryAck}（判据 + 抛）与读路径上的
     * {@link #isStatutoryAckRequired}（前端问「要不要弹那块红色警示区」）。
     * 各写一份的话两者会漂开，而漂开的表现是<b>静默</b>的：
     * 前端不问就不弹、用户没勾、提交上来被后端拦下，
     * 用户看到的是一个「我明明什么都没做却报错」的表单
     *
     * @param reqIsStatutory 本次请求要把项目声明成什么；
     *                       {@link #isStatutoryAckRequired} 恒传 {@code TRUE}，
     *                       因为它回答的是「<b>如果</b>声明为法定」这个前提问题
     * @param existing       库里的现值，新建时传 {@code null}
     */
    private boolean degradedStatutoryAckNeeded(Boolean reqIsStatutory, QlzgProjectDO existing) {
        // 🔴 Bean 存在性，不是 enlev.qlzg.modules 这个字符串（§2.6.3 第 2 条）。
        //    可执行判据见 ModuleAssemblyDisciplineTest（测试 #31 ②）：
        //    service 包下 modules.contains 必须零命中
        if (reviewModeResolverProvider.getIfAvailable() != null) {
            return false;
        }
        if (!Boolean.TRUE.equals(reqIsStatutory)) {
            return false;
        }
        return existing == null || !Boolean.TRUE.equals(existing.getIsStatutory());
    }

    @Override
    public void voidProject(QlzgProjectVoidReqVO reqVO) {
        QlzgProjectDO existing = validateProjectExists(reqVO.getId());
        if (QlzgProjectStatusEnum.VOIDED.getStatus().equals(existing.getStatus())) {
            // 🔴 幂等拒绝而不是覆盖：第二次作废会把 voided_at / voided_by 冲成新的，
            //    于是「谁在什么时候决定不做了」这个法第 26 条的责任落点被改掉了，
            //    而改动本身不留痕迹（updater 只说「有人改过」，说不出改的是哪一列）
            throw exception(PROJECT_VOIDED, existing.getProjectNo());
        }
        QlzgProjectDO updateObj = new QlzgProjectDO();
        updateObj.setId(existing.getId());
        updateObj.setStatus(QlzgProjectStatusEnum.VOIDED.getStatus());
        updateObj.setVoidReason(reqVO.getVoidReason().trim());
        // 🔴 服务端当前时刻，不接受前端传入。这里可以用 now()：D5「同输入两次跑结果 bit 级一致」
        //    约束的是**测算路径**上的时间（那些必须从 base_date 取），作废时刻不是测算输入
        updateObj.setVoidedAt(LocalDateTime.now());
        updateObj.setVoidedBy(SecurityFrameworkUtils.getLoginUserId());
        projectMapper.updateById(updateObj);
        log.info("[voidProject][项目({}/{}) 已作废，操作人({})，理由：{}]",
                existing.getId(), existing.getProjectNo(), updateObj.getVoidedBy(), updateObj.getVoidReason());
    }

    @Override
    public void deleteProject(Long id) {
        QlzgProjectDO existing = validateProjectExists(id);
        long[] counts = countChildren(id);
        if (counts[0] > 0 || counts[1] > 0) {
            throw exception(PROJECT_NOT_EMPTY_FOR_DELETE, existing.getProjectNo(), counts[0], counts[1]);
        }
        // 🔴 逻辑删除。空壳项目没有标的，所以也不存在 qlzg_subject_index 的投影行要清
        projectMapper.deleteById(id);
    }

    @Override
    public QlzgProjectDO getProject(Long id) {
        return projectMapper.selectById(id);
    }

    @Override
    public QlzgProjectDO validateProjectExists(Long id) {
        QlzgProjectDO project = projectMapper.selectById(id);
        if (project == null) {
            throw exception(PROJECT_NOT_EXISTS);
        }
        return project;
    }

    @Override
    public QlzgProjectDO validateProjectModifiable(Long id) {
        QlzgProjectDO project = validateProjectExists(id);
        if (QlzgProjectStatusEnum.VOIDED.getStatus().equals(project.getStatus())) {
            throw exception(PROJECT_VOIDED, project.getProjectNo());
        }
        return project;
    }

    @Override
    public void updateProjectStatus(Long id, String status) {
        if (QlzgProjectStatusEnum.of(status) == null) {
            throw invalidParamException("项目状态（{}）不认识，可选值见 QlzgProjectStatusEnum", status);
        }
        QlzgProjectDO existing = validateProjectModifiable(id);
        if (Objects.equals(existing.getStatus(), status)) {
            // 🔴 幂等：资料确认会被重复调用（用户点两次、前端重试），
            //    每次都写一遍会白白产生一条 update_time 变化，
            //    而 update_time 是「这个项目最后被动过」的唯一线索
            return;
        }
        QlzgProjectDO updateObj = new QlzgProjectDO();
        updateObj.setId(id);
        updateObj.setStatus(status);
        projectMapper.updateById(updateObj);
        log.info("[updateProjectStatus][项目({}) 状态 {} → {}]", id, existing.getStatus(), status);
    }

    @Override
    public void markProcedureLimited(Long id, boolean limited, String reason) {
        QlzgProjectDO existing = validateProjectModifiable(id);
        String trimmed = StrUtil.trimToNull(reason);
        if (limited && trimmed == null) {
            // 🔴 不抛，理由见接口注释：这段文字由召回结果拼，拼不出来是代码问题
            log.warn("[markProcedureLimited][项目({}) 被标成受限程序，但没有理由文字]", id);
        }
        if (Objects.equals(Boolean.TRUE.equals(existing.getProcedureLimited()), limited)
                && Objects.equals(existing.getProcedureLimitReason(), limited ? trimmed : null)) {
            // 幂等：同一个项目重算一次会把同样的标记再写一遍，
            // 而 update_time 是「这个项目最后被动过」的唯一线索，不该被无意义的写覆盖
            return;
        }
        // 🔴 必须用 LambdaUpdateWrapper，不能用 updateById：
        //    MP 的默认字段策略是 NOT_NULL，会把 null 字段整个跳过 ——
        //    于是「清掉受限标记」这个动作（limited=false、reason=null）会静默地什么都不做，
        //    而调用方拿到的是「更新成功」
        projectMapper.update(null, new LambdaUpdateWrapper<QlzgProjectDO>()
                .set(QlzgProjectDO::getProcedureLimited, limited)
                .set(QlzgProjectDO::getProcedureLimitReason, limited ? trimmed : null)
                .eq(QlzgProjectDO::getId, id));
        log.info("[markProcedureLimited][项目({}) 受限程序 {} → {}]",
                id, existing.getProcedureLimited(), limited);
    }

    @Override
    public Map<Long, QlzgProjectDO> getProjectMap(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            // 🔴 HashMap 不是 Map.of()：不可变空 Map 的 get(null) 抛 NPE。
            //    理由全文见 QlzgSubjectServiceImpl#getSubjectMap
            return new HashMap<>();
        }
        return CollectionUtils.convertMap(projectMapper.selectList(QlzgProjectDO::getId, ids),
                QlzgProjectDO::getId);
    }

    @Override
    public PageResult<QlzgProjectDO> getProjectPage(QlzgProjectPageReqVO reqVO) {
        return projectMapper.selectPage(reqVO);
    }

    /**
     * 🔴 去重 + 校验承办人不少于两名
     *
     * <p>🔴 <b>去重是校验的前提，不是顺手做的清理</b>：{@code [2048, 2048]} 的长度是 2，
     * 直接判长度会让「同一个人填两遍」通过法第 27 条的检查 ——
     * 而这条法条要防的正是「一个人出具两份署名」，它是这份报告在法律上是否成立的前提。
     * 这类 bug 在系统里的表现是<b>什么都没有</b>：立项成功、报告出稿、署名两个位置是同一个人。
     *
     * <p>🔴 返回<b>去重后</b>的列表并回写进 DO：留着 {@code [2048, 2049, 2048]}
     * 会让报告署名出现三次，而 {@code appraiser_user_ids} 的顺序就是署名顺序
     * （见 {@code QlzgProjectDO} 该字段注释）。
     *
     * <p>用 {@link LinkedHashSet} 而不是 {@code stream().distinct()}：
     * 两者都保序，但 {@code LinkedHashSet} 让「保序」这件事写在类型上，
     * 而下一个人把 {@code distinct()} 改成 {@code collect(toSet())} 是极常见的重构 ——
     * 那一下就把署名顺序变成了 {@code HashSet} 的哈希序，且不报错。
     *
     * @return 去重后的有序列表，可直接落库
     */
    private List<Long> validateAndDedupAppraisers(List<Long> appraiserUserIds) {
        if (appraiserUserIds == null || appraiserUserIds.isEmpty()) {
            throw exception(PROJECT_APPRAISER_TOO_FEW, 0);
        }
        Set<Long> distinct = new LinkedHashSet<>(appraiserUserIds);
        // 🔴 先剔 null 再判长度：[2048, null] 去重后长度是 2，
        //    会当成「两名承办人」通过，而报告署名的第二个位置是一个空洞
        distinct.remove(null);
        if (distinct.size() < APPRAISER_MIN_COUNT) {
            throw exception(PROJECT_APPRAISER_TOO_FEW, distinct.size());
        }
        return new ArrayList<>(distinct);
    }

    /**
     * 声明了程序受限就必须写理由
     *
     * <p>🔴 这里只判<b>非空白</b>，不判「三段齐不齐」。三段的结构性校验是
     * R26（{@code 程序受限三段披露}）的职责，而 R26 判的是<b>报告章节 S08</b> 的三个布尔
     * （{@code restrictionFactDisclosed} / {@code impactDisclosed} /
     * {@code alternativeProcedureDisclosed}），三段文本从 {@code qlzg_phrase}
     * 的 {@code DISCLOSURE} 话术模板取，不是从本列入。
     *
     * <p>⚠️ 所以本列与 R26 判的是<b>两个不同的产物</b>：本列是立项时记的一句说明，
     * R26 判的是报告里的正式披露段。在这里再判一次三段结构会得到两个会漂移的检查点，
     * 而且本列是自由文本、R26 那三段是模板填空，用同一把尺子量必然大量误报。
     */
    private void validateProcedureLimit(QlzgProjectSaveReqVO reqVO) {
        if (Boolean.TRUE.equals(reqVO.getProcedureLimited()) && StrUtil.isBlank(reqVO.getProcedureLimitReason())) {
            throw exception(PROJECT_PROCEDURE_LIMIT_REASON_REQUIRED);
        }
    }

    /**
     * 改品类的前置判定：项目必须还是空壳
     *
     * <p>理由全文见 {@code PROJECT_CATEGORY_CHANGE_NOT_ALLOWED} 的注释。
     * 🔴 品类码没变时直接放过 —— 修改表单会把品类一起回传，
     * 不先判相等就会让每一次普通保存都去数一遍标的和资料。
     */
    private void validateCategoryChangeAllowed(QlzgProjectDO existing, String newCategoryCode) {
        if (Objects.equals(existing.getCategoryCode(), newCategoryCode)) {
            return;
        }
        long[] counts = countChildren(existing.getId());
        if (counts[0] > 0 || counts[1] > 0) {
            throw exception(PROJECT_CATEGORY_CHANGE_NOT_ALLOWED, existing.getProjectNo(),
                    counts[0], counts[1], existing.getCategoryCode(), newCategoryCode);
        }
    }

    /**
     * 数项目下的标的与资料
     *
     * <p>🔴 两个 count 都走 MP 的逻辑删除（{@code deleted = 0}），这是<b>要的</b>：
     * 判据是「还有没有活着的证据」，已经删掉的资料不构成阻止删除项目的理由。
     * 与 {@code QlzgMaterialMapper#selectMaxUploadBatchSeq} 刻意<b>不加</b> {@code deleted = 0}
     * 是对照 —— 那个判据是「这个批次号被占用过没有」，删掉的批次仍然占用过。
     *
     * @return {@code [标的数, 资料数]}
     */
    private long[] countChildren(Long projectId) {
        long subjectCount = qlzgSubjectMapper.selectCount(QlzgSubjectDO::getProjectId, projectId);
        long materialCount = materialMapper.selectCount(QlzgMaterialDO::getProjectId, projectId);
        return new long[]{subjectCount, materialCount};
    }

}
