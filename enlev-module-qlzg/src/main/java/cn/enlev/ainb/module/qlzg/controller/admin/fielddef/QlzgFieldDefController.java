package cn.enlev.ainb.module.qlzg.controller.admin.fielddef;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.module.infra.framework.formdesign.core.contract.WidgetContract;
import cn.enlev.ainb.module.infra.framework.formdesign.core.contract.WidgetContractRegistry;
import cn.enlev.ainb.module.qlzg.controller.admin.fielddef.vo.QlzgExportConfigRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.fielddef.vo.QlzgFieldDefRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.fielddef.vo.QlzgFieldDefSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.fielddef.QlzgFieldDefDO;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter;
import cn.enlev.ainb.module.qlzg.service.fielddef.QlzgFieldDefService;
import cn.hutool.core.util.StrUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.FIELD_DEF_NOT_EXISTS;

/**
 * 机构自定义扩展字段定义 Controller
 *
 * <h3>🔴 {@code /list} <b>刻意不加</b> {@code @PreAuthorize}，只要登录即可</h3>
 * 理由与 {@code QlzgCategoryController#getSimpleCategoryList} 一模一样，这里再走一遍：
 * 字段定义是<b>五个宿主表单的输入</b>（项目 / 标的 / 委托方 / 资料 / 报告），
 * 而宿主的权限分属四个不同的族（{@code qlzg:project:*} / {@code qlzg:subject:*} /
 * {@code qlzg:client:*} / {@code qlzg:material:*}）。挂在 {@code qlzg:field-def:query} 上就意味着：
 * 管理员给「评估师」配齐了项目与标的的增删改查之后，项目表单底下的扩展字段区<b>仍然是空的</b>，
 * 外加一条跟这一页毫无关系的「无权限」红条。
 *
 * <p>忘勾的表现是「整块没了 + 一条红条」，而<b>表单本身打得开、其它字段都能填</b> ——
 * 用户会以为是机构没配字段，不会想到是漏了一个第五族授权。
 * 用 {@code hasAnyPermissions} 把四个族的串都列上也不解决问题：判定是按<b>动作</b>做的，
 * 只配了 {@code project:create} 没配 {@code project:query} 的角色照样过不去，
 * 要列的串会从 4 个涨到十几个，且每加一个宿主都得回来改这里。
 *
 * <p>为什么这样是安全的：{@code getVisibleFieldDefList} 一律按
 * {@code TenantContextHolder.getRequiredTenantId()} 过滤（{@code tenant_id IN (0, 当前租户)}），
 * 跨租户读不到；而同一租户内读到字段定义不构成泄露 ——
 * 能登录这个机构的评估师<b>本来就要</b>照着这些字段名填表，这正是他们的工作内容。
 * 字段定义里没有任何业务数据，只有「有哪些字段、叫什么、用什么控件」。
 *
 * <p>⚠️ 真正需要 {@code qlzg:field-def:*} 的是下面那些<b>写</b>端点：
 * 改字段定义是「机构的方法学配置」这一层权限，与「填项目」不是一回事。
 *
 * <h3>🔴 没有 {@code qlzg:field-def:delete} 这个权限串</h3>
 * {@code /delete} 一律抛 {@code FIELD_DEF_DELETE_FORBIDDEN}（见
 * {@link QlzgFieldDefService#deleteFieldDef}），所以它挂的是 {@code qlzg:field-def:update}。
 * 若给它标一个 {@code :delete}，{@code PermissionScanRunner} 会照着注解把这一族建进
 * {@code sys_resource}，于是授权树上出现一个<b>勾了也永远不成功</b>的动作 ——
 * 而资源树是只读的、菜单管理里也看不到承载行，<b>建错了没有界面能改回去</b>。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 扩展字段定义")
@RestController
@RequestMapping("/qlzg/field-def")
@Validated
@Slf4j
public class QlzgFieldDefController {

    @Resource
    private QlzgFieldDefService fieldDefService;

    @Resource
    private WidgetContractRegistry widgetContractRegistry;

    @GetMapping("/list")
    @Operation(summary = "获得扩展字段定义列表",
            description = "含停用的行：详情页要显示停用字段的历史值。渲染表单的调用方自己按 enabled 过滤。"
                    + "🔴 本端点只要登录即可，理由见类注释")
    @Parameter(name = "entityType", description = "宿主实体类型，见 QlzgEntityTypeEnum", required = true,
            example = "QLZG_PROJECT")
    @Parameter(name = "scene", description = "渲染场景 FORM / DETAIL；不传表示不按场景过滤（字段管理页就是不传）",
            example = "FORM")
    public CommonResult<List<QlzgFieldDefRespVO>> getFieldDefList(
            @RequestParam("entityType") String entityType,
            @RequestParam(value = "scene", required = false) String scene) {
        List<QlzgFieldDefDO> list = fieldDefService.getVisibleFieldDefList(entityType, scene);
        List<QlzgFieldDefRespVO> result = new ArrayList<>(list.size());
        for (QlzgFieldDefDO fieldDef : list) {
            result.add(toRespVO(fieldDef));
        }
        return success(result);
    }

    @GetMapping("/export-config")
    @Operation(summary = "获得导出的限制",
            description = "四个宿主的导出弹窗要在点「导出」之前就说清上限，而上限是服务端常量。"
                    + "🔴 本端点只要登录即可，理由与 /list 完全相同：它服务的是四个族的导出按钮，"
                    + "挂在任何一个族的权限上，另外三个族的角色都会看到一句与本页无关的「无权限」")
    public CommonResult<QlzgExportConfigRespVO> getExportConfig() {
        return success(new QlzgExportConfigRespVO(QlzgExtColumnExporter.MAX_EXPORT_ROWS));
    }

    @GetMapping("/get")
    @Operation(summary = "获得扩展字段定义详情")
    @Parameter(name = "id", description = "编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:field-def:query')")
    public CommonResult<QlzgFieldDefRespVO> getFieldDef(@RequestParam("id") Long id) {
        QlzgFieldDefDO fieldDef = fieldDefService.getFieldDef(id);
        if (fieldDef == null) {
            throw exception(FIELD_DEF_NOT_EXISTS);
        }
        return success(toRespVO(fieldDef));
    }

    @PostMapping("/create")
    @Operation(summary = "创建扩展字段定义", description = "字段标识创建后不可修改；控件类型 group（分组/子表）一律拒绝")
    @PreAuthorize("@ss.hasPermission('qlzg:field-def:create')")
    public CommonResult<Long> createFieldDef(@Valid @RequestBody QlzgFieldDefSaveReqVO reqVO) {
        return success(fieldDefService.createFieldDef(reqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "更新扩展字段定义",
            description = "宿主实体类型与字段标识都不可改；控件类型只允许同族转换（单行文本↔多行文本、数字↔滑块、下拉↔单选）。"
                    + "🔴 把 enabled 改成 false 时，若有兄弟字段的校验规则引用着它会拒绝"
                    + "（FIELD_DEF_DISABLE_REFERENCED），理由见 /update-enabled")
    @PreAuthorize("@ss.hasPermission('qlzg:field-def:update')")
    public CommonResult<Boolean> updateFieldDef(@Valid @RequestBody QlzgFieldDefSaveReqVO reqVO) {
        fieldDefService.updateFieldDef(reqVO);
        return success(true);
    }

    @PutMapping("/update-enabled")
    @Operation(summary = "启用 / 停用扩展字段定义",
            description = "🔴 停用不物删：表单不再出现该控件，但详情页仍显示历史值并标注（已停用字段），导出也仍带这一列。"
                    + "🔴 若有兄弟字段的校验规则引用着它，停用会被拒绝（FIELD_DEF_DISABLE_REFERENCED）——"
                    + "不拦的话那些规则会静默失效：求值时取不到它的值，"
                    + "「操作数没填就不检查」把整条规则跳过，而界面上它们看着还配着")
    @Parameter(name = "id", description = "编号", required = true, example = "1024")
    @Parameter(name = "enabled", description = "是否启用", required = true, example = "false")
    @PreAuthorize("@ss.hasPermission('qlzg:field-def:update')")
    public CommonResult<Boolean> updateFieldDefEnabled(@RequestParam("id") Long id,
                                                       @RequestParam("enabled") Boolean enabled) {
        fieldDefService.updateFieldDefEnabled(id, Boolean.TRUE.equals(enabled));
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除扩展字段定义",
            description = "🔴 一律拒绝（FIELD_DEF_DELETE_FORBIDDEN）。留着这个端点是为了给一句能读懂的回答，"
                    + "而不是一个 404 —— 前端不会渲染删除按钮，而直接调 API 的人拿到 404 时"
                    + "分不清「端点不存在」与「功能被刻意关掉了」")
    @Parameter(name = "id", description = "编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:field-def:update')")
    public CommonResult<Boolean> deleteFieldDef(@RequestParam("id") Long id) {
        fieldDefService.deleteFieldDef(id);
        return success(true);
    }

    /**
     * 🔴 逐字段显式装配，<b>不用</b> {@code BeanUtils.toBean(fieldDef, QlzgFieldDefRespVO.class)}
     *
     * <p>DO 上的 {@code optionsJson} / {@code validateJson} 是 JSON <b>原文字符串</b>，
     * VO 上是解析后的 {@code Map}。两侧刻意<b>不同名</b>，正是为了让
     * {@code BeanUtils} 这条路连编译都过不去 —— 同名的话它底层（hutool {@code BeanUtil.toBean}）
     * 遇到类型不匹配不会跳过，而是<b>试着转换</b>，最坏的结果是一段按逗号切碎的字符串进了响应体，
     * 而<b>不报错</b>。理由与 {@code QlzgCategoryController#toRespVO} 完全相同。
     */
    private QlzgFieldDefRespVO toRespVO(QlzgFieldDefDO fieldDef) {
        QlzgFieldDefRespVO respVO = new QlzgFieldDefRespVO();
        respVO.setId(fieldDef.getId());
        respVO.setEntityType(fieldDef.getEntityType());
        respVO.setFieldKey(fieldDef.getFieldKey());
        respVO.setFieldLabel(fieldDef.getFieldLabel());
        respVO.setWidgetType(fieldDef.getWidgetType());
        // 控件的显示名从契约里取，让前端不必为了显示一个名字去拉全部 63 个控件的契约。
        // 契约里查不到就原样回显控件类型：那是「库里的值契约不认识」，不该被藏成一个空字符串
        WidgetContract widget = widgetContractRegistry.get(fieldDef.getWidgetType());
        respVO.setWidgetLabel(widget != null ? widget.getLabel() : fieldDef.getWidgetType());
        respVO.setRequired(fieldDef.getRequired());
        respVO.setOptions(parseQuietly(fieldDef.getOptionsJson(), fieldDef, "options_json"));
        respVO.setValidateRule(parseQuietly(fieldDef.getValidateJson(), fieldDef, "validate_json"));
        respVO.setSort(fieldDef.getSort());
        respVO.setScene(fieldDef.getScene());
        respVO.setExportable(fieldDef.getExportable());
        respVO.setEnabled(fieldDef.getEnabled());
        respVO.setPlatform(fieldDef.platformPreset());
        respVO.setCreateTime(fieldDef.getCreateTime());
        return respVO;
    }

    /**
     * 🔴 <b>读出时降级、写入时严格</b>，两侧刻意不对称
     *
     * <p>写入侧（{@code QlzgFieldDefServiceImpl#validateValidateRule}）拒收残缺的规则，
     * 所以这里的坏数据只可能来自<b>有人手工改了库</b>。此时让一行坏 JSON 把整张字段清单
     * 打不开，代价远大于「少显示一条规则」—— 清单打不开意味着这个机构的所有宿主表单
     * 都渲染不出扩展字段区。
     *
     * <p>⚠️ 但降级<b>必须留痕</b>：{@link JsonUtils#parseMap} 失败时返回 {@code null}，
     * 与「这一列本来就是 NULL（没配过）」是同一个返回值。不记 WARN 的话，
     * 界面上「这个字段没有校验规则」这句话就有两种完全不同的真相，而两种都不报错。
     *
     * <p>🔴 原文只截 200 字符进日志：这是配置数据，不含个人信息，但 prod 的日志
     * 不该被一段无上限的 JSON 撑开。
     */
    private Map<String, Object> parseQuietly(String json, QlzgFieldDefDO fieldDef, String column) {
        if (StrUtil.isBlank(json)) {
            return Map.of();
        }
        Map<String, Object> parsed = JsonUtils.parseMap(json);
        if (parsed == null) {
            log.warn("[parseQuietly][字段定义({}) 的 {} 不是合法 JSON，已退回空对象。fieldKey({}) 原文({})]",
                    fieldDef.getId(), column, fieldDef.getFieldKey(), StrUtil.maxLength(json, 200));
            return Map.of();
        }
        return parsed;
    }

}
