package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateVersionDO;

import java.util.List;

/**
 * 报告模板设计器 Service —— §11.17.2 … §11.17.8 的落地（I4-b）
 *
 * <h3>🔴 本接口<b>没有</b>任何改「已发布版本」的方法，这是 §11.17.5 的纪律 1</h3>
 * 「发布即冻结」：{@code qlzg_template_version} 的行<b>只增、不改、不删</b>。
 * 想改一版的内容，唯一的路是「改 docx → 重新解析 → 发布成<b>新的一版</b>」。
 * 接口里不出现 {@code updateVersion} 这个方法名，比在实现里加一句
 * 「已发布的版本不允许修改」的校验更强 —— 后者会被下一个赶工的人当成
 * 一个可以绕过的分支，而前者<b>没有分支可绕</b>。
 *
 * <h3>🔴 回滚<b>不是</b>把 {@code version_no} 改回去，是重新发布一版</h3>
 * {@link #rollback} 把历史版的内容复制成一个新的当前版，版本号<b>继续递增</b>。
 * 把版本号设回去会让「谁在什么时候把这个模板退回了哪一版」这件事
 * <b>不留痕迹</b>，而那正是审计对象（§11.17.5 纪律 ③）：
 * 一份报告的版式在某个时点变回了三个月前的样子，档案上却看不出来发生过。
 *
 * <h3>🔴 每一个方法都<b>先建立可见性</b>，再干活</h3>
 * {@code QlzgTemplateVersionMapper} 与 {@code QlzgTemplateMapper} 的方法都关了租户拦截
 * （平台公共模板是 {@code tenant_id = 0}，不关的话机构连自己在用的那两个预置模板都读不到），
 * 于是它们<b>不做任何可见性判定</b>。判定在本 Service：一律先
 * {@code templateMapper.selectVisibleById(当前租户, id)}，拿到行才继续。
 * 漏掉这一步的后果是「传一个别家机构的模板编号就能读到它的版式」，
 * 而模板里携带的正是 §11.17.10 说的「执业习惯与免责声明措辞」。
 *
 * <h3>🔴 刻意<b>不</b>做的事</h3>
 * <ul>
 * <li><b>不做网页版 Word</b>：§11.17.1 的产品判断是「Word 就是设计器」。
 *     所以本接口只有「上传 docx / 解析 / 绑字段 / 预览 / 发布」，
 *     没有任何「在浏览器里改一段文字」的方法。平台<b>不代改</b>评估师的 docx ——
 *     改 run 结构会重新分配加粗与倾斜，那是在动他排好的版式；</li>
 * <li><b>不做章节树的编辑</b>：章节树是<b>品类</b>的 {@code section_schema}，
 *     不是模板的属性。§11.17.3 第 ④ 条说的「章节树可拖拽但删 required 要拦」
 *     属于品类管理页（改它要发版，见 {@code QlzgCategoryService} 的类注释），
 *     在设计器里只<b>读</b>；</li>
 * <li><b>不做模板继承</b>：§11.17.10 负面清单。{@link #copyTemplate} 是<b>复制</b>，
 *     复制出来的那份与源模板<b>再无任何关系</b> —— 源模板改版不会让机构模板跟着变。</li>
 * </ul>
 *
 * @author 走进新时代
 */
public interface QlzgTemplateDesignService {

    /**
     * 建一个<b>草稿</b>模板行（还没有 docx，闸 B 状态是 {@code PENDING}）
     *
     * <p>🔴 建行的时候就要定 {@code reportType}，而不是等发布时再问：
     * 闸 B ②（反向）的<b>必填集按交付物类型分派</b> ——
     * 技术报告要 16 个必填字段，结果报告只要 6 个
     * （见 {@code QlzgTemplateGateB#checkReverse} 的注释）。
     * 类型晚定的话，评估师会在「必填字段没有位置」这条阻断项上
     * 白白补十个结果报告根本装不下的字段。
     *
     * @param templateName 模板名称
     * @param categoryCode 适用品类码，必须是当前租户<b>可见且启用</b>的品类
     * @param reportType   交付物类型，取值见 {@code QlzgReportTypeEnum}；
     *                     🔴 {@code CALC_SHEET} 会被拒（它不走 docx）
     * @param versionNo    给人看的版本号<b>文本</b>（例如「2026 修订版」），可空。
     *                     ⚠️ 与 {@code qlzg_template_version.version_no}（int，单调递增）
     *                     <b>不是一回事</b>
     * @return 新模板编号
     */
    Long createTemplate(String templateName, String categoryCode, String reportType,
                        String versionNo);

