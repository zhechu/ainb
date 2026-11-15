package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgReviewRuleDO;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleDemandedSections;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgSectionFactExtractor;
import cn.enlev.ainb.module.qlzg.enums.QlzgClosureFindingTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgMappingBoundByEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportTypeEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgDocxRenderer;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholder;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholderScanner;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 闸 B（占位符闭合校验）的<b>三道</b> —— §11.17.6 的逐条落地
 *
 * <h3>🔴 为什么是一个纯静态类，而不是 {@code QlzgTemplateDesignServiceImpl} 的私有方法</h3>
 * 三道校验有<b>四个</b>调用时刻：解析（只跑 ①②，秒回）、预览（只跑 ③）、
 * 发布（三道全跑）、以及 I4-d 出稿期的复述。
 * 做成私有方法的话，第四个调用方要么复制一遍（然后两处漂），
 * 要么把整个 Service 连同它的五个 {@code @Resource} 一起注入进去。
 * 🔴 纯函数还有一层好处：<b>它能在没有任何 mock 的情况下被测</b>，
 * 而闸 B 的负面用例（测试 #30 与 D15）恰恰是最需要多测的那一批。
 *
 * <h3>🔴 三道各自能抓什么、抓不住什么（§11.17.6 的原表，逐条对上）</h3>
 * <table border="1">
 * <tr><th>道</th><th>抓得住</th><th>抓不住</th></tr>
 * <tr><td>① 正向</td><td>模板里有平台不认识的占位符</td>
 *     <td>🔴 <b>绑错到一个存在的字段</b>（{@code 套内面积} 绑到 {@code building_area}）——
 *         值合法、渲染不残留、R13–R30 全过，一路走到委托方手里都不报错。
 *         唯一能拦它的是 {@code AUTO_SIMILAR} 必须人工确认那条</td></tr>
 * <tr><td>② 反向</td><td>渲染出来必填项是空的；<b>以及</b>启用中的拦截规则
 *     要读的那一节在模板里<b>整节</b>没有位置（{@link QlzgRuleDemandedSections}）</td>
 *     <td>既不必填、也没有拦截规则读的字段缺位置（那是设计取舍，不是缺陷）</td></tr>
 * <tr><td>③ 预演</td><td>🔴 静态两道都过了、渲染出来还是不对的那一批</td>
 *     <td>模型里<b>缺键</b>（{@code ClearHandler} 会把它清空，产物里什么都不留）</td></tr>
 * </table>
 *
 * <h3>🔴 ①② 与 ③ 刻意分成两个方法，而不是一个 {@code runAll}</h3>
 * 解析那一步是评估师<b>每上传一次就跑一次</b>的，而 ③ 要真渲染一份四十页的 docx
 * （秒级）。合成一个方法的话，「上传后立刻看见红条」这个体验就没有了 ——
 * 而 §11.17.3 第 ② 条要的正是「未映射 &gt; 0 时当场告诉他，而不是等他点发布」。
 *
 * @author 走进新时代
 */
@Slf4j
public final class QlzgTemplateGateB {

    private QlzgTemplateGateB() {
    }

    // ==================== ①② 静态两道 ====================

