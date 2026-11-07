package cn.enlev.ainb.module.qlzg.service.param;

import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 四维回退查参的<b>纯</b>逻辑：辖区阶梯 + 具体度排序 + 回退路径文本
 *
 * <h3>🔴 为什么单独一个纯类，而不是写在 {@code QlzgParamServiceImpl} 里</h3>
 * 这三件事（怎么生成阶梯、怎么排优先级、怎么把「查过哪几级」说成人话）
 * 是<b>可以脱离数据库单测</b>的，而它们恰恰是最容易写错又最难在界面上看出来的：
 * 排错优先级的表现是「明明录了西湖区的资本化率，测算却用了杭州市的」——
 * 两个数都是合法的、报告上都会渲染、R36 还会判它「有依据」。
 * 放进 Service 就要连着 Mapper 与租户上下文一起测，
 * 于是这三个纯函数的用例会退化成「跑一遍看看有没有异常」。
 *
 * <h3>🔴 降级顺序取自脚本 03:703 的 {@code idx_lookup} 列注释，不是自己定的</h3>
 * 原话是「查不到时按<b>辖区降级 → 行业降级 → 品类降级</b>逐级回落
 * （{@code PARAM_NOT_FOUND_ANY_LEVEL}）」。
 * 🔴 「先降谁」等价于「谁的具体度更值钱」：先降辖区，
 * 意味着宁可要「杭州市 + 本行业」也不要「西湖区 + 全行业」——
 * 所以具体度权重是 <b>品类 &gt; 行业 &gt; 辖区</b>。
 * 这个顺序在实务上是有争议的（很多人会认为辖区最要紧，
 * 基准地价就是一区一价），🔴 但<b>不要在代码里改它</b>：
 * 改了之后同一批参数在两个环境上会命中不同的行，
 * 而 D5 的验收是「同输入两次跑结果 bit 级一致」——
 * 跨环境的一致性是它的前提。要改就改脚本 03 的口径并升 {@code engine_version}。
 *
 * <h3>🔴 {@link #NATIONAL} 是 {@code "000000"}，不是 {@code NULL}</h3>
 * 与 {@code category_code} / {@code industry_code} 用 NULL 表示「通用」<b>不一致</b>，
 * 而这是 DDL 定的（脚本 03:681-682 的列注释）。
 * 后果写在 {@code QlzgParamMapper} 的类注释里：
 * {@code region_code IS NULL} 的行是一条<b>死行</b> ——
 * 存得进去、列表里看得见、任何测算都用不到，且不报错。
 *
 * @author 走进新时代
 */
public final class QlzgParamLookup {

    /**
     * 国标行政区划码里表示「全国」的那一个
     */
    public static final String NATIONAL = "000000";

    /**
     * 国标行政区划码的长度（省 2 + 市 2 + 县 2）
     */
    private static final int REGION_CODE_LENGTH = 6;

    /**
     * 品类具体度权重。🔴 必须 &gt; 行业权重 × 行业可能的取值数，
     * 否则「品类通用 + 行业精确」会压过「品类精确 + 行业通用」，
     * 降级顺序就与脚本 03 的口径反了
     */
    private static final int CATEGORY_POINTS = 100;

    /**
     * 行业具体度权重。🔴 必须 &gt; 辖区阶梯的最大级数（4），
     * 理由同上
     */
    private static final int INDUSTRY_POINTS = 10;

    private QlzgParamLookup() {
    }

    /**
     * 一次四维回退查参的结果
     *
     * @param param          命中的那一行；{@code null} = 四级全未命中
     *                       （调用方落 {@code PARAM_NOT_FOUND_ANY_LEVEL}）
     * @param regionLadder   实际试过的辖区级别，<b>最具体在前</b>。
     *                       🔴 它同时是「请求的辖区码合不合法」的证据：
     *                       传进来一个 5 位的码，这里就只有 {@code ["000000"]}
     * @param fallbackPath   🔴 <b>原样</b>写进 {@code qlzg_provenance.locator} 的那句话。
     *                       §11.3.1 要求它写明回退路径，
     *                       因为「你为什么用杭州市的资本化率而不是西湖区的」
     *                       是一个真实会被问到的问题，而答案<b>只</b>存在这句话里
     * @param matchedCount   命中级别上有几行。🔴 <b>&gt; 1 就是有歧义</b>，
     *                       参数确认闸（§11.3.3，HITL 第 ① 闸）必须说出来 ——
     *                       系统按版本最新取了一行，而评估师有权知道还有别的行
     * @param baseDateApplied {@code baseDate} 是否参与了筛选。
     *                       🔴 {@code false} 不是「查不到」，是「时点维度没参与」——
     *                       项目还没定评估基准日时就是这样。
     *                       这两种情况在界面上必须分开说，
     *                       合成一句的话评估师会去检查参数库有没有录
     */
    public record Result(QlzgParamDO param,
                         List<String> regionLadder,
                         String fallbackPath,
                         int matchedCount,
                         boolean baseDateApplied) {

        /**
         * 是否命中
         *
         * <p>🔴 未命中时<b>不给默认值</b>：调用方一律落
         * {@code PARAM_NOT_FOUND_ANY_LEVEL}。
         * 「查不到就取 0 / 取 1.0 / 取上一个项目的值」这三种做法
         * 都会一路算进结果，而 {@code output_snapshot} 里看不出它是补的 ——
         * 三年后翻档案，那个数的依据栏写着一条不存在的参数。
         */
        public boolean isHit() {
            return param != null;
        }
    }

    /**
     * 生成辖区回退阶梯：区县 → 市 → 省 → 全国
     *
     * <p>🔴 用 {@link LinkedHashSet} 去重而不是 {@code if} 判等：
     * 传进来一个市级码（{@code 330100}）时，「区县」与「市」两级算出来是同一个串，
     * 不去重的话阶梯里会出现两次 {@code 330100}，
     * 而 {@code fallbackPath} 会渲染成「330100 → 330100 → 330000 → 000000」——
     * 那句话是要写进溯源、给三年后的人看的，重复一级会让人以为系统查了两遍。
     *
     * <p>🔴 非法码（不是 6 位）<b>不参与回退</b>，只查全国那一级。
     * 拿一个 5 位的码去截前两级会得到另外两个不存在的码，
     * 而「回退到一个根本不存在的行政级别」比「只查全国」更难解释 ——
     * 后者的 {@code fallbackPath} 里能看出请求的码是坏的。
     *
     * @param regionCode 请求的辖区码，可空
     * @return 阶梯，<b>恒非空</b>且最后一项恒为 {@link #NATIONAL}
     */
    public static List<String> regionLadder(String regionCode) {
        Set<String> ladder = new LinkedHashSet<>();
        if (isLegalRegionCode(regionCode)) {
            ladder.add(regionCode);
            // 🔴 市 = 前 4 位 + "00"，省 = 前 2 位 + "0000"（国标 GB/T 2260 的分段）
            ladder.add(regionCode.substring(0, 4) + "00");
            ladder.add(regionCode.substring(0, 2) + "0000");
        }
        ladder.add(NATIONAL);
        return List.copyOf(ladder);
    }

    /**
     * 执行四维回退：从候选集里挑出该用的那一行，并生成回退路径
     *
     * <p>🔴 候选集由 {@code QlzgParamMapper#selectLookupCandidates} <b>一次</b>查回来，
     * 本方法只做排序与解释。逐级的写法（查不到就放宽一级再查）在功能上等价，
     * 而它最多要 16 次往返，且「查过哪几级」要靠调用方自己攒。
     *
     * <p>🔴 排序是<b>全序</b>（最后一档是 {@code id DESC}，而 {@code id} 唯一），
     * 所以同一批候选两次跑得到同一行 —— 这是 D5 的前提。
     * 🔴 但「全序」不代表「有意义」：两行同具体度、同版本号、同生效日，
     * 取 {@code id} 大的那一行是<b>任意的</b>。这种歧义由
     * {@link Result#matchedCount()} 暴露给参数确认闸，
     * <b>不</b>由本方法报错 —— 报错会让一次数据录入的瑕疵阻塞整份报告的测算，
     * 而闸的存在就是为了让人来判。
     *
     * @param candidates   候选集（Mapper 查回来的，未按优先级排序）
     * @param categoryCode 请求的品类码，可空
     * @param industryCode 请求的行业码，可空
     * @param ladder       辖区阶梯，取自 {@link #regionLadder}
     * @param baseDate     报告基准日，可空（空 = 时点维度未参与）
     */
    public static Result rank(List<QlzgParamDO> candidates, String categoryCode, String industryCode,
                              List<String> ladder, LocalDate baseDate) {
        List<String> effectiveLadder = ladder == null || ladder.isEmpty()
                ? List.of(NATIONAL) : List.copyOf(ladder);
        if (candidates == null || candidates.isEmpty()) {
            return new Result(null, effectiveLadder,
                    describeMiss(categoryCode, industryCode, effectiveLadder, baseDate),
                    0, baseDate != null);
        }
        List<QlzgParamDO> ranked = new ArrayList<>(candidates);
        ranked.sort(comparator(categoryCode, industryCode, effectiveLadder));
        QlzgParamDO winner = ranked.get(0);
        int winnerPoints = specificity(winner, categoryCode, industryCode, effectiveLadder);
        int matched = 0;
        for (QlzgParamDO row : ranked) {
            if (specificity(row, categoryCode, industryCode, effectiveLadder) == winnerPoints) {
                matched++;
            }
        }
        return new Result(winner, effectiveLadder,
                describeHit(winner, categoryCode, industryCode, effectiveLadder, baseDate, matched),
                matched, baseDate != null);
    }

    /**
     * 具体度得分：品类 &gt; 行业 &gt; 辖区，见类注释里「降级顺序」那一段
     *
     * <p>🔴 三档权重（100 / 10 / ≤3）互不重叠，所以「得分高」严格等价于
     * 「按脚本 03 的降级顺序更靠后」。
     * 把它们改成 3 / 2 / 1 这种紧凑取值的话，
     * 「品类通用 + 行业精确 + 辖区精确」= 0+2+1 = 3 会<b>等于</b>
     * 「品类精确 + 行业通用 + 辖区全国」= 3+0+0 = 3，
     * 于是优先级由 {@code id} 决定 —— 而那两行谁先入库是随机的。
     */
    static int specificity(QlzgParamDO row, String categoryCode, String industryCode, List<String> ladder) {
        int points = 0;
        if (StringUtils.hasText(categoryCode) && categoryCode.equals(row.getCategoryCode())) {
            points += CATEGORY_POINTS;
        }
        if (StringUtils.hasText(industryCode) && industryCode.equals(row.getIndustryCode())) {
            points += INDUSTRY_POINTS;
        }
        // 🔴 显式判 null，不靠 indexOf：List.of(...) / List.copyOf(...) 的 indexOf(null)
        //    抛 NPE，而 ArrayList 的返回 -1 —— 同一份代码的结果取决于调用方递进来的是哪种
        //    List 实现，这类差异只在其中一条调用路径上暴露。
        // ⚠️ region_code 为 NULL 的行在 QlzgParamMapper 那条路径上【取不回来】
        //    （IN 对 NULL 恒为假，那是刻意留的死行），但本方法是 public static，
        //    I5 的事实装载器与参数确认闸都可能从别处把行递进来，
        //    所以这里不假设调用方过滤过。得 0 分是它应得的：辖区未知 = 没有任何具体度
        String regionCode = row.getRegionCode();
        int tier = regionCode == null ? -1 : ladder.indexOf(regionCode);
        if (tier >= 0) {
            // 🔴 阶梯是「最具体在前」，所以级别越靠后得分越低；
            //    减 1 是为了让全国那一级得 0 分（它不该给任何具体度加分）
            points += Math.max(0, ladder.size() - 1 - tier);
        }
        return points;
    }

    /**
     * 同具体度之内的排序：版本最新 → 生效日最晚 → {@code id} 最大
     *
     * <p>🔴🔴 {@code version_no} 是 {@code varchar(32)}，所以「最新」是<b>字典序</b>：
     * {@code "9" > "10"}。这不是本方法能修的 ——
     * 政府文件号（「杭政函〔2024〕15 号」）的写法不归我们定，
     * 把它转成数字等于替发布机构改文号。
     * 🔴 所以录入侧的纪律是<b>版本号等宽</b>（{@code 2024版} / {@code 2023版}，
     * 或 {@code v09} / {@code v10}），这条纪律写在 {@code QlzgParamDO#versionNo}
     * 的注释里，而它是<b>唯一</b>的防线。
     *
     * <p>🔴 NULL 一律排在<b>最后</b>：没填版本号的行不该压过填了的行。
     * {@code Comparator.nullsLast(reverseOrder())} 这两个调用<b>顺序敏感</b> ——
     * 写反（{@code reverseOrder(nullsLast(...))}）编译不过，
     * 而写成 {@code nullsFirst} 编译得过、语义反了，且只在
     * 「库里恰好有一行没填版本号」时才暴露。
     */
    private static Comparator<QlzgParamDO> comparator(String categoryCode, String industryCode,
                                                      List<String> ladder) {
        return Comparator
                .comparingInt((QlzgParamDO row) -> specificity(row, categoryCode, industryCode, ladder))
                .reversed()
                // 🔴 三处显式类型见证不是冗余：Comparator.nullsLast(Comparator.reverseOrder())
                //    在这个位置上 javac 推不出 T，报的是「无法推断类型参数」而不是「找不到方法」，
                //    而那句报错不会指向 reverseOrder
                .thenComparing(QlzgParamDO::getVersionNo,
                        Comparator.<String>nullsLast(Comparator.reverseOrder()))
                .thenComparing(QlzgParamDO::getEffectiveFrom,
                        Comparator.<LocalDate>nullsLast(Comparator.reverseOrder()))
                .thenComparing(QlzgParamDO::getId, Comparator.<Long>reverseOrder());
    }

    /**
     * 命中时的路径文本 → {@code qlzg_provenance.locator}
     *
     * <p>🔴 长度要控制在 {@code locator} 的 {@code varchar(255)} 之内。
     * 超了会被 MySQL 截断（严格模式下报错，非严格模式静默截），
     * 而截掉的恰好是末尾那句「同级 N 行按版本最新取」——
     * 也就是整句话里<b>唯一</b>说明歧义的那半句。
     */
    private static String describeHit(QlzgParamDO hit, String categoryCode, String industryCode,
                                      List<String> ladder, LocalDate baseDate, int matchedCount) {
        StringBuilder sb = new StringBuilder();
        String hitRegion = hit.getRegionCode();
        if (StringUtils.hasText(hitRegion)) {
            sb.append("辖区回退 ").append(joinLadder(ladder, hitRegion))
                    .append(" 命中于 ").append(hitRegion);
        } else {
            // 🔴 region_code 为 NULL 的行不属于阶梯的任何一级。
            //    它在 QlzgParamMapper 那条路径上取不回来（IN 对 NULL 恒为假），
            //    但本方法是 public static，I5 的事实装载器可能从别处把行递进来。
            // 🔴 两种写法都不行：
            //    ① 「命中于 null」—— 这段文本要进 qlzg_provenance.locator，
            //       而那份记录要撑 15/30 年（法第 29 条），「null」在档案里没法解释；
            //    ② 照 joinLadder 列全四级 —— 那一列的全部价值就在于它【真实】，
            //       而这一行压根不是在任何一级上命中的
            sb.append("辖区未填（该行不属于回退阶梯的任何一级，未获得辖区具体度加分）");
        }
        sb.append("；品类").append(StringUtils.hasText(categoryCode)
                && categoryCode.equals(hit.getCategoryCode()) ? "精确匹配" : "取通用");
        sb.append("；行业").append(StringUtils.hasText(industryCode)
                && industryCode.equals(hit.getIndustryCode()) ? "精确匹配" : "取全行业");
        sb.append(describeBaseDate(baseDate));
        if (matchedCount > 1) {
            sb.append("；同级 ").append(matchedCount).append(" 行，按版本最新取「")
                    .append(hit.getVersionNo() == null ? "（未填版本号）" : hit.getVersionNo()).append("」");
        } else if (hit.getVersionNo() != null) {
            sb.append("；版本「").append(hit.getVersionNo()).append("」");
        }
        return sb.toString();
    }

    /**
     * 未命中时的路径文本
     *
     * <p>🔴 这段文本会被拼进 {@code PARAM_NOT_FOUND_ANY_LEVEL} 的报错里
     * （那个错误码的第二个占位符就是「{} 四级辖区回退后」）。
     * 所以它必须说清<b>试过哪些组合</b>：
     * 只说「查不到」的话，评估师无从判断是「参数库没录」还是「项目的辖区码填错了」——
     * 而这两种情况的处置完全不同（前者去录参数，后者去改标的）。
     */
    private static String describeMiss(String categoryCode, String industryCode,
                                       List<String> ladder, LocalDate baseDate) {
        StringBuilder sb = new StringBuilder();
        sb.append("辖区回退 ").append(joinLadder(ladder, null)).append(" 均未命中");
        sb.append("；品类试过 ").append(StringUtils.hasText(categoryCode) ? categoryCode + " 与通用" : "仅通用");
        sb.append("；行业试过 ")
                .append(StringUtils.hasText(industryCode) ? industryCode + " 与全行业" : "仅全行业");
        sb.append(describeBaseDate(baseDate));
        return sb.toString();
    }

    /**
     * 把阶梯拼成 {@code 330106 → 330100 → 330000 → 000000}，
     * 命中的那一级之后<b>不再列出</b>
     *
     * <p>🔴 {@code hitLevel} 为 {@code null} 时列全。
     * 「命中之后不再列」不是省字：locator 里出现「330106 → 330100 → 330000 → 000000 命中于 330100」
     * 会让人以为 330000 与 000000 也被查过，
     * 而它们没有 —— 那份「查过什么」的清单必须<b>真实</b>，
     * 这一列的全部价值就在于它是真实的。
     */
    private static String joinLadder(List<String> ladder, String hitLevel) {
        StringBuilder sb = new StringBuilder();
        for (String level : ladder) {
            if (sb.length() > 0) {
                sb.append(" → ");
            }
            sb.append(level);
            if (level.equals(hitLevel)) {
                break;
            }
        }
        return sb.toString();
    }

    private static String describeBaseDate(LocalDate baseDate) {
        return baseDate == null
                ? "；未定评估基准日，时点维度未参与（取到的是当前有效的全部版本里最新的一版）"
                : "；基准日 " + baseDate;
    }

    /**
     * 辖区码是不是一个合法的 6 位国标码
     *
     * <p>🔴 只判长度与「全是数字」，<b>不</b>判它是不是真实存在的行政区：
     * 一份真实的区划码表要跟着民政部每年的调整更新，
     * 而更新不及时的后果是「一个刚设立区的合法码被判非法、只查全国那一级」——
     * 那比放过一个不存在的码更坏（后者只是查不到，
     * 而查不到会落 {@code PARAM_NOT_FOUND_ANY_LEVEL}，是会报出来的）。
     *
     * <p>🔴 包级可见（不是 private）是为了让 {@code QlzgParamServiceImpl} 在<b>写入侧</b>
     * 复用同一个判据 —— 「什么样的码算合法」这件事只能有一份定义。
     * ⚠️ 但两侧的<b>后果相反</b>，别把上面那段推理照搬到写入侧：
     * 读侧放过一个怪码，代价是「只查全国那一级」，而这件事会报出来；
     * 写侧放过一个怪码，代价是那一行成了<b>死行</b>（永远不在任何阶梯上），
     * 而这件事<b>不会</b>报出来 —— 参数库列表里看得见它，四维回退永远走不到它。
     * 所以写入侧用同一个判据、但判不过就<b>拒绝入库</b>（{@code PARAM_REGION_CODE_INVALID}），
     * 而不是像读侧那样降级继续。
     */
    static boolean isLegalRegionCode(String regionCode) {
        if (!StringUtils.hasText(regionCode) || regionCode.length() != REGION_CODE_LENGTH) {
            return false;
        }
        for (int i = 0; i < regionCode.length(); i++) {
            if (!Character.isDigit(regionCode.charAt(i))) {
                return false;
            }
        }
        return true;
    }

}