    /**
     * 改草稿的<b>非版式</b>属性：名称、版本号文本、支持的作业档位
     *
     * <p>🔴 改不了 {@code categoryCode} 与 {@code reportType}：
     * 两者都是闸 B 的<b>前提</b>（品类决定字段清单与必填集，类型决定必填集的分派），
     * 改了它们等于换了一份模板，而已经绑好的映射与已经跑过的闸 B 结果都还留在行上 ——
     * 那是一份「校验结论属于另一份模板」的行，而它看起来完全正常。
     * 要换品类就重新建一个。
     *
     * @param id           模板编号
     * @param templateName 新名称，空则不改
     * @param versionNo    新的版本号文本，空则不改
     * @param supportsMode 支持的作业档位（M0/M1/M2），{@code null} 则不改
     */
    void updateTemplate(Long id, String templateName, String versionNo, List<String> supportsMode);

    /**
     * 删一个<b>从来没发布过</b>的草稿
     *
     * <p>🔴 发布过就不许删（{@code TEMPLATE_DELETE_HAS_PUBLISHED_VERSION}）：
     * {@code qlzg_report.template_version_id} 指着版本行，而版本行指着模板行。
     * 逻辑删掉模板行之后，历史报告仍然能渲染（版本行还在），
     * 但「这份报告用的是哪个模板」在列表页变成空白，
     * 而 30 年后翻档案的人问的正是这一句。
     *
     * <p>🔴 删除<b>不</b>连带删 {@code infra_file} 里的字节：那是 I6 的
     * 引用计数与保留期的活（AGENTS.md 记着「删记录再删字节」那条顺序纪律）。
     * 这里只逻辑删模板行，字节留在存储里等清理任务按引用判断。
     */
    void deleteTemplate(Long id);

    /**
     * 取当前租户<b>可见</b>的一个模板（平台公共 + 自建）
     *
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException 不存在或不可见时抛
     *         {@code TEMPLATE_NOT_EXISTS}
     */
    QlzgTemplateDO getTemplate(Long id);

    /**
     * 模板列表
     *
     * @param categoryCode  按品类过滤，空则返回全部可见模板
     * @param onlyPublished 🔴 {@code true} 只返回已发布的。<b>成文时的选择器必须传 true</b>：
     *                      未发布的模板连闸 B 都没过，渲染出来会印着 {@code {{x}}}。
     *                      刻意做成参数而不是两个方法 —— {@code QlzgTemplateMapper}
     *                      那一侧<b>不</b>加这个过滤（它的注释写了理由），过滤在这里，看得见
     */
    List<QlzgTemplateDO> getTemplateList(String categoryCode, boolean onlyPublished);

    /**
     * 一个模板的<b>全部</b>版本，按版本号降序
     *
     * <p>🔴 不分页、不截断（30 年档案，见 {@code QlzgTemplateVersionMapper} 的类注释）
     */
    List<QlzgTemplateVersionDO> getVersionList(Long templateId);

    /**
     * 取<b>一个</b>版本行
     *
     * <p>🔴 与 {@link #getVersionList} 分开是因为两者返回的<b>字段集不同</b>：
     * 列表要轻（一个用了十年的模板有几十版，每版几 KB 的快照加起来是几 MB），
     * 而单版详情要给出这一版<b>冻结</b>的闸 B 明细 ——
     * 那是 2056 年翻档案的人回答「当年凭什么放行」的唯一依据（§11.17.8）。
     *
     * <p>🔴 可见性判在<b>模板行</b>上，不判在版本行上：
     * 版本行是模板的一部分，而「这一份模板当前租户看不看得见」只有模板行知道
     * （平台公共模板 {@code tenant_id = 0} 对每个机构都可见）。
     * 只查版本行的话，传一个别家机构的版本编号就能读到它冻结的映射与章节树 ——
     * 而那里面携带的正是 §11.17.10 说的「执业习惯与免责声明措辞」
     *
     * @param versionId 版本行编号
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException 版本不存在时抛
     *         {@code TEMPLATE_VERSION_NOT_EXISTS}；所属模板不可见时抛 {@code TEMPLATE_NOT_EXISTS}
     */
    QlzgTemplateVersionDO getVersion(Long versionId);

