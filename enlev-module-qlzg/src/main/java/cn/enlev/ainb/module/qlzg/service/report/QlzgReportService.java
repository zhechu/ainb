package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFinalizeReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportSectionRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVoidReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;

import java.util.List;

/**
 * 评估报告 Service —— §11.6.1（立项成文）/ §11.17.5（模板版本）/ §9.4（状态机）
 *
 * <h3>🔴 报告行的诞生点就是本接口的 {@link #createReport}，脚本 15 用它论证整件事</h3>
 * 增量脚本 15 把 {@code qlzg_calculation} / {@code qlzg_calc_result} /
 * {@code qlzg_provenance} / {@code qlzg_param_snapshot} 四张表的 {@code report_id}
 * 放开为可空，理由是「这四张的行在 I3 就产生了，而报告行要到 I4 才有」。
 * 🔴 那句话的<b>对价</b>是四张表各一个 {@code bindReport}，
 * 而「对价要在报告行诞生的那一刻付清」—— 付清的动作就是 {@link #bindEvidence}。
 * 少调一张表<b>不报错</b>：测算、复核、出稿全都照常通过
 * （它们都按 {@code calculation_id} / {@code subject_id} 查，不按 {@code report_id}），
 * 唯一答不上来的是归档侧那句「这份报告当时冻了哪些参数 / 依据来自哪几条溯源」。
 *
 * <h3>🔴 {@link #createReport} 收的是 {@code templateId}，<b>不是</b> {@code templateVersionId}</h3>
 * 「报告记 {@code template_version_id} 而不是 {@code template_id}」是模板子系统最重要的
 * 一条纪律（{@code QlzgReportDO} 类注释第一段），而两个参数都是 {@code Long} ——
 * 让调用方自己挑一个传进来，就是把这条纪律交给编译器<b>拦不住</b>的那种错误。
 * 所以版本在本方法<b>内部</b>解析（{@code template.current_version_id}），
 * 调用方没有机会挑错。
 *
 * <h3>🔴 {@code projectId} 由标的<b>反推</b>，不作为入参</h3>
 * 少一个入参就少一种「前端把 A 项目的标的配到 B 项目上」的可能，
 * 而两列都是 {@code NOT NULL}、库里也<b>没有</b>跨表约束能拦这件事。
 *
 * @author 走进新时代
 */
public interface QlzgReportService {

    /**
     * 创建一份报告：发号 → 建 {@code qlzg_report} 行 → 按模板版本冻结的
     * {@code section_schema} 快照实例化章节树 → 回填四张依据表的 {@code report_id}
     *
     * <p>🔴 全部校验都在写库之前，一个事务内完成：
     * 校验不过的话不留半行（一个有报告号、没有章节树的行，
     * 在报告列表上看起来是<b>正常</b>的，点进去才是空白）。
     *
     * <p>🔴 <b>不</b>创建 {@code qlzg_report_field} 行：那一列 {@code source_type}
     * 是 {@code NOT NULL} 且没有默认值，而「值的来源」在创建这一刻还不存在 ——
     * 数据库形状本身就把字段行的诞生点定在了「值被确定下来的那一刻」（I4-d）。
     *
     * @param subjectId  标的编号，<b>必填</b>
     * @param templateId 模板编号，<b>必填</b>；必须是<b>已发布</b>且
     *                   {@code placeholder_closure_status = PASSED} 的模板
     * @param reportType 交付物类型，取 {@code QlzgReportTypeEnum} 的
     *                   {@code TECHNICAL} 或 {@code RESULT}。
     *                   🔴 {@code CALC_SHEET} 走不通（没有 docx 模板，
     *                   而 {@code template_version_id} 是 {@code NOT NULL}），
     *                   抛 {@code REPORT_TYPE_CALC_SHEET_NOT_CREATABLE}
     * @param title      报告标题，<b>可空</b> —— 空则由「项目名 + 标的名 + 交付物类型」派生，
     *                   超长截断到 255（列宽）。评估师之后可以改
     * @return 新建的报告编号
     */
    Long createReport(Long subjectId, Long templateId, String reportType, String title);

