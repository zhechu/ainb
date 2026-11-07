package cn.enlev.ainb.module.qlzg.controller.admin.reviewrule;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.module.qlzg.controller.admin.reviewrule.vo.QlzgReviewRuleRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.reviewrule.vo.QlzgReviewRuleSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.reviewrule.vo.QlzgRuleFactRespVO;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleFactKeys;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.reviewrule.QlzgReviewRuleService;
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
import java.util.List;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * 复核规则配置 Controller —— §11.9.2「机构内控配置」页上「规则」那一个页签
 *
 * <h3>🔴 七个端点全部挂 {@code qlzg:review:config}，<b>刻意不新造</b>权限串</h3>
 * 这个串是 {@code QlzgReviewConfigController} 已经引入的，
 * 而「复核规则」与「三级档位」在 V5 里是<b>同一个页</b>的两个页签、
 * 读者也是同一个人（技术负责人）。造一个 {@code qlzg:review:rule} 的话，
 * I5-g 就得再建一族按钮菜单，而少建一个的后果不是「报无权限」：
 * {@code PermissionScanRunner} 会照注解把权限串建进 {@code sys_resource}、
 * 但<b>不会</b>给它 {@code menu_id}，于是
 * {@code GrantDecisionService#listAllowedMenuIdsInternal} 一句
 * {@code if (r.getMenuId() == null) continue;} 把承载行挡在导航集合外，
 * 而 {@code default_effect = DENY} ——
 * 表现是「授权照授、接口照过、页面上那个『规则』页签对所有非超管消失」，
 * 全程 HTTP 200，后端日志干净。
 * 🔴 建菜单必须走 Web「Web菜单」页，且同一族里<b>先建页面菜单、后建按钮</b>（归 I5-g）。
 *
 * <h3>🔴 {@code /fact/list} 在 Controller 里直接读词表，<b>不过</b> Service</h3>
 * 它返回的是 {@link QlzgRuleFactKeys#all()} 这个<b>静态常量</b>的逐行投影：
 * 不查库、不看租户、也不看报告，包一层 Service 只是多一跳。
 * 与 {@code QlzgFieldDefController} 直接读 {@code WidgetContractRegistry}
 * 与 {@code QlzgExtColumnExporter.MAX_EXPORT_ROWS} 是同一条分工 ——
 * 「常量表投影」归 Controller，「要读行的判据」归 Service。
 *
 * <p>🔴 这个端点是<b>保存期校验能成立的前提</b>：{@code expr} 是自由文本，
 * 写错一个事实名不报错（{@code of()} 对不认识的键返回 {@code null}、从不抛），
 * 它要到运行期才炸成一行 {@code error}，而那一行会让 {@code run_status = FAILED}、
 * 复核跑在 {@code DRAFT → FINALIZED} 的<b>唯一入口</b>上 ——
 * 于是这个机构的<b>每一份</b>报告都定不了稿。
 * 把词表连同 {@code note}（数据源）与 {@code available}（本版本算不算得出来）
 * 摆在页面上，是让配置的人<b>根本不必猜</b>；
 * {@code available = false} 的那些行也<b>照样下发</b>并显示成灰色 ——
 * 库里那 20 条 {@code enabled = 0} 的平台规则，原因正是这一列，
 * 藏掉它的话技术负责人看到的是「20 条规则莫名其妙是灰的」。
 *
 * <h3>🔴 没有「启用 / 停用」端点，也不会有</h3>
 * §11.9.2.7 第 1 条：不提供<b>逐条规则</b>的开关。
 * 「这条老是误报」的出口是复核工作台上的<b>逐条豁免</b>
 * （{@code QlzgReviewRunController#waiveBlock}，要署名、要写理由、要存 30 年），
 * 而不是这里一个没有留痕的勾选框 ——
 * 关掉之后它在档案里与「从来没存在过」长得一模一样，
 * 而 30 年后调档的人无从知道当年少查了哪一项。
 * ⚠️ {@code QlzgReviewRuleRespVO#enabled} 仍然<b>只读地下发</b>：
 * 页面要用它回答「为什么这 20 条是灰的」。
 *
 * <h3>🔴 没有「批量」端点</h3>
 * 一条规则就是一次控制口径的改变，而 {@code rule_set_version} 是<b>内容指纹</b>：
 * 一次批量保存会让指纹跳一次，档案里于是出现「某一时刻规则整体变了」却没有一行说明改了什么。
 * 逐条保存的话每一条各跳一次，且每一次都能与一个具体的 {@code updater} / {@code update_time} 对上。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 复核规则配置")
@RestController
@RequestMapping("/qlzg/review/rule")
@Validated
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.REVIEW)
public class QlzgReviewRuleController {

    @Resource
    private QlzgReviewRuleService qlzgReviewRuleService;

    @GetMapping("/list")
    @Operation(summary = "获得本机构可见的全部复核规则（平台预置 + 本机构自建，含停用的）",
            description = "🔴 含 enabled = 0 的行：配置页要看得见自己停用的那条，"
                    + "否则「停用」与「删除」在界面上无法区分，而 uk_rule_code 是全局唯一的、"
                    + "删了再建会撞码。"
                    + "🔴 排序是 (sort, id) 升序，前端【不要】再排一次："
                    + "sort 相同的平台行之间靠 id 定序，前端按名称重排会让「执行顺序」这一列"
                    + "与工作台上的实际排列对不上，而用户看不出差别在哪。"
                    + "🔴 platform = true 的行整行只读（改不了也删不了），页面要把这件事说出来，"
                    + "不要等用户点了保存才收到 REVIEW_RULE_PLATFORM_IMMUTABLE。"
                    + "🔴 exprParams 是【原文字符串】不是解析后的对象，直接塞进 JSON 文本框；"
                    + "解析再回传会产生一次假的内容变更，而 rule_set_version 对它照实响应")
    @PreAuthorize("@ss.hasPermission('qlzg:review:config')")
    public CommonResult<List<QlzgReviewRuleRespVO>> getRuleList() {
        return success(qlzgReviewRuleService.getVisibleRuleList());
    }

    @GetMapping("/get")
    @Operation(summary = "获得一条复核规则的详情",
            description = "🔴 平台预置行【照样返回】：配置页要能把它的 expr 原文展示出来给人参考"
                    + "（机构自建一条同口径的规则时，抄一遍比凭空写靠谱）。"
                    + "只读这件事由写端点拦，不由读端点拦。"
                    + "🔴 可见范围是「平台 + 本机构」，读到别家机构的行会报 REVIEW_RULE_NOT_EXISTS —— "
                    + "本端点【不收】tenantId 入参，归属一律从登录上下文取")
    @Parameter(name = "id", description = "规则编号，即 qlzg_review_rule.id",
            required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:review:config')")
    public CommonResult<QlzgReviewRuleRespVO> getRule(@RequestParam("id") Long id) {
        return success(qlzgReviewRuleService.getRule(id));
    }

    @GetMapping("/fact/list")
    @Operation(summary = "获得 expr 可引用的全部事实名（词表，含本版本算不出来的）",
            description = "🔴 available = false 的行【照样下发】：它们解释了「为什么库里那 20 条平台规则"
                    + "出厂就是停用的」，藏掉之后技术负责人看到的是一片没有理由的灰色。"
                    + "🔴 note 是【用户文案】，原样渲染纯文本、不要 v-html 也不要再加工；"
                    + "它由 QlzgUserFacingTextGuardTest 守着不带 🔴 / <b> 这类源码标记。"
                    + "🔴 key 里的章节事实第二段是 env 码不是真章节码："
                    + "库里存 S07-1，expr 里只能写 sections.S07_1（aviator 解析不了连字符）。"
                    + "选择器要按 key 填进 expr，【不要】拿库里的章节码去拼。"
                    + "🔴 p.* 不在本词表里：它不是事实，是这条规则自己那一列 expr_params 的键")
    @PreAuthorize("@ss.hasPermission('qlzg:review:config')")
    public CommonResult<List<QlzgRuleFactRespVO>> getFactList() {
        List<QlzgRuleFactKeys.Fact> facts = QlzgRuleFactKeys.all();
        List<QlzgRuleFactRespVO> result = new ArrayList<>(facts.size());
        for (QlzgRuleFactKeys.Fact fact : facts) {
            result.add(new QlzgRuleFactRespVO(fact.key(), QlzgRuleFactKeys.rootOf(fact.key()),
                    fact.kind().name(), fact.available(), fact.note()));
        }
        return success(result);
    }

    @GetMapping("/rule-set-version")
    @Operation(summary = "获得「现在跑一次复核会用到」的规则集指纹（32 位十六进制）",
            description = "供配置页与复核工作台给历史复核结论标红点：把它与某份报告档案里的 "
                    + "qlzg_review.rule_set_version 一比，不等就说明「这份报告是按另一批规则判的」。"
                    + "🔴 两者【可以直接比】：行集与算法都是引擎用的那一套"
                    + "（平台 + 本机构、enabled = 1、QlzgRuleSetVersion.of）。"
                    + "🔴 所以「翻一次 enabled」也会让红点亮起来，那是对的："
                    + "停用一条规则等于此后少查一项，而档案里那些「未命中」的旧结论是按查过它得出的。"
                    + "🔴 前端【不要】把它当成「不一样就拦住」的开关，它只是一个提示："
                    + "30 年后调档的人要能看出「这一份的口径与今天不同」。"
                    + "🔴 也不要在页面上把两个指纹的原文并排印出来给人比对 —— 32 位十六进制的差集"
                    + "肉眼读不出任何东西，要显示就显示「变了 / 没变」加上变更时间")
    @PreAuthorize("@ss.hasPermission('qlzg:review:config')")
    public CommonResult<String> getRuleSetVersion() {
        return success(qlzgReviewRuleService.getCurrentRuleSetVersion());
    }

    @PostMapping("/create")
    @Operation(summary = "新建一条机构自建规则（法域一律 ORG_INTERNAL，启用状态一律开）",
            description = "🔴 法域只能是 ORG_INTERNAL：传 LAW / STANDARD 这类会被拒"
                    + "（REVIEW_RULE_LAW_DOMAIN_FORCED）——那等于让一条机构私规在 30 年档案里"
                    + "宣称自己有法律授权。而 ORG_INTERNAL 照样可以配 BLOCK。"
                    + "🔴 规则码全局唯一，含平台预置行与本机构【已删除】的行"
                    + "（uk_rule_code 不含 deleted）；撞上会报 REVIEW_RULE_CODE_DUPLICATE。"
                    + "不要求以 R 开头，机构自建用 ORG-01 这类码更好 —— R49 会让人以为它是平台的第 49 条。"
                    + "🔴 expr / exprParams / 两个模板列在保存期就要过一整条校验链，"
                    + "任一步不过都被拒；理由见 QlzgReviewRuleService 的类注释"
                    + "（存下一条坏规则的真实后果是这个机构的每一份报告都定不了稿，而报错指着引擎）。"
                    + "🔴 本端点【不收】enabled：新建的规则一律是启用的，"
                    + "「先建一条停用的」在本模块没有意义——没有开关这个概念"
                    + "（§11.9.2.7 第 1 条，见类注释）")
    @PreAuthorize("@ss.hasPermission('qlzg:review:config')")
    public CommonResult<Long> createRule(@Valid @RequestBody QlzgReviewRuleSaveReqVO reqVO) {
        return success(qlzgReviewRuleService.createRule(reqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "修改一条机构自建规则",
            description = "🔴 rule_code 不可改：qlzg_review_run.rule_code 是【裸 varchar】，"
                    + "改码会让已经落库的那一批命中明细指向一个不再存在的码，"
                    + "而档案里那一行从此无法归属。提交的码与库里的不等即拒"
                    + "（REVIEW_RULE_CODE_IMMUTABLE），且这道判在内容校验【之前】——"
                    + "改码是一个方向就错的提交，不必再让他去修 expr。"
                    + "🔴 平台预置行拒改（REVIEW_RULE_PLATFORM_IMMUTABLE）。"
                    + "🔴 enabled 不在可改列里，传了也不生效（本模块没有停用这个动作）。"
                    + "🔴 校验链与 /create 是【同一份代码】，只是少了「查重」与「码形状」两步")
    @PreAuthorize("@ss.hasPermission('qlzg:review:config')")
    public CommonResult<Boolean> updateRule(@Valid @RequestBody QlzgReviewRuleSaveReqVO reqVO) {
        qlzgReviewRuleService.updateRule(reqVO);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "软删一条机构自建规则",
            description = "🔴 平台预置行拒删（REVIEW_RULE_PLATFORM_IMMUTABLE）。"
                    + "🔴 软删之后那个 rule_code 【仍然被占着】（唯一索引不含 deleted），"
                    + "于是「删掉再建一条同码的」会报 REVIEW_RULE_CODE_DUPLICATE。"
                    + "这是刻意的，不是漏改：历史命中记录按裸码引用规则，"
                    + "编号可复用等于让档案里的 R08 在某一天开始指另一件事。"
                    + "🔴 删掉一条正在跑的规则，会让此后每一次复核少查一项，"
                    + "而档案里【看不出】少查了什么 —— 只有 rule_set_version 会变。"
                    + "所以删除前页面应当把「当前指纹将变成什么」说清楚")
    @Parameter(name = "id", description = "规则编号，即 qlzg_review_rule.id",
            required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:review:config')")
    public CommonResult<Boolean> deleteRule(@RequestParam("id") Long id) {
        qlzgReviewRuleService.deleteRule(id);
        return success(true);
    }

}
