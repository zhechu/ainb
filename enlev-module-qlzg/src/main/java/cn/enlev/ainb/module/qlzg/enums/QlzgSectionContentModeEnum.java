package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 章节内容的来源：{@code qlzg_report_section.content_mode}
 *
 * <h3>🔴 它记的是「这一节的<b>文字</b>从哪来」，不是「这一节有没有内容」</h3>
 * 「有没有内容」由渲染状态与字段值判；本列回答的是 R20 那类结构规则之外的一个问题：
 * <b>这一节是模板里写死的、还是评估师点话术点出来的、还是 AI 写的</b>。
 * 三者混在一节里就是 {@link #MIXED}。
 *
 * <h3>🔴 {@link #STATIC} 与 §11.17.1 的边界表是同一件事</h3>
 * 那张表写明「平台管章节的<b>存在与否</b>与<b>顺序</b>，不管字体字号行距」——
 * 免责声明、估价师声明这类段落，机构在 Word 里就已经写好了，
 * 平台<b>不</b>去动它的文字。渲染时它们原样留在 docx 里，
 * 对应的章节就是 {@link #STATIC}。
 * 🔴 所以 {@link #STATIC} 不是「没做完」，它是「这节本来就不归平台写」。
 * 把它当成待办去提示评估师，等于让他在报告作业台里重抄一遍自己 Word 里已有的两段话
 * —— 而 §11.17.1 判决里明写「评估师不接受在网页里重排一遍我已经排好的 Word」。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgSectionContentModeEnum {

    /**
     * 静态文本。模板 docx 里已经写好的段落，平台不生成、不改写
     */
    STATIC("STATIC", "模板静态文本"),

    /**
     * 话术。🔴 M0 下这一档是主力：评估师在右栏点一条话术，
     * 它连同其中的 {@code {field_key}} 占位符一起写入本节
     */
    PHRASE("PHRASE", "话术"),

    /**
     * AI 生成（I9，M2）
     */
    AI("AI", "AI 生成"),

    /**
     * 混合。一节里既有话术段落也有人工补写的段落
     *
     * <p>🔴 本档<b>不是</b>兜底：一节的文字被点过话术、又被手工改过之后就是 MIXED，
     * 而这是 M0 下最常见的一档（§11.6.6 承认话术库覆盖不到的长尾约 10–20%）。
     * 把它记成 PHRASE 的话，「这一节有多少字是人写的」就查不出来了，
     * 而那个数字正是 I26 判断「该往话术库里补哪一节」的唯一依据
     */
    MIXED("MIXED", "混合"),
    ;

    private final String mode;
    private final String description;

    public static QlzgSectionContentModeEnum of(String mode) {
        for (QlzgSectionContentModeEnum item : values()) {
            if (item.mode.equals(mode)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 这一节是不是需要平台去「产出文字」
     *
     * <p>🔴 {@link #STATIC} 返回 {@code false}：报告作业台不该给它一个
     * 「点话术」的入口，见类注释
     */
    public boolean needsContent() {
        return this != STATIC;
    }

}
