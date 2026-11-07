package cn.enlev.ainb.module.qlzg.service.material;

import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import cn.hutool.core.date.DatePattern;
import cn.hutool.core.date.LocalDateTimeUtil;
import cn.hutool.core.util.StrUtil;
import lombok.Data;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 「定稿后补料」披露块的文本生成器（§11.1.1（二）② / R28 子条件 / 测试 #38 断言 ④）
 *
 * <h3>🔴 这条披露<b>不能被关闭</b>，所以本类没有任何开关参数</h3>
 * §11.1.1 的原话：「平台不能阻止评估师补料，但平台必须让『补料发生在定稿之后』这件事
 * <b>无法被隐藏</b>」；测试 #38 断言 ⑤ 就是「机构级配置里没有这个开关」。
 * 定稿后悄悄换资料是评估纠纷里最常见的指控之一 ——
 * 一个能被机构管理员关掉的披露，等于把这条防线交给最有可能想关掉它的人。
 * 🔴 所以这里<b>不读任何配置</b>：不是「默认打开、可以关」，是根本没有关的地方。
 *
 * <h3>🔴 R28 只在 {@code review} 模块开启时才<b>拦</b>，但披露属于 {@code core}</h3>
 * §11.1.1「规则联动」那一行：模块关闭时仍然照算、照标红、照写披露段。
 * 于是本类<b>不知道</b> {@code review} 模块装没装 —— 它只生成文本，
 * 拦不拦是 I5 的规则引擎按退化形态决定的事。
 *
 * <h3>🔴 为什么披露正文被拆成 {@link Disclosure#getFactText()} 与
 * {@link Disclosure#getConclusionText()} 两段，而不是一个 {@code text}</h3>
 * §11.1.1 给的那句范本是：
 * <pre>
 * 本报告定稿日为 2026-10-25；下列 N 份资料于定稿后补充取得（清单见附件），
 * <b>其内容未改变本报告已出具的评估结论</b>
 * </pre>
 * 后半句是一个<b>评估师才能下的判断</b>，而前半句是<b>平台自己就能证明的事实</b>
 * （两个时间戳一比就出来了）。拼成一个字符串交出去，I4 就只有「整段插入」一种选择 ——
 * 于是平台替评估师在报告里写下了一句他可能根本没读过的专业判断，
 * 而这句话是要他签名负责的。
 *
 * <p>拆成两段之后，这个分工变成<b>结构上的</b>而不是注释里的：
 * {@code factText} 无条件渲染，{@code conclusionText} 由 I4 挂在评估师的确认动作后面
 * （与 R47 手动案例披露是同一条纪律：「披露文本由平台生成、评估师确认」）。
 *
 * <p>🔴 若补进来的资料<b>确实</b>改变了结论，正确动作是新建 {@code qlzg_report_version}，
 * 不是把这句断言改掉 —— §9.4 纪律 1「不许改原件」。改文本能让报告读起来自洽，
 * 而原件上那个定稿时刻<b>仍然</b>是没有这份资料的。
 *
 * <h3>⚠️ I1 只交付本类与 {@code QlzgMaterialService#getPostFinalizeMaterials}，不接线</h3>
 * 判据 {@code qlzg_material.create_time > qlzg_report.finalized_at} 的右边那一列在 I4 才存在。
 * 🔴 刻意<b>不</b>提前塞一个恒为 null 的占位：前端会把它渲染成
 * 「本项目没有定稿后补料」，而那恰好是<b>错的</b> ——
 * 「不知道」和「没有」在报告里读起来是同一句话。
 *
 * @author 走进新时代
 */
@Component
public class QlzgMaterialDisclosureBuilder {

    /**
     * 导出的附件清单里，这批资料单独成的那个组名（§11.1.1「导出留痕」）
     *
     * <p>🔴 单独成组而不是混在主清单里按时间排序：
     * 混排之后「哪几份是定稿后补的」要靠读者自己比对两个时间列，
     * 而附件清单恰恰是质询时最先被翻的那一页。
     */
    public static final String ATTACHMENT_GROUP_NAME = "定稿后补充资料";

    /**
     * 生成披露块
     *
     * @param finalizedAt 报告<b>首次</b>定稿时刻（{@code qlzg_report.finalized_at}，只写一次、永不更新）。
     *                    🔴 不可为空：拿不到定稿时刻就不要生成披露 ——
     *                    「没拿到定稿时间所以不披露」与「本项目没有定稿后补料」
     *                    在报告里是同一句话，而前一句是错的
     * @param materials   定稿后补入的资料，取自
     *                    {@code QlzgMaterialService#getPostFinalizeMaterials}
     * @return 没有补料时返回 null（不是「空文本的 Disclosure」）——
     *         调用方据此决定这一节要不要出现，而 R28 要求「空节必须显式写『无特别事项说明』」，
     *         那是<b>整节</b>的规矩，不是本块的：本节还可能有手动案例披露（R47）、
     *         单一方法理由（R02）等别的来源
     */
    public Disclosure build(LocalDateTime finalizedAt, List<QlzgMaterialDO> materials) {
        if (finalizedAt == null || materials == null || materials.isEmpty()) {
            return null;
        }
        Disclosure disclosure = new Disclosure();
        disclosure.setFinalizedAt(finalizedAt);
        disclosure.setMaterialCount(materials.size());
        disclosure.setFactText(StrUtil.format("本报告定稿日为 {}；下列 {} 份资料于定稿后补充取得（清单见附件）。",
                LocalDateTimeUtil.format(finalizedAt, DatePattern.NORM_DATE_PATTERN), materials.size()));
        disclosure.setConclusionText("其内容未改变本报告已出具的评估结论。");
        return disclosure;
    }

    /**
     * 附件清单里这一组的逐行条目：文件名 + 上传时间 + 操作人（§11.1.1「导出留痕」）
     *
     * <p>🔴 操作人是必须写的，而且必须是<b>具体的人</b>而不是「系统」：
     * 《资产评估法》第二十六条要求责任落到人。质询时问的是「谁在报告出去之后又塞了一份材料进来」，
     * 一个只有时间没有人的清单回答不了这个问题。
     *
     * @param nicknames 用户编号 → 姓名，由调用方一次批量取回
     *                  （{@code AdminUserApi#getUserList}），🔴 不要逐行查
     */
    public List<String> buildAttachmentEntries(List<QlzgMaterialDO> materials, Map<Long, String> nicknames) {
        if (materials == null || materials.isEmpty()) {
            return List.of();
        }
        List<String> entries = new ArrayList<>(materials.size());
        for (QlzgMaterialDO material : materials) {
            String time = material.getCreateTime() != null
                    ? LocalDateTimeUtil.format(material.getCreateTime(), DatePattern.NORM_DATETIME_MINUTE_PATTERN)
                    : "时间不详";
            String operator = resolveOperator(material.getCreator(), nicknames);
            entries.add(StrUtil.format("{}（{} 由 {} 上传）", material.getFileName(), time, operator));
        }
        return entries;
    }

    /**
     * 解析操作人
     *
     * <p>🔴 解析不出来时写「不详」而不是跳过这一项、也不是留空：
     * 留空在 Word 里渲染成「（2026-10-26 16:40 由  上传）」，
     * 读起来像排版错误，于是有人去「修一下格式」，而真正的问题是这一行没有责任人。
     * 写成「不详」至少让缺的东西是<b>可见</b>的。
     *
     * <p>⚠️ {@code creator} 是 {@code BaseDO} 上的 String，取自登录用户；
     * 定时任务与内部调用产生的行是空的（例如 reaper 补写的行），这类行本来也没有操作人。
     */
    private String resolveOperator(String creator, Map<Long, String> nicknames) {
        if (StrUtil.isBlank(creator) || nicknames == null) {
            return "不详";
        }
        Long userId;
        try {
            userId = Long.valueOf(creator.trim());
        } catch (NumberFormatException e) {
            return "不详";
        }
        String nickname = nicknames.get(userId);
        return StrUtil.isNotBlank(nickname) ? nickname : "用户 " + userId;
    }

    /**
     * 一个披露块
     *
     * <p>🔴 刻意<b>没有</b> {@code getText()} 把两段拼起来：
     * 提供一个「一键拿到完整披露」的方法，就等于把「评估师要不要认下那句判断」
     * 这个决定从 I4 的手里拿走 —— 而它一旦有了 getter，
     * 第一个消费方就会用它，第二个也会，注释里那条分工就没人再看了。
     */
    @Data
    public static class Disclosure {

        /** 报告首次定稿时刻 */
        private LocalDateTime finalizedAt;

        /** 定稿后补入的份数 */
        private int materialCount;

        /** 🔴 平台能自己证明的事实，无条件渲染 */
        private String factText;

        /** 🔴 只有评估师能下的判断，I4 必须挂在他的确认动作后面 */
        private String conclusionText;
    }

}
