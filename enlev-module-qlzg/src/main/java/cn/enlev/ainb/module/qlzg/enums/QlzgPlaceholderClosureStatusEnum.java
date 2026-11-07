package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 闸 B 左移的静态校验结果：{@code qlzg_template.placeholder_closure_status}
 * 与 {@code qlzg_template_version.placeholder_closure_status}
 *
 * <h3>🔴 三态，且状态值<b>全文统一</b>为这三个</h3>
 * §11.17.6 的口径统一声明：§19.2 的 D15 验收项里写的 {@code CLOSED} <b>是笔误</b>，
 * 一律以 {@link #PASSED} 为准。
 * 🔴 这条要在枚举上写下来，因为 D15 是<b>评估师签字</b>的验收项 ——
 * 验收人拿着写 {@code CLOSED} 的那份判据去查库，查不到，
 * 然后认为平台没做，而平台做了。
 *
 * <h3>🔴 闸 B 有<b>三道</b>，第三道是二轮新增的，也是唯一能抓住跨 run 拆裂的</h3>
 * <table border="1">
 * <tr><th>道</th><th>校验</th><th>抓得住 / 抓不住</th></tr>
 * <tr><td>① 正向</td><td>模板里每个 {@code {{x}}} 都要能在该品类
 *     {@code section_schema} 的 field 清单里找到</td>
 *     <td>抓住「模板里有平台不认识的占位符」；🔴 <b>抓不住</b>跨 run 拆裂的
 *     占位符（根本扫不到）</td></tr>
 * <tr><td>② 反向</td><td>品类<b>必填</b> field 都要在模板里有位置</td>
 *     <td>抓住「渲染出来必填项是空的」—— 否则 R13–R30 会在<b>出稿期</b>才炸，
 *     浪费一整轮</td></tr>
 * <tr><td>🔴 ③ 渲染预演</td><td>用样例数据<b>真渲染一次</b>，扫产物里残留的
 *     {@code &#123;&#123;} / {@code &#125;&#125;} / {@code &#123;xxx&#125;}</td>
 *     <td>🔴 <b>只有这一道能抓住跨 run 拆裂</b>。这也是为什么「真渲染预览」
 *     那条 UX 硬要求不只是体验问题，<b>它是校验手段</b></td></tr>
 * </table>
 *
 * <h3>🔴 跨 run 拆裂是模板制作里最容易失败的一步</h3>
 * Word 会把 {@code &#123;&#123;} 和 {@code &#125;&#125;} 拆进不同的 run ——
 * 拼写检查、输入法切换、修订痕迹、复制粘贴都会造成。
 * poi-tl <b>扫不到</b>跨 run 的占位符，于是它会以「一段普通文字」的身份留在产物里。
 * 🔴 失败的表现是「渲染出来的 Word 里还留着 {@code &#123;&#123;building_area&#125;&#125;} 这行字」，
 * 而客户会认为这是<b>平台坏了</b>，不会认为是自己的 Word 有问题。
 * 所以设计器必须提供「一键规整占位符」按钮（把跨 run 的合并成单一 run，
 * 并给出「规整了 N 处」的清单）。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgPlaceholderClosureStatusEnum {

    /**
     * 未校验。模板刚上传、还没跑闸 B 时的状态
     *
     * <p>🔴 {@code PENDING} <b>不允许发布</b>，与 {@link #FAILED} 同样拦 ——
     * 但错误码要分开：FAILED 说「校验没过，这是明细」，
     * PENDING 说「你还没点校验」。合成一条的话，
     * 评估师会去改一个本来没问题的 Word 模板，改坏版式的代价比多一次点击高得多
     */
    PENDING("PENDING", "未校验"),

    /**
     * 三道全过，可发布。🔴 发布即写入 {@code qlzg_template_version}、
     * {@code is_current = true}，旧版 {@code is_current = false}
     */
    PASSED("PASSED", "校验通过"),

    /**
     * 至少一道没过，禁止发布（{@code TEMPLATE_PLACEHOLDER_NOT_CLOSED}）。
     * 逐条明细在 {@code placeholder_closure_detail}
     */
    FAILED("FAILED", "校验未通过"),
    ;

    private final String status;
    private final String description;

    public static QlzgPlaceholderClosureStatusEnum of(String status) {
        for (QlzgPlaceholderClosureStatusEnum item : values()) {
            if (item.status.equals(status)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 能不能发布 / 能不能用来出报告
     */
    public boolean publishable() {
        return this == PASSED;
    }

}
