package cn.enlev.ainb.module.qlzg.controller.admin.phrase;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.module.qlzg.controller.admin.phrase.vo.QlzgPhraseCandidateRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.phrase.vo.QlzgPhraseRenderRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.phrase.vo.QlzgPhraseRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.phrase.vo.QlzgPhraseSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.phrase.QlzgPhraseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgPhraseReviewStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgPhraseSourceEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.phrase.QlzgPhraseScoring;
import cn.enlev.ainb.module.qlzg.service.phrase.QlzgPhraseService;
import cn.hutool.core.util.StrUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_NOT_EXISTS;

/**
 * 话术库 Controller —— §11.6.2 的两张页面：报告作业台的右栏候选面板、话术库管理页
 *
 * <h3>🔴 {@code /candidate-list} 与 {@code /render} <b>刻意不加</b> {@code @PreAuthorize}，只要登录即可</h3>
 * 理由与 {@code QlzgFieldDefController#getFieldDefList} 一模一样，这里再走一遍：
 * 候选面板是<b>报告作业台</b>里的一个部件，而报告作业台要同时读项目、标的、委托方、资料、
 * 模板、参数、测算成果 —— 它的权限分属六个不同的族。挂在 {@code qlzg:phrase:query} 上就意味着：
 * 管理员给「评估师」配齐了报告与项目的增删改查之后，右栏<b>仍然是空的</b>，
 * 外加一条跟这一页毫无关系的「无权限」红条。
 *
 * <p>忘勾的表现是「面板没了 + 一条红条」，而<b>作业台本身打得开、正文能写</b> ——
 * 用户会以为是机构没配话术，不会想到是漏了一个第七族授权。
 * 而话术库<b>空着</b>这件事在本仓还有一层：56 条平台种子一律是 {@code DRAFT}，
 * 机构要用得先 {@code /copy-to-org} 复制成自己的、再由技术负责人审（见脚本 19 的头注释
 * 与 {@link QlzgPhraseService#copyToOrg}）。两种「空」长得一模一样，
 * 叠在一起就再也分不清是漏授权、是没人审、还是压根没复制。
 *
 * <p>为什么这样是安全的：{@code getCandidateList} 一律按
 * {@code TenantContextHolder.getRequiredTenantId()} 过滤，且 Service 侧的 SQL 闸只取
 * {@code review_status = APPROVED}，跨租户读不到、未审核的也读不到；
 * 而同一租户内读到<b>已审核</b>的话术正文不构成泄露 ——
 * 能登录这个机构的评估师本来就要把这段话插进报告，这正是他们的工作内容。
 *
 * <p>🔴 {@code /render} 同理，且它<b>只算不写</b>：{@code usage_count} 的自增不在这里，
 * 在 I4-d 真正把话术插进报告字段那一步（{@code renderForReport} 之后必须调
 * {@code markUsed}，那一对是 I4-d 的义务，见 {@link QlzgPhraseService} 类注释）。
 * 所以反复点「预览」不会把一条话术的「本机构用过 N 次」刷上去，
 * 也就不会把打分公式里的 {@code ln(usage_count+1)×3} 那一项刷成假的排序依据。
 *
 * <h3>🔴 没有 {@code qlzg:phrase:delete} 这个权限串</h3>
 * {@code /delete} 挂的是 {@code qlzg:phrase:update}：删除在这里是一个<b>有条件</b>的动作
 * （{@code usage_count > 0} 一律拒绝，见 {@link QlzgPhraseService#deletePhrase}），
 * 而它与「改一条话术」是同一层权限 —— 都是话术库管理员的活儿。
 * 若给它标一个 {@code :delete}，{@code PermissionScanRunner} 会照着注解把这一族建进
 * {@code sys_resource}，于是授权树上多出一个与 {@code :update} 语义重叠、
 * 而勾不勾都改变不了任何结果的动作 —— 而资源树是只读的、菜单管理里也看不到承载行，
 * <b>建错了没有界面能改回去</b>。
 *
 * <h3>🔴 审核状态只从 {@code /review} 改，不从 {@code /update} 改</h3>
 * 这不是为了少一个端点，是因为<b>审核是一次留痕</b>：{@code reviewPhrase} 服务端自己取
 * {@code SecurityFrameworkUtils.getLoginUserId()} 与 {@code now()}，
 * 收了前端传的值就等于允许「把三年前张三的批准记到这条话术上」。
 * 而 {@code /update} 会把 {@code review_status} 复位成 {@code DRAFT}
 * （改了正文就是改了依据，见 {@link QlzgPhraseService#updateContent}），
 * 两个动作方向相反，混在一个端点里必然有一天写错顺序。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 话术库")
@RestController
@RequestMapping("/qlzg/phrase")
@Validated
@Slf4j
public class QlzgPhraseController {

    @Resource
    private QlzgPhraseService phraseService;

    @Resource
    private QlzgCategoryService categoryService;

    @GetMapping("/candidate-list")
    @Operation(summary = "获得某一节的候选话术（报告作业台右栏）",
            description = "已按 §11.6.2 的六项公式排好序，每条都带「因为：…」这句可解释文本与逐项明细。"
                    + "🔴 只返回 review_status = APPROVED 的行（SQL 闸），未审核的话术不会出现在这里。"
                    + "🔴 本端点只要登录即可，理由见类注释")
    @Parameter(name = "reportId", description = "报告编号", required = true, example = "1024")
    @Parameter(name = "sectionCode", description = "章节码，如 S03。🔴 不传（或传空）时【只】返回不限章节的通用话术，"
            + "不是「返回全部章节的话术」——后者是噪音，且它长得像话术库串味了。"
            + "作业台右栏一律要传当前光标所在的那一节", example = "S03")
    public CommonResult<List<QlzgPhraseCandidateRespVO>> getCandidateList(
            @RequestParam("reportId") Long reportId,
            @RequestParam(value = "sectionCode", required = false) String sectionCode) {
        List<QlzgPhraseService.Candidate> candidates =
                phraseService.getCandidateList(reportId, sectionCode);
        List<QlzgPhraseCandidateRespVO> result = new ArrayList<>(candidates.size());
        for (QlzgPhraseService.Candidate candidate : candidates) {
            result.add(toCandidateRespVO(candidate));
        }
        return success(result);
    }

    @GetMapping("/render")
    @Operation(summary = "把一条话术按当前报告渲染出来（插入前预览）",
            description = "🔴 取数有【两个】命名空间：报告字段优先、标的属性兜底"
                    + "（{@code buildContext} 用 {@code putIfAbsent}，所以报告字段赢了）。"
                    + "🔴 两处都没有的占位符是硬失败（PHRASE_PLACEHOLDER_UNRESOLVED），不是留个空格 ——"
                    + "一处被静默清空的空格在一份法定报告里读起来像「这一项本来就没有」。"
                    + "🔴 warnings 非空时前端必须显示出来再让评估师决定，不要静默插入。"
                    + "🔴 本端点只算不写，不加 usage_count")
    @Parameter(name = "phraseId", description = "话术编号", required = true, example = "1024")
    @Parameter(name = "reportId", description = "报告编号", required = true, example = "1024")
    public CommonResult<QlzgPhraseRenderRespVO> renderForReport(
            @RequestParam("phraseId") Long phraseId,
            @RequestParam("reportId") Long reportId) {
        QlzgPhraseService.Rendered rendered = phraseService.renderForReport(phraseId, reportId);
        QlzgPhraseRenderRespVO respVO = new QlzgPhraseRenderRespVO();
        respVO.setPhraseId(phraseId);
        respVO.setContent(rendered.content());
        respVO.setWarnings(rendered.warnings());
        return success(respVO);
    }

    @GetMapping("/library-list")
    @Operation(summary = "获得话术库列表（管理页）",
            description = "🔴 与 /candidate-list 的区别：这里<b>含未审核与已驳回的行</b>，"
                    + "因为管理员要看得见积压。候选面板那一侧另有一道 SQL 闸，两道都要在。")
    @Parameter(name = "categoryCode", description = "品类码，不传表示不按品类过滤", example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    @Parameter(name = "sectionCode", description = "章节码，不传表示不按章节过滤", example = "S03")
    @PreAuthorize("@ss.hasPermission('qlzg:phrase:query')")
    public CommonResult<List<QlzgPhraseRespVO>> getLibraryList(
            @RequestParam(value = "categoryCode", required = false) String categoryCode,
            @RequestParam(value = "sectionCode", required = false) String sectionCode) {
        List<QlzgPhraseDO> list = phraseService.getLibraryList(categoryCode, sectionCode);
        LabelResolver labels = new LabelResolver(categoryService);
        List<QlzgPhraseRespVO> result = new ArrayList<>(list.size());
        for (QlzgPhraseDO phrase : list) {
            result.add(toRespVO(phrase, labels));
        }
        return success(result);
    }

    @GetMapping("/get")
    @Operation(summary = "获得话术详情")
    @Parameter(name = "id", description = "编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:phrase:query')")
    public CommonResult<QlzgPhraseRespVO> getPhrase(@RequestParam("id") Long id) {
        QlzgPhraseDO phrase = phraseService.getPhrase(id);
        if (phrase == null) {
            throw exception(PHRASE_NOT_EXISTS);
        }
        return success(toRespVO(phrase, new LabelResolver(categoryService)));
    }

    @PostMapping("/create")
    @Operation(summary = "创建话术",
            description = "🔴 新建一律是 DRAFT + MANUAL + usage_count=0 + org_id=当前机构，"
                    + "这四列都不从前端收（理由见 QlzgPhraseSaveReqVO 类注释的那张表）。"
                    + "🔴 正文里的双花括号 {{x}} 会被拒收：那是报告模板的语法，"
                    + "而话术正文是字段的<b>值</b>，poi-tl 不会再扫它一遍，写进去就原样印在法定报告上")
    @PreAuthorize("@ss.hasPermission('qlzg:phrase:create')")
    public CommonResult<Long> createPhrase(@Valid @RequestBody QlzgPhraseSaveReqVO reqVO) {
        return success(phraseService.createPhrase(reqVO));
    }

    @PostMapping("/copy-to-org")
    @Operation(summary = "把一条话术复制成机构自有的一份",
            description = "🔴 这是平台公共话术唯一的活路：平台种子一律以 DRAFT 出厂、机构不能改也不能审它，"
                    + "而候选列表只取 APPROVED —— 没有这个动作，每个机构的候选面板都恒空且不报错。"
                    + "复制出来的是 DRAFT + MANUAL + usage_count=0 + org_id=当前机构，"
                    + "审核状态与命中次数都不继承（继承审核状态等于让机构自己批准一段它没写过的文字）")
    @Parameter(name = "id", description = "被复制的话术编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:phrase:create')")
    public CommonResult<Long> copyToOrg(@RequestParam("id") Long id) {
        return success(phraseService.copyToOrg(id));
    }

    @PutMapping("/update")
    @Operation(summary = "更新话术",
            description = "🔴 平台公共话术（tenant_id = 0）不可修改，只能复制一份成机构自有的再改"
                    + "（PHRASE_PLATFORM_ROW_IMMUTABLE）。"
                    + "🔴 任何一次修改都把 review_status 复位成 DRAFT 并清掉审核人与审核时间 —— "
                    + "改过的文字与审过的文字不是同一段，让它继续顶着 APPROVED 就等于让新内容绕过审核")
    @PreAuthorize("@ss.hasPermission('qlzg:phrase:update')")
    public CommonResult<Boolean> updatePhrase(@Valid @RequestBody QlzgPhraseSaveReqVO reqVO) {
        phraseService.updatePhrase(reqVO);
        return success(true);
    }

    @PutMapping("/update-content")
    @Operation(summary = "只改话术正文",
            description = "与 /update 的区别：这一个只动正文与派生列 placeholders，"
                    + "同样把审核状态复位成 DRAFT。给报告作业台里「改一句话」那个入口用")
    @Parameter(name = "id", description = "编号", required = true, example = "1024")
    @Parameter(name = "content", description = "话术正文", required = true)
    @PreAuthorize("@ss.hasPermission('qlzg:phrase:update')")
    public CommonResult<Boolean> updateContent(@RequestParam("id") Long id,
                                              @RequestParam("content") String content) {
        phraseService.updateContent(id, content);
        return success(true);
    }

    @PutMapping("/review")
    @Operation(summary = "审核话术（质量闸）",
            description = "🔴 审核人与审核时间由服务端取，不从前端收 —— "
                    + "收了就等于允许把别人、别的时间的批准记到这条话术上。"
                    + "🔴 只有 APPROVED 的话术会进候选列表；驳回不是删除，是留痕。"
                    + "🔴 平台公共话术不能由机构审（PHRASE_PLATFORM_REVIEW_FORBIDDEN），"
                    + "出路是 /copy-to-org；前端在 platform=true 的行上不要渲染审核按钮")
    @Parameter(name = "id", description = "编号", required = true, example = "1024")
    @Parameter(name = "reviewStatus", description = "DRAFT / APPROVED / REJECTED", required = true,
            example = "APPROVED")
    @PreAuthorize("@ss.hasPermission('qlzg:phrase:update')")
    public CommonResult<Boolean> reviewPhrase(@RequestParam("id") Long id,
                                             @RequestParam("reviewStatus") String reviewStatus) {
        phraseService.reviewPhrase(id, reviewStatus);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除话术",
            description = "🔴 已被插入过报告的话术（usage_count > 0）一律拒绝"
                    + "（PHRASE_DELETE_USED_FORBIDDEN）：历史报告的溯源指向它，删掉之后那条溯源查不到原文。"
                    + "要让它不再出现在候选里，请驳回审核 —— 驳回是留痕，删除是毁证")
    @Parameter(name = "id", description = "编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:phrase:update')")
    public CommonResult<Boolean> deletePhrase(@RequestParam("id") Long id) {
        phraseService.deletePhrase(id);
        return success(true);
    }

    // ==================== 装配 ====================

    private QlzgPhraseCandidateRespVO toCandidateRespVO(QlzgPhraseService.Candidate candidate) {
        QlzgPhraseDO phrase = candidate.phrase();
        QlzgPhraseScoring.Scored scored = candidate.scored();
        QlzgPhraseCandidateRespVO respVO = new QlzgPhraseCandidateRespVO();
        respVO.setId(phrase.getId());
        respVO.setPhraseName(phrase.getPhraseName());
        respVO.setContent(phrase.getContent());
        respVO.setClauseRef(phrase.getClauseRef());
        respVO.setSectionCode(phrase.getSectionCode());
        respVO.setPlatform(phrase.platformPreset());
        respVO.setUsageCount(phrase.getUsageCount());
        // 🔴 score 是 BigDecimal 且已在服务端定标到 4 位，前端【不得】再做浮点运算或 toFixed：
        //    那会把「同一份报告在两台机器上顺序一致」这个可证明的性质，
        //    换成一个取决于 JS 数字格式的巧合
        respVO.setScore(scored.score());
        respVO.setHitKeys(scored.hitKeys());
        respVO.setTriggered(scored.triggered());
        respVO.setBecause(scored.because());
        respVO.setReasons(scored.reasons());
        respVO.setScoreDetail(scored.detail());
        return respVO;
    }

    /**
     * 🔴 逐字段显式装配，<b>不用</b> {@code BeanUtils.toBean}
     *
     * <p>这里与 {@code QlzgFieldDefController#toRespVO} 的理由<b>不完全相同</b>，要说清楚：
     * 那一个靠「两侧刻意不同名」让 {@code BeanUtils} 连编译都过不去；
     * 而本 VO 的字段名与 DO <b>是对得上的</b>，{@code BeanUtils} 能编译、能跑、也不报错 ——
     * 它只会把 {@code categoryName} / {@code sectionTitle} / {@code reviewStatusLabel} /
     * {@code sourceLabel} / {@code platform} 这五个<b>派生字段静默留成 null</b>。
     * 前端拿到 {@code sectionTitle = null} 时显示的是章节码那一列的空白，
     * 而空白与「这条话术不限章节」在界面上长得一模一样。
     */
    private QlzgPhraseRespVO toRespVO(QlzgPhraseDO phrase, LabelResolver labels) {
        QlzgPhraseRespVO respVO = new QlzgPhraseRespVO();
        respVO.setId(phrase.getId());
        respVO.setPhraseName(phrase.getPhraseName());
        respVO.setCategoryCode(phrase.getCategoryCode());
        respVO.setCategoryName(labels.categoryName(phrase.getCategoryCode()));
        respVO.setSectionCode(phrase.getSectionCode());
        respVO.setSectionTitle(labels.sectionTitle(phrase.getCategoryCode(), phrase.getSectionCode()));
        respVO.setContent(phrase.getContent());
        respVO.setPlaceholders(phrase.getPlaceholders());
        respVO.setClauseRef(phrase.getClauseRef());
        respVO.setTriggerExpr(phrase.getTriggerExpr());
        respVO.setScoreBase(phrase.getScoreBase());
        respVO.setReviewStatus(phrase.getReviewStatus());
        QlzgPhraseReviewStatusEnum reviewStatus = QlzgPhraseReviewStatusEnum.of(phrase.getReviewStatus());
        respVO.setReviewStatusLabel(reviewStatus == null
                ? phrase.getReviewStatus() : reviewStatus.getDescription());
        respVO.setReviewedBy(phrase.getReviewedBy());
        respVO.setReviewedAt(phrase.getReviewedAt());
        respVO.setOrgId(phrase.getOrgId());
        respVO.setUsageCount(phrase.getUsageCount());
        respVO.setSource(phrase.getSource());
        QlzgPhraseSourceEnum source = QlzgPhraseSourceEnum.of(phrase.getSource());
        respVO.setSourceLabel(source == null ? phrase.getSource() : source.getDescription());
        respVO.setPlatform(phrase.platformPreset());
        respVO.setCreateTime(phrase.getCreateTime());
        respVO.setUpdateTime(phrase.getUpdateTime());
        return respVO;
    }

    /**
     * 一次请求内的品类名 / 章节标题解析器
     *
     * <h3>🔴 读出侧一律<b>降级</b>，<b>不</b>抛异常 —— 与写路径刻意不对称</h3>
     * 写路径（{@code QlzgPhraseServiceImpl#validateCodes}）拒收不存在的品类码与章节码，
     * 所以这里的查不到只可能来自三种情况：品类后来被停用了、品类的
     * {@code section_schema} 被手工改坏了、或者这一行是平台种子而当前机构
     * 的品类清单里刻意没有它。
     *
     * <p>三种情况都<b>不该让整张话术库列表打不开</b>：
     * {@code getVisibleCategory} 与 {@code getSectionSchema} 都是抛异常的
     * （{@code CATEGORY_NOT_EXISTS} / {@code CATEGORY_SCHEMA_INVALID}），
     * 直接调它们的结果是「一行坏数据 = 整页白屏」，
     * 而这一页是技术负责人审话术的唯一入口 —— 审不了，
     * 那 56 条种子就永远停在 DRAFT，候选面板永远空着。
     *
     * <p>⚠️ 降级<b>必须留痕</b>：{@code null} 与「这条话术不限品类 / 不限章节」是同一个返回值，
     * 而后者是<b>合法配置</b>（{@code category_code} / {@code section_code} 都可空）。
     * 不记 WARN 的话，界面上「不限」这两个字就有两种完全不同的真相。
     */
    private static final class LabelResolver {

        private final QlzgCategoryService categoryService;
        private final Map<String, String> categoryNames = new HashMap<>();
        private final Map<String, Map<String, String>> sectionTitles = new HashMap<>();

        private LabelResolver(QlzgCategoryService categoryService) {
            this.categoryService = categoryService;
        }

        private String categoryName(String categoryCode) {
            if (StrUtil.isBlank(categoryCode)) {
                return null;
            }
            return categoryNames.computeIfAbsent(categoryCode, this::loadCategoryName);
        }

        private String sectionTitle(String categoryCode, String sectionCode) {
            if (StrUtil.isBlank(sectionCode)) {
                return null;
            }
            return sectionTitles(categoryCode).get(sectionCode);
        }

        private Map<String, String> sectionTitles(String categoryCode) {
            if (StrUtil.isBlank(categoryCode)) {
                return Map.of();
            }
            return sectionTitles.computeIfAbsent(categoryCode, this::loadSectionTitles);
        }

        private String loadCategoryName(String categoryCode) {
            // 用清单而不是 getVisibleCategory：后者查不到时抛 CATEGORY_NOT_EXISTS，
            // 而一条指向已停用品类的话术不该让整张列表打不开
            for (QlzgCategoryDO category : categoryService.getVisibleCategoryList(false)) {
                if (categoryCode.equals(category.getCategoryCode())) {
                    return category.getCategoryName();
                }
            }
            log.warn("[loadCategoryName][话术挂的品类({}) 不在当前机构可见的品类清单里，"
                    + "品类名一列将显示为空。这不是「不限品类」——那一种 category_code 本身是 NULL]", categoryCode);
            return "";
        }

        private Map<String, String> loadSectionTitles(String categoryCode) {
            Map<String, String> titles = new LinkedHashMap<>();
            try {
                collectTitles(categoryService.getSectionSchema(categoryCode).nodes(), titles);
            } catch (RuntimeException e) {
                // 品类停用、section_schema 被手工改坏都会走到这里。
                // 降级成「章节标题列为空」，让列表本身打得开
                log.warn("[loadSectionTitles][品类({}) 的章节树解析失败，章节标题一列将显示为空。原因({})]",
                        categoryCode, e.getMessage());
            }
            return titles;
        }

        private void collectTitles(List<QlzgSectionSchema.Node> nodes, Map<String, String> sink) {
            for (QlzgSectionSchema.Node node : nodes) {
                if (StrUtil.isNotBlank(node.code())) {
                    sink.putIfAbsent(node.code(), node.title());
                }
                collectTitles(node.children(), sink);
            }
        }
    }

}