    /**
     * 闸 B ①（正向）+ ②（反向）+ 章节树 sort 交叉检查
     *
     * <p>🔴 <b>不渲染</b>，所以它可以在上传后立刻跑。
     *
     * @param scan          占位符扫描结果
     * @param mapping       映射表，可空（还没跑过自动映射时按「全部未映射」判）
     * @param paramSchema   品类 {@code param_schema} 的<b>全部</b> scope（① 要词表、② 要必填集）
     * @param sectionSchema 品类章节树，可空（空则跳过 sort 检查与「规则要的章节」那一道）
     * @param reportType    🔴 交付物类型，决定 ② 的<b>必填集</b>，见
     *                      {@link QlzgClosureFindingTypeEnum#MISSING_REQUIRED_FIELD}
     * @param runnableRules 这个机构<b>看得见且启用</b>的复核规则
     *                      （{@code QlzgReviewRuleMapper#selectRunnableInOrder} 的产物），可空。
     *                      🔴 ② 的第二半要从这里反推「哪些章节必须有位置」，
     *                      理由见 {@link QlzgRuleDemandedSections} 的类注释。
     *                      传空等于「没有任何拦截规则读章节」，那一道一个位置都不要求
     */
    public static List<QlzgClosureFinding> runStatic(QlzgPlaceholderScanner.ScanResult scan,
                                                     QlzgFieldMapping mapping,
                                                     List<QlzgParamSchemaItem> paramSchema,
                                                     QlzgSectionSchema sectionSchema,
                                                     QlzgReportTypeEnum reportType,
                                                     List<QlzgReviewRuleDO> runnableRules) {
        List<QlzgClosureFinding> findings = new ArrayList<>();
        Set<String> allowed = allowedNames(paramSchema, sectionSchema);
        QlzgFieldMapping effective = mapping == null ? QlzgFieldMapping.empty() : mapping;

        checkForward(scan, effective, allowed, findings);
        checkReverse(effective, paramSchema, reportType, findings);
        checkRuleDemandedSections(effective, sectionSchema, runnableRules, findings);
        checkSectionSort(sectionSchema, findings);
        return findings;
    }

    /**
     * 只跑 ② 的第二半：启用中的拦截规则要读的章节，在这份<b>映射</b>里有没有位置
     *
     * <p>🔴 抽出来的唯一理由是<b>不想为了一句 yes/no 去拉字节</b>：
     * {@code QlzgTemplateDesignServiceImpl} 要在启动时判断一份<b>已发布、且任何人都改不了</b>的
     * 平台公共模板是不是过不了这一道（见那里的 {@code republishPresetWhenItLagsBehindTheCategory}，
     * 本方法是它两条判据里的第一条）。
     * 那三个输入 —— 映射、章节树、规则集 —— 一个是模板行上的 {@code json} 列、
     * 两个已经随品类事实装载好了；而字节在对象存储里，走 {@link #runStatic}
     * 就得先 {@code readTemplateBytes} 再让 POI 解析一遍，
     * 于是每次启动、每个品类、每份预置模板都白拉一次 docx。
     *
     * <p>🔴 判据<b>只有一份实现</b>：{@link #runStatic} 调的也是
     * {@link #checkRuleDemandedSections}，本方法只是把它单独暴露出来。
     * 别在这里另写一遍比对逻辑 —— 两份判据漂开的话，
     * 「启动时认为要重发」与「发布时闸 B 认不认」就成了两个答案
     *
     * @return 这一道报出的发现（都是阻断项）；空列表 = 规则要的章节都有位置
     */
    public static List<QlzgClosureFinding> ruleDemandedSectionFindings(
            QlzgFieldMapping mapping, QlzgSectionSchema sectionSchema,
            List<QlzgReviewRuleDO> runnableRules) {
        List<QlzgClosureFinding> findings = new ArrayList<>();
        checkRuleDemandedSections(mapping == null ? QlzgFieldMapping.empty() : mapping,
                sectionSchema, runnableRules, findings);
        return findings;
    }

    /**
     * 🔴 允许的占位符名 = 品类 {@code param_schema} 的键 ∪ {@code section_schema} 声明的键
     * ∪ 平台结构件
     *
     * <p>🔴 这就是脚本 06 自检 ③（那两条 {@code JSON_TABLE}）在 Java 里的等价物，
     * 也是 {@code QlzgSectionSchema#declaredFieldKeys()} 注释里说的那个并集。
     * 三处<b>必须</b>是同一个集合：品类自检说合法、闸 B 说不合法的话，
     * 评估师会拿着「品类页面上明明有这个字段」来质疑平台，而他是对的
     */
    public static Set<String> allowedNames(List<QlzgParamSchemaItem> paramSchema,
                                           QlzgSectionSchema sectionSchema) {
        Set<String> allowed = new LinkedHashSet<>(QlzgTemplateModelKeys.structuralNames());
        if (paramSchema != null) {
            for (QlzgParamSchemaItem item : paramSchema) {
                if (item.getKey() != null && !item.getKey().isBlank()) {
                    allowed.add(item.getKey());
                }
            }
        }
        if (sectionSchema != null) {
            allowed.addAll(sectionSchema.declaredFieldKeys());
        }
        return allowed;
    }

