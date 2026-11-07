package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeSourceEnum;

/**
 * 三级复核配置解析的<b>完整</b>结果 —— 档位 + 哪一级给的 + 那一次决定的留痕行
 *
 * <h3>🔴 三个组件必须一起返回，拆开就会有一半被忘掉</h3>
 * {@code qlzg_report} 上要写三列：{@code review_mode_effective}、{@code gate_c_bypassed}、
 * {@code review_waiver_id}。前两列能从 {@link #mode} 派生
 * （{@link QlzgReviewModeEnum#bypassesGateC()}），第三列<b>不能</b> ——
 * 它要按 {@link #source} 去对应的作用域里找那一行留痕。
 *
 * <p>🔴 只返回 {@code mode} 的话，调用方要么自己再找一遍留痕
 * （于是「按哪一级找」这个知识散到两处，两处漂开的表现是
 * 报告上写着 OFF 而 {@code review_waiver_id} 是空的 ——
 * 那正是 {@code REVIEW_OFF_UNTRACED} 要拦的状态，而它会在<b>每一份</b>
 * 继承来的 OFF 报告上触发），要么干脆不写第三列（I4 就是这个状态，
 * 于是 {@code QlzgReviewWaiverMapper#selectTracedCandidatesByReportId}
 * 的注释里那句「第 ① 步在 I4 之后大概率是空的」成了真的）。
 *
 * <h3>🔴 {@link #source} 不是日志用的装饰</h3>
 * 它是 {@code review_mode_effective} 那一列<b>没有</b>存下来的那半个事实：
 * 「这份报告的 OFF 是机构配的还是项目配的」。排查方向因此完全不同 ——
 * 机构级去查 {@code qlzg_org_review_config} 与它的留痕，
 * 项目级去查 {@code qlzg_project.review_mode}。
 * {@link QlzgReviewModeEnum#of} 的注释里点名要求把这一步从枚举里挪出来，
 * 理由就是「{@code review_mode_effective} 存在的理由恰恰是要能回答那个问题」，
 * 而它单独回答不了。
 *
 * @param mode     解析出来的生效档位，<b>永不为 null</b>
 *                 （三级全空时是 {@link QlzgReviewModeEnum#PLATFORM_DEFAULT}）
 * @param source   这个档位是哪一级给的，<b>永不为 null</b>
 * @param waiverId 授权这个档位的那一行 {@code qlzg_review_waiver}，
 *                 🔴 <b>可空</b>，且为空有三种完全不同的原因：
 *                 <ol>
 *                 <li>{@code source = PLATFORM}：没有人做过决定，本来就没有留痕
 *                     （{@link QlzgReviewModeSourceEnum#hasWaiverRow()} 为假）；</li>
 *                 <li>档位是 ENFORCE 且从没变更过：DDL 原话「ENFORCE 且无变更史时为 null」；</li>
 *                 <li>🔴 <b>档位是 OFF 却找不到留痕</b>：这是<b>事故</b>，
 *                     只可能是有人绕过 Service 直接改了 {@code qlzg_org_review_config}
 *                     或 {@code qlzg_project.review_mode}。
 *                     调用方<b>必须</b>把它报出来（{@code createReport} 打 WARN，
 *                     定稿时 {@code requireTraced()} 抛 {@code REVIEW_OFF_UNTRACED}），
 *                     🔴 <b>不许</b>静默当成第 ② 种</li>
 *                 </ol>
 * @author 走进新时代
 */
public record QlzgReviewModeResolution(QlzgReviewModeEnum mode,
                                       QlzgReviewModeSourceEnum source,
                                       Long waiverId) {

    public QlzgReviewModeResolution {
        if (mode == null) {
            throw new IllegalArgumentException("mode 不得为 null：三级全空时应当是 PLATFORM_DEFAULT");
        }
        if (source == null) {
            throw new IllegalArgumentException("source 不得为 null：它要回答「哪一级给的这个档位」");
        }
        if (source == QlzgReviewModeSourceEnum.PLATFORM && waiverId != null) {
            throw new IllegalArgumentException("source = PLATFORM 而 waiverId = " + waiverId
                    + "。平台默认档位没有任何人做过决定，不存在对应的留痕行 —— "
                    + "给出一个 id 会让报告指向一行与本档位无关的留痕，"
                    + "而那一行是要在质询现场被念出来的");
        }
    }

    /**
     * 生效档位是 OFF、却没有授权它的留痕行 —— 上面第 ③ 种情况
     *
     * <p>🔴 调用方<b>必须</b>判它。这是「有人绕过 Service 直接改库」的唯一可观察信号：
     * 那条路不写 {@code qlzg_review_waiver}，所以配置列写着 OFF、留痕表里没有行，
     * 两边都返回 200。不判的话这份报告能一路走到定稿，
     * 然后被 {@code REVIEW_OFF_UNTRACED} 拦下 —— 报错指着报告，
     * 而真相是<b>机构的配置行</b>被改坏了，排查的人会去查这份报告做了什么。
     */
    public boolean offWithoutWaiver() {
        return mode == QlzgReviewModeEnum.OFF && waiverId == null;
    }

    /** 这份报告是不是走了非强制通道 → {@code qlzg_report.gate_c_bypassed} */
    public boolean gateCBypassed() {
        return mode.bypassesGateC();
    }

}