    /**
     * 读一个版本冻结的那份 docx 字节
     *
     * <p>成文（{@code QlzgReportComposeService}）要拿它当渲染底版。之所以挂在本接口上
     * 而不是让成文那边自己 {@code fileApi.getFileContentStream}，是因为这一段里
     * 压着三条<b>不会报错</b>的纪律，抄一遍就少一条：
     * <ol>
     *   <li>可见性先判在<b>模板行</b>上（见 {@link #getVersion}），再关租户拦截读字节 ——
     *       infra 的 {@code isFileVisible} 不认「平台行」，一份 {@code tenant_id = 0}
     *       的 docx 对每个机构都不可见，所以读字节必须 {@code TenantUtils.executeIgnore}；</li>
     *   <li>{@code getFileList} 对「不存在」与「跨租户不可见」<b>都只返回空列表、从不抛</b>，
     *       所以它不能当存在性检查用；</li>
     *   <li>S3 客户端返回的是<b>架在 HTTP 连接上</b>的流，不 try-with-resources
     *       就是把连接留在池子里。</li>
     * </ol>
     *
     * <p>🔴 返回的字节<b>只读</b>：渲染会就地重写这份文档的 run 结构
     * （同上，{@code TemplateResolver.resolveDocument} 的副作用），
     * 所以成文那边绝不能把渲染过的文档再序列化回<b>模板</b>的存储 ——
     * 存回去的话评估师下载下来的就不是他上传的那一份了。
     * 成文的产物是另存成一个新文件（{@code FileBizTypeEnum.QLZG_REPORT}），
     * 挂到 {@code qlzg_report.word_file_id} 上。
     *
     * @param versionId 版本行编号
     * @return docx 字节，非空
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException 版本不存在、
     *         所属模板不可见、该版本没有 docx（{@code TEMPLATE_NO_DOCX}）、
     *         或字节读不出来（{@code TEMPLATE_FILE_NOT_READABLE}）时抛
     */
    byte[] readVersionBytes(Long versionId);

    /**
     * 上传 docx 并解析 —— 设计器第 ②③ 步（自动识别 + 自动映射 + 闸 B ①②）
     *
     * <p>🔴 <b>上传的字节原样存</b>，解析<b>不改动</b>它：
     * {@code TemplateResolver.resolveDocument} 会就地重写 run 结构
     * （这是 poi-tl 合并跨 run 占位符的副作用），所以扫描用的那份文档
     * <b>绝不能</b>再序列化回存储 —— 存回去的话评估师下载下来的
     * 就不是他上传的那一份了，加粗与倾斜的位置会变，
     * 而他会认为平台弄坏了他的模板。
     *
     * <p>🔴 已有的映射<b>优先于</b>本次自动判定（{@code QlzgTemplateAutoMapper} 的
     * {@code existing} 参数）：评估师改了 Word 重新上传一次，
     * 四十条手工绑定不能因此全丢。
     *
     * @param templateId 模板编号
     * @param content    docx 字节
     * @param fileName   原始文件名（可空，空则按模板名派生）
     */
    QlzgTemplateDesignResult.Parse parseDocx(Long templateId, byte[] content, String fileName);

    /**
     * 保存映射面板上的编辑（绑定 / 撤销 / 确认 / 填未映射原因）
     *
     * <p>🔴 保存之后<b>重跑闸 B ①② 并返回完整结果</b>，理由见
     * {@link QlzgTemplateDesignResult.Parse} 的类注释。
     *
     * <p>🔴 每次调用都要<b>重新读一次 docx 并重新扫描</b>：闸 B ① 要按占位符逐条查，
     * 而占位符清单<b>只能</b>从字节里来。把扫描结果存进库的话，
     * 「库里那份清单」与「字节里那份」就成了同一个事实的两份拷贝 ——
     * 而它们漂开的时候<b>不报错</b>，表现是面板上有一个占位符，
     * 渲染出来却没有（或反过来）。
     *
     * @param templateId 模板编号
     * @param edits      本次要改的条目；<b>没出现在清单里的条目保持原样</b>
     */
    QlzgTemplateDesignResult.Parse saveMapping(Long templateId, List<MappingEdit> edits);

