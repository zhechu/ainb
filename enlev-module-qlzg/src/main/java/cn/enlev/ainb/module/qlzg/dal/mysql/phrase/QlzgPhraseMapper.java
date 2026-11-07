package cn.enlev.ainb.module.qlzg.dal.mysql.phrase;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.phrase.QlzgPhraseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgPhraseReviewStatusEnum;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 话术 Mapper
 *
 * <h3>🔴 读方法自己关租户拦截，与 {@code QlzgTemplateMapper} 同一条纪律</h3>
 * 本表有两类行：{@code tenant_id = 0} 的平台公共话术（56 条种子）与机构自有话术。
 * 一个机构必须<b>同时</b>看得见这两类，而处置写在 default 方法里而不是 Service 里 ——
 * 第二个调用方（插入报告前按 id 复核一次 {@code review_status}）忘了包一层就会得到
 * {@code null}，表现是 {@code PHRASE_NOT_EXISTS}「话术不存在」，
 * 而那条话术在列表里明明看得见。
 *
 * <h3>🔴🔴 两个列表方法的 {@code review_status} 口径<b>刻意相反</b>，别合并</h3>
 * <ul>
 * <li>{@link #selectCandidateList} 只取 {@code APPROVED} —— 这是报告编辑器里
 *     「点一下就插进正文」的那个列表；</li>
 * <li>{@link #selectLibraryList} <b>不</b>过滤 —— 这是话术库管理页，
 *     打分公式最后一项的 {@code -1000} 沉底靠的是它。</li>
 * </ul>
 * 🔴 「减 1000 而不是过滤掉」那句规格原话管的是<b>管理页</b>（让管理员看得见积压），
 * 管不到候选列表。理由很实在：一节只有 4 条话术时，{@code -1000} 把未审核那条排到
 * <b>第 4</b> —— 它照样在面板的第一屏上、照样能点。而 {@code source_type=PHRASE}
 * <b>不</b>标红（R16 抓不到），一段没人审过的文字就这样进了法定报告正文，
 * 全程 200 无异常。
 *
 * <p>🔴 所以两道都在：SQL 的 {@code review_status = 'APPROVED'} 是<b>闸</b>，
 * 打分器的 {@code -1000} 是<b>网</b>（万一有别的路径把未审核话术喂进打分器，它排最后）。
 * 把闸撤掉只留网，得到的是「可见且排最后」，不是「不可见」。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgPhraseMapper extends BaseMapperX<QlzgPhraseDO> {

    /**
     * 报告编辑器里的话术候选 —— 只取 {@code APPROVED}，按 {@code score_base} 降序<b>粗排</b>
     *
     * <p>🔴 <b>粗排不是最终顺序</b>：§11.6.2 的五项（命中键数 ×10、
     * {@code ln(usage_count+1)}×3、本机构 +5、{@code FROM_AI_EDITED} +2、未审核 −1000）
     * 全部在 I4-c 的打分器里用 Java 重算。本方法只负责把候选集<b>缩小到一节</b>
     * （走 {@code idx_candidate(category_code, section_code, review_status, score_base)}），
     * 因为 {@code trigger_expr} 的比对用不上任何索引。
     * 🔴 只取粗排就返回的话，「本机构用过 37 次」这个最强的信号就丢了
     * （设计原则 #12：私有数据优先）。
     *
     * <p>🔴 {@code category_code} / {@code section_code} <b>可空 = 通用</b>，
     * 所以条件是 {@code (= ? OR IS NULL)}，不是 {@code = ?}：
     * 写成等值的话，一条没填章节的通用话术在<b>任何</b>一节的候选列表里都不出现 ——
     * 而它在库管理页看得见、字段是空的，看起来像「配好了但搜不到」。
     *
     * <p>🔴 {@code sectionCode} 传 {@code null}（调用方不知道在哪一节）时
     * <b>只</b>返回通用话术，<b>不</b>退化成「返回全部章节的话术」。
     * 后者是噪音，而且它长得像「话术库串味了」—— 抵押目的的话术出现在
     * 收益法测算那一节，两处都不报错。
     *
     * <p>🔴 末尾补 {@code id} 升序作决胜键：两条 {@code score_base} 相同的话术
     * 在 MySQL 里的相对顺序<b>不保证</b>，两次请求可能给出不同的粗排 ——
     * 打分器重算之后顺序会稳定，但候选列表的<b>截断</b>（若将来加）会在
     * 不同的请求里砍掉不同的行。
     *
     * @param tenantId     当前租户编号
     * @param categoryCode 品类码，{@code null} 或空时返回空列表（理由同上一条：
     *                     不带品类条件的查询会返回全部品类的话术）
     * @param sectionCode  章节码，可空
     */
    default List<QlzgPhraseDO> selectCandidateList(Long tenantId, String categoryCode,
                                                   String sectionCode) {
        if (categoryCode == null || categoryCode.isBlank()) {
            return Collections.emptyList();
        }
        // 🔴 用局部变量逐句调用，【不】链式：链式的话第一个 .in() 返回的静态类型
        //    就退成 LambdaQueryWrapper（Children），后面再想用 LambdaQueryWrapperX
        //    自己那几个 xxxIfPresent 就编译不过了。
        return TenantUtils.executeIgnore(() -> {
            LambdaQueryWrapperX<QlzgPhraseDO> wrapper = new LambdaQueryWrapperX<>();
            wrapper.in(QlzgPhraseDO::getTenantId,
                            Arrays.asList(QlzgPhraseDO.TENANT_ID_PLATFORM, tenantId))
                    .eq(QlzgPhraseDO::getReviewStatus,
                            QlzgPhraseReviewStatusEnum.APPROVED.getStatus())
                    .and(w -> w.eq(QlzgPhraseDO::getCategoryCode, categoryCode)
                            .or().isNull(QlzgPhraseDO::getCategoryCode))
                    .and(w -> w.eq(QlzgPhraseDO::getSectionCode, sectionCode)
                            .or().isNull(QlzgPhraseDO::getSectionCode))
                    .orderByDesc(QlzgPhraseDO::getScoreBase)
                    .orderByAsc(QlzgPhraseDO::getId);
            return selectList(wrapper);
        });
    }

    /**
     * 话术库管理页的列表 —— <b>不</b>过滤 {@code review_status}，见类注释
     *
     * <p>🔴 与 {@link #selectCandidateList} 的唯一差别就是那一个条件，
     * 而这一条差别是「未审核文本能不能被一键插进法定报告」的全部防线。
     * 合并成一个带 {@code onlyApproved} 布尔参数的方法，
     * 就等于把这道防线交给每一个调用点去记 ——
     * 而 {@code false} 是一个看起来完全合法的实参。
     *
     * <p>🔴 排序<b>刻意不</b>按 {@code score_base}：管理页要的是「积压在哪」，
     * 按审核状态 + 更新时间排才看得出「这 200 条草稿三个月没人碰」。
     * 打分器的顺序在这里没有任何意义（它需要标的属性，管理页没有标的）。
     */
    default List<QlzgPhraseDO> selectLibraryList(Long tenantId, String categoryCode,
                                                 String sectionCode) {
        return TenantUtils.executeIgnore(() -> {
            LambdaQueryWrapperX<QlzgPhraseDO> wrapper = new LambdaQueryWrapperX<>();
            wrapper.in(QlzgPhraseDO::getTenantId,
                            Arrays.asList(QlzgPhraseDO.TENANT_ID_PLATFORM, tenantId))
                    .eqIfPresent(QlzgPhraseDO::getCategoryCode, categoryCode)
                    .eqIfPresent(QlzgPhraseDO::getSectionCode, sectionCode)
                    .orderByAsc(QlzgPhraseDO::getReviewStatus)
                    .orderByDesc(QlzgPhraseDO::getUpdateTime)
                    .orderByAsc(QlzgPhraseDO::getId);
            return selectList(wrapper);
        });
    }

    /**
     * 按编号取当前机构<b>可见</b>的那一行
     *
     * <p>🔴 插入报告前必须再调一次本方法复核 {@code review_status}：
     * 候选列表是<b>几秒前</b>拉的，而技术负责人可能在这几秒里把它驳回了。
     * 少这一步的表现是「一段被驳回的话术进了报告」，
     * 而报告上印着的 {@code reviewed_at} 是它被批准那一刻的时间 —— 看起来完全自洽。
     *
     * @return 不存在或不属于本机构（也不是平台公共）时返回 {@code null}，
     *         调用方落 {@code PHRASE_NOT_EXISTS}
     */
    default QlzgPhraseDO selectVisibleById(Long tenantId, Long id) {
        if (id == null) {
            return null;
        }
        return TenantUtils.executeIgnore(() -> selectOne(new LambdaQueryWrapperX<QlzgPhraseDO>()
                .in(QlzgPhraseDO::getTenantId,
                        Arrays.asList(QlzgPhraseDO.TENANT_ID_PLATFORM, tenantId))
                .eq(QlzgPhraseDO::getId, id)));
    }

    /**
     * 🔴 命中次数 +1，写成 {@code usage_count = usage_count + 1}，不先读后写
     *
     * <p>🔴 「命中」的定义是<b>被插入过一份报告</b>，不是「在候选列表里被看见过」——
     * 计在后者的话，一条排第一但从没被用的话术会一直排第一，那是自我强化。
     *
     * <p>🔴 与 {@code QlzgTemplateMapper#incrementUsageCount} 是同一条纪律、同一种写法，
     * 也<b>同样必须 {@code executeIgnore}</b>：56 条平台种子话术是 {@code tenant_id = 0}，
     * 不关拦截的话这条 UPDATE 对它们恒命中 <b>0 行</b>、返回 0、<b>不报错</b> ——
     * 而平台种子恰恰是新机构在能自建话术之前<b>唯一</b>能用的那一批。
     * 于是 I26「该往话术库补什么」读到的会是「平台那 56 条从来没人用过」。
     *
     * <p>🔴 本 Mapper 的<b>另外两个</b>写方法（{@link #markReviewed} /
     * {@link #updateContentAndResetReview}）刻意<b>不</b>关拦截：
     * 机构无权改平台种子的正文与审核状态（§11.17.10 保留的路径是<b>复制</b>成自己的），
     * 拦截器在这里正好是那堵墙。所以「命中 0 行」对它们是<b>对的</b>结果 ——
     * 🔴 而 Service 要把这个 0 翻译成一句「平台话术不可修改，请复制一份再改」，
     * 不能原样返回「保存成功、改了 0 行」。这一句是 I4-c 的义务。
     */
    default int incrementUsageCount(Long phraseId) {
        if (phraseId == null) {
            return 0;
        }
        return TenantUtils.executeIgnore(() -> update(null,
                new LambdaUpdateWrapper<QlzgPhraseDO>()
                        .setSql("usage_count = usage_count + 1")
                        .eq(QlzgPhraseDO::getId, phraseId)));
    }

    /**
     * 🔴 改审核状态，<b>只</b>写 {@code review_status} / {@code reviewed_by} / {@code reviewed_at}
     *
     * <p>🔴🔴 批准成 {@code APPROVED} 而 {@code reviewedBy} 为 {@code null} 时
     * <b>返回 0、不写库</b>。这不是防御式编程：
     * {@code review_status} 是话术进入法定报告正文的<b>唯一</b>一道闸
     * （{@code source_type=PHRASE} 不标红），而 {@code reviewed_by} 是
     * 质询现场「这段免责声明是谁批的」唯一的答案。
     * 一行 {@code APPROVED} 而 {@code reviewed_by IS NULL} 的数据，
     * 会让那道闸<b>看起来存在</b>而实际无人负责 —— 那比没有闸更坏。
     *
     * <p>🔴 返回 0 的含义是「参数不合法或行不存在」，两者分不开，
     * 所以调用方要先 {@code selectVisibleById}（也顺带解决「批了别的机构的话术」）。
     *
     * <p>🔴 <b>不</b>带 {@code content} 参数：审核是对<b>当前这段文字</b>的审核，
     * 一次写入同时改正文和审核状态，等于「我批准了我自己刚改的那段」——
     * 而 {@code reviewed_at} 会记下这一刻，链条看起来是完整的。
     * 改正文走 {@link #updateContentAndResetReview}，它会<b>强制</b>把审核状态打回草稿。
     */
    default int markReviewed(Long phraseId, String reviewStatus, Long reviewedBy,
                             LocalDateTime reviewedAt) {
        if (phraseId == null || reviewStatus == null || reviewStatus.isBlank()) {
            return 0;
        }
        boolean approved = QlzgPhraseReviewStatusEnum.APPROVED.getStatus().equals(reviewStatus);
        if (approved && (reviewedBy == null || reviewedAt == null)) {
            return 0;
        }
        LambdaUpdateWrapper<QlzgPhraseDO> wrapper = new LambdaUpdateWrapper<QlzgPhraseDO>()
                .set(QlzgPhraseDO::getReviewStatus, reviewStatus)
                .eq(QlzgPhraseDO::getId, phraseId);
        if (approved) {
            wrapper.set(QlzgPhraseDO::getReviewedBy, reviewedBy)
                    .set(QlzgPhraseDO::getReviewedAt, reviewedAt);
        } else {
            // 🔴 驳回 / 打回草稿要【清掉】审核人与审核时间：留着的话，
            //    管理页上「已驳回」那一行还挂着上一次批准的人名与时间，
            //    而下一次批准之前它一直是这个状态 —— 读的人分不清
            //    「张三批过又被驳回」与「张三批的、现在生效」。
            wrapper.set(QlzgPhraseDO::getReviewedBy, null)
                    .set(QlzgPhraseDO::getReviewedAt, null);
        }
        return update(null, wrapper);
    }

    /**
     * 🔴 改正文，<b>同时</b>把审核状态打回 {@code DRAFT} 并清掉审核人 / 审核时间
     *
     * <p>🔴🔴 三列写在<b>一条</b>语句里，是<b>结构性</b>地堵住这条路径：
     * 「存一下正文」这个动作如果不动 {@code review_status}，
     * 那么「技术负责人批准 → 有人改了两个字 → 它还是 {@code APPROVED}」
     * 就是一次静默的<b>未经审核的法定报告文本变更</b>，
     * 而 {@code reviewed_at} 记的仍是改之前那一刻 —— 链条<b>看起来</b>是完整的。
     * 把复位做成同一个方法的副作用，「只改正文不复位」这种写法就不存在了。
     *
     * <p>🔴 {@code content} 是 {@code text} 列、<b>没有</b> {@code JacksonTypeHandler}，
     * 所以 wrapper 的 {@code set()} 在这里是安全的（{@code QlzgTemplateMapper}
     * 类注释里那个 JSON 列的坑不适用于本方法）。
     *
     * <p>⚠️ {@code trigger_expr} / {@code score_base} / {@code placeholders}
     * <b>不</b>走本方法，它们在 Service 里走 {@code updateById(entity)} ——
     * 🔴 那条路径上<b>同样要</b>把 {@code reviewStatus} 置回 {@code DRAFT}
     * （改触发条件等于改「这段话术什么时候会出现」，
     * 一条被批准为「只在划拨土地时出现」的话术，改成无条件触发之后
     * 会出现在它从没被审过的语境里）。
     * 这一句是<b>义务</b>而不是本方法的副作用，因为那三列的写入形状各不相同；
     * I4-c 的写路径要落实它。
     *
     * @return 实际改动的行数；{@code content} 为 {@code null} 时返回 0 且不写库
     *         （清空正文等于把这条话术变成一段空白插入报告）
     */
    default int updateContentAndResetReview(Long phraseId, String content) {
        if (phraseId == null || content == null) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgPhraseDO>()
                .set(QlzgPhraseDO::getContent, content)
                .set(QlzgPhraseDO::getReviewStatus, QlzgPhraseReviewStatusEnum.DRAFT.getStatus())
                .set(QlzgPhraseDO::getReviewedBy, null)
                .set(QlzgPhraseDO::getReviewedAt, null)
                .eq(QlzgPhraseDO::getId, phraseId));
    }

}