    /**
     * 把「这份报告的依据」四张表回填到本行上
     *
     * <p>🔴 链条按 {@code QlzgCalcResultDO} 上<b>已经存着</b>的两个清单走，
     * 不额外查库：{@code calculation_ids} → {@code qlzg_calculation}，
     * {@code provenance_ids} → {@code qlzg_provenance}；
     * 参数快照按参与测算逐条查（≤ 4 次），它们各自的 {@code provenance_id}
     * 也并进溯源那一批。
     *
     * <p>🔴 <b>公开</b>而不是 {@code createReport} 的私有步骤，因为要调两次：
     * 创建报告时调一次，渲染 / 出稿前还要再调一次 ——
     * 评估师<b>先建报告、后改判结果</b>是正常路径，
     * 改判写的是<b>新行</b>（{@code QlzgCalcResultService} 类注释），
     * 而那一行诞生时报告已经在了，不在这里补一次就永远是 {@code report_id IS NULL}。
     *
     * <p>🔴 挂不上<b>不抛</b>，只 WARN：重新出稿时每行都已经绑在<b>本</b>报告上，
     * {@code WHERE report_id IS NULL} 会全部落空，而那是<b>正常</b>的。
     * 要分清「已经是我自己的」与「已经是别人的」得给四张表各加一个查询方法，
     * 只为一条罕见的诊断信息不值。
     *
     * @return 四张表实际回填的行数之和
     */
    int bindEvidence(Long reportId, Long subjectId);

    /**
     * 取一行报告，{@code null} 时返回 {@code null}（不抛）
     */
    QlzgReportDO getReport(Long id);

    /**
     * 取一行报告，取不到抛 {@code REPORT_NOT_EXISTS}
     */
    QlzgReportDO validateReportExists(Long id);

    /**
     * 一个项目下的全部报告（<b>不分页</b>，含草稿与作废），按 {@code id} 升序
     *
     * <p>🔴 与 {@code QlzgReportMapper#selectFinalizedIdsBySubjectIds} 刻意分开：
     * 那个是「这个<b>标的</b>出过报告了吗」的判据（只要已定稿的编号），
     * 这个是项目视角的清单。合并成一个带 {@code status} 参数的方法的话，
     * 调用方就得自己记得传什么 —— 而漏传的表现是
     * 「同一个标的可以被反复出报告」这道拦阻静默失效
     *
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException 项目不存在
     */
    List<QlzgReportDO> getReportsByProject(Long projectId);

    /**
     * 一份报告的章节清单（<b>平铺</b>，按文档顺序），带每节的字段行数
     *
     * <p>🔴 树由前端按 {@code parentId} 拼，理由见
     * {@link QlzgReportSectionRespVO} 的类注释：服务端拼一棵树再返回的话，
     * 「章节顺序」就有两处口径，而 §11.18 的中断要「停在章节边界」——
     * 那个边界只能是 {@code sort} 的顺序
     *
     * <p>🔴 {@code fieldCount} 由<b>一次</b>全报告字段查询在内存里分组得出，
     * 不是每节一次 {@code selectCountBySectionId}：一份报告二三十节，
     * 逐节数就是二三十次往返，而作业台每展开一节都要重新拉一次清单
     *
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException 报告不存在
     */
    List<QlzgReportSectionRespVO> getSectionList(Long reportId);

    // ==================== 🔴 状态机（§9.4 纪律 3：唯一入口） ====================

