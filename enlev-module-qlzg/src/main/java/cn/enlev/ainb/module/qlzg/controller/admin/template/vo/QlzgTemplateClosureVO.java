package cn.enlev.ainb.module.qlzg.controller.admin.template.vo;

import cn.enlev.ainb.module.qlzg.enums.QlzgClosureFindingTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgPlaceholderClosureStatusEnum;
import cn.enlev.ainb.module.qlzg.service.template.QlzgClosureFinding;
import cn.enlev.ainb.module.qlzg.service.template.QlzgClosureResult;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 闸 B（占位符闭合校验）结论的 Response VO —— 设计器<b>红条与黄条</b>的数据源
 *
 * <h3>🔴 三个动作（解析 / 保存映射 / 发布 / 预览）返回的都是这一份形状</h3>
 * §11.17.3 第 ② 条要的是「未映射 &gt; 0 时<b>当场</b>告诉他」，而「当场」有四个时刻。
 * 四个时刻各返回一个形状的话，前端要写四份渲染逻辑，
 * 而它们显示的其实是<b>同一件事</b>：这一份模板现在有哪些占位符闭合不了、为什么。
 *
 * <h3>🔴 {@code blocking} 在<b>每一条发现</b>上，不从 {@code type} 推</h3>
 * 理由写在 {@link QlzgClosureFindingTypeEnum} 的类注释里：
 * {@code placeholder_closure_detail} 随版本冻结、随归档活 30 年，
 * 阻断性若由类型推出来，那么今天改一次政策，
 * 2026 年写下的那一份明细在 2056 年就会被按 2056 年的政策重新解释。
 * 所以 VO 这里<b>原样透传</b>那个标记，不做任何「按类型重新判一次」的方便之举。
 *
 * <h3>🔴 {@code typeDescription} 与 {@code statusDescription} 由后端给</h3>
 * 前端没有 qlzg 的字典（{@code DICT_TYPE} 里一个 qlzg 项都没有，是刻意的），
 * 让它自己维护一份「枚举码 → 中文」的表就是同一个事实的第二份拷贝 ——
 * 而它漂开的表现是界面上显示 {@code UNKNOWN_FIELD} 这个码，
 * 评估师看不懂，只会认为平台在跟他说机器话。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 闸 B 占位符闭合结论 VO")
@Data
public class QlzgTemplateClosureVO {

    @Schema(description = "三态：PENDING 未跑过 / PASSED 通过 / FAILED 有阻断项", example = "FAILED")
    private String status;

    @Schema(description = "三态的中文说法（拼装字段，不落库）", example = "有阻断项")
    private String statusDescription;

    @Schema(description = "是否通过。🔴 前端【不要】自己按 findings 再算一次：算两次就会漂",
            example = "false")
    private Boolean passed;

    @Schema(description = "阻断项条数。🔴 它就是 TEMPLATE_PLACEHOLDER_NOT_CLOSED 报错里的第二个参数，"
            + "两处数字必须一致，否则评估师按着报错的数字去改、改完发现面板上的数没变小", example = "3")
    private Integer blockingCount;

    @Schema(description = "全部发现（含非阻断的）。🔴 不只给阻断项：非阻断的那一批是"
            + "「当年为什么这一处是空的」的唯一记录，界面上是黄条不是红条")
    private List<FindingVO> findings;

    public static QlzgTemplateClosureVO of(QlzgClosureResult closure) {
        if (closure == null) {
            return null;
        }
        QlzgTemplateClosureVO vo = new QlzgTemplateClosureVO();
        QlzgPlaceholderClosureStatusEnum status = closure.status();
        vo.setStatus(status == null ? null : status.getStatus());
        vo.setStatusDescription(status == null ? null : status.getDescription());
        vo.setPassed(closure.passed());
        vo.setBlockingCount(closure.blockingCount());
        List<FindingVO> findings = new ArrayList<>(closure.findings().size());
        for (QlzgClosureFinding finding : closure.findings()) {
            findings.add(FindingVO.of(finding));
        }
        vo.setFindings(findings);
        return vo;
    }

    /**
     * 一条发现 —— 界面上的<b>一行</b>
     *
     * <p>🔴 {@code message} 是给人读的整句，{@code type} 是给程序分派的码，
     * 两个都给：模板设计器要按类型分组（阻断项红条、非阻断项黄条），
     * 而评估师要读的是那句话。只给码的话他要自己去查表，
     * 只给话的话 I26 的「模板迁移助手」就得按中文串分派 —— 改一个字弄坏三处
     */
    @Schema(description = "闸 B 的一条发现")
    @Data
    public static class FindingVO {

        @Schema(description = "发现类型码，取值见 QlzgClosureFindingTypeEnum", example = "UNKNOWN_FIELD")
        private String type;

        @Schema(description = "发现类型的中文说法（拼装字段）", example = "映射到了品类字段清单之外的键")
        private String typeDescription;

        @Schema(description = "🔴 是否阻断发布。原样透传当年判定的结果，不按类型重推", example = "true")
        private Boolean blocking;

        @Schema(description = "涉及的占位符原文（含花括号与语法符号），可为空", example = "{{#case_table}}")
        private String placeholder;

        @Schema(description = "涉及的字段键，可为空", example = "building_area")
        private String fieldKey;

        @Schema(description = "给人读的整句", example = "占位符 {{套内面积}} 映射到了品类字段清单之外的键")
        private String message;

        public static FindingVO of(QlzgClosureFinding finding) {
            if (finding == null) {
                return null;
            }
            FindingVO vo = new FindingVO();
            QlzgClosureFindingTypeEnum type = finding.type();
            vo.setType(type == null ? null : type.getType());
            vo.setTypeDescription(type == null ? null : type.getDescription());
            vo.setBlocking(finding.blocking());
            vo.setPlaceholder(finding.placeholder());
            vo.setFieldKey(finding.fieldKey());
            vo.setMessage(finding.message());
            return vo;
        }
    }

}
