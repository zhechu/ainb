package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.ArrayList;
import java.util.List;

/**
 * 案例 Excel 的<b>唯一</b>一份列清单（§11.2.3）—— 模板下载、台账导出、导入解析三处共用
 *
 * <h3>🔴 这个枚举存在的理由：三个出口一份列清单，少一处就是漂移</h3>
 * 同一批列被三个地方读：
 * <ol>
 *   <li><b>模板下载</b>（{@code GET /qlzg/case/get-import-template}）——表头文字、批注、下拉候选；</li>
 *   <li><b>导入解析</b>（{@code QlzgCaseImportServiceImpl}）——表头文字 → 字段、类型、必需性；</li>
 *   <li><b>台账导出</b>（{@code GET /qlzg/case/export-excel}）——表头文字、取值。</li>
 * </ol>
 *
 * <p>三处各写一份的话，漂的方向非常具体：模板里那一列叫「成交价（元）」、
 * 解析时按「成交价」匹配 —— 于是<b>用官方模板填的文件一列都识别不出来</b>，
 * 报出来的是「表头缺少必需列：成交价（元）」，而用户手上那份文件的表头
 * 明明写着「成交价（元）」。他会以为是编码问题、去另存一次、再导一次。
 * {@code QlzgCaseController} 的类注释在 I2-c 就把这件事记下来了（「没有导出接口，这不是漏了」），
 * 所以模板与导出必须与导入同一个提交。
 *
 * <h3>🔴 表头文字里带单位（「成交价（元）」「建筑面积（㎡）」）是刻意的</h3>
 * 金额的单位错一次就是 10000 倍，而且<b>两种读法都看着正常</b>：
 * {@code 4.25} 万元/㎡ 与 {@code 42515.34} 元/㎡ 在杭州都是说得通的数
 * （完整的三条理由见 {@code QlzgCaseSaveReqVO} 的类注释）。
 * 把单位写进表头是最便宜的一道防线 —— 它不拦错，但它让填的人在填的那一刻看见口径。
 *
 * <p>⚠️ 代价是表头文字<b>不能改</b>：改了之后旧模板全部识别不出来。
 * 要改就同时接受新旧两种写法（在 {@link #aliases()} 里加一条），不要直接替换 {@link #header}。
 *
 * <h3>🔴 {@link #writable} 为 {@code false} 的那几列存在的理由是「导出 → 改 → 再导入」</h3>
 * 台账导出里带编号、来源类型、是否已核实这几列，而它们在导入时<b>一律被忽略</b>。
 * 若解析器不认识它们，用户把导出的文件改两行再导回来，
 * 就会拿到一整页「无法识别的列」警告 —— 而那份文件是<b>本系统自己生成的</b>。
 * 所以它们要认识、要忽略、并且要给一条说明为什么忽略的警告。
 *
 * <p>🔴 尤其「编号」这一列：<b>导入一律新建，绝不按编号覆盖</b>。
 * 允许覆盖的话，一个只有 {@code qlzg:case:create} 权限的人拿一份带编号的文件
 * 就能改掉别人录入的案例，而 {@code entered_by} / {@code entered_at} 是
 * R47 披露文本逐字引用的两列（见 {@code QlzgCaseSaveReqVO} 的类注释）——
 * 覆盖它们等于把一份合规证据变成伪证。
 *
 * <h3>🔴 下拉候选（{@link #options}）是<b>建议</b>，不是<b>校验</b></h3>
 * 模板里那几个下拉框由 fastexcel 的数据有效性实现，Excel 允许用户直接键入别的值，
 * 而本模块<b>刻意不</b>按 {@link #options} 拒绝一行。理由在 {@code QlzgCaseDO#purpose}：
 * 用途的取值集合由各地不动产登记口径决定，「商住两用」「酒店式公寓」在 A 市有、B 市没有，
 * 写死成清单的后果是一条合法的 B 市案例被拒，而评估师分不清是
 * 「系统没收录这个值」还是「我填错了」。
 *
 * <p>⚠️ 所以 {@link #options} 只被模板下载读，导入解析<b>不读它</b>。
 * 哪天有人在这里加一句「不在候选里就报错」，那条错误会落在真实数据上。
 *
 * <h3>🔴 刻意<b>不</b>按 {@code qlzg_category} 的 JSON 生成列</h3>
 * §11.2.3 写的是「按 {@code qlzg_category} 动态生成表头（不同品类的列不同）」，
 * 本实现<b>不做</b>这件事，理由是一条结构事实，见 {@code QlzgCaseDO#attrs} 的注释：
 * {@code case_kind → 品类}<b>不是一个函数</b>（住宅抵押与住宅转让是两个品类、
 * 共用 {@code REAL_ESTATE_TRANSACTION} 一个案例库类型）。
 * 按品类的 {@code case_score_weights} / {@code case_recall_layers} 反推列清单，
 * 会得到两份互相冲突的答案，随便挑一份就是拿 A 品类的列去卡 B 品类的案例。
 *
 * <p>⚠️ 表头<b>仍然按 {@code caseKind} 参数生成</b>，但当前对所有取值输出同一组列。
 * 参数不是摆设：① 导入必须知道这批行写什么 {@code case_kind}（它是召回的硬前提）；
 * ② 将来真要按案例库类型分列，接缝就在这里，不需要改调用方。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgCaseImportColumn {

    // ==================== 可写列（进模板、参与解析） ====================

    /**
     * 🔴 必需列。它是召回的第一道硬过滤，缺了这批案例永远召回不到
     */
    CITY_CODE("cityCode", "城市码", DataType.STRING, true, true,
            "召回第 1 层硬过滤。填行政区划代码而不是城市名（如 330100 = 杭州市）——"
                    + "召回时与标的的城市码做等值比较，「杭州」与「330100」不相等，"
                    + "填名字的话这一批案例一条也召回不到，而台账里看着一切正常",
            null, "330100"),

    DISTRICT_CODE("districtCode", "区县码", DataType.STRING, false, true,
            "打分项（辖区相同 +20），不是硬过滤。留空的代价只是少 20 分；"
                    + "把它当硬过滤会让不活跃区域召回 0 条并触发闸 B 阻断比较法",
            null, "330106"),

    COMMUNITY_NAME("communityName", "小区名", DataType.STRING, false, true,
            "与「坐落」至少填一个：两个都空的行算不出去重指纹（于是永久免查重），"
                    + "而 R03「地名 / 小区名写错」也没有比对基准。"
                    + "同小区在打分表里值 40 分，是权重最高的一项",
            null, "万科城市花园"),

    ADDRESS("address", "坐落", DataType.STRING, false, true,
            "中文地址，不是经纬度（经纬度是「经度」「纬度」两列）。与「小区名」至少填一个",
            null, "杭州市西湖区文一西路 100 号"),

    /**
     * 🔴 必需列
     */
    PURPOSE("purpose", "用途", DataType.STRING, true, true,
            "召回第 2 层硬过滤，与标的的用途做等值比较。"
                    + "下拉里的四个值是常见写法而不是取值清单 —— 各地不动产登记口径不同，"
                    + "「商住两用」「酒店式公寓」这类值可以直接键入，系统不会拒",
            List.of("住宅", "商业", "办公", "工业"), "住宅"),

    /**
     * 🔴 必需列。划拨地的价格口径与出让地差 30%–50%
     */
    RIGHT_TYPE("rightType", "权利性质", DataType.STRING, true, true,
            "召回第 3 层硬过滤。划拨地需在报告中披露权利限制，所以这一列填错不只是少召回，"
                    + "而是让一份划拨地的案例去支撑一个出让地的评估值",
            List.of("出让", "划拨", "集体"), "出让"),

    /**
     * 🔴 必需列。缺成交日期的行算不出指纹、排不进时点窗、在候选集里排到最后被截断
     */
    TRANSACTION_DATE("transactionDate", "成交日期", DataType.DATE, true, true,
            "格式 2026-03-15（也认 2026/3/15、2026年3月15日、Excel 的真日期单元格）。"
                    + "它是打分表里「时点差」那一项的锚点，锚点是项目的评估基准日而不是今天",
            null, "2026-03-15"),

    /**
     * 🔴 必需列，单位是【元】
     */
    TRANSACTION_PRICE("transactionPrice", "成交价（元）", DataType.DECIMAL, true, true,
            "单位是【元】不是万元，必须大于 0。填 380.51 会被理解成 380 元 5 角 —— "
                    + "而单价一除就看得出不对，所以填错是能发现的，只是要等到看见单价那一列。"
                    + "若这是做低后的合同价，请一并填「还原后成交价（元）」与「还原理由」",
            null, "3805123"),

    /**
     * 🔴 必需列
     */
    BUILDING_AREA("buildingArea", "建筑面积（㎡）", DataType.DECIMAL, true, true,
            "必须大于 0。召回第 4 层按标的面积 ±30% 开窗，单价也由它算出来",
            null, "89.50"),

    UNIT_PRICE("unitPrice", "单价（元/㎡）", DataType.DECIMAL, false, true,
            "留空则由「成交价 ÷ 建筑面积」自动算出。"
                    + "填了就必须与算出来的差在 5% 以内：可覆盖是给「来源把面积或成交价"
                    + "四舍五入过」用的，不是给单位搞错用的",
            null, "42515.34"),

    REAL_PRICE_RESTORED("realPriceRestored", "还原后成交价（元）", DataType.DECIMAL, false, true,
            "§1.4 配套 ②：网签价被做低时填真实成交价。"
                    + "填了它就必填「还原理由」，且不覆盖「成交价（元）」那一列的原值 —— "
                    + "三十年后被质询「凭什么说这条成交 380 万」，必须拿得出原始那个数",
            null, "4200000"),

    RESTORE_REASON("restoreReason", "还原理由", DataType.STRING, false, true,
            "填了「还原后成交价（元）」就必填，反之填了理由却没填还原价也会被拒："
                    + "那样一行读起来像是做过还原、却看不到还原成多少，"
                    + "而成交价那一栏还是做低后的数",
            null, "合同价系为避税做低，真实成交价见中介出具的成交确认单"),

    FLOOR_INFO("floorInfo", "楼层", DataType.STRING, false, true,
            "原文照录，不要拆成两个数（「6/18」「中楼层/共18层」「跃层」都收）。"
                    + "打分时按低 / 中 / 高归段，归不出段就是 0 分，不报错",
            null, "6/18"),

    ORIENTATION("orientation", "朝向", DataType.STRING, false, true,
            "修正因子，朝向相同 +5。下拉是常见写法，不是取值清单",
            List.of("东", "南", "西", "北", "南北", "东南", "东北", "西南", "西北"), "南"),

    DECORATION("decoration", "装修", DataType.STRING, false, true,
            "修正因子，装修相同 +5。下拉是常见写法，不是取值清单",
            List.of("毛坯", "简装", "精装", "豪装"), "精装"),

    BUILT_YEAR("builtYear", "建成年份", DataType.INTEGER, false, true,
            "四位年份。修正因子；填成「2015年」会被拒，只认数字",
            null, "2015"),

    STRUCTURE("structure", "建筑结构", DataType.STRING, false, true,
            "修正因子。下拉是常见写法，不是取值清单",
            List.of("钢混", "砖混", "砖木", "框架", "钢结构"), "钢混"),

    ORIGIN_URL("originUrl", "来源直链", DataType.STRING, false, true,
            "可留空。URL 证明的是「这条案例公开可核验」，与整批共用的来源说明文件不是一回事："
                    + "强制填 URL 的后果是粘一个首页链接进来，那比留空更坏，因为它假装自己可核验",
            null, "https://hz.lianjia.com/chengjiao/103112345678.html"),

    /**
     * 🔴 经度与纬度是<b>两列</b>，合成 {@code qlzg_case.location} 这一个 {@code {lng, lat}}
     *
     * <p>所以它们的 {@link #field} <b>不是</b> VO 上的属性名（VO 上是 {@code location}），
     * 装配时由 {@code QlzgCaseImportServiceImpl} 把两列合成一个 Map。
     * 这是本枚举里唯一一处 {@code field} 与属性名不对应的地方，
     * 而它换来的是「用户在 Excel 里填两个数」而不是「填一段 JSON」——
     * 让评估师手写 {@code {"lng":120.09,"lat":30.28}} 的话，
     * 引号与逗号有一半会是全角的，而全角引号解析失败的报错是一句英文异常。
     */
    LNG("lng", "经度", DataType.DECIMAL, false, true,
            "与「纬度」同时填或同时留空。范围 [-180, 180]。"
                    + "这道范围校验的主要目标不是防越界，是抓经纬度写反："
                    + "写反之后中国境内的纬度会变成 120 左右，直接出界被拦下",
            null, "120.09"),

    LAT("lat", "纬度", DataType.DECIMAL, false, true,
            "与「经度」同时填或同时留空。范围 [-90, 90]。"
                    + "留空的话空间召回那一层（≤3 km）对本行恒不命中，只是少 15 分，不影响入库",
            null, "30.28"),

    REMARK("remark", "备注", DataType.STRING, false, true,
            "若这批案例取自一份历史评估报告，这里必须写清那一栏数字取的是成交价还是评估值 —— "
                    + "两者能差 20%，而系统没有任何办法自动分辨",
            null, "取自本机构 2025 年报告 QLZG-2025-0312，数字为成交价而非评估值"),

    // ==================== 只读列（只出现在台账导出，导入时认识但忽略） ====================

    ID("id", "编号", DataType.INTEGER, false, false,
            "导入一律新建，绝不按编号覆盖已有行：允许覆盖的话，一个只有创建权限的人"
                    + "就能改掉别人录入的案例，而 entered_by / entered_at 是 R47 披露文本"
                    + "逐字引用的两列，覆盖它们等于把一份合规证据变成伪证",
            null, null),

    SOURCE_TYPE("sourceType", "来源类型", DataType.STRING, false, false,
            "由导入向导统一决定（一律是「批量导入」），不在每一行上填："
                    + "一行一个来源类型的话，同一批 200 条里会混着声称自己是 API 抓来的行，"
                    + "而那些行躲开 R47（只管人工录入）也躲开闸 G-10（要数据源署名文本）",
            null, null),

    IS_VERIFIED("isVerified", "是否已核实", DataType.STRING, false, false,
            "批量导入的案例一律未核实，且没有任何接口能改成已核实："
                    + "「核实」与「录入」必须是两个人两个动作，"
                    + "能从 Excel 里勾上就等于录入人自己给自己发了 10 分（打分表里 is_verified 值 10 分）",
            null, null),

    ENTERED_BY("enteredByNickname", "录入人", DataType.STRING, false, false,
            "取当前登录用户，不接受文件里的值：接受的话就能把一批案例署到别人名下，"
                    + "而 R47 的披露文本会逐字写出这个名字",
            null, null),

    ENTERED_AT("enteredAt", "录入时间", DataType.STRING, false, false,
            "取导入那一刻，不接受文件里的值。理由同「录入人」",
            null, null),

    TENANT_SCOPE("tenantScope", "归属", DataType.STRING, false, false,
            "导入的案例一律落在本机构私有库（§1.4 配套 ③）："
                    + "未核实的案例进平台共享库的话，全平台的召回结果都会跟着变，"
                    + "而导它进来的那个人不需要为别家机构的报告负责",
            null, null),
    ;

    /**
     * 单元格的数据类型
     *
     * <p>🔴 只有四种，且<b>刻意没有</b>「布尔」与「枚举」：
     * 「是否已核实」是只读列（导入不接受），而 {@link #PURPOSE} 那几个下拉
     * 是建议不是校验（见类注释）。少一种类型就少一处「认不出来怎么办」的分支。
     */
    @Getter
    @AllArgsConstructor
    public enum DataType {

        /** 原样收文本（去首尾空白，全空白按没填处理） */
        STRING("文本"),

        /** 收数：认千分位、货币符号与全角数字，见 {@code QlzgCaseImportCells#readDecimal} */
        DECIMAL("数字"),

        /** 收整数 */
        INTEGER("整数"),

        /** 收日期：认 Excel 的真日期单元格与九种常见写法 */
        DATE("日期"),
        ;

        private final String description;
    }

    /**
     * 报错与明细里用的字段名
     *
     * <p>🔴 多数情况下它就是 {@code QlzgCaseSaveReqVO} 上的属性名，
     * 于是 {@code Validator} 报出来的 {@code propertyPath} 能与它对上 ——
     * 这是「一列一处口径」的关键：注解校验（长度、必填、大于 0）与列注册表
     * 用同一个名字，前端才能按同一个 key 把错误标到正确的单元格上。
     *
     * <p>⚠️ 唯一的例外是 {@link #LNG} / {@link #LAT}（VO 上是 {@code location}），
     * 见 {@link #LNG} 的注释。
     */
    private final String field;

    /**
     * 表头文字。🔴 同时是模板里写的、解析时匹配的、导出时用的那一个串，见类注释
     */
    private final String header;

    private final DataType dataType;

    /**
     * 是不是<b>必需列</b>：表头里缺了它就整份文件拒收（{@code CASE_IMPORT_HEADER_MISSING}）
     *
     * <p>🔴 「必需列」与「必填值」是两件事：{@link #CITY_CODE} 是必需列
     * （模板里必须有这一列），但某一行的城市码留空只是那一行的错。
     * 混成一件的话，一份少了「区县码」列的文件会被整份拒收 ——
     * 而区县码是<b>打分项</b>不是硬过滤，少它一列只该少 20 分。
     */
    private final boolean requiredColumn;

    /**
     * 是不是<b>可写</b>：{@code false} 的列只出现在台账导出里，
     * 导入时认识但忽略（并给一条说明为什么忽略的警告），见类注释
     */
    private final boolean writable;

    /**
     * 模板里那一列的批注。🔴 它同时是「为什么这一列不该乱填」的说明，
     * 所以写的是<b>后果</b>而不是<b>格式</b> —— 格式用户看示例值就知道，
     * 后果他猜不到，而猜不到的后果才是数据出错的那些
     */
    private final String note;

    /**
     * 下拉候选。🔴 只被模板下载读，导入解析<b>不读它</b>，见类注释
     */
    private final List<String> options;

    /**
     * 示例值。写进模板的第一行数据 —— 🔴 模板<b>不留空表</b>：
     * 一份只有表头的模板，用户看不出「成交日期」要填什么格式、「建筑面积」要不要带单位，
     * 而他试出来的格式未必是系统认的那个。
     * 示例行在导入时会被认成一条数据行，所以模板下载与解析两侧都要认得
     * {@link #EXAMPLE_COMMUNITY_NAME} 这个哨兵值并跳过它。
     */
    private final String example;

    /**
     * 🔴 模板示例行的小区名，同时是解析侧跳过示例行的<b>哨兵</b>
     *
     * <p>为什么按小区名判而不是按「第一行就是示例」：用户会把示例行删掉、
     * 会在示例行下面插几行、也可能把示例行留着当参照。
     * 按位置判的话「删掉示例行」会让第一条真数据被当成示例跳过 ——
     * 而它是<b>静默</b>的：导入结果说「成功 199 条」，用户数了数文件里是 200 条，
     * 然后开始怀疑自己数不清。
     */
    public static final String EXAMPLE_COMMUNITY_NAME = "【示例行，导入时会被跳过】万科城市花园";

    /**
     * 🔴 缺了就<b>永远召回不到</b>的三列（召回的第 1 / 2 / 3 层硬过滤）
     *
     * <p>为什么单独列出来：这三列在 {@code QlzgCaseSaveReqVO} 上<b>没有</b> {@code @NotBlank}
     * （库里三列都可空，手动录入也允许留空 —— 屏 1 的评估师可能只知道小区名），
     * 所以注解校验那一层不会拦。而批量导入 200 条时留空的代价与手动录一条完全不同：
     * 一批没有城市码的案例<b>照样入库、台账里照样看得见</b>，
     * 而任何项目都召回不到它们，且<b>没有一处会报错</b> ——
     * 评估师只会得出「系统里没有案例」这个结论，然后回去用 Excel。
     *
     * <p>⚠️ 处置是<b>行级警告</b>而不是行级错误：留空是合法的（{@code purpose} 各地口径不同，
     * 一条确实不知道用途的案例仍然可以被人工选用，§1.4），拦掉它等于替评估师做了一个
     * 他有权做的判断。警告要做的是把「合法的留空」与「留空的后果」放在同一屏里。
     *
     * <p>🔴 这个清单是<b>唯一</b>一份，不要靠「{@link #note} 里提到了硬过滤」去反推 ——
     * 那是拿文案当判据，改一个措辞就改了一条校验规则。
     */
    public static final List<QlzgCaseImportColumn> HARD_RECALL_FILTERS =
            List.of(CITY_CODE, PURPOSE, RIGHT_TYPE);

    /** 可写列，按声明顺序（也就是模板与导出里的列顺序） */
    public static List<QlzgCaseImportColumn> writable() {
        List<QlzgCaseImportColumn> result = new ArrayList<>();
        for (QlzgCaseImportColumn item : values()) {
            if (item.writable) {
                result.add(item);
            }
        }
        return result;
    }

    /** 全部列（含只读列），按声明顺序。台账导出用这一份 */
    public static List<QlzgCaseImportColumn> all() {
        return List.of(values());
    }

    /** 必需列的表头文字，给 {@code CASE_IMPORT_HEADER_MISSING} 的文案用 */
    public static List<String> requiredHeaders() {
        List<String> result = new ArrayList<>();
        for (QlzgCaseImportColumn item : values()) {
            if (item.requiredColumn) {
                result.add(item.header);
            }
        }
        return result;
    }

    /**
     * 按表头文字反查列
     *
     * <p>🔴 归一化只做两件：剔除全部空白、全角转半角。<b>刻意不做</b>「去掉括号里的单位」
     * 这类模糊匹配 —— 模糊匹配会让「成交价」同时命中「成交价（元）」与「还原后成交价（元）」，
     * 而命中的是哪一个取决于枚举声明顺序。那种错的表现是
     * 「还原价那一列的值进了成交价」，两列都是合法的数，没有一处会报错。
     *
     * @return 认不出来返回 {@code null}
     */
    public static QlzgCaseImportColumn ofHeader(String header) {
        if (header == null) {
            return null;
        }
        String normalized = normalize(header);
        if (normalized.isEmpty()) {
            return null;
        }
        for (QlzgCaseImportColumn item : values()) {
            if (normalize(item.header).equals(normalized)) {
                return item;
            }
            for (String alias : item.aliases()) {
                if (normalize(alias).equals(normalized)) {
                    return item;
                }
            }
        }
        return null;
    }

    /**
     * 按字段名反查列（给 {@code Validator} 报出来的 {@code propertyPath} 用）
     *
     * @return 认不出来返回 {@code null}
     */
    public static QlzgCaseImportColumn ofField(String field) {
        if (field == null) {
            return null;
        }
        for (QlzgCaseImportColumn item : values()) {
            if (item.field.equals(field)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 表头别名。🔴 当前<b>全是空的</b>，这个方法存在的意义是给出「要改表头该怎么改」的位置
     *
     * <p>见类注释里那条「表头文字不能改」的警告：直接替换 {@link #header}
     * 会让所有已经发出去的模板失效，而失效的报错是「表头缺少必需列」，
     * 用户看不出这是系统改了名字。要改就在覆盖里加一条旧写法。
     */
    public List<String> aliases() {
        return List.of();
    }

    /**
     * 剔除全部空白 + 全角转半角，与 {@code QlzgCaseFingerprint#normalizeText} 同一条口径
     *
     * <p>⚠️ 全角空格 {@code \u3000} 已经被 {@code Character.isWhitespace} 收掉了，
     * 所以这里<b>不需要</b>再单列一条分支（{@code QlzgCaseFingerprint#toHalfWidth} 里那一条
     * 同样是走不到的，两处都不是 bug，只是读代码时会停一下）。
     *
     * <p>🔴 刻意<b>不</b>转大写：表头匹配要的是「同一个串」，而大小写不同的表头
     * （{@code URL} / {@code url}）在本清单里没有对象 —— 全部列名都是中文。
     * 加一条 {@code toUpperCase} 只会让「两个不同的列名归一化后撞上」这种事变得可能。
     */
    private static String normalize(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            if (c >= '\uFF01' && c <= '\uFF5E') {
                sb.append((char) (c - 0xFEE0));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

}
