package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgCaseDisclosureBuilder} 的单元测试 —— §1.4 三个强制配套里的<b>配套 ①</b>
 *
 * <h3>🔴 这一段文本是应对质询时的<b>唯一</b>凭据，而它的失败形态是「读起来像模板坏了」</h3>
 * 〔2018〕35 号第二十条要求写明取价依据。所以本测试盯的不是「有没有生成」，
 * 而是<b>每一个兜底分支都不能留一个缺字的空位</b>：
 * 「本案例（，成交日期 2026-03-15）」这样一个括号，
 * 评估师会去报 bug，而不会去补那个地址 —— 而报告已经出去了。
 *
 * <h3>🔴 有一条用例专门钉「末句写死」这件事</h3>
 * {@link #theUnverifiedClauseIsHardcodedNotBranchedOnIsVerified()} 传一个
 * {@code is_verified = 1} 的行进去，断言那句「未经独立核实」<b>仍然在</b>。
 * 这不是在验一个 bug，是在验一个<b>有意的决定</b>：MVP 期没有任何接口能把
 * {@code is_verified} 改成 1（见 {@code QlzgCaseSaveReqVO} 的类注释），
 * 所以现在留一个 {@code if} 在这儿，那一支永远不被执行 ——
 * 等 I15 真打开核实功能时，它是<b>第一次</b>被执行。
 * 这条用例红的时候，就是有人要动这个决定的时候，那时他得先想清楚再改。
 *
 * @author 走进新时代
 */
public class QlzgCaseDisclosureBuilderTest {

    @Test
    @DisplayName("🔴 非人工录入的行返回 null：API / 公开披露 / 批量导入的出处走闸 G-10 的署名文本，不走 R47")
    void nonManualRowsProduceNoDisclosure() {
        assertNull(QlzgCaseDisclosureBuilder.build(rowWith("API"), "张三"));
        assertNull(QlzgCaseDisclosureBuilder.build(rowWith("DISCLOSURE"), "张三"));
        assertNull(QlzgCaseDisclosureBuilder.build(rowWith("IMPORT"), "张三"));
        assertNull(QlzgCaseDisclosureBuilder.build(rowWith(null), "张三"));
        assertNull(QlzgCaseDisclosureBuilder.build(null, "张三"), "行为空也要能安全调用");
    }

    @Test
    @DisplayName("一份字段齐全的行：坐落、成交日期、录入人、录入时间、佐证类型五样都在文本里")
    void aCompleteRowProducesACompleteSentence() {
        QlzgCaseDO row = rowWith("MANUAL");
        row.setCommunityName("万科城市花园");
        row.setTransactionDate(LocalDate.of(2026, 3, 15));
        row.setEvidenceKind("SCREENSHOT");
        row.setEnteredAt(LocalDateTime.of(2026, 10, 30, 9, 12, 33));

        String text = QlzgCaseDisclosureBuilder.build(row, "张三");

        assertNotNull(text);
        assertTrue(text.contains("万科城市花园"), "坐落");
        assertTrue(text.contains("2026-03-15"), "成交日期");
        assertTrue(text.contains("张三"), "🔴 必须是人名，不能是 enteredBy 那个编号——"
                + "报告里写「由编号 1024 于 …录入」等于没署名");
        assertTrue(text.contains("2026-10-30 09:12"), "录入时间");
        assertTrue(text.contains("截图"), "🔴 佐证类型要出中文，不是 SCREENSHOT 这个码");
        assertTrue(text.contains("佐证材料已随本项目档案归档"));
    }

    @Test
    @DisplayName("🔴 录入时间只到分钟：秒那两位在一份对外文件里读起来像日志，而提供的额外信息为零")
    void enteredAtIsRenderedToTheMinute() {
        QlzgCaseDO row = rowWith("MANUAL");
        row.setCommunityName("万科城市花园");
        row.setEnteredAt(LocalDateTime.of(2026, 10, 30, 9, 12, 33));

        String text = QlzgCaseDisclosureBuilder.build(row, "张三");

        assertTrue(text.contains("2026-10-30 09:12"), "格式钉死：秒不许出现");
        assertFalse(text.contains(":33"), "🔴 也不许以「9:12:33」这种少了前导零的形状漏出来");
    }

    @Test
    @DisplayName("🔴 坐落一栏优先用小区名：它是 R03 的比对基准，披露里的名称必须与报告正文里的是同一个")
    void communityNameWinsOverAddress() {
        QlzgCaseDO row = rowWith("MANUAL");
        row.setCommunityName("万科城市花园");
        row.setAddress("杭州市西湖区文一西路 100 号");

        String text = QlzgCaseDisclosureBuilder.build(row, "张三");

        assertTrue(text.contains("本案例（万科城市花园，"),
                "🔴 用地址的话，R03「地名 / 小区名一致」会在自己的披露文本上判不一致");
        assertFalse(text.contains("文一西路"));
    }

    @Test
    @DisplayName("小区名空 → 退到地址；两个都空 → 兜底成一句人话，不留一个缺字的括号")
    void locationFallsBackThenBottomsOut() {
        QlzgCaseDO onlyAddress = rowWith("MANUAL");
        onlyAddress.setCommunityName("   ");
        onlyAddress.setAddress("杭州市西湖区文一西路 100 号");
        assertTrue(QlzgCaseDisclosureBuilder.build(onlyAddress, "张三")
                .contains("本案例（杭州市西湖区文一西路 100 号，"));

        QlzgCaseDO neither = rowWith("MANUAL");
        neither.setCommunityName(null);
        neither.setAddress("  ");
        assertTrue(QlzgCaseDisclosureBuilder.build(neither, "张三").contains("坐落未填写"),
                "🔴 留空的话披露里会出现「本案例（，成交日期 …）」，"
                        + "读的人以为是模板坏了，而报告已经出去了");
    }

    @Test
    @DisplayName("录入人昵称取不到 → 兜底成「（录入人未记录）」，不留一个空位")
    void missingNicknameBottomsOut() {
        QlzgCaseDO row = rowWith("MANUAL");
        row.setCommunityName("万科城市花园");

        assertTrue(QlzgCaseDisclosureBuilder.build(row, null).contains("（录入人未记录）"));
        assertTrue(QlzgCaseDisclosureBuilder.build(row, "   ").contains("（录入人未记录）"));
    }

    @Test
    @DisplayName("录入时间取不到 → 兜底成「（录入时间未记录）」（屏 3 的预览就是这种行：还没入库）")
    void missingEnteredAtBottomsOut() {
        QlzgCaseDO row = rowWith("MANUAL");
        row.setCommunityName("万科城市花园");
        row.setEnteredAt(null);

        assertTrue(QlzgCaseDisclosureBuilder.build(row, "张三").contains("（录入时间未记录）"));
    }

    @Test
    @DisplayName("🔴 佐证类型认不出来时【原样回显】：留空会得到「佐证类型为「」」，读的人分不清是系统坏了还是没传")
    void unknownEvidenceKindIsEchoedNotSwallowed() {
        QlzgCaseDO unknown = rowWith("MANUAL");
        unknown.setEvidenceKind("DRONE_PHOTO");
        assertTrue(QlzgCaseDisclosureBuilder.build(unknown, "张三").contains("「DRONE_PHOTO」"),
                "回显一个陌生代码至少能看出「这里有个值、但它不在词表里」——那是枚举与库漂了的信号");

        QlzgCaseDO absent = rowWith("MANUAL");
        absent.setEvidenceKind("   ");
        assertTrue(QlzgCaseDisclosureBuilder.build(absent, "张三").contains("「未登记」"));
    }

    @Test
    @DisplayName("🔴 「未经独立核实」是写死的，不跟着 is_verified 变——本用例钉的是那个有意的决定")
    void theUnverifiedClauseIsHardcodedNotBranchedOnIsVerified() {
        QlzgCaseDO verified = rowWith("MANUAL");
        verified.setCommunityName("万科城市花园");
        verified.setIsVerified(QlzgCaseDO.VERIFIED_YES);

        String text = QlzgCaseDisclosureBuilder.build(verified, "张三");

        assertTrue(text.contains("未经独立核实"),
                "🔴 MVP 期没有任何接口能把 is_verified 改成 1，所以这里【刻意】不分支。"
                        + "这条用例红的时候，就是有人要动这个决定的时候 —— 那时得先想清楚："
                        + "已经出过的报告里嵌着当时那一版文本，而 R47 的判据必须是「含」不是「逐字相等」");
    }

    @Test
    @DisplayName("🔴 同一个入参两次生成的文本逐字相同（R47 比的是成稿时重新生成的那一份）")
    void theSameRowAlwaysProducesTheSameText() {
        QlzgCaseDO row = rowWith("MANUAL");
        row.setCommunityName("万科城市花园");
        row.setTransactionDate(LocalDate.of(2026, 3, 15));
        row.setEvidenceKind("CONTRACT");
        row.setEnteredAt(LocalDateTime.of(2026, 10, 30, 9, 12, 0));

        assertEquals(QlzgCaseDisclosureBuilder.build(row, "张三"),
                QlzgCaseDisclosureBuilder.build(row, "张三"),
                "🔴 不确定的话，评估师在屏 3 上确认的是文本 A，而报告里带的是文本 B，"
                        + "R47 校验的是 B —— 于是「他确认过的那一段」从来没进过报告");
    }

    /**
     * 🔴 只给披露真正会读的六个字段
     *
     * <p>刻意不复用一个「填满所有列」的夹具：那样一来，
     * 「这段文本只依赖 sourceType / communityName / address / transactionDate /
     * evidenceKind / enteredAt 这六个」这件事在测试里就看不出来了 ——
     * 而它正是 {@code buildDisclosureText} 敢拿一个探针对象去预览的全部前提。
     */
    private QlzgCaseDO rowWith(String sourceType) {
        QlzgCaseDO row = new QlzgCaseDO();
        row.setSourceType(sourceType);
        row.setIsVerified(QlzgCaseDO.VERIFIED_NO);
        return row;
    }

}
