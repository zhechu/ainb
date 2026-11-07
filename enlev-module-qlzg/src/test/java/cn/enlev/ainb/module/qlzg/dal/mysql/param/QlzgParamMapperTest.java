package cn.enlev.ainb.module.qlzg.dal.mysql.param;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseDbUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.framework.QlzgDbUnitTestConfiguration;
import cn.enlev.ainb.module.qlzg.service.param.QlzgParamLookup;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgParamMapper} 的 DB 测试 —— 与 {@code QlzgCaseMapperTest} 同一条纪律的<b>第二份</b>
 *
 * <h3>🔴 为什么 {@code qlzg_case} 已经验过一遍，这里还要再验一遍</h3>
 * 因为「关拦截 + 显式写混合条件」这个处置是<b>按 Mapper 各自实现</b>的，
 * 两个 Mapper 之间没有任何共享代码可以一起错、也没有任何共享代码可以一起对。
 * {@code QlzgCaseMapperTest} 全绿而 {@code QlzgParamMapper} 漏掉
 * {@code OR tenant_id IS NULL}，是完全可能的 —— 而下一个人抄的正是前者。
 *
 * <p>🔴 两处的<b>失败后果不同</b>，所以不能只验一处：案例库泄漏的是别家机构花钱积累的
 * 成交案例；参数库泄漏的是别家机构的<b>内部测算口径</b>（{@code ORG_INTERNAL} 那一档，
 * 例如某机构自己统计出来的资本化率），而它一旦被另一家引用，
 * 报告里那句「依据为本机构历史统计」就是假的，R36 还判它「有依据」。
 *
 * <h3>🔴 为什么必须是 {@code BaseDbUnitTest} 而不是 Mockito</h3>
 * 要证的是「{@code (tenant_id = ? OR tenant_id IS NULL)} 这半个条件在不在」，
 * 而它是一个<b>生成的 SQL 片段</b>。Mock 出来的 Mapper 压根不生成 SQL，
 * 断言只能写成「verify 调用了 selectList」—— 那证明的是「代码跑到了那一行」，
 * 不是「查出来的行是对的」。这类测试全绿而生产泄漏，是<b>常见</b>的。
 *
 * <p>本类里有三条断言<b>只有真库能验</b>，Mockito 一条都验不了：
 * <ol>
 * <li>{@link #bothTenantsSeeThePlatformLevelParams()} —— 少了 {@code executeIgnore}，
 *     拦截器会在外层再拼一个 {@code tenant_id = A}，与本方法的
 *     {@code OR tenant_id IS NULL} 取交集之后平台级那一半被<b>消掉</b>；</li>
 * <li>{@link #nullRegionCodeRowsAreDeadRows()} —— {@code IN} 对 NULL 恒为假，
 *     这是 SQL 的三值逻辑，不是 Java 的；</li>
 * <li>{@link #effectiveUntilDefaultsToTheForeverSentinel()} —— DDL 的
 *     {@code DEFAULT '9999-12-31'} 与 {@code QlzgParamDO.EFFECTIVE_UNTIL_FOREVER}
 *     是同一个事实的两份拷贝，只有落一次库才知道它们还对不对得上。</li>
 * </ol>
 *
 * @author 走进新时代
 */
@Import(QlzgDbUnitTestConfiguration.class)
public class QlzgParamMapperTest extends BaseDbUnitTest {

    private static final Long TENANT_A = 121L;
    private static final Long TENANT_B = 122L;

    private static final String KEY = "capitalization_rate";
    private static final String CATEGORY = "RESIDENTIAL_MORTGAGE";
    private static final String INDUSTRY = "I71";
    private static final String DISTRICT = "330106";
    private static final LocalDate BASE_DATE = LocalDate.of(2026, 1, 1);

    /**
     * 🔴 用生产的 {@link QlzgParamLookup#regionLadder} 生成，<b>不在测试里手抄一份</b>：
     * 手抄的话「阶梯是四级」这件事就有两份拷贝，而本类要验的是 Mapper 按
     * {@code IN (阶梯)} 过滤 —— 阶梯本身对不对由 {@code QlzgParamLookupTest} 的
     * 七条用例管，这里不重复，也不允许它悄悄漂开
     */
    private static final List<String> LADDER = QlzgParamLookup.regionLadder(DISTRICT);

    @Resource
    private QlzgParamMapper paramMapper;

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ==================== 与 QlzgCaseMapperTest 同形的三条 ====================

    @Test
    @DisplayName("🔴 ① A 机构看不到 B 机构的内部参数（ORG_INTERNAL 那一档是私有资产）")
    void tenantACannotSeeTenantBsPrivateParams() {
        Long bParamId = insertPrivate(TENANT_B, "B 机构自己统计的资本化率");
        TenantContextHolder.setTenantId(TENANT_A);

        assertTrue(namesOf(candidates()).stream().noneMatch(n -> n.contains("B 机构")),
                "A 的候选集里绝不能出现 B 的内部参数");

        // 🔴 先证那一行真的在库里、而且 B 自己查得到：不证的话上面那条是【恒真】的，
        //    而恒真的断言比没有断言更坏 —— 它让「applyVisibility 整个被删掉」看起来像是通过
        TenantContextHolder.setTenantId(TENANT_B);
        assertEquals(List.of("B 机构自己统计的资本化率"),
                namesOf(paramMapper.selectLookupCandidates(TENANT_B, KEY, CATEGORY, LADDER, INDUSTRY, BASE_DATE)));
        assertNotNull(paramMapper.selectById(bParamId));
    }

    @Test
    @DisplayName("🔴 ② A、B 都能看到平台级参数（tenant_id IS NULL）——政府发布的基准地价对每家都是同一份")
    void bothTenantsSeeThePlatformLevelParams() {
        insertPlatform("杭州市基准地价（政府发布）", r -> r.setRegionCode("330100"));

        TenantContextHolder.setTenantId(TENANT_A);
        assertEquals(List.of("杭州市基准地价（政府发布）"), namesOf(candidates()), "A 应看到平台级参数");

        TenantContextHolder.setTenantId(TENANT_B);
        assertEquals(List.of("杭州市基准地价（政府发布）"), namesOf(candidates()), "B 应看到同一条");
        // 🔴 这一条同时守两个方向：
        //    ① 少了 applyVisibility 里的 .or().isNull(...) → 平台级参数一条也查不到，
        //       表现是「每个参数都报 PARAM_NOT_FOUND_ANY_LEVEL」，HTTP 200 无异常，
        //       评估师以为参数库是空的（§11.4 的冷启动全靠平台级参数）；
        //    ② 少了 TenantUtils.executeIgnore → 拦截器在外层拼 tenant_id = B，
        //       与本方法的 OR tenant_id IS NULL 取交集后平台级那一半被【消掉】，
        //       现象与 ① 一模一样，而两处代码看起来都「写了混合条件」
        // ⚠️ 这里【不】用 selectById 回读：它走拦截器，对 tenant_id IS NULL 的行恒返回 null，
        //    断言会假红。回读验证在夹具 insertPlatform 里做，那里关了拦截
    }

    @Test
    @DisplayName("🔴 ③ 普通 updateById 不能把机构内部参数升为平台级（tenantId=null 被忽略，不是被写入）")
    void ordinaryUpdateCannotPromoteAPrivateParamToPlatformLevel() {
        Long aParamId = insertPrivate(TENANT_A, "A 机构的内部参数");
        TenantContextHolder.setTenantId(TENANT_A);

        QlzgParamDO update = new QlzgParamDO();
        update.setId(aParamId);
        update.setParamName("只改名字");
        // 🔴 这一行就是「普通 update 想把它升为平台级」的那个动作。
        //    MyBatis-Plus 的默认字段策略是 NOT_NULL，所以 null 字段【不进 SET 子句】，
        //    tenant_id 保持原值 —— 这是结构性的保障，不是运气。
        //    升上去的后果：A 机构一份内部操作指引里的经验值，从此被【所有】机构的测算读到，
        //    而 R36 会判它「有依据」
        update.setTenantId(null);
        paramMapper.updateById(update);

        // 🔴 用 ignore 的读来回验：selectById 在 tenant_id 变成 NULL 之后就查不到了，
        //    那样断言会先撞在 assertNotNull 上，报的是「行还在」而不是真正的原因
        TenantContextHolder.setIgnore(true);
        try {
            QlzgParamDO after = paramMapper.selectById(aParamId);
            assertNotNull(after, "行还在");
            assertEquals(TENANT_A, after.getTenantId(),
                    "tenant_id 必须仍是 A，不能变成 NULL（NULL = 平台级，全平台可见）");
            assertEquals("只改名字", after.getParamName(), "名字改成功了，证明这次 update 真的执行了");
        } finally {
            TenantContextHolder.setIgnore(false);
        }
    }

    // ==================== 写入侧：不会静默产出平台级行 ====================

    @Test
    @DisplayName("🔴 正常 insert 由拦截器填当前租户——不会静默写成 tenant_id IS NULL 的平台级行")
    void ordinaryInsertLandsOnTheCurrentTenantNotNull() {
        TenantContextHolder.setTenantId(TENANT_A);

        // 🔴 DO 里刻意【不设】tenantId：生产代码就是这么写的（Service 不管这一列）。
        //    本表的 tenant_id 可空且【没有 DEFAULT】，所以拦截器不填的话插进去的就是 NULL ——
        //    即「A 机构刚录的内部参数立刻全平台可见」。它不报错：insert 成功、返回 200、
        //    列表里也看得见。发现它要等到 B 机构在自己的测算里用上了 A 的口径。
        //    🔴 这也正是本表【不能】加进 enlev.tenant.ignore-tables 的理由：
        //    那个开关是表级的，一开就同时关掉了 INSERT 的自动填充，
        //    结果是每一条新录入的参数都静默变成平台级
        QlzgParamDO row = row("刚录入的参数");
        paramMapper.insert(row);

        QlzgParamDO saved = paramMapper.selectById(row.getId());
        assertEquals(TENANT_A, saved.getTenantId(),
                "拦截器必须把 tenant_id 填成当前租户；填成 NULL 等于把内部参数泄漏给全平台");
    }

    @Test
    @DisplayName("🔴 effective_until 不填时落库是 9999-12-31——DDL 默认值与 Java 常量必须对得上")
    void effectiveUntilDefaultsToTheForeverSentinel() {
        TenantContextHolder.setTenantId(TENANT_A);
        // 🔴 夹具刻意【不设】effectiveUntil，让 DDL 的默认值生效
        QlzgParamDO row = row("长期有效的参数");
        assertNull(row.getEffectiveUntil(), "前提校验：夹具确实没设这一列");
        paramMapper.insert(row);

        QlzgParamDO saved = paramMapper.selectById(row.getId());
        // 🔴 两处不一致的表现是「一个长期有效的参数在某一天之后突然查不到了」，
        //    那一天正好是有人把其中一处改成 9999-12-30 的那天。
        //    ⚠️ 这条断言只在真库上有意义：DDL 的 DEFAULT 是数据库的行为，
        //    而 MyBatis-Plus 的 NOT_NULL 插入策略会把 null 字段整个从列清单里去掉，
        //    所以「默认值有没有生效」这件事压根不经过 Java
        assertEquals(QlzgParamDO.EFFECTIVE_UNTIL_FOREVER, saved.getEffectiveUntil());
    }

    // ==================== 维度①辖区 ====================

    @Test
    @DisplayName("🔴 辖区阶梯内四级全部召回，阶梯外的市一条不召回（IN 而不是等值）")
    void regionLadderRecallsAllFourLevelsAndNothingOutside() {
        TenantContextHolder.setTenantId(TENANT_A);
        assertEquals(List.of("330106", "330100", "330000", "000000"), LADDER,
                "前提校验：阶梯是区 → 市 → 省 → 全国四级");
        insertPrivate(TENANT_A, "区县级", r -> r.setRegionCode("330106"));
        insertPrivate(TENANT_A, "市级", r -> r.setRegionCode("330100"));
        insertPrivate(TENANT_A, "省级", r -> r.setRegionCode("330000"));
        insertPrivate(TENANT_A, "全国", r -> r.setRegionCode("000000"));
        // 🔴 330200 是宁波：与杭州同省，但不在 330106 的阶梯上。
        //    召回它的话，杭州的项目会用上宁波的基准地价，
        //    而两个数都是合法的、报告上都会渲染、R36 还判它「有依据」
        insertPrivate(TENANT_A, "邻市（不该召回）", r -> r.setRegionCode("330200"));

        assertEquals(List.of("区县级", "市级", "省级", "全国"), namesOf(candidates()));
    }

    @Test
    @DisplayName("🔴 region_code IS NULL 的行是【死行】：存得进去、看得见、任何测算都用不到")
    void nullRegionCodeRowsAreDeadRows() {
        TenantContextHolder.setTenantId(TENANT_A);
        Long deadRowId = insertPrivate(TENANT_A, "辖区留空的全国参数", r -> r.setRegionCode(null));

        assertNotNull(paramMapper.selectById(deadRowId), "行确实存进去了");
        assertTrue(candidates().isEmpty(),
                "🔴 IN 对 NULL 恒为假，所以这一行永远召回不到。"
                        + "录全国参数必须显式写 '000000'，不能留空 —— "
                        + "category_code / industry_code 用 NULL 表示通用，"
                        + "而 region_code 用字符串 '000000' 表示全国，两者【不一致】是 DDL 定的。"
                        + "处置是 I3-b 的录入校验（region_code 必填），"
                        + "🔴 不要在这里加 OR region_code IS NULL 「兼容」它：兼容之后这条死行会突然生效，"
                        + "而它的 source_type / basis 当初是按「反正用不到」的心态填的");
    }

    // ==================== 维度②品类与行业：两个相反的失败方向 ====================

    @Test
    @DisplayName("🔴 品类：精确匹配与通用（NULL）两半都要在，别的品类不在")
    void categoryMatchesExactAndGenericButNotOtherCategories() {
        TenantContextHolder.setTenantId(TENANT_A);
        insertPrivate(TENANT_A, "本品类", r -> r.setCategoryCode(CATEGORY));
        // 🔴 通用参数：例如「无风险利率」对所有品类都是同一个数，不该按品类各存一份
        insertPrivate(TENANT_A, "通用", r -> r.setCategoryCode(null));
        insertPrivate(TENANT_A, "别的品类（不该召回）", r -> r.setCategoryCode("COMMERCIAL_MORTGAGE"));

        assertEquals(List.of("本品类", "通用"), namesOf(candidates()));
        // 🔴🔴 少写 .or().isNull(...) 与少写 .eq(...) 是【两个相反方向】的错，
        //    所以一条断言不够、必须两半都在同一条断言里：
        //    ① 只留 .eq(...) → 「通用」消失：只录了通用参数的那一档全部报
        //       PARAM_NOT_FOUND_ANY_LEVEL，而评估师翻遍参数库明明看得见它；
        //    ② 只留 .isNull(...) → 「本品类」消失：机构自己录的那一版永远用不上，
        //       静默落到通用值上。两个数都合法、报告都渲染、R36 还判「有依据」——
        //       这是三个失败方向里最坏的一个，因为它连一句警告都没有
    }

    @Test
    @DisplayName("🔴 品类为空时只召回通用那一半（不是「不按品类过滤」）")
    void blankCategoryCodeDegradesToTheGenericHalfOnly() {
        TenantContextHolder.setTenantId(TENANT_A);
        insertPrivate(TENANT_A, "本品类", r -> r.setCategoryCode(CATEGORY));
        insertPrivate(TENANT_A, "通用", r -> r.setCategoryCode(null));

        assertEquals(List.of("通用"), namesOf(paramMapper.selectLookupCandidates(
                TENANT_A, KEY, null, LADDER, INDUSTRY, BASE_DATE)));
        assertEquals(List.of("通用"), namesOf(paramMapper.selectLookupCandidates(
                TENANT_A, KEY, "", LADDER, INDUSTRY, BASE_DATE)), "空串与 null 必须同口径");
        // 🔴 生产上走不到这两条：QlzgParamServiceImpl#lookupParam 把 categoryCode 定为必填
        //    （没有品类就没有 param_schema 可以校验参数键）。钉住它是为了 Mapper 自己的契约：
        //    「空 = 只查通用那一半」写在 javadoc 上，而没被测试钉住的 javadoc 迟早会漂
    }

    @Test
    @DisplayName("🔴 行业：精确匹配与全行业（NULL）两半都要在，别的行业不在")
    void industryMatchesExactAndAllIndustryButNotOtherIndustries() {
        TenantContextHolder.setTenantId(TENANT_A);
        insertPrivate(TENANT_A, "本行业", r -> r.setIndustryCode(INDUSTRY));
        insertPrivate(TENANT_A, "全行业", r -> r.setIndustryCode(null));
        insertPrivate(TENANT_A, "别的行业（不该召回）", r -> r.setIndustryCode("I72"));

        assertEquals(List.of("本行业", "全行业"), namesOf(candidates()));
        // 🔴 与品类同一条纪律，两个方向都要在：少了 .or().isNull(...) → 全行业那一档消失；
        //    少了 .eq(...) → 机构按行业细分录的那一版永远用不上
    }

    // ==================== 维度③时点 ====================

    @Test
    @DisplayName("🔴 时点窗口两头都判：还没生效的明年版不被今年用掉，已过期的旧版也不召回")
    void timeWindowExcludesNotYetEffectiveAndExpiredVersions() {
        TenantContextHolder.setTenantId(TENANT_A);
        insertPrivate(TENANT_A, "当前有效", r -> r.setEffectiveFrom(LocalDate.of(2024, 1, 1)));
        // 🔴 只判 effective_until 的话，这一行会被 2026 年的报告用掉 ——
        //    而它是 2027 年才发布的那一版基准地价，提前用了一年，
        //    报告上看不出任何异常（数字合法、依据齐全）
        insertPrivate(TENANT_A, "还没生效（不该召回）", r -> r.setEffectiveFrom(LocalDate.of(2027, 1, 1)));
        // 🔴 只判 effective_from 的话，这一行会被用掉 —— 基准地价三年一更，
        //    用错版本是常见退单原因（脚本 03 的列注释原话）
        insertPrivate(TENANT_A, "已过期（不该召回）", r -> {
            r.setEffectiveFrom(LocalDate.of(2020, 1, 1));
            r.setEffectiveUntil(LocalDate.of(2023, 12, 31));
        });

        assertEquals(List.of("当前有效"), namesOf(candidates()));
    }

    @Test
    @DisplayName("🔴 effective_from 为 NULL = 不限起始，不是「不生效」")
    void nullEffectiveFromMeansNoLowerBound() {
        TenantContextHolder.setTenantId(TENANT_A);
        // 🔴 准则给的系数（例如某类修正系数）没有发布日，录入时这一列就是空的。
        //    写成 effective_from >= baseDate 的话，它会被判成「还没生效」而永远查不到，
        //    而报错是 PARAM_NOT_FOUND_ANY_LEVEL —— 评估师看不出原因是自己没填生效日
        insertPrivate(TENANT_A, "不限起始", r -> r.setEffectiveFrom(null));

        assertEquals(List.of("不限起始"), namesOf(candidates()));
    }

    @Test
    @DisplayName("🔴 baseDate 为 null 时时点维度【整个不参与】，不是「查不到」")
    void nullBaseDateDisablesTheTimeDimensionEntirely() {
        TenantContextHolder.setTenantId(TENANT_A);
        insertPrivate(TENANT_A, "还没生效", r -> r.setEffectiveFrom(LocalDate.of(2027, 1, 1)));
        insertPrivate(TENANT_A, "已过期", r -> {
            r.setEffectiveFrom(LocalDate.of(2020, 1, 1));
            r.setEffectiveUntil(LocalDate.of(2023, 12, 31));
        });

        assertEquals(2, paramMapper.selectLookupCandidates(
                        TENANT_A, KEY, CATEGORY, LADDER, INDUSTRY, null).size(),
                "🔴 项目还没定基准日时，若把 null 当成「查不到」，表现是【每一个】参数都报 "
                        + "PARAM_NOT_FOUND_ANY_LEVEL，而评估师看不出原因是基准日没填");
        assertTrue(candidates().isEmpty(), "给了基准日，这两行都被时点窗口挡掉（对照）");
        // ⚠️ 取回来的可能是过期版本，这件事【必须让评估师看见】：
        //    QlzgParamLookup.Result#baseDateApplied 会把它写进 fallbackPath
        //    （「未定评估基准日，时点维度未参与」），而那段文本要进 qlzg_provenance.locator
    }

    // ==================== 参数键与状态 ====================

    @Test
    @DisplayName("🔴 别的 param_key 一条不召回——拼错一个字母得到的是空集而不是报错")
    void otherParamKeysAreNotRecalled() {
        TenantContextHolder.setTenantId(TENANT_A);
        insertPrivate(TENANT_A, "折现率（别的键）", r -> r.setParamKey("discount_rate"));

        assertTrue(candidates().isEmpty(),
                "🔴 param_key 是【开放字典】，拼错不会报错。所以 Service 必须先按品类的 "
                        + "param_schema 校验过 key（PARAM_KEY_NOT_DECLARED），"
                        + "否则「参数没录」与「参数名打错了」在界面上是同一句话");
    }

    @Test
    @DisplayName("🔴 停用的参数不召回：停用不是删除，已冻结的历史快照仍指着这一行")
    void disabledParamsAreNotRecalled() {
        TenantContextHolder.setTenantId(TENANT_A);
        insertPrivate(TENANT_A, "启用", r -> r.setStatus(QlzgParamDO.STATUS_ENABLED));
        insertPrivate(TENANT_A, "停用（不该召回）", r -> r.setStatus(QlzgParamDO.STATUS_DISABLED));

        assertEquals(List.of("启用"), namesOf(candidates()));
        // 🔴 停用而不是删除：qlzg_param_snapshot.param_id 指着这一行，
        //    删了之后那份快照就无法自解释，而它要撑 15/30 年（法第 29 条）
    }

    @Test
    @DisplayName("⚠️ 逻辑删除的参数不召回")
    void logicallyDeletedParamsAreNotRecalled() {
        Long alive = insertPrivate(TENANT_A, "还在");
        Long deleted = insertPrivate(TENANT_A, "已删");
        TenantContextHolder.setTenantId(TENANT_A);
        paramMapper.deleteById(deleted);

        assertEquals(List.of(alive), candidates().stream().map(QlzgParamDO::getId).toList());
    }

    // ==================== 入参与顺序 ====================

    @Test
    @DisplayName("🔴 空 param_key 或空阶梯直接返回空列表，不发查询")
    void blankKeyOrEmptyLadderReturnsEmptyWithoutQuerying() {
        TenantContextHolder.setTenantId(TENANT_A);
        insertPrivate(TENANT_A, "任意参数");

        assertTrue(paramMapper.selectLookupCandidates(TENANT_A, null, CATEGORY, LADDER, INDUSTRY, BASE_DATE)
                .isEmpty(), "param_key 为 null");
        assertTrue(paramMapper.selectLookupCandidates(TENANT_A, "  ", CATEGORY, LADDER, INDUSTRY, BASE_DATE)
                .isEmpty(), "param_key 为空白串");
        // 🔴 这两条同时证了「没发查询」：MP 的 in(col, 空集合) 要么拼出 IN ()（SQL 语法错误、抛异常），
        //    要么整个跳过 region 条件 —— 后者更坏，它会把【所有辖区】的同名参数都召回，
        //    于是杭州的项目静默用上了宁波的基准地价。返回空列表说明守卫在 executeIgnore 之前
        assertTrue(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY, null, INDUSTRY, BASE_DATE)
                .isEmpty(), "阶梯为 null");
        assertTrue(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY, List.of(), INDUSTRY, BASE_DATE)
                .isEmpty(), "阶梯为空集合");
    }

    @Test
    @DisplayName("🔴 候选集顺序是 id 升序——确定性，不是优先级（优先级在 QlzgParamLookup 里）")
    void candidateOrderIsIdAscending() {
        TenantContextHolder.setTenantId(TENANT_A);
        insertPrivate(TENANT_A, "第一条", r -> r.setRegionCode("000000"));
        insertPrivate(TENANT_A, "第二条", r -> r.setRegionCode("330000"));
        insertPrivate(TENANT_A, "第三条", r -> r.setRegionCode("330100"));

        assertEquals(List.of("第一条", "第二条", "第三条"), namesOf(candidates()));
        assertEquals(namesOf(candidates()), namesOf(candidates()), "两次跑逐条相同");
        // 🔴 顺序【刻意不是】具体度降序：真正的排序在 QlzgParamLookup 里，
        //    因为只有 Java 侧排得出「回退到了哪一级」这句话，
        //    而 §11.3.1 要求它写进 qlzg_provenance.locator。
        //    ⚠️ 本条能抓到的是「把 ASC 改成 DESC」，抓不到「把 ORDER BY 整个删掉」——
        //    H2 上没有索引，删了也按插入序返回。后者只能在真库上靠 EXPLAIN 验
    }

    // ==================== 夹具 ====================

    private List<QlzgParamDO> candidates() {
        return paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY, LADDER, INDUSTRY, BASE_DATE);
    }

    private static List<String> namesOf(List<QlzgParamDO> rows) {
        return rows.stream().map(QlzgParamDO::getParamName).toList();
    }

    private Long insertPrivate(Long tenantId, String paramName) {
        return insertPrivate(tenantId, paramName, r -> {
        });
    }

    private Long insertPrivate(Long tenantId, String paramName, Consumer<QlzgParamDO> tweak) {
        TenantContextHolder.setTenantId(tenantId);
        QlzgParamDO row = row(paramName);
        tweak.accept(row);
        paramMapper.insert(row);
        return row.getId();
    }

    /**
     * 🔴 插一条 {@code tenant_id IS NULL} 的平台级行
     *
     * <p>必须用 {@code TenantContextHolder.setIgnore(true)}：不关拦截器的话，
     * 拦截器会把这一列填成当前租户，插进去的就不是平台级行了 ——
     * 而测试仍然会「通过」，因为它随后用同一个租户去查，查得到。
     * 那正是 {@link #bothTenantsSeeThePlatformLevelParams()} 要防的假绿。
     */
    private Long insertPlatform(String paramName, Consumer<QlzgParamDO> tweak) {
        QlzgParamDO row = row(paramName);
        // 🔴 平台级参数的来源类型是政府发布 / 准则规范，不是机构内部：
        //    只有 ORG_INTERNAL 那一档的取值是「这家机构自己的」判断
        row.setSourceType(QlzgParamSourceTypeEnum.GOVERNMENT.getType());
        tweak.accept(row);
        TenantContextHolder.setIgnore(true);
        try {
            paramMapper.insert(row);
            // 🔴 必须【回读】来验，不能断言 row.getTenantId()：
            //    拦截器改的是 SQL 里的列值，不会回写进 DO，
            //    所以 row.getTenantId() 恒为 null —— 那条断言是【恒真】的
            assertNull(paramMapper.selectById(row.getId()).getTenantId(),
                    "平台级参数的 tenant_id 必须真的是 NULL（回读验证，不是看 DO 上的字段）");
        } finally {
            TenantContextHolder.setIgnore(false);
        }
        return row.getId();
    }

    /**
     * 🔴 三个 NOT NULL 列（{@code param_key} / {@code param_name} / {@code source_type}）都给值，
     * 而 {@code effective_until} 与 {@code tenant_id} <b>刻意不设</b> ——
     * 前者要验 DDL 的默认值（{@link #effectiveUntilDefaultsToTheForeverSentinel()}），
     * 后者要验拦截器的自动填充（{@link #ordinaryInsertLandsOnTheCurrentTenantNotNull()}）
     */
    private QlzgParamDO row(String paramName) {
        QlzgParamDO row = new QlzgParamDO();
        row.setParamKey(KEY);
        row.setParamName(paramName);
        row.setCategoryCode(CATEGORY);
        row.setRegionCode(DISTRICT);
        row.setIndustryCode(INDUSTRY);
        // 🔴 decimal(24,8)：资本化率这类小数参数存 0.0550 而不是 5.5，
        //    单位是 % 时「库里存小数、界面显示百分数」（QlzgParamSchemaItem#storesFraction）
        row.setValueNum(new BigDecimal("0.0550"));
        row.setUnit("%");
        row.setSourceType(QlzgParamSourceTypeEnum.ORG_INTERNAL.getType());
        row.setCanBeBlockRule(QlzgParamDO.CAN_BE_BLOCK_RULE_YES);
        row.setStatus(QlzgParamDO.STATUS_ENABLED);
        return row;
    }

}
