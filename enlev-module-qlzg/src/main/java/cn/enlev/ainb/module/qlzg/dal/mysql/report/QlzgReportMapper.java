package cn.enlev.ainb.module.qlzg.dal.mysql.report;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * 评估报告 Mapper
 *
 * <h3>🔴 本表 {@code tenant_id} 是 {@code NOT NULL DEFAULT 0}，走正常租户拦截</h3>
 * 与 {@code QlzgCalcResultMapper} 同一条口径：一份报告是某机构某位评估师的执业成果，
 * 没有「平台共享的报告」。
 *
 * <h3>🔴🔴 本 Mapper <b>没有</b>任何「改 {@code status}」的方法，这是刻意的</h3>
 * §9.4 纪律 3：<b>状态迁移的唯一入口是 Service 层的一个方法</b>，
 * 闸 C 就挂在那个方法里 ——「闸不能被绕过」是靠这个实现的，
 * 不是靠前端不显示按钮。
 *
 * <p>🔴 所以这里<b>连 {@code updateStatus(id, status)} 这种看起来无害的封装都不加</b>：
 * 加了就会被调用，而第一个调用它的人不会去跑闸 C
 * （它看起来只是「把状态改一下」）。
 * {@code BaseMapperX} 从 MP 继承了 {@code updateById}，编译期拦不住 ——
 * 拦住的是评审：本 Mapper 里出现一个能改 {@code status} 的方法，
 * 都应当被当成缺陷退回。
 *
 * <p>🔴 {@link #markFinalized} / {@link #markDraft} / {@link #markVoided}
 * 是<b>仅有</b>的三个例外，而它们例外得有同一条理由：
 * 每一条的 {@code WHERE} 里都<b>写死了源状态</b>
 * （{@code ='DRAFT'} / {@code ='FINALIZED'} / {@code <>'VOIDED'}），
 * 所以调用它们<b>不可能</b>产生一次非法迁移；而它们的返回值（实际改动行数）
 * 正好是「这次迁移有没有发生」的判据 —— 返回 0 意味着状态已经被别人改掉了，
 * 那是并发，Service 要报 {@code ILLEGAL_REPORT_TRANSITION}。
 * 🔴 少了那半句 {@code WHERE}，两个人同时点定稿会各自成功一次，
 * 而 {@code finalized_at} 会被写两次（第二次违反「只写一次」）。
 *
 * <p>🔴 三条加起来正好是 {@code QlzgReportStatusEnum#canTransitionTo}
 * 认的那三条边（{@code DRAFT→FINALIZED}、{@code FINALIZED→DRAFT}、
 * {@code 任意非 VOIDED→VOIDED}），<b>一条不多</b> ——
 * 那个枚举是迁移边的唯一权威，本 Mapper 是它的物理层兑现。
 * I30 加进来的四条边要在<b>两处同时</b>加，缺任何一处都会变成
 * 「枚举说能迁、库里迁不动」或反过来。
 *
 * <h3>🔴 本 Mapper <b>暂时</b>没有 {@code selectPage}，这不是漏写</h3>
 * 报告列表页的分页查询随 Controller 层（I4-d）一起加，
 * 那时才有 {@code QlzgReportPageReqVO} 这个入参类型。
 * 现在加一个「先按现有字段猜一版」的分页方法，等页面真做出来时
 * 筛选项十有八九对不上，而改它的成本与重写一样 —— 因为那时候<b>已经有调用方了</b>。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgReportMapper extends BaseMapperX<QlzgReportDO> {

    /**
     * 按报告编号取当前机构的那一行
     *
     * <p>🔴 唯一性由 {@code uk_tenant_report_no(tenant_id, report_no)} 兜底，
     * 所以最多命中一行。租户拦截器会自动补 {@code tenant_id = 当前租户}，
     * 与那条唯一键的前缀正好一致 —— 这里<b>不需要</b>显式传 {@code tenantId}。
     *
     * <p>🔴 供 R04（报告编号唯一性查全库、<b>含 VOIDED</b>）用：
     * 本方法刻意<b>不过滤 {@code status}</b>。
     * 作废报告的编号<b>永久占用</b>，理由与 {@code uk_tenant_project_no} 相同 ——
     * 复用会让「两份不同的报告在档案里叫同一个号」，
     * 而 R04 是唯一能抓住它的规则。
     *
     * <p>⚠️ 逻辑删除的行（{@code deleted = 1}）<b>仍然占着这个编号</b>
     * （唯一键不含 {@code deleted}），而 {@code @TableLogic} 会让本方法查不到它们。
     * 所以本方法<b>不是</b>「这个号能不能用」的判据，只是「这个号有没有活着的报告」。
     * 🔴 真正的判据是发号器不重发 + 唯一键硬失败：
     * 撞上一条已删除的行时，插入会抛 {@code DuplicateKeyException}，
     * Service 要把它翻译成 {@code REPORT_NO_DUPLICATE} 而不是让它冒成「系统异常」。
     */
    default QlzgReportDO selectByReportNo(String reportNo) {
        return selectOne(QlzgReportDO::getReportNo, reportNo);
    }

    /**
     * 同一个报告编号在本机构命中几行 —— 供 R04 的 {@code report.reportNoDuplicateCount}
     *
     * <p>🔴 返回<b>计数</b>而不是那一行，是 R04 的 expr（{@code reportNoDuplicateCount <= 1}）
     * 直接要的东西。用 {@link #selectByReportNo} 凑计数是错的：MP 的 {@code selectOne}
     * 命中两行时抛 {@code TooManyResultsException}，于是「编号真的重了」这一次
     * 会被报成系统异常，而 R04 唯一存在的意义就是把这一件事说成人话。
     *
     * <p>🔴 与 {@link #selectByReportNo} 逐字同一条口径：<b>不过滤 {@code status}</b>、
     * <b>不含</b>已逻辑删除的行。所以正常情况下它恒返回 {@code 1}（自己这一行），
     * 返回 {@code 0} 意味着传进来的编号还没有报告在用（新建预览路径），
     * 返回 {@code >= 2} 意味着唯一键被绕过过 —— 那只会发生在
     * 「脚本直接改库」或「唯一键在某个环境上没建起来」两种情况，
     * 两种都是要被人看见的事故，不是要兜底的分支。
     *
     * @param reportNo 报告编号；{@code null} 或空白返回 {@code 0}
     *                 （R04 另有 {@code report.reportNoMatchesPattern} 管「编号本身长得对不对」，
     *                 这里不重复判）
     */
    default long countByReportNo(String reportNo) {
        if (reportNo == null || reportNo.isBlank()) {
            return 0L;
        }
        Long count = selectCount(QlzgReportDO::getReportNo, reportNo);
        return count == null ? 0L : count;
    }

    /**
     * 一个项目下的全部报告，按 {@code id} 升序
     *
     * <p>🔴 走 {@code idx_project}。返回<b>列表</b>：一个项目可以有多个标的、
     * 每个标的出技术报告 + 结果报告两份 Word，所以「一个项目一份报告」是错的。
     */
    default List<QlzgReportDO> selectListByProjectId(Long projectId) {
        if (projectId == null) {
            return Collections.emptyList();
        }
        return selectList(new LambdaQueryWrapperX<QlzgReportDO>()
                .eq(QlzgReportDO::getProjectId, projectId)
                .orderByAsc(QlzgReportDO::getId));
    }

    /**
     * 🔴 反查「这一版模板被哪些报告用了」—— 模板要删要改之前<b>必须</b>先跑这条
     *
     * <p>🔴 走 {@code idx_template_version}，那个索引就是为本方法建的。
     * 返回非空 = 这一版<b>不能删</b>（版本行只增不改不删，
     * 而报告要靠它在 15 / 30 年后复现版式）。
     *
     * <p>🔴 <b>含 {@code VOIDED}</b> 的报告，也<b>含</b>草稿：
     * 作废报告仍然是档案（§9.4 纪律 2，「为什么作废」本身就是审计对象），
     * 草稿明天就可能定稿。所以本方法<b>不过滤 {@code status}</b>。
     *
     * <p>🔴 参数是 {@code templateVersionId} 而<b>不是</b> {@code templateId} ——
     * 拿 {@code templateId} 查会漏掉「这个模板的历史版本」，
     * 而那恰恰是唯一不能删的部分（当前版本还可以发新版顶掉，历史版本没有替代品）。
     *
     * @return 只取 {@code id} 与 {@code report_no} 两列：调用方只需要「有几份、叫什么号」
     *         来拼报错信息，整行取回来会连带 {@code ext_json}。
     */
    default List<QlzgReportDO> selectListByTemplateVersionId(Long templateVersionId) {
        if (templateVersionId == null) {
            return Collections.emptyList();
        }
        // 🔴 逐句调用而【不】链式赋值：链式返回的静态类型是 LambdaQueryWrapper（Children），
        //    赋不回 LambdaQueryWrapperX，后面的 select(...) 就没地方挂了
        LambdaQueryWrapperX<QlzgReportDO> wrapper = new LambdaQueryWrapperX<>();
        wrapper.eq(QlzgReportDO::getTemplateVersionId, templateVersionId)
                .orderByAsc(QlzgReportDO::getId);
        wrapper.select(QlzgReportDO::getId, QlzgReportDO::getReportNo);
        return selectList(wrapper);
    }

    /**
     * 🔴 {@code DRAFT → FINALIZED} 的唯一写入口，见类注释
     *
     * <p>🔴 一条 SQL 同时做两件事，而这两件事的判据<b>不同</b>：
     * <ul>
     * <li><b>迁移</b>：{@code WHERE status = 'DRAFT'}。返回 0 意味着已经不是草稿
     *     （并发定稿，或已经作废），调用方抛 {@code ILLEGAL_REPORT_TRANSITION}；</li>
     * <li><b>时间戳</b>：{@code finalized_at = COALESCE(finalized_at, ?)} ——
     *     只写一次、永不更新。</li>
     * </ul>
     *
     * <p>🔴🔴 {@code COALESCE} 而不是 {@code WHERE finalized_at IS NULL}，这个差别是实的：
     * 状态机<b>允许</b> {@code FINALIZED → DRAFT}（退回修订），所以「第二次定稿」是正常路径。
     * 把 {@code IS NULL} 写进 WHERE 的话，第二次定稿会<b>改动 0 行</b> →
     * 调用方按上面那条判据抛「非法迁移」→ 一份退回修订的报告<b>再也定不了稿</b>，
     * 而报错指着状态机、不指着这一列。
     * 用 {@code COALESCE} 则第二次定稿照样成功，而 {@code finalized_at}
     * <b>保持首次的值</b> —— 这正是 §11.1.1「定稿后补料」披露判定要的：
     * 「报告已经交出去了、资料还在动」这个执业风险从第一次交出去就开始了，
     * 用最近一次会把「第一版交出后、第二版前补的资料」漏掉。
     *
     * <p>🔴 修订产生的新版本时间戳在 {@code qlzg_report_version.create_time} 里，
     * 不在本列。
     *
     * @param reportId    报告编号，必填
     * @param finalizedAt 定稿时刻，由 Service 传（不用 {@code NOW()}：
     *                    同一次出稿事务里还要写 {@code qlzg_report_version}，
     *                    两处时间要一致，而两条语句各自的 {@code NOW()} 会差几毫秒）
     * @return 实际改动行数
     */
    default int markFinalized(Long reportId, LocalDateTime finalizedAt) {
        if (reportId == null || finalizedAt == null) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgReportDO>()
                .set(QlzgReportDO::getStatus, QlzgReportStatusEnum.FINALIZED.getStatus())
                .setSql("finalized_at = COALESCE(finalized_at, {0})", finalizedAt)
                .eq(QlzgReportDO::getId, reportId)
                .eq(QlzgReportDO::getStatus, QlzgReportStatusEnum.DRAFT.getStatus()));
    }

    /**
     * 回填「一次成文对渲染产物的五种测量」—— R10 的两个判据 + 定稿的缺值闸 + R55 的两个判据
     *
     * <p>🔴 由闸 B（出稿期）算完之后写，<b>不接受前端提交</b>。
     * 让调用方自己填这几列，等于让他自己决定闸 B、R10、缺值闸与 R55 拦不拦。
     *
     * <p>🔴 五列<b>必须一次 UPDATE 写完</b>，不是五次单列更新：
     * 它们是同一次成文对<b>同一份渲染产物</b>的五种测量
     * （{@code remaining} 走 poi-tl 语法、{@code scanHits} 走字面量配对、
     * {@code valueMissing} 走渲染模型自己记下的缺值清单、
     * {@code emptyPlaceholderCount} 与 {@code markMissingCount} 走渲染后 docx 的纸上文本，
     * 前两者的差别见 {@link QlzgReportDO#getPlaceholderScanHits()} 的注释，
     * 第三者与前两者<b>互不相交</b>的理由见 {@link QlzgReportDO#getValueMissingCount()} 的注释，
     * 后两者与前三者<b>采样面不同</b>的理由分别见
     * {@link QlzgReportDO#getEmptyPlaceholderCount()} 与
     * {@link QlzgReportDO#getMarkMissingCount()} 的注释）。
     * 拆成多次会留下一个窗口：{@code remaining} 已是这一次的 0、
     * {@code scanHits} 还是<b>上一次成文</b>的值。
     * 而 R10 的 expr 是两者的<b>与</b>，于是那一次复核会拿新旧两次成文的结果混合判定 ——
     * 更糟的是它<b>看上去完全合理</b>：两个数都在，都是 0 附近的小整数，
     * 谁也不会想到它们来自不同的文件。
     * 缺值那一维同理：它比的是「这一份 Word 上有没有印着【缺值】」，
     * 而 {@code compose_stale} 只保证「字段值没在成文之后被改过」，两者不是一回事。
     * R55 那两维更甚：它数的是<b>纸上</b>的东西，而纸上印的是什么只有那一份 docx 知道，
     * 混着上一份的数就等于拿别人的报告判这一份的定稿闸。
     *
     * <p>⚠️ 与相邻那几个 {@code updateXxx} 一样是<b>列级</b>更新，不整行 {@code updateById}：
     * {@code qlzg_report.ext_json} 挂着 {@code JacksonTypeHandler}，
     * 整行写回要把读出来的那一整份原样送回去，多一处「读到的与写回的不是同一份」的机会。
     *
     * <p>📌 原名 {@code updatePlaceholderCounts}，脚本 23 加了第三维之后改名：
     * 「缺值」<b>不是</b>占位符（它刻意不带花括号，正是为了不与占位符混成一个数），
     * 留着旧名会让下一个人以为这一列也被 R10 数着，而 R10 的 expr 里并没有它。
     * 🔴 脚本 43 又加了第四、第五维，名字<b>刻意没有</b>再改：它已经不含「placeholder」这个词了，
     * 而 {@code ComposeCounts} 恰好就是「一次成文测出来的几个数」，第五十维也装得下。
     */
    default int updateComposeCounts(Long reportId, int remaining, int scanHits, int valueMissing,
                                    int emptyPlaceholderCount, int markMissingCount) {
        if (reportId == null) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgReportDO>()
                .set(QlzgReportDO::getPlaceholderRemaining, remaining)
                .set(QlzgReportDO::getPlaceholderScanHits, scanHits)
                .set(QlzgReportDO::getValueMissingCount, valueMissing)
                .set(QlzgReportDO::getEmptyPlaceholderCount, emptyPlaceholderCount)
                .set(QlzgReportDO::getMarkMissingCount, markMissingCount)
                .eq(QlzgReportDO::getId, reportId));
    }

    /**
     * 回填成稿的 docx 文件编号
     *
     * <p>🔴 与 {@link #updateComposeCounts} 一样只更新一列，<b>不</b>整行
     * {@code updateById}：{@code qlzg_report.ext_json} 挂着 {@code JacksonTypeHandler}，
     * 整行写回要把读出来的那一整份原样送回去，多一处「读到的与写回的不是同一份」的机会。
     *
     * <p>🔴 由成文（{@code QlzgReportComposeServiceImpl}）写，<b>不接受前端提交</b>：
     * 客户端能指定这一列，就能让一份报告指向任意一个 {@code infra_file} 编号 ——
     * 包括别家机构的那一份，而定稿之后交付的就是它
     */
    default int updateWordFileId(Long reportId, Long wordFileId) {
        if (reportId == null) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgReportDO>()
                .set(QlzgReportDO::getWordFileId, wordFileId)
                .eq(QlzgReportDO::getId, reportId));
    }

    /**
     * 🔴 退回修订：{@code FINALIZED → DRAFT}，同时把 {@code version_no} 加一
     *
     * <p>🔴 与 {@link #markFinalized} 是一对，两条的 {@code WHERE} 都写死了源状态，
     * 所以调用它们<b>不可能</b>产生一次非法迁移；返回 0 一律意味着
     * 「有人抢先改了状态」，Service 报 {@code ILLEGAL_REPORT_TRANSITION}。
     *
     * <p>🔴 {@code version_no} 在<b>这里</b>加一，不在定稿那一步：
     * 定稿写下的 {@code qlzg_report_version} 行用的是<b>当时的</b> {@code version_no}，
     * 两处必须对得上（{@code uk_report_version(report_id, version_no)}）。
     * 于是这一列的含义是「正在做 / 最后交付的是第几版」：
     * 创建后是 1（在做 v1）、定稿后仍是 1（v1 已交付）、
     * 退回修订后是 2（在做 v2，v1 已冻结）、再定稿后是 2。
     *
     * <p>🔴 <b>不</b>清 {@code current_version_id}：退回修订期间它继续指着
     * <b>上一次交付</b>的那一版，那正是评估师要对照着改的东西。
     * 清成 {@code null} 的话，「我刚才定稿的是哪一版」在界面上就没了落点。
     *
     * <p>🔴 也<b>不</b>清 {@code finalized_at}：那一列的语义是「首次交付的时刻」，
     * 是 R28「定稿后补料」披露判定的基准。清了之后第二次定稿会写上一个新时刻，
     * 而「第一版交出后、第二版前补的资料」这批最需要披露的东西就漏掉了。
     */
    default int markDraft(Long reportId) {
        if (reportId == null) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgReportDO>()
                .set(QlzgReportDO::getStatus, QlzgReportStatusEnum.DRAFT.getStatus())
                .setSql("version_no = version_no + 1")
                .eq(QlzgReportDO::getId, reportId)
                .eq(QlzgReportDO::getStatus, QlzgReportStatusEnum.FINALIZED.getStatus()));
    }

    /**
     * 🔴 作废：任意非 {@code VOIDED} 状态 → {@code VOIDED}，四列一次写完
     *
     * <p>🔴 {@code WHERE status <> 'VOIDED'} 而不是 {@code status = 某个值}：
     * §9.4 的状态机图写的是「<b>任意</b>状态 ──► VOIDED」，
     * 逐个源状态写一条 SQL 的话，I30 加进来的那四个状态会漏在外面 ——
     * 而漏掉的表现是「一份已签发的报告作废不了」，报错还指着状态机。
     *
     * <p>🔴 返回 0 意味着<b>已经作废过了</b>（并发，或前端重复提交）。
     * 此时 Service 报 {@code ILLEGAL_REPORT_TRANSITION} 而<b>不是</b>静默成功：
     * 第二次作废会把 {@code voided_at} / {@code voided_by} 冲成新的，
     * 于是「谁在什么时候决定不出这份报告」这个法第 26 条的责任落点被改掉了，
     * 而改动本身不留痕迹（{@code updater} 只说「有人改过」，说不出改的是哪一列）。
     * 与 {@code QlzgProjectServiceImpl#voidProject} 的幂等拒绝是同一条纪律。
     *
     * <p>🔴 三列（{@code void_reason} / {@code voided_at} / {@code voided_by}）
     * 要么全空要么全有：本方法是它们<b>唯一</b>的写入点。
     *
     * @param voidedAt 服务端当前时刻，<b>不接受前端传入</b>。这里可以用 {@code now()}：
     *                 D5「同输入两次跑结果 bit 级一致」约束的是<b>测算路径</b>上的时间
     *                 （那些必须从 {@code base_date} 取），作废时刻不是测算输入
     * @param voidedBy 操作人 {@code user_id}，由 Service 从登录上下文取
     */
    default int markVoided(Long reportId, String voidReason, LocalDateTime voidedAt, Long voidedBy) {
        if (reportId == null || voidedAt == null) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgReportDO>()
                .set(QlzgReportDO::getStatus, QlzgReportStatusEnum.VOIDED.getStatus())
                .set(QlzgReportDO::getVoidReason, voidReason)
                .set(QlzgReportDO::getVoidedAt, voidedAt)
                .set(QlzgReportDO::getVoidedBy, voidedBy)
                .eq(QlzgReportDO::getId, reportId)
                .ne(QlzgReportDO::getStatus, QlzgReportStatusEnum.VOIDED.getStatus()));
    }

    /**
     * 回填 {@code current_version_id} —— 定稿时指向刚写下的那一版快照
     *
     * <p>🔴 与 {@link #markFinalized} 分成两条语句而不是一条：
     * {@code markFinalized} 是一次 <b>CAS</b>，它的返回值只回答一个问题
     * ——「这次迁移发生了吗」。把 {@code current_version_id} 折进去的话，
     * 那一次 CAS 失败（返回 0）就会连带<b>静默跳过</b>版本指针的写入，
     * 而两者的正确处置是不同的（前者要抛非法迁移，后者根本不该发生）。
     * 🔴 两条都在 Service 的同一个事务里，要么都成要么都回滚，
     * 所以 CAS 失败时上面刚插的版本行会跟着回滚，不留孤儿。
     */
    default int updateCurrentVersionId(Long reportId, Long versionId) {
        if (reportId == null || versionId == null) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgReportDO>()
                .set(QlzgReportDO::getCurrentVersionId, versionId)
                .eq(QlzgReportDO::getId, reportId));
    }

    /**
     * 回填「成文之后字段值又改过」，见 {@code QlzgReportDO#composeStale}
     *
     * <p>🔴 置 1 的只有 {@code QlzgReportFieldServiceImpl#markComposeStale} 一处，
     * 由 {@code insertField}（新建一律算改值）与 {@code updateField}（仅当
     * {@code valueChanged} 为真）调用；{@code insertPhrase} 走的是
     * {@code saveFieldValue}，所以它<b>不需要</b>自己置一次。
     * 置 0 的只有一个（成文成功）。{@code confirmField} <b>不</b>置 1 ——
     * 采纳一个标红不改值，渲染出来的是同一个字。
     *
     * <p>🔴 <b>不接受前端提交</b>：客户端能把这一列写回 0，
     * 就能拿一份陈旧的 docx 过定稿那道闸，而那道闸的存在理由
     * 正是「交付物必须与事实源一致」
     */
    default int updateComposeStale(Long reportId, boolean stale) {
        if (reportId == null) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgReportDO>()
                .set(QlzgReportDO::getComposeStale, stale)
                .eq(QlzgReportDO::getId, reportId));
    }

    /**
     * 🔴 一个标的下<b>已定稿</b>的报告编号，供「这个标的出过报告了吗」用
     *
     * <p>🔴 与 {@link #selectListByProjectId} 刻意分开：那个是项目视角的全部报告
     * （含草稿与作废），这个是标的视角的<b>已交付</b>报告。
     * 合并成一个带 {@code status} 参数的方法的话，
     * 「传 {@code null} 表示不过滤」与「传 {@code null} 表示查草稿」会被下一个人搞混。
     */
    default List<Long> selectFinalizedIdsBySubjectIds(Collection<Long> subjectIds) {
        if (subjectIds == null || subjectIds.isEmpty()) {
            return Collections.emptyList();
        }
        // 🔴 同 selectListByTemplateVersionId：orderByAsc 没有被 LambdaQueryWrapperX 重写，
        //    链式赋值会退成父类型，所以写成独立语句
        LambdaQueryWrapperX<QlzgReportDO> wrapper = new LambdaQueryWrapperX<>();
        wrapper.in(QlzgReportDO::getSubjectId, subjectIds)
                .eq(QlzgReportDO::getStatus, QlzgReportStatusEnum.FINALIZED.getStatus());
        wrapper.orderByAsc(QlzgReportDO::getId);
        wrapper.select(QlzgReportDO::getId);
        return selectList(wrapper).stream().map(QlzgReportDO::getId).toList();
    }

    /**
     * 🔴 一个标的下<b>已经成文过</b>的报告编号（{@code status != DRAFT}，含 {@code VOIDED}）
     *
     * <p>与 {@link #selectFinalizedIdsBySubjectIds} 的差别就是判据的松紧，
     * 而两者<b>刻意并存</b>：那个问「这个标的交付过吗」，这个问
     * 「这个标的的纸<b>出去过</b>吗」。用错方向的表现是具体的 ——
     * 拿 FINALIZED 判「因素明细还能不能改」的话，一份已作废的报告
     * 引用的那批明细会被放开，而作废的报告<b>也是发出去过的纸</b>，
     * 改了它引用的数据等于让档案里的因素表与当时算的那一批不再相等。
     *
     * <p>🔴 判据 {@code status != DRAFT} 与 {@code QlzgFileRetentionChecker} 同源，
     * 那是本仓「不可逆动作」的统一口径（保留期锁也是这么判的）。
     *
     * @param subjectId 标的编号，<b>必填</b>
     * @return 报告编号，按 id 升序；没有则返回空列表（🔴 不是 {@code null}）
     */
    default List<Long> selectComposedIdsBySubjectId(Long subjectId) {
        if (subjectId == null) {
            return Collections.emptyList();
        }
        // 🔴 同 selectFinalizedIdsBySubjectIds：select / orderByAsc 没有被
        //    LambdaQueryWrapperX 重写，链式赋值会退成父类型，所以写成独立语句
        LambdaQueryWrapperX<QlzgReportDO> wrapper = new LambdaQueryWrapperX<>();
        wrapper.eq(QlzgReportDO::getSubjectId, subjectId)
                .ne(QlzgReportDO::getStatus, QlzgReportStatusEnum.DRAFT.getStatus());
        wrapper.orderByAsc(QlzgReportDO::getId);
        wrapper.select(QlzgReportDO::getId);
        return selectList(wrapper).stream().map(QlzgReportDO::getId).toList();
    }

    /**
     * 🔴 报告级档位变更后，<b>一次</b>重写那四列快照
     *
     * <p>四列是 {@code review_mode}（本级配置）、{@code review_mode_effective}（解析结果）、
     * {@code gate_c_bypassed}（派生）、{@code review_waiver_id}（授权它的留痕行）。
     * 🔴 必须一条 SQL 写完：分成几条的话，中间任何一次失败都会留下
     * 「档位是 OFF、{@code gate_c_bypassed} 还是 0」这种自相矛盾的行，
     * 而定稿时闸 C 读的是 {@code review_mode_effective}、
     * 报表读的是 {@code gate_c_bypassed} —— 两处各说各话，<b>都不报错</b>。
     *
     * <p>🔴 {@code WHERE status = 'DRAFT'} 是 CAS，与
     * {@code REVIEW_MODE_REPORT_NOT_DRAFT} 是同一条纪律的物理层兑现：
     * 报告级变更是<b>唯一</b>会重算 {@code review_mode_effective} 的路径，
     * 放开到 {@code FINALIZED} 的话，一份已交出去的报告的档位会被改掉，
     * 而它的那份纸质报告、{@code qlzg_review.gate_c_mode}、{@code current_version_id}
     * 指向的那一版快照<b>都不会跟着改</b> —— 三处对不上，且没有一处报错。
     * 返回 0 意味着状态已经被别人改掉了（并发定稿），Service 报
     * {@code REVIEW_MODE_CONFIG_CONCURRENT}。
     *
     * <p>🔴 {@code reviewWaiverId} <b>可以为 null</b>，此时会把那一列写成 NULL：
     * 从 OFF 改回 ENFORCE 之后，这份报告不再由任何降级留痕授权，
     * 留着一个旧的 id 会让 {@code requireTraced} 的第 ① 步
     * 拿一行 {@code to_mode = 'ENFORCE'} 的留痕当放行依据读到
     * （{@code QlzgReviewWaiverServiceImpl#requireTraced} 里那次 WARN 就是为它准备的）。
     * 🔴 所以本方法<b>刻意不</b>用 {@code updateById}：MP 的默认策略会跳过 null 字段，
     * 于是「清空」这个动作永远做不到，而它正是恢复档位时要做的。
     *
     * @param reportId            报告编号
     * @param reviewMode          本级配置的新值，🔴 非空（清空本级配置是另一件事，走继承）
     * @param reviewModeEffective 三级解析出的新档位
     * @param gateCBypassed       {@code reviewModeEffective.bypassesGateC()}
     * @param reviewWaiverId      授权这次档位的留痕行；没有则传 {@code null}
     * @return 实际改动行数，0 = 报告已不是 DRAFT（或不存在）
     */
    default int updateReviewModeSnapshot(Long reportId, String reviewMode, String reviewModeEffective,
                                        Boolean gateCBypassed, Long reviewWaiverId) {
        if (reportId == null) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgReportDO>()
                .set(QlzgReportDO::getReviewMode, reviewMode)
                .set(QlzgReportDO::getReviewModeEffective, reviewModeEffective)
                .set(QlzgReportDO::getGateCBypassed, gateCBypassed)
                .set(QlzgReportDO::getReviewWaiverId, reviewWaiverId)
                .eq(QlzgReportDO::getId, reportId)
                .eq(QlzgReportDO::getStatus, QlzgReportStatusEnum.DRAFT.getStatus()));
    }

    /**
     * 定稿时回写 {@code gate_c_bypassed_run_id} —— 「放行这份报告的是哪一次复核运行」
     *
     * <p>🔴 <b>每一次</b>定稿都要调它，ENFORCE 档传 {@code null}：
     * 只在非 ENFORCE 时调的话，一份先按 ADVISORY 建、后被
     * {@code changeReportMode} 改成 ENFORCE 的报告，会带着一个<b>旧的</b>
     * {@code gate_c_bypassed_run_id} 定稿 —— 于是库里出现
     * {@code gate_c_bypassed = 0} 而 {@code gate_c_bypassed_run_id} 非空的行。
     * 那两列合起来读的意思是「这份报告走了强制通道，放行它的运行是 X」，
     * 一句自相矛盾的话，而<b>两列都不报错</b>。
     * 🔴 所以本方法<b>刻意不</b>用 {@code updateById}：MP 的默认策略跳过 null 字段，
     * 「清空」这个动作永远做不到，而它正是 ENFORCE 那一支要做的
     * （与 {@link #updateReviewModeSnapshot} 上同一条纪律）。
     *
     * <p>⚠️ 本方法<b>不带</b> {@code WHERE status = 'DRAFT'} 的 CAS，
     * 与 {@link #updateReviewModeSnapshot} 不同：定稿流程自己那道 CAS 是
     * {@link #markFinalized}，它排在本方法<b>之后</b>，
     * 失败时整个外层事务回滚、本方法写的这一列一起消失。
     * 在这里再加一道状态条件的后果是「两个人同时定稿，
     * 后到的那个收到一句指着复核运行的报错」，
     * 而真相是状态竞争 —— {@code markFinalized} 那句报错才是对的。
     *
     * @param reportId 报告编号
     * @param runId    放行那一次 {@code qlzg_review} 的 id；ENFORCE 档传 {@code null}
     * @return 实际改动行数
     */
    default int updateGateCBypassedRunId(Long reportId, Long runId) {
        if (reportId == null) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgReportDO>()
                .set(QlzgReportDO::getGateCBypassedRunId, runId)
                .eq(QlzgReportDO::getId, reportId));
    }

    /**
     * 本机构<b>在编制中</b>的报告数 —— 供档位变更弹层那句
     * 「已在编制的 N 份报告不受影响」实时取数（§11.9.2.6 第 7 条）
     *
     * <p>🔴 只数 {@code DRAFT}：{@code FINALIZED} 的报告档位早就冻结了、
     * 本来就「不受影响」，把它算进去会让 N 虚高一大截，
     * 而用户看到的是一个比自己手上在做的报告多几十倍的数字 ——
     * 他会认为这句提示在胡说，于是连「不追溯」这个真正重要的信息也一起忽略了。
     *
     * <p>⚠️ N 是<b>取数那一刻</b>的值，弹层打开到点确认之间可以再变。
     * 这不算缺陷：本方法存在的目的是让用户知道「不是关掉就能让我手上这份过」，
     * 而不是给他一个可以对账的承诺。
     */
    default long countDraft() {
        Long count = selectCount(QlzgReportDO::getStatus, QlzgReportStatusEnum.DRAFT.getStatus());
        return count == null ? 0L : count;
    }

    /**
     * 一个项目下<b>在编制中</b>的报告数，口径与 {@link #countDraft} 逐字一致
     *
     * <p>🔴 与 {@link #countDraft} 分开而不是加一个可空的 {@code projectId} 参数：
     * 「传 null 表示全机构」与「传 null 表示不过滤」是两种读法，
     * 而项目级弹层要的是<b>这个项目</b>的份数 —— 拿全机构的数去填它，
     * 用户会以为这个项目下有几百份在编报告
     */
    default long countDraftByProjectId(Long projectId) {
        if (projectId == null) {
            return 0L;
        }
        Long count = selectCount(new LambdaQueryWrapperX<QlzgReportDO>()
                .eq(QlzgReportDO::getProjectId, projectId)
                .eq(QlzgReportDO::getStatus, QlzgReportStatusEnum.DRAFT.getStatus()));
        return count == null ? 0L : count;
    }

    /**
     * 🔴 反查：这份文件是<b>哪一份报告</b>的成稿 —— 直下签发的授权判据
     *
     * <p>三列一起查（{@code word_file_id} / {@code excel_file_id} / {@code pdf_file_id}），
     * 因为一次出稿同时产生三份产物，而前端点的是「下载 Word」「下载计算成果表」「下载 PDF」
     * 三个按钮中的任意一个。只查 {@code word_file_id} 的话，
     * 另两个按钮会收到 {@code FILE_PRESIGN_OWNER_NOT_FOUND} ——
     * 界面上看是「报告明明出稿了，却说自己没有认领这份文件」。
     *
     * <p>🔴 <b>刻意不查</b> {@code qlzg_report_version} 那三列：历史版本的原件
     * 归报告作业台自己的一条端点（它手里有 {@code reportId}，能直接判
     * 「这一版属不属于这份报告」），不经这个通用签发口。
     * 把版本表也并进来的代价是多一条跨表 OR 查询，
     * 换来的是一个<b>谁也不知道该给谁看</b>的入口 —— 版本列表页现在并不提供下载按钮。
     * 真要加，加在作业台那侧，别在这里放宽。
     *
     * <p>⚠️ 三列各有一个索引（脚本 28 建的 {@code idx_word_file} / {@code idx_excel_file} /
     * {@code idx_pdf_file}）。🔴 三列 OR 在 MySQL 里走的是 {@code index_merge} +
     * {@code Using union(三个索引)}，不是「三次索引查找在 Java 侧合并」，也不是全表扫 ——
     * 这一点是<b>实测</b>出来的（脚本 28 第 3.2 节的 {@code EXPLAIN} 钉着），
     * 而它值得钉：优化器在低基数列上完全可能判成「还不如全表扫」，
     * 那样索引就是白建的，届时要把本方法改成三次单列查询取第一个非空。
     *
     * @return 没有报告认领这个文件时返回 {@code null}，
     *         调用方落 {@code FILE_PRESIGN_OWNER_NOT_FOUND}
     */
    default QlzgReportDO selectFirstClaimantByAnyFileId(Long fileId) {
        if (fileId == null) {
            return null;
        }
        // 🔴 变量类型是父类 LambdaQueryWrapper：and(...) 没有被 LambdaQueryWrapperX 重写，
        //    返回的是父类型，声明成 LambdaQueryWrapperX 编译不过
        LambdaQueryWrapper<QlzgReportDO> wrapper = new LambdaQueryWrapperX<QlzgReportDO>()
                .and(w -> w.eq(QlzgReportDO::getWordFileId, fileId)
                        .or().eq(QlzgReportDO::getExcelFileId, fileId)
                        .or().eq(QlzgReportDO::getPdfFileId, fileId));
        wrapper.orderByAsc(QlzgReportDO::getId);
        wrapper.last("LIMIT 1");
        List<QlzgReportDO> claimants = selectList(wrapper);
        return claimants.isEmpty() ? null : claimants.get(0);
    }

}
