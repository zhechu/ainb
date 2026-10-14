package cn.enlev.ainb.module.agent.controller.admin.config;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.module.agent.dal.dataobject.config.AgentConfigDO;
import cn.enlev.ainb.module.agent.dal.dataobject.quota.AgentQuotaDO;
import cn.enlev.ainb.module.agent.framework.agent.core.tool.AgentToolRegistry;
import cn.enlev.ainb.module.agent.framework.agent.core.tool.RiskLevel;
import cn.enlev.ainb.module.agent.service.config.AgentConfigService;
import cn.enlev.ainb.module.agent.service.quota.AgentQuotaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * AI 助手管理员配置
 *
 * <h3>🔴 工具清单在这里是只读快照，维护入口在「工具管理」页</h3>
 * {@code GET /agent/config/tool-list} 返回的是各内置工具的<b>当前生效值</b>（含展示名/权限/风险/启用/是否需确认），
 * 供总开关页与诊断快速一览。它本身<b>不提供修改</b>——在线维护（改风险/权限/启用等）已迁到工具管理页
 * （{@code /agent/tool-def/registered-*}，见 {@code AgentToolDefController} 与 {@code AgentToolOverrideService}）。
 *
 * <p>历史沿革：早期设计刻意「不给工具开关」，理由是「把权限串/风险等级做成可运行时改写的数据 = 把安全约束交给数据」
 * （想象把不可逆的 {@code datamodel_create} 在界面上改成低风险，它就不再要求用户确认）。
 * 2026-09-28 产品决策推翻了这条底线：<b>内置工具全字段自由维护</b>。为守住安全，放松（降风险/删权限）
 * 虽不拦截，但 {@code AgentToolOverrideService.warnIfRelaxed} 每次 log.warn 留操作人 + 前后值的审计痕迹，
 * 且覆盖按<b>当前租户</b>生效、绝不跨租户污染。详见 {@link AgentToolRegistry} 类注释。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - AI 助手配置")
@RestController
@RequestMapping("/agent/config")
@Validated
public class AgentConfigController {

    @Resource
    private AgentConfigService configService;
    @Resource
    private AgentQuotaService quotaService;
    @Resource
    private AgentToolRegistry toolRegistry;

    // ==================== 总开关 ====================

    @GetMapping("/get")
    @Operation(summary = "获得 AI 助手的租户级配置")
    @PreAuthorize("@ss.hasPermission('agent:config:query')")
    public CommonResult<Map<String, Object>> getConfig() {
        AgentConfigDO config = configService.getConfig();
        Map<String, Object> result = new LinkedHashMap<>();
        // 从未配置过 = 未启用。这里如实返回 false 而不是 null，
        // 免得前端把「没配过」渲染成一个半开半关的开关
        result.put("enabled", config != null && Boolean.TRUE.equals(config.getEnabled()));
        result.put("remark", config == null ? "" : config.getRemark());
        result.put("configured", config != null);
        result.put("updateTime", config == null ? null : config.getUpdateTime());
        result.put("updater", config == null ? null : config.getUpdater());
        return success(result);
    }

    @PutMapping("/update")
    @Operation(summary = "开启或关闭 AI 助手")
    @PreAuthorize("@ss.hasPermission('agent:config:update')")
    public CommonResult<Boolean> updateConfig(@Valid @RequestBody ConfigUpdateReqVO reqVO) {
        configService.updateEnabled(reqVO.getEnabled(), reqVO.getRemark());
        return success(true);
    }

    @Data
    public static class ConfigUpdateReqVO {

        @jakarta.validation.constraints.NotNull(message = "启用状态不能为空")
        private Boolean enabled;

        /**
         * 备注：记录开启的缘由与范围
         *
         * 不是可有可无的装饰 —— AI 助手能改库里的表和流程，
         * 「谁在什么时候因为什么把它打开了」是需要能回答的问题。
         */
        private String remark;

    }

    // ==================== 工具清单（只读快照，维护入口在工具管理页） ====================

    @GetMapping("/tool-list")
    @Operation(summary = "已注册工具的当前生效值快照（只读；在线维护走 /agent/tool-def/registered-*）")
    @PreAuthorize("@ss.hasPermission('agent:config:query')")
    public CommonResult<List<Map<String, Object>>> toolList() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (AgentToolRegistry.ToolDefinition def : toolRegistry.list()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", def.getName());
            item.put("displayName", def.getDisplayName());
            // 分组名此前没下发，前端只能自己按工具名前缀猜 —— 猜不出来的就全堆在一个平铺列表里。
            // 名称目录（/agent/workflow-def/name-catalog）也带这一列，两处同源同一个 getter，不会漂移。
            item.put("groupName", def.getGroupName());
            item.put("description", def.getDescription());
            item.put("permissions", def.getPermissions());
            item.put("risk", def.getRisk().getLevel());
            item.put("riskDescription", def.getRisk().getDescription());
            item.put("enabled", def.isEnabled());
            item.put("requireConfirm", def.isRequireConfirm());
            item.put("overridden", def.isOverridden());
            /*
             * 🔴 声明风险三件套（D4-22）。本端点的定位是「生效值快照」，AI 配置管理页照原样展示没问题；
             * 但它还有第二个消费方 —— agent_def 编辑页拿 requireConfirm 过滤「只读可用工具」，
             * 而后端那道闸（AgentDefServiceImpl 与发布期校验 V3/V11）读的是 getDeclaredRisk()。
             * 降过险的工具于是会被前端放进下拉、点保存/发布时才被拒 —— 界面指了反方向。
             * 修法不是把 risk 改成声明值（那会让本页的「生效值快照」名不副实），
             * 而是两份都给、让预测闸门行为的那一方自己去读 declared*。
             * declaredRequireConfirm 也不能复用 def.isRequireConfirm()：那个 getter 内部走 getRisk()。
             */
            RiskLevel declaredRisk = def.getDeclaredRisk();
            item.put("declaredRisk", declaredRisk.getLevel());
            item.put("declaredRiskDescription", declaredRisk.getDescription());
            item.put("declaredRequireConfirm", declaredRisk.isRequireConfirm());
            item.put("riskOverridden", declaredRisk != def.getRisk());
            result.add(item);
        }
        return success(result);
    }

    // ==================== 配额 ====================

    @GetMapping("/quota/list")
    @Operation(summary = "配额列表")
    @PreAuthorize("@ss.hasPermission('agent:quota:query')")
    public CommonResult<List<AgentQuotaDO>> quotaList() {
        return success(quotaService.listQuotas());
    }

    @PostMapping("/quota/save")
    @Operation(summary = "新增或更新配额")
    @PreAuthorize("@ss.hasPermission('agent:quota:update')")
    public CommonResult<Long> saveQuota(@Valid @RequestBody AgentQuotaDO quota) {
        return success(quotaService.saveQuota(quota));
    }

    @DeleteMapping("/quota/delete")
    @Operation(summary = "删除配额（该维度恢复为不限制）")
    @PreAuthorize("@ss.hasPermission('agent:quota:update')")
    public CommonResult<Boolean> deleteQuota(@RequestParam("id") Long id) {
        quotaService.deleteQuota(id);
        return success(true);
    }

}
