package cn.enlev.ainb.module.qlzg.controller.admin.provenance;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.module.qlzg.controller.admin.provenance.vo.QlzgProvenanceListRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.provenance.vo.QlzgProvenanceRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.provenance.QlzgProvenanceDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import cn.enlev.ainb.module.system.api.user.AdminUserApi;
import cn.enlev.ainb.module.system.api.user.dto.AdminUserRespDTO;
import cn.hutool.core.util.StrUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * 溯源 Controller —— <b>只有三个读端点，一个写端点都没有，这是刻意的</b>
 *
 * <h3>🔴🔴 没有 create，没有 update，没有 delete</h3>
 * 与 {@code QlzgParamSnapshotController} 那条同一种纪律，但这里更彻底：
 * 那张表还留了一个 {@code change-value}（留痕 + {@code change_count}+1 + 把测算标 STALE），
 * 本表<b>连这个都没有</b> —— {@code PROVENANCE_IMMUTABLE} 的实现方式就是
 * {@code QlzgProvenanceService} 上<b>没有</b> update / delete 这两个名字，
 * 于是「改一条已经写下的证据」在 Service 层压根不存在，Controller 也就无从暴露。
 *
 * <ul>
 * <li><b>没有 create</b>：写溯源发生在<b>业务动作的同一个事务里</b> ——
 *     口径冻结（{@code freezeOne}）、跑测算（{@code runCalculation}）、
 *     终选案例（{@code writeCaseMatches}）、录入一格值（{@code saveFieldValue}）、
 *     引一句平台话术（{@code phraseProvenanceId}）。
 *     开一个「单独补一条溯源」的端点，造出来的是<b>没有人对它的真实性负责</b>的行：
 *     {@code snapshot_text} 由请求方给，而它本该是「业务发生那一刻从来源抄下来的原文」。
 *     请求方能给，就也能编 —— 而一份编出来的快照在档案里与真的<b>长得一模一样</b>，
 *     三年后质询现场没有任何办法区分。</li>
 * <li><b>没有 update / delete</b>：见 {@code QlzgProvenanceDO} 的类注释。
 *     场景是具体的：报告出稿后被质询，评估师回去改了那条溯源的 {@code snapshot_text}
 *     让它「对得上」结论 —— 这条改动<b>不会</b>出现在报告上（报告早就导出了），
 *     只会让三年后的档案与当初出具的报告不一致。
 *     🔴 写错了的正确处置是<b>再加一行</b>，指向同一个 {@code fieldId}，
 *     在 {@code locator} 里写明这是对前一行的更正。两行都在才是诚实的档案。</li>
 * </ul>
 *
 * <p>⚠️ 「没有写端点」这条<b>不</b>靠 {@code @PreAuthorize} 兜，而是靠<b>端点不存在</b>：
 *    一个授不出去的删除接口仍然是一个删除接口，而授权树是会变的
 *    （管理员手滑、角色合并、超管直连）。
 *    🔴 它同时由 {@code QlzgProvenanceWritePathGuardTest} 从源码那一侧钉住
 *    （物理写只能出现在 {@code QlzgProvenanceServiceImpl} 里），两边各守一半。
 *
 * <h3>🔴 三个读端点都用 {@code qlzg:report:query}，<b>不</b>另开一个 {@code qlzg:provenance:query}</h3>
 * 消费方是<b>报告作业台的溯源面板</b>（I6-b）、<b>复核工作台</b>（I5，R31 要看案例追不追得下去）与
 * <b>计算成果表导出</b>的批注（I3-e，那条走 Service 不走本 Controller），
 * 它们的角色拿的都是 {@code qlzg:report:*} / {@code qlzg:review:*}。
 *
 * <p>🔴 挂在一个第四族的 {@code qlzg:provenance:query} 上会栽进本仓已经栽过的那个坑：
 *    新的 {@code @PreAuthorize} 权限串没有对应的<b>按钮菜单</b>时，
 *    {@code PermissionScanRunner} 只建出一条 {@code menu_id = NULL} 的承载行，
 *    {@code GrantDecisionService#listAllowedMenuIdsInternal} 一句
 *    {@code if (r.getMenuId() == null) continue;} 把它挡在导航集合外，
 *    而 {@code default_effect = DENY} —— 结果是<b>所有非超管静默失去溯源面板</b>，
 *    全程 HTTP 200 无异常（而本仓所有错误都返回 200，日志里也干净）。
 *    表现是：超管看得见依据清单，评估师看不见，而评估师才是出质询现场的那个人。
 *    ⚠️ 与 {@code qlzg:param-snapshot:update} 那条不同 —— 那是一个<b>动作</b>（改档案），
 *    确实需要自己的按钮；这里只是<b>读</b>，而读报告的人天然要能读它的依据。
 *
 * <h3>🔴 刻意<b>不</b>按报告归属做二次鉴权，只靠租户隔离</h3>
 * {@code fieldId} / {@code id} 是请求方给的，本类<b>不</b>去校验
 * 「这份报告是不是这个人的」。理由：复核（闸 C）与机构内控查看<b>本来就要</b>跨报告读依据，
 * 而承办评估师与复核人常常不是同一个；按承办人收窄的话，
 * 复核人点开溯源面板会得到一片空 —— 而空面板与「这份报告没有依据」在界面上无法区分。
 * 边界是<b>租户</b>（{@code TenantBaseDO} + MP 租户插件自动加 {@code tenant_id = ?}），
 * 与本模块其余读端点一致。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 溯源（八类依据）")
@RestController
@RequestMapping("/qlzg/provenance")
@Validated
public class QlzgProvenanceController {

    @Resource
    private QlzgProvenanceService provenanceService;

    /**
     * 🔴 只在<b>装配 RespVO 那一刻</b>用它把 {@code creator}（用户编号）换成人名。
     *
     * <p>为什么在这里而不是在写入点：{@code qlzg_provenance} 刻意
     * 「每一列都来自自己、一个都不 join 活表」，而 {@code system_users.nickname}
     * 是活表里<b>会被改</b>的列 —— 把人名写进 {@code locator} 的话，
     * 张三改名之后，三年后质询现场那句「录入人 张三」指向的是<b>另一个人的账号</b>。
     * 所以库里存编号、界面显示人名，翻译只发生在读出来的这一刻。
     * 同一条口径见 {@code QlzgReviewModeService} 的类注释与
     * {@code QlzgMaterialDisclosureBuilder#resolveOperator}。
     */
    @Resource
    private AdminUserApi adminUserApi;

    /**
     * 一份报告的溯源<b>清单</b> —— 溯源面板的列表视图
     *
     * <p>🔴 返回的 {@link QlzgProvenanceListRespVO} 上<b>没有</b> {@code snapshotText} 属性，
     * 这不是漏了：清单路径刻意不 select 那个 {@code mediumtext} 列，
     * 而「投影没取」与「这条真的没有快照」必须能区分开。
     * 原文走 {@link #getProvenanceListByFieldId}（按格取）或 {@link #getProvenance}（按编号取）。
     *
     * <p>⚠️ 顺序是 {@code id} 升序 = 入库顺序，也就是「先测算依据、后报告字段依据」，
     *    与评估师在报告上读到它们的先后大致一致。
     *    🔴 <b>不按类型分组</b>：八类的字母序（AI / CALC / CASE / DEFAULT…）对读者没有任何意义，
     *    分组是<b>前端</b>的活（按报告章节顺序、或按「本格依据」聚），
     *    后端排一份「看起来分了组」的顺序，前端再排一次，两份口径迟早漂开。
     */
    @GetMapping("/list-by-report")
    @Operation(summary = "获得一份报告的全部溯源（清单，不含原文快照）",
            description = "只读。🔴 不含 snapshot_text（mediumtext，一份报告几百行），"
                    + "原文请按格取 list-by-field。D8 的判据②「弹层内容 100% 来自 qlzg_provenance」"
                    + "由本端点结构性保证：它只 select 那一张表，一个 join 都没有")
    @Parameter(name = "reportId", description = "报告编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:report:query')")
    public CommonResult<List<QlzgProvenanceListRespVO>> getProvenanceListByReportId(
            @RequestParam("reportId") Long reportId) {
        List<QlzgProvenanceDO> list = provenanceService.getProvenanceListByReport(reportId);
        Map<Long, String> nicknames = nicknamesOf(list);
        List<QlzgProvenanceListRespVO> respList = new ArrayList<>(list.size());
        list.forEach(row -> respList.add(toListRespVO(row, nicknames)));
        return success(respList);
    }

    /**
     * 🔴 一格字段的溯源，<b>含原文快照</b> —— 溯源弹层的取数口（§11.8.3 / 验收 D8）
     *
     * <p>🔴 返回的是 {@code List} 而不是单个对象：一格可以有<b>多行</b>
     * （值一改就再加一行，所以更正行与它更正的那一行都在；
     * 一格的值也可以同时有两份资料佐证）。
     * 只返回一行的话「更正行」永远显示不出来。
     *
     * <p>🔴 这一格里既有<b>本格自己写的行</b>，也有<b>本格引用的那一行</b>
     * （{@code CALC} / {@code PARAM} 那几档引用的是测算与参数冻结阶段写的行，
     * 那些行的 {@code field_id} 恒为 NULL）—— 两批的并集与理由
     * 逐条写在 {@code QlzgProvenanceService#getProvenanceListByField} 上。
     *
     * <p>🔴 这是<b>唯一</b>会把 {@code snapshot_text} 取回来的<b>批量</b>读方法，
     * 而它可以这么做的理由正是「一次只读一格」。
     * ⚠️ 前端必须<b>原样</b>渲染（{@code pre-wrap}，不用 {@code v-html}、不 trim、不美化），
     * 理由逐条写在 {@link QlzgProvenanceRespVO} 的类注释里。
     */
    @GetMapping("/list-by-field")
    @Operation(summary = "获得一格报告字段的全部溯源（含原文快照）",
            description = "只读。🔴 一格可以有多行：更正一条写错的溯源是【再加一行】而不是改它。"
                    + "🔴 返回的是【本格自己写的行】与【本格引用的那一行】的并集，"
                    + "少后一半的表现是每个由测算得来的数字都弹不出溯源。"
                    + "D8 的判据③「显示快照本身而不是一个链接」就落在本端点上")
    @Parameter(name = "fieldId", description = "报告字段编号", required = true, example = "8192")
    @PreAuthorize("@ss.hasPermission('qlzg:report:query')")
    public CommonResult<List<QlzgProvenanceRespVO>> getProvenanceListByFieldId(
            @RequestParam("fieldId") Long fieldId) {
        List<QlzgProvenanceDO> list = provenanceService.getProvenanceListByField(fieldId);
        Map<Long, String> nicknames = nicknamesOf(list);
        List<QlzgProvenanceRespVO> respList = new ArrayList<>(list.size());
        list.forEach(row -> respList.add(toRespVO(row, nicknames)));
        return success(respList);
    }

    /**
     * 按编号取<b>一行</b>（含原文快照），不存在时抛 {@code PROVENANCE_NOT_EXISTS}
     *
     * <p>🔴 弹层的入口是「报告上这一个数字」（走 {@link #getProvenanceListByFieldId}），
     * 本端点是给「从别处已经拿到一个溯源编号要点开看」那种入口用的 ——
     * 例如 {@code qlzg_param_snapshot.provenance_id}（口径冻结面板上那一个「看依据」按钮）、
     * {@code qlzg_report_field.provenance_id}、{@code qlzg_calculation.provenance_ids}。
     *
     * <p>⚠️ 那三列都是<b>可空</b>的，所以前端<b>先判空再调</b>：
     *    拿一个 {@code null} 或一个悬空的编号打过来，得到的是一个报错弹框，
     *    而「这一格还没有依据」应当显示成一句提示，不是一个错误。
     */
    @GetMapping("/get")
    @Operation(summary = "获得一行溯源（含原文快照）",
            description = "只读。给「从别处拿到一个溯源编号要点开看」那种入口用，"
                    + "例如 qlzg_param_snapshot.provenance_id。不存在时抛 PROVENANCE_NOT_EXISTS")
    @Parameter(name = "id", description = "溯源编号", required = true, example = "4096")
    @PreAuthorize("@ss.hasPermission('qlzg:report:query')")
    public CommonResult<QlzgProvenanceRespVO> getProvenance(@RequestParam("id") Long id) {
        QlzgProvenanceDO row = provenanceService.validateProvenanceExists(id);
        return success(toRespVO(row, nicknamesOf(List.of(row))));
    }

    /**
     * 🔴 逐字段装配，不 {@code BeanUtils.toBean}
     *
     * <p>理由与 {@code QlzgParamSnapshotController#toRespVO} 同一条：
     * {@code sourceTypeDescription} 是<b>推出来的</b>，DO 上没有，
     * 而 {@code toBean} 只会把同名的列拷过去 ——
     * 于是「多一个推出来的列」这件事在 {@code toBean} 下会<b>静默</b>变成 {@code null}，
     * 前端显示成空白来源类型，而没有任何测试会红。
     *
     * <p>⚠️ 这里<b>刻意不</b>去 join 活表补 {@code caseName} / {@code paramName} / {@code templateName}：
     *    见 {@link QlzgProvenanceListRespVO} 的类注释，
     *    那是「快照 + 活表各取一半」，而它是本模块唯一一种<b>没有任何测试会红</b>的错。
     */
    private QlzgProvenanceListRespVO toListRespVO(QlzgProvenanceDO row, Map<Long, String> nicknames) {
        QlzgProvenanceListRespVO respVO = new QlzgProvenanceListRespVO();
        fillListFields(respVO, row, nicknames);
        return respVO;
    }

    private QlzgProvenanceRespVO toRespVO(QlzgProvenanceDO row, Map<Long, String> nicknames) {
        QlzgProvenanceRespVO respVO = new QlzgProvenanceRespVO();
        fillListFields(respVO, row, nicknames);
        respVO.setSnapshotText(row.getSnapshotText());
        return respVO;
    }

    /**
     * 🔴 两个装配方法<b>共用这一份</b>，而不是各拷一遍
     *
     * <p>拷两遍的失效方式很具体：给 {@code qlzg_provenance} 加一列时，
     * 改的人会补上其中一个（多半是弹层那个，因为他正在做弹层），
     * 于是清单页上那一列<b>永远</b>是空的 —— 而清单页是复核人看的那一面。
     * 抽出来的判据不是「代码重复」，是「这两份必须是<b>同一</b>投影的两个宽度」。
     *
     * <p>⚠️ 而「清单页那一列永远是空的」还有<b>第二种</b>成因，且与本方法无关：
     * {@code QlzgProvenanceMapper#selectListByReportId} 是<b>显式投影</b>的，
     * 忘了把新列加进那份 {@code select} 清单的话，这里 {@code row.getXxx()} 拿到的就是 null，
     * 而弹层那条路（整行读回）是有值的 —— 同一个字段两个端点两种结果，全都 200。
     * {@code create_time} 与 {@code creator} 已经这么栽过一次。
     */
    private void fillListFields(QlzgProvenanceListRespVO respVO, QlzgProvenanceDO row,
                               Map<Long, String> nicknames) {
        respVO.setId(row.getId());
        respVO.setReportId(row.getReportId());
        respVO.setFieldId(row.getFieldId());
        respVO.setSourceType(row.getSourceType());
        QlzgProvenanceSourceTypeEnum sourceType = QlzgProvenanceSourceTypeEnum.of(row.getSourceType());
        respVO.setSourceTypeDescription(sourceType == null ? null : sourceType.getDescription());
        respVO.setSourceId(row.getSourceId());
        respVO.setLocator(row.getLocator());
        respVO.setSnapshotFileId(row.getSnapshotFileId());
        respVO.setSnapshotAt(row.getSnapshotAt());
        respVO.setOriginUrl(row.getOriginUrl());
        respVO.setAttribution(row.getAttribution());
        respVO.setFormulaText(row.getFormulaText());
        respVO.setConfidence(row.getConfidence());
        respVO.setCreateTime(row.getCreateTime());
        respVO.setCreator(row.getCreator());
        respVO.setCreatorNickname(resolveWriter(row.getCreator(), nicknames));
    }

    /**
     * 一次批量取回这批行的写入人姓名
     *
     * <p>🔴 <b>一次</b>，不是逐行：一份报告的溯源清单几百行，
     * 逐行查就是几百次 {@code system_users} 往返（同一条纪律见
     * {@code QlzgMaterialDisclosureBuilder#buildAttachmentEntries} 的 {@code @param nicknames}）。
     *
     * <p>⚠️ {@code creator} 是 {@code BaseDO} 上的 <b>String</b>，
     * 由 {@code DefaultDBFieldHandler} 在 INSERT 时填 {@code userId.toString()}；
     * 定时任务与内部调用产生的行是空的，这类行本来也没有操作人。
     * 非数字的脏值同样跳过 —— 它换不出人名，硬解析只会让整份清单 500。
     */
    private Map<Long, String> nicknamesOf(Collection<QlzgProvenanceDO> rows) {
        Set<Long> userIds = new LinkedHashSet<>();
        for (QlzgProvenanceDO row : rows) {
            Long userId = parseUserId(row.getCreator());
            if (userId != null) {
                userIds.add(userId);
            }
        }
        if (userIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, AdminUserRespDTO> users = adminUserApi.getUserMap(userIds);
        if (users == null) {
            return Map.of();
        }
        Map<Long, String> nicknames = new HashMap<>(users.size());
        users.forEach((userId, user) -> {
            if (user != null && StrUtil.isNotBlank(user.getNickname())) {
                nicknames.put(userId, user.getNickname());
            }
        });
        return nicknames;
    }

    /**
     * 解析写入人姓名
     *
     * <p>🔴 解析不出来时给「用户 {编号}」而不是 {@code null}、也不是空串：
     * 空的那一格在弹层上读起来像排版漏了一行，于是有人去「补一下样式」，
     * 而真正的问题是这一行答不出是谁写的。给一个占位说法至少让缺的东西是<b>可见</b>的
     * （与 {@code QlzgMaterialDisclosureBuilder#resolveOperator} 写「不详」同一条道理）。
     * 编号本身留着，是因为它仍然能拿去查 {@code system_users} —— 人名可能改，编号不会。
     */
    private String resolveWriter(String creator, Map<Long, String> nicknames) {
        Long userId = parseUserId(creator);
        if (userId == null) {
            return null;
        }
        String nickname = nicknames == null ? null : nicknames.get(userId);
        return StrUtil.isNotBlank(nickname) ? nickname : "用户 " + userId;
    }

    private Long parseUserId(String creator) {
        if (StrUtil.isBlank(creator)) {
            return null;
        }
        try {
            return Long.valueOf(creator.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

}