    /**
     * ① 正向：模板里每个占位符都要能落到允许词表里
     */
    private static void checkForward(QlzgPlaceholderScanner.ScanResult scan,
                                     QlzgFieldMapping mapping, Set<String> allowed,
                                     List<QlzgClosureFinding> sink) {
        for (QlzgPlaceholder placeholder : scan.distinct()) {
            // 🔴 区块收尾（{{/sections}}）不是一个独立占位符，poi-tl 靠它与起始标记配对。
            //    把它当成「没映射的占位符」报出来的话，每一对区块都会多一条假红
            if ("/".equals(placeholder.sign())) {
                continue;
            }
            if (!placeholder.rendererVisible()) {
                sink.add(QlzgClosureFinding.blocking(
                        QlzgClosureFindingTypeEnum.INVISIBLE_PLACEHOLDER,
                        placeholder.source(), null, invisibleMessage(placeholder)));
                // 🔴 认不出来的占位符不再往下查映射：它在渲染器眼里<b>根本不存在</b>，
                //    给它绑字段是白绑，而多报一条会让评估师以为要改两个地方
                continue;
            }
            String name = placeholder.name();
            if (QlzgTemplateModelKeys.isStructural(name)) {
                checkStructuralSign(placeholder, sink);
                continue;
            }
            QlzgFieldMapping.Entry entry = mapping.entryOf(placeholder.source());
            if (entry == null || !entry.isMapped()) {
                sink.add(unmappedFinding(placeholder, entry));
                continue;
            }
            if (!allowed.contains(entry.getFieldKey())) {
                sink.add(QlzgClosureFinding.blocking(
                        QlzgClosureFindingTypeEnum.UNKNOWN_FIELD,
                        placeholder.source(), entry.getFieldKey(),
                        placeholder.location() + " 的 " + placeholder.source()
                                + " 映射到了字段「" + entry.getFieldKey()
                                + "」，而它不在品类「" + describeAllowed(allowed)
                                + "」里。渲染时这一处会被静默清空，纸上留一块空白"));
                continue;
            }
            QlzgMappingBoundByEnum boundBy = entry.boundByEnum();
            if (boundBy != null && boundBy.needsConfirmation() && !entry.isConfirmed()) {
                sink.add(QlzgClosureFinding.blocking(
                        QlzgClosureFindingTypeEnum.SIMILAR_NOT_CONFIRMED,
                        placeholder.source(), entry.getFieldKey(),
                        placeholder.location() + " 的 " + placeholder.source() + " 是按名字相似度"
                                + "猜着绑到「" + entry.getFieldKey() + "」的，还没有人工确认。"
                                + "猜错的话下游一个检查都抓不到：字段存在、值合法、渲染不残留，"
                                + "一路走到委托方手里都不报错"));
            }
        }
    }

