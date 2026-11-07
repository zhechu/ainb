package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 召回与打分用的<b>事实袋</b>：标的侧一份、案例侧一份，键名同一套
 *
 * <h3>🔴 键名是<b>第三个</b>命名空间，既不是 {@code qlzg_case} 的列名，也不全是标的属性的键名</h3>
 * 三份命名空间的区别不是历史包袱，是三处各自有理由：
 * <table border="1">
 *   <tr><th>事实键</th><th>标的侧（{@code qlzg_subject.attrs}）</th><th>案例侧（{@code qlzg_case} 列）</th></tr>
 *   <tr><td>{@code usage}</td><td>{@code usage}</td><td>{@code purpose}</td></tr>
 *   <tr><td>{@code geo_location}</td><td>{@code geo_location}</td><td>{@code location}</td></tr>
 *   <tr><td>{@code floor_band}</td><td>由 {@code floor_no} + {@code total_floor} 推</td>
 *       <td>由 {@code floor_info} 原文推</td></tr>
 *   <tr><td>{@code price_restored}</td><td>—（标的侧没有这个事实）</td>
 *       <td>{@code real_price_restored IS NOT NULL}</td></tr>
 * </table>
 * 所以打分器读的是<b>事实键</b>，两侧各自负责把自己的形状翻译成事实键。
 * 🔴 若让打分器直接读列名，则「用途」与「经纬度」两项会读到 {@code null}
 * （案例表上没有 {@code usage} / {@code geo_location} 这两列），
 * 而 {@code null} 在打分器里的含义是「不可比，0 分」——
 * 于是这两项恒为 0，不报错，名次看着也还合理。
 *
 * <h3>🔴 楼层段：{@code floor_info} 只认「层/总层」这一种写法，其余记 SKIP</h3>
 * {@code QlzgCaseSaveReqVO#floorInfo} 刻意存原文（「6/18」「中楼层/共18层」「跃层」都能存），
 * 理由是「为 5 分做一次有损解析不值当」。那句话防的是<b>把列拆成两个整数</b>——
 * 拆了就丢掉原文，而原文是修正因子的输入（§8.3 AdjustmentChain）。
 * 这里做的是另一件事：<b>原文照存，打分时尽力推一个段出来</b>，推不出就把这一项记 SKIP。
 * 两者的区别是「有没有丢掉信息」，而不是「有没有解析」。
 *
 * <p>⚠️ 只认 {@code 数字/数字} 是有意的窄：认「中楼层」这类文字要先建一份
 * 「中文楼层词 → 段」的对照表，而「中楼层」在一栋 6 层的楼里与在一栋 33 层的楼里
 * 指的不是同一个段。窄解析的代价是这一项常常 SKIP（+5 拿不到），
 * 宽解析的代价是<b>判成相同而其实不同</b> —— 前者是少 5 分，后者是给一条不可比的案例加分。
 *
 * <h3>🔴 段的判据是<b>纯整数运算</b>，不做除法</h3>
 * {@code 低 = 3 × 所在层 ≤ 总层数}、{@code 中 = 3 × 所在层 ≤ 2 × 总层数}、其余为 {@code 高}。
 * 与 {@code 所在层 / 总层数 ≤ 1/3} 等价，但不涉及小数位与舍入模式 ——
 * §11.2.4 要求「两次跑分数必须一致」，而一个 {@code divide} 就要多定一个 scale
 * 与一个 {@code RoundingMode}，两处口径漂了会得到「同一批案例两次跑名次不同」。
 *
 * @author 走进新时代
 */
public final class QlzgCaseRecallFacts {

    // ==================== 事实键（正本清单） ====================

    /** 小区名。同小区 +40，也是 R03「地名 / 小区名写错」的比对基准 */
    public static final String COMMUNITY_NAME = "community_name";
    /** 城市码。🔴 召回第 1 层的硬过滤键 */
    public static final String CITY_CODE = "city_code";
    /** 区县码。辖区相同 +20（不是硬过滤，理由见 {@code QlzgCaseMapper#selectRecallCandidates}） */
    public static final String DISTRICT_CODE = "district_code";
    /** 用途。🔴 标的侧叫 {@code usage}、案例侧的列叫 {@code purpose}，见类注释 */
    public static final String USAGE = "usage";
    /** 权利性质。出让 / 划拨的价格口径差 30%–50% */
    public static final String RIGHT_TYPE = "right_type";
    /** 建筑面积（㎡） */
    public static final String BUILDING_AREA = "building_area";
    /** 经纬度。🔴 标的侧叫 {@code geo_location}、案例侧的列叫 {@code location}，见类注释 */
    public static final String GEO_LOCATION = "geo_location";
    /** 朝向 */
    public static final String ORIENTATION = "orientation";
    /** 装修 */
    public static final String DECORATION = "decoration";
    /** 楼层段（{@link #FLOOR_BAND_LOW} / {@link #FLOOR_BAND_MID} / {@link #FLOOR_BAND_HIGH}），推不出则缺席 */
    public static final String FLOOR_BAND = "floor_band";
    /** 成交日期（只在案例侧有；标的侧的对应事实是项目的评估基准日，打分器单独传） */
    public static final String TRANSACTION_DATE = "transaction_date";
    /** 做低已还原（只在案例侧有，值是「{@code real_price_restored} 非空」这个布尔） */
    public static final String PRICE_RESTORED = "price_restored";
    /** 已核实（只在案例侧有） */
    public static final String IS_VERIFIED = "is_verified";
    /** 来源类型（只在案例侧有） */
    public static final String SOURCE_TYPE = "source_type";

    public static final String FLOOR_BAND_LOW = "LOW";
    public static final String FLOOR_BAND_MID = "MID";
    public static final String FLOOR_BAND_HIGH = "HIGH";

    /**
     * 事实键的正本清单（只读、有序）
     *
     * <p>🔴 存在的唯一理由是<b>让「打分表里的 field 写错」变成一个报错</b>。
     * 往 {@code case_score_weights} 里加第十三项、{@code field} 写成 {@code build_year}
     * （库里那一列叫 {@code built_year}）时，若不校验，则事实袋里没有这个键、
     * 打分器读到 {@code null}、{@code score_detail} 记一句
     * 「标的没填建成年份，这一项没法比」—— 而这句话是<b>错的</b>：
     * 不是标的没填，是引擎压根不认识这个键，两侧都不会翻译它。
     * 那一行 SKIP 会一直躺在那里，看起来像一个数据缺口，实际是一个配置错误，
     * 评估师去补标的属性永远补不好。
     *
     * <p>⚠️ 校验落在 {@code QlzgCaseRecallServiceImpl} 而不是品类的解析器里：
     * 品类 Service 是被依赖方，反向依赖 {@code service.caseinfo} 就成了包环。
     */
    public static List<String> knownFactKeys() {
        return KNOWN_FACT_KEYS;
    }

    private static final List<String> KNOWN_FACT_KEYS = List.of(
            COMMUNITY_NAME, CITY_CODE, DISTRICT_CODE, USAGE, RIGHT_TYPE, BUILDING_AREA,
            GEO_LOCATION, ORIENTATION, DECORATION, FLOOR_BAND, TRANSACTION_DATE,
            PRICE_RESTORED, IS_VERIFIED, SOURCE_TYPE);

    /**
     * 标的侧有的事实键
     *
     * <p>🔴 与 {@link #knownFactKeys()} 刻意分成两份：后四个键
     * （{@code transaction_date} / {@code price_restored} / {@code is_verified} /
     * {@code source_type}）<b>只在案例侧存在</b> —— 标的没有成交日期、没有「已核实」、
     * 也没有来源类型。把它们算进「标的缺的事实」的话，召回面板上会一直挂着
     * 四条评估师<b>永远补不了</b>的提示，而一份消不掉的清单和没有清单一样没用
     * （评估师会学会直接忽略整份清单，连带忽略掉那几条他真的能补的）。
     */
    public static List<String> subjectFactKeys() {
        return SUBJECT_FACT_KEYS;
    }

    private static final List<String> SUBJECT_FACT_KEYS = List.of(
            COMMUNITY_NAME, CITY_CODE, DISTRICT_CODE, USAGE, RIGHT_TYPE, BUILDING_AREA,
            GEO_LOCATION, ORIENTATION, DECORATION, FLOOR_BAND);

    /**
     * 事实键的中文名，给「标的缺了哪几项」这份清单用
     *
     * <p>⚠️ 打分表里的项若自己带了 {@code label}，<b>以配置的 label 为准</b>
     * （那是这家机构自己的措辞），这里只是没有配置时的兜底。
     * 调用方见 {@code QlzgCaseRecallServiceImpl#collectMissingFacts}。
     */
    public static String labelOf(String key) {
        if (key == null) {
            return null;
        }
        return switch (key) {
            case COMMUNITY_NAME -> "小区名";
            case CITY_CODE -> "城市";
            case DISTRICT_CODE -> "区县";
            case USAGE -> "用途";
            case RIGHT_TYPE -> "权利性质";
            case BUILDING_AREA -> "建筑面积";
            case GEO_LOCATION -> "经纬度";
            case ORIENTATION -> "朝向";
            case DECORATION -> "装修";
            case FLOOR_BAND -> "楼层";
            case TRANSACTION_DATE -> "成交日期";
            case PRICE_RESTORED -> "做低已还原";
            case IS_VERIFIED -> "已核实";
            case SOURCE_TYPE -> "来源类型";
            default -> key;
        };
    }

    /**
     * {@code floor_info} 的窄解析：只认「层/总层」
     *
     * <p>🔴 允许中间有空白、允许「6 / 18」这类写法，但<b>不</b>允许
     * 「6层（总18层）」这类带汉字的 —— 那要另一套正则，而它带来的收益
     * 是让 +5 这一项多命中几条，代价是每加一种写法就多一次「解析对了但语义错了」的机会
     * （「6层（总18层）」与「6/18」是不是同一个意思，取决于写它的人）。
     */
    private static final Pattern FLOOR_INFO_PATTERN = Pattern.compile("^\\s*(\\d{1,3})\\s*/\\s*(\\d{1,3})\\s*$");

    /**
     * 🔴 键序固定：{@code score_detail} 要落库、要 diff、要在 30 年后被人读，
     * 而 {@code HashMap} 的遍历顺序不稳定（见 {@code QlzgCaseMatchDO#scoreDetail} 的注释）
     */
    private final Map<String, Object> values = new LinkedHashMap<>(24);

    private QlzgCaseRecallFacts() {
    }

    /**
     * 从标的属性造一份事实袋
     *
     * @param attrs {@code qlzg_subject.attrs}，可为 {@code null}
     */
    public static QlzgCaseRecallFacts ofSubject(Map<String, Object> attrs) {
        QlzgCaseRecallFacts facts = new QlzgCaseRecallFacts();
        if (attrs == null || attrs.isEmpty()) {
            return facts;
        }
        facts.putText(COMMUNITY_NAME, attrs.get(COMMUNITY_NAME));
        facts.putText(CITY_CODE, attrs.get(CITY_CODE));
        facts.putText(DISTRICT_CODE, attrs.get(DISTRICT_CODE));
        facts.putText(USAGE, attrs.get(USAGE));
        facts.putText(RIGHT_TYPE, attrs.get(RIGHT_TYPE));
        facts.putDecimal(BUILDING_AREA, attrs.get(BUILDING_AREA));
        facts.putText(ORIENTATION, attrs.get(ORIENTATION));
        facts.putText(DECORATION, attrs.get(DECORATION));
        facts.putGeo(GEO_LOCATION, attrs.get(GEO_LOCATION));
        // 🔴 楼层段由两个属性推。推不出就不放这个键（不是放一个 null）：
        //    「键不存在」与「键存在但值为 null」在打分器里都是 SKIP，
        //    但前者在 score_detail 里的原因是「标的没填楼层」，
        //    后者会变成「标的填了楼层但推不出段」—— 两句要分得开，
        //    因为它们指向的修复动作不同（补填 vs. 改填写格式）
        String band = floorBand(integerOf(attrs.get("floor_no")), integerOf(attrs.get("total_floor")));
        if (band != null) {
            facts.values.put(FLOOR_BAND, band);
        }
        return facts;
    }

    /**
     * 从案例行造一份事实袋
     *
     * <p>🔴 这里<b>不</b>读 {@code unit_price}：比较法用的单价必须由
     * 「有效成交价 ÷ 建筑面积」算，而有效成交价在还原价非空时是还原价 ——
     * 见 {@link #effectiveUnitPrice(QlzgCaseDO)}。这条约定的正本写在
     * {@code QlzgCaseSaveReqVO} 的类注释里（§1.4 配套 ②）。
     */
    public static QlzgCaseRecallFacts ofCase(QlzgCaseDO row) {
        QlzgCaseRecallFacts facts = new QlzgCaseRecallFacts();
        if (row == null) {
            return facts;
        }
        facts.putText(COMMUNITY_NAME, row.getCommunityName());
        facts.putText(CITY_CODE, row.getCityCode());
        facts.putText(DISTRICT_CODE, row.getDistrictCode());
        // 🔴 案例侧的列叫 purpose，事实键叫 usage，翻译就发生在这一行
        facts.putText(USAGE, row.getPurpose());
        facts.putText(RIGHT_TYPE, row.getRightType());
        facts.putDecimal(BUILDING_AREA, row.getBuildingArea());
        // 🔴 案例侧的列叫 location，事实键叫 geo_location
        facts.putGeo(GEO_LOCATION, row.getLocation());
        facts.putText(ORIENTATION, row.getOrientation());
        facts.putText(DECORATION, row.getDecoration());
        if (row.getTransactionDate() != null) {
            facts.values.put(TRANSACTION_DATE, row.getTransactionDate());
        }
        facts.values.put(PRICE_RESTORED, row.getRealPriceRestored() != null);
        facts.values.put(IS_VERIFIED, QlzgCaseDO.VERIFIED_YES.equals(row.getIsVerified()));
        facts.putText(SOURCE_TYPE, row.getSourceType());
        String band = parseFloorBand(row.getFloorInfo());
        if (band != null) {
            facts.values.put(FLOOR_BAND, band);
        }
        return facts;
    }

    // ==================== 读 ====================

    /**
     * 取文本事实。🔴 缺席与空白都返回 {@code null}
     *
     * <p>空白返回 {@code null} 而不是空串：EQ 档比的是「两侧相等」，
     * 若把空串当成一个值，则「标的没填朝向」与「案例的朝向是空串」会判成相等并加 5 分。
     */
    public String text(String key) {
        Object value = values.get(key);
        if (value instanceof String text) {
            return StringUtils.hasText(text) ? text.trim() : null;
        }
        return value != null ? value.toString() : null;
    }

    public LocalDate date(String key) {
        return values.get(key) instanceof LocalDate date ? date : null;
    }

    public BigDecimal decimal(String key) {
        return values.get(key) instanceof BigDecimal decimal ? decimal : null;
    }

    public Boolean bool(String key) {
        return values.get(key) instanceof Boolean flag ? flag : null;
    }

    public GeoPoint geo(String key) {
        return values.get(key) instanceof GeoPoint point ? point : null;
    }

    public boolean has(String key) {
        return values.containsKey(key);
    }

    // ==================== 写 ====================

    /**
     * 放一个文本事实。🔴 空白<b>整个键省略</b>，不放一个 {@code null} 进去
     *
     * <p>与 {@code QlzgSubjectAttrsProcessor} 归一化 {@code attrs} 同一条纪律：
     * 一堆 {@code {"orientation": null}} 会让「这个事实没填」与「这个事实不存在」
     * 分不开，而 {@link #has} 正是靠这个区别给出 SKIP 的原因文案。
     */
    private void putText(String key, Object raw) {
        if (raw == null) {
            return;
        }
        String text = raw.toString().trim();
        if (!text.isEmpty()) {
            values.put(key, text);
        }
    }

    /**
     * 放一个数值事实
     *
     * <p>🔴 走 {@code new BigDecimal(number.toString())} 而不是 {@code doubleValue()}：
     * 标的属性从库里的 JSON 列读回来时是 {@code Double}（见
     * {@code QlzgSubjectAttrsProcessor} 的注释），而 {@code 89.5} 的 double 形式是
     * {@code 89.50000000000000710542735760100185871124267578125} ——
     * 拿它去算面积差比例，一个刚好差 10% 的案例会落到下一档。
     *
     * <p>⚠️ 非正数<b>不放</b>：面积 0 会让比例档的分母为 0，
     * 而 {@code compareTo} 不会抛，只会得到 {@code Infinity} 语义之外的一个错档。
     */
    private void putDecimal(String key, Object raw) {
        BigDecimal decimal = decimalOf(raw);
        if (decimal != null && decimal.signum() > 0) {
            values.put(key, decimal);
        }
    }

    /**
     * 放一个经纬度事实。认不出的形状<b>整个键省略</b>，绝不回落成 {@code (0, 0)}
     *
     * <p>🔴 {@code (0, 0)} 在几内亚湾，而空间召回会把它当成一个真实坐标 ——
     * 于是这条案例与任何标的的距离都是上万公里，距离档恒 0。
     * 恒 0 与「没填经纬度所以这一项不比」在分数上一样，
     * 但在 {@code score_detail} 里前者写成「距离 12,345,678 米」，
     * 那是一句会让评估师怀疑系统坏了的话。
     */
    private void putGeo(String key, Object raw) {
        GeoPoint point = geoOf(raw);
        if (point != null) {
            values.put(key, point);
        }
    }

    // ==================== 派生 ====================

    /**
     * 由「所在层 / 总层数」推楼层段
     *
     * @return 推不出（任一为空、总层数非正、所在层超出总层数）返回 {@code null}
     */
    public static String floorBand(Integer floorNo, Integer totalFloor) {
        if (floorNo == null || totalFloor == null || totalFloor <= 0 || floorNo <= 0 || floorNo > totalFloor) {
            return null;
        }
        int three = 3 * floorNo;
        if (three <= totalFloor) {
            return FLOOR_BAND_LOW;
        }
        if (three <= 2 * totalFloor) {
            return FLOOR_BAND_MID;
        }
        return FLOOR_BAND_HIGH;
    }

    /**
     * 从 {@code floor_info} 的原文窄解析出楼层段
     *
     * @return 不是「层/总层」这一种写法时返回 {@code null}，见类注释
     */
    public static String parseFloorBand(String floorInfo) {
        if (!StringUtils.hasText(floorInfo)) {
            return null;
        }
        Matcher matcher = FLOOR_INFO_PATTERN.matcher(floorInfo);
        if (!matcher.matches()) {
            return null;
        }
        return floorBand(Integer.valueOf(matcher.group(1)), Integer.valueOf(matcher.group(2)));
    }

    /**
     * 🔴 比较法该用的单价：还原价非空时由<b>还原价</b>算，否则由成交价算
     *
     * <p>这条约定的正本在 {@code QlzgCaseSaveReqVO} 的类注释里：
     * {@code unit_price} 永远是「{@code transaction_price} 的单价」，
     * 拿它去比还原价，整套 §1.4 配套 ② 就白做了 ——
     * 库里明明登记了真实价，算出来的还是做低后的那个，而结果是<b>系统性低估</b>。
     *
     * <p>🔴 刻意<b>不</b>读 {@code row.getUnitPrice()}，即使它非空：
     * 它可能是录入人覆盖过的（覆盖只允许差 5% 以内，见
     * {@code CASE_UNIT_PRICE_INCONSISTENT}），而覆盖的依据是<b>成交价</b>；
     * 还原价非空时它已经不代表任何真实口径了。
     *
     * @return 建筑面积缺失或非正时返回 {@code null}（不是 0：0 元/㎡ 会被当成一个真实的单价）
     */
    public static BigDecimal effectiveUnitPrice(QlzgCaseDO row) {
        if (row == null) {
            return null;
        }
        BigDecimal price = row.getRealPriceRestored() != null
                ? row.getRealPriceRestored() : row.getTransactionPrice();
        BigDecimal area = row.getBuildingArea();
        if (price == null || area == null || area.signum() <= 0) {
            return null;
        }
        // 🔴 scale 2 + HALF_UP 与 DDL 的 decimal(12,2) 一致
        return price.divide(area, 2, java.math.RoundingMode.HALF_UP);
    }

    /**
     * 比较法该用的总价：还原价非空时是还原价
     *
     * <p>与 {@link #effectiveUnitPrice} 必须<b>同源</b>：
     * 单价用还原价算而总价用合同价显示，前端那张召回卡片上
     * 「42000 元/㎡ × 100 ㎡」与「380 万」会同时对着评估师，
     * 而两者差 10% —— 他会以为系统算错了。
     */
    public static BigDecimal effectiveTransactionPrice(QlzgCaseDO row) {
        if (row == null || row.getRealPriceRestored() == null) {
            return row != null ? row.getTransactionPrice() : null;
        }
        return row.getRealPriceRestored();
    }

    // ==================== 宽松取值 ====================

    /**
     * 从任意形状取一个整数
     *
     * <p>⚠️ 认 {@code Double}：标的属性里的 {@code floor_no} 声明为 {@code INT}，
     * 但从 JSON 列读回来可能是 {@code 6.0}（取决于写入时前端给的是 {@code 6} 还是 {@code 6.0}）。
     * 只认 {@code Integer} 的话，这一项会静默 SKIP，
     * 而现象是「明明填了楼层，楼层段那一项却不打分」。
     */
    private static Integer integerOf(Object raw) {
        if (raw instanceof Number number) {
            return number.intValue();
        }
        if (raw instanceof String text && StringUtils.hasText(text)) {
            try {
                return Integer.valueOf(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static BigDecimal decimalOf(Object raw) {
        if (raw instanceof BigDecimal decimal) {
            return decimal;
        }
        if (raw instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        if (raw instanceof String text && StringUtils.hasText(text)) {
            try {
                return new BigDecimal(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    /**
     * 从 {@code {lng, lat}} 取一个点。🔴 只认这两个键，多余的键丢掉
     *
     * <p>与 {@code QlzgCaseServiceImpl#normalizeLocation} 同一条口径，
     * 但那里是<b>写入</b>路径（认不出就报错），这里是<b>读取</b>路径（认不出就缺席）——
     * 读的时候报错会让一条历史脏数据把整个召回面板打不开，
     * 而它的正确处置是「这条案例不参与距离打分」。
     */
    static GeoPoint geoOf(Object raw) {
        if (!(raw instanceof Map<?, ?> source)) {
            return null;
        }
        BigDecimal lng = decimalOf(source.get("lng"));
        BigDecimal lat = decimalOf(source.get("lat"));
        if (lng == null || lat == null) {
            return null;
        }
        if (lng.abs().compareTo(GeoPoint.LNG_LIMIT) > 0 || lat.abs().compareTo(GeoPoint.LAT_LIMIT) > 0) {
            return null;
        }
        return new GeoPoint(lng, lat);
    }

    /**
     * 一个经纬度点
     *
     * <p>🔴 用 {@code BigDecimal} 而不是 {@code double}：不是为了算得准
     * （球面距离本身就要用三角函数，见 {@link #distanceMeters}），
     * 而是为了<b>存得住</b> —— 一个 {@code double} 的 {@code 120.09}
     * 打印出来是 {@code 120.090000000000003410605131648480892181396484375}，
     * 而它会进 {@code score_detail} 的说明文案。
     */
    public record GeoPoint(BigDecimal lng, BigDecimal lat) {

        static final BigDecimal LNG_LIMIT = BigDecimal.valueOf(180);
        static final BigDecimal LAT_LIMIT = BigDecimal.valueOf(90);

        /**
         * 🔴 地球平均半径（米）。MySQL 的 {@code ST_Distance_Sphere} 用的是 6370986，
         * 差 14 米 —— 在 3 km 这个量级上折算成距离差不到 0.01 米，
         * 而这一层的档位是 1 km / 2 km / 3 km，落档不受影响。
         */
        private static final double EARTH_RADIUS_METERS = 6_371_000D;

        /**
         * 球面距离（haversine），四舍五入到<b>整米</b>
         *
         * <p>🔴 为什么在 Java 侧算而不是发一条 {@code SELECT ST_Distance_Sphere(...)}：
         * 200 条候选逐条发一次查询是 200 次往返，而 §15.4 的性能验收是
         * 「1 万条量级 ≤ 800 ms」。
         *
         * <p>🔴 公式里那个 {@code sqrt} 不能省：
         * {@code a = sin²(Δφ/2) + cos φ₁·cos φ₂·sin²(Δλ/2)}，
         * 圆心角是 {@code 2·asin(√a)}，<b>不是</b> {@code 2·asin(a)}。
         * 写成后者不会报错、不会返回 NaN，只会把所有距离算小两个数量级 ——
         * 纬度差 1 度（实测 111,195 米）会被算成 970 米，
         * 于是每一条案例都落进「≤ 1 km +15」，而空间距离这一项<b>对名次毫无影响</b>
         * （所有案例同样多拿 15 分），从召回结果里根本看不出来。
         * {@code QlzgCaseScorerTest} 用「纬度差 1 度 = 111,195 米」这条硬事实钉住它。
         *
         * <p>🔴 为什么取整到米：三角函数返回 {@code double}，
         * 而档位判据是「≤ 1000 米」。一个算出 {@code 1000.0000000001} 的距离
         * 会落到下一档（+10 而不是 +15），而它与 {@code 999.9999999999}
         * 在实务上是同一个点。取整之后判据落在整数上，
         * 刀锋只可能出现在<b>真的</b>差半米的地方。
         *
         * <p>⚠️ 这里用 {@code double} 是<b>唯一</b>一处，且它不违反
         * 「打分不用 double」那条纪律：那条纪律管的是<b>分数累加</b>
         * （见 {@code QlzgCaseMatchDO#score} 的注释），
         * 而这里 double 只用于算一个物理距离，算完立刻收敛成整数米。
         * Java 17 起浮点运算一律是 strict 的，同一份输入在任何一台机器上
         * 得到的是同一个 {@code double}，所以两次跑仍然一致。
         */
        public long distanceMeters(GeoPoint other) {
            if (other == null) {
                // 🔴 返回一个永远落不进任何档的值，不是 -1：
                //    -1 会命中「≤ 1000 米 +15」，于是「算不出距离」变成「离得最近」。
                //    调用方（打分器）本来会先判两侧都有坐标才走到这里，
                //    但一个 fail-safe 的返回值比一个 fail-open 的返回值便宜得多
                return Long.MAX_VALUE;
            }
            double lat1 = Math.toRadians(lat.doubleValue());
            double lat2 = Math.toRadians(other.lat.doubleValue());
            double deltaLat = lat2 - lat1;
            double deltaLng = Math.toRadians(other.lng.doubleValue() - lng.doubleValue());
            double haversine = Math.sin(deltaLat / 2) * Math.sin(deltaLat / 2)
                    + Math.cos(lat1) * Math.cos(lat2) * Math.sin(deltaLng / 2) * Math.sin(deltaLng / 2);
            // 🔴 夹到 [0, 1]：浮点误差能让 haversine 变成 1.0000000000000002，
            //    开方之后大于 1，Math.asin 返回 NaN，
            //    NaN 参与比较一律为假 —— 于是这一档恒不命中，
            //    表现是「两个对跖点附近的案例距离算不出来」，
            //    而中国的案例压根到不了那里，所以这个 bug 只会在单测里出现
            double clamped = Math.min(1D, Math.max(0D, haversine));
            double centralAngle = 2 * Math.asin(Math.sqrt(clamped));
            return Math.round(EARTH_RADIUS_METERS * centralAngle);
        }
    }

}