    /**
     * 定稿：{@code DRAFT → FINALIZED}，MVP 交付主线上<b>唯一</b>的一条前进边
     *
     * <h4>🔴 「状态迁移的唯一入口是 Service 层的一个方法」这句话怎么读</h4>
     * 读成「<b>一层</b>」，不是「<b>一个</b> public 方法」：纪律 3 要拦的是
     * 「Controller 直接 update {@code status} 列」，而它给出的理由是
     * 「闸 C / 闸 D 就挂在这个方法里」。三条边各挂各的闸（定稿挂两组共十道、
     * 退回修订挂版本快照、作废挂理由必填），压成一个
     * {@code transitionStatus(id, target)} 的话，那个方法内部仍然要按 {@code target} 分三支 ——
     * 分支没有减少，只是从<b>接口</b>挪进了<b>实现</b>，
     * 而代价是调用方拿到一个「传错 {@code target} 字符串就是一次静默的非法迁移」的入口。
     * 🔴 物理层的兜底在 {@code QlzgReportMapper}：那三条 {@code markXxx}
     * 的 {@code WHERE} 里写死了源状态，所以<b>即使</b>本接口被绕过，
     * 也不可能产生一次枚举不认的迁移。
     *
     * <h4>🔴 定稿入口上有<b>两组</b>闸，两组的降级口径完全相反</h4>
     *
     * <p><b>第一组：出稿期闸 B</b>（§11.7.4 那几道，I6-a 又加了「数值字段必须有溯源」），
     * <b>三档都拦</b>，按「评估师当场能改的在前」排序：
     * <ol>
     * <li>{@code word_file_id} 非空 —— 至少成文过一次（{@code REPORT_WORD_FILE_MISSING}）；</li>
     * <li>{@code compose_stale = 0} —— 那份 Word 还是库里的值（{@code REPORT_COMPOSE_STALE}）；</li>
     * <li>五个测量列<b>都不是 NULL</b> —— 这一份产物<b>有</b>闸 B 的测量记录
     *     （{@code REPORT_COMPOSE_COUNTS_UNMEASURED}）。🔴 {@code NULL} 与 {@code 0}
     *     不是一回事：前者是「这份 Word 从来没被测过」，后者是「测过了、一个都没有」。
     *     中间两列由脚本 21 / 23 后加，加列时都是 {@code NOT NULL DEFAULT 0}，
     *     于是那一刻库里已有的行全部拿到一个<b>看起来像测量结果</b>的假 0，
     *     而这一道闸与 R10（{@code zeroIfNull}）都把它当成「干净」放行 ——
     *     脚本 31 把它们放开成可空、清掉存量行上的假 0，本道闸随之 fail closed。
     *     🔴 末两列（R55 的两个判据，脚本 43 加）<b>生下来就可空</b>，所以存量行是 NULL
     *     而不是假 0；把它们并进这一道闸的理由<b>更重</b>：装载器同样走 {@code zeroIfNull}，
     *     而 R55 的 expr 是 {@code == 0}，于是「没测过」与「纸上干净」在 env 里长得一模一样，
     *     R55 会对全部存量报告<b>恒绿</b> —— 一条恒绿的 BLOCK 比没有这条规则更坏。
     *     出路只有<b>重新成文一次</b>：{@code updateComposeCounts} 无条件把五列一起写回去。
     *     🔴 排在下面三道<b>之前</b>：一份没被测过的产物上，「残留几个占位符」
     *     这个问题本身还没有答案，先报哪一道都是替它编一个数；</li>
     * <li>{@code placeholder_remaining = 0} 且 {@code placeholder_scan_hits = 0} ——
     *     出稿期闸 B 扫渲染产物的结果（{@code REPORT_PLACEHOLDER_REMAINING}）。
     *     🔴 两个计数器<b>都要</b>看：poi-tl 扫不到名字语法不合规的占位符
     *     （{@code {{building-area}}} 这类），只看前一个的话它们会静默印在法定报告上；</li>
     * <li>{@code value_missing_count = 0} —— 渲染模型这一份里<b>有键没拿到东西</b>
     *     （{@code REPORT_VALUE_MISSING}）。🔴 这一道<b>不能并进上一道</b>：
     *     那两个计数器认的是花括号，而缺值标记<b>刻意不带</b>花括号
     *     （带了就会与「渲染器没认出来的占位符」混成同一个数，两者的修法却完全不同 ——
     *     前者去改模板，这一个去填值）。合成一道闸的话，报错会让他去搜一份
     *     纸上一个花括号都没有的报告。
     *     🔴 但它的采样面是<b>模型键的个数</b>，不是纸面出现次数：
     *     {@code QlzgReportRenderModel#putTable} <b>只在整张表为 null / 空时</b>才加一条，
     *     于是一张 22 行、其中 9 格印着【缺值】的表对它的贡献是 <b>0</b>（风险 #37）。
     *     那 9 格由复核规则 <b>R55</b> 兜住 —— 它读的是
     *     {@code mark_missing_count}，在渲染产物上按<b>纸上出现次数</b>数，
     *     而那一列<b>不在本组</b>：它的闸是下面第二组（闸 C），
     *     所以 ADVISORY / OFF 档下这一维不拦定稿。理由写在
     *     {@code QlzgReportServiceImpl#finalizeReport} 那一段注释里，
     *     要改就两处一起改。</li>
     * <li>每一个<b>数值</b>字段都至少有一条溯源（{@code REPORT_NUMERIC_FIELD_UNTRACED}，§11.8.3）。
     *     🔴 排在缺值闸<b>之后</b>：一格还没填值的时候它必然也没有溯源，
     *     先报本道的话评估师会去「挂依据」，而那一格压根没有值可挂 —— 两个来回。
     *     🔴 也<b>不能并进缺值闸</b>：缺值闸数的是<b>纸上印出来的</b>标记
     *     （它读的是渲染产物），本道数的是<b>库里</b>的 {@code provenance_id IS NULL}
     *     （它与成不成文无关）—— 一份从没成文过的报告在前一道上是 0、在这一道上可以非 0。</li>
     * </ol>
     * 🔴 <b>这一组</b>与<b>复核档位无关</b>：ADVISORY / OFF 档下 R10 不拦人，
     * 而出稿期的闸是产品自己的闸，不该跟着机构的内控配置一起松掉。
     * 机构可以把复核降到 ADVISORY，但没有哪一种配置应该允许交付一份
     * 印着 {@code {{building_area}}} 或「【缺值】total_price」的法定报告，
     * 也没有哪一种配置应该允许交付一份<b>印着一个答不出出处的数字</b>的法定报告
     * （《资产评估法》第 29 条的档案要求不是内控口径，机构无权配掉它）。
     *
     * <p><b>第二组：闸 C</b>（§11.9.2.4），<b>只有 ENFORCE 档拦</b>，判据只认冻结在报告上的
     * {@code review_mode_effective}，全部逻辑在 {@code QlzgReviewGateService} 里：
     * <ol>
     * <li>标红字段全部逐条确认过 —— R16 的<b>直接前置校验</b>，不必等规则跑完
     *     （{@code GATE_C_REDLINE}）；</li>
     * <li>规则跑完且<b>没炸</b>（{@code REVIEW_RUN_FAILED}）。🔴 这一道排在下一道<b>之前</b>：
     *     一次 FAILED 的运行可以只有 0 条 BLOCK（第 1 条就抛异常，剩下的从没跑过），
     *     于是「复核炸了」会被读成「复核通过」，HTTP 200、无异常；</li>
     * <li>未豁免的 BLOCK 清零（{@code GATE_C_BLOCKED}）。出路只有一条：
     *     复核工作台上<b>逐条</b>豁免（{@code QlzgReviewRunService#waiveBlock}）再定稿一次。</li>
     * </ol>
     * ⚠️ 第 ① 条是<b>本次</b>随 I5-d 一起降级的：它此前无条件跑。
     * §16 那张表把「无未确认标红、无未豁免 BLOCK」写成<b>同一道闸的两半</b>
     * （「是四道闸里唯一可降级的一道」），只降级 BLOCK 那半的话，
     * ADVISORY 档的机构照样定不了稿，而配置页上明明写着「不拦」——
     * 他会认为降级功能坏了，进而要求把整个复核关掉。
     *
     * <p>🔴 <b>三档都会落一行 {@code qlzg_review}</b>，且那批行在<b>抛异常之前就已提交</b>
     * （{@code QlzgReviewGateServiceImpl} 用 REQUIRES_NEW）：被拦下的那一次也要留下档案，
     * 否则黄条没有数据源、工作台列不出命中的规则，「逐条豁免 → 再定稿」这条出路就不存在
     * —— 与 {@code REVIEW_OFF_UNTRACED} 是同一种「一条没有出口的巷子」。
     * OFF 档落的是 {@code total_rules = 0} / {@code passed IS NULL} 的 SKIPPED 行，
     * 而它<b>先</b>断言有留痕（{@code REVIEW_OFF_UNTRACED}，即 {@code createReport}
     * 里那条 WARN 的兑现点）<b>再</b>落库：没有授权的那一次不该留下一行
     * 与有授权的<b>长得一样</b>的记录。
     *
     * <p>🔴 {@code gate_c_bypassed_run_id} 在<b>每一次</b>定稿都写，ENFORCE 档写 {@code null}：
     * 只在绕过时才写的话，一份「创建时 ADVISORY、后来改成 ENFORCE」的报告会留着
     * 一个陈旧的 run id，于是 {@code gate_c_bypassed = 0} 而 run id 非空 ——
     * 一行自相矛盾的档案，而两列<b>都不会报错</b>。
     *
     * <h4>🔴 定稿会写下一行 {@code qlzg_report_version}</h4>
     * §9.4 纪律 1：定稿之后要改，靠新建版本，不改原件。
     * 所以「版本」的冻结点是<b>定稿</b>而不是退回修订 ——
     * 退回修订那一刻要冻结的东西已经在定稿时冻结过了，
     * 在那一步再写一行只会得到一份与前一版逐字相同的快照。
     *
     * @param reqVO 报告编号 + 本版变更摘要（🔴 第 2 版及以后必填，第 1 版留空）
     * @return 刚写下的 {@code qlzg_report_version.id}
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         报告不存在 / 状态不是 DRAFT（{@code ILLEGAL_REPORT_TRANSITION}）/ 两组闸任一未过
     */
    Long finalizeReport(QlzgReportFinalizeReqVO reqVO);