    /**
     * 🔴 结构件的<b>符号</b>也要查：写成 {@code {{#sections}}} 的话 poi-tl 会拿表格策略去渲一个区块，
     * 抛的是 {@code RenderException}（裹着 {@code ClassCastException}），
     * 而那条异常<b>不经过</b> {@code ValidErrorHandler} —— 换 handler 既抓不到也压不住。
     * 与其让评估师看见一句「渲染失败：ClassCastException」，不如在这儿直接告诉他改哪个字符
     */
    private static void checkStructuralSign(QlzgPlaceholder placeholder,
                                            List<QlzgClosureFinding> sink) {
        String required = QlzgTemplateModelKeys.requiredSignOf(placeholder.name());
        if (required == null || Objects.equals(required, placeholder.sign())) {
            return;
        }
        sink.add(QlzgClosureFinding.blocking(QlzgClosureFindingTypeEnum.WRONG_SIGN,
                placeholder.source(), placeholder.name(),
                placeholder.location() + " 的 " + placeholder.source() + " 符号用错了："
                        + placeholder.name() + " 是"
                        + describeStructural(placeholder.name())
                        + "，必须写成 {{" + required + placeholder.name() + "}}。"
                        + "符号决定了 poi-tl 用哪一种渲染策略，写错会在渲染时抛 ClassCastException"));
    }

    private static QlzgClosureFinding unmappedFinding(QlzgPlaceholder placeholder,
                                                      QlzgFieldMapping.Entry entry) {
        String reason = entry == null ? null : entry.getUnmappedReason();
        if (reason != null && !reason.isBlank()) {
            // 🔴 非阻断，但【必须】写进明细：§11.17.3 第 ② 条的原话是「原因进 closure_detail」，
            //    而那份明细随归档活 30 年 —— 不写进库的话，这个原因只存在过在
            //    评估师点发布那一瞬间的浏览器里
            return QlzgClosureFinding.advisory(
                    QlzgClosureFindingTypeEnum.UNMAPPED_WITH_REASON,
                    placeholder.source(), null,
                    placeholder.location() + " 的 " + placeholder.source()
                            + " 未映射到字段，已填原因：" + reason.trim());
        }
        return QlzgClosureFinding.blocking(
                QlzgClosureFindingTypeEnum.UNMAPPED_NO_REASON,
                placeholder.source(), null,
                placeholder.location() + " 的 " + placeholder.source()
                        + " 没有映射到任何字段。要么绑一个，要么填一句为什么不绑 —— "
                        + "「本节由评估师手工撰写」是一个正当原因，删掉占位符不是");
    }

    private static String invisibleMessage(QlzgPlaceholder placeholder) {
        StringBuilder text = new StringBuilder(placeholder.location()).append(" 的 ")
                .append(placeholder.source())
                .append(" 渲染器认不出来，会原样印在报告上");
        if (placeholder.diagnostics() != null && !placeholder.diagnostics().isEmpty()) {
            text.append("：").append(String.join("；", placeholder.diagnostics()));
        }
        if (placeholder.suggestion() != null) {
            text.append("。请在 Word 里改成 ").append(placeholder.suggestion())
                    .append(" 后重新上传 —— 平台不代改你的 docx，因为改 run 结构会")
                    .append("重新分配加粗与倾斜，那是在动你排好的版式");
        }
        return text.toString();
    }

