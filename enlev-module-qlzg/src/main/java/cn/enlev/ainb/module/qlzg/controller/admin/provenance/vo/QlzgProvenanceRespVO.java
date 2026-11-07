package cn.enlev.ainb.module.qlzg.controller.admin.provenance.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 管理后台 - 溯源<b>弹层行</b> Response VO（清单行 + 原文快照）
 *
 * <h3>🔴 验收 D8 的判据②③都落在本 VO 上</h3>
 * <ul>
 * <li><b>②「弹层里的内容 100% 来自 {@code qlzg_provenance}，没有一句是 LLM 生成的」</b>——
 *     本 VO 的每一列都是那张表上的列，<b>一个 join 都没有</b>
 *     （{@link #sourceTypeDescription} 来自枚举，见父类注释）。
 *     所以这条判据不是靠「我们承诺不接模型」保证的，是靠<b>取数口只有这一张表</b>保证的：
 *     想生成一句也没有地方生成。</li>
 * <li><b>③「MATERIAL 类要能定位到 {@code p{页}#s{段}} 并<b>显示快照本身</b>，
 *     而不是一个链接」</b>——「显示快照本身」就要下发 {@link #snapshotText}，
 *     而它是<b>唯一</b>会把那一列取回来的读路径
 *     （{@code QlzgProvenanceMapper#selectListByFieldId}）。</li>
 * </ul>
 *
 * <h3>🔴 与 {@link QlzgProvenanceListRespVO} 分成两个类，不是为了省流量</h3>
 * 省流量是顺带的（{@code mediumtext} 一列，一份报告几百行）。真正的理由写在父类注释里：
 * 清单路径<b>压根不 select</b> {@code snapshot_text}，于是那里的 DO 上它恒为 {@code null}。
 * 合成一个 VO 的话，「投影没取」与「这条真的没有快照」在 JSON 上<b>无法区分</b>，
 * 而后者是一个必须报出来的缺陷（§11.8.2 要求快照必填）。
 * 🔴 分开之后，清单页上<b>读不到</b>这个属性 —— 读不到就不会误读。
 *
 * <h3>⚠️ {@link #snapshotText} 必须<b>原样</b>渲染</h3>
 * 它是<b>写下来那一刻的原文</b>，包括原文里的换行、多余空格、错别字与全半角混用。
 * 🔴 前端一律用 {@code pre-wrap} 原样显示：
 * <ul>
 * <li><b>不要</b>用 {@code v-html}—— 原文里可能有 {@code <script>}（资料是从外部上传的），
 *     那是存储型 XSS，而本 VO 恰好是全模块唯一一个「把用户文件里的字节直接下发给浏览器」的口；</li>
 * <li><b>不要</b>「顺手美化」（折叠空行、trim、把中文引号规范化）——
 *     三年后质询现场比对的是这一段字节与那份纸质资料，
 *     动过之后就对不上了，而对不上的那一份是<b>平台</b>改的。</li>
 * </ul>
 *
 * <h3>🔴 一格可以有<b>多行</b>，本 VO 是其中一行</h3>
 * 比较法的一个单价同时来自测算与三条案例；写错了要更正时也是<b>再加一行</b>
 * （本表 {@code PROVENANCE_IMMUTABLE}，没有 update）。
 * 所以取数口返回的是 {@code List}，前端<b>不要</b>只渲染第一条 ——
 * 只渲染第一条的话「更正行」永远显示不出来，而两行都在才是诚实的档案。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 溯源弹层行 Response VO（清单行 + 原文快照）")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgProvenanceRespVO extends QlzgProvenanceListRespVO {

    @Schema(description = "原文快照文本。🔴 这是全 VO 唯一一列不在清单视图里的字段，"
            + "也是 §11.8.2「指针会失效、快照不会」那句话的落点："
            + "案例来源网站三年后下线了、origin_url 打不开了，"
            + "报告上那个单价仍要能自证出处，靠的就是这一段字节。"
            + "⚠️ 前端必须【原样】渲染（pre-wrap，不用 v-html、不 trim、不美化），"
            + "理由逐条写在本类注释里",
            requiredMode = Schema.RequiredMode.REQUIRED,
            example = "成交价 1,200,000 元 / 建筑面积 128.60 ㎡ / 成交日期 2025-08-12 / "
                    + "来源 杭州市二手房网签备案系统")
    private String snapshotText;

}
