package cn.enlev.ainb.module.qlzg.controller.admin.review;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgOrgReviewConfigRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgProjectReviewModeSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReportReviewModeSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewModeSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewWaiverChainRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewWaiverRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewWaiverDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWaiveScopeEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewModeService;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewNoticeText;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewWaiverChain;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewWaiverService;
import cn.enlev.ainb.module.system.api.user.AdminUserApi;
import cn.enlev.ainb.module.system.api.user.dto.AdminUserRespDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * 机构内控配置 Controller —— §11.9.2.6 的「系统管理 → 机构内控配置」页，
 * 以及报告 / 项目页上那两个「变更档位」弹层
 *
 * <h3>🔴 本 Controller 里<b>没有</b> DELETE，也没有留痕的编辑端点</h3>
 * 「取消一次降级」在本模块的形状是<b>再提交一次变更</b>（目标档位改成 ENFORCE），
 * 服务端在一个事务里撤销旧行 + 插入恢复行。给出一个 DELETE 的话，
 * 它会删掉我方<b>唯一</b>的抗辩基础，而删除是<b>查不出来</b>的 ——
 * {@code @TableLogic} 会把 {@code deleted} 置 1，界面上「本机构从没关过复核」
 * 与「本机构关过、后来有人把记录删了」长得一模一样
 * （{@code QlzgReviewWaiverMapper} 类注释第三条）。
 *
 * <h3>🔴 三档的读侧权限刻意分成两种形状</h3>
 * <ul>
 * <li><b>写</b>（三个 PUT）与<b>机构级历史</b>（{@code /waiver/org-list}）挂
 *     {@code qlzg:review:config}。这个权限点<b>刻意不给租户管理员</b>，
 *     理由的全文见 {@link QlzgReviewModeService} 类注释；</li>
 * <li><b>变更链</b>（{@code /waiver/chain}）与<b>告知文案</b>（{@code /notice}）
 *     <b>只要登录</b>，与 {@code QlzgPhraseController#getCandidateList} 同一条纪律。</li>
 * </ul>
 * 变更链为什么不挂权限点：§11.9.2.6 第 4 条要求 OFF 档的报告页顶部常驻灰条，
 * 而灰条上那个「查看变更记录」的链接是<b>每一个评估师</b>都要能点的 ——
 * 挂在 {@code qlzg:review:config} 上的后果不是「报无权限」，
 * 而是评估师看见灰条写着「本机构已关闭机器复核（张三，2026-03-14）」、
 * 点进去是一条红条，于是他认为界面在胡说。
 * 而它<b>不泄露任何东西</b>：留痕表带 {@code tenant_id}，租户拦截器自己拼过滤，
 * 读到的是本机构自己的决定 —— 而那条决定正是灰条已经写给他的内容。
 *
 * <p>⚠️ 反过来，{@code /waiver/org-list} <b>要</b>挂权限点：它是配置页的历史列表，
 * 与 {@code /waiver/chain} 的 ORG 段是同一份数据，但入口在管理界面、
 * 读者是技术负责人。两个端点的权限形状不同不是疏漏，是「谁在什么时候需要看见它」不同。
 *
 * <h3>🔴 {@code @PreAuthorize} 的权限串与菜单的建成顺序</h3>
 * {@code qlzg:review:config} 是本迭代新造的串。{@code PermissionScanRunner}
 * 会照注解把它建进 {@code sys_resource}，但<b>不会</b>给它一个 {@code menu_id} ——
 * 于是 {@code GrantDecisionService#listAllowedMenuIdsInternal} 一句
 * {@code if (r.getMenuId() == null) continue;} 就把承载行挡在导航集合外。
 * 表现是「授权照授、接口照过、左侧菜单里没有这一项」。
 * 🔴 所以配套菜单必须走 Web「Web菜单」页建（先建页面菜单、后建按钮），
 * 归 I5-g。<b>不要</b>手写 INSERT {@code system_menu}
 */
@Tag(name = "管理后台 - 机构内控配置（三级复核档位）")
@RestController
@RequestMapping("/qlzg/review/config")
@Validated
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.REVIEW)
public class QlzgReviewConfigController {

    @Resource
    private QlzgReviewModeService qlzgReviewModeService;

    @Resource
    private QlzgReviewWaiverService qlzgReviewWaiverService;

    @Resource
    private AdminUserApi adminUserApi;

    // ==================== 机构级 ====================

    @GetMapping("/org")
    @Operation(summary = "获得机构级复核配置（配置页 + 变更弹层一次读完）",
            description = "🔴 一个端点同时供配置页与弹层：弹层那句「已在编制的 N 份报告不受影响」里的 N "
                    + "要实时查（§11.9.2.6 第 7 条），拆成两个请求的话 N 与当前档位来自两个时刻，"
                    + "两处对不上时用户会认为界面在胡说。"
                    + "🔴 本机构从没配过时 configured = false，而 reviewMode 仍是平台默认值 ADVISORY —— "
                    + "两者的档案含义不同：前者说明这个机构从来没做过这个决定。"
                    + "🔴 noticeText 由后端下发，前端逐字渲染、不得改写，理由见 QlzgReviewNoticeText")
    @PreAuthorize("@ss.hasPermission('qlzg:review:config')")
    public CommonResult<QlzgOrgReviewConfigRespVO> getOrgConfig() {
        QlzgOrgReviewConfigRespVO respVO = qlzgReviewModeService.getOrgConfig();
        // 🔴 昵称在 Controller 补，不在 Service：updated_by 那一列是事实，
        //    昵称是展示用的、会随人员表漂移（与本模块其他 Controller 同一条分工）
        if (respVO.getUpdatedBy() != null) {
            Map<Long, AdminUserRespDTO> users = adminUserApi.getUserMap(Set.of(respVO.getUpdatedBy()));
            respVO.setUpdatedByNickname(nicknameOf(users, respVO.getUpdatedBy()));
        }
        return success(respVO);
    }

    @PutMapping("/org")
    @Operation(summary = "变更机构级复核档位",
            description = "🔴 只对之后新建的报告生效，已在编制的报告档位是冻结的 —— "
                    + "弹层必须把这件事说出来，否则用户会以为「关掉就能让我手上这份过」。"
                    + "🔴 涉及法定评估业务且目标不是 ENFORCE 时，statutoryAcknowledged 必须为 true，"
                    + "否则抛 REVIEW_WAIVER_ACK_REQUIRED；两种程序性拒绝都会留下 rejected = 1 的一行。"
                    + "🔴 本端点不收 ackText：告知文案由后端从同一个常量快照。"
                    + "🔴 INHERIT 在这一级没有意义（机构级没有上一级），传它会被按「配置坏了」落成 ENFORCE")
    @PreAuthorize("@ss.hasPermission('qlzg:review:config')")
    public CommonResult<Long> changeOrgMode(@Valid @RequestBody QlzgReviewModeSaveReqVO reqVO) {
        return success(qlzgReviewModeService.changeOrgMode(reqVO));
    }

    @GetMapping("/notice")
    @Operation(summary = "获得法定评估告知文案（弹层里逐字渲染）",
            description = "🔴 与 /org 里的 noticeText 是同一个常量，单独开一个端点是给项目级 / 报告级"
                    + "那两个弹层用的：它们不该为了拿一段文案去读整个机构配置。"
                    + "🔴 前端【不得】自己写一份、也不得改写：测试 #34④ 断言「ack_text 落库内容与当时"
                    + "界面文案逐字相等」，而那份文案被逐字快照进要保存 30 年的档案。"
                    + "🔴 渲染用纯文本（pre-wrap），不要用 v-html")
    public CommonResult<String> getNoticeText() {
        return success(QlzgReviewNoticeText.STATUTORY_ACK_TEXT);
    }

    @GetMapping("/waiver/org-list")
    @Operation(summary = "获得本机构的复核档位变更历史",
            description = "🔴 含 rejected = 1 的行（不过滤）：「有一次尝试被程序性拒绝」比一次成功的降级"
                    + "更值得看见，而它恰恰是「有人在赶稿时想关掉复核」的记录。"
                    + "🔴 scope_ref_id 由服务端从租户上下文取，本端点不接受 tenantId 入参 —— "
                    + "接受了就等于允许 ?tenantId=0 读别家机构「张三决定关闭复核」那一行")
    @PreAuthorize("@ss.hasPermission('qlzg:review:config')")
    public CommonResult<List<QlzgReviewWaiverRespVO>> getOrgWaiverList() {
        return success(toRespVOList(qlzgReviewWaiverService.getOrgWaiverList()));
    }

    // ==================== 项目级 ====================

    @PutMapping("/project")
    @Operation(summary = "变更项目级复核档位",
            description = "🔴 reviewMode 传 INHERIT = 清空本级配置、回到继承机构级。那不是无事发生："
                    + "机构是 OFF、本项目原来钉着 ENFORCE 的话，清空之后本项目就跟着变成 OFF，"
                    + "是一次实际的控制放松，所以同样要留痕。"
                    + "🔴 承办评估师本人不得变更（REVIEW_MODE_CHANGE_BY_APPRAISER，§11.9.2.7 第 3 条）："
                    + "自己关自己那份 = 自己给自己签发。"
                    + "🔴 只影响之后新建的报告，本项目已在编制的报告不受影响")
    @PreAuthorize("@ss.hasPermission('qlzg:review:config')")
    public CommonResult<Long> changeProjectMode(
            @Valid @RequestBody QlzgProjectReviewModeSaveReqVO reqVO) {
        return success(qlzgReviewModeService.changeProjectMode(reqVO));
    }

    // ==================== 报告级 ====================

    @PutMapping("/report")
    @Operation(summary = "变更报告级复核档位",
            description = "🔴 三级里唯一会重算 review_mode_effective 的一级（改的就是这一份报告自己）。"
                    + "🔴 只有 DRAFT 能改（REVIEW_MODE_REPORT_NOT_DRAFT）：已定稿的报告连着纸质件、"
                    + "qlzg_review.gate_c_mode 与那一版快照，放开改会让三处对不上且没有一处报错。"
                    + "🔴 承办评估师本人不得变更。"
                    + "🔴 留痕记的是【解析后的生效档位】的前后值：「项目已经是 OFF、再把本报告钉成 OFF」"
                    + "会被判 REVIEW_MODE_UNCHANGED，而「钉住以求免疫于将来的项目级恢复」这个意图"
                    + "不需要表达 —— 项目级变更本来就不追溯已存在的报告")
    @PreAuthorize("@ss.hasPermission('qlzg:review:config')")
    public CommonResult<Long> changeReportMode(
            @Valid @RequestBody QlzgReportReviewModeSaveReqVO reqVO) {
        return success(qlzgReviewModeService.changeReportMode(reqVO));
    }

    // ==================== 变更链 ====================

    @GetMapping("/waiver/chain")
    @Operation(summary = "获得一份报告 / 一个项目的整条档位变更链（分三段）",
            description = "供 OFF 档报告页那条常驻灰条上的「查看变更记录」（§11.9.2.6 第 4 条）。"
                    + "🔴 三段分开展示，前端【不要】合并成一个时间线：create_time 的精度是秒，"
                    + "「撤销旧的 + 插入恢复行」两步落在同一秒内，合并排序会偶尔把机构级那行排到项目级之后，"
                    + "而读者无从判断那是排序错了还是真有人反着改过。"
                    + "🔴 hasAny 为 false 时那个链接本身就不该出现 —— 点进去是三个空面板，"
                    + "而旁边的灰条写着「本机构已关闭机器复核」，两处对不上的表现是用户以为界面在胡说。"
                    + "🔴 两个入参都可为空：项目页只传 projectId，机构页两个都不传（只回 ORG 段）。"
                    + "🔴 本端点只要登录即可，理由见类注释")
    @Parameter(name = "reportId", description = "报告编号，不传表示只看项目级与机构级", example = "2048")
    @Parameter(name = "projectId", description = "项目编号，不传表示只看报告级与机构级", example = "1024")
    public CommonResult<QlzgReviewWaiverChainRespVO> getWaiverChain(
            @RequestParam(value = "reportId", required = false) Long reportId,
            @RequestParam(value = "projectId", required = false) Long projectId) {
        QlzgReviewWaiverChain chain = qlzgReviewWaiverService.getWaiverChain(reportId, projectId);
        // 🔴 一次取回三段涉及的全部人：三段各自查一次是三次往返，而它们查的是同一张表
        Map<Long, AdminUserRespDTO> users = resolveUsers(chain);
        QlzgReviewWaiverChainRespVO respVO = new QlzgReviewWaiverChainRespVO();
        respVO.setHasAny(!chain.empty());
        respVO.setReportLevel(toRespVOList(chain.reportLevel(), users));
        respVO.setProjectLevel(toRespVOList(chain.projectLevel(), users));
        respVO.setOrgLevel(toRespVOList(chain.orgLevel(), users));
        return success(respVO);
    }

    // ==================== 装配 ====================

    private List<QlzgReviewWaiverRespVO> toRespVOList(List<QlzgReviewWaiverDO> rows) {
        return toRespVOList(rows, resolveUsers(rows));
    }

    /**
     * 🔴 逐字段显式装配，<b>不用</b> {@code BeanUtils.toBean}
     *
     * <p>本 VO 的字段名与 DO <b>是对得上的</b>，{@code BeanUtils} 能编译、能跑、也不报错 ——
     * 它只会把 {@code waiveScopeName} 与三个昵称<b>静默留成 null</b>。
     * {@code waivedByNickname} 为空时列表上显示的是工号，
     * 而配置页历史列表的读者要认的是「哪一位技术负责人做的这个决定」。
     *
     * <p>⚠️ {@code fromMode} / {@code toMode} 下发的是<b>列里的原串</b>，不过
     * {@link cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum#of}：
     * 那一支对认不出的取值回落 ENFORCE，于是「这一行被写坏了」在界面上会显示成
     * 「本机构改成了最严的一档」—— 一个档案页上的假事实
     */
    private List<QlzgReviewWaiverRespVO> toRespVOList(List<QlzgReviewWaiverDO> rows,
                                                      Map<Long, AdminUserRespDTO> users) {
        List<QlzgReviewWaiverRespVO> result = new ArrayList<>(rows.size());
        for (QlzgReviewWaiverDO row : rows) {
            QlzgReviewWaiverRespVO respVO = new QlzgReviewWaiverRespVO();
            respVO.setId(row.getId());
            respVO.setWaiveScope(row.getWaiveScope());
            respVO.setWaiveScopeName(scopeNameOf(row.getWaiveScope()));
            respVO.setScopeRefId(row.getScopeRefId());
            respVO.setReportId(row.getReportId());
            respVO.setProjectId(row.getProjectId());
            respVO.setFromMode(row.getFromMode());
            respVO.setToMode(row.getToMode());
            respVO.setReason(row.getReason());
            respVO.setWaivedBy(row.getWaivedBy());
            respVO.setWaivedByNickname(nicknameOf(users, row.getWaivedBy()));
            respVO.setWaivedByRole(row.getWaivedByRole());
            respVO.setStatutoryAcknowledged(row.acknowledged());
            respVO.setAckText(row.getAckText());
            respVO.setRejected(row.procedurallyRejected());
            respVO.setEffectiveFrom(row.getEffectiveFrom());
            respVO.setEffectiveTo(row.getEffectiveTo());
            respVO.setRevokedBy(row.getRevokedBy());
            respVO.setRevokedByNickname(nicknameOf(users, row.getRevokedBy()));
            respVO.setRevokedAt(row.getRevokedAt());
            respVO.setCreateTime(row.getCreateTime());
            result.add(respVO);
        }
        return result;
    }

    /**
     * 作用域中文。🔴 认不出取值时下发<b>原串</b>，不下发 {@link QlzgWaiveScopeEnum#of} 的回落值
     *
     * <p>{@code of()} 对认不出的取值回落 {@code REPORT}，那是为「一行作用域写坏的留痕
     * 不该被当成机构级放行依据」而定的、落在严的一侧的回落 —— 用在<b>解析</b>上是对的。
     * 但用在<b>显示</b>上会把一行坏数据显示成「报告级」，
     * 而配置页历史列表正是发现「这一行被写坏了」的唯一场合。
     * 判据仍走 {@code of()}（它是三档取值的唯一权威），只是不采信它的回落：
     * 回落发生过 ⟺ {@code of(raw).getScope()} 与 {@code raw} 不等
     */
    private String scopeNameOf(String rawScope) {
        QlzgWaiveScopeEnum scope = QlzgWaiveScopeEnum.of(rawScope);
        return Objects.equals(scope.getScope(), rawScope) ? scope.getDescription() : rawScope;
    }

    private Map<Long, AdminUserRespDTO> resolveUsers(QlzgReviewWaiverChain chain) {
        Set<Long> userIds = new HashSet<>();
        collectUserIds(chain.reportLevel(), userIds);
        collectUserIds(chain.projectLevel(), userIds);
        collectUserIds(chain.orgLevel(), userIds);
        return userIds.isEmpty() ? Map.of() : adminUserApi.getUserMap(userIds);
    }

    private Map<Long, AdminUserRespDTO> resolveUsers(List<QlzgReviewWaiverDO> rows) {
        Set<Long> userIds = new HashSet<>();
        collectUserIds(rows, userIds);
        return userIds.isEmpty() ? Map.of() : adminUserApi.getUserMap(userIds);
    }

    private void collectUserIds(List<QlzgReviewWaiverDO> rows, Set<Long> sink) {
        for (QlzgReviewWaiverDO row : rows) {
            if (row.getWaivedBy() != null) {
                sink.add(row.getWaivedBy());
            }
            if (row.getRevokedBy() != null) {
                sink.add(row.getRevokedBy());
            }
        }
    }

    /**
     * 查不到的用户昵称返回 {@code null}，<b>不</b>退回工号字符串
     *
     * <p>🔴 退回工号的话，「这个人已被删」与「这个人的昵称恰好是一串数字」在界面上无法区分，
     * 而档案页上出现一个来历不明的数字比出现一个空白更坏 —— 空白至少如实说了「查不到」
     */
    private String nicknameOf(Map<Long, AdminUserRespDTO> users, Long userId) {
        if (userId == null) {
            return null;
        }
        AdminUserRespDTO user = users.get(userId);
        return user != null ? user.getNickname() : null;
    }

}
