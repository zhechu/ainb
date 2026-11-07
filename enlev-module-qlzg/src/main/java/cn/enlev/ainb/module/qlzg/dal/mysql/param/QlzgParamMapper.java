package cn.enlev.ainb.module.qlzg.dal.mysql.param;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamPageReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * 评估参数库 Mapper
 *
 * <h3>🔴🔴 本表的 {@code tenant_id} <b>可空</b>，所以读方法要关拦截<b>并显式写混合条件</b></h3>
 * 与 {@code QlzgCaseMapper} 同一条处置，NULL = 平台级参数（政府发布的基准地价、
 * 准则给的系数），非 NULL = 机构内部参数（{@code source_type=ORG_INTERNAL}）。
 * 两步缺一不可，后果与理由在 {@code QlzgCaseMapper} 的类注释里写得很全
 * （只做第 1 步 = 跨租户泄漏，只做第 2 步 = 平台参数一条也查不到、HTTP 200 无异常），
 * 这里不重复。
 *
 * <p>🔴 写方法<b>不</b>关拦截：正常写入的 {@code tenant_id} 自动填成当前租户。
 * 这意味着<b>没有任何一条正常写路径能写出平台级参数</b> ——
 * 平台级参数只能由增量脚本或 DBA 灌。这是刻意的：
 * 一行 {@code tenant_id IS NULL} 的参数会被<b>所有</b>机构的测算读到，
 * 而 R36（{@code params.noSourceTypeCount == 0}）会判它「有依据」。
 * 让任何一个机构的评估师能造出这种行，等于让一份政府发布文件的权威性
 * 可以由私人录入产生。
 *
 * <h3>🔴🔴 四个维度的「通用值」写法<b>不一致</b>，这是 DDL 定的，别统一它</h3>
 * <ul>
 * <li>{@code category_code} 用 <b>NULL</b> 表示「通用参数」（脚本 03:680 的列注释）；</li>
 * <li>{@code industry_code} 用 <b>NULL</b> 表示「全行业」（脚本 03:682）；</li>
 * <li>{@code region_code} 用字符串 <b>{@code '000000'}</b> 表示「全国」（脚本 03:681）。</li>
 * </ul>
 * 🔴 所以 {@code region_code IS NULL} 的行<b>永远查不出来</b> ——
 * 本 Mapper 的候选查询按 {@code region_code IN (回退阶梯)} 过滤，而 {@code IN}
 * 对 NULL 恒为假。录一条全国参数必须写 {@code '000000'}，留空的话它是一条死行：
 * 存进去了、列表里看得见、任何测算都用不到，且不报错。
 * 🔴 这条校验落在 I3-b 的 {@code QlzgParamServiceImpl}（录入时 {@code region_code}
 * 必填），<b>不要</b>在这里用 {@code OR region_code IS NULL} 「兼容」它 ——
 * 兼容之后那条死行会突然生效，而它的 {@code source_type} / {@code basis}
 * 当初是按「反正用不到」的心态填的。
 *
 * <h3>🔴 本 Mapper <b>不做</b>四维回退的排序，只做候选集</h3>
 * 排序（哪一级更具体、同一级里哪一版更新）在
 * {@code QlzgParamLookup} 里做，那是一个纯类、可单测。
 * 🔴 放在 SQL 里的话，「回退到了哪一级」这个信息就<b>丢了</b> ——
 * 而 §11.3.1 要求它写进 {@code qlzg_provenance.locator}
 * （「按辖区回退：330106 → 330100 命中」）。
 * 一句 {@code ORDER BY ... LIMIT 1} 拿到的是正确的行和不可解释的行。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgParamMapper extends BaseMapperX<QlzgParamDO> {

    /**
     * 四维回退查参的<b>候选集</b>：一次查询把「可能命中的行」全取回来
     *
     * <p>🔴 <b>一次</b>查询，不是逐级试 16 次。
     * 逐级的写法（先按最具体的四级组合查、查不到再放宽一级）在功能上等价，
     * 而它的代价是<b>最多 16 次往返</b>（品类 2 × 行业 2 × 辖区 4），
     * 且「查过哪几级」要靠调用方自己攒。一次查回来再在 Java 侧排序，
     * 往返是 1 次，回退路径是排序过程的<b>副产品</b>。
     *
     * <p>🔴 索引只用到 {@code idx_lookup (param_key, category_code, region_code, industry_code)}
     * 的<b>第一列</b>：{@code category_code} / {@code industry_code} 上是
     * {@code (= ? OR IS NULL)}，{@code region_code} 上是 {@code IN (...)}，
     * 前缀在第二列就断了。这是<b>可接受</b>的 ——
     * {@code param_key} 本身的选择性很高（一个品类十几个 key），
     * 断前缀之后要扫的是「这个 key 的全部行」，量级是几十到几百，不是全表。
     * 🔴 别为了用满索引而改成 16 次等值查询：那是拿 16 次往返换一个
     * 在本表数据量下测不出来的差异。
     *
     * <p>🔴 排序只按 {@code id ASC}，是<b>确定性</b>而非优先级：
     * 真正的排序（具体度 → 版本 → 生效日 → id）在 {@code QlzgParamLookup} 里。
     * 这里给一个确定性的顺序，是为了让「两次跑候选集的列表文本一致」成立 ——
     * 排障时 diff 两次的结果不该报差异（与 D5 同一条纪律）。
     *
     * @param tenantId     当前租户编号，取自 {@code TenantContextHolder.getRequiredTenantId()}
     * @param paramKey     参数键，<b>必填</b>。🔴 它是一本<b>开放字典</b>
     *                     （由 {@code qlzg_category.param_schema} 声明），
     *                     拼错一个字母得到的是<b>空集</b>而不是报错 ——
     *                     所以调用方必须先按 {@code param_schema} 校验过 key 合法，
     *                     否则「参数没录」与「参数名打错了」在界面上是同一句话
     * @param categoryCode 品类码，可空（空 = 只查通用参数那一半）
     * @param regionLadder 辖区回退阶梯，如 {@code [330106, 330100, 330000, 000000]}，
     *                     由 {@code QlzgParamLookup#regionLadder} 生成，<b>不可为空</b>
     * @param industryCode 行业码，可空（空 = 只查全行业那一半）
     * @param baseDate     报告基准日，{@code null} 表示<b>时点维度不参与</b>
     *                     （项目还没定基准日）。🔴 不是「查不到」——
     *                     查不到的表现是每一个参数都报 {@code PARAM_NOT_FOUND_ANY_LEVEL}，
     *                     而评估师看不出原因是基准日没填
     */
    default List<QlzgParamDO> selectLookupCandidates(Long tenantId, String paramKey, String categoryCode,
                                                     Collection<String> regionLadder, String industryCode,
                                                     LocalDate baseDate) {
        if (!StringUtils.hasText(paramKey) || regionLadder == null || regionLadder.isEmpty()) {
            return Collections.emptyList();
        }
        return TenantUtils.executeIgnore(() -> {
            LambdaQueryWrapperX<QlzgParamDO> wrapper = new LambdaQueryWrapperX<QlzgParamDO>()
                    .eq(QlzgParamDO::getParamKey, paramKey)
                    .eq(QlzgParamDO::getStatus, QlzgParamDO.STATUS_ENABLED)
                    .in(QlzgParamDO::getRegionCode, regionLadder);
            // 🔴 带 condition 的 and / le / ge / isNull 等方法【没有】被 LambdaQueryWrapperX
            //    重写，返回的是父类 LambdaQueryWrapper，链式写法会在赋值处编译不过 ——
            //    所以它们一律写成独立语句。它们原地改的就是同一个 wrapper，语义与链式一致
            wrapper.and(w -> w.eq(QlzgParamDO::getCategoryCode, categoryCode)
                    .or().isNull(QlzgParamDO::getCategoryCode));
            wrapper.and(w -> w.eq(QlzgParamDO::getIndustryCode, industryCode)
                    .or().isNull(QlzgParamDO::getIndustryCode));
            if (baseDate != null) {
                // 🔴 effective_from 可空（= 不限起始），effective_until 是 NOT NULL
                //    DEFAULT '9999-12-31'（= 永久有效）。两半都要判：
                //    只判 until 的后果是一条「还没生效」的明年版基准地价被今年用掉，
                //    而它在界面上看着完全正常
                wrapper.and(w -> w.isNull(QlzgParamDO::getEffectiveFrom)
                        .or().le(QlzgParamDO::getEffectiveFrom, baseDate));
                wrapper.ge(QlzgParamDO::getEffectiveUntil, baseDate);
            }
            applyVisibility(wrapper, tenantId);
            wrapper.orderByAsc(QlzgParamDO::getId);
            return selectList(wrapper);
        });
    }

    /**
     * 🔴🔴 全表<b>唯一</b>一处写混合可见性条件的地方
     *
     * <p>与 {@code QlzgCaseMapper#applyVisibility} 同一条纪律：
     * 这个条件<b>错一次就是跨租户泄漏或平台参数消失</b>，而两者都是静默的。
     * 收成一个私有方法，是为了让「少写一个 {@code .or()}」在结构上不可能发生。
     *
     * <p>⚠️ 调用前必须已经 {@code TenantUtils.executeIgnore}，否则拦截器
     * 在外层拼的 {@code tenant_id = 当前租户} 会把 {@code OR tenant_id IS NULL} 消掉。
     * 这个前置条件无法在编译期表达，所以本 Mapper 里<b>每一个</b>读方法
     * 都直接写在 {@code executeIgnore} 的 lambda 里，不留第二种用法。
     */
    private static void applyVisibility(LambdaQueryWrapperX<QlzgParamDO> wrapper, Long tenantId) {
        wrapper.and(w -> w.eq(QlzgParamDO::getTenantId, tenantId).or().isNull(QlzgParamDO::getTenantId));
    }

    /**
     * 按主键取一行，且<b>看得见平台级</b>（{@code tenant_id IS NULL}）
     *
     * <p>🔴 不能用 {@code selectById}。它走租户拦截器，拦截器拼的是
     * {@code tenant_id = 当前租户}，而平台级参数的 {@code tenant_id} 是 NULL ——
     * 于是<b>恰好是四维回退最底层依赖的那一批行取不到</b>。
     * 三个后果，每一个都静默：
     * <ul>
     * <li>冻结口径时读不到参数的规范值 → 冻进去的是调用方自己带来的那份，
     *     而 {@code 0.06} 与 {@code 0.0600} 是 {@code equals} 不等、{@code compareTo} 相等的两个值，
     *     D5（位级一致）比的是 JSON 序列化后的哈希，标度差一位就红；</li>
     * <li>改 / 删一条平台级参数时<b>检测不到</b>它是平台级 ——
     *     {@code updateById} 静默影响 0 行，接口返回成功，界面上的值没变；</li>
     * <li>详情页对平台级参数返回 {@code PARAM_NOT_EXISTS}，
     *     而台账里那一行明明在（台账走 {@link #selectVisiblePage}）。</li>
     * </ul>
     *
     * <p>🔴 返回 {@code null} 表示「不存在<b>或</b>不是本租户可见的」，
     * 两种情况在业务上都该报 {@code PARAM_NOT_EXISTS}（说「别人家的参数存在」
     * 本身就是跨租户信息泄漏），所以刻意不分开。
     */
    default QlzgParamDO selectVisibleById(Long tenantId, Long id) {
        if (id == null) {
            return null;
        }
        return TenantUtils.executeIgnore(() -> {
            LambdaQueryWrapperX<QlzgParamDO> wrapper = new LambdaQueryWrapperX<QlzgParamDO>()
                    .eq(QlzgParamDO::getId, id);
            applyVisibility(wrapper, tenantId);
            return selectOne(wrapper);
        });
    }

    /**
     * 参数台账分页，混合可见性（{@code platformLevel} 三态见 ReqVO）
     *
     * <p>🔴 {@code platformLevel} 的三个分支<b>只有第一个</b>用 {@link #applyVisibility}：
     * {@code null} = 两半都列，{@code true} = 只要 {@code tenant_id IS NULL}，
     * {@code false} = 只要本租户自己的。三态<b>不是</b>「筛不筛」的开关，
     * 因为两半的<b>可写性不同</b>（平台级本机构改不了删不了），
     * 前端要能单独把不可写的那一半列出来。
     *
     * <p>🔴 {@code categoryCode} / {@code industryCode} 是<b>精确</b>匹配，
     * <b>不</b>加 {@code OR col IS NULL}。理由与 {@code QlzgParamLookup} 的候选查询相反，
     * 而两边都对：候选查询回答「这次测算会用到哪些参数」（通用参数会用到，所以要 OR），
     * 台账回答「表里有哪些行让我改」（筛品类就该只有这个品类的行）。
     * 台账里加 OR 的后果是这个筛选框<b>说谎</b> —— 选了住宅却混进一堆通用行，
     * 而想看通用参数的那一半<b>再也筛不出来</b>。
     * 「只看通用参数」由前端不传品类、看 {@code categoryCode} 列（null 即通用）完成。
     *
     * <p>⚠️ {@code eqIfPresent} 用 {@code ObjectUtil.isNotEmpty} 判，
     * 所以<b>空串等价于不传</b>，不是「筛空值」。
     *
     * <p>🔴 按 {@code id DESC} 收尾（与 {@code create_time DESC} 一起）：
     * 批量导入的参数 {@code create_time} 相同，只按它排的话
     * 两次刷新页面看到的顺序取决于执行计划。
     */
    default PageResult<QlzgParamDO> selectVisiblePage(QlzgParamPageReqVO reqVO, Long tenantId) {
        return TenantUtils.executeIgnore(() -> {
            LambdaQueryWrapperX<QlzgParamDO> wrapper = new LambdaQueryWrapperX<QlzgParamDO>()
                    .eqIfPresent(QlzgParamDO::getParamKey, reqVO.getParamKey())
                    .likeIfPresent(QlzgParamDO::getParamName, reqVO.getParamName())
                    .eqIfPresent(QlzgParamDO::getCategoryCode, reqVO.getCategoryCode())
                    .eqIfPresent(QlzgParamDO::getRegionCode, reqVO.getRegionCode())
                    .eqIfPresent(QlzgParamDO::getIndustryCode, reqVO.getIndustryCode())
                    .eqIfPresent(QlzgParamDO::getSourceType, reqVO.getSourceType())
                    .eqIfPresent(QlzgParamDO::getStatus, reqVO.getStatus())
                    .betweenIfPresent(QlzgParamDO::getCreateTime, reqVO.getCreateTime())
                    .orderByDesc(QlzgParamDO::getCreateTime)
                    .orderByDesc(QlzgParamDO::getId);
            if (reqVO.getPlatformLevel() == null) {
                applyVisibility(wrapper, tenantId);
            } else if (reqVO.getPlatformLevel()) {
                wrapper.isNull(QlzgParamDO::getTenantId);
            } else {
                wrapper.eq(QlzgParamDO::getTenantId, tenantId);
            }
            return selectPage(reqVO, wrapper);
        });
    }

}
