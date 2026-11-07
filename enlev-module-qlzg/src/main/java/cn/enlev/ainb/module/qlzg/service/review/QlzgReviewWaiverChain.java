package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewWaiverDO;

import java.util.List;

/**
 * 一份报告 / 一个项目相关的<b>整条</b>复核档位变更链，按三级分段
 *
 * <h3>🔴 为什么要分段，而不是返回一个扁平列表</h3>
 * 一份报告的档位是三级解析出来的（机构 → 项目 → 报告），
 * 而「变更记录」要回答的问题从来不是「所有相关行按时间排」，
 * 而是「<b>哪一级</b>在什么时候改成了什么」。
 * 扁平列表会把这个问题藏起来：机构级关了一次、项目级又单独调过一次，
 * 排在一起看起来像「同一个人改了两次」，而实际上那是两个不同的决定、
 * 两个不同的作用域、两套不同的权限（§11.9.2.7 第 3 条只拦项目级与报告级）。
 *
 * <h3>🔴 三段<b>各自</b>「新的在前」，段与段之间刻意不合并排序</h3>
 * 合并排序要比较不同作用域的时间戳，而 {@code create_time} 的精度是秒
 * （DDL 里是 {@code datetime} 不是 {@code datetime(3)}），
 * 「撤销旧的 + 插入恢复行」两步落在同一秒内 —— 谁在前由存储顺序决定。
 * 跨作用域合并之后，界面会偶尔把「机构 3 月关的」显示在项目级那一段下面，
 * 而读者无从判断那是显示错了还是真的有人改过。分段展示恰好规避了这个歧义。
 *
 * <h3>🔴 缺哪段就是空列表，<b>不是</b> {@code null}</h3>
 * 前端要按段渲染三个折叠面板，{@code null} 会让它多写三处判空；
 * 而少写一处的表现是页面白屏 —— 一个「没有人改过档位」的正常项目
 * 打开变更记录就报错，那是最容易被当成「这功能是坏的」的失败方式。
 * 紧凑构造器里做的两次判空不是防御性编程，是把这件事在<b>数据形状</b>上钉死。
 *
 * @param reportLevel  报告级留痕（{@code waive_scope = REPORT}），新的在前
 * @param projectLevel 项目级留痕（{@code waive_scope = PROJECT}），新的在前
 * @param orgLevel     机构级留痕（{@code waive_scope = ORG}），新的在前
 * @author 走进新时代
 */
public record QlzgReviewWaiverChain(List<QlzgReviewWaiverDO> reportLevel,
                                    List<QlzgReviewWaiverDO> projectLevel,
                                    List<QlzgReviewWaiverDO> orgLevel) {

    public QlzgReviewWaiverChain {
        reportLevel = reportLevel == null ? List.of() : List.copyOf(reportLevel);
        projectLevel = projectLevel == null ? List.of() : List.copyOf(projectLevel);
        orgLevel = orgLevel == null ? List.of() : List.copyOf(orgLevel);
    }

    /**
     * 三级里<b>有没有任何一行</b>留痕
     *
     * <p>🔴 它是灰条那个「查看变更记录」链接的开关：一行都没有时链接不该出现，
     * 点进去是一个空面板，而空面板旁边写着「本机构已关闭机器复核」——
     * 那正是 {@link QlzgReviewWaiverService#getWaiverChain} 注释里点名的
     * 「用户以为界面在胡说」那种对不上
     */
    public boolean empty() {
        return reportLevel.isEmpty() && projectLevel.isEmpty() && orgLevel.isEmpty();
    }

}