    /**
     * 只扫不写：把库里那一份 docx 重新扫一遍，返回<b>与解析同形</b>的结果
     *
     * <p>🔴 为什么必须有它：映射存在模板行上，而<b>占位符清单只能从字节里来</b>
     * （理由见 {@link #saveMapping}）。于是评估师<b>重新打开</b>设计器时手上只有
     * 一个 {@code field_mapping}，没有「这份 docx 里有哪些占位符」，面板只能是空的。
     * 而没有这个方法的版本在面板上写的是「面板是空的，因为还没有解析过这一份 docx」——
     * 那份模板其实<b>已经发布、二十二处占位符全绑好了</b>，文案与事实相反，
     * 评估师会以为自己丢了绑定。
     *
     * <p>🔴 不拿 {@link #saveMapping} 传空 {@code edits} 来代替，两条理由：
     * ① 那会在「打开页面」这个只读动作里写一次库；
     * ② 它走 {@code validateEditable}，对平台公共模板<b>直接拒</b> ——
     * 而平台模板的设计器恰恰是只读的、最需要这一份扫描结果。
     * 所以本方法只要求<b>可见</b>，不要求可编辑。
     *
     * <p>🔴 与解析一样只跑闸 B 的<b>①②</b>两道（静态），不跑 ③ 渲染预演：
     * 那一道要真渲一次、要往 {@code infra_file} 里写一份产物，
     * 不该由「打开页面」触发。
     *
     * @param templateId 模板编号
     */
    QlzgTemplateDesignResult.Parse scan(Long templateId);

    /**
     * 预览 —— §11.17.3 第 ③ 条：<b>必须真渲染，不是 HTML 模拟</b>
     *
     * <p>HTML 模拟出来的版式和 Word 差得很远（分页位置、表格断行、页眉页脚全不一样），
     * 评估师一眼就能看出来，<b>然后就不信这个工具了</b>。
     *
     * <p>🔴 这一步跑的是闸 B 的<b>第 ③ 道</b>（渲染预演），
     * 而它<b>不</b>写回模板行的 {@code placeholder_closure_status}：
     * 那一列记的是「<b>最近一次闸 B</b> 的结论」—— 解析写 ①②、发布写 ①②③，
     * 预演一次都不写。理由是预演的结论<b>每次渲染都可能不同</b>（样例数据是合成的），
     * 让它去覆盖那一列的话，评估师会看到状态在两次点击之间来回跳，
     * 而那一列是发布前唯一能被面板复述的依据。
     *
     * <p>🔴 渲染产物<b>会</b>存进 {@code infra_file}（否则前端拿不到字节）。
     * ⚠️ 预览件没有保留期策略，攒多了要靠 I6 的清理任务按 {@code biz_type} 回收 ——
     * 这条欠账记在 I6 的清单里，不在这里悄悄做一个「保留最近 N 份」。
     */
    QlzgTemplateDesignResult.Preview previewRender(Long templateId);

    /**
     * 取一份 docx 的下载地址：{@code versionId} 为空取<b>草稿</b>，非空取那一版<b>冻结的原件</b>
     *
     * <p>🔴 存在这个方法的唯一理由是设计器的主路径「下载下来在 Word 里改」：
     * 平台<b>不代改</b> docx，所以闸 B 那三类阻断项（渲染器认不出、语法符号用错、
     * 必填字段没位置）的处置动作全都是「去 Word 里改一处，再重新上传」。
     * 而 {@link Parse#fileUrl()} 只活在「刚解析完那一刻」的返回值里，
     * 直链还会过期 —— 没有这个方法，那三句处置建议就是<b>做不到的建议</b>。
     *
     * <p>🔴 可见性判在<b>模板行</b>上（与 {@link #getVersion} 同一条理由）：
     * 只查版本行的话，传一个别家机构的版本编号就能把那份冻结原件下载走。
     * 传了 {@code versionId} 但它不属于 {@code templateId} 时按
     * {@code TEMPLATE_VERSION_NOT_EXISTS} 处理 —— 那一对组合确实不存在，
     * 而说「不属于这个模板」等于承认另一个模板存在。
     *
     * <p>⚠️ 下载<b>不计量</b>：与预览件的处置一致，模板 docx 的下载计量是 I6 的欠账。
     *
     * @param templateId 模板编号，必填
     * @param versionId  版本行编号，可空 = 取草稿
     */
    QlzgTemplateDesignResult.Download downloadUrl(Long templateId, Long versionId);

