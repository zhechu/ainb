package cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseDbUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCasePageReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.framework.QlzgDbUnitTestConfiguration;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseFingerprint;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgCaseMapper} 的 DB 测试 —— 脚本 03 约定 2 要求的<b>三条必做单测</b>在这里
 *
 * <h3>🔴 为什么必须是 {@code BaseDbUnitTest} 而不是 Mockito</h3>
 * 这三条要证的是「{@code (tenant_id = ? OR tenant_id IS NULL)} 这半个条件在不在」，
 * 而它是一个<b>生成的 SQL 片段</b>。Mock 出来的 Mapper 压根不生成 SQL，
 * 断言只能写成「verify 调用了 selectList」—— 那证明的是「代码跑到了那一行」，
 * 不是「查出来的行是对的」。这类测试全绿而生产泄漏，是<b>常见</b>的。
 *
 * <p>🔴 而且 {@code qlzg_case} 是全仓 48 张表里<b>只有三张</b> {@code tenant_id} 可空的表之一
 * （另两张是 {@code qlzg_param} 与 I15 的 {@code qlzg_comparable_company}）。「可空」这个形状
 * 只有在真库上才存在：H2 的 DDL 照抄了 {@code DEFAULT NULL}，
 * 而 {@code uk_tenant_fingerprint} 里「NULL 互不冲突」那条语义
 * 也只有真索引能验（见 {@link #sharedRowsAreNotConstrainedByTheFingerprintUniqueKey()}）。
 *
 * <h3>🔴 三条必做单测分别是哪三条</h3>
 * <ol>
 * <li>{@link #tenantACannotSeeTenantBsPrivateCases()} —— A 看不到 B 的私有；</li>
 * <li>{@link #bothTenantsSeeTheSharedLibrary()} —— 两者都能看到共享；</li>
 * <li>{@link #ordinaryUpdateCannotPromoteAPrivateCaseToShared()} —— A 不能用普通 update 升为共享。</li>
 * </ol>
 * 第 ①② 条守的是<b>两个相反方向</b>的错：只做 ① 的话，
 * 「为了不漏，把 {@code OR tenant_id IS NULL} 删掉」这个改法会让测试更绿 ——
 * 共享库整个消失，而那是产品不可用（§11.4 冷启动全靠共享库）。
 * 只做 ② 的话，「把混合条件写成 {@code executeIgnore} 但不加条件」也全绿 ——
 * 那是跨租户泄漏。
 *
 * @author 走进新时代
 */
@Import(QlzgDbUnitTestConfiguration.class)
public class QlzgCaseMapperTest extends BaseDbUnitTest {

    private static final Long TENANT_A = 121L;
    private static final Long TENANT_B = 122L;
    private static final String CASE_KIND = "REAL_ESTATE_TRANSACTION";

    @Resource
    private QlzgCaseMapper caseMapper;

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ==================== 约定 2 的三条必做单测 ====================

    @Test
    @DisplayName("🔴 约定2① A 机构看不到 B 机构的私有案例（三个读方法都要验）")
    void tenantACannotSeeTenantBsPrivateCases() {
        Long bCaseId = insertCase(TENANT_B, "B 机构的私有案例", "330100", "住宅", "出让");

        TenantContextHolder.setTenantId(TENANT_A);

        // 🔴 三个读方法各验一次，而不是只验一个：
        //    它们的可见性条件都来自同一个 applyVisibility，但【调用它】是各自的事。
        //    漏掉一个的现象是「详情页说案例不存在、召回却能召到它」，
        //    而这两句话出现在同一个界面上时，没人会怀疑是 Mapper 少了一处。
        assertNull(caseMapper.selectVisibleById(TENANT_A, bCaseId), "A 不应看到 B 的私有案例");
        assertTrue(caseMapper.selectRecallCandidates(TENANT_A, CASE_KIND, "330100", "住宅", "出让", 0)
                        .stream().noneMatch(c -> c.getId().equals(bCaseId)),
                "A 的召回不应包含 B 的私有案例");
        assertEquals(0L, caseMapper.countByFingerprint(TENANT_A, fingerprintOf(bCaseId), null),
                "A 的指纹查重不应命中 B 的私有案例");
    }

    @Test
    @DisplayName("🔴 约定2② A、B 都能看到平台共享案例（tenant_id IS NULL）")
    void bothTenantsSeeTheSharedLibrary() {
        Long sharedId = insertSharedCase("平台共享案例", "330100", "住宅", "出让");

        TenantContextHolder.setTenantId(TENANT_A);
        assertNotNull(caseMapper.selectVisibleById(TENANT_A, sharedId), "A 应看到共享案例");
        assertEquals(1, caseMapper.selectRecallCandidates(TENANT_A, CASE_KIND, "330100", "住宅", "出让", 0)
                .stream().filter(c -> c.getId().equals(sharedId)).count(), "A 的召回应包含共享案例");

        TenantContextHolder.setTenantId(TENANT_B);
        assertNotNull(caseMapper.selectVisibleById(TENANT_B, sharedId), "B 应看到同一条共享案例");
        assertEquals(1, caseMapper.selectRecallCandidates(TENANT_B, CASE_KIND, "330100", "住宅", "出让", 0)
                .stream().filter(c -> c.getId().equals(sharedId)).count(), "B 的召回应包含共享案例");
    }

    @Test
    @DisplayName("🔴 约定2③ 普通 updateById 不能把私有案例升为共享（tenantId=null 被忽略，不是被写入）")
    void ordinaryUpdateCannotPromoteAPrivateCaseToShared() {
        Long aCaseId = insertCase(TENANT_A, "A 机构的私有案例", "330100", "住宅", "出让");

        TenantContextHolder.setTenantId(TENANT_A);
        QlzgCaseDO update = new QlzgCaseDO();
        update.setId(aCaseId);
        update.setRemark("只改备注");
        // 🔴 这一行就是「普通 update 想把它升为共享」的那个动作。
        //    MyBatis-Plus 的默认字段策略是 NOT_NULL，所以 null 字段【不进 SET 子句】，
        //    tenant_id 保持原值 —— 这是结构性的保障，不是运气。
        update.setTenantId(null);
        caseMapper.updateById(update);

        // 🔴 用【跨租户】的读来验，因为 selectVisibleById 在 tenant_id 变成 NULL 之后
        //    依然能查到（共享行对所有机构可见）—— 用它验的话，「升级成功」与
        //    「升级失败」两种情况都返回非 null，断言恒真。
        QlzgCaseDO after = caseMapper.selectById(aCaseId);
        assertNotNull(after, "行还在");
        assertEquals(TENANT_A, after.getTenantId(),
                "tenant_id 必须仍是 A，不能变成 NULL（NULL = 全平台共享）");
        assertEquals("只改备注", after.getRemark(), "备注改成功了，证明这次 update 真的执行了");
    }

    // ==================== 写入侧：不会静默产出共享行 ====================

    @Test
    @DisplayName("🔴 正常 insert 由拦截器填当前租户——不会静默写成 tenant_id IS NULL 的共享行")
    void ordinaryInsertLandsOnTheCurrentTenantNotNull() {
        TenantContextHolder.setTenantId(TENANT_A);

        // 🔴 DO 里刻意【不设】tenantId：生产代码就是这么写的（Service 不管这一列）。
        //    本表的 tenant_id 可空且【没有 DEFAULT】，所以拦截器不填的话，
        //    插进去的就是 NULL —— 即「A 机构刚录的案例立刻全平台可见」。
        //    它不报错：insert 成功、返回 200、列表里也看得见。
        //    发现它要等到 B 机构在召回里看到一条不属于自己的案例。
        QlzgCaseDO row = newRow("刚录入的案例", "330100", "住宅", "出让");
        caseMapper.insert(row);

        QlzgCaseDO saved = caseMapper.selectById(row.getId());
        assertEquals(TENANT_A, saved.getTenantId(),
                "拦截器必须把 tenant_id 填成当前租户；填成 NULL 等于把私有案例泄漏给全平台");
    }

    // ==================== 指纹唯一键的 NULL 语义 ====================

    @Test
    @DisplayName("🔴 共享行不受 uk_tenant_fingerprint 约束（唯一索引里 NULL 互不冲突），且不挡住本机构自己存一份")
    void sharedRowsAreNotConstrainedByTheFingerprintUniqueKey() {
        TenantContextHolder.setTenantId(TENANT_A);

        // 🔴 三条共享行、同一个指纹。这不是脏数据，是想要的语义：
        //    同一条案例可以被三个渠道各自独立录入到共享库，
        //    它们各有各的录入人与佐证文件，是三条独立的证据链。
        String fp = QlzgCaseFingerprint.of(newRowWith("万科城市花园", "XX路1号",
                LocalDate.of(2026, 3, 1), new BigDecimal("3000000")));
        assertNotNull(fp, "四个字段齐全，指纹不应为 null");
        insertSharedCaseWithFingerprint(fp);
        insertSharedCaseWithFingerprint(fp);
        Long third = insertSharedCaseWithFingerprint(fp);

        TenantContextHolder.setTenantId(TENANT_B);
        assertNotNull(caseMapper.selectVisibleById(TENANT_B, third),
                "三条都插进去了（唯一键没有拦），且 B 看得见");

        // 🔴🔴 这两条断言曾经是 3L，那是把一个真 bug 钉住了。
        //    查重口径必须与 uk_tenant_fingerprint 一致（只查本租户），理由是三条：
        //    ① 共享库里已有的那一条不该挡住 B 机构自己再存一份 —— 那两条是
        //       两条【独立的证据链】，各有各的 entered_by / entered_at / evidence_file_id，
        //       而 R47 的披露文本【逐字引用】前两者，于是它们在报告里是两段不同的文字；
        //    ② 按可见范围查重会让 QlzgCaseRecallServiceImpl#dedupByFingerprint
        //       永远收不到两条同指纹的行（单个租户内唯一键已经排除了这种可能，
        //       所以那两条只能是「一条私有 + 一条共享」）—— 那个方法成了死代码，
        //       而两处都不报错：召回照跑、条数照报；
        //    ③ §11.4 的冷启动全靠共享库。按可见范围查重等于规定
        //       「共享库里有过的案例，机构不能再自己留证据」，
        //       而导入那 200 条会被标成「跳过」，B 库里一条都没有，
        //       报告里的披露却要去引用一条不是 B 录入的行。
        assertEquals(0L, caseMapper.countByFingerprint(TENANT_B, fp, null),
                "共享行不参与查重");
        assertTrue(caseMapper.selectExistingFingerprints(TENANT_B, List.of(fp)).isEmpty(),
                "批量查重必须与单条查重同一个口径——两处不一致的话，"
                        + "同一条案例「手动录入被拒、批量导入却通过」");
    }

    @Test
    @DisplayName("🔴 批量指纹查重只命中本机构的行；入参里的重复与空白会被剔掉")
    void selectExistingFingerprintsIsTenantScopedAndToleratesJunk() {
        String aFp = QlzgCaseFingerprint.of(newRowWith("万科城市花园", "XX路1号",
                LocalDate.of(2026, 3, 1), new BigDecimal("3000000")));
        String bFp = QlzgCaseFingerprint.of(newRowWith("保利天悦", "YY路2号",
                LocalDate.of(2026, 4, 1), new BigDecimal("5000000")));
        insertCaseWithFingerprint(TENANT_A, aFp);
        insertCaseWithFingerprint(TENANT_B, bFp);

        TenantContextHolder.setTenantId(TENANT_A);
        assertEquals(Set.of(aFp), caseMapper.selectExistingFingerprints(TENANT_A, List.of(aFp, bFp)),
                "🔴 B 的私有指纹绝不能命中：命中的话导入会把 B 的案例标成「已存在，跳过」，"
                        + "而 A 库里压根没有它 —— A 于是少了一条案例，且没有任何一处报错");
        assertEquals(1L, caseMapper.countByFingerprint(TENANT_A, aFp, null),
                "本机构自己的那条要能查到，否则导入 20000 条会全部入库、"
                        + "再一条条撞唯一键（§11.2.3 要的是「标跳过」而不是「行级失败」）");

        // 🔴 入参里的重复：20000 行的文件里同一条抄两遍很常见
        //    （评估师从两个来源各拿了一份），不去重就是拿两倍的参数量查同一个答案。
        // ⚠️ 空白必须剔掉：留着会拼出 col IN (NULL)，那在 SQL 里恒为假 ——
        //    不报错，只是白跑一趟，而「算不出指纹的行不参与去重」这条口径
        //    也会被悄悄改成「参与，且恒不命中」
        assertEquals(Set.of(aFp), caseMapper.selectExistingFingerprints(TENANT_A,
                Arrays.asList(aFp, aFp, null, "", "   ")));
        assertTrue(caseMapper.selectExistingFingerprints(TENANT_A, List.of()).isEmpty());
        assertTrue(caseMapper.selectExistingFingerprints(TENANT_A, null).isEmpty());
        assertTrue(caseMapper.selectExistingFingerprints(TENANT_A, Arrays.asList(null, "  ")).isEmpty(),
                "全是空白时不发查询");
    }

    @Test
    @DisplayName("🔴 同一机构内同指纹的第二条会撞唯一键——这是「行级跳过」而不是「整批失败」的前提")
    void sameTenantSameFingerprintCollidesOnTheUniqueKey() {
        TenantContextHolder.setTenantId(TENANT_A);
        QlzgCaseDO first = newRowWith("万科城市花园", "XX路1号",
                LocalDate.of(2026, 3, 1), new BigDecimal("3000000"));
        first.setFingerprint(QlzgCaseFingerprint.of(first));
        caseMapper.insert(first);

        QlzgCaseDO second = newRowWith("万科城市花园", "XX路1号",
                LocalDate.of(2026, 3, 1), new BigDecimal("3000000"));
        second.setFingerprint(QlzgCaseFingerprint.of(second));

        assertEquals(first.getFingerprint(), second.getFingerprint(),
                "🔴 价格写成 3000000 与 3000000.00 也必须同指纹，否则最常见的重复来源拦不住");
        // 🔴 这里【不断言抛异常】：H2 与 MySQL 抛的类型不同
        //    （H2 是 JdbcSQLIntegrityConstraintViolationException，MySQL 经 MP 包成
        //    DuplicateKeyException），断言具体类型会让这条测试只在一种库上有意义。
        //    要证的是「唯一键真的建了」，所以只证它拦下来了。
        boolean collided;
        try {
            caseMapper.insert(second);
            collided = false;
        } catch (RuntimeException e) {
            collided = true;
        }
        assertTrue(collided, "同机构同指纹的第二条必须撞唯一键——"
                + "撞不到说明 uk_tenant_fingerprint 没建，导入 200 条会全部入库");
    }

    // ==================== 召回硬过滤 ====================

    @Test
    @DisplayName("🔴 前三层硬过滤生效：城市 / 用途 / 权利性质")
    void recallAppliesTheThreeHardLayers() {
        TenantContextHolder.setTenantId(TENANT_A);
        insertCase(TENANT_A, "命中：同城同用途同权利性质", "330100", "住宅", "出让");
        insertCase(TENANT_A, "不命中：别的城市", "310100", "住宅", "出让");
        insertCase(TENANT_A, "不命中：别的用途", "330100", "商业", "出让");
        // 🔴 划拨地的价格口径与出让地差 30%–50%，这一层过滤错一次，
        //    评估值就系统性偏差，而报告上看不出任何异常
        insertCase(TENANT_A, "不命中：划拨", "330100", "住宅", "划拨");

        List<QlzgCaseDO> hits = caseMapper.selectRecallCandidates(
                TENANT_A, CASE_KIND, "330100", "住宅", "出让", 0);

        assertEquals(1, hits.size(), "只有同城 + 同用途 + 同权利性质的一条应被召回");
        assertEquals("命中：同城同用途同权利性质", hits.get(0).getRemark());
    }

    @Test
    @DisplayName("🔴 权利性质未填的案例在划拨召回里被排除——宁可少一条走 R48，不要口径不明的一条")
    void recallExcludesCasesWithUnknownRightType() {
        TenantContextHolder.setTenantId(TENANT_A);
        insertCase(TENANT_A, "权利性质未填", "330100", "住宅", null);

        assertEquals(0, caseMapper.selectRecallCandidates(
                        TENANT_A, CASE_KIND, "330100", "住宅", "划拨", 0).size(),
                "NULL = '划拨' 在 SQL 里为假，所以未填权利性质的案例不会被划拨召回命中");
    }

    @Test
    @DisplayName("🔴 硬过滤参数为空时【跳过该层】，不是拼一个 col = NULL（那会召回 0 条并触发闸 B）")
    void blankHardFiltersAreSkippedNotRenderedAsEqualsNull() {
        TenantContextHolder.setTenantId(TENANT_A);
        insertCase(TENANT_A, "标的没填用途也能被召回", "330100", "住宅", "出让");

        // 🔴 传 null / 空串两种形态各验一次：调用方（召回器）拿到的是标的的 attrs，
        //    里面既可能是 null（键不存在）也可能是 ""（前端清空了输入框）
        assertEquals(1, caseMapper.selectRecallCandidates(
                        TENANT_A, CASE_KIND, "330100", null, null, 0).size(),
                "用途与权利性质为 null 时应跳过这两层，而不是召回 0 条");
        assertEquals(1, caseMapper.selectRecallCandidates(
                        TENANT_A, CASE_KIND, "330100", "", "", 0).size(),
                "空串与 null 必须同口径");
    }

    @Test
    @DisplayName("🔴 case_kind 为空时返回空列表——住宅抵押的案例绝不能被商业抵押的项目召回")
    void blankCaseKindRecallsNothing() {
        TenantContextHolder.setTenantId(TENANT_A);
        insertCase(TENANT_A, "任意案例", "330100", "住宅", "出让");

        assertEquals(0, caseMapper.selectRecallCandidates(
                        TENANT_A, null, "330100", "住宅", "出让", 0).size(),
                "case_kind 为空时【不能】退化成「不按品类过滤」——那不是召回变宽，是召回变错");
        assertEquals(0, caseMapper.selectRecallCandidates(
                TENANT_A, "  ", "330100", "住宅", "出让", 0).size(), "空白串同口径");
    }

    @Test
    @DisplayName("🔴 召回顺序是确定性的：成交日期降序 + id 降序（截断到哪 N 条不能取决于执行计划）")
    void recallOrderIsDeterministic() {
        TenantContextHolder.setTenantId(TENANT_A);
        insertCaseOnDate(TENANT_A, "旧的", LocalDate.of(2024, 1, 10));
        insertCaseOnDate(TENANT_A, "新的", LocalDate.of(2026, 5, 20));
        insertCaseOnDate(TENANT_A, "中间的", LocalDate.of(2025, 8, 1));

        List<QlzgCaseDO> first = caseMapper.selectRecallCandidates(
                TENANT_A, CASE_KIND, "330100", "住宅", "出让", 0);
        List<QlzgCaseDO> second = caseMapper.selectRecallCandidates(
                TENANT_A, CASE_KIND, "330100", "住宅", "出让", 0);

        assertEquals(List.of("新的", "中间的", "旧的"),
                first.stream().map(QlzgCaseDO::getRemark).toList());
        // 🔴 D5「同输入两次跑结果一致」在召回这一层的落点：
        //    若顺序不确定，limit 200 截断到哪 200 条就随执行计划变，
        //    表现是「案例列表刷新一下就变了」，而没人会怀疑到 ORDER BY 上
        assertEquals(first.stream().map(QlzgCaseDO::getId).toList(),
                second.stream().map(QlzgCaseDO::getId).toList(), "两次召回的顺序必须逐条相同");
    }

    @Test
    @DisplayName("🔴 limit 被夹到上限，且 0 / 负数落到默认上限而不是「不限制」")
    void recallLimitIsClamped() {
        TenantContextHolder.setTenantId(TENANT_A);
        for (int i = 0; i < 5; i++) {
            insertCaseOnDate(TENANT_A, "案例" + i, LocalDate.of(2026, 1, 1).plusDays(i));
        }

        assertEquals(2, caseMapper.selectRecallCandidates(
                TENANT_A, CASE_KIND, "330100", "住宅", "出让", 2).size(), "显式 limit 生效");
        assertEquals(5, caseMapper.selectRecallCandidates(
                TENANT_A, CASE_KIND, "330100", "住宅", "出让", 0).size(), "0 落到默认上限");
        assertEquals(5, caseMapper.selectRecallCandidates(
                TENANT_A, CASE_KIND, "330100", "住宅", "出让", -1).size(),
                "🔴 负数不能拼成 LIMIT -1（那是 SQL 语法错误，会抛异常而不是返回全部）");
    }

    // ==================== 小区名补全 ====================

    @Test
    @DisplayName("🔴 小区名补全跨私有 + 共享，去重，且空关键字返回空（不做拖库）")
    void communityNameSuggestionsSpanPrivateAndShared() {
        TenantContextHolder.setTenantId(TENANT_A);
        insertCaseWithCommunity(TENANT_A, "万科城市花园");
        insertCaseWithCommunity(TENANT_A, "万科城市花园");   // 🔴 同名两条，补全里只应出现一次
        insertCaseWithCommunity(TENANT_A, "万科城市之光");
        insertSharedCaseWithCommunity("万科翡翠公园");        // 共享库里的
        insertCaseWithCommunity(TENANT_B, "万科 B 机构私有");  // 🔴 B 的私有，A 不应看到

        List<String> hits = caseMapper.selectCommunityNameSuggestions(TENANT_A, "万科", 20);

        assertEquals(List.of("万科城市之光", "万科城市花园", "万科翡翠公园"), hits,
                "补全源 = 本机构私有 + 平台共享，去重，按名字升序；B 的私有不在其中");
        assertTrue(caseMapper.selectCommunityNameSuggestions(TENANT_A, "", 20).isEmpty(),
                "空关键字返回空列表——列出全部小区名不是补全，是拖库");
        assertTrue(caseMapper.selectCommunityNameSuggestions(TENANT_A, null, 20).isEmpty(),
                "null 同口径");
    }

    // ==================== 指纹 ====================

    @Test
    @DisplayName("🔴 指纹归一化：全角括号 / 空格 / 换行 / 价格小数位 / 字母大小写都不该造成两个指纹")
    void fingerprintNormalisesTheCommonVariants() {
        QlzgCaseDO base = newRowWith("万科城市花园（二期）", "XX路 1号\nA座#1801",
                LocalDate.of(2026, 3, 1), new BigDecimal("3000000.00"));
        String fp = QlzgCaseFingerprint.of(base);
        assertNotNull(fp);
        assertEquals(64, fp.length(), "SHA-256 的十六进制形式恰好 64 位，与列宽 varchar(64) 对齐");

        // 🔴 四种变体，每一种都对应一个真实的重复来源
        assertEquals(fp, QlzgCaseFingerprint.of(newRowWith("万科城市花园(二期)", "XX路 1号\nA座#1801",
                LocalDate.of(2026, 3, 1), new BigDecimal("3000000.00"))), "全角/半角括号");
        assertEquals(fp, QlzgCaseFingerprint.of(newRowWith("万科城市花园（二期）", "XX路1号 A座#1801",
                LocalDate.of(2026, 3, 1), new BigDecimal("3000000.00"))), "空格与换行的位置");
        assertEquals(fp, QlzgCaseFingerprint.of(newRowWith("万科城市花园（二期）", "XX路 1号\na座#1801",
                LocalDate.of(2026, 3, 1), new BigDecimal("3000000.00"))), "楼栋号字母大小写");
        assertEquals(fp, QlzgCaseFingerprint.of(newRowWith("万科城市花园（二期）", "XX路 1号\nA座#1801",
                LocalDate.of(2026, 3, 1), new BigDecimal("3000000"))),
                "🔴 Excel 给 3000000、手动录入给 3000000.00，这是最常见的重复来源");
    }

    @Test
    @DisplayName("🔴 指纹与 JVM 默认区域设置无关——土耳其语下 i 会变成 İ，而唯一键存的就是这个哈希")
    void fingerprintIsIndependentOfTheJvmDefaultLocale() {
        // 🔴 小区名里的 i 不是臆造的：i立方 / ihome / iPark 这类写法在国内楼盘命名里真实存在，
        //    而指纹的四个字段之一正是小区名
        QlzgCaseDO row = newRowWith("i立方", "XX路1号A座#1801",
                LocalDate.of(2026, 3, 1), new BigDecimal("3000000"));
        String underDefault = QlzgCaseFingerprint.of(row);

        Locale saved = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("tr", "TR"));
            // ⚠️ 自检：这条断言证的是「本用例确实在测一个会出事的场景」，
            //    不是装饰。土耳其语下 i 的大写是 U+0130（İ）而不是 I，
            //    所以少了 Locale.ROOT 的实现会在这里算出另一个指纹
            assertEquals("İ", "i".toUpperCase(),
                    "前提校验：当前 JVM 区域设置下 i 的大写确实是带点的 İ");
            assertEquals(underDefault, QlzgCaseFingerprint.of(row),
                    "同一条案例在两台区域设置不同的机器上必须得到同一个指纹，"
                            + "否则唯一键拦不住重复行，而召回会把同一条案例返回两次");
        } finally {
            // 🔴 一定要还原：Locale.setDefault 是 JVM 全局的，
            //    留着会让同一个 fork 里后续所有测试都跑在土耳其语下
            Locale.setDefault(saved);
        }
    }

    @Test
    @DisplayName("🔴 四个字段缺任何一个都返回 null（不去重），不能让所有缺字段的行共用一个指纹")
    void fingerprintIsNullWhenAnyOfTheFourFieldsIsMissing() {
        assertNull(QlzgCaseFingerprint.of(newRowWith(null, null,
                        LocalDate.of(2026, 3, 1), new BigDecimal("3000000"))),
                "小区名与地址都空 → 不去重。否则所有这类案例共用一个指纹，"
                        + "第二条合法录入会被唯一键拦下，而报错说「已存在指纹相同的案例」，"
                        + "评估师翻遍列表也找不到那条「相同的」");
        assertNull(QlzgCaseFingerprint.of(newRowWith("   ", "  ",
                LocalDate.of(2026, 3, 1), new BigDecimal("3000000"))), "全空白等同空");
        assertNull(QlzgCaseFingerprint.of(newRowWith("万科城市花园", "XX路1号",
                null, new BigDecimal("3000000"))), "缺成交日期");
        assertNull(QlzgCaseFingerprint.of(newRowWith("万科城市花园", "XX路1号",
                LocalDate.of(2026, 3, 1), null)), "缺成交价");
        assertNotNull(QlzgCaseFingerprint.of(newRowWith(null, "XX路1号",
                        LocalDate.of(2026, 3, 1), new BigDecimal("3000000"))),
                "只有地址也够——小区名与地址至少要有一个");
    }

    @Test
    @DisplayName("🔴 0 元的指纹不能是科学计数法（stripTrailingZeros 之后必须 toPlainString）")
    void fingerprintOfZeroPriceIsNotScientificNotation() {
        String fromScaledZero = QlzgCaseFingerprint.of(newRowWith("万科城市花园", "XX路1号",
                LocalDate.of(2026, 3, 1), new BigDecimal("0.00")));
        String fromPlainZero = QlzgCaseFingerprint.of(newRowWith("万科城市花园", "XX路1号",
                LocalDate.of(2026, 3, 1), new BigDecimal("0")));

        assertNotNull(fromScaledZero);
        // 🔴 new BigDecimal("0.00").stripTrailingZeros().toString() 是 "0E-8"，
        //    而 new BigDecimal("0").toString() 是 "0" —— 两个都是 0 的价格会得到两个指纹
        assertEquals(fromPlainZero, fromScaledZero, "0 与 0.00 必须同指纹");
    }

    // ==================== 台账分页 ====================

    @Test
    @DisplayName("🔴 台账默认跨私有 + 共享；tenantScope 只是【再收窄】，不是可见性开关")
    void pageScopeOnlyNarrowsAndNeverOpensUp() {
        Long aPrivate = insertCase(TENANT_A, "A 的私有", "330100", "住宅", "出让");
        Long bPrivate = insertCase(TENANT_B, "B 的私有", "330100", "住宅", "出让");
        Long shared = insertSharedCase("平台共享", "330100", "住宅", "出让");
        TenantContextHolder.setTenantId(TENANT_A);

        List<Long> all = idsOf(caseMapper.selectVisiblePage(new QlzgCasePageReqVO(), TENANT_A));
        assertEquals(Set.of(aPrivate, shared), Set.copyOf(all),
                "🔴 不传 tenantScope = 本机构私有 + 平台共享，B 的私有不在其中");

        // 🔴 这一条是本用例的主要内容：PRIVATE 是「在私有 + 共享里挑私有那一半」，
        //    不是「放开可见性让调用方自己决定看谁的」。写反了不会报错，
        //    表现是【跨租户泄漏】——而泄漏的那一半在界面上看着完全正常
        QlzgCasePageReqVO privateOnly = new QlzgCasePageReqVO();
        privateOnly.setTenantScope(QlzgCaseDO.SCOPE_PRIVATE);
        assertEquals(List.of(aPrivate), idsOf(caseMapper.selectVisiblePage(privateOnly, TENANT_A)),
                "tenantScope=PRIVATE 只能看到本机构的私有，绝不能变成「看所有机构的私有」");

        QlzgCasePageReqVO sharedOnly = new QlzgCasePageReqVO();
        sharedOnly.setTenantScope(QlzgCaseDO.SCOPE_SHARED);
        assertEquals(List.of(shared), idsOf(caseMapper.selectVisiblePage(sharedOnly, TENANT_A)));

        QlzgCasePageReqVO bogus = new QlzgCasePageReqVO();
        bogus.setTenantScope("ALL");
        assertEquals(Set.of(aPrivate, shared), Set.copyOf(idsOf(caseMapper.selectVisiblePage(bogus, TENANT_A))),
                "认不出来的值退回默认可见性，不是退回「不过滤」");

        // 🔴 最后证一下 B 的那一行确实插进去了：不证的话，
        //    上面每一条「A 看不到 bPrivate」的断言都是【恒真】的，
        //    而恒真的断言比没有断言更坏 —— 它让「可见性条件整个丢了」看起来像是通过
        TenantContextHolder.setTenantId(TENANT_B);
        assertTrue(idsOf(caseMapper.selectVisiblePage(new QlzgCasePageReqVO(), TENANT_B)).contains(bPrivate),
                "B 自己看得到它那一行");
    }

    @Test
    @DisplayName("🔴 台账排序与召回候选集是同一条口径（transaction_date DESC, id DESC）")
    void pageOrderMatchesTheRecallOrder() {
        insertCaseOnDate(TENANT_A, "旧的", LocalDate.of(2024, 1, 10));
        insertCaseOnDate(TENANT_A, "新的", LocalDate.of(2026, 5, 20));
        insertCaseOnDate(TENANT_A, "中间的", LocalDate.of(2025, 8, 1));
        TenantContextHolder.setTenantId(TENANT_A);

        List<String> paged = caseMapper.selectVisiblePage(new QlzgCasePageReqVO(), TENANT_A)
                .getList().stream().map(QlzgCaseDO::getRemark).toList();
        List<String> recalled = caseMapper.selectRecallCandidates(
                        TENANT_A, CASE_KIND, "330100", "住宅", "出让", 0)
                .stream().map(QlzgCaseDO::getRemark).toList();

        assertEquals(List.of("新的", "中间的", "旧的"), paged);
        // 🔴 R48 判的是召回结果条数，评估师数的是列表页。两边排序不一致的话，
        //    「列表页第 1 页第 1 行」与「召回结果第 1 名」在评估师眼里对不上，
        //    而两边都没有错 —— 他会去报「召回结果和台账不一样」
        assertEquals(paged, recalled, "台账与召回必须逐条同序");
    }

    @Test
    @DisplayName("🔴 VO 上的 Boolean isVerified 要显式转成 tinyint；null 是「不筛」而不是「只看未核实」")
    void pageConvertsTheBooleanVerifiedFilterToTheTinyintColumn() {
        Long unverified = insertCase(TENANT_A, "未核实", "330100", "住宅", "出让");
        Long verified = insertVerifiedCase(TENANT_A, "已核实");
        TenantContextHolder.setTenantId(TENANT_A);

        assertEquals(Set.of(unverified, verified),
                Set.copyOf(idsOf(caseMapper.selectVisiblePage(new QlzgCasePageReqVO(), TENANT_A))),
                "不传 isVerified 时两种都要在：手动录入的案例恒为未核实，"
                        + "把「不筛」写成「只看未核实」的话台账看着还是满的，没人会怀疑到一个布尔转换上");

        QlzgCasePageReqVO onlyVerified = new QlzgCasePageReqVO();
        onlyVerified.setIsVerified(Boolean.TRUE);
        assertEquals(List.of(verified), idsOf(caseMapper.selectVisiblePage(onlyVerified, TENANT_A)));

        QlzgCasePageReqVO onlyUnverified = new QlzgCasePageReqVO();
        onlyUnverified.setIsVerified(Boolean.FALSE);
        assertEquals(List.of(unverified), idsOf(caseMapper.selectVisiblePage(onlyUnverified, TENANT_A)));
    }

    // ==================== 按 id 批量取（拼展示字段用） ====================

    @Test
    @DisplayName("🔴 批量取跨私有 + 共享：改成 selectBatchIds 的话共享行一条也取不回来，而它不报错")
    void selectVisibleByIdsSpansPrivateAndShared() {
        Long aPrivate = insertCase(TENANT_A, "A 的私有", "330100", "住宅", "出让");
        Long bPrivate = insertCase(TENANT_B, "B 的私有", "330100", "住宅", "出让");
        Long shared = insertSharedCase("平台共享", "330100", "住宅", "出让");
        TenantContextHolder.setTenantId(TENANT_A);

        List<QlzgCaseDO> rows = caseMapper.selectVisibleByIds(TENANT_A, List.of(shared, aPrivate, bPrivate));

        assertEquals(List.of(aPrivate, shared), idsOf(rows),
                "取回私有 + 共享，B 的私有不在其中；🔴 顺序按 id 升序，与入参顺序无关");

        // 🔴 先证 B 那一行真的在库里，否则上面那条「不含 bPrivate」是恒真的
        TenantContextHolder.setTenantId(TENANT_B);
        assertEquals(List.of(bPrivate), idsOf(caseMapper.selectVisibleByIds(TENANT_B, List.of(bPrivate))));
    }

    @Test
    @DisplayName("🔴 少一个 id 就少一行、不抛（与 FileApi#getFileList 同一条纪律），空入参不发查询")
    void selectVisibleByIdsToleratesUnknownAndEmptyInput() {
        Long aPrivate = insertCase(TENANT_A, "A 的私有", "330100", "住宅", "出让");
        TenantContextHolder.setTenantId(TENANT_A);

        assertEquals(List.of(aPrivate),
                idsOf(caseMapper.selectVisibleByIds(TENANT_A, List.of(aPrivate, 999999L))),
                "存在性校验一律走 selectVisibleById + CASE_NOT_EXISTS，本方法只用于拼展示字段");
        assertTrue(caseMapper.selectVisibleByIds(TENANT_A, List.of()).isEmpty());
        assertTrue(caseMapper.selectVisibleByIds(TENANT_A, null).isEmpty());
    }

    // ==================== 数据源引用计数 ====================

    @Test
    @DisplayName("🔴 countBySourceId 跨租户数：只数本机构会把「全平台 300 条都在引用它」判成「0 条，可以删」")
    void countBySourceIdSpansTenants() {
        Long sourceId = 7L;
        insertCaseWithSource(TENANT_A, sourceId);
        insertCaseWithSource(TENANT_A, sourceId);
        insertCaseWithSource(TENANT_B, sourceId);
        insertCaseWithSource(TENANT_A, 8L);
        TenantContextHolder.setTenantId(TENANT_A);

        // 🔴 删完之后那三条的 source_id 全部悬空，报告里那句「来源为 XXX」再也拼不出来 ——
        //    而拼接处不报错，只输出空串
        assertEquals(3L, caseMapper.countBySourceId(sourceId));
        assertEquals(1L, caseMapper.countBySourceId(8L));
        assertEquals(0L, caseMapper.countBySourceId(999L));
        assertEquals(0L, caseMapper.countBySourceId(null), "null 直接返回 0，不发一条 col IS NULL 的查询");
    }

    @Test
    @DisplayName("⚠️ 逻辑删除的案例不算在引用里：一条已删案例不该挡住数据源的删除")
    void countBySourceIdIgnoresLogicallyDeletedRows() {
        Long sourceId = 7L;
        Long alive = insertCaseWithSource(TENANT_A, sourceId);
        Long deleted = insertCaseWithSource(TENANT_A, sourceId);
        TenantContextHolder.setTenantId(TENANT_A);
        caseMapper.deleteById(deleted);

        assertEquals(1L, caseMapper.countBySourceId(sourceId));
        assertNotNull(caseMapper.selectById(alive));
    }

    // ==================== 夹具 ====================

    private Long insertCase(Long tenantId, String remark, String cityCode, String purpose, String rightType) {
        TenantContextHolder.setTenantId(tenantId);
        QlzgCaseDO row = newRow(remark, cityCode, purpose, rightType);
        caseMapper.insert(row);
        return row.getId();
    }

    private Long insertCaseOnDate(Long tenantId, String remark, LocalDate date) {
        TenantContextHolder.setTenantId(tenantId);
        QlzgCaseDO row = newRow(remark, "330100", "住宅", "出让");
        row.setTransactionDate(date);
        caseMapper.insert(row);
        return row.getId();
    }

    /**
     * 🔴 插一条 {@code is_verified = 1} 的行
     *
     * <p>生产上手动录入的路径<b>写不出</b>这一行（{@code QlzgCaseServiceImpl} 恒置 0，
     * 理由见 {@code QlzgCaseSaveReqVO} 的类注释），已核实的行由 I15 的核实动作产生。
     * 这里直接插是为了验<b>筛选口径</b>：VO 上是 {@code Boolean}、DO 上是 {@code Integer}，
     * 那道显式转换错了的话，「只看已核实」会静默返回空列表 ——
     * 而台账默认那一栏是满的，没人会怀疑到一个布尔转换上。
     */
    private Long insertVerifiedCase(Long tenantId, String remark) {
        TenantContextHolder.setTenantId(tenantId);
        QlzgCaseDO row = newRow(remark, "330100", "住宅", "出让");
        row.setIsVerified(QlzgCaseDO.VERIFIED_YES);
        caseMapper.insert(row);
        return row.getId();
    }

    private Long insertCaseWithSource(Long tenantId, Long sourceId) {
        TenantContextHolder.setTenantId(tenantId);
        QlzgCaseDO row = newRow("引用数据源 " + sourceId, "330100", "住宅", "出让");
        row.setSourceType("DISCLOSURE");
        row.setSourceId(sourceId);
        caseMapper.insert(row);
        return row.getId();
    }

    private static List<Long> idsOf(PageResult<QlzgCaseDO> pageResult) {
        return idsOf(pageResult.getList());
    }

    private static List<Long> idsOf(List<QlzgCaseDO> rows) {
        return rows.stream().map(QlzgCaseDO::getId).toList();
    }

    private void insertCaseWithCommunity(Long tenantId, String communityName) {
        TenantContextHolder.setTenantId(tenantId);
        QlzgCaseDO row = newRow(communityName, "330100", "住宅", "出让");
        row.setCommunityName(communityName);
        caseMapper.insert(row);
    }

    /**
     * 🔴 插一条 {@code tenant_id IS NULL} 的共享行
     *
     * <p>必须用 {@code TenantUtils.executeIgnore}：不关拦截器的话，
     * 拦截器会把这一列填成当前租户，插进去的就不是共享行了 ——
     * 而测试仍然会「通过」，因为它随后用同一个租户去查，查得到。
     * 那正是约定 2② 要防的假绿。
     */
    private Long insertSharedCase(String remark, String cityCode, String purpose, String rightType) {
        QlzgCaseDO row = newRow(remark, cityCode, purpose, rightType);
        TenantContextHolder.setIgnore(true);
        try {
            caseMapper.insert(row);
            // 🔴 必须【回读】来验，不能断言 row.getTenantId()：
            //    拦截器改的是 SQL 里的列值，不会回写进 DO，
            //    所以 row.getTenantId() 恒为 null —— 那条断言是【恒真】的。
            //    恒真的断言比没有断言更坏：它让「共享行其实被填成了当前租户」这个
            //    失败看起来像是通过了，而约定 2② 那条测试随后会因为
            //    「A 插的行 B 也能看到」的另一种原因而偶然通过。
            assertNull(caseMapper.selectById(row.getId()).getTenantId(),
                    "共享行的 tenant_id 必须真的是 NULL（回读验证，不是看 DO 上的字段）");
        } finally {
            TenantContextHolder.setIgnore(false);
        }
        return row.getId();
    }

    private void insertSharedCaseWithCommunity(String communityName) {
        TenantContextHolder.setIgnore(true);
        try {
            QlzgCaseDO row = newRow(communityName, "330100", "住宅", "出让");
            row.setCommunityName(communityName);
            caseMapper.insert(row);
        } finally {
            TenantContextHolder.setIgnore(false);
        }
    }

    /**
     * 插一条<b>私有</b>行并显式指定指纹
     *
     * <p>🔴 不复用 {@link #insertCase}：那条不设指纹（由 MP 之外的生产代码算），
     * 而查重用例要的是「两个机构各有一条<b>不同</b>指纹的行」这个确定的形状 ——
     * 靠夹具自己去算指纹的话，用例断言的就是夹具的行为而不是 Mapper 的行为
     */
    private Long insertCaseWithFingerprint(Long tenantId, String fingerprint) {
        TenantContextHolder.setTenantId(tenantId);
        QlzgCaseDO row = newRow("指纹 " + fingerprint, "330100", "住宅", "出让");
        row.setFingerprint(fingerprint);
        row.setCommunityName("小区" + fingerprint.substring(0, 8));
        caseMapper.insert(row);
        return row.getId();
    }

    private Long insertSharedCaseWithFingerprint(String fingerprint) {
        TenantContextHolder.setIgnore(true);
        try {
            // 🔴 三条共享行的指纹相同，但坐落各不相同 —— 否则它们连「三条独立的行」都不是。
            //    指纹相同是为了验唯一键的 NULL 语义，坐落不同是为了验它们真的都插进去了。
            QlzgCaseDO row = newRow("共享 " + fingerprint, "330100", "住宅", "出让");
            row.setFingerprint(fingerprint);
            row.setCommunityName("共享库小区" + System.nanoTime());
            caseMapper.insert(row);
            return row.getId();
        } finally {
            TenantContextHolder.setIgnore(false);
        }
    }

    private String fingerprintOf(Long caseId) {
        TenantContextHolder.setIgnore(true);
        try {
            return caseMapper.selectById(caseId).getFingerprint();
        } finally {
            TenantContextHolder.setIgnore(false);
        }
    }

    private QlzgCaseDO newRow(String remark, String cityCode, String purpose, String rightType) {
        QlzgCaseDO row = new QlzgCaseDO();
        row.setSourceType("MANUAL");
        row.setCaseKind(CASE_KIND);
        row.setCityCode(cityCode);
        row.setPurpose(purpose);
        row.setRightType(rightType);
        row.setRemark(remark);
        row.setTransactionDate(LocalDate.of(2026, 3, 1));
        row.setTransactionPrice(new BigDecimal("3000000"));
        row.setBuildingArea(new BigDecimal("120.00"));
        row.setIsVerified(QlzgCaseDO.VERIFIED_NO);
        // 🔴 刻意【不设】tenantId，见 ordinaryInsertLandsOnTheCurrentTenantNotNull 的注释
        return row;
    }

    /**
     * 🔴 指纹用例专用夹具：只给指纹的四个输入字段 + 三个 NOT NULL 列
     *
     * <p>{@code source_type} / {@code case_kind} / {@code is_verified} 在生产 DDL 里是
     * {@code NOT NULL}，H2 那份照抄。这里<b>刻意不给默认值</b>、也不复用 {@link #newRow}：
     * 复用会让「指纹用例」顺手带上一堆与指纹无关的字段，
     * 于是「指纹只依赖四个字段」这件事在测试里就看不出来了 ——
     * 而它正是 {@code QlzgCaseFingerprint} 的全部契约。
     */
    private QlzgCaseDO newRowWith(String communityName, String address,
                                   LocalDate date, BigDecimal price) {
        QlzgCaseDO row = new QlzgCaseDO();
        row.setSourceType("MANUAL");
        row.setCaseKind(CASE_KIND);
        row.setIsVerified(QlzgCaseDO.VERIFIED_NO);
        row.setCommunityName(communityName);
        row.setAddress(address);
        row.setTransactionDate(date);
        row.setTransactionPrice(price);
        return row;
    }

}
