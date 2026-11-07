package cn.enlev.ainb.module.qlzg.service.material;

import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import cn.enlev.ainb.module.qlzg.service.material.QlzgMaterialDisclosureBuilder.Disclosure;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link QlzgMaterialDisclosureBuilder} 的单元测试 —— 测试 #38 断言 ④⑤ 的<b>文本侧</b>
 *
 * <h3>🔴 断言 ⑤「这条披露不能被关闭」在这里是<b>用反射钉死的</b>，不是靠读注释</h3>
 * 「机构级配置里没有这个开关」这句话，落到代码上只有两个可检查的形状：
 * <ol>
 *   <li>生成方法<b>没有开关参数</b> —— 参数表恰好是 {@code (LocalDateTime, List)}；</li>
 *   <li>生成类<b>没有任何实例字段</b> —— 于是它连一个能被注入的配置 Service 都拿不到。</li>
 * </ol>
 * 两条都成立时，「关掉披露」在结构上<b>无处下手</b>：不是「默认打开、可以关」，
 * 是根本没有关的地方。谁要加一个 {@code @Resource QlzgOrgConfigService}，
 * 这个测试会立刻红，而它会红在一句写明了理由的断言上，不是红在一个莫名其妙的 NPE 里。
 *
 * <h3>🔴 断言 ④ 的<b>数据侧</b>不在这里</h3>
 * 「{@code create_time > finalized_at} 的资料被挑出来」那一段在
 * {@code QlzgMaterialServiceImplTest}（真库、真插入、真时间戳）。
 * 这里只管挑出来之后<b>写成什么话</b> —— 尤其是「事实」与「判断」必须分成两段交出去。
 *
 * <h3>⚠️ 不起 Spring、不连库</h3>
 * 与 {@code QlzgChecklistEvaluatorTest} 同一条纪律。本类是纯文本生成，
 * 拉一套 {@code BaseDbUnitTest} 只会让边界用例变少。
 *
 * @author 走进新时代
 */
class QlzgMaterialDisclosureBuilderTest {

    private final QlzgMaterialDisclosureBuilder builder = new QlzgMaterialDisclosureBuilder();

    /** 定稿时刻，取一个不会被时区或夏令时挪动的正午 */
    private static final LocalDateTime FINALIZED_AT = LocalDateTime.of(2026, 10, 25, 12, 0, 0);

    // ==================== 断言 ⑤：结构上没有开关 ====================

    @Test
    @DisplayName("🔴 #38⑤ 生成方法没有开关参数——参数表恰好是 (定稿时刻, 资料列表)")
    void buildTakesNoSwitchParameter() {
        Method[] candidates = Arrays.stream(QlzgMaterialDisclosureBuilder.class.getDeclaredMethods())
                .filter(method -> "build".equals(method.getName()))
                .toArray(Method[]::new);

        assertEquals(1, candidates.length,
                "build 应当只有一个重载。多出一个是给「关掉披露」留的口子 —— "
                        + "而这条披露按 §11.1.1 是不能被关掉的");
        assertArrayEquals(new Class<?>[]{LocalDateTime.class, List.class},
                candidates[0].getParameterTypes(),
                "build 的参数表变了。若新增的是开关/配置参数，那就是在给机构管理员一个"
                        + "「定稿后悄悄换资料」的合法入口，而 §11.1.1 要求这件事无法被隐藏");
    }

    @Test
    @DisplayName("🔴 #38⑤ 生成类没有任何实例字段——连一个能被注入的配置 Service 都拿不到")
    void builderHoldsNoInjectableState() {
        List<String> instanceFields = Arrays.stream(QlzgMaterialDisclosureBuilder.class.getDeclaredFields())
                .filter(field -> !java.lang.reflect.Modifier.isStatic(field.getModifiers()))
                .map(Field::getName)
                .toList();

        assertEquals(List.of(), instanceFields,
                "披露生成器出现了实例字段 " + instanceFields + "。"
                        + "如果它是配置 Service，那这条披露就变得可以关掉了 —— "
                        + "而定稿后悄悄换资料是评估纠纷里最常见的指控之一，"
                        + "一个能被机构管理员关掉的披露等于把防线交给最有可能想关掉它的人");
    }

    @Test
    @DisplayName("🔴 Disclosure 刻意没有 getText()——一键拿到整段就把「评估师认不认那句判断」的决定拿走了")
    void disclosureExposesNoCombinedText() {
        List<String> getters = Arrays.stream(Disclosure.class.getDeclaredMethods())
                .map(Method::getName)
                .filter(name -> name.startsWith("get"))
                .sorted()
                .toList();

        assertFalse(getters.contains("getText"),
                "Disclosure 出现了 getText()。事实段（平台能自己证明）与判断段"
                        + "（只有评估师能下、且他要签名负责）一旦能被一次取走，"
                        + "第一个消费方就会整段插进报告，注释里那条分工就没人再看了");
        assertTrue(getters.contains("getFactText"), "缺少事实段的独立 getter");
        assertTrue(getters.contains("getConclusionText"), "缺少判断段的独立 getter");
    }

    // ==================== 断言 ④：文本内容 ====================

    @Test
    @DisplayName("没有补料时返回 null，而不是一个空文本的 Disclosure——调用方靠它决定这一节出不出现")
    void buildReturnsNullWhenNothingWasAdded() {
        assertNull(builder.build(FINALIZED_AT, List.of()), "空列表应当返回 null");
        assertNull(builder.build(FINALIZED_AT, null), "null 列表应当返回 null");
    }

