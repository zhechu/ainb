package cn.enlev.ainb.module.qlzg.service.file;

import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.infra.api.file.FileApi;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedGetRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileUsagePresignContext;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.qlzg.controller.admin.file.vo.QlzgFilePresignGetReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.file.vo.QlzgFilePresignGetRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.material.QlzgMaterialMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseService;
import cn.enlev.ainb.module.qlzg.service.material.QlzgClientTypeResolver;
import cn.enlev.ainb.module.system.api.permission.PermissionApi;
import cn.hutool.core.collection.CollUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.FILE_PRESIGN_ACTION_NOT_ALLOWED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.FILE_PRESIGN_BIZ_TYPE_FORBIDDEN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.FILE_PRESIGN_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.FILE_PRESIGN_OWNER_NOT_FOUND;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.QLZG_MODULE_NOT_INSTALLED;

/**
 * 启凌智估的文件读取 Service 实现类
 *
 * <h3>🔴 这个类<b>不签发</b>任何 URL，它只回答「该不该签、以什么用途签」</h3>
 * 真正的签名、TTL 夹取、{@code presign_id} 铸造与那一行 {@code INTENT} 计量
 * 全在 {@code FileServiceImpl#presignGetUrl} 一处（方案 §11.14.1 判据 3）。
 * 本类若也自己写一行计量，同一次点击就是两行 ——
 * 账单上收两次钱，而两行除了 {@code presign_id} 之外长得一模一样，
 * 对账时其中一行永远匹配不上访问日志，于是它变成「暂估」，
 * 一个看起来完全合理的解释把重复计费藏了起来。
 *
 * <h3>🔴 为什么不用 {@code @PreAuthorize}，而是在代码里查权限</h3>
 * 需要的权限点<b>取决于文件是哪一类</b>，而那是查了库才知道的：
 * 资料要 {@code qlzg:material:query}、报告要 {@code qlzg:report:query}、
 * 案例佐证要 {@code qlzg:case:query}。注解写不出这个依赖关系。
 *
 * <p>⚠️ 于是有两条<b>不能省</b>的替代动作：
 * <ol>
 *   <li>本端点<b>刻意不新造</b> {@code qlzg:file:presign} 这个权限串。
 *       🔴 一个新权限串在没有对应按钮菜单时，{@code PermissionScanRunner} 只建出一条
 *       {@code menu_id = NULL} 的承载行，而 {@code GrantDecisionService} 会跳过它、
 *       {@code default_effect} 又是 DENY —— 结果是<b>所有非超管静默失去下载能力</b>，
 *       全程 200 无异常，超管自己试还一切正常。复用 {@code :query} 是 qlzg 既有的先例
 *       （四个宿主的导出用的就是 {@code :query} 而不是新造的 {@code :export}）。</li>
 *   <li>进方法先过一道<b>粗闸</b>：三个 {@code :query} 一个都不持有的人，
 *       连 {@code infra_file} 都不该被查一次。少了它，任何登录用户都能拿文件编号
 *       探出「这个编号在本机构存在吗」—— 评估报告的文件名里常带着委托方名字，
 *       泄露「存在」本身就已经是泄露。</li>
 * </ol>
 *
 * <h3>🔴 认领关系是<b>反查</b>出来的，不接受前端传 {@code bizId}</h3>
 * 由 {@code fileId} 去找资料 / 报告 / 案例行，找不到就不签
 * （{@code FILE_PRESIGN_OWNER_NOT_FOUND}）。反过来写等于把授权判据交给调用方声明，
 * 而声明错了不报错 —— 只是把别人项目里的文件签了出去。
 *
 * <p>这一条同时挡住了「本机构自己上传、但不属于 qlzg 任何一条业务线」的文件：
 * 一个 {@code INFRA_COMMON} 的头像即使租户校验能过，也没有业务行认领它。
 *
 * <h3>⚠️ 模板（{@code QLZG_TEMPLATE}）<b>不在</b>本端点的受理范围里</h3>
 * 两个理由，任一条都足够：
 * <ol>
 *   <li>平台预置模板是 {@code tenant_id = 0} 的行，它的 docx 属于<b>平台租户</b>，
 *       而 {@code FileServiceImpl} 的租户校验（B2 那半）会正确地拒掉普通机构的请求。
 *       要让本端点表达「这个文件是平台公开的」，就得放宽全仓<b>唯一</b>那份文件可见性判据 ——
 *       放宽它的直接后果是任何机构能签任何机构的文件。</li>
 *   <li>模板设计器已经有自己的签发路径
 *       （{@code QlzgTemplateDesignServiceImpl#downloadUrl}），
 *       它手里有 {@code templateId}，能直接判「这一版属不属于这个模板」。
 *       方案 §11.14.1 的采集点表里也<b>没有</b>模板下载那一行。</li>
 * </ol>
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgFileAccessServiceImpl implements QlzgFileAccessService {

    /**
     * 向 infra 请求的 TTL。infra 会把它夹进 {@code [60, 300]} 秒，
     * 🔴 <b>实际生效值</b>从返回的 DTO 里回填，不是这里这个数
     */
    private static final int PRESIGN_EXPIRE_SECONDS = 300;

    /**
     * 一类文件的受理策略：需要哪个权限点 + 允许哪些用途
     *
     * <p>🔴 用途白名单的事实源是方案 §11.14.1 的采集点表（判据 6：以枚举与 DDL 为准，
     * 文档跟着代码改，但<b>新增一类文件必须同时出现在那张表里</b>）。
     * 表里写的是：报告下载 = {@code DOWNLOAD}、报告在线预览 = {@code PREVIEW}、
     * 案例证据文件查看 = {@code DOWNLOAD}（溯源弹层打开 {@code snapshot_file_id} 时）。
     *
     * <p>🔴 案例佐证<b>只有</b> {@code DOWNLOAD}，不给 {@code PREVIEW}：
     * 佐证是截图 / 合同扫描件 / 拍卖成交确认书，界面上从来没有「在线看佐证」这个动作，
     * 而「下载」与「预览」在账单上是两行、两个价。
     * 多给一个用途不会报错，只会让某一批流量落进便宜的那一档。
     */
    private record BizPolicy(String permission, List<FileUsageActionEnum> actions) {
    }

    private static final Map<FileBizTypeEnum, BizPolicy> POLICIES = Map.of(
            FileBizTypeEnum.QLZG_MATERIAL, new BizPolicy("qlzg:material:query",
                    List.of(FileUsageActionEnum.PREVIEW, FileUsageActionEnum.DOWNLOAD)),
            FileBizTypeEnum.QLZG_REPORT, new BizPolicy("qlzg:report:query",
                    List.of(FileUsageActionEnum.PREVIEW, FileUsageActionEnum.DOWNLOAD)),
            FileBizTypeEnum.QLZG_CASE_EVIDENCE, new BizPolicy("qlzg:case:query",
                    List.of(FileUsageActionEnum.DOWNLOAD)));

    /**
     * 粗闸用的权限串清单，由 {@link #POLICIES} 派生，🔴 不另写一份字面量
     *
     * <p>两份清单会漂：加一类文件时改了 {@code POLICIES} 忘了改粗闸，
     * 表现是「新加的那一类文件，持有对应 {@code :query} 权限的人也被 403」——
     * 而他明明能在台账里看见这份文件。
     *
     * <p>🔴 按 {@link FileBizTypeEnum#values()} 的顺序遍历，<b>不</b>直接遍历
     * {@code POLICIES.values()}：{@code Map.of} 的迭代顺序是<b>未定义</b>的，
     * 于是这个数组的顺序会在两次 JVM 启动之间变。功能上无所谓
     * （{@code hasAnyPermissions} 与顺序无关），但它会让「按精确参数打桩」的测试
     * 变成间歇性失败，而那种失败查起来像是权限判定时好时坏。
     */
    private static final String[] QUERY_PERMISSIONS = Arrays.stream(FileBizTypeEnum.values())
            .map(POLICIES::get)
            .filter(Objects::nonNull)
            .map(BizPolicy::permission)
            .distinct()
            .toArray(String[]::new);

    /**
     * 🔴 字段名刻意带 {@code qlzg} 前缀，与 {@code QlzgReviewWaiverServiceImpl} 同一条约定：
     * {@code @Resource} 先按<b>名字</b>找 Bean，撞上一个不相干的同名 Bean 就会启动失败
     * （本仓栽过一次，见 {@code subjectMapper}）
     */
    @Resource
    private PermissionApi qlzgPermissionApi;

    @Resource
    private FileApi fileApi;

    @Resource
    private QlzgMaterialMapper materialMapper;

    @Resource
    private QlzgReportMapper reportMapper;

    @Resource
    private QlzgCaseMapper caseMapper;

    /**
     * 🔴 <b>只当「案例库这个模块装没装」的信号用，一次都不调</b>
     *
     * <p>{@code REPORT_ONLY} / {@code REPORT_SIGN} 下 {@code qlzg_case} 这张表<b>不建</b>
     * （D17 ③「关掉的模块不在库里留半张表」），而 {@code caseMapper} 这个 Bean
     * <b>照样存在</b> —— MyBatis 的 Mapper 由 {@code MapperScannerRegistrar} 注册，
     * 它<b>不求值</b> {@code @Conditional}，所以门控摘不掉它。
     * 于是「注入一个 Mapper 就以为模块在」是错的，判据必须落在一个<b>被门控的</b> Bean 上
     * （§2.6.3 第 2 条：问 Bean 存在性，不问配置字符串）。
     *
     * <p>⚠️ 用 {@code ObjectProvider} 而不是 {@code @Autowired(required = false)}：
     * 后者在<b>装配写错</b>（例如哪天 {@code QlzgCaseServiceImpl} 上的注解被误删）时
     * 同样注入 {@code null}，两种「不在」分不清；
     * {@code getIfAvailable()} 会把装配错误原样抛出来
     */
    @Resource
    private ObjectProvider<QlzgCaseService> caseServiceProvider;

    @Resource
    private QlzgClientTypeResolver clientTypeResolver;

    @Override
    public QlzgFilePresignGetRespVO presignGet(QlzgFilePresignGetReqVO reqVO) {
        Long fileId = reqVO.getFileId();
        Long userId = SecurityFrameworkUtils.getLoginUserId();

        // 0. 粗闸：一个 :query 都不持有的人，连 infra_file 都不该被查一次
        requirePermission(userId, QUERY_PERMISSIONS);

        // 1. 取文件行。🔴 FileApi#getFileList 已经带租户过滤，
        //    所以「不存在」与「属于别的机构」都表现为空列表 —— 合成同一条错误码正是为了不区分它们
        FileRespDTO file = CollUtil.getFirst(fileApi.getFileList(Set.of(fileId)));
        if (file == null) {
            throw exception(FILE_PRESIGN_NOT_EXISTS, fileId);
        }

        // 2. 由 biz_type（服务端写入，不接受客户端指定）查受理策略
        FileBizTypeEnum bizType = FileBizTypeEnum.of(file.getBizType());
        BizPolicy policy = POLICIES.get(bizType);
        if (policy == null) {
            // 🔴 公章图走这一条：一个泄露的直链等于交付一枚可复制的印章（§14.4，I30）
            log.warn("[presignGet][文件({}) 的 biz_type({}) 不在直下受理范围内，已拒绝]", fileId, bizType);
            throw exception(FILE_PRESIGN_BIZ_TYPE_FORBIDDEN,
                    bizType.getBizType(), bizType.getDescription());
        }

        // 3. 细闸：这一类文件需要的那个权限点
        requirePermission(userId, policy.permission());

        // 4. 用途。🔴 由调用方声明、服务端按 biz_type 校验，理由见 BizPolicy 的注释
        FileUsageActionEnum action = FileUsageActionEnum.of(reqVO.getAction());
        if (action == null || !policy.actions().contains(action)) {
            throw exception(FILE_PRESIGN_ACTION_NOT_ALLOWED,
                    fileId, reqVO.getAction(), renderAllowedActions(policy));
        }

        // 5. 反查认领方
        Long bizId = resolveClaimantId(bizType, fileId);
        if (bizId == null) {
            log.warn("[presignGet][文件({}) biz_type({}) 没有任何业务行认领，已拒绝签发]", fileId, bizType);
            throw exception(FILE_PRESIGN_OWNER_NOT_FOUND, fileId);
        }

        // 6. 签发（计量在那一处落，本类不写第二行）
        QlzgFilePresignGetRespVO respVO = new QlzgFilePresignGetRespVO();
        respVO.setFileName(file.getName());
        respVO.setFileSize(file.getSize());
        respVO.setMimeType(file.getType());
        respVO.setBizType(bizType.getBizType());
        // 🔴 这里【不 catch UnsupportedOperationException】：非 S3 介质的回落已经在
        //    FileServiceImpl#presignGetUrl 内部做掉了 —— 它当场铸一枚一次性中转令牌，
        //    返回的 url 带着 relay_token，presigned = false、expireSeconds 照样有值。
        //    本类只需要把 DTO 上的三个字段原样搬过来。
        //    ⚠️ 以前这里 catch 住之后回的是【不带令牌的裸 url】，而那条中转路由的老判据
        //    「存储器不支持 presign 就放行」让它照样能下 —— 那就是缺陷 #111 的跨租户匿名下载洞：
        //    洞的一半在 infra 的判据里，另一半在这四处 catch 里，删掉任何一半都堵不上
        FilePresignedGetRespDTO presigned = fileApi.presignGetUrl(file.getUrl(), PRESIGN_EXPIRE_SECONDS,
                FileUsagePresignContext.of(action, bizId)
                        .setClientType(clientTypeResolver.resolve().getClientType()));
        respVO.setUrl(presigned.getUrl());
        respVO.setPresigned(presigned.isPresigned());
        respVO.setExpireSeconds(presigned.getExpireSeconds());
        return respVO;
    }

    /**
     * 权限不足时抛 {@link AccessDeniedException}，🔴 不抛业务异常
     *
     * <p>这样它的表现与 {@code @PreAuthorize} 拦下来时<b>逐字一致</b>：
     * {@code GlobalExceptionHandler} 翻成 {@code code = 403} + 「没有该操作权限」，
     * 前端那套 403 处置照旧生效。换成一个 qlzg 号段里的错误码，
     * 前端就得为「同一个语义」再认一个码 —— 而它认不出来的时候，
     * 用户看到的是一句业务文案，会以为是自己点错了地方。
     */
    private void requirePermission(Long userId, String... permissions) {
        if (userId == null || !qlzgPermissionApi.hasAnyPermissions(userId, permissions)) {
            throw new AccessDeniedException("没有该操作权限");
        }
    }

    /**
     * 由 {@code fileId} 反查认领它的业务行编号
     *
     * <p>🔴 三个分支各自「取编号最小的那一行」，理由写在三个 Mapper 方法的注释里
     * （秒传与批量导入都会让一个文件被多行指着，{@code selectOne} 会抛
     * {@code TooManyResultsException}，而不带 {@code LIMIT 1} 的
     * {@code selectList} 在案例这一支上会把两万行拉进堆）。
     *
     * <p>⚠️ 于是计量行的 {@code biz_id} 归到的是<b>认领方之一</b>，
     * 不一定是用户点的那一个。出账按 {@code tenant_id} + {@code biz_type} 聚合，
     * 这两列在多行之间完全相同，账单金额不受影响。
     */
    private Long resolveClaimantId(FileBizTypeEnum bizType, Long fileId) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        return switch (bizType) {
            case QLZG_MATERIAL -> {
                QlzgMaterialDO material = materialMapper.selectFirstClaimantByFileId(fileId);
                yield material != null ? material.getId() : null;
            }
            case QLZG_REPORT -> {
                QlzgReportDO report = reportMapper.selectFirstClaimantByAnyFileId(fileId);
                yield report != null ? report.getId() : null;
            }
            case QLZG_CASE_EVIDENCE -> {
                // 🔴 先问「案例库这个模块装没装」，再查表。
                //    REPORT_ONLY / REPORT_SIGN 下 qlzg_case 【不建】（D17 ③），
                //    直接查会把一个 BadSqlGrammarException 打在真实请求路径上 ——
                //    它说的是「表 qlzg_case 不存在」，运维会去翻数据库迁移记录，
                //    而真正的原因是这个部署形态压根没有案例库。
                //    ⚠️ 这一支【刻意抛】而不是像 default 那样返回 null：
                //    返回 null 会走到 FILE_PRESIGN_OWNER_NOT_FOUND（「没有任何业务行认领」），
                //    那是一句假话 —— 不是没人认领，是这个部署里不存在「认领」这回事
                if (caseServiceProvider.getIfAvailable() == null) {
                    log.warn("[resolveClaimantId][文件({}) 是案例佐证，但本部署没有装配「案例库」模块，已拒绝]",
                            fileId);
                    throw exception(QLZG_MODULE_NOT_INSTALLED, QlzgModuleEnum.CASE.getName());
                }
                QlzgCaseDO caseRow = caseMapper.selectFirstVisibleClaimantByEvidenceFileId(tenantId, fileId);
                yield caseRow != null ? caseRow.getId() : null;
            }
            // 走不到这里：受理范围之外的 biz_type 在上一步就已经被拒了。
            // 🔴 留着这一支而不是抛，是因为枚举将来会加值，
            //    而「加了一个值、忘了加策略」应当表现为一次 403，不是一次 500
            default -> null;
        };
    }

    /**
     * 把允许的用途渲染成人话，供 {@code FILE_PRESIGN_ACTION_NOT_ALLOWED} 的第三个占位符用
     *
     * <p>🔴 列<b>枚举的中文描述</b>而不是码值：报错是给评估师看的，
     * 一句「允许的用途是：PREVIEW, DOWNLOAD」对他没有任何用处，
     * 他会以为这是系统内部错误然后去点刷新。
     * 码值也一起给，因为前端与运维查日志时要能把它与请求体对上。
     *
     * <p>{@code actions} 是 {@link List} 而不是 {@code Set}，为的就是这里的顺序确定 ——
     * {@code Set.of} 的迭代顺序未定义，两次报错的措辞会不一样，
     * 而「同一句话两次说得不同」会让人以为背后有两套判定。
     */
    private static String renderAllowedActions(BizPolicy policy) {
        StringJoiner joiner = new StringJoiner("、");
        for (FileUsageActionEnum action : policy.actions()) {
            joiner.add(action.getDescription() + "（" + action.getAction() + "）");
        }
        return joiner.toString();
    }

}
