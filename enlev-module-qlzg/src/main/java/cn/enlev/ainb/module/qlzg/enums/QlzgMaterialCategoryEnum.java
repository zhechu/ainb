package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 资料类别：{@code qlzg_material.category}
 *
 * <h3>🔴 M0 人工归类与 M1 AI 归类写的是<b>同一列</b></h3>
 * 这是方案 §9.2「三档是同一条流水线上的三个开关」的具体体现（§11.1.3）：
 * 缺件检测、附件汇编、规则判定<b>完全不需要知道是哪一档归的类</b>。
 * 区分只落在 {@code classify_source}（MANUAL / AI）与 {@code classify_confidence}
 * （M0 下恒为 NULL，M1 下低于 0.8 回落人工）两列上。
 *
 * <h3>🔴 归类绝不靠文件名匹配</h3>
 * §11.1.1 的上传能力清单里写死了这一条：「新建 Microsoft Word 文档.docx」「扫描件001.pdf」
 * 「微信图片_20261025.jpg」是真实世界里的常态。文件名只作为 {@code file_name} 原样保存与展示。
 * 所以 M0 下这一列<b>只能由人填</b>——不是「先猜一个再让人改」，
 * 猜错了而人没改，比留空更坏：留空会在缺件检测里显示成缺件，猜错会显示成齐了。
 *
 * <h3>🔴 这一列与 {@code checklist_item_code} 是两个维度，不能互相替代</h3>
 * {@code category} 是「这份资料是什么性质」（8 类，固定）；
 * {@code checklist_item_code} 是「它补齐了品类清单里的哪一项」（各品类自己声明，可空）。
 * 缺件检测的集合差走的是后者（§10.2 更正 ①）。
 * 一份委托合同 {@code category=ENTRUST}、{@code checklist_item_code=ENTRUST_CONTRACT}；
 * 委托方多给的一份说明函 {@code category=OTHER}、{@code checklist_item_code=NULL} ——
 * 🔴 后者必须能存，且必须在附件清单里出现。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgMaterialCategoryEnum {

    /** 委托类：评估委托合同、委托方承诺函的原件扫描 */
    ENTRUST("ENTRUST", "委托"),

    /** 权属类：不动产权证、土地证、他项权证 */
    OWNERSHIP("OWNERSHIP", "权属"),

    /** 查勘类：现场照片、查勘记录 */
    SURVEY("SURVEY", "查勘"),

    /** 财务类：报表、专项审计报告 */
    FINANCIAL("FINANCIAL", "财务"),

    /** 发票类 */
    INVOICE("INVOICE", "发票"),

    /** 内控类 */
    INTERNAL_CONTROL("INTERNAL_CONTROL", "内控"),

    /** 承诺函。🔴 与 {@link #ENTRUST} 分开：法第 30 条单独要求它，缺件清单里是独立一项 */
    PROMISE_LETTER("PROMISE_LETTER", "承诺函"),

    /**
     * 其他。
     *
     * <p>🔴 兜底类别<b>必须存在</b>：委托方常常会多给几份与清单无关的材料，
     * 没有兜底类别就只能在「存不进来」和「随便归到一个像的类别里」之间选，
     * 而后者会让缺件检测谎报「齐了」。
     */
    OTHER("OTHER", "其他"),
    ;

    private final String category;
    private final String description;

    public static QlzgMaterialCategoryEnum of(String category) {
        for (QlzgMaterialCategoryEnum item : values()) {
            if (item.category.equals(category)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 报错文案里「可选：…」那一段，形如 {@code ENTRUST（委托） / OWNERSHIP（权属） / …}
     *
     * <h3>🔴 为什么是「码（中文）」成对给，而不是只给其中一样</h3>
     * 接口收的是<b>码</b>（{@code of} 比的就是 {@link #category}），而界面上给人看的是<b>中文</b>
     * （{@code src/views/qlzg/constants.ts} 的 {@code MATERIAL_CATEGORY_OPTIONS}）。
     * 只列中文的话，读到这条报错的人不知道该往请求里填什么；只列码的话他不知道码对应界面上哪一项。
     *
     * <h3>🔴 为什么由本枚举生成，而不是在 {@code ErrorCodeConstants} 里手写一遍</h3>
     * 手写的那一份<b>已经漂过一次</b>：{@code MATERIAL_CATEGORY_UNKNOWN} 原先写的是
     * 「委托合同 / 权属证明 / 查勘资料 / 财务资料 / 发票凭证 / 内控资料 / 承诺函 / 其他」，
     * 而这 8 个词<b>在本仓里一个都不存在</b>（枚举的 description 是「委托 / 权属 / …」，
     * 前端 label 与它逐字一致）。漂移的代价不是难看：一个人照着报错里的「权属证明」
     * 去下拉框里找，找不到，只能猜一个最像的填 —— 而按类注释开头那条纪律，
     * <b>错类比无类更坏</b>（无类在缺件面板上是看得见的缺口，错类会让缺件检测谎报「齐了」）。
     * 生成出来的文案不可能与本枚举不一致，因为它就是本枚举。
     *
     * <p>⚠️ 生成的是<b>纯文本</b>，不带 {@code <b>} 之类的源码标记 ——
     * 这段文字最终由 {@code ElNotification.error} 原样显示，
     * 纪律见 {@code QlzgUserFacingTextGuardTest} 的类注释。
     *
     * @return 8 个取值，按枚举声明顺序，用 {@code  / } 分隔
     */
    public static String optionsText() {
        StringBuilder text = new StringBuilder(values().length * 24);
        for (QlzgMaterialCategoryEnum item : values()) {
            if (text.length() > 0) {
                text.append(" / ");
            }
            text.append(item.category).append('（').append(item.description).append('）');
        }
        return text.toString();
    }

}
