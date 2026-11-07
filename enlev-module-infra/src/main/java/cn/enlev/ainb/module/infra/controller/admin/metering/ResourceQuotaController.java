package cn.enlev.ainb.module.infra.controller.admin.metering;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.module.infra.controller.admin.metering.vo.ResourceQuotaDimensionVO;
import cn.enlev.ainb.module.infra.controller.admin.metering.vo.ResourceQuotaRespVO;
import cn.enlev.ainb.module.infra.controller.admin.metering.vo.ResourceQuotaSaveReqVO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.ResourceQuotaDO;
import cn.enlev.ainb.module.infra.enums.metering.QuotaExceedActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.QuotaPeriodTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.ResourceTypeEnum;
import cn.enlev.ainb.module.infra.service.metering.ResourceQuotaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * 资源配额与单价 Controller —— 账单金额的<b>唯一</b>来源
 *
 * <h3>🔴 这一页缺了会是什么样（不是假设，是 2026-11-05 实测到的状态）</h3>
 * {@code infra_resource_quota} 全表 0 行、全仓没有任何配额端点、{@code sql/} 里 0 条种子，
 * 而 {@code ResourceQuotaService#getQuotaList} 的注释写着「给配额管理页用（I6）」——
 * 那个页面从来没被建出来。后果一路传到界面上：
 * {@code MeteringPriceResolver#capture} 恒命中「没有模板行 → return null」，
 * 于是每一条流水的 {@code price_snapshot} 都是空的，账单六行<b>金额全为 null</b>、
 * {@code totalAmount = 0.0}、{@code incompleteLines} 四条。
 * 而账单页自己的文案还写着「真要改，改的是配额表里的单价」——
 * 指向一个<b>没有任何入口</b>的表。D10 ②③（每项都有 price_snapshot、金额手工核算一致）
 * 在这个形态下永远验不了。
 *
 * <h3>🔴 刻意【没有】删除端点</h3>
 * {@code ResourceQuotaDO} 的类注释逐字写着「配额行按周期开、永不删（没有删除入口）」，
 * 而它的唯一键 {@code uk_tenant_resource_period} <b>刻意不含 deleted</b>
 * （含了就重犯 B8：软删一次就再也开不出同一周期）。所以「不想再收这一项的钱」的正确做法是
 * 把 {@code status} 改成关闭、或把单价填 0，不是删行 —— 删掉之后
 * 「上个月那一行是按什么价算的」这个问题就没有载体了。
 *
 * <h3>⚠️ 权限点：读用 {@code infra:metering:query}，写用 {@code infra:metering:update}</h3>
 * 两个串塌缩到同一个 {@code sys_resource} 身份行 {@code infra:metering}（承载菜单 9000051359），
 * 所以授权粒度仍是「能不能进计量对账页」。写权限单独一个串不是为了细粒度授权，
 * 是为了让「改单价」这个动作在权限体系里<b>有自己的名字</b> ——
 * 它决定钱，而 {@code infra_api_access_log} 与操作日志按权限串检索时，
 * 「谁改过价」必须是一个能查的东西。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 资源配额与单价")
@RestController
@RequestMapping("/infra/resource-quota")
@Validated
public class ResourceQuotaController {

    @Resource
    private ResourceQuotaService resourceQuotaService;

    @GetMapping("/dimensions")
    @Operation(summary = "获得七个计费维度（含「本租户配过没有」）",
            description = "🔴 配额页永远显示七行，一行都没配过的时候也要显示 —— "
                    + "「没配过」必须在界面上是可见的，否则账单金额全空会被读成「算错了」")
    @PreAuthorize("@ss.hasPermission('infra:metering:query')")
    public CommonResult<List<ResourceQuotaDimensionVO>> getDimensions() {
        // 一次查完 TOTAL 模板行，七个维度按它判 configured，不做七次查询
        Set<String> configured = new HashSet<>();
        for (ResourceQuotaDO row : resourceQuotaService.getQuotaList(
                QuotaPeriodTypeEnum.TOTAL.getPeriodType(), QuotaPeriodTypeEnum.TOTAL_KEY)) {
            configured.add(row.getResourceType());
        }
        List<ResourceQuotaDimensionVO> list = new ArrayList<>(ResourceTypeEnum.values().length);
        for (ResourceTypeEnum item : ResourceTypeEnum.values()) {
            ResourceQuotaDimensionVO vo = new ResourceQuotaDimensionVO();
            vo.setResourceType(item.getResourceType());
            vo.setName(item.getDescription());
            vo.setUnit(item.getUnit());
            vo.setStock(item.isStock());
            vo.setDefaultPeriodType(item.getDefaultPeriodType().getPeriodType());
            vo.setConfigured(configured.contains(item.getResourceType()));
            list.add(vo);
        }
        return success(list);
    }

    @GetMapping("/list")
    @Operation(summary = "获得某个周期里的配额行",
            description = "不分页：资源类型只有 7 种，一次只看一个周期，上限就是 7 行。"
                    + "不传周期时默认看 TOTAL（开期模板）那一组")
    @Parameter(name = "periodType", description = "周期类型，留空按 TOTAL", example = "TOTAL")
    @Parameter(name = "periodKey", description = "具体周期，留空按 TOTAL", example = "TOTAL")
    @PreAuthorize("@ss.hasPermission('infra:metering:query')")
    public CommonResult<List<ResourceQuotaRespVO>> getQuotaList(
            @RequestParam(value = "periodType", required = false) String periodType,
            @RequestParam(value = "periodKey", required = false) String periodKey) {
        // 🔴 兜到 TOTAL 而不是「查全部周期」：全部周期会把历史行一起捞出来，
        //    而历史行是只读的，混在可编辑的行里最容易被误当成「配错了」
        String type = periodType != null && !periodType.isBlank()
                ? periodType : QuotaPeriodTypeEnum.TOTAL.getPeriodType();
        String key = periodKey != null && !periodKey.isBlank()
                ? periodKey : QuotaPeriodTypeEnum.TOTAL_KEY;
        List<ResourceQuotaRespVO> list = new ArrayList<>();
        for (ResourceQuotaDO row : resourceQuotaService.getQuotaList(type, key)) {
            list.add(convert(row));
        }
        return success(list);
    }

    @GetMapping("/get")
    @Operation(summary = "获得一行配额")
    @Parameter(name = "id", description = "编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('infra:metering:query')")
    public CommonResult<ResourceQuotaRespVO> getQuota(@RequestParam("id") Long id) {
        ResourceQuotaDO quota = resourceQuotaService.getQuota(id);
        return success(quota == null ? null : convert(quota));
    }

    @PostMapping("/create")
    @Operation(summary = "新建一行配额",
            description = "🔴 这是「账单上能算出金额」的前提：没有 TOTAL 模板行，"
                    + "openPeriod 直接返回 null，capture 也就永远取不到单价")
    @PreAuthorize("@ss.hasPermission('infra:metering:update')")
    public CommonResult<Long> createQuota(@Valid @RequestBody ResourceQuotaSaveReqVO createReqVO) {
        return success(resourceQuotaService.createQuota(createReqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "修改一行配额",
            description = "🔴 历史账期的行只读（那一行的单价与上限是当时出账的依据）；"
                    + "当期行可改（capture 读的就是它，而它往往在配价之前就开出来了）；"
                    + "唯一键四列不可改")
    @PreAuthorize("@ss.hasPermission('infra:metering:update')")
    public CommonResult<Boolean> updateQuota(@Valid @RequestBody ResourceQuotaSaveReqVO updateReqVO) {
        resourceQuotaService.updateQuota(updateReqVO);
        return success(true);
    }

    /**
     * DO → VO。🔴 {@code editable} 在这里算，判据与
     * {@code ResourceQuotaServiceImpl#updateQuota} 的规则 ② 是<b>同一个</b>
     * （都走 {@link QuotaPeriodTypeEnum#isPast}），所以两处不会漂
     */
    private static ResourceQuotaRespVO convert(ResourceQuotaDO quota) {
        ResourceQuotaRespVO vo = BeanUtils.toBean(quota, ResourceQuotaRespVO.class);
        ResourceTypeEnum resourceType = ResourceTypeEnum.of(quota.getResourceType());
        vo.setResourceTypeName(resourceType != null ? resourceType.getDescription() : quota.getResourceType());
        QuotaPeriodTypeEnum periodType = QuotaPeriodTypeEnum.of(quota.getPeriodType());
        vo.setPeriodTypeName(periodType != null ? periodType.getDescription() : quota.getPeriodType());
        vo.setActionName(QuotaExceedActionEnum.of(quota.getActionOnExceed()).getDescription());
        vo.setWarnReached(quota.warnReached());
        vo.setExceeded(quota.exceeded());
        vo.setEditable(!QuotaPeriodTypeEnum.isPast(periodType, quota.getPeriodKey(), LocalDateTime.now()));
        return vo;
    }

}