    /**
     * 发布：闸 B 三道全跑 → 冻结一版 → 切成当前版
     *
     * <p>🔴🔴 <b>被校验的那一份字节就是被发布的那一份字节</b>：
     * 发布先从存储读回 {@code template.file_id} 的字节，重扫、重跑三道，
     * 再把<b>同一份字节</b>复制成一个新文件挂到版本行上。
     * 「上传时校验、发布时用另一份」这种形状会让闸 B 的结论与
     * 实际渲染用的模板<b>不是同一份东西</b>，而两处都不报错。
     *
     * <p>🔴 三处写必须在<b>一个事务</b>里：INSERT 版本行 →
     * {@code switchCurrent}（新版 {@code is_current=1}、旧版 {@code =0}，一条 SQL）→
     * UPDATE 模板行的 {@code current_version_id}。
     * 事务里还要<b>对一次账</b>（{@code current_version_id} 与
     * {@code selectCurrentIdByTemplateId} 必须指向同一行），
     * 不一致就抛 {@code TEMPLATE_CURRENT_VERSION_INCONSISTENT} 让整个事务回滚 ——
     * {@code QlzgReportServiceImpl#resolvePublishableVersion} 那里只是 WARN，
     * 它是<b>网</b>，这里才是<b>闸</b>。
     *
     * <p>🔴 D15 第 ⑥ 条：模板里出现 {@code {{@seal_image}}} / {@code {{@sign_image}}}
     * 这类预留到 I30 的签章位时，发布<b>不报错</b>，只记一条日志与非阻断明细
     * 「公章位已预留，签章功能在 I30」。<b>模板比功能活得久</b> ——
     * 模板不能因为某个可选模块没装就作废。
     *
     * @param templateId 模板编号
     * @param changeNote 本版改了什么。🔴 {@code version_no > 1} 时<b>必填</b>
     *                   （{@code TEMPLATE_CHANGE_NOTE_REQUIRED}）；第 1 版<b>不</b>要求 ——
     *                   逼评估师为它编一句，他会写「初始版本」，
     *                   而一句所有人都写同一句话的必填项等于没有这一项
     * @return 发布结果，含新版本编号
     */
    QlzgTemplateDesignResult.Published publish(Long templateId, String changeNote);

    /**
     * 回滚 = 把某个历史版<b>重新发布</b>为一个新的当前版
     *
     * <p>🔴 版本号<b>继续递增</b>，见接口类注释。
     *
     * <p>🔴 回滚<b>不</b>重跑闸 B：那一版当年发布时三道全过，
     * 而闸 B 的输入（字节 + 映射快照 + 章节树快照）在版本行上是<b>冻结</b>的。
     * 重跑一次的话，品类字段清单在这期间改过就会让一版<b>当年合法</b>的模板
     * 现在发不出去，而评估师只是想退回上一版 ——
     * 正确的处置是让他退回，然后在<b>新的</b>发布上重新校验。
     *
     * @param templateId       模板编号
     * @param targetVersionNo  要退回的那一版的版本号
     * @param changeNote       🔴 必填，且应当写明「回滚自第 N 版」：
     *                         回滚是一次<b>版式变更</b>，档案上要看得出它是回滚而不是新排
     * @return 发布结果，含新版本编号
     */
    QlzgTemplateDesignResult.Published rollback(Long templateId, Integer targetVersionNo,
                                                String changeNote);

    /**
     * 复制一个模板成为<b>本机构</b>的草稿 —— §11.17.4 的来源 ③
     *
     * <p>🔴 这条路径要做得<b>最顺</b>：大部分机构的真实需求是
     * 「在你们模板上改个抬头、改两段免责声明」，不是从零排 40 页。
     * 所以它接受<b>平台公共模板</b>作源（那是唯一不能编辑的一类行），
     * 复制出来的那份属于当前机构、可以改。
     *
     * <p>🔴 <b>复制，不继承</b>（§11.17.10 负面清单）：复制出来的行与源模板
     * <b>再无任何关系</b>，源模板改版不会让它跟着变。继承听起来很省，
     * 实际上会让机构的报告版式在我们不知情的时候改变 ——
     * 在 30 年档案的语境下这是事故。
     *
     * <p>🔴 docx 字节<b>复制成一个新文件</b>，不与源共享 {@code file_id}：
     * {@code infra_file} 的引用计数会阻止物理清理，
     * 而两份模板共用一个文件的话，「这一份的原件是哪个字节」就取决于谁先删。
     *
     * <p>🔴 复制出来的行是<b>草稿</b>（{@code is_published = false}、无版本行），
     * 映射与闸 B 明细一起带过来（省一次重新解析），
     * 但机构必须自己点一次发布 —— 那一次会重跑三道校验。
     *
     * @param sourceTemplateId 源模板编号（可以是平台公共模板）
     * @param newTemplateName  新模板名称
     * @return 新模板编号
     */
    Long copyTemplate(Long sourceTemplateId, String newTemplateName);

