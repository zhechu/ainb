package cn.enlev.ainb.module.qlzg.service.report;

/**
 * 成文 Service —— 方案 §9.3 第 ⑦ 步「成文」，也是 <b>M0 零 AI 档</b>的全部实现
 *
 * <h3>🔴 本接口里<b>一次 AI 调用都不许有</b>，而这不是「暂时没做」</h3>
 * §9.2 的三档里 M0 的卖点是 <b>¥0/份，且这个 0 是可证明的</b>：
 * D2 验收跑的是 {@code mode='M0' AND token_cost=0}，外加
 * {@code agent_usage_log} 里这个 {@code reportId} 的记录数为 0。
 * 所以本实现<b>不注入</b>任何 ai / agent 模块的东西 ——
 * 注入了就迟早有人用它，而用它的那一行代码会让 D2 的那句 SQL 静默查不出行。
 * <p>🔴 M0 的正文来自三处，没有第四处：
 * ① {@code qlzg_report_field}（评估师手填 / 话术库 / 测算 / 参数 / 资料抽取），
 * ② 品类 {@code param_schema} 的<b>标签</b>与单位，
 * ③ 模板版本冻结的 {@code field_mapping} 与 docx 底版。
 *
 * <h3>🔴 渲染底版一律取 {@code qlzg_report.template_version_id}，不取模板的当前版</h3>
 * 报告在创建那一刻就被钉在一版上（{@code QlzgReportDO} 类注释第一段）。
 * 取 {@code qlzg_template.current_version_id} 的话，模板一发新版，
 * <b>所有还没定稿的报告会在下一次成文时悄悄换一套版式</b> ——
 * 章节顺序变了、页眉变了，而报告号没变、库里也没有任何一行记录这件事。
 * 那个错误不报错：渲出来的仍然是一份合法的 Word。
 *
 * <h3>🔴 出稿期闸 B：扫的是<b>渲染产物</b>，不是模板</h3>
 * 模板那三道（{@code QlzgTemplateGateB}）在发布时已经跑过，
 * 而「模板闸 B 过了、报告仍留下未闭合占位符」是常事 ——
 * 这个标的没有那个字段值。两道都拦，缺一个的表现都是
 * 客户拿到的 Word 上印着 {@code {{building_area}}}。
 * <p>⚠️ 反向也成立：产物上<b>没有</b>残留，不等于报告是完整的 ——
 * poi-tl 默认的 {@code ClearHandler} 会把取不到值的键<b>清空</b>，
 * 而「留白不是残留」（{@code QlzgDocxRenderer} 类注释）。
 * 所以缺值在模型里被替换成看得见的 {@code 【缺值】key}，
 * 由 {@link QlzgReportComposeResult.Composed#missing()} 如实报回来。
 *
 * <h3>⚠️ 已知债务（归 I6）</h3>
 * 每成文一次就上传一份新 docx，被替换掉的那一份<b>不会被删</b>
 * （{@code FileApi} 没有删除方法），字节照占、照进
 * {@code infra_storage_snapshot.by_biz_type} 的 {@code QLZG_REPORT} 一栏。
 * 本实现把被替换的编号如实报回来（{@code replacedFileId}）并记一行 INFO，
 * 让 I6 的回收任务有据可查 —— 在那之前它是<b>无主的字节</b>，不是「不计费」。
 *
 * @author 走进新时代
 */
public interface QlzgReportComposeService {

    /**
     * 成文：读模板版本冻结的 docx → 组装渲染模型 → poi-tl 渲染 → 出稿期闸 B → 存成新文件
     *
     * <p>🔴 <b>不</b>改报告状态。定稿是 {@code QlzgReportService} 里那个唯一的迁移方法
     * 的活（I4-e），而闸 C 挂在那里。本方法只产出字节与两个计数列
     * （{@code word_file_id} / {@code placeholder_remaining}）。
     *
     * <p>🔴 顺带把四张依据表的 {@code report_id} 再回填一次：
     * 「先建报告、后做结果确定」是正常路径（{@code QlzgReportServiceImpl#bindEvidence}
     * 在建报告那一刻只 WARN 不抛），所以成文是它第二次、也是最后一次机会。
     * 少了这一句的表现是：测算做完了、报告也成文了，
     * 而 {@code qlzg_calculation.report_id} 仍是 NULL ——
     * 于是「这一份报告用了哪几次测算」查不出来，溯源链在第一节就断了。
     *
     * @param reportId 报告编号
     * @return 成文结果，含读取地址、缺值清单与残留计数
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException 报告不存在、
     *         报告已定稿或已作废、模板版本读不出字节、渲染失败
     *         （{@code REPORT_RENDER_FAILED}）时抛
     */
    QlzgReportComposeResult.Composed compose(Long reportId);

    /**
     * 取已成稿那份 docx 的读取地址
     *
     * <p>🔴 每调一次记一条下行计量行（{@code QLZG_REPORT} / {@code DOWNLOAD} / {@code OUT}），
     * 口径与 {@code QlzgMaterialServiceImpl#getReadUrl} 一致：
     * 在「点击那一刻」计量，而不是在成文那一刻 ——
     * 成文了但从来没人下载的报告，流量是 0。
     *
     * <p>🔴 与 {@link #compose} 分开是一个端点一件事：
     * 合成一个的话前端「再下载一次」就会重渲染一遍，
     * 而重渲染会换掉 {@code word_file_id}，让上一次下载的那份与库里那份不是同一个文件。
     *
     * @param reportId 报告编号
     * @return 读取地址与草稿标记
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException 报告不存在、
     *         还没成过文（{@code REPORT_WORD_FILE_MISSING}）、或字节读不出来时抛
     */
    QlzgReportComposeResult.WordFile getWordFileUrl(Long reportId);

}
