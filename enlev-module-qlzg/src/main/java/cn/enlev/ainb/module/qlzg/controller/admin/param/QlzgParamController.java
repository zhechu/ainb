package cn.enlev.ainb.module.qlzg.controller.admin.param;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamConfirmPreviewRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.service.param.QlzgParamService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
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
import java.util.List;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;
import static cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO.CAN_BE_BLOCK_RULE_YES;
import static cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO.EFFECTIVE_UNTIL_FOREVER;

/**
 * 评估参数库 Controller
 *
 * <h3>🔴 没有「创建平台级参数」的端点，永远也不会有</h3>
 * 理由写在 {@code QlzgParamMapper} 的类注释里，一句话版本：
 * 一行 {@code tenant_id IS NULL} 的参数会被<b>每一家</b>机构的测算读到，
 * 而 R36 会把「有来源类型」判成「有依据」—— 于是让一家机构的评估师能建它，
 * 等于让「一份政府文件的权威性」可以由私人录入产生。
 * 机构觉得平台级参数不适用时的正确做法是<b>新建一条机构内部参数</b>：
 * 它在四维回退的具体度排序里天然压过平台级那一行，而它只影响自己这家。
 *
 * <h3>🔴 也没有 {@code lookupParam} 的端点</h3>
 * 四维回退是<b>引擎内部</b>的取值路径，它对外只有一个合法出口：
 * {@link #previewConfirmation} 把每一栏「命中了哪一级、为什么、还有几行同级的」一次说清。
 * 再开一个「传四个维度、返回一行参数」的裸端点，前端就会拿它去自己拼确认闸 ——
 * 而那样拼出来的界面<b>不会</b>显示 {@code matchedCount} 与 {@code baseDateApplied}，
 * 于是「命中级别上有 3 行，系统按版本最新取了一行」这个歧义就被吞掉了，
 * 评估师看到的像是一个确定的值。
 *
 * <h3>🔴 {@code previewConfirmation} 是<b>只读</b>的，它不冻任何东西</h3>
 * 冻结发生在<b>创建测算</b>的那个事务里（{@code QlzgParamSnapshotService#freeze}），
 * 而测算引擎是 I3-c 的交付物。所以本迭代这一页能打开、能看，
 * 但「确认并测算」那个按钮的后端还不存在 —— 这是<b>如实记录的缺口</b>，不是漏做。
 * ⚠️ 也<b>不要</b>为了让按钮能用而开一个「只确认、不测算」的写接口：
 * 那会造出 {@code calculation_id IS NULL} 的快照行，而它是一次<b>没人负责的确认</b>。
 *
 * <h3>🔴 权限点只有四个：{@code qlzg:param:create/update/delete/query}</h3>
 * <b>刻意没有</b> {@code qlzg:param:confirm} —— 确认这个<b>写</b>动作是 I3-c 创建测算的一部分，
 * 与测算同一个事务、同一个权限族（{@code qlzg:calculation:create}）。
 * 现在就造一个 {@code confirm} 串的话，按本仓的规矩它会得到一条 {@code menu_id = NULL}
 * 的承载行，而 {@code default_effect = DENY} ——
 * 一个永远授不出去的权限点，比一个不存在的权限点更难排查。
 *
 * <p>⚠️ I3-g 建按钮菜单时有一条义务要记住：{@code qlzg:param:query} <b>必须</b>授给
 * 「评估师」角色，不只是「机构管理员」。因为参数确认闸在<b>测算</b>的路上，
 * 只给了 {@code qlzg:calculation:*} 的角色打开那一页会拿到 403，
 * 而 403 的表现是「测算页面白了一块」，用户会理解成系统坏了。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 评估参数库")
@RestController
@RequestMapping("/qlzg/param")
@Validated
public class QlzgParamController {

    @Resource
    private QlzgParamService paramService;

    @PostMapping("/create")
    @Operation(summary = "创建评估参数",
            description = "只能建本机构的参数；effective_until 必填，长期有效要显式填 9999-12-31")
    @PreAuthorize("@ss.hasPermission('qlzg:param:create')")
    public CommonResult<Long> createParam(@Valid @RequestBody QlzgParamSaveReqVO reqVO) {
        return success(paramService.createParam(reqVO));
    }

    /**
     * 🔴 {@code reqVO} 是<b>整行</b>，不是「只带要改的那几列」
     *
     * <p>{@code QlzgParamDO} 上 11 个可空列挂了 {@code updateStrategy = ALWAYS}
     * （理由与代价写在它的类注释里：本表的 NULL 是<b>有语义</b>的，
     * 默认的 NOT_NULL 策略会让「把生效起始日清空」静默地什么都不做）。
     * 代价就是 {@code updateById} 变成了<b>全行更新</b>：
     * 前端如果只提交改过的那几个字段，没提交的会被<b>清成 NULL</b>。
     *
     * <p>⚠️ 这与 {@code QlzgClientSaveReqVO} 的三态约定<b>方向相反</b>，
     * 而两者都是对的 —— 委托方的身份证号<b>不允许清空</b>（留空 = 没碰过），
     * 参数的生效起始日<b>必须能清空</b>（清空 = 不限起始）。
     * 所以前端这一页的编辑表单要<b>先 {@code /get} 拿全行、改完整体回传</b>，
     * 不能照抄委托方那一页的「只传改过的键」。
     */
    @PutMapping("/update")
    @Operation(summary = "更新评估参数",
            description = "整行提交：没带的可空列会被清空。平台级参数（tenant_id 为空）不允许改")
    @PreAuthorize("@ss.hasPermission('qlzg:param:update')")
    public CommonResult<Boolean> updateParam(@Valid @RequestBody QlzgParamSaveReqVO reqVO) {
        paramService.updateParam(reqVO);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除评估参数",
            description = "已被口径冻结快照引用时不允许删除；平台级参数不允许删除")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('qlzg:param:delete')")
    public CommonResult<Boolean> deleteParam(@RequestParam("id") Long id) {
        paramService.deleteParam(id);
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "获得评估参数", description = "平台级参数也读得到（tenant_id 为空的行对本机构可见、不可改）")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('qlzg:param:query')")
    public CommonResult<QlzgParamRespVO> getParam(@RequestParam("id") Long id) {
        return success(toRespVO(paramService.getParam(id)));
    }

    @GetMapping("/page")
    @Operation(summary = "获得评估参数分页",
            description = "含平台级参数；不传 platformLevel 时是「本机构 + 平台级」的混合可见性")
    @PreAuthorize("@ss.hasPermission('qlzg:param:query')")
    public CommonResult<PageResult<QlzgParamRespVO>> getParamPage(@Valid QlzgParamPageReqVO reqVO) {
        PageResult<QlzgParamDO> pageResult = paramService.getParamPage(reqVO);
        List<QlzgParamRespVO> list = new ArrayList<>(pageResult.getList().size());
        pageResult.getList().forEach(row -> list.add(toRespVO(row)));
        return success(new PageResult<>(list, pageResult.getTotal()));
    }

    /**
     * 参数确认闸（§11.3.3，HITL 第 ① 闸）的<b>预览</b>
     *
     * <p>🔴 入参是 {@code subjectId} 而不是「品类 + 辖区 + 基准日」三个散参数：
     * 品类与基准日取自标的所属的<b>项目</b>，辖区码取自标的的
     * {@code attrs.district_code}。让前端自己传这三个值的话，
     * 它传的是<b>界面上当前显示的那一份</b>，而测算时引擎读的是<b>库里的那一份</b> ——
     * 两者不一致时（比如有人另开了一个页签改了项目基准日），
     * 评估师确认的口径与实际测算用的口径就是两套，
     * 而确认闸的全部价值在于「确认过的就是用的那一个」。
     */
    @GetMapping("/preview-confirmation")
    @Operation(summary = "参数确认闸预览",
            description = "列出这个标的本次测算将用到的全部参数：各命中了什么值、依据是什么、走了哪条回退路径、哪几栏要标红")
    @Parameter(name = "subjectId", description = "标的编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('qlzg:param:query')")
    public CommonResult<QlzgParamConfirmPreviewRespVO> previewConfirmation(
            @RequestParam("subjectId") Long subjectId) {
        return success(paramService.previewConfirmation(subjectId));
    }

    /**
     * 🔴 逐字段显式装配，<b>不用</b> {@code BeanUtils.toBean}
     *
     * <p>有三个字段 DO 上<b>压根没有</b>（{@code longTermEffective} /
     * {@code sourceTypeDescription} / {@code platformLevel}），
     * 它们是推出来的，拷不过来。而 {@code canBeBlockRule} 更坏：
     * DO 上是 {@code Integer}（0/1）、VO 上是 {@code Boolean}，
     * 同名<b>不同型</b> —— {@code BeanUtils} 底层是 hutool 的 {@code BeanUtil.toBean}，
     * 它遇到类型不匹配不会跳过而是<b>试着转换</b>，
     * 于是这一个字段的行为取决于 hutool 那一版怎么把 {@code Integer} 转 {@code Boolean}。
     * {@code QlzgCategoryController#toRespVO} 已经栽过同一类坑（String → List 被按逗号切碎）。
     *
     * <p>⚠️ 逐字段写还有一个不显眼的好处：DO 加了新列而 VO 忘了加时，
     * 这里是<b>编译期无感、运行期少一列</b>，但字段清单摊在眼前，评审时看得见；
     * 用 {@code toBean} 的话两边都看不见。
     */
    private QlzgParamRespVO toRespVO(QlzgParamDO param) {
        QlzgParamRespVO respVO = new QlzgParamRespVO();
        respVO.setId(param.getId());
        respVO.setParamKey(param.getParamKey());
        respVO.setParamName(param.getParamName());
        respVO.setCategoryCode(param.getCategoryCode());
        respVO.setRegionCode(param.getRegionCode());
        respVO.setIndustryCode(param.getIndustryCode());
        respVO.setValueNum(param.getValueNum());
        respVO.setValueStr(param.getValueStr());
        respVO.setValueJson(param.getValueJson());
        respVO.setUnit(param.getUnit());
        respVO.setEffectiveFrom(param.getEffectiveFrom());
        respVO.setEffectiveUntil(param.getEffectiveUntil());
        respVO.setLongTermEffective(EFFECTIVE_UNTIL_FOREVER.equals(param.getEffectiveUntil()));
        respVO.setVersionNo(param.getVersionNo());
        respVO.setBasis(param.getBasis());
        respVO.setBasisFileId(param.getBasisFileId());
        respVO.setSourceType(param.getSourceType());
        QlzgParamSourceTypeEnum sourceType = QlzgParamSourceTypeEnum.of(param.getSourceType());
        respVO.setSourceTypeDescription(sourceType == null ? null : sourceType.getDescription());
        respVO.setCanBeBlockRule(CAN_BE_BLOCK_RULE_YES.equals(param.getCanBeBlockRule()));
        respVO.setPublishedBy(param.getPublishedBy());
        respVO.setStatus(param.getStatus());
        respVO.setPlatformLevel(param.getTenantId() == null);
        respVO.setCreator(param.getCreator());
        respVO.setCreateTime(param.getCreateTime());
        respVO.setUpdateTime(param.getUpdateTime());
        return respVO;
    }

}
