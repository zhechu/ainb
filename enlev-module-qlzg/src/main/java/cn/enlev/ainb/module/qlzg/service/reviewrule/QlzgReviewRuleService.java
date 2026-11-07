package cn.enlev.ainb.module.qlzg.service.reviewrule;

import cn.enlev.ainb.module.qlzg.controller.admin.reviewrule.vo.QlzgReviewRuleRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.reviewrule.vo.QlzgReviewRuleSaveReqVO;

import java.util.List;

/**
 * 复核规则配置 Service（I5-e）—— §11.9.2「机构内控配置」里规则那一半的写入口
 *
 * <h3>🔴 本接口存在的唯一理由是「保存期就把坏规则拦住」</h3>
 * 引擎（{@code QlzgRuleRunner}）对一条坏规则的处置是<b>判成 error 行</b>，
 * 而 error 行会让整次运行的 {@code run_status = FAILED}，
 * 复核跑在 {@code DRAFT → FINALIZED} 的<b>唯一入口</b>上（§9.4 纪律 3）——
 * 于是「存了一条坏规则」的真实后果是<b>这个机构的每一份报告都定不了稿</b>，
 * 而报错指着引擎、不指着那条规则。
 * 配置页上那一行看起来还完全正常。
 *
 * <p>所以这里校验的东西，与引擎在运行期判的东西是<b>同一批</b>，
 * 只是把结局从「一次运行 FAILED」提前成「一次保存被拒」。
 * 🔴 判据一律<b>共用</b>引擎那几个类（{@code QlzgRuleExprPaths} /
 * {@code QlzgRuleExprParams} / {@code QlzgRuleFactKeys} / {@code QlzgRuleExprSandbox}），
 * 不在本实现里再抄一份 —— 两份判据漂开的表现是「配置页存得下、复核跑起来炸」，
 * 而那是最难排的一类故障：改规则的人以为存成功了，炸的是另一个人在另一份报告上。
 *
 * <h3>🔴 只有「机构自建规则」可写，平台预置行一律只读</h3>
 * {@code uk_rule_code} 是 {@code rule_code} <b>单列</b>全局唯一（不含 {@code tenant_id}），
 * 所以「为本机构改一条平台预置规则」这条路在<b>表结构上就不存在</b> ——
 * 机构要自己的口径只能新建一条 {@code ORG_INTERNAL} 规则。
 * 于是 {@link #updateRule} 与 {@link #deleteRule} 对平台行抛
 * {@code REVIEW_RULE_PLATFORM_IMMUTABLE}，而 {@link #getRule} 照样返回它
 * （配置页要能把平台行的 expr 原文展示出来给人参考）。
 *
 * <p>⚠️ 这条只读纪律<b>不能</b>靠「UPDATE 匹配 0 行」来兜：
 * 租户拦截器给 UPDATE 拼上 {@code AND tenant_id = 当前租户}，
 * 平台行（{@code tenant_id = 0}）匹配不到，返回 0 —— 一个静默的 no-op，
 * 界面转一圈回到列表、阈值原样，用户会当成「平台坏了」。
 * 所以这里在写之前就判 {@code platformPreset()}。
 *
 * <h3>🔴 没有「启用 / 停用」这个方法</h3>
 * §11.9.2.7 第 1 条：不提供<b>逐条规则</b>的开关。想少拦一条，
 * 出口是复核工作台上的<b>逐条豁免</b>（要签名、要写理由、要存 30 年），
 * 而不是配置页上一个没有留痕的勾选框。
 * 库里那 20 条 {@code enabled = 0} 的平台行是<b>发版决定</b>的
 * （它们引用的事实在本版本还没有数据源），随增量脚本翻，不走接口。
 *
 * @author 走进新时代
 */
public interface QlzgReviewRuleService {

    /**
     * 本机构看得见的全部规则（平台预置 + 本机构自建），<b>含停用的</b>
     *
     * <p>🔴 含停用：配置页要能看见自己停用的那条，否则「停用」等于「删除」——
     * 而 {@code uk_rule_code} 全局唯一，删了再建会撞码
     * （{@code QlzgReviewRuleMapper#selectVisibleList} 的注释里记着这一条）
     *
     * @return 按 {@code (sort, id)} 升序，不为 null
     */
    List<QlzgReviewRuleRespVO> getVisibleRuleList();

    /**
     * 一条规则的详情，平台预置行也返回（只读）
     *
     * @param id 主键
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException 不属于「平台 + 本机构」时
     *                                                                   抛 {@code REVIEW_RULE_NOT_EXISTS}
     */
    QlzgReviewRuleRespVO getRule(Long id);

    /**
     * 新建一条<b>机构自建</b>规则（法域一律 {@code ORG_INTERNAL}，启用状态一律开）
     *
     * @param reqVO 内容
     * @return 新行主键
     */
    Long createRule(QlzgReviewRuleSaveReqVO reqVO);

    /**
     * 修改一条<b>机构自建</b>规则
     *
     * <p>🔴 {@code rule_code} 不可改：{@code qlzg_review_run.rule_code} 是<b>裸 varchar</b>，
     * 改码会让已经落库的那一批命中明细指向一个不再存在的码
     *
     * @param reqVO 内容，{@code id} 必填
     */
    void updateRule(QlzgReviewRuleSaveReqVO reqVO);

    /**
     * 软删一条<b>机构自建</b>规则
     *
     * <p>⚠️ 软删之后那个 {@code rule_code} <b>仍然被占着</b>（唯一索引不含 {@code deleted}），
     * 这是刻意的：历史命中记录按裸码引用规则，编号可复用等于让档案里的 R08
     * 在某一天开始指另一件事
     *
     * @param id 主键
     */
    void deleteRule(Long id);

    /**
     * <b>现在</b>跑一次复核会得到的规则集指纹
     *
     * <p>🔴 行集是 {@code selectRunnableInOrder} 的那一批（平台 + 本机构、{@code enabled = 1}），
     * 与 {@code QlzgReviewEngine#evaluate} 用的<b>同一批</b>；算法也是同一个
     * {@code QlzgRuleSetVersion#of}。所以它与 {@code qlzg_review.rule_set_version}
     * <b>可以直接比</b> —— 配置页据此在历史复核结论上标一个红点：
     * 「这份报告是按另一批规则判的」。
     *
     * <p>🔴🔴 这里<b>不能</b>用「可见的全部行」（含 {@code enabled = 0} 的）：
     * 库里 48 条平台规则<b>出厂就有 20 条是停用的</b>
     * （它们引用的事实在本版本没有数据源，见 {@code QlzgRuleFactKeys#unavailable()}）。
     * 用「含停用的那一批」算出来的指纹与档案里那一列<b>恒不相等</b> ——
     * 一个恒亮的红点比没有红点更坏：它会被人当成界面的装饰而直接忽略，
     * 于是哪天真有一次规则变更，也没有人会去看它。
     * （「红得没道理的守卫比没有守卫更糟」在本仓已经栽过一次，
     * 见 {@code QlzgErrorCodeArityGuardTest} 里 {@code stripComments} 那段注释。）
     *
     * <p>⚠️ 于是「翻一次 {@code enabled}」也会让红点亮起来，那是<b>对的</b>：
     * 停用一条规则等于此后少查一项，而档案里那些「未命中」的旧结论是按查过它得出的。
     *
     * <p>📌 不标的话，30 年后调档的人会把一个按旧口径得出的「未命中」读成「查过、没问题」。
     *
     * @return 32 位十六进制
     */
    String getCurrentRuleSetVersion();

}