    /**
     * ② 反向：品类的必填字段都要在模板里有位置
     *
     * <p>🔴🔴 <b>必填集按交付物类型分派</b>，而这条政策的全部依据是 {@code param_schema}
     * 里那个 {@code scope} 键（{@link QlzgParamScopeEnum}）：
     * <ul>
     * <li>{@code TECHNICAL}（四十页技术报告）：{@code REPORT_FIELD} 的 6 个
     *     + {@code SUBJECT_ATTR} 的 7 个 = <b>13 个全要</b>；</li>
     * <li>{@code RESULT}（给委托方的两页纸）：只要 {@code REPORT_FIELD} 那 6 个
     *     （评估总价 / 单价 / 大写 / 基准日 / 报告日 / 有效期）。</li>
     * </ul>
     * 🔴 结果报告<b>刻意不要求</b>标的属性那 7 个：两页纸装不下，
     * 而要求了的话<b>每一份结果报告模板都永远发布不了</b> ——
     * 那不是一个警告，是一个把 §11.17.2 明确要求的第二种交付物整个堵死的硬故障。
     *
     * <p>🔴 那个「7」是<b>脚本 48 之后</b>的数（此前是 10，全要 16）：住宅抵押品类有
     * <b>10</b> 个 {@code required=true} 的 {@code SUBJECT_ATTR}，其中 {@code city_code}
     * / {@code district_code} / {@code area_type} 三个标了 {@code report_visible=false}。
     * 它们是机器读的内部码（召回第 1 层的 SQL 硬过滤、参数查表的辖区阶梯、
     * 比较法算式的面积口径），必填与校验一个都不能松，
     * 但「城市：510100」不该印在委托方拿到的纸上 —— 参照件里也没有这样的独立行。
     * 判据与三条被否决的替代修法见 {@link QlzgParamSchemaItem#hiddenFromReport()}。
     *
     * <p>🔴 {@code PARAM} scope 的项<b>一律不参与</b>本检查：
     * 那是测算引擎的输入（资本化率、重置成本），
     * 它们在报告里出现在<b>测算过程表</b>（{@code {{#calc_table}}}）里，
     * 而表格是一个占位符、不是 14 个 —— 按项查的话这一道会恒红
     */
    private static void checkReverse(QlzgFieldMapping mapping,
                                     List<QlzgParamSchemaItem> paramSchema,
                                     QlzgReportTypeEnum reportType,
                                     List<QlzgClosureFinding> sink) {
        List<String> present = mapping.mappedFieldKeys();
        for (QlzgParamSchemaItem item : requiredFieldsFor(reportType, paramSchema)) {
            if (present.contains(item.getKey())) {
                continue;
            }
            sink.add(QlzgClosureFinding.blocking(
                    QlzgClosureFindingTypeEnum.MISSING_REQUIRED_FIELD,
                    null, item.getKey(),
                    "品类必填字段「" + label(item) + "」（" + item.getKey() + "）在模板里"
                            + "没有位置。渲染出来这一项是空的，而 R13–R30 会在出稿期"
                            + "才拦下来 —— 那时候整份报告已经排完了，等于白做一轮"));
        }
    }

    /**
     * 🔴 「哪些字段必须在模板里有位置」的<b>唯一</b>判据 —— 上面那道反向检查与
     * {@link QlzgPlatformTemplateFactory} 的补位逻辑<b>共用它</b>
     *
     * <p>🔴 为什么必须是同一个方法而不是各写一份：平台公共模板是<b>由工厂生成、
     * 再由闸 B 校验</b>的。两边对必填集的理解一旦漂开（比如工厂按 13 个补位、
     * 闸 B 按 12 个检查），得到的不是报错，而是一份「平台自己出的预置模板
     * 通不过平台自己的闸」—— 而 §11.17.4 的来源 3（「从公共模板复制为机构模板再改」）
     * 是评估师最常走的那条路，它会在第一步就断掉。
     *
     * @param reportType  {@code null} 时按最严的 {@code TECHNICAL} 处理（13 个全要）
     * @param paramSchema 品类 {@code param_schema} 的全部项，可空
     * @return 必须有位置的项，<b>保持 {@code paramSchema} 的原顺序</b>
     */
    public static List<QlzgParamSchemaItem> requiredFieldsFor(QlzgReportTypeEnum reportType,
                                                              List<QlzgParamSchemaItem> paramSchema) {
        if (paramSchema == null || paramSchema.isEmpty()) {
            return List.of();
        }
        boolean resultReport = reportType == QlzgReportTypeEnum.RESULT;
        List<QlzgParamSchemaItem> required = new ArrayList<>();
        for (QlzgParamSchemaItem item : paramSchema) {
            if (!Boolean.TRUE.equals(item.getRequired()) || item.getKey() == null) {
                continue;
            }
            // 🔴 因素项【不产生必填位】：53 个因素系数刻意不作为占位符出现，
            //    它们只通过 factor_compare_table 整张表渲染。漏掉这一句的话，
            //    机构把某个因素项标成 required=true（或脚本 36 之后有人这么改）
            //    就会让反向检查报「模板缺 53 个字段」，而平台预置模板是【工厂生成】的，
            //    工厂同样不会补这 53 个位 —— 结果是平台自己出的模板通不过平台自己的闸，
            //    §11.17.4 那条「从公共模板复制再改」的路第一步就断掉
            if (item.factorItem()) {
                continue;
            }
            // 🔴 标了 report_visible=false 的内部键【不产生必填位】：city_code /
            //    district_code / area_type 三个机器码仍然必填、仍然校验、仍然进投影，
            //    只是不上纸。漏掉这一句的话它们会被工厂的补位节 S99 捞回去 ——
            //    纸上多出一章「其他必要信息」，内容还是「城市：510100」那三行，
            //    正是脚本 35 纪律 5 当初要消灭的形状【原样回来】
            if (item.hiddenFromReport()) {
                continue;
            }
            QlzgParamScopeEnum scope = item.scopeEnum();
            if (scope == QlzgParamScopeEnum.PARAM) {
                continue;
            }
            if (resultReport && scope != QlzgParamScopeEnum.REPORT_FIELD) {
                continue;
            }
            required.add(item);
        }
        return required;
    }

