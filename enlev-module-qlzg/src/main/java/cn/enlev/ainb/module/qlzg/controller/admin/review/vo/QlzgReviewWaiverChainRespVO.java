package cn.enlev.ainb.module.qlzg.controller.admin.review.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 管理后台 - 一份报告 / 一个项目的<b>整条</b>复核档位变更链 Response VO
 *
 * <h3>🔴 三段分开展示，前端<b>不要</b>把它们合并成一个时间线</h3>
 * 理由写在 {@code QlzgReviewWaiverChain} 的类注释里，这里只记界面侧的那一半：
 * 合并之后要跨作用域比时间戳，而 {@code create_time} 的精度是<b>秒</b>
 * （DDL 里是 {@code datetime} 不是 {@code datetime(3)}），
 * 「撤销旧的 + 插入恢复行」两步落在同一秒内 —— 谁在前由存储顺序决定。
 * 于是合并时间线会<b>偶尔</b>把「机构 3 月关的」排到「项目 4 月调的」后面，
 * 而读者无从判断那是排序错了还是真的有人反着改过。
 * 分段展示时这个问题不存在，因为段内顺序是我们自己定的。
 *
 * <h3>⚠️ 三段都可能为空，前端要能渲染「本级没有变更记录」</h3>
 * 🔴 三段<b>全</b>为空时，那个「查看变更记录」的链接本身就不该出现 ——
 * 点进去是三个空面板，而旁边的灰条写着「本机构已关闭机器复核（张三，2026-03-14）」，
 * 两处对不上的表现是用户以为界面在胡说
 * （{@code QlzgReviewWaiverChain#empty()} 就是给这个判断用的）
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 复核档位变更链 Response VO")
@Data
public class QlzgReviewWaiverChainRespVO {

    @Schema(description = "三级里有没有任何一行留痕。false 时「查看变更记录」这个入口"
                    + "不该出现在界面上", example = "true")
    private Boolean hasAny;

    @Schema(description = "报告级留痕，新的在前。报告级是三级里唯一会重算"
                    + " review_mode_effective 的一级，所以这一段非空时"
                    + "「这份报告当时按哪一档过的闸」的答案就在这里")
    private List<QlzgReviewWaiverRespVO> reportLevel;

    @Schema(description = "项目级留痕，新的在前")
    private List<QlzgReviewWaiverRespVO> projectLevel;

    @Schema(description = "机构级留痕，新的在前。🔴 这一段与「机构内控配置」页那个"
                    + "历史列表是同一份数据，两处显示必须一致")
    private List<QlzgReviewWaiverRespVO> orgLevel;

}
