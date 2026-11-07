package cn.enlev.ainb.module.qlzg.framework.document;

import java.util.List;

/**
 * 模板里扫出来的<b>一个</b>占位符
 *
 * <h3>🔴 本类存在的理由：纸上的字与渲染器认的字是<b>两个集合</b>，差集才是缺陷</h3>
 * 扫描分两遍（见 {@link QlzgPlaceholderScanner}）：一遍按「人眼看到的字面量」扫，
 * 一遍用 poi-tl 自己的 {@code TemplateResolver} 扫。<b>前者减后者</b>就是
 * 「写在模板里、但永远不会被渲染」的那批 —— 它们会原样印在法定报告上。
 *
 * <p>🔴 这个差集<b>不是</b>理论上需要的，是实测出来的：poi-tl 1.12.2 对
 * {@code {{building-area}}}（连字符）与 {@code {{ right_type }}}（空格）
 * <b>静默跳过</b>，不抛异常、不打日志，渲染后原文留在纸上。
 *
 * <h3>🔴 {@link #sign} 是 {@code String} 而不是 {@code char}，为了躲开一个 NUL 字节</h3>
 * poi-tl 的 {@code ElementTemplate#getSign()} 对普通文本占位符返回
 * <b>{@code '\0'}</b>（不是空格、不是 {@code null}）。那个字符一旦进了
 * {@code qlzg_template_version.placeholder_closure_detail}（JSON 列）
 * 或者 HTTP 响应体，产物里就多了一个不可见控制字符：
 * MySQL 的 JSON 列会把它存成 {@code \u0000}，前端 {@code JSON.parse} 之后
 * 显示成一个方块，而「模板里有一个占位符没闭合」这条提示就变成了一句看不懂的乱码。
 * 🔴 所以在<b>边界上</b>就把它归一成空串，不让它往下游走。
 *
 * @param source           原文，含花括号（{@code {{building_area}}}）。
 *                         🔴 这就是两遍扫描的<b>连接键</b>：poi-tl 的
 *                         {@code ElementTemplate#getSource()} 返回的是同一个串，
 *                         连跨 run 拆裂的也一样（它自己会合并 run）
 * @param sign             语法符号：空串 = 标量、{@code @} = 图片、{@code #} = 表格、
 *                         {@code ?} = 区块对起、{@code /} = 区块对止、{@code *} = 编号、
 *                         {@code +} = 子文档、{@code =} = 文本别名。
 *                         🔴 取值一律来自 {@code GramerSymbol}，不在本仓另立一套
 * @param name             占位符名（不含符号）
 * @param location         人读的位置（{@code 正文第 12 段} / {@code 表格 2 第 3 行第 1 列} /
 *                         {@code 页眉}），供设计器把问题指给评估师看
 * @param rendererVisible  poi-tl 认不认。{@code false} 就是「会原样印出来」
 * @param diagnostics      {@code rendererVisible=false} 时的原因清单，
 *                         例如「名字里有连字符，poi-tl 的名字语法只接受
 *                         字母数字下划线与中文」。合法时为空清单
 * @param suggestion       建议改成的写法（含花括号），改不了时为 {@code null}。
 *                         🔴 <b>只建议，不代改</b>：平台不去重写评估师上传的 docx，
 *                         理由见 {@link QlzgPlaceholderScanner} 类注释里
 *                         关于「一键规整」被改判的那一段
 * @author 走进新时代
 */
public record QlzgPlaceholder(String source, String sign, String name, String location,
                              boolean rendererVisible, List<String> diagnostics, String suggestion) {

    /**
     * 标量占位符的符号：空串。🔴 见 {@link #sign} 关于 NUL 字节的说明
     */
    public static final String SIGN_TEXT = "";

    public boolean isBlock() {
        return "?".equals(sign) || "/".equals(sign);
    }

    /**
     * 🔴 图片占位符。I30 之前一律<b>预留</b>：不给数据、渲染时清空、打一行日志
     * （D15⑥ 的原话是「导出留空并记录『公章位已预留，签章功能在 I30』」）
     */
    public boolean isImage() {
        return "@".equals(sign);
    }

    public boolean isTable() {
        return "#".equals(sign);
    }

}