    /**
     * ② 的第二半：<b>启用中的拦截规则</b>要读的章节，都要在模板里有位置
     *
     * <p>🔴🔴 这一道是<b>实测</b>逼出来的，不是防御性编程。平台自己生成的结果报告模板
     * （{@code QlzgPlatformTemplateFactory} 只放十节）闸 B <b>PASSED</b>、发布成功，
     * 而 R20 要的 S07A / S07B、R25 要的 S06、R27 要的 S09 一节都不在里面 ——
     * 十五个键一个位置都没有。用那份模板出的报告 {@code block_count = 10}、
     * 闸 C 是 ENFORCE，<b>永远定不了稿</b>，而评估师在作业台上修不了：
     * 章节树是发布那一刻冻结的快照，版本行不可变。
     *
     * <p>🔴 上面那道 {@link #checkReverse} 为什么抓不到它：那一道的必填集来自
     * {@code param_schema} 的 {@code required = true}，而这十五个键<b>一个都不在</b>
     * {@code param_schema} 里，它们只由 {@code section_schema} 的 {@code field_keys} 声明。
     * 两份 schema 是同一个品类的两半，而闸 B 原先只查了其中一半。
     *
     * <p>🔴 要求「几格」按节的<b>事实形状</b>分两种，判据见
     * {@link QlzgSectionFactExtractor#factBackedKeys}：
     * 一格一个布尔的那四节（S04 / S06 / S08 / S12）要求<b>每一格</b>都有位置
     * （expr 是合取，少一格就是少一个恒为 {@code false} 的布尔）；
     * 其余各节的事实是整节正文算出来的，只要求<b>至少一格</b>。
     *
     * <p>⚠️ 章节码在这份品类的树里<b>不存在</b>时跳过，不报：
     * 那种规则自己带着守卫（R20 的前半是
     * {@code category.categoryCode != 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' || …}），
     * 换一个没有 S07A 的品类它恒通过。报出来的话，设备品类的每一份模板都会被
     * 一条与它无关的抵押规则拦住发布，而报错指着一个这个品类压根没有的章节名。
     */
    private static void checkRuleDemandedSections(QlzgFieldMapping mapping,
                                                  QlzgSectionSchema sectionSchema,
                                                  List<QlzgReviewRuleDO> runnableRules,
                                                  List<QlzgClosureFinding> sink) {
        if (sectionSchema == null) {
            return;
        }
        Map<String, Set<String>> demanded = QlzgRuleDemandedSections.demandedByRule(runnableRules);
        if (demanded.isEmpty()) {
            return;
        }
        List<String> present = mapping.mappedFieldKeys();
        for (QlzgSectionSchema.Node node : sectionSchema.flatten()) {
            Set<String> ruleCodes = demanded.get(node.code());
            if (ruleCodes == null) {
                continue;
            }
            List<String> factBacked = QlzgSectionFactExtractor.factBackedKeys(node.code());
            if (!factBacked.isEmpty()) {
                for (String key : factBacked) {
                    if (!present.contains(key)) {
                        sink.add(QlzgClosureFinding.blocking(
                                QlzgClosureFindingTypeEnum.MISSING_RULE_DEMANDED_SECTION,
                                null, key,
                                rulesOf(ruleCodes) + " 要读「" + node.title() + "」（"
                                        + node.code() + "）的 " + key
                                        + " 那一格，而模板里没有它的位置。"
                                        + neverFinalizable()));
                    }
                }
                continue;
            }
            boolean anyPlaced = node.fieldKeys().stream().anyMatch(present::contains);
            if (!anyPlaced) {
                sink.add(QlzgClosureFinding.blocking(
                        QlzgClosureFindingTypeEnum.MISSING_RULE_DEMANDED_SECTION,
                        null, null,
                        rulesOf(ruleCodes) + " 要读「" + node.title() + "」（" + node.code()
                                + "）的正文，而这一节在模板里一个位置都没有（品类给它声明了 "
                                + node.fieldKeys().size() + " 个键："
                                + String.join("、", node.fieldKeys())
                                + "，放进去任意一个就能让这一节有正文）。" + neverFinalizable()));
            }
        }
    }

