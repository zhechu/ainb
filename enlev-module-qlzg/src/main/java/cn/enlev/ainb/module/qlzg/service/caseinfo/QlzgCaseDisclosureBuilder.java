package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgEvidenceKindEnum;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * R47 的「来源披露文本」生成器 —— §1.4 三个强制配套里的<b>配套 ①</b>
 *
 * <h3>🔴 这段文本必须由平台生成，不能让评估师自己写</h3>
 * 自己写的披露往往把关键信息藏掉 ——「来源其实是中介口头报价」这句话，
 * 没有任何一个评估师会主动写进自己署名的报告里。
 * 而那份披露是应对质询时的<b>唯一</b>凭据：〔2018〕35 号第二十条要求写明取价依据，
 * 一条来源不明的手动案例，报告在质询时无法自证。
 * 所以这里的做法是「平台生成、评估师确认」，确认的动作是勾选，不是编辑。
 *
 * <p>🔴 由此推出 R47 的判据是「报告『特别事项说明』节<b>含</b>平台生成的这段文本」，
 * 而<b>不是</b>「含一段来源说明」。判「含一段说明」的话，评估师自己写一句
 * 「案例来源于市场调查」就过了，配套 ① 等于没做。
 *
 * <h3>🔴 模板现在是一个 Java 常量，I4 会把它搬进 {@code qlzg_phrase}（话术库）</h3>
 * 搬过去是为了让机构能调措辞（有的机构要求披露里写明执业证书编号）。
 * 🔴 搬的时候<b>不能</b>顺带把 R47 的判据改成「逐字相等」：
 * 已经出过的报告里嵌着<b>当时那一版</b>的文本，模板一改，
 * 逐字相等就会把所有历史报告判成「披露缺失」，而那是 BLOCK 级 ——
 * 一份三年前合法出具的报告，今天打开变成了不许出稿。
 * 判「含」不判「等」，历史报告就不受模板演进影响。
 *
 * <h3>🔴 末句「未经独立核实」是刻意写死的，不跟着 {@code is_verified} 变</h3>
 * 手动录入的案例在 MVP 期恒为未核实（没有任何接口能把它改成已核实，
 * 理由见 {@code QlzgCaseSaveReqVO} 的类注释）。等 I15 引入核实动作之后，
 * 这一句要改成按 {@code is_verified} 分支 —— 但那是一次<b>有意的</b>改动，
 * 不是现在留一个 {@code if} 在这儿等着：留了 {@code if} 而当前恒走一支，
 * 那一支永远不被测试覆盖，等真有人打开核实功能时它是第一次被执行。
 *
 * @author 走进新时代
 */
public final class QlzgCaseDisclosureBuilder {

    /**
     * 🔴 录入时间在披露里只精确到分钟
     *
     * <p>不是省略秒省事：披露文本会进报告正文，
     * 「于 2026-03-16 09:12:33 录入」这种精度在一份对外文件里读起来像日志，
     * 而它提供的额外信息为零（没有人会质疑那 33 秒）。
     */
    private static final DateTimeFormatter ENTERED_AT_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /**
     * 披露文本模板，四个占位符依次为：坐落、录入人、录入时间、佐证类型
     *
     * <p>🔴 用 {@code %s} 而不是自己拼 {@code StringBuilder}：
     * 模板是一整句可读的中文，改措辞时能看到全貌。
     * 拼接的代码改一处措辞要在四个方法之间跳，而漏掉一个逗号的后果
     * 是报告里出现一句读不通的披露 —— 那不会被任何测试发现，
     * 只会在客户拿到报告时被看见。
     */
    private static final String MANUAL_TEMPLATE =
            "本案例（%s，成交日期 %s）系本机构评估人员 %s 于 %s 人工搜集录入，"
                    + "佐证类型为「%s」，佐证材料已随本项目档案归档。"
                    + "该案例非取自第三方数据库或公开披露渠道，未经独立核实，"
                    + "其真实性由录入人及所附佐证材料证明。";

