package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseSourceRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseSourceSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseSourceDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseProviderTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseSourceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * 案例数据来源 Controller
 *
 * <h3>🔴 没有 {@code /page}</h3>
 * 一家机构的数据源是<b>几十行</b>量级（第三方 API 两三家、公开披露四五个渠道、
 * 政府发布两三个口径），与委托方那种上万行的主数据不是一个量级。
 * 分页在这里不是「多做一点」而是<b>做坏一件事</b>：管理页要翻页才看得全，
 * 而导入向导的下拉框不能翻页 —— 于是同一个「取数据源」被写成两条路径，
 * 两条一定会漂，漂了的表现是<b>「向导里能选到管理页上看不见的那个」</b>，
 * 而用户不会把这两件事联系起来（他看到的是「明明选得到，导进去却说数据源不存在」）。
 * 一份 {@code /list} 让「能选的」与「能管的」永远是同一批行。
 *
 * <h3>🔴 没有 {@code /get}</h3>
 * 管理页的编辑弹窗用的就是 {@code /list} 已经拿到的那一行 —— 列表里
 * 每一列都是完整的（含 {@code licenseScope} 与 {@code attributionRequired}），
 * 没有任何字段需要额外查库才拼得出来。再加一个 {@code /get} 只是多一条读路径，
 * 而「详情比列表多一个字段」这种漂移在只读配置数据上最难发现：
 * 两边都返回 200，差别只在编辑弹窗里某个框是空的。
 *
 * <h3>🔴 {@code /list} <b>刻意不加</b> {@code @PreAuthorize}，只要登录即可</h3>
 * 与 {@code QlzgFieldDefController#getFieldDefList} 同一条纪律，这里是它的第二个实例：
 * 这份列表喂<b>两个不同权限族</b>的界面 ——
 * <ul>
 *   <li>「数据源管理」页，属 {@code qlzg:case-source:*} 族；</li>
 *   <li>批量导入向导（I2-d）里的数据源下拉框，属 {@code qlzg:case:*} 族。</li>
 * </ul>
 * 挂在其中任何一个族上，另一个族的界面就会<b>下拉框空着 + 一条与本页无关的「无权限」红条</b>。
 * 而导入向导里那个下拉框空着的后果比红条严重：评估师会以为「本机构还没登记数据源」，
 * 于是把 200 条案例全按「不挂源」导进去 —— 而 {@code source_id} 为空的导入行
 * 拿不到 {@code attribution_required}，<b>闸 G-10 拼不出署名</b>，报告里那句
 * 「来源为 XXX」成了空话，且没有任何一处报错。
 *
 * <p>为什么这样是安全的：{@code getVisibleSourceList} 一律按
 * {@code TenantContextHolder.getRequiredTenantId()} 过滤（{@code tenant_id IN (0, 当前租户)}），
 * 跨租户读不到；同一租户内读到数据源登记不构成泄露 —— 这里没有任何案例数据，
 * 只有「有哪些源、什么性质、直链模板长什么样」，
 * 而 {@code licenseScope} 里那些授权条款本来就是<b>约束全机构每一个人</b>的合同内容。
 *
 * <p>⚠️ 真正需要 {@code qlzg:case-source:*} 的是下面四个<b>写</b>端点：
 * 改数据源登记等于改机构的取证渠道与合同署名口径，与「录一条案例」不是一层权限。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 案例数据来源")
@RestController
@RequestMapping("/qlzg/case-source")
@Validated
@QlzgModuleGate(QlzgModuleEnum.CASE)
public class QlzgCaseSourceController {

    @Resource
    private QlzgCaseSourceService caseSourceService;

    @GetMapping("/list")
    @Operation(summary = "获得数据源列表",
            description = "平台预置 + 本机构自建，🔴 不过滤 status：导入向导要「启用的」，"
                    + "案例详情页要「启用的 + 停用的」（停用的源，历史案例的出处仍要显示），"
                    + "由调用方自己过滤。🔴 本端点只要登录即可，理由见类注释")
    public CommonResult<List<QlzgCaseSourceRespVO>> getCaseSourceList() {
        return success(toRespVOList(caseSourceService.getVisibleSourceList()));
    }

    @PostMapping("/create")
    @Operation(summary = "创建数据源",
            description = "🔴 来源码是【全局】唯一的（唯一键不含 tenant_id），因为导入模板跨环境流转、"
                    + "只能写码不能写 id。占用时报错会说清「占着它的可能是别的机构」")
    @PreAuthorize("@ss.hasPermission('qlzg:case-source:create')")
    public CommonResult<Long> createCaseSource(@Valid @RequestBody QlzgCaseSourceSaveReqVO reqVO) {
        return success(caseSourceService.createCaseSource(reqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "更新数据源",
            description = "🔴 sourceCode 建了就不能改（改了码，已经发出去的导入模板会全部报「数据源不存在」，"
                    + "而用户对着一个看起来一模一样的码排查不出原因）；tenant_id 不在 VO 里，"
                    + "平台预置行本机构改不了（CASE_SOURCE_PLATFORM_ROW_IMMUTABLE）")
    @PreAuthorize("@ss.hasPermission('qlzg:case-source:update')")
    public CommonResult<Boolean> updateCaseSource(@Valid @RequestBody QlzgCaseSourceSaveReqVO reqVO) {
        caseSourceService.updateCaseSource(reqVO);
        return success(true);
    }

    @PutMapping("/update-status")
    @Operation(summary = "启用 / 停用数据源",
            description = "🔴 停用【不】删行：已经引用了这个源的历史案例仍然要能显示出处，"
                    + "停用只是「不再允许新案例挂上来」。要真删得先让名下案例数为 0（跨租户数）")
    @Parameter(name = "id", description = "编号", required = true, example = "1024")
    @Parameter(name = "status", description = "状态：0 停用 / 1 启用；不传按停用处理", example = "0")
    @PreAuthorize("@ss.hasPermission('qlzg:case-source:update')")
    public CommonResult<Boolean> updateCaseSourceStatus(@RequestParam("id") Long id,
                                                        @RequestParam(value = "status", required = false)
                                                        Integer status) {
        caseSourceService.updateCaseSourceStatus(id, status);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除数据源",
            description = "🔴 名下还挂着案例时拒绝（CASE_SOURCE_HAS_CASE）并让用户改用停用。"
                    + "计数是【跨租户】的：平台预置源会被所有机构的案例引用，"
                    + "只数本机构会把「全平台 300 条案例都在引用它」判成「0 条，可以删」，"
                    + "删完那 300 条的 source_id 全部悬空，而拼接处不报错、只输出空串")
    @Parameter(name = "id", description = "编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:case-source:delete')")
    public CommonResult<Boolean> deleteCaseSource(@RequestParam("id") Long id) {
        caseSourceService.deleteCaseSource(id);
        return success(true);
    }

    // ==================== 装配 ====================

    /**
     * 这里<b>可以</b>用 {@code BeanUtils.toBean}，与 {@code QlzgFieldDefController#toRespVO}
     * 刻意逐字段赋值不矛盾：那一侧 DO 上是 JSON <b>原文字符串</b>、VO 上是 {@code Map}，
     * 两侧<b>同名不同类型</b>，hutool 会「试着转换」而不是跳过；
     * 本 VO 的 {@code licenseScope} 两侧同名<b>同类型</b>（DO 上挂 {@code JacksonTypeHandler}，
     * 取出来已经是 {@code Map}），没有可转换错的东西。
     *
     * <p>🔴 唯一需要手补的是 {@code licenseScope} 的 null → {@code {}}：
     * 与 {@code QlzgClientController#toRespVOList} 补 {@code ext} 同一个理由 ——
     * 前端拿到 {@code null} 要么整块不渲染、要么每一处取值都得先判空，两者都不报错。
     * 而写入侧（{@code QlzgCaseSourceServiceImpl#updateCaseSource}）把「空 Map」与「null」
     * 当同一个意思统一存 NULL，所以这个补法不会造成「打开再保存就把值删了」那个坑
     * （它正是 {@code ext_json} 上踩过的 #40）。
     */
    private List<QlzgCaseSourceRespVO> toRespVOList(List<QlzgCaseSourceDO> list) {
        if (list == null || list.isEmpty()) {
            return new ArrayList<>();
        }
        List<QlzgCaseSourceRespVO> result = new ArrayList<>(list.size());
        for (QlzgCaseSourceDO source : list) {
            QlzgCaseSourceRespVO respVO = BeanUtils.toBean(source, QlzgCaseSourceRespVO.class);
            QlzgCaseProviderTypeEnum typeEnum = QlzgCaseProviderTypeEnum.of(source.getSourceType());
            // 认不出来就原样回显：那是「库里的值枚举不认识」（多半是手工改过库），
            // 藏成空字符串会让这一行在管理页上显示成一个空白单元格，而空白看起来像「没填」
            respVO.setSourceTypeDescription(
                    typeEnum != null ? typeEnum.getDescription() : source.getSourceType());
            respVO.setLicenseScope(source.getLicenseScope() != null ? source.getLicenseScope() : Map.of());
            boolean platformPreset = QlzgCaseSourceDO.TENANT_ID_PLATFORM.equals(source.getTenantId());
            respVO.setPlatformPreset(platformPreset);
            respVO.setEditable(!platformPreset);
            result.add(respVO);
        }
        return result;
    }

}
