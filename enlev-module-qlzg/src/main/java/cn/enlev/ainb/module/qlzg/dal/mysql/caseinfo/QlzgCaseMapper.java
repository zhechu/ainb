package cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCasePageReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 可比案例 Mapper
 *
 * <h3>🔴🔴 本表的 {@code tenant_id} <b>可空</b>，所以读方法要关拦截<b>并显式写混合条件</b></h3>
 * 全仓 48 张 {@code qlzg_*} 表里只有三张这么做：本表、{@code qlzg_param}（I3）与
 * I15 的 {@code qlzg_comparable_company}。NULL = 平台共享库，非 NULL = 机构私有库。
 *
 * <p>租户拦截器只会拼 {@code tenant_id = 当前租户}，它<b>不认识</b> NULL 那一半语义，
 * 而且 {@code tenant_id = 121} 这个等值条件对 NULL 行恒为假。
 * 所以处置是两步一起做，缺一不可：
 * <ol>
 * <li>{@link TenantUtils#executeIgnore} 关掉拦截器；</li>
 * <li>在 wrapper 里<b>显式</b>写 {@code (tenant_id = 当前租户 OR tenant_id IS NULL)}。</li>
 * </ol>
 *
 * <p>🔴 只做第 1 步的后果是<b>跨租户泄漏</b>：拦截器关了而条件没写，
 * A 机构能看到 B 机构的私有案例 —— 那是别家机构花钱积累的核心资产。
 * 🔴 只做第 2 步的后果是<b>静默查不到</b>：拦截器在外层又拼了一个
 * {@code tenant_id = 当前租户}，与 {@code OR tenant_id IS NULL} 取交集之后
 * 共享库那一半被消掉，表现是「平台共享库一条也召回不到」，
 * HTTP 200、无异常，评估师以为是自己录得太少。
 *
 * <p>🔴 两步都写在 <b>Mapper 的 default 方法里</b>，不写在 Service 里：
 * 召回器、详情页、台账、导出四个调用方，任何一个忘了都会得到上面两种后果之一，
 * 而四处代码看起来完全一样。放在 Mapper 里，「忘记」在结构上不可能发生。
 *
 * <p>⚠️ <b>指纹查重（{@link #countByFingerprint} / {@link #selectExistingFingerprints}）
 * 刻意不在这四个里面</b>：它问的是「本机构有没有」，不是「本机构看不看得见」——
 * 共享库里已有的那一条不该挡住本机构自己再存一份。把可见性条件用在这两个方法上是个
 * 已经犯过并修掉的 bug，完整的后果写在 {@link #countByFingerprint} 的注释里。
 *
 * <h3>🔴 写方法<b>不</b>关拦截</h3>
 * 正常写入走拦截器路径，{@code tenant_id} 自动填成当前租户 → 私有库。
 * 这也正是「平台共享行只能由提升动作产生」的技术保障：
 * 没有任何一条正常写路径能写出 {@code tenant_id IS NULL} 的行。
 *
 * <p>🔴 也刻意<b>不</b>把本表加进 {@code enlev.tenant.ignore-tables} ——
 * 那个开关是表级的，一开就同时关掉了 INSERT 时的 {@code tenant_id} 自动填充，
 * 结果是<b>每一条</b>新录入的案例都静默变成 {@code tenant_id = NULL}，
 * 即「全平台共享」。A 机构录的案例 B 机构立刻能看见，而两边都没有任何提示。
 *
 * <h3>🔴 层号口径以方案 §11.2.1 为准，脚本 03 的列注释已漂移（脚本 12 已更正）</h3>
 * 脚本 03 把 {@code purpose} 标成「召回第 3 层」、{@code right_type} 标成「第 5 层」、
 * {@code location} 标成「第 2 层」，与 §11.2.1 的表（1 辖区 / 2 用途 / 3 权利性质 /
 * 4 面积 / 5 时点 / 6 空间）不一致。🔴 <b>取 §11.2.1</b>：它是唯一给出
 * {@code hard} 标记的那份，而 hard / soft 直接决定「市场不活跃区域会不会召回 0 条」。
 * 脚本 03 已跑过、按纪律不回头改，修正落在
 * {@code 2026-10-31-qlzg-12-recall-layer-number-and-index-fixes.sql}。
 *
 * <p>🔴🔴 同一份脚本还更正了一条<b>比层号要紧得多</b>的漂移：
 * {@code district_code} 在 §11.2.1 里是第 1 层的 {@code hard=true}，
 * 但本方法<b>刻意不按它过滤</b>（理由见 {@link #selectRecallCandidates} 的注释：
 * 若区县硬过滤，则打分项「辖区相同 +20」对所有候选恒成立，等于没有这一项）。
 * 于是脚本 03 建的 {@code idx_recall (case_kind, city_code, district_code, purpose)}
 * 与本方法的 WHERE 对不上 —— {@code district_code} 夹在中间，
 * 索引前缀在 {@code city_code} 之后就断了。脚本 12 补了
 * {@code idx_recall_hard (case_kind, city_code, purpose, right_type)}，
 * 实测（5 万行、预热后 EXPLAIN ANALYZE 三轮）整条 SQL 从 22.5–24.0 ms 降到
 * 10.4–10.6 ms，约 2.3 倍。⚠️ 优化器的 cost 估算是<b>反的</b>（534 &gt; 421），
 * 别照 cost 判断这条改动有没有用；细节与另一个「冷索引量出相反结论」的坑
 * 都写在脚本 12 第 3 节。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgCaseMapper extends BaseMapperX<QlzgCaseDO> {

    /**
     * 召回候选集的最大条数
     *
     * <p>🔴 定 200 而不是「不限制」：召回之后要在 Java 侧逐条打分，
     * 而 §15.4 的性能验收是「1 万条量级 ≤ 800 ms、10 万条量级 ≤ 3 s」。
     * 硬过滤（城市 + 用途 + 权利性质）之后仍可能有上千条 —— 例如一个
     * 三年期积累了几千条住宅出让案例的城市。全部拉回来打分的代价
     * 与「多打 200 条之后的名次」毫无关系：打分表里权重最高的是
     * 同小区 +40，而一个项目只可能有一个小区名。
     *
     * <p>🔴 排序必须是<b>确定性的</b>（成交日期降序 + id 降序），
     * 否则截断到哪 200 条取决于 MySQL 当次的执行计划 ——
     * 同一次召回跑两遍得到不同的候选集，D5「同输入两次跑结果一致」直接破功，
     * 而它的表现是「案例列表刷新一下就变了」。
     */
    int RECALL_CANDIDATE_LIMIT = 200;

    /**
     * 批量指纹查重时，一条 SQL 里最多绑多少个指纹。理由见
     * {@link #selectExistingFingerprints} 的注释（{@code max_allowed_packet}
     * 与 {@code eq_range_index_dive_limit}）
     */
    int FINGERPRINT_IN_CHUNK = 500;

    /**
     * 按 id 取当前机构<b>可见</b>的那一行（私有 + 共享）
     *
     * <p>🔴 不能用普通的 {@code selectById}：拦截器会拼 {@code tenant_id = 当前租户}，
     * 于是共享库的行（{@code tenant_id IS NULL}）查出来是 {@code null}，
     * 调用方只能落 {@code CASE_NOT_EXISTS}。用户看到的是「可比案例不存在」——
     * 明明列表里看得见、点进去却说不存在，他会去刷新、去重登，最后报「系统坏了」。
     *
     * @param tenantId 当前租户编号，取自 {@code TenantContextHolder.getRequiredTenantId()}
     * @return 不存在或属于<b>别的</b>机构时返回 {@code null}（调用方落 {@code CASE_NOT_EXISTS}）
     */
    default QlzgCaseDO selectVisibleById(Long tenantId, Long id) {
        return TenantUtils.executeIgnore(() -> {
            LambdaQueryWrapperX<QlzgCaseDO> wrapper = new LambdaQueryWrapperX<QlzgCaseDO>()
                    .eq(QlzgCaseDO::getId, id);
            applyVisibility(wrapper, tenantId);
            return selectOne(wrapper);
        });
    }

    /**
     * 按 id 批量取当前机构<b>可见</b>的那些行（私有 + 共享）
     *
     * <p>🔴 存在的理由是<b>不让调用方去循环 {@link #selectVisibleById}</b>：
     * 召回面板一页 8 条候选、终选列表一页 20 行，循环就是 8 / 20 次查询，
     * 而 §15.4 的性能验收是「1 万条量级 ≤ 800 ms」。更要紧的是循环写法
     * 会被下一个人「顺手」改成 {@code selectBatchIds} —— 那个走租户拦截器，
     * 共享库的行（{@code tenant_id IS NULL}）一条也取不回来，
     * 表现是「召回面板里来自平台共享库的案例，名称与成交价全是空白」，
     * 而它<b>不报错</b>，看起来像是数据没录全。
     *
     * <p>⚠️ 与 {@code FileApi#getFileList} 同一条纪律：<b>少一个 id 就少一行</b>，不抛。
     * 所以它只用于拼展示字段，存在性校验一律走 {@code selectVisibleById} +
     * {@code CASE_NOT_EXISTS}。
     *
     * @param tenantId 当前租户编号，取自 {@code TenantContextHolder.getRequiredTenantId()}
     * @param ids      编号集合，空则返回空列表（不发一条 {@code IN ()}，那是语法错误）
     */
    default List<QlzgCaseDO> selectVisibleByIds(Long tenantId, Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyList();
        }
        return TenantUtils.executeIgnore(() -> {
            LambdaQueryWrapperX<QlzgCaseDO> wrapper = new LambdaQueryWrapperX<QlzgCaseDO>()
                    .in(QlzgCaseDO::getId, ids);
            // 🔴 确定性排序：调用方按 id 建 Map，顺序本不重要，
            //    但同一批 id 两次取回不同顺序会让「列表按 id 排」这种
            //    看起来无害的下游代码在两次请求间给出不同的展示顺序。
            //    ⚠️ orderByAsc 没有被 LambdaQueryWrapperX 重写，返回的是父类型，
            //    所以它写成独立语句而不是接在链上
            wrapper.orderByAsc(QlzgCaseDO::getId);
            applyVisibility(wrapper, tenantId);
            return selectList(wrapper);
        });
    }

    /**
     * 🔴 六层召回的<b>前 3 层（hard）</b>，§11.2.1
     *
     * <p>后三层（面积 ±30% / 时点 12 个月 / 空间 3 km）<b>刻意不在这里过滤</b>：
     * 它们是「超范围降权」而不是「排除」。理由是市场不活跃的区域里，
     * 严格过滤会直接召回 0 条并触发闸 B（不允许用比较法），
     * 而放宽一点找到 3 条远案例 + 大幅修正，实务上比「无案例可用」更有价值 ——
     * 但必须标红提示修正幅度过大（R33 WARN）。
     * 降权在 Java 侧的打分器里做，不在 SQL 里做。
     *
     * <h3>🔴 第 1 层的硬过滤只有 {@code city_code}，{@code district_code} 是<b>打分项</b></h3>
     * §11.2.1 的表把两者都列在第 1 层且标 {@code hard}，而 §11.2.4 的打分表里
     * 有一项「辖区相同 +20」。🔴 这两处不可能同时成立：
     * 若区县是硬过滤，则召回结果里每一条的区县都相同，
     * 「辖区相同 +20」对所有候选恒成立 —— 一个恒成立的打分项等于没有这一项，
     * 而它在权重表里占着 20 分，会把 {@code total_max} 撑大、
     * 让其余各项的相对权重全部失真（同小区的 +40 从「最高」变成「不到一半」）。
     *
     * <p>所以取「城市硬过滤 + 区县打分」：城市不同确实没有可比性
     * （两个城市的住宅价格差一个数量级），而区县不同只是可比性弱一些
     * （邻区的案例经过修正仍可用，这也正是 +20 这一项存在的意义）。
     *
     * <h3>🔴 三个硬过滤参数为空时<b>跳过该层</b>，而不是拼一个 {@code = NULL}</h3>
     * {@code col = NULL} 在 SQL 里恒为假，拼上去的结果是<b>召回 0 条</b>，
     * 而 0 条会触发闸 B 阻断比较法 —— 于是一个「标的没填用途」的项目
     * 得到的是「本品类不允许使用比较法」，两句之间看不出任何因果关系。
     * 跳过该层的代价是召回变宽，而打分器会把「用途不同」扣掉，排序仍然对。
     *
     * <p>⚠️ 但 {@code caseKind} <b>不</b>允许为空（调用方落 {@code CASE_RECALL_KIND_REQUIRED}）：
     * 住宅抵押的案例绝不能被商业抵押的项目召回，两者价格口径差一个数量级，
     * 这不是「召回变宽」，是「召回变错」。
     *
     * <h3>🔴 {@code right_type} 是<b>严格</b>过滤，NULL 行一律排除</h3>
     * 一条没填权利性质的案例，在 {@code right_type = '划拨'} 的召回里
     * 会被 {@code = } 条件排除（SQL 里 {@code NULL = '划拨'} 为假）。
     * 这是<b>想要的</b>：划拨地的价格口径与出让地差 30%–50%，
     * 拿一条口径未知的案例去比，得到的是一个系统性偏差的评估值，
     * 而它在报告上看不出任何异常。宁可召回少一条、触发 R48 走受限披露，
     * 也不要一条口径不明的案例混进比较法 —— 前者是诚实的，后者是错的。
     *
     * @param tenantId     当前租户编号，取自 {@code TenantContextHolder.getRequiredTenantId()}
     * @param caseKind     案例库类型，<b>必填</b>
     * @param cityCode     城市码，空则跳过第 1 层
     * @param purpose      用途，空则跳过第 2 层
     * @param rightType    权利性质，空则跳过第 3 层
     * @param limit        截断条数，≤ 0 时取 {@link #RECALL_CANDIDATE_LIMIT}
     */
    default List<QlzgCaseDO> selectRecallCandidates(Long tenantId, String caseKind, String cityCode,
                                                    String purpose, String rightType, int limit) {
        if (!StringUtils.hasText(caseKind)) {
            return Collections.emptyList();
        }
        int effectiveLimit = limit > 0 ? Math.min(limit, RECALL_CANDIDATE_LIMIT) : RECALL_CANDIDATE_LIMIT;
        return TenantUtils.executeIgnore(() -> {
            LambdaQueryWrapperX<QlzgCaseDO> wrapper = new LambdaQueryWrapperX<QlzgCaseDO>()
                    .eq(QlzgCaseDO::getCaseKind, caseKind)
                    .eq(StringUtils.hasText(cityCode), QlzgCaseDO::getCityCode, cityCode)
                    .eq(StringUtils.hasText(purpose), QlzgCaseDO::getPurpose, purpose)
                    .eq(StringUtils.hasText(rightType), QlzgCaseDO::getRightType, rightType)
                    // 🔴 确定性排序，见 RECALL_CANDIDATE_LIMIT 的注释
                    .orderByDesc(QlzgCaseDO::getTransactionDate)
                    .orderByDesc(QlzgCaseDO::getId);
            applyVisibility(wrapper, tenantId);
            // 🔴 limit 是本方法内部算出的 int，不是外部字符串，不存在注入面
            wrapper.last("LIMIT " + effectiveLimit);
            return selectList(wrapper);
        });
    }

    /**
     * 指纹查重：<b>本机构私有库里</b>这个指纹有几条
     *
     * <p>🔴 查重范围与 {@code uk_tenant_fingerprint (tenant_id, fingerprint)} <b>一致</b>，
     * 不宽也不窄。本方法存在的理由只是把一次 {@code DuplicateKeyException}
     * 换成一句人话（{@code CASE_DUPLICATE_FINGERPRINT}），它<b>不是</b>第二道更严的闸。
     *
     * <p>🔴🔴 曾经写成 {@code applyVisibility}（私有 <b>+ 共享</b>），那是一个真 bug，
     * 而它的表现是「一段死代码」：{@code QlzgCaseRecallServiceImpl#dedupByFingerprint}
     * 的存在前提是「同一批候选里出现两条同指纹的行」，而在单个租户内唯一键已经排除了这种可能 ——
     * 所以那两条只可能是<b>一条私有 + 一条共享</b>。入库时按可见范围查重，
     * 恰好把「共享库里已有、本机构又要私有存一份」这条路堵死了，
     * 于是 {@code dedupByFingerprint} 永远收不到两条同指纹的行。
     * 两处都不会报错：召回照跑、条数照报，只是那个方法白写。
     *
     * <p>⚠️ 为什么「私有存一份」是合法的而不是重复数据：那两条是<b>两条独立的证据链</b>，
     * 各有各的 {@code entered_by} / {@code entered_at} / {@code evidence_file_id}，
     * 而 R47 的披露文本<b>逐字引用</b>前两者 —— 同一份事实、两家机构各自出具的署名，
     * 在报告里是两段不同的文字。拦掉它等于规定「共享库里有过的案例，机构不能再自己留证据」。
     * 重复的部分交给召回时去重（保留 {@code is_verified} 更高的那条）。
     *
     * <p>🔴 返回<b>计数</b>而不是那条记录：调用方要问的只是「有没有重复」，
     * 而 {@code selectOne} 撞上两行会抛 {@code TooManyResultsException}。
     *
     * @param tenantId    当前租户编号
     * @param fingerprint 指纹，{@code null} 时直接返回 0（该行不参与去重，
     *                    理由见 {@code QlzgCaseFingerprint} 类注释）
     * @param excludeId   修改时排除自己，新增时传 {@code null}
     */
    default Long countByFingerprint(Long tenantId, String fingerprint, Long excludeId) {
        if (!StringUtils.hasText(fingerprint)) {
            return 0L;
        }
        return TenantUtils.executeIgnore(() -> {
            LambdaQueryWrapperX<QlzgCaseDO> wrapper = new LambdaQueryWrapperX<QlzgCaseDO>()
                    .eq(QlzgCaseDO::getFingerprint, fingerprint);
            // 🔴 带 condition 的 ne / select / groupBy / isNotNull 等方法【没有】被
            //    LambdaQueryWrapperX 重写，返回的是父类 LambdaQueryWrapper，
            //    链式写法会在赋值处编译不过 —— 所以它们一律写成独立语句。
            //    这不是风格问题：它们原地改的就是同一个 wrapper，语义与链式完全一致。
            wrapper.ne(excludeId != null, QlzgCaseDO::getId, excludeId);
            // 🔴 只查本租户，见方法注释里那条「曾经是 applyVisibility」的 bug
            wrapper.eq(QlzgCaseDO::getTenantId, tenantId);
            return selectCount(wrapper);
        });
    }

    /**
     * 批量指纹查重：这一批指纹里，哪些<b>本机构已经有了</b>
     *
     * <p>🔴 存在的理由是<b>不让导入去循环 {@link #countByFingerprint}</b>：
     * 单次导入上限 20000 行，循环就是 20000 次查询。而 §15.4 的性能验收是
     * 「1 万条量级 ≤ 800 ms」—— 那是<b>召回</b>的指标，导入不该比它慢两个数量级。
     *
     * <p>🔴 查重范围同样是<b>只查本租户</b>，与 {@link #countByFingerprint} 一个口径。
     * 两处口径不一致的话，同一条案例「手动录入被拒、批量导入却通过」，
     * 而两条路径的代码看起来都在调用「指纹查重」。
     *
     * <p>⚠️ 本方法只回答「<b>库里</b>有没有」，回答不了「<b>这份文件里</b>有没有重复」——
     * 同一批里两行相同，第一行还没入库时查库是查不到的。后者由
     * {@code QlzgCaseImportServiceImpl} 在内存里用一个 {@code Set} 顺手判掉。
     *
     * <p>🔴 分块 IN：一条 SQL 里绑 20000 个参数会撞上 {@code max_allowed_packet}，
     * 且 MySQL 的 {@code eq_range_index_dive_limit}（默认 200）之上不再逐值做索引下探、
     * 改用索引统计估算行数 —— 估算偏了就可能放弃 {@code uk_tenant_fingerprint} 走全表。
     * 500 是「一块的参数量有界」与「块数不多」（20000 行 = 40 次查询）之间的取值。
     *
     * @param tenantId    当前租户编号
     * @param fingerprints 待查的指纹，可含 {@code null} / 空白（会被剔掉，
     *                     理由见 {@code QlzgCaseFingerprint}：算不出指纹的行不参与去重）
     * @return 已存在的指纹集合。入参为空时返回空集，<b>不返回 {@code null}</b>
     */
    default Set<String> selectExistingFingerprints(Long tenantId, Collection<String> fingerprints) {
        if (fingerprints == null || fingerprints.isEmpty()) {
            return Collections.emptySet();
        }
        // 🔴 先去重再分块：20000 行的文件里同一条案例抄两遍很常见
        //    （评估师从两个来源各拿了一份），不去重就是拿两倍的参数量去查同一个答案
        List<String> distinct = fingerprints.stream()
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        if (distinct.isEmpty()) {
            return Collections.emptySet();
        }
        return TenantUtils.executeIgnore(() -> {
            Set<String> existing = new HashSet<>();
            for (int from = 0; from < distinct.size(); from += FINGERPRINT_IN_CHUNK) {
                List<String> chunk =
                        distinct.subList(from, Math.min(from + FINGERPRINT_IN_CHUNK, distinct.size()));
                LambdaQueryWrapperX<QlzgCaseDO> wrapper = new LambdaQueryWrapperX<>();
                wrapper.in(QlzgCaseDO::getFingerprint, chunk);
                wrapper.eq(QlzgCaseDO::getTenantId, tenantId);
                // 🔴 只取这一列：本表有 attrs / location 两个 JSON 列，
                //    整行取回来再丢掉，在 20000 行的批上是白白的反序列化开销
                wrapper.select(QlzgCaseDO::getFingerprint);
                for (QlzgCaseDO row : selectList(wrapper)) {
                    existing.add(row.getFingerprint());
                }
            }
            return existing;
        });
    }

    /**
     * 台账分页。🔴 默认跨私有库与共享库，{@code tenantScope} 只是再收窄，不是可见性开关
     *
     * <p>传任何值都看不到<b>别的</b>机构的私有案例：{@code PRIVATE} 是在
     * 「私有 + 共享」里挑私有那一半，而不是「放开可见性让调用方自己决定看谁的」。
     *
     * <p>🔴 排序是 {@code transaction_date DESC, id DESC}，与召回候选集同一条口径。
     * 台账按录入时间排（{@code create_time}）看着更自然，但它会让
     * 「列表页第 1 页第 1 行」与「召回结果第 1 名」在评估师眼里对不上 ——
     * 而 R48 判的是召回结果条数，评估师数的是列表页。两者排序一致，数出来才是同一个数。
     *
     * @param reqVO    分页与筛选条件
     * @param tenantId 当前租户编号，取自 {@code TenantContextHolder.getRequiredTenantId()}
     */
    default PageResult<QlzgCaseDO> selectVisiblePage(QlzgCasePageReqVO reqVO, Long tenantId) {
        return TenantUtils.executeIgnore(() -> {
            LambdaQueryWrapperX<QlzgCaseDO> wrapper = new LambdaQueryWrapperX<QlzgCaseDO>()
                    .eqIfPresent(QlzgCaseDO::getCaseKind, reqVO.getCaseKind())
                    .eqIfPresent(QlzgCaseDO::getSourceType, reqVO.getSourceType())
                    .eqIfPresent(QlzgCaseDO::getSourceId, reqVO.getSourceId())
                    .eqIfPresent(QlzgCaseDO::getCityCode, reqVO.getCityCode())
                    .eqIfPresent(QlzgCaseDO::getDistrictCode, reqVO.getDistrictCode())
                    .likeIfPresent(QlzgCaseDO::getCommunityName, reqVO.getCommunityName())
                    .likeIfPresent(QlzgCaseDO::getAddress, reqVO.getAddress())
                    .eqIfPresent(QlzgCaseDO::getPurpose, reqVO.getPurpose())
                    .eqIfPresent(QlzgCaseDO::getRightType, reqVO.getRightType())
                    // 🔴 Boolean → tinyint 显式转：DO 上这一列是 Integer（DDL 是 tinyint），
                    //    VO 上是 Boolean（与本模块 isStatutory / isReportUser 同一条口径）。
                    //    把 Boolean 直接塞进 eqIfPresent 不会编译错，它会被当成一个
                    //    Boolean 参数绑到 tinyint 列的比较上 —— 各数据库对这种比较的宽容度
                    //    不一样（生产是 MySQL、单测是 H2），而差异只在其中一个环境上暴露。
                    //    与其赌驱动，不如在这里就转掉
                    .eqIfPresent(QlzgCaseDO::getIsVerified, toVerifiedColumn(reqVO.getIsVerified()))
                    .betweenIfPresent(QlzgCaseDO::getTransactionDate, reqVO.getTransactionDate())
                    .betweenIfPresent(QlzgCaseDO::getCreateTime, reqVO.getCreateTime())
                    .orderByDesc(QlzgCaseDO::getTransactionDate)
                    .orderByDesc(QlzgCaseDO::getId);
            applyScope(wrapper, tenantId, reqVO.getTenantScope());
            return selectPage(reqVO, wrapper);
        });
    }

    /**
     * 某个数据源下挂了几条案例 —— 删数据源前的引用检查
     *
     * <p>🔴 跨租户数，不关拦截就数不全：{@code qlzg_case.source_id} 是弱引用，
     * 一个<b>平台预置</b>数据源（{@code tenant_id = 0}）会被所有机构的案例引用。
     * 只数本机构的，就会把「全平台 300 条案例都在引用它」判成「0 条，可以删」，
     * 删完那 300 条的 {@code source_id} 全部悬空，
     * 报告里那句「来源为 XXX」再也拼不出来 —— 而拼接处不会报错，只会输出空串。
     *
     * <p>⚠️ 逻辑删除的案例也算：{@code BaseMapperX} 走 MP 的逻辑删除，
     * 已删的行不出现在计数里，这是想要的（一条已删案例不该挡住数据源的删除）。
     */
    default Long countBySourceId(Long sourceId) {
        if (sourceId == null) {
            return 0L;
        }
        return TenantUtils.executeIgnore(
                () -> selectCount(new LambdaQueryWrapperX<QlzgCaseDO>()
                        .eq(QlzgCaseDO::getSourceId, sourceId)));
    }

    /**
     * 小区名自动补全（§11.2.2 屏 1）
     *
     * <p>🔴 补全源是<b>本机构 + 共享库里已出现过的小区名</b>，不是外部字典 ——
     * 中国小区名没有权威字典，同一个小区在贝壳上叫「万科城市花园」、
     * 在链家上叫「城市花园(万科)」、在不动产登记簿上叫「XX区XX路XX号城市花园」。
     * 用外部字典补全，评估师选中的是字典里的那个写法，
     * 而库里存的是他自己上次录入的写法，两者对不上 → 同小区 +40 分永远加不上。
     * 用自己库里出现过的名字补全，才能让「越用越准」成立（§1.4 配套 ③）。
     *
     * <p>🔴 补全<b>不强制</b>：强制的后果是评估师随便选一个相近的，
     * 那比留空更坏 —— 留空只丢 40 分，选错会让 R03 判定「地名一致」
     * 而放过一个真的写错的地名。
     *
     * @param keyword 已输入的前缀，空则返回空列表（不做「列出全部小区名」——
     *                一个三年期的库里有几千个，那不是补全是拖库）
     * @param limit   返回条数上限
     */
    default List<String> selectCommunityNameSuggestions(Long tenantId, String keyword, int limit) {
        if (!StringUtils.hasText(keyword)) {
            return Collections.emptyList();
        }
        int effectiveLimit = limit > 0 ? Math.min(limit, 50) : 20;
        return TenantUtils.executeIgnore(() -> {
            LambdaQueryWrapperX<QlzgCaseDO> wrapper = new LambdaQueryWrapperX<>();
            wrapper.likeRight(QlzgCaseDO::getCommunityName, keyword);
            wrapper.isNotNull(QlzgCaseDO::getCommunityName);
            // 🔴 只取这一列：本表有 attrs / location 两个 JSON 列，
            //    整行取回来再丢掉，在几千行的库上是白白的反序列化开销
            wrapper.select(QlzgCaseDO::getCommunityName);
            wrapper.groupBy(QlzgCaseDO::getCommunityName);
            wrapper.orderByAsc(QlzgCaseDO::getCommunityName);
            applyVisibility(wrapper, tenantId);
            wrapper.last("LIMIT " + effectiveLimit);
            return selectList(wrapper).stream()
                    .map(QlzgCaseDO::getCommunityName)
                    .toList();
        });
    }

    /**
     * 🔴 反查：这份佐证文件被哪一条案例<b>认领</b> —— 直下签发的授权判据
     *
     * <p>🔴🔴 {@code LIMIT 1} 在这里<b>不是优化，是必须</b>：一次 Excel 批量导入
     * 共用一个「来源说明文件」（{@code QlzgCaseService.ImportBatch#evidenceFileId()}），
     * 所以一个 {@code evidence_file_id} 可以被<b>两万行</b>案例指着。不带 {@code LIMIT 1} 的话，
     * 溯源弹层上点一次「查看原件」会把两万行案例（含 {@code attrs} / {@code location}
     * 两个 JSON 列）拉进堆 —— 而它的表现是「点一下界面转圈几十秒，然后 OOM」，
     * 看起来完全不像是一次下载。
     *
     * <p>⚠️ 计量行的 {@code biz_id} 因此归到的是<b>认领方之一</b>（确定性地取编号最小那个）。
     * 出账按 {@code tenant_id} + {@code biz_type} 聚合，这两列在整批之间相同，
     * 账单金额不受影响；只有明细会指到同一批导入里的另一条案例 ——
     * 而那两万条本来就共用同一份佐证。
     *
     * <p>🔴 走 {@link #applyVisibility}，所以共享库（{@code tenant_id IS NULL}）的案例
     * 也能认领到。⚠️ 但那条路<b>现在走不通</b>：共享库案例的佐证文件属于<b>上传它的那个机构</b>，
     * 而 {@code FileApi#getFileList} 与 {@code FileServiceImpl#presignGetUrl} 的租户校验
     * 都会把它判成不可见 → 本方法还没被调到就已经落了 {@code FILE_PRESIGN_NOT_EXISTS}。
     * MVP 期没有任何一处写入 {@code tenant_id IS NULL} 的案例（共享库由平台在 I31 之后灌），
     * 所以这是一个<b>已知的、暂时不可达的</b>缺口。
     * 🔴 修它的位置是「平台级文件的可见性规则」，<b>不是</b>放宽
     * {@code FileServiceImpl#isFileVisible} —— 那一条是全仓唯一的租户判据，
     * 放宽它等于让任何机构能签任何机构的文件。
     *
     * <p>⚠️ {@code evidence_file_id} 上的 {@code idx_evidence_file} 由脚本 28 建。
     * 🔴 索引与 {@code LIMIT 1} 管的是两件不同的事，不能互相替代：
     * 后者管「拉进堆的行数」，前者管「为了找到那几行要读多少页」。
     * 只有 {@code LIMIT 1} 的话 MySQL 沿主键顺序扫，最坏情形仍然是把整张
     * {@code qlzg_case}（含两个 JSON 列的宽行）读完 ——
     * 而案例库是本仓唯一一张能靠一次导入就长两万行的表。
     * 实测（脚本 28 第 3.2 节）这一条走 {@code ref} + {@code Using index}，
     * 是<b>覆盖索引</b>：只取 {@code id}，连表都不回。
     *
     * @param tenantId 当前租户编号，取自 {@code TenantContextHolder.getRequiredTenantId()}
     * @return 没有案例认领这个文件时返回 {@code null}，
     *         调用方落 {@code FILE_PRESIGN_OWNER_NOT_FOUND}
     */
    default QlzgCaseDO selectFirstVisibleClaimantByEvidenceFileId(Long tenantId, Long fileId) {
        if (fileId == null) {
            return null;
        }
        return TenantUtils.executeIgnore(() -> {
            LambdaQueryWrapperX<QlzgCaseDO> wrapper = new LambdaQueryWrapperX<QlzgCaseDO>()
                    .eq(QlzgCaseDO::getEvidenceFileId, fileId);
            applyVisibility(wrapper, tenantId);
            wrapper.orderByAsc(QlzgCaseDO::getId);
            wrapper.last("LIMIT 1");
            List<QlzgCaseDO> claimants = selectList(wrapper);
            return claimants.isEmpty() ? null : claimants.get(0);
        });
    }

    /**
     * 🔴🔴 全表<b>唯一</b>一处写混合可见性条件的地方
     *
     * <p>收成一个私有方法而不是在每个读方法里各写一遍 {@code .and(...)}，
     * 理由不是省字：这个条件<b>错一次就是跨租户泄漏或共享库消失</b>，
     * 而两者都是静默的。散落四份的话，第四个人抄第三个人的时候
     * 少写一个 {@code .or()} —— 代码看起来仍然完整、仍然能编译、仍然返回 200。
     *
     * <p>⚠️ 调用前必须已经 {@code TenantUtils.executeIgnore}，否则拦截器
     * 在外层拼的 {@code tenant_id = 当前租户} 会把 {@code OR tenant_id IS NULL} 消掉。
     * 这个前置条件无法在编译期表达，所以本 Mapper 里<b>每一个</b>读方法
     * 都直接写在 {@code executeIgnore} 的 lambda 里，不留第二种用法。
     */
    private static void applyVisibility(LambdaQueryWrapperX<QlzgCaseDO> wrapper, Long tenantId) {
        wrapper.and(w -> w.eq(QlzgCaseDO::getTenantId, tenantId).or().isNull(QlzgCaseDO::getTenantId));
    }

    /**
     * 台账的可见性：在 {@link #applyVisibility} 的基础上再按 {@code tenantScope} 收窄
     *
     * <p>🔴 与 {@link #applyVisibility} 分成两个方法，是因为两者的<b>失败方向相反</b>：
     * {@code applyVisibility} 少写一半是「泄漏」或「共享库消失」，
     * 而本方法把 {@code PRIVATE} 写成 {@code applyVisibility} 是「筛选项没生效」——
     * 后者只是个不好用的界面，前者是事故。合成一个带参数的方法，
     * 召回那条路径就会顺带获得一个「传错 scope 能放宽可见性」的入口，
     * 而召回的调用方（I2-c 的打分器、I2-d 的导入查重）压根没有 scope 这个概念。
     *
     * @param tenantScope {@code PRIVATE} / {@code SHARED} / 其它（含 null）= 两者都看
     */
    private static void applyScope(LambdaQueryWrapperX<QlzgCaseDO> wrapper, Long tenantId, String tenantScope) {
        if (QlzgCaseDO.SCOPE_PRIVATE.equals(tenantScope)) {
            wrapper.eq(QlzgCaseDO::getTenantId, tenantId);
            return;
        }
        if (QlzgCaseDO.SCOPE_SHARED.equals(tenantScope)) {
            wrapper.isNull(QlzgCaseDO::getTenantId);
            return;
        }
        applyVisibility(wrapper, tenantId);
    }

    /**
     * VO 上的 {@code Boolean isVerified} → DO 上的 {@code Integer is_verified}
     *
     * <p>🔴 {@code null} 必须原样返回 {@code null}：那是「不筛这一项」。
     * 转成 {@link QlzgCaseDO#VERIFIED_NO} 的话，「不筛」会变成「只看未核实的」——
     * 而手动录入的案例<b>恒为未核实</b>，于是台账看着还是满的，
     * 只是 API 同步来的已核实案例一条也筛不出来，没人会怀疑到一个布尔转换上。
     */
    private static Integer toVerifiedColumn(Boolean isVerified) {
        if (isVerified == null) {
            return null;
        }
        return isVerified ? QlzgCaseDO.VERIFIED_YES : QlzgCaseDO.VERIFIED_NO;
    }

}
