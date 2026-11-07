package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.module.qlzg.enums.QlzgPlaceholderClosureStatusEnum;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 闸 B 三道跑完的<b>整体结论</b>
 *
 * <h3>🔴 {@code status} 由「有没有阻断项」算出来，<b>不单独存</b></h3>
 * 三态（{@code PENDING} / {@code PASSED} / {@code FAILED}）与明细是<b>同一个事实的两种写法</b>。
 * 各自算一遍的话，「明细里有 3 条阻断项、状态却是 PASSED」这种行是能写进库的，
 * 而 {@code QlzgReportServiceImpl#resolvePublishableVersion} 只读<b>状态</b>那一列 ——
 * 于是一份有 3 处占位符闭合不了的模板能拿去成文，渲染出来印着 {@code {{x}}}，
 * 而那是<b>交付给委托方的法定报告</b>。
 *
 * <p>🔴 所以本类<b>没有</b>「直接给一个状态」的构造器：
 * 只有 {@link #of(List)}，状态由明细推出来。
 *
 * @author 走进新时代
 */
public record QlzgClosureResult(QlzgPlaceholderClosureStatusEnum status,
                                List<QlzgClosureFinding> findings) {

    public QlzgClosureResult {
        findings = findings == null ? List.of() : List.copyOf(findings);
    }

    /**
     * 🔴 唯一的构造入口：状态由「有没有阻断项」推出来，见类注释
     */
    public static QlzgClosureResult of(List<QlzgClosureFinding> findings) {
        List<QlzgClosureFinding> all = findings == null ? List.of() : findings;
        boolean blocked = all.stream().anyMatch(QlzgClosureFinding::blocking);
        return new QlzgClosureResult(
                blocked ? QlzgPlaceholderClosureStatusEnum.FAILED
                        : QlzgPlaceholderClosureStatusEnum.PASSED,
                all);
    }

    /**
     * 未跑过校验（草稿模板刚建出来时的状态）
     */
    public static QlzgClosureResult pending() {
        return new QlzgClosureResult(QlzgPlaceholderClosureStatusEnum.PENDING, List.of());
    }

    public boolean passed() {
        return status == QlzgPlaceholderClosureStatusEnum.PASSED;
    }

    public List<QlzgClosureFinding> blockingFindings() {
        List<QlzgClosureFinding> blocking = new ArrayList<>();
        for (QlzgClosureFinding finding : findings) {
            if (finding.blocking()) {
                blocking.add(finding);
            }
        }
        return blocking;
    }

    /**
     * 🔴 这个数就是 {@code TEMPLATE_PLACEHOLDER_NOT_CLOSED} 报错文本里的第二个参数
     *
     * <p>🔴 数<b>阻断项</b>而不是数全部明细：明细里还住着非阻断的那一批
     * （填了原因的未映射、结果报告的必填字段缺失），
     * 而报错说的是「有 N 个占位符没有映射到字段，<b>不允许发布</b>」——
     * 把不阻断的也算进去，评估师按着数字去改，改完发现数字没变小，
     * 他会认为平台在骗他
     */
    public int blockingCount() {
        return blockingFindings().size();
    }

    /**
     * 第一条阻断项，供「一次只报一个错」的抛出路径用
     *
     * @return 没有阻断项时返回 {@code null}
     */
    public QlzgClosureFinding firstBlocking() {
        for (QlzgClosureFinding finding : findings) {
            if (finding.blocking()) {
                return finding;
            }
        }
        return null;
    }

    /**
     * 写进 {@code placeholder_closure_detail} 的形状
     *
     * <p>🔴 <b>全部</b>明细都写，不只是阻断项：非阻断的那一批是
     * 「当年为什么这一处是空的」的唯一记录（§11.17.3 第 ② 条要的那个原因），
     * 而它要活 30 年。读的时候按 {@code blocking} 键分流，
     * 见 {@code QlzgReportServiceImpl#countUnclosed}
     */
    public List<Map<String, Object>> toDetail() {
        List<Map<String, Object>> detail = new ArrayList<>(findings.size());
        for (QlzgClosureFinding finding : findings) {
            detail.add(finding.toDetail());
        }
        return detail;
    }

    /**
     * 把阻断项拼成一句人能读的话，最多 {@code max} 条
     *
     * <p>🔴 截断而不是全列，理由与 {@code QlzgReportServiceImpl#summarizeClosure} 逐字相同：
     * 一份模板能有几十个未闭合占位符，全塞进报错的话评估师看到的是<b>一屏 JSON</b>，
     * 而他要做的第一件事只是「去模板设计器里把占位符面板打开」
     */
    public String summarize(int max) {
        List<QlzgClosureFinding> blocking = blockingFindings();
        if (blocking.isEmpty()) {
            return "无阻断项";
        }
        List<String> items = new ArrayList<>(Math.min(blocking.size(), max));
        for (QlzgClosureFinding finding : blocking.subList(0, Math.min(blocking.size(), max))) {
            items.add(finding.message());
        }
        return blocking.size() > max
                ? String.join("；", items) + "；…（共 " + blocking.size() + " 条，详见占位符面板）"
                : String.join("；", items);
    }

}