    /**
     * 退回修订：{@code FINALIZED → DRAFT}，同时把 {@code version_no} 加一
     *
     * <p>🔴 这是 {@code REPORT_IMMUTABLE_AFTER_FINALIZED} 那句
     * 「要修订请新建版本」的<b>兑现点</b>。少了它，一份定稿报告就是死路：
     * 评估师发现一个错字，界面告诉他「不能改，请新建版本」，
     * 而「新建版本」这个动作在系统里不存在 —— 那正是 §15.3 纪律 5 点名的形状
     * （「可选模块最危险的失败模式不是功能不见了，是挂在它上面的控制也跟着不见了」）
     * 的反面：<b>提示还在，功能不在</b>。
     *
     * <p>🔴 退回修订<b>不</b>清 {@code finalized_at}，理由见
     * {@code QlzgReportMapper#markDraft}：那一列是「首次交付的时刻」，
     * 是 R28「定稿后补料」披露判定的基准。
     *
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         报告不存在 / 状态不是 FINALIZED（{@code ILLEGAL_REPORT_TRANSITION}）
     */
    void reopenForRevision(Long reportId);

    /**
     * 作废：任意非 {@code VOIDED} 状态 → {@code VOIDED}，🔴 终态且不可逆
     *
     * <p>🔴 理由必填，且落进 {@code qlzg_report.void_reason} 而不是只写一行日志：
     * §9.4 纪律 2 的原话是「因为『为什么作废』本身就是审计对象」，
     * 而 R04 的唯一性<b>查全库含 VOIDED</b> —— 作废号永久占用、不得复用，
     * 于是「这个号为什么被吃掉」这个问题只有这一列能回答（日志会轮转）。
     *
     * <p>🔴 <b>不物理删除</b>，也不逻辑删除：作废报告连同其全部溯源一起保留。
     * 与 {@code QlzgProjectServiceImpl#voidProject} 同一条纪律，
     * 连「第二次作废幂等拒绝而不是覆盖」也一致 ——
     * 覆盖会把 {@code voided_at} / {@code voided_by} 冲成新的，
     * 而《资产评估法》第二十六条要的责任落点就被改掉了，改动本身还不留痕迹。
     *
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         报告不存在 / 已经是 VOIDED（{@code ILLEGAL_REPORT_TRANSITION}）
     */
    void voidReport(QlzgReportVoidReqVO reqVO);

}