    /**
     * 🔴 这一句是整条发现里最要紧的半句，所以抽出来只写一份
     *
     * <p>它要说清的是「为什么不能等到出报告的时候再补」：
     * 章节树随版本行冻结、版本行不可变，而闸 C 在 ENFORCE 档下按 BLOCK 拦定稿 ——
     * 于是「先发一版、发现问题再改」这条路是<b>走不通</b>的，
     * 唯一的出路是重新发布一版模板。不写这半句的话，评估师会去作业台上找那一格，
     * 找不到就认定平台坏了
     */
    private static String neverFinalizable() {
        return "渲染出来这一节恒为空，那条规则会对用这份模板出的每一份报告判拦截（BLOCK），"
                + "而闸 C 在 ENFORCE 档下按它拦住定稿。作业台上补不出这个位置 —— "
                + "章节树是发布那一刻冻结的快照，版本行不可改，"
                + "出路只有下载 docx、在 Word 里给这一节留位置、再重新上传发布一版";
    }

    private static String rulesOf(Set<String> ruleCodes) {
        return "启用中的拦截规则【" + String.join("、", ruleCodes) + "】";
    }

    /**
     * 章节树的 {@code sort} 交叉检查
     *
     * <p>🔴 它<b>不是</b>占位符问题，但必须在同一个时刻报：
     * 「扁平按 sort 升序就是文档顺序」这个前提一旦破了，渲染出来的报告会把
     * 「市场比较法」排在「实地查勘」<b>之后</b>，而<b>没有任何一处会报错</b>。
     * 详见 {@link QlzgSectionSchema#sortViolations()}
     */
    private static void checkSectionSort(QlzgSectionSchema sectionSchema,
                                         List<QlzgClosureFinding> sink) {
        if (sectionSchema == null) {
            return;
        }
        for (String violation : sectionSchema.sortViolations()) {
            sink.add(QlzgClosureFinding.blocking(
                    QlzgClosureFindingTypeEnum.SECTION_SORT_VIOLATION, null, null,
                    "章节树顺序不合法：" + violation + "。要修的是品类定义"
                            + "（品类管理页），改完再重新发布模板 —— 模板冻结的是发布那一刻的快照"));
        }
    }

    // ==================== ③ 渲染预演 ====================