    /**
     * 为一个品类生成 §11.17.4 的那 <b>2 份</b>平台公共模板（技术报告 + 结果报告）
     *
     * <p>🔴 <b>幂等</b>：某个（品类, 交付物类型）下已经有平台公共模板时就跳过，
     * 不覆盖、不升版。理由与「增量脚本只能往前走」同源 ——
     * 已经有机构在用的那份字节被换掉的话，
     * 他们下一份报告的版式会在<b>没有任何人操作</b>的情况下变化。
     *
     * <p>🔴 生成的两份<b>直接发布</b>（不是草稿）：新机构在能自建模板之前
     * 只能用它们，而一份未发布的平台模板对谁都没用。
     *
     * <p>⚠️ 🔴 §17.4 要求「这两份必须由顾问审过版式」，而<b>这一步没有做</b>：
     * {@code QlzgPlatformTemplateFactory} 生成的是<b>最小可用</b>版式
     * （宋体正文 / 黑体标题 / 章节按 {@code section_schema} 排 / 页眉页脚带页码域），
     * 它能过平台自己的闸 B，但<b>不是</b>一份经过执业顾问审定的排版。
     * 顾问审过之后应当走 {@link #parseDocx} + {@link #publish} 升一版，
     * 而不是改工厂 —— 工厂的输出是「品类字段清单」的第三份拷贝，
     * 改它等于让三处再漂一次。
     *
     * @param categoryCode 品类码
     * @return 本次<b>新建</b>的模板编号；全部已存在时返回空列表
     */
    List<Long> generatePlatformPresets(String categoryCode);

    /**
     * 映射面板上的<b>一条</b>编辑
     *
     * <p>🔴 四个字段共同表达五种意图，靠<b>组合</b>而不是靠一个 {@code action} 枚举：
     * <ul>
     * <li>{@code fieldKey} 非空 → <b>绑定</b>（记成 {@code MANUAL}、{@code confirmed = true}）；</li>
     * <li>{@code fieldKey} 空 + {@code unmappedReason} 非空 → <b>解绑并填原因</b>
     *     （§11.17.3 第 ② 条：未映射不禁止发布，但必须写一句为什么）；</li>
     * <li>{@code fieldKey} 空 + 原因也空 → <b>解绑</b>（闸 B 随即报「未映射且没填原因」，阻断）；</li>
     * <li>只有 {@code confirmed = true} → <b>确认</b>一条 {@code AUTO_SIMILAR} 的推测绑定
     *     （🔴 这是唯一能解掉 {@code SIMILAR_NOT_CONFIRMED} 那条阻断项的动作）；</li>
     * <li>只有 {@code confirmed = false} → <b>撤销确认</b>（§11.17.3 第 ① 条的「可单条撤销」）。</li>
     * </ul>
     * 🔴 用枚举 {@code action} 的话，「绑定 + 同时确认」这类组合要么造出六个枚举值，
     * 要么在实现里再判一次字段 —— 而字段组合<b>本身就是</b>那五种意图，没有歧义可消。
     *
     * @param placeholder    占位符原文，<b>含花括号与语法符号</b>（{@code {{#case_table}}}）。
     *                       🔴 它是与 {@code QlzgPlaceholder#source()} 的连接键，
     *                       传名字（{@code case_table}）会一条都匹配不上，
     *                       而「保存成功、什么都没变」是这条最容易出的错
     * @param fieldKey       要绑到的键，空 = 解绑
     * @param unmappedReason 未映射的原因
     * @param confirmed      确认 / 撤销确认，{@code null} = 不动这个标记
     */
    record MappingEdit(String placeholder, String fieldKey, String unmappedReason,
                       Boolean confirmed) {
    }

}
