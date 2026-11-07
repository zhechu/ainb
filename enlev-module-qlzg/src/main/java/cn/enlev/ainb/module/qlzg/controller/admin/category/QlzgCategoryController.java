package cn.enlev.ainb.module.qlzg.controller.admin.category;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.module.qlzg.controller.admin.category.vo.QlzgCategoryRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.category.vo.QlzgCategorySectionRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.category.vo.QlzgCategorySimpleRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * 评估品类 Controller —— 只读
 *
 * <h3>🔴 没有 create / update / delete，理由见 {@link QlzgCategoryService} 的类注释</h3>
 * 一句话：品类是「所有机构一致、30 年不动」的执业口径，改一个 key 要发版；
 * 而 {@code section_schema} / {@code param_schema} 写错<b>不会立刻报错</b>，
 * 少一节、少一个投影都要等到出稿或复核才暴露。
 * 机构自定义的诉求走 {@code ext_json}（I29），那条路径不要求发版，
 * 也因此被规则引擎永久排除在外。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 评估品类")
@RestController
@RequestMapping("/qlzg/category")
@Validated
public class QlzgCategoryController {

    @Resource
    private QlzgCategoryService categoryService;

    /**
     * 🔴 这三个「喂下拉框 / 喂表单」的端点（{@code /simple-list}、{@code /get}、
     * {@code /section-list}）<b>刻意不加</b> {@code @PreAuthorize}，只要登录即可
     *
     * <h3>为什么不加</h3>
     *
     * 品类定义是<b>四个表单的输入</b>，分属三个不同的权限族：立项表单与项目台账的品类筛选
     * （{@code qlzg:project:*}）、标的表单的属性 schema（{@code qlzg:subject:*}）、
     * 资料人工归类时读必备清单（{@code qlzg:material:*}）。
     * 挂在 {@code qlzg:category:query} 上就意味着：管理员给「评估师」角色配齐了
     * 项目与标的的增删改查之后，立项表单里的品类下拉<b>仍然是空的</b>，
     * 而他要做的是去授权树上再找一个跟这一页毫无关系的「品类查询」勾上。
     *
     * <p>忘勾的表现是「下拉框空了 + 一条没有权限的红条」，而<b>表单本身打得开、其它字段都能填</b>
     * —— 用户会以为是品类没配、或者系统坏了，不会想到是漏了一个第四族授权。
     * 用 {@code hasAnyPermissions} 把三个族的串都列上也不解决问题：塌缩之后
     * 一个族的全部动作共用一行承载资源，而判定是按<b>动作</b>做的，
     * 只配了 {@code material:update} 没配 {@code material:query} 的角色照样过不去，
     * 于是要列的串会从 3 个涨到 12 个，且每加一个消费方都得回来改这里。
     *
     * <h3>为什么这样是安全的</h3>
     *
     * {@code getVisibleCategoryList} / {@code getVisibleCategory} 一律按
     * {@code TenantContextHolder.getRequiredTenantId()} 过滤，跨租户读不到；
     * 而同一租户内读到品类定义不构成泄露 —— 能登录这个机构的评估师<b>本来就要</b>
     * 照着这份清单收资料、按这套 schema 填属性，这正是他们的工作内容。
     * 对照本仓既有的同类端点：{@code DeptController} 与 {@code UserController} 的
     * {@code simple-list} / {@code list-all-simple} 同样不带 {@code @PreAuthorize}，
     * 理由一模一样（几十个表单要拿它喂下拉）。
     *
     * <h3>🔴 这里<b>曾经</b>有第四个端点 {@code GET /list}（含停用的品类），已删除，别加回来</h3>
     *
     * 它挂的是 {@code qlzg:category:query}，而那个权限点是全仓 52 个 qlzg
     * {@code @PreAuthorize} 串里<b>唯一</b>没有承载菜单的一个（与 51 个菜单按钮做差集，
     * 多出来的就是它）。于是它在 {@code sys_resource} 里是一行
     * {@code type=ACTION、menu_id=NULL、default_effect=DENY、name='category'} 的孤儿：
     * 授权树上显示成裸英文，而 {@code GrantDecisionService#listAllowedMenuIdsInternal}
     * 开头那句 {@code if (r.getMenuId() == null) continue;} 让它进不了非超管的导航集合
     * —— 与 AGENTS.md 里记的 {@code :export} 那个坑同构，只是这一处连页面都没有。
     *
     * <p>它自己的注释写的是「给<b>品类管理页</b>看的」，而 {@code src/views/qlzg/} 下
     * 没有 category 目录、路由里也搜不到，前端 {@code QlzgCategoryApi.getList} 零调用方；
     * V5 全文搜「品类管理」「品类台账」「qlzg:category」均 0 命中 —— 规格没要求这一页。
     * 品类是「所有机构一致、30 年不动」的执业口径（见本类注释开头），
     * 它<b>本来就不该有一个能改它的页面</b>，也就不需要一个「含停用项」的管理视图。
     * 真要看停用的品类，{@code QlzgParamServiceImpl#findSchemaItem} 与
     * {@code QlzgPhraseController#toRespVO} 已经在服务端用 {@code getVisibleCategoryList(false)}
     * 读了 —— 服务方法留着，只是不再从 HTTP 暴露。
     *
     * <p>🔴 端点删掉<b>不等于</b>库里那行资源跟着没了：{@code PermissionDriftDetector}
     * 把它算成 stale 之后只写进 {@code DriftReport} 打一行日志，扫描那一层<b>没有任何一处</b>
     * 调 {@code deleteById}（刻意的 —— 一次扫不到注解的错误启动就能清空整棵授权树）。
     * 而资源树在界面上是只读的，所以清它的唯一入口是 SQL：
     * {@code sql/mysql/update/2026-11-06-qlzg-34-drop-orphan-qlzg-category-resource.sql}
     * 软删了 {@code sys_resource} 9000100918 与它唯一的授权行。跑过它之后
     * {@code QlzgMenuSeedRunner} 也不会再把这一族建回来（种子里没有它）。
     */
    @GetMapping("/simple-list")
    @Operation(summary = "获得评估品类精简列表", description = "供立项表单的品类下拉，含法定评估与档案年限的默认值")
    public CommonResult<List<QlzgCategorySimpleRespVO>> getSimpleCategoryList() {
        List<QlzgCategoryDO> list = categoryService.getVisibleCategoryList(true);
        return success(BeanUtils.toBean(list, QlzgCategorySimpleRespVO.class));
    }