    /**
     * 坐落一栏的兜底文字
     *
     * <p>🔴 小区名与坐落地址<b>都可能为空</b>（两者只要有一个非空就能算出指纹，
     * 所以「都为空」在录入路径上被 {@code QlzgCaseFingerprint} 挡住了；
     * 但 {@code IMPORT} 路径的行级校验是另一套，允许两个都空而只要有价格与日期）。
     * 兜底成「坐落未填写」而不是留空串：留空的话披露里会出现
     * 「本案例（，成交日期 2026-03-15）」这样一个缺字的括号，
     * 而它读起来像是模板坏了，评估师会去报 bug 而不是去补地址。
     */
    private static final String LOCATION_FALLBACK = "坐落未填写";

    private QlzgCaseDisclosureBuilder() {
    }

    /**
     * 生成披露文本
     *
     * @param row               案例行（可以是<b>还没入库</b>的：屏 3 要在保存之前给评估师看这段文本，
     *                          所以本方法只读字段、不读 {@code id}）
     * @param enteredByNickname 录入人昵称，由服务端从 {@code system_users} 取。
     *                          🔴 不能拿 {@code enteredBy} 编号直接进文本：
     *                          报告里写「由编号 1024 于 …录入」等于没署名，
     *                          质询时要的是一个人的名字
     * @return 披露文本；{@code sourceType} 不是 {@code MANUAL} 时返回 {@code null}
     *         （API / 公开披露 / 批量导入的出处由 {@code qlzg_case_source.attribution_required}
     *         承担，走闸 G-10，不走 R47）
     */
    public static String build(QlzgCaseDO row, String enteredByNickname) {
        if (row == null || !QlzgCaseSourceTypeEnum.MANUAL.getType().equals(row.getSourceType())) {
            return null;
        }
        return String.format(MANUAL_TEMPLATE,
                locationOf(row),
                row.getTransactionDate(),
                StringUtils.hasText(enteredByNickname) ? enteredByNickname : "（录入人未记录）",
                formatEnteredAt(row.getEnteredAt()),
                evidenceKindText(row.getEvidenceKind()));
    }

    /**
     * 坐落一栏：优先小区名，其次地址，都没有则兜底
     *
     * <p>🔴 小区名优先，因为它是 R03 的比对基准 ——
     * 披露里出现的名称与报告正文里出现的名称必须是同一个，
     * 否则 R03「地名 / 小区名一致」会在自己的披露文本上判不一致。
     *
     * <p>🔴 <b>public</b> 而不是 private：R47 的判据是「已终选的手动案例，
     * 在 S11 里被<b>点名</b>了几条」，而点名用的标记串必须与
     * {@link #build} 写进披露文本的那个坐落<b>逐字相同</b> ——
     * 复核期的事实装载器（{@code QlzgRuleFactLoader}）要拿它去 S11 正文里找。
     * 那边自己拼一份的后果是：评估师照平台生成的披露文本确认过、
     * 文本也确实进了 S11，而 R47 仍然判「未披露」——
     * 一条恒红的 BLOCK 会被每份报告豁免一次，豁免多了它就等于不存在。
     *
     * @return 兜底串见 {@code LOCATION_FALLBACK}；{@code row} 为 {@code null} 时同样是它
     */
    public static String locationOf(QlzgCaseDO row) {
        if (row == null) {
            return LOCATION_FALLBACK;
        }
        if (StringUtils.hasText(row.getCommunityName())) {
            return row.getCommunityName().trim();
        }
        if (StringUtils.hasText(row.getAddress())) {
            return row.getAddress().trim();
        }
        return LOCATION_FALLBACK;
    }

    private static String formatEnteredAt(LocalDateTime enteredAt) {
        return enteredAt != null ? enteredAt.format(ENTERED_AT_FORMAT) : "（录入时间未记录）";
    }

    /**
     * 佐证类型的中文。🔴 认不出来时原样回显，不吞掉
     *
     * <p>原样回显而不是留空：留空会得到「佐证类型为「」」，
     * 读的人不知道是系统坏了还是没传佐证；回显一个陌生代码至少能看出「这里有个值、但它不在词表里」，
     * 而那通常意味着枚举与库里的数据漂了 —— 这是要修的信号，不该被抹平。
     */
    private static String evidenceKindText(String evidenceKind) {
        if (!StringUtils.hasText(evidenceKind)) {
            return "未登记";
        }
        QlzgEvidenceKindEnum kind = QlzgEvidenceKindEnum.of(evidenceKind);
        return kind != null ? kind.getDescription() : evidenceKind;
    }

}