    /**
     * 闸 B ③：用样例数据<b>真渲染一次</b>，扫产物里残留的占位符
     *
     * <p>🔴 返回<b>渲染产物字节</b>而不只是发现清单：
     * 那一份字节正是 {@code qlzg_template_version.sample_render_file_id} 要存的东西
     * （§11.17.8：30 年后不必重渲染就能比对版式）。
     * 让调用方自己再渲一次的话，「被校验的那一份」与「被存档的那一份」就是两次渲染的结果 ——
     * 而测试 #30 要拿重渲染的产物与归档件的 {@code sha256} 比对，
     * 两次渲染只要有一处不确定性，那条测试就会变成「偶尔红」，
     * 下一个人会去查渲染器而不是查这里
     */
    public static Rehearsal runRehearsal(byte[] templateBytes,
                                         QlzgPlaceholderScanner.ScanResult scan,
                                         QlzgFieldMapping mapping,
                                         List<QlzgParamSchemaItem> paramSchema,
                                         QlzgSectionSchema sectionSchema) {
        Map<String, Object> model =
                QlzgSampleRenderModel.build(scan, mapping, paramSchema, sectionSchema);
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(templateBytes, model);
        if (!outcome.success()) {
            return Rehearsal.failed(List.of(QlzgClosureFinding.blocking(
                    QlzgClosureFindingTypeEnum.RENDER_FAILED, null, null,
                    "样例渲染失败：" + outcome.failureReason())), outcome.failureReason());
        }
        List<QlzgPlaceholder> residuals;
        try {
            residuals = QlzgDocxRenderer.residuals(outcome.bytes());
        } catch (IOException e) {
            // 🔴 渲染出来的字节自己读不回来 —— 那是产物坏了，按渲染失败处理，
            //    而不是让它变成一个「闸 B ③ 没跑」的静默绿
            log.warn("[runRehearsal][渲染产物读不回来]", e);
            String reason = "渲染产物读不回来：" + e.getClass().getSimpleName();
            return Rehearsal.failed(List.of(QlzgClosureFinding.blocking(
                    QlzgClosureFindingTypeEnum.RENDER_FAILED, null, null, reason)), reason);
        }
        List<QlzgClosureFinding> findings = new ArrayList<>(residuals.size());
        for (QlzgPlaceholder residual : residuals) {
            findings.add(QlzgClosureFinding.blocking(
                    QlzgClosureFindingTypeEnum.RENDER_RESIDUAL,
                    residual.source(), residual.name(),
                    "渲染之后 " + residual.location() + " 仍留着 " + residual.source()
                            + "，它会原样印在交付给委托方的报告上"));
        }
        return new Rehearsal(findings, outcome.bytes(), null);
    }

    /**
     * ③ 的结果：发现清单 + 渲染产物
     *
     * @param findings      发现清单（渲染失败时也有一条，所以永不为空即永不为 {@code null}）
     * @param renderedBytes 渲染产物；失败时为 {@code null}
     * @param failureReason 渲染失败的原因；成功时为 {@code null}
     */
    public record Rehearsal(List<QlzgClosureFinding> findings, byte[] renderedBytes,
                            String failureReason) {

        public Rehearsal {
            findings = findings == null ? List.of() : List.copyOf(findings);
        }

        static Rehearsal failed(List<QlzgClosureFinding> findings, String reason) {
            return new Rehearsal(findings, null, reason);
        }

        public boolean success() {
            return renderedBytes != null && renderedBytes.length > 0;
        }
    }

    // ==================== 措辞 ====================

    private static String label(QlzgParamSchemaItem item) {
        return item.getLabel() == null || item.getLabel().isBlank()
                ? item.getKey() : item.getLabel();
    }

    private static String describeAllowed(Set<String> allowed) {
        return "字段清单（共 " + allowed.size() + " 个允许的键：param_schema 的键 "
                + "∪ section_schema 声明的键 ∪ 平台结构件）";
    }

    private static String describeStructural(String name) {
        String required = QlzgTemplateModelKeys.requiredSignOf(name);
        if ("?".equals(required)) {
            return "一个区块对（要循环渲染的内容）";
        }
        if ("#".equals(required)) {
            return "一张表格";
        }
        if ("@".equals(required)) {
            return "一个图片位";
        }
        return "平台结构件";
    }

}