    /**
     * 🔴 入参是 {@code categoryCode} 而不是 {@code id}
     *
     * <p>品类被五张表用<b>裸 varchar 码</b>引用（{@code qlzg_project} / {@code qlzg_task}
     * / {@code qlzg_phrase} / {@code qlzg_feedback} / {@code qlzg_progress_stage}），
     * 所以码才是稳定的业务引用；而 id 在环境间不一致 ——
     * 种子行的 id 是固定的，机构自建品类的 id 各环境不同。
     * 前端从下拉里拿到的本来就是码，让它再换一次 id 只是多一次可以出错的地方。
     *
     * <p>🔴 与 {@code /simple-list} 同理<b>不加</b> {@code @PreAuthorize}，理由见那一段注释：
     * 标的表单要拿它取属性 schema、人工归类要拿它取必备资料清单，
     * 而「能不能改这个标的 / 能不能归类这份资料」已经在
     * {@code qlzg:subject:*} / {@code qlzg:material:*} 上判过了。
     */
    @GetMapping("/get")
    @Operation(summary = "获得评估品类详情", description = "含解析后的参数 schema、方法集、准则包与必备资料清单")
    @Parameter(name = "categoryCode", description = "品类码", required = true,
            example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    public CommonResult<QlzgCategoryRespVO> getCategory(@RequestParam("categoryCode") String categoryCode) {
        QlzgCategoryDO category = categoryService.getVisibleCategory(categoryCode);
        return success(toRespVO(category));
    }

    /**
     * 章节树（<b>拍平</b>）—— 话术表单的「挂在哪个章节」与模板设计器的字段键下拉都读它
     *
     * <p>🔴 与 {@code /simple-list}、{@code /get} 同理<b>不加</b> {@code @PreAuthorize}：
     * 它喂的是<b>两个不同权限族</b>的表单（{@code qlzg:phrase:*} 与 {@code qlzg:template:*}），
     * 而品类定义本身是机构级基础数据，同租户内读到它不构成泄露（理由见上面那一大段）。
     * 给它单挂一个「品类查询」权限点的后果与那里写的一样：
     * 管理员配齐了话术的增删改查，话术表单里的章节下拉<b>仍然是空的</b>。
     *
     * <p>🔴 {@code categoryCode} 传空时<b>不</b>退回法定默认品类（与话术服务里
     * {@code resolveSchemaCategoryCode} 那条回退刻意不同）：那条回退是为
     * 「一条通用话术要在每个品类里都讲得通」而设的校验口径，
     * 而这里是一个下拉的<b>候选来源</b>，用户还没选品类就没有候选可给 ——
     * 悄悄换成默认品类的章节树，会让人以为「通用话术只能挂这几节」。
     * 前端在品类为空时把这一格禁用即可。
     */
    @GetMapping("/section-list")
    @Operation(summary = "获得品类章节树（拍平）", description = "按声明顺序深度优先，父节点在子节点之前")
    @Parameter(name = "categoryCode", description = "品类码", required = true,
            example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    public CommonResult<List<QlzgCategorySectionRespVO>> getCategorySectionList(
            @RequestParam("categoryCode") String categoryCode) {
        // 🔴 getSectionSchema 自己第一步就是 getVisibleCategory（不可见的码抛 CATEGORY_NOT_EXISTS），
        //    所以这里不必再校一遍；树读不出来时它抛 CATEGORY_SCHEMA_INVALID 并带上原因
        List<QlzgSectionSchema.Node> flat = categoryService.getSectionSchema(categoryCode).flatten();
        List<QlzgCategorySectionRespVO> out = new ArrayList<>(flat.size());
        for (QlzgSectionSchema.Node node : flat) {
            out.add(QlzgCategorySectionRespVO.of(node));
        }
        return success(out);
    }

    /**
     * 🔴 逐字段显式装配，<b>不用</b> {@code BeanUtils.toBean(category, QlzgCategoryRespVO.class)}
     *
     * <p>DO 上的 {@code standardCodes} / {@code methodCodes} / {@code paramSchema} /
     * {@code materialChecklist} 是原始 JSON <b>字符串</b>，而 VO 上是解析后的对象 ——
     * 同名不同型。{@code BeanUtils} 底层是 hutool 的 {@code BeanUtil.toBean}，
     * 它遇到类型不匹配不会跳过，而是<b>试着转换</b>：String → List 走的是按逗号切分，
     * 于是 {@code param_schema} 那段 JSON 会被切成一堆碎片，
     * 再逐个去转 {@code QlzgParamSchemaItem}，转不动就抛 {@code UtilException}。
     *
     * <p>⚠️ 这个坑的形状很坏：它<b>不是</b>「拷不过来所以是 null」，
     * 而是「抛异常」或者「拷过来一个按逗号切碎的字符串列表」。
     * 后者更糟 —— 响应体里 {@code standardCodes} 长这样：
     * {@code ["[\"资产评估法\"", " \"中评协〔2018〕35号\"", ...]}，
     * 前端拿去 join 出来的依据条款是一串带引号和方括号的乱码。
     */
    private QlzgCategoryRespVO toRespVO(QlzgCategoryDO category) {
        String categoryCode = category.getCategoryCode();
        QlzgCategoryRespVO respVO = new QlzgCategoryRespVO();
        respVO.setCategoryCode(categoryCode);
        respVO.setCategoryName(category.getCategoryName());
        respVO.setParentCode(category.getParentCode());
        respVO.setSubjectType(category.getSubjectType());
        respVO.setIsStatutoryDefault(category.getIsStatutoryDefault());
        respVO.setRetentionYears(category.getRetentionYears());
        respVO.setStatus(category.getStatus());
        respVO.setCreateTime(category.getCreateTime());
        respVO.setPlatform(QlzgCategoryDO.TENANT_ID_PLATFORM.equals(category.getTenantId()));
        respVO.setStandardCodes(categoryService.getStandardCodes(categoryCode));
        respVO.setMethodCodes(categoryService.getMethodCodes(categoryCode));
        respVO.setParamSchema(categoryService.getParamSchemaItems(categoryCode, null));
        respVO.setMaterialChecklist(categoryService.getMaterialChecklist(categoryCode));
        return respVO;
    }

}