    @Test
    @DisplayName("🔴 拿不到定稿时刻时返回 null——「没拿到定稿时间」与「没有补料」在报告里是同一句话，而前一句是错的")
    void buildReturnsNullWhenFinalizedAtIsMissing() {
        assertNull(builder.build(null, List.of(material("补充说明.docx", FINALIZED_AT.plusDays(1), "1"))));
    }

    @Test
    @DisplayName("事实段写清定稿日与份数，判断段是另一句——两段分开交出去")
    void buildSplitsFactFromConclusion() {
        Disclosure disclosure = builder.build(FINALIZED_AT, List.of(
                material("补充说明.docx", FINALIZED_AT.plusDays(1), "1"),
                material("现场照片.jpg", FINALIZED_AT.plusDays(2), "1")));

        assertNotNull(disclosure);
        assertEquals(2, disclosure.getMaterialCount());
        assertEquals(FINALIZED_AT, disclosure.getFinalizedAt());
        assertEquals("本报告定稿日为 2026-10-25；下列 2 份资料于定稿后补充取得（清单见附件）。",
                disclosure.getFactText());
        assertEquals("其内容未改变本报告已出具的评估结论。", disclosure.getConclusionText());
    }

    // ==================== 附件清单条目 ====================

    @Test
    @DisplayName("附件组名单独成组，不混进主清单——附件清单是质询时最先被翻的那一页")
    void attachmentGroupNameIsStable() {
        assertEquals("定稿后补充资料", QlzgMaterialDisclosureBuilder.ATTACHMENT_GROUP_NAME);
    }

    @Test
    @DisplayName("没有补料时附件条目是空列表")
    void attachmentEntriesAreEmptyWhenNoMaterial() {
        assertEquals(List.of(), builder.buildAttachmentEntries(List.of(), Map.of()));
        assertEquals(List.of(), builder.buildAttachmentEntries(null, Map.of()));
    }

    @Test
    @DisplayName("🔴 条目必须带【具体的人】——《资产评估法》第二十六条要求责任落到人，只有时间没有人的清单答不了「谁塞进来的」")
    void attachmentEntryCarriesOperatorNickname() {
        List<String> entries = builder.buildAttachmentEntries(
                List.of(material("补充说明.docx", LocalDateTime.of(2026, 10, 26, 16, 40, 0), "1024")),
                Map.of(1024L, "张三"));

        assertEquals(List.of("补充说明.docx（2026-10-26 16:40 由 张三 上传）"), entries);
    }

    @Test
    @DisplayName("🔴 解析不出操作人时写「不详」，不留空、不跳过——留空在 Word 里读起来像排版错误，于是有人去修格式")
    void unresolvableOperatorIsWrittenAsUnknown() {
        List<QlzgMaterialDO> materials = List.of(
                material("定时任务补写的.docx", FINALIZED_AT.plusDays(1), ""),
                material("creator 不是数字.docx", FINALIZED_AT.plusDays(1), "system"),
                material("用户已注销.docx", FINALIZED_AT.plusDays(1), "2048"));

        List<String> entries = builder.buildAttachmentEntries(materials, Map.of(1024L, "张三"));

        assertEquals("定时任务补写的.docx（2026-10-26 12:00 由 不详 上传）", entries.get(0));
        assertEquals("creator 不是数字.docx（2026-10-26 12:00 由 不详 上传）", entries.get(1));
        // 🔴 昵称表里没有这个 id 时退成「用户 N」而不是「不详」：
        //    id 是已知的、只是没取到名字，写「不详」会把「查不到这个人」和「这个人不存在」混成一句
        assertEquals("用户已注销.docx（2026-10-26 12:00 由 用户 2048 上传）", entries.get(2));
    }

    @Test
    @DisplayName("昵称表整个为 null 时也是「不详」——定时任务与内部调用产生的行本来就没有操作人")
    void nullNicknameMapStillYieldsUnknown() {
        List<String> entries = builder.buildAttachmentEntries(
                List.of(material("补充说明.docx", FINALIZED_AT.plusDays(1), "1024")), null);

        assertEquals(List.of("补充说明.docx（2026-10-26 12:00 由 不详 上传）"), entries);
    }

    @Test
    @DisplayName("缺创建时间时写「时间不详」，不写空串")
    void missingCreateTimeIsWrittenAsUnknown() {
        List<String> entries = builder.buildAttachmentEntries(
                List.of(material("补充说明.docx", null, "1024")), Map.of(1024L, "张三"));

        assertEquals(List.of("补充说明.docx（时间不详 由 张三 上传）"), entries);
    }

    // ==================== 夹具 ====================

    /**
     * ⚠️ {@code createTime} 与 {@code creator} 是 {@code BaseDO} 上的字段，
     * 而 {@code lombok.accessors.chain=true} 让基类的 setter 返回 {@code BaseDO} ——
     * 所以这里<b>不能</b>一路链下去，链到基类字段时类型就断了。逐个 set。
     */
    private QlzgMaterialDO material(String fileName, LocalDateTime createTime, String creator) {
        QlzgMaterialDO material = new QlzgMaterialDO();
        material.setFileName(fileName);
        material.setCreateTime(createTime);
        material.setCreator(creator);
        return material;
    }

}
