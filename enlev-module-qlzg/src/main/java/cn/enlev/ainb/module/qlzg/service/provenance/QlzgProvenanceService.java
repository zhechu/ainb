package cn.enlev.ainb.module.qlzg.service.provenance;

import cn.enlev.ainb.module.qlzg.dal.dataobject.provenance.QlzgProvenanceDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * 溯源 Service —— §11.8「八类溯源」的<b>唯一</b>写入口
 *
 * <h3>🔴🔴 写入口只有两个：{@link #create} 与 {@link #bindReport}</h3>
 * 这不是「MVP 先做两个」，而是 {@code PROVENANCE_IMMUTABLE} 的实现方式。
 * {@code BaseMapperX} 从 MP 继承了 {@code updateById} / {@code deleteById}，
 * <b>编译期拦不住</b>任何人在别处直接调 Mapper 改一行溯源；
 * 拦得住的是这一层：本接口<b>没有</b> update、<b>没有</b> delete，
 * 于是「改一条已经写下的证据」这件事在 Service 层<b>没有名字</b>。
 *
 * <p>🔴 唯一那个 UPDATE 是 {@link #bindReport}，而它只改 {@code report_id} 一列 ——
 * 归属不是证据内容。它是增量脚本 15 把 {@code report_id} 放开为可空时记下的<b>对价</b>。
 *
 * <p>🔴 由 {@code QlzgProvenanceWritePathGuardTest} 全仓钉住：
 * {@code service/} 与 {@code controller/} 下任何一处对 {@code QlzgProvenanceMapper}
 * 的 {@code update*} / {@code delete*} 调用都会让那条守卫变红。
 *
 * <h3>🔴 §11.8.1 那张表与本实现的<b>四处口径差异</b>（都是刻意的，理由逐条写在下面）</h3>
 * <table border="1">
 *   <tr><th>类型</th><th>V5 说 {@code source_id} 指向</th><th>本实现指向</th><th>为什么</th></tr>
 *   <tr><td>PARAM</td><td>{@code qlzg_param_snapshot}</td><td>{@code qlzg_param}</td>
 *       <td>见 {@link CreateCommand} 里 {@code sourceId} 的注释第一段：
 *           写溯源发生在快照行<b>存在之前</b>（{@code freezeOne} 的次序是「先写溯源、后写快照」，
 *           为的是让快照行能回填 {@code provenance_id}），那一刻拿不到快照 id；
 *           而 {@code QlzgProvenanceMapper#selectIdsBySource} 的注释也明写 PARAM 的回填
 *           <b>不走</b> {@code (source_type, source_id)} 这条路，
 *           走 {@code qlzg_param_snapshot.provenance_id}。两处一致。</td></tr>
 *   <tr><td>CALC</td><td>{@code qlzg_calc_result}</td><td>{@code qlzg_calculation}</td>
 *       <td>逐步溯源的 {@code step_order} 只存在于
 *           {@code qlzg_calculation.output_snapshot.steps[]}，
 *           而 {@code qlzg_calc_result} 是<b>综合</b>环节的行（一次结果确定对应多次测算），
 *           它没有步骤。🔴 综合那一层的溯源<b>另外</b>写，
 *           {@code source_id} 才是 {@code qlzg_calc_result.id}，
 *           落点是 {@code QlzgCalcResultDO#provenanceIds} 那一列（I3 就预留了、一直没人写）。
 *           两个粒度并存，不是二选一。</td></tr>
 *   <tr><td>TEMPLATE</td><td>{@code qlzg_template_version}</td>
 *       <td>{@code qlzg_template_version}（<b>与 V5 一致</b>，改的是 DO 的旧注释）</td>
 *       <td>版本行是不可变的（{@code TEMPLATE_VERSION_IMMUTABLE}），
 *           而 {@code qlzg_template} 是活的 —— 指向活表的话，
 *           定位符里那个 {@code v{version_no}} 与 {@code source_id} 指的那一行会对不上。
 *           {@code QlzgProvenanceDO#sourceId} 的注释原先写的是 {@code qlzg_template.id}，
 *           I6-a 已改正。</td></tr>
 *   <tr><td>MATERIAL</td><td>定位符 {@code p{页码}#s{段落序号}}，或 {@code p3@bbox(...)}</td>
 *       <td>定位符 {@code s{段落序号}}</td>
 *       <td>抽取层用 Tika 的 {@code BodyContentHandler}，它把<b>整篇文档拍平成一段文本</b>
 *           （{@code QlzgMaterialExtractServiceImpl#parse}），库里只有 {@code page_count}
 *           这个<b>总页数</b>，没有页与段的对应关系，也没有任何 bbox；
 *           而 docx 压根没有稳定的「页」这个概念（分页取决于打开它的那台机器的字体与纸型）。
 *           {@code QlzgTextParagraphs} 的类注释与
 *           {@code QlzgProvenanceSourceTypeEnum#MATERIAL} 的注释都已经认定了段落序号。
 *           🔴 要给出 {@code p{页}}，得换掉抽取层（按页解析 + 记每页的段偏移），
 *           那是 I8 资料抽取的活，不在 I6。</td></tr>
 * </table>
 *
 * <h3>🔴 MVP 期<b>没有写入方</b>的三类，以及为什么不去造一个</h3>
 * <ul>
 * <li>{@link QlzgProvenanceSourceTypeEnum#AI} —— M0 是<b>零 AI</b>成稿
 *     （{@code createReport} 把 {@code work_mode} 钉死在 M0，全模块 0 处 ChatModel 引用）。
 *     九步管线随 I9 落地，那一类的写入方在那里。</li>
 * <li>{@link QlzgProvenanceSourceTypeEnum#DEFAULT} —— §11.3.1 的原话是
 *     「绝不静默用 0 或默认值」，而 {@code QlzgParamLookup} 明确拒绝兜底、
 *     {@code PARAM_VALUE_REQUIRED} 的文案写的就是「系统不会给静默默认值，请人工录入」。
 *     🔴 所以「走了兜底默认值」这个<b>行为在本平台不存在</b>，
 *     为它写一个写入方等于先把行为造出来再给它留痕。</li>
 * <li>{@link QlzgProvenanceSourceTypeEnum#MATERIAL}（<b>字段级</b>）——
 *     {@code QlzgReportFieldSourceTypeEnum#EXTRACT} 的注释写的是「资料抽取（I8，M1）」，
 *     MVP 下报告字段没有 EXTRACT 来源，于是没有「这一格取自那份资料第 3 段」这件事。
 *     ⚠️ MATERIAL 类<b>本身</b>在 MVP 是有写入方的：查勘照片与产权证的段落级溯源
 *     随 I8 一起接，而 I6 先把 {@code s{段号}} 这个定位符口径与校验钉下来。</li>
 * </ul>
 * 🔴 所以 MVP 真正接线的四个写入方是 <b>CASE / CALC / MANUAL / TEMPLATE</b>，
 * 加上把 I3 就存在的 PARAM 写入方<b>迁到本接口</b>（原先它自己 {@code new} 一个 DO 直接
 * {@code insert}，绕过了全部校验）—— 一条写路径，一套校验。
 *
 * @author 走进新时代
 */
public interface QlzgProvenanceService {

    /**
     * 写一条溯源
     *
     * <p>🔴 <b>只增</b>。写错了不要来改它：<b>再加一行</b>，
     * 指向同一个 {@code fieldId}，在 {@code locator} 里写明这是对前一行的更正 ——
     * 两行都在才是诚实的档案（{@code QlzgProvenanceDO} 的类注释）。
     *
     * <p>🔴 本方法<b>自己不开事务</b>：它总是被调用方的事务包着
     * （{@code freezeOne} / {@code runCalculation} / {@code saveFieldValue} 都在事务里），
     * 而「业务写成功了、溯源没写上」必须是<b>不可能</b>的状态 ——
     * §11.8.3 要求每一个数值字段至少一条溯源行，
     * 定稿那道闸（{@code REPORT_NUMERIC_FIELD_UNTRACED}）数的就是它。
     * 挂 {@code REQUIRES_NEW} 的话，业务回滚而溯源留下，会攒出一批指向不存在的东西的行。
     *
     * @param command 写入指令，见 {@link CreateCommand}
     * @return 新行的编号，<b>非空</b>（调用方要把它写进
     *         {@code qlzg_report_field.provenance_id} / {@code qlzg_calculation.provenance_ids}）
     */
    Long create(CreateCommand command);

    /**
     * 把一批溯源挂到一份报告上 —— 本表<b>唯一</b>的 UPDATE，只改 {@code report_id} 一列
     *
     * <p>🔴 只改 {@code report_id IS NULL} 的行，所以它<b>永远不会</b>把
     * 已经属于报告 A 的溯源搬到报告 B。
     *
     * <p>🔴 返回<b>实际改动的行数</b>，而调用方<b>不要</b>因为「小于 {@code ids.size()}」就抛错：
     * 重新成文时会再调一次（{@code QlzgReportComposeServiceImpl#compose} 的
     * 「第二次、也是最后一次回填」），那一次差值非零是<b>正常</b>的 ——
     * 第一次已经把它们挂上了。
     * {@code QlzgReportServiceImpl#checkBound} 的处置是 WARN，本接口沿用同一口径。
     *
     * @param reportId 报告编号，必填
     * @param ids      溯源编号集合，空则不发 SQL（{@code IN ()} 是语法错误）
     * @return 实际更新的行数
     */
    int bindReport(Long reportId, Collection<Long> ids);

    /**
     * 一份报告的溯源清单 —— 溯源面板的列表视图（I6-b）
     *
     * <p>🔴 返回的 DO 里 {@code snapshotText} <b>恒为 {@code null}</b>，
     * 那是<b>投影</b>的结果不是数据的状态，见
     * {@code QlzgProvenanceMapper#selectListByReportId} 的注释。
     */
    List<QlzgProvenanceDO> getProvenanceListByReport(Long reportId);

    /**
     * 🔴 一格字段的溯源，<b>含原文快照</b> —— 溯源弹层（§11.8.3 / 验收 D8）的取数口
     *
     * <p>🔴 返回的是<b>两批的并集</b>，缺任何一批都会让弹层说谎：
     * <table border="1">
     * <tr><th>批</th><th>判据</th><th>哪几档走它</th></tr>
     * <tr><td>① 本格自己写的行</td><td>{@code qlzg_provenance.field_id = 本格}</td>
     *     <td>{@code MANUAL}（值一改就<b>再加一行</b>，所以「更正行」与它更正的那一行都在）、
     *     {@code MATERIAL}（一格的值可以同时有权证与查勘记录两份佐证）、
     *     {@code PHRASE}（写一行 TEMPLATE）</td></tr>
     * <tr><td>② 本格<b>引用</b>的那一行</td>
     *     <td>{@code qlzg_report_field.provenance_id} 指过去的那一行</td>
     *     <td>其余五档（{@code CALC} / {@code PARAM} / {@code EXTRACT} / {@code AI} / {@code DEFAULT}）——
     *     那几行是<b>别的阶段</b>写的，本模块只引用，所以它们的 {@code field_id} 恒为 NULL</td></tr>
     * </table>
     * 🔴 只查 ① 的后果是「报告上每一个由测算得来的数字，弹层都是空的」，
     * 而定稿那道覆盖率闸（{@code QlzgReportFieldMapper#countUntracedNumeric}）
     * 按 {@code provenance_id IS NULL} 判它<b>已溯源</b> —— 同一件事两个口径互相矛盾。
     * 🔴 合并的方向是<b>读</b>，不是把 {@code field_id} 回填到被引用的行上：
     * 一行可以被多格引用（「结果确定：加权平均」那一行同时是评估总值与定稿理由的出处），
     * 回填就是后写的覆盖先写的，而这张表没有版本列、覆盖<b>不可发现</b>。
     *
     * <p>⚠️ 一次测算里那几条 {@code CASE} 兄弟行<b>不</b>在并集里：它们不是本格引用的那一行，
     * 而「本格 → 它所属的那次测算 → 那一次测算的全部溯源」是<b>第三跳</b>，
     * 要它就得让本 Service 去读 {@code qlzg_calculation}。
     * 那几条走 {@link #getProvenanceListByReport}（按报告整表）或计算成果表的单元格批注
     * （{@code QlzgCalcSheetExporter}，它把 CASE 与 CALC 一起抄进批注）。
     *
     * <p>🔴 D8 的判据②「弹层里的内容 100% 来自 {@code qlzg_provenance}，
     * 没有一句是 LLM 生成的」由本方法<b>结构性</b>地保证：
     * 它返回的就是库里的行（②那一批也只多读 {@code qlzg_report_field} 的<b>一列</b>，
     * 一个证据列都不从别处拼），而本模块在 MVP 期 0 处 ChatModel 引用 ——
     * 想生成一句也没有地方生成。渲染那半在 I6-b，同样不许接模型。
     *
     * @return 按 {@code id} 升序（= 入库顺序），去重
     */
    List<QlzgProvenanceDO> getProvenanceListByField(Long fieldId);

    /**
     * 🔴 R31 的判定输入：这批已终选的案例里，哪些在<b>这份报告</b>上追得下去
     *
     * <p>判据与「为什么不 join {@code qlzg_case}」写在
     * {@code QlzgProvenanceMapper#selectTraceableCaseIds} 的注释里，一句话：
     * 手动录入案例<b>必填</b>佐证材料，直接读活表会让 R31 恒为真，
     * 而一条恒绿的 BLOCK 规则比没有规则更坏。
     *
     * @param caseIds  已终选的 {@code qlzg_case.id}
     * @param reportId 报告编号
     * @return 追得下去的那部分，去重升序
     */
    Set<Long> getTraceableCaseIds(Collection<Long> caseIds, Long reportId);

    /**
     * 取一行溯源（含原文快照），不存在时<b>抛</b> {@code PROVENANCE_NOT_EXISTS}
     *
     * <p>🔴 弹层按 {@code fieldId} 取（{@link #getProvenanceListByField}），
     * 本方法是给「从别处拿到一个溯源编号要点开看」那种入口用的，
     * 例如 {@code qlzg_param_snapshot.provenance_id}。
     */
    QlzgProvenanceDO validateProvenanceExists(Long id);

    /**
     * 写一条溯源的全部输入
     *
     * <h4>🔴 {@code sourceId} 指向哪张表，由 {@code sourceType} 决定</h4>
     * 这是一个<b>多态外键</b>，库里没有任何约束能保证它指对了表。逐类落点：
     * <table border="1">
     *   <tr><th>类型</th><th>{@code sourceId}</th><th>{@code locator}</th></tr>
     *   <tr><td>MATERIAL</td><td>{@code qlzg_material.id}</td>
     *       <td>{@code {文件名} s{段落序号}}，序号取自 {@code QlzgTextParagraphs#split}
     *           （第 1 段的序号是 1，不是 0）。
     *           🔴 带文件名是因为清单端点<b>刻意不 join</b> 资料表，
     *           光一个「s12」说不出是哪份文件；那是写下来那一刻拷的一份快照，不是查询期的 join。
     *           ⚠️ V5 §11.8.1 给的是 {@code p{页码}#s{段落序号}}，而 MVP 的抽取产物
     *           （{@code text_content}）是 Tika 出的<b>扁平文本</b>、页边界没有被保留，
     *           {@code page_count} 也只是一个总数 —— 所以 {@code p{页码}} 在 MVP <b>推不出来</b>，
     *           补页边界是 I8 的活。🔴 在补上之前<b>不要</b>把 D8 判据③当成已通过签掉</td></tr>
     *   <tr><td>CASE</td><td>{@code qlzg_case.id}</td>
     *       <td>{@code 终选记录 qlzg_case_match #{id}}，与
     *           {@code QlzgCalcSheetExporter#caseComment} 已经在批注里写的那一句<b>逐字一致</b> ——
     *           同一个事实在 Excel 批注与溯源面板上给出两种写法，
     *           质询现场会被当成两份不同的证据</td></tr>
     *   <tr><td>PARAM</td><td>{@code qlzg_param.id}（🔴 不是快照行，见类注释那张表）</td>
     *       <td>{@code QlzgParamLookup.Result#fallbackPath()} 原样，
     *           例如「按辖区回退：330106 → 330100 命中」。
     *           🔴 <b>不要在写溯源时重新拼一遍</b>：重拼的那一份会与真实查过的那几级不一致，
     *           而这一列的全部价值就在于它是<b>真实的</b></td></tr>
     *   <tr><td>CALC（逐步）</td><td>{@code qlzg_calculation.id}</td>
     *       <td>{@code {method_code} 第 {step_order} 步（{step.code}）}</td></tr>
     *   <tr><td>CALC（综合）</td><td>{@code qlzg_calc_result.id}</td>
     *       <td>{@code 结果确定：{combine_type}}</td></tr>
     *   <tr><td>AI</td><td>{@code qlzg_report_section.id}</td>
     *       <td>{@code {sectionCode}} ＋ {@code 模型ID@请求ID}（I9）</td></tr>
     *   <tr><td>DEFAULT</td><td>NULL</td><td>{@code 默认值来源：品类 Schema}（MVP 无写入方）</td></tr>
     *   <tr><td>MANUAL</td><td>{@code qlzg_report_field.id}，即<b>本格自己</b></td>
     *       <td>{@code 录入人 {userId} @ {时间}}，即 §11.8.1 那一格写的「录入人@时间」。
     *           🔴 那个<b>自指</b>是照规格写的，不是偷懒：档案导出（I31 的 {@code file_manifest}
     *           要「全部溯源快照」）按报告整表拉，那时手上没有字段行，
     *           {@code sourceId} 是唯一能答出「这条属于哪一格」的列。
     *           ⚠️ 存 userId 不存昵称：昵称可以改，而档案里的定位符不能跟着改 ——
     *           显示成昵称是弹层的活，它去查 {@code system_users}</td></tr>
     *   <tr><td>TEMPLATE</td><td>{@code qlzg_template_version.id}</td>
     *       <td>{@code {template_id}#v{version_no}§{章节码}}</td></tr>
     * </table>
     *
     * <h4>🔴 {@code snapshotText} 一律<b>必填</b>（§11.8.2）</h4>
     * 「指针会失效，快照不会」不是一句口号，它对应一个具体场景：
     * 案例来源网站三年后下线了，{@code origin_url} 打不开，
     * 而报告上那个单价仍要能自证出处 —— 靠的就是这一列里那段
     * 「成交价 1,200,000 元 / 建筑面积 128.60 ㎡ / 成交日期 2025-08-12 / 来源 …」。
     * 🔴 所以它是<b>写下来那一刻的原文</b>，不是渲染时再拼的：
     * 拼的那一份会跟着活表变，而活表正是要被它固定住的东西。
     *
     * <h4>🔴 {@code confidence} 只有 AI 类能带</h4>
     * 其余各类的依据是<b>确定的</b>（资料就是资料、参数就是参数）。
     * 给一份政府发布文件填 0.95 会渲染成「本依据置信度 95%」，
     * 那会让评估师以为所有依据都是估出来的。
     * AI 类则<b>必填</b>，且落在 0.0000 – 1.0000。
     */
    @Data
    @Builder
    class CreateCommand {

        /** 所属报告，可空 —— I3 阶段一张 {@code qlzg_report} 行都没有，见 DO 的类注释 */
        private Long reportId;

        /** 所属报告字段，可空 —— PARAM / CALC / CASE 三类在报告字段存在之前就写了 */
        private Long fieldId;

        /** 🔴 来源类型，必填。收<b>枚举</b>不收字符串：内部写入方拼错类型要在编译期就过不去 */
        private QlzgProvenanceSourceTypeEnum sourceType;

        /**
         * 来源记录编号，落点见类注释那张表
         *
         * <p>🔴 可空，但<b>只有 {@code DEFAULT} 一类</b>是真的没有来源记录
         * （它的事实源是品类的 {@code param_schema}，一个 JSON 列，没有行可指）。
         * {@code MANUAL} <b>要</b>填 —— 它自指 {@code qlzg_report_field.id}，
         * 那个自指是 §11.8.1 的表要求的；{@code AI} 填 {@code qlzg_report_section.id}（I9）。
         * 此处此前写的是「MANUAL / DEFAULT / AI 三类没有来源记录」，与规格和实现都对不上
         */
        private Long sourceId;

        /** 🔴 定位符，必填，落点见类注释那张表。超宽会被截断并 WARN */
        private String locator;

        /** 🔴 原文快照文本，必填，见类注释 */
        private String snapshotText;

        /** 原文快照文件（图片 / PDF 页截图），弱引用 {@code infra_file.id} */
        private Long snapshotFileId;

        /**
         * 快照时间，可空 —— 空则本方法取 {@code now()}
         *
         * <p>🔴 与 {@code create_time} <b>刻意分开</b>：那是入库时间，本列是
         * <b>原文被取下来</b>的时间。批量补写溯源时两者可以差几天。
         * 所以调用方手里有真实时间的话<b>要给</b>（{@code freezeOne} 给的是那一批共用的
         * {@code frozenAt}），给不出来才让这里兜。
         */
        private LocalDateTime snapshotAt;

        /** 案例直达链接。🔴 会失效，而它失效不影响本行的证据力 */
        private String originUrl;

        /** 数据源要求的署名文本，来自 {@code qlzg_case_source.attribution_required} */
        private String attribution;

        /**
         * 算式文本。🔴 CALC 类<b>必填</b>；TEMPLATE 类也<b>必填</b>，
         * 而它装的是<b>准则条款号</b>（§11.8.1 那张表把 {@code clause_ref} 放在这一格里）。
         *
         * <p>🔴 刻意<b>不</b>给 {@code qlzg_provenance} 加一个 {@code clause_ref} 列：
         * {@code qlzg_phrase.clause_ref} 已经有了（脚本 19），
         * 品类 {@code param_schema} 的条目也有了（{@code QlzgParamSchemaItem}），
         * 而本表是<b>只增不改</b>的档案表 —— 给它加一列只为装一个
         * 只有八分之一行会用的值，代价是每一行都多一个恒空的列。
         * V5 把它放进 {@code formula_text} 那一格，本实现照做。
         */
        private String formulaText;

        /** 置信度，🔴 只有 AI 类能带且必填，见类注释 */
        private BigDecimal confidence;

    }

}
