package cn.enlev.ainb.module.qlzg.service.phrase;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 话术占位符解析器与替换器 —— 单花括号 {@code {field_key}}，<b>只认一层</b>
 *
 * <h3>🔴 这个类存在的全部理由是两套花括号语法在同一份文本里共存</h3>
 * <ul>
 * <li>模板 docx 里是 {@code {{building_area}}}（poi-tl 原生语法，§11.17.2）；</li>
 * <li>话术正文里是 {@code {building_area}}（本模块自己的替换语法）。</li>
 * </ul>
 * 评估师从模板里<b>复制</b>一段带 {@code {{x}}} 的文字进话术库是很自然的操作，
 * 而朴素的 {@code content.replace("{building_area}", "1200")} 会把
 * {@code {{building_area}}} 变成 <b>{@code {1200}}</b> ——
 * 多出来的那对花括号正是 poi-tl 的定界符，被吃掉一半之后，
 * 渲染出来的报告正文里印着一个 {@code {1200}}。
 *
 * <p>🔴 那个 bug 最坏的地方不是乱码，是它<b>不会被任何一层抓住</b>：
 * 替换发生在这里（无异常）、落库发生在报告字段（无异常）、
 * poi-tl 渲染时 {@code {1200}} 不是合法占位符于是被当普通文本原样输出（无异常），
 * 直到客户拿到纸质报告。所以本类的判据是<b>结构</b>而不是<b>字符串</b>：
 * 数清左边连续几个 {@code {}、右边连续几个 {@code }}，
 * 只有 {@code 1 + 1} 才是话术占位符，{@code 2 + 2} 一律<b>原样保留</b>。
 *
 * <h3>🔴 三种「没替换成功」分开报，不合并成一个「有错」</h3>
 * <ul>
 * <li>{@link Substitution#unresolvedKeys()}：结构对、但当前标的<b>没这个值</b>。
 *     🔴 处置是<b>留在原文里</b>而不是清空 —— 报告正文里出现
 *     {@code {building_area}} 是看得见的残缺，而一处被静默清空的空格
 *     在一份法定报告里读起来像「这一项本来就没有」。两者都不该出稿，
 *     但前者评估师一眼就知道去哪儿补；</li>
 * <li>{@link Substitution#templateSyntax()}：{@code {{...}}}，大概率是从模板复制来的。
 *     原样保留 + WARN，理由见 {@code QlzgPhraseDO} 类注释：
 *     <b>静默替换与静默保留都是错的</b> —— 前者产出 {@code {1200}}，
 *     后者让评估师以为占位符生效了；</li>
 * <li>{@link Substitution#malformed()}：花括号层数不对称（{@code {abc}}} / {@code {{abc}}）
 *     或里面还嵌着花括号。这类文本在库里出现只可能是有人手工改的，
 *     原样保留并如实报出来。</li>
 * </ul>
 *
 * <h3>🔴 调用方<b>不许</b>把不干净的结果写进报告</h3>
 * {@link Substitution#clean()} 为假时，Service 要抛错而不是照插 ——
 * 这是「写入时严格」那一侧。本类自己<b>刻意不抛</b>：
 * 解析（{@link #parse}）是<b>写路径</b>用来算 {@code placeholders} 列的，
 * 那一段文本里有没有未解析的键要等到<b>插入某一份具体报告</b>时才知道
 * （取决于标的填了什么），在存话术那一刻抛错等于禁止机构先建话术后填标的。
 *
 * @author 走进新时代
 */
public final class QlzgPhrasePlaceholders {

    private QlzgPhrasePlaceholders() {
    }

    /**
     * 一次替换的结果
     *
     * @param content         替换后的正文；{@link #clean()} 为假时<b>不许</b>进报告
     * @param resolvedKeys    替换成功的键，按正文里首次出现的顺序，已去重
     * @param unresolvedKeys  结构合法但取不到值的键，正文里<b>原样留着</b>
     * @param templateSyntax  {@code {{...}}} 原文片段，原样保留，见类注释
     * @param malformed       花括号结构不对的原文片段，原样保留
     */
    public record Substitution(String content, List<String> resolvedKeys,
                               List<String> unresolvedKeys, List<String> templateSyntax,
                               List<String> malformed) {

        public Substitution {
            resolvedKeys = distinct(resolvedKeys);
            unresolvedKeys = distinct(unresolvedKeys);
            templateSyntax = distinct(templateSyntax);
            malformed = distinct(malformed);
        }

        /** 三处「没替换成功」全空 —— 只有这时结果才可以进报告正文 */
        public boolean clean() {
            return unresolvedKeys.isEmpty() && templateSyntax.isEmpty() && malformed.isEmpty();
        }

        /** 给 WARN / 错误消息用的一句话，把三类问题分开说清 */
        public String describe() {
            if (clean()) {
                return "占位符全部替换成功（" + resolvedKeys.size() + " 个）";
            }
            StringBuilder sb = new StringBuilder();
            if (!unresolvedKeys.isEmpty()) {
                sb.append("取不到值的键 ").append(unresolvedKeys);
            }
            if (!templateSyntax.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append("；");
                }
                sb.append("模板语法（双花括号，原样保留）").append(templateSyntax);
            }
            if (!malformed.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append("；");
                }
                sb.append("花括号结构不对（原样保留）").append(malformed);
            }
            return sb.toString();
        }
    }

    /**
     * 从正文里解析出<b>单</b>花括号占位符的键，按首次出现顺序、去重
     *
     * <p>🔴 {@code {{x}}} 里的 {@code x} <b>不</b>在返回值里。这不是漏了：
     * 那一对花括号属于 poi-tl，替换器根本不碰它，
     * 把它记进 {@code placeholders} 列会让「这条话术用到了哪些字段」这个清单
     * 撒一个谎 —— 而 {@code placeholders} 是要在写路径上拿去校验
     * 「这个 {@code field_key} 在品类 schema 里存不存在」的，
     * 一个替换器永远不会碰的键混在里面，校验结果就没有意义了。
     * 要看正文里有没有模板语法，用 {@link #templateSyntaxIn}。
     *
     * <p>🔴 用 {@code List} 不用 {@code Set}：顺序有语义（正文里第一次出现的顺序），
     * 而 MySQL 的 {@code json} 数组保序、对象不保序。见 {@code QlzgPhraseDO#getPlaceholders()}。
     */
    public static List<String> parse(String content) {
        return distinct(scan(content, null).single);
    }

    /**
     * 正文里的 {@code {{...}}} 原文片段清单
     *
     * <p>🔴 写路径<b>也要</b>调它并报一条 WARN：替换那一刻评估师已经不在场了，
     * 而存话术的那一刻他在。同一段从模板复制来的文字，
     * 存的时候提示一句「这里可能是从模板复制来的」他能当场改掉；
     * 插进报告时才提示，那段文字已经进正文了。
     */
    public static List<String> templateSyntaxIn(String content) {
        return distinct(scan(content, null).doubles);
    }

    /**
     * 把正文里的<b>单</b>花括号占位符换成标的的实际值
     *
     * <p>🔴 {@code values} 直接收 {@link QlzgPhraseContext#facts()}：
     * 两侧都是「{@code field_key} → 归一化后的字符串」，不需要再转一层。
     *
     * <p>🔴 值为 {@code null} <b>或空白</b>都算取不到（进 {@code unresolvedKeys}）。
     * 空白那一支不是防御式编程：{@code QlzgPhraseContext.put} 会跳过空白值，
     * 但调用方也可能是自己 {@code new LinkedHashMap<>()} 填进来的，
     * 而把 {@code {building_area}} 换成两个空格之后，
     * 报告正文里那一处读起来是「建筑面积为 平方米」——
     * 一句语法完整、事实缺失的话，比一个看得见的 {@code {building_area}} 更难发现。
     *
     * @param content 话术正文，{@code null} 时返回 {@code null}（调用方自己判空）
     * @param values  {@code field_key} → 值；{@code null} 视作空表，
     *                此时所有占位符都进 {@code unresolvedKeys}
     */
    public static Substitution substitute(String content, Map<String, String> values) {
        if (content == null) {
            return null;
        }
        Scan scan = scan(content, values == null ? Map.of() : values);
        return new Substitution(scan.out.toString(), scan.resolved, scan.unresolved,
                scan.doubles, scan.malformed);
    }

    // ==================== 扫描 ====================

    /**
     * 一次线性扫描，同时喂三类输出
     *
     * @param values {@code null} 表示「只解析不替换」（{@link #parse} / {@link #templateSyntaxIn}
     *               走这一支，此时 {@code out} / {@code resolved} / {@code unresolved} 无意义）
     */
    private static Scan scan(String content, Map<String, String> values) {
        Scan scan = new Scan();
        if (content == null || content.isEmpty()) {
            return scan;
        }
        int len = content.length();
        int i = 0;
        while (i < len) {
            char c = content.charAt(i);
            if (c != '{') {
                if (values != null) {
                    scan.out.append(c);
                }
                i++;
                continue;
            }
            int open = run(content, i, '{');
            int innerStart = i + open;
            int closeIdx = content.indexOf('}', innerStart);
            if (closeIdx < 0) {
                // 🔴 后面再没有 '}'：剩下的整段都是字面量，原样输出后收工。
                //    不报 malformed —— 一段没有右花括号的正文里出现一个左花括号
                //    是完全正常的中文写法（例如「本合同{附件一}所列」被截断了半句），
                //    报出来只会让评估师去查一个不存在的问题
                if (values != null) {
                    scan.out.append(content, i, len);
                }
                break;
            }
            int close = run(content, closeIdx, '}');
            int spanEnd = closeIdx + close;
            String span = content.substring(i, spanEnd);
            String inner = content.substring(innerStart, closeIdx);

            if (inner.indexOf('{') >= 0 || inner.isBlank()) {
                // 嵌套花括号，或者 {} / {   } 这种空键：都当结构不对处理
                scan.malformed.add(span);
                if (values != null) {
                    scan.out.append(span);
                }
                i = spanEnd;
                continue;
            }
            if (open == 2 && close == 2) {
                scan.doubles.add(span);
                if (values != null) {
                    scan.out.append(span);
                }
                i = spanEnd;
                continue;
            }
            if (open == 1 && close == 1) {
                scan.single.add(inner);
                if (values != null) {
                    String value = values.get(inner);
                    if (value == null || value.isBlank()) {
                        scan.unresolved.add(inner);
                        scan.out.append(span);
                    } else {
                        scan.resolved.add(inner);
                        scan.out.append(value);
                    }
                } else {
                    scan.out.append(span);
                }
                i = spanEnd;
                continue;
            }
            // 🔴 层数不对称（{abc}} / {{abc} / {{{abc}}}）：原样留着并报出来。
            //    {{abc} 正是「朴素 replace 吃掉一半定界符」之后留下的形状 ——
            //    它已经在库里了，说明有人手工改过，或者上一次替换出过这个 bug
            scan.malformed.add(span);
            if (values != null) {
                scan.out.append(span);
            }
            i = spanEnd;
        }
        return scan;
    }

    /** 从 {@code from} 起连续几个 {@code target} */
    private static int run(String text, int from, char target) {
        int n = 0;
        while (from + n < text.length() && text.charAt(from + n) == target) {
            n++;
        }
        return n;
    }

    private static List<String> distinct(List<String> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        return List.copyOf(new LinkedHashSet<>(values));
    }

    /** 扫描过程中的可变状态；刻意不暴露到类外 */
    private static final class Scan {

        private final StringBuilder out = new StringBuilder();
        private final List<String> single = new ArrayList<>();
        private final List<String> doubles = new ArrayList<>();
        private final List<String> malformed = new ArrayList<>();
        private final List<String> resolved = new ArrayList<>();
        private final List<String> unresolved = new ArrayList<>();
    }

}
