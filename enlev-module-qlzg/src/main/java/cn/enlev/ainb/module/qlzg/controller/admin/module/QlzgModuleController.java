package cn.enlev.ainb.module.qlzg.controller.admin.module;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.module.qlzg.controller.admin.module.vo.QlzgModuleFormRespVO;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleProperties;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModulePresets;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.Set;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * 启凌智估<b>部署形态</b> Controller —— 只有一个只读端点
 *
 * <h3>🔴 权限点复用 {@code qlzg:project:query}，<b>不新造</b> {@code qlzg:module:*}</h3>
 * 一个新权限串没有对应的按钮菜单时，{@code PermissionScanRunner} 只建出一条
 * {@code menu_id = NULL} 的承载行，而
 * {@code GrantDecisionService#listAllowedMenuIdsInternal} 一句
 * {@code if (r.getMenuId() == null) continue;} 会把它挡在导航集合外，
 * 加上 {@code default_effect = DENY} —— 结果是<b>所有非超管静默拿不到形态</b>，
 * 全程 200 无异常，横幅不出现，而没人知道它为什么没出现
 * （{@code ErrorCodeConstants} 里 {@code :export} 那一条的教训同源）。
 * 而读形态的人正是要看项目台账的那个人，两个权限点的受众完全重合
 *
 * <h3>⚠️ 刻意<b>没有</b>写端点</h3>
 * §2.6.7 第 3 条：不做运行时动态切换形态，改配置要重启。
 * 一个 {@code PUT /qlzg/module/current} 会让人以为改形态是一次页面操作，
 * 而装配是 Spring 启动期的事 —— 运行时切换等于两套 Bean 图共存
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 启凌智估部署形态")
@RestController
@RequestMapping("/qlzg/module")
@Validated
public class QlzgModuleController {

    @Resource
    private QlzgModuleProperties moduleProperties;

    @GetMapping("/current")
    @Operation(summary = "获得当前部署形态",
            description = "🔴 只读，且改形态要重启（§2.6.7 第 3 条）。"
                    + "前端拿它渲染常驻横幅，不许拿它当业务判据 —— "
                    + "业务判据在各自的端点上（例如 GET /qlzg/project/statutory-notice）")
    @PreAuthorize("@ss.hasPermission('qlzg:project:query')")
    public CommonResult<QlzgModuleFormRespVO> getCurrentForm() {
        Set<QlzgModuleEnum> current = moduleProperties.resolve();
        QlzgModuleFormRespVO respVO = new QlzgModuleFormRespVO();
        respVO.setForm(moduleProperties.getForm());
        respVO.setDegraded(moduleProperties.isDegraded());
        respVO.setModules(current.stream().map(QlzgModuleEnum::getModule).toList());
        respVO.setAbsentModules(Arrays.stream(QlzgModuleEnum.values())
                .filter(item -> !current.contains(item))
                .map(item -> item.getModule() + "(" + item.getDeliveredIn() + ")")
                .toList());
        // 🔴 中文名取自 QlzgModuleEnum#getName()，不是前端另建一份「码 → 中文」的字典：
        //    那份字典会与枚举分叉，而分叉的表现是横幅上印着一个界面上从来不存在的功能名
        respVO.setAbsentDeliveredNames(QlzgModulePresets.absentDelivered(current).stream()
                .map(QlzgModuleEnum::getName)
                .toList());
        return success(respVO);
    }

}
