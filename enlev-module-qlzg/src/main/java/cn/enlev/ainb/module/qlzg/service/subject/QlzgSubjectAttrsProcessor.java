package cn.enlev.ainb.module.qlzg.service.subject;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectIndexDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamTypeEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.fielddef.QlzgValueShapes;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.SUBJECT_ATTR_INVALID;

/**
 * 标的属性的<b>归一化</b>与<b>投影</b>—— {@code qlzg_subject.attrs} 与
 * {@code qlzg_subject_index} 之间唯一的一段转换代码
 *
 * <h3>🔴 为什么单独一个类，而且刻意不碰数据库</h3>
 * 这两件事是本平台里<b>唯一</b>一段「同一个输入必须永远得到同一个输出、
 * 而且输出要能被 SQL 直接比大小」的转换（D5「同输入两次跑结果 bit 级一致」，§10.5 纪律 1）。
 * 把它做成无状态的纯函数，换来的是它能在<b>不起 Spring、不连库</b>的情况下被测到边界：
 * {@code 0.3} 这个下限、{@code scale} 的舍入、{@code 1e5} 这种字符串数字、
 * {@code [2048, null]} 这种形状。塞在 {@code QlzgSubjectServiceImpl} 里的话，
 * 每测一个边界都要拉一套 {@code BaseDbUnitTest}，而这类测试的实际结果是
 * 「只测了 happy path」—— 于是 {@code usable_area_ratio} 的下限 0.3 在 double 下是
 * {@code 0.29999999999999998889776975374843}、用户填 0.3 被判「小于下限」这种 bug
 * 会一直活到线上，因为它的表现是「填了个明明在范围内的值却说不合法」，换个品类就不复现。
 *
 * <h3>🔴 归一化遍历的是 schema，不是入参</h3>
 * 方向反了会得到一个「入参给什么就存什么」的 Map：多一个键就多存一个，
 * 少一个必填键也没人发现。遍历 schema 的话，输出的 key 集合<b>恒等于</b>
 * schema 声明的 key 集合（减去没填的选填项），而多出来的键会被显式处置
 * （见 {@link #normalize} 的第 2 步）。
 *
 * <p>连带的一个刻意选择：输出是 {@link LinkedHashMap}，顺序跟着 schema 走，
 * 让本方法的返回值在内存里是可预期的（测试能断言顺序，投影的批量插入也是同一序）。
 *
 * <p>🔴 <b>但这个顺序活不过一次落库</b>：{@code qlzg_subject.attrs} 是 MySQL 的
 * {@code json} 列，而 MySQL 在存储时会<b>规范化并重新排序</b>对象的键
 * （先按键长、再按字节序），写进去的 {@code {"land_area":…,"building_area":…}}
 * 读回来是 {@code {"building_area":…,"land_area":…}}。
 * 所以<b>展示顺序必须在渲染时重新从 schema 取</b>，不能沿用 {@code attrs} 的迭代顺序 ——
 * 沿用的话「建筑面积」会排在「土地面积」前面，而且顺序取决于键名的长度，
 * 改一个 key 名就会重排。那种 bug 的表现是「导出 Word 之后属性表的行序和界面上不一样」，
 * 没人会当成后端问题报。装配点见 {@code QlzgSubjectController#buildAttrViews}。
 *
 * @author 走进新时代
 */
@Component
public class QlzgSubjectAttrsProcessor {

    /**
     * {@code GEO} 的经纬度保留位数
     *
     * <p>🔴 6 位小数 ≈ 0.11 米，而手机 GPS 的实测精度是 ±5 米（勘验 App 走的就是手机）。
     * 取 6 不是「精度越高越好」：它同时是<b>截断点</b> ——
     * 前端 JS 的 number 是 double，{@code 116.3974283456} 传过来已经是近似值了，
     * 存更长的位数只是把 double 的噪声当成精度存下来，
     * 而 R33 的 {@code ST_Distance_Sphere} 会拿这些噪声去算距离。
     */
    private static final int GEO_SCALE = 6;

    /** 🔴 分数 → 百分数。{@code unit='%'} 的属性存的都是分数，见 {@link #renderNumber} */
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private static final BigDecimal LNG_MIN = BigDecimal.valueOf(-180);
    private static final BigDecimal LNG_MAX = BigDecimal.valueOf(180);
    private static final BigDecimal LAT_MIN = BigDecimal.valueOf(-90);
    private static final BigDecimal LAT_MAX = BigDecimal.valueOf(90);

    /**
     * 按品类 schema 归一化一份 {@code attrs}
     *
     * <p>🔴 {@code schema} 必须是<b>已经按 {@code scope=SUBJECT_ATTR} 过滤过</b>的列表
     * （{@code QlzgCategoryService#getParamSchemaItems(categoryCode, SUBJECT_ATTR)}）。
     * 本方法不再过滤一次：另两个 scope（{@code PARAM} / {@code REPORT_FIELD}）的 key
     * 与标的属性的 key 是<b>不同的命名空间</b>，混在一起的话
     * 「报告字段里也有一个 {@code purpose}」会让标的属性多出几个谁也填不了的必填项。
     * 而这件事在编译期看不出来 —— 参数类型都是 {@code List<QlzgParamSchemaItem>}。
     *
     * <h4>处置规则（每一条都对应一种「不报错但结果错」）</h4>
     * <ol>
     *   <li><b>schema 里有、入参没有</b>：必填 → 报 {@code SUBJECT_ATTR_INVALID}；
     *       选填 → <b>整个键省略</b>，不写 null。写 null 的话 {@code attrs} 里会攒一堆
     *       {@code {"building_area":null}}，而 I5 的事实装载分不清
     *       「这个属性没填」和「这个属性不存在」—— 前者是 R01 要判的缺件，后者是 schema 变了。</li>
     *   <li><b>声明了 {@code factor_group} 的项</b>（{@link QlzgParamSchemaItem#factorItem()}）：
     *       值非空 → <b>报错</b>；值「没填」→ 与上一条同样静默跳过。
     *       🔴 因素项的 {@code scope} 也是 {@code SUBJECT_ATTR}，但它是「可比因素比较及修正表」的
     *       <b>列定义</b>，不是标的属性：它的取值（含估价对象自己那一列）落
     *       {@code qlzg_case_adjustment}，聚合器只读那张表。存进 {@code attrs} 的后果是
     *       <b>同一个事实有了两份可以互相矛盾的记载</b>，而聚合器读的是没被填的那一份 ——
     *       静默按 {@code NO_DIFFERENCE}(100) 算，报告照出、无异常。
     *       🔴 更坏的一半是它<b>会进归档指纹</b>：{@code CalcContext#canonicalInputParts()}
     *       的 {@code appendMap(parts, subjectAttrs)} 收的是整份 attrs，于是一份填过因素值的
     *       标的与一份没填过的，即使测算口径逐字相同也判成「结果变了」。</li>
     *   <li><b>入参有、schema 里没有</b>：值非空 → <b>报错</b>；值「没填」
     *       （null / 空白串 / 空对象 / 空数组，判据见 {@code QlzgValueShapes#isAbsent}）→ <b>静默跳过</b>。
     *       🔴 这个不对称是刻意的。报错那一支防的是「用户填了一个平台不认的属性、
     *       然后它被存下来、然后它永远不被任何规则读到」—— 那是一份看起来完整、
     *       实际上不参与判定的数据，而评估师会以为系统考虑了它。
     *       跳过那一支防的是前端的正常噪音：表单库（form-create）会带上
     *       {@code {"some_removed_key": null}}，而「平台上一版删掉过一个属性」
     *       不该让所有旧标的都改不动。</li>
     *   <li><b>类型不符</b>：一律报错，<b>不做隐式转换</b>。唯一的例外是
     *       「整数 → 字符串」与「数字字符串 → 数」，因为 JSON 传参本身就分不清
     *       {@code 7} 和 {@code "7"}（前端一个 {@code <input>} 的 value 永远是字符串）。</li>
     * </ol>
     *
     * @param raw    前端传来的原始 attrs，可为 null（新建一个还没填属性的标的）
     * @param schema 已按 {@code SUBJECT_ATTR} 过滤的 schema 项
     * @return 归一化后的 attrs，key 顺序与 schema 一致（🔴 落库后 MySQL 会重排，见类注释）；
     *         <b>不含</b>值为 null 的键
     */
    public Map<String, Object> normalize(Map<String, Object> raw, List<QlzgParamSchemaItem> schema) {
        Map<String, Object> source = raw != null ? raw : Map.of();
        Map<String, Object> result = new LinkedHashMap<>(schema.size() * 2);

        for (QlzgParamSchemaItem item : schema) {
            String key = item.getKey();
            Object rawValue = source.get(key);
            // 🔴 「没填」的判定与 QlzgExtFieldValidator 共用 QlzgValueShapes#isAbsent，
            //    理由见那个类的类注释：两条写入校验路径各判一次，会得到「必填有时管有时不管」
            if (QlzgValueShapes.isAbsent(rawValue)) {
                if (item.mustBePresent()) {
                    throw invalid(item, "必填项没有填");
                }
                continue;
            }
            if (item.factorItem()) {
                throw invalid(item, "这一项是可比因素的列定义，取值在因素明细（逐案比较）里录；"
                        + "存成标的属性不会被测算读到，却会进归档快照");
            }
            result.put(key, normalizeOne(item, rawValue));
        }

        // 🔴 第 2 步：入参里多出来的键。放在 schema 那一趟之后，
        //    是为了让「必填没填」比「多了一个键」先报 —— 前者是用户能改的，后者多半是前端的问题
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            if (findItem(schema, entry.getKey()) != null) {
                continue;
            }
            if (!QlzgValueShapes.isAbsent(entry.getValue())) {
                throw exception(SUBJECT_ATTR_INVALID, entry.getKey(),
                        "品类 schema 里没有这个属性，它会被存下来但不参与任何规则判定与报告渲染");
            }
        }
        return result;
    }

    /**
     * 把归一化后的 attrs 投影成 {@code qlzg_subject_index} 的行
     *
     * <p>🔴 只投影 {@code scope=SUBJECT_ATTR} 且 {@code indexed=true} 的项，
     * 且<b>只投影 attrs 里真的有的键</b> —— 没填的选填项<b>不生成行</b>，
     * 不是生成一行值为 NULL 的记录。
     *
     * <p>这个区别在 I5 是有语义的：事实装载读到「没有这一行」要映射成 null，
     * 读到「有一行、值是 NULL」要报 {@code REVIEW_RULE_FACT_MISSING}
     * （后者意味着投影写坏了）。两种形状都存 NULL 行的话，
     * 那条区分「loader 没声明这个事实」和「事实是 null」的防线就没了。
     *
     * <p>🔴 {@code tenantId} 必须<b>手工赋值</b>：{@link QlzgSubjectIndexDO} 不继承
     * {@code BaseDO}，所以 {@code DefaultDBFieldHandler#insertFill} 的
     * {@code instanceof} 判断放过它，任何自动填充都不会发生。
     * 而这一列<b>没有 DB 默认值</b>（与 {@code qlzg_material} 的 {@code DEFAULT 0} 不同），
     * 漏填是直接插入失败 —— 这是刻意的，静默写成 0 会变成「所有租户都看得见的平台预置行」。
     *
     * @param normalizedAttrs {@link #normalize} 的返回值，<b>不是</b>前端的原始入参
     */
    public List<QlzgSubjectIndexDO> project(Long tenantId, Long subjectId, Long projectId,
                                            String categoryCode, Map<String, Object> normalizedAttrs,
                                            List<QlzgParamSchemaItem> schema) {
        List<QlzgSubjectIndexDO> rows = new ArrayList<>();
        if (normalizedAttrs == null || normalizedAttrs.isEmpty()) {
            return rows;
        }
        for (QlzgParamSchemaItem item : schema) {
            if (!item.projectsIntoIndex()) {
                continue;
            }
            Object value = normalizedAttrs.get(item.getKey());
            if (value == null) {
                continue;
            }
            QlzgSubjectIndexDO row = new QlzgSubjectIndexDO();
            row.setTenantId(tenantId);
            row.setSubjectId(subjectId);
            row.setProjectId(projectId);
            row.setCategoryCode(categoryCode);
            row.setAttrKey(item.getKey());
            fillValue(row, item, value);
            rows.add(row);
        }
        return rows;
    }

    // ==================== 展示渲染 ====================

    /**
     * 把一个属性的值渲染成展示文本
     *
     * <p>🔴 本方法<b>永不抛异常</b>，与 {@link #normalize} 刻意相反。
     * 归一化是<b>写入</b>路径，值不合法就必须挡住；渲染是<b>读出</b>路径，
     * 此时值已经在库里了 —— 抛出去的结果是整个标的详情页 500，
     * 而用户连「哪一项坏了」都看不到。降级成原样输出，坏的那一项会以
     * 「一个奇怪的字符串」的形式出现在页面上，这比一个空白页有用得多。
     *
     * <p>🔴 入参 {@code value} 是<b>从库里读回来的</b>，不是 {@link #normalize} 的产物：
     * {@code attrs} 走 {@code JacksonTypeHandler}、目标类型是 {@code Map<String, Object>}，
     * 所以 DECIMAL 读回来是 {@code Double}、INT 是 {@code Integer}、GEO 是 {@code LinkedHashMap}。
     * 拿归一化后的类型（{@code BigDecimal} / {@code Long}）去 {@code instanceof} 判断，
     * 会<b>一个都不匹配</b>，然后静默走到兜底分支 —— 于是详情页显示 {@code 0.075}
     * 而不是 {@code 7.5}，而单元测试（喂的是归一化后的 Map）全绿。
     *
     * <p>🔴 数值一律 {@code stripTrailingZeros}，<b>不</b>按声明的 {@code scale} 补零：
     * 补零会凭空造出精度 —— 库里存的是 {@code 1234567}、schema 声明 {@code scale=2}，
     * 补出来就是 {@code 1234567.00}，而那两个 0 从来没有被任何人断言过。
     * 在评估报告里「凭空多出来的精度」正是 R06 那一类规则要防的东西，
     * 展示层不该先犯一遍。
     *
     * @param item 该 key 在品类 schema 里的定义；<b>可以为 null</b>
     *             （schema 已经不再定义这个属性、但值还在库里 —— 照渲染，见
     *             {@code QlzgSubjectRespVO} 的类注释）
     */
    public String renderValueText(QlzgParamSchemaItem item, Object value) {
        if (value == null) {
            return "";
        }
        QlzgParamTypeEnum type = item != null ? item.typeEnum() : null;
        if (type == null) {
            return fallbackText(value);
        }
        try {
            return switch (type) {
                case DECIMAL, INT -> renderNumber(item, value);
                case STRING, ENUM, DATE -> String.valueOf(value);
                case GEO -> renderGeo(value);
            };
        } catch (RuntimeException ex) {
            return fallbackText(value);
        }
    }

    private String renderNumber(QlzgParamSchemaItem item, Object value) {
        BigDecimal number = toBigDecimal(item, value);
        if (item.storesFraction()) {
            // 🔴 ×100：脚本 06 里四个 unit='%' 的属性存的都是分数（0.075 = 7.5%）。
            //    单位本身在 QlzgSubjectRespVO.AttrView#unit 里，所以这里只出数字、不带 % 号，
            //    否则会渲染成「7.5%%」
            return number.multiply(HUNDRED).stripTrailingZeros().toPlainString();
        }
        return number.stripTrailingZeros().toPlainString();
    }

    private String renderGeo(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return fallbackText(value);
        }
        Object lng = map.get("lng");
        Object lat = map.get("lat");
        if (lng == null || lat == null) {
            return fallbackText(value);
        }
        return lng + ", " + lat;
    }

    /**
     * 兜底：对象与数组转成 JSON，其余按 {@code toString}
     *
     * <p>🔴 不用 {@code toString} 输出 Map：那是 {@code {lng=116.39, lat=39.9}}，
     * 用等号而不是冒号 —— 用户在页面上看到它，会以为系统把一个内部结构泄露出来了
     */
    private static String fallbackText(Object value) {
        if (value instanceof Map || value instanceof Iterable) {
            String json = JsonUtils.toJsonString(value);
            return json != null ? json : String.valueOf(value);
        }
        return String.valueOf(value);
    }

    // ==================== 单值归一化 ====================

    private Object normalizeOne(QlzgParamSchemaItem item, Object rawValue) {
        QlzgParamTypeEnum type = item.typeEnum();
        if (type == null) {
            // 🔴 走不到这里：parseParamSchema 的自检第 3 条已经保证 type 认得出来。
            //    留着是为了不在 switch 上吃 NPE —— 那会变成「系统异常」，
            //    而真正要改的是脚本 06 的品类定义
            throw invalid(item, "品类 schema 里的 type「" + item.getType() + "」不认识，请修正品类定义");
        }
        return switch (type) {
            case DECIMAL -> normalizeDecimal(item, rawValue);
            case INT -> normalizeInt(item, rawValue);
            case STRING -> normalizeString(item, rawValue);
            case ENUM -> normalizeEnum(item, rawValue);
            case DATE -> normalizeDate(item, rawValue);
            case GEO -> normalizeGeo(item, rawValue);
        };
    }

    /**
     * 🔴 {@code BigDecimal.valueOf(double)}，<b>永远不用</b> {@code new BigDecimal(double)}
     *
     * <p>后者把 double 的<b>二进制展开</b>原样搬进 BigDecimal：
     * {@code new BigDecimal(0.3)} 是 {@code 0.299999999999999988897769753748434595763683319091796875}。
     * 而 {@code range.min} 是从 JSON 用 {@code BigDecimal} 反序列化来的、值是精确的 {@code 0.3}，
     * 于是 {@code compareTo} 判它「小于下限」。
     * 这个 bug 的表现是「填了个明明在范围内的值却说不合法」，
     * 而且换个品类、换个边界值就不复现 —— 属于最难被报上来的一类。
     *
     * <p>{@code valueOf} 走的是 {@code Double.toString}，拿到的是最短十进制表示，
     * 也就是用户在屏幕上看见的那个数。
     */
    private BigDecimal normalizeDecimal(QlzgParamSchemaItem item, Object rawValue) {
        BigDecimal value = toBigDecimal(item, rawValue);
        RoundingMode rounding = roundingOf(item);
        // 🔴 scale 没声明时，按「存储实际会留几位」取：
        //    要进投影的项，MySQL 的 decimal(24,8) 会静默四舍五入到 8 位，
        //    所以这里也取 8 —— 让 attrs 与投影是同一个数，
        //    而不是「界面上一个值、规则判另一个」（见 QlzgSubjectIndexDO#ATTR_VALUE_NUM_MAX_SCALE）。
        //    不进投影的项没有这个约束，保持原样、不替用户做没声明过的舍入
        int scale = item.getScale() != null ? item.getScale()
                : (item.projectsIntoIndex() ? QlzgSubjectIndexDO.ATTR_VALUE_NUM_MAX_SCALE : value.scale());
        BigDecimal normalized = value.setScale(scale, rounding);
        validateRange(item, normalized);
        return normalized;
    }

    private Long normalizeInt(QlzgParamSchemaItem item, Object rawValue) {
        BigDecimal value = toBigDecimal(item, rawValue);
        // 🔴 用余数判整数，不用「强转 long 再转回来比」：后者对超出 long 范围的值
        //    会先溢出再比，于是 9223372036854775808 判成「是整数」
        if (value.remainder(BigDecimal.ONE).compareTo(BigDecimal.ZERO) != 0) {
            throw invalid(item, "要的是整数，收到的是 " + value.toPlainString());
        }
        long result;
        try {
            result = value.longValueExact();
        } catch (ArithmeticException ex) {
            throw invalid(item, "整数值 " + value.toPlainString() + " 超出 long 的范围");
        }
        validateRange(item, BigDecimal.valueOf(result));
        return result;
    }

    /**
     * 🔴 只容忍 {@code Integer} / {@code Long} 转字符串，<b>拒绝</b> {@code Double} / {@code Float}
     *
     * <p>{@code Double.toString(1.0E10)} 是 {@code "1.0E10"}，
     * {@code Double.toString(0.1 + 0.2)} 是 {@code "0.30000000000000004"}。
     * 把它们原样存进一个 STRING 属性，会得到一个「看起来是数、但没法比大小也没法展示」的值 ——
     * 而它在界面上显示成 {@code 1.0E10} 的时候，评估师会以为系统算错了。
     * 拒绝转换、让 schema 把这一项改成 DECIMAL，是唯一能暴露问题的处置。
     */
    private String normalizeString(QlzgParamSchemaItem item, Object rawValue) {
        String value;
        if (rawValue instanceof String s) {
            value = s.trim();
        } else if (rawValue instanceof Integer || rawValue instanceof Long || rawValue instanceof BigInteger) {
            value = rawValue.toString();
        } else {
            throw invalid(item, "要的是文本，收到的是 " + QlzgValueShapes.typeName(rawValue));
        }
        if (value.isEmpty()) {
            throw invalid(item, "不能是空字符串（要清空请传 null）");
        }
        // 🔴 只有 indexed=true 才在这里拦长度：不进投影的 STRING 存进 attrs 的 JSON 里，
        //    没有列宽限制。而进投影的那一列是 varchar(255)，超了会在 INSERT 时炸出
        //    "Data too long for column 'attr_value_str'" —— 那句话里既没有标的编号也没有属性名。
        //    在归一化时拦，报错才能带上「建筑面积」这个人看得懂的名字
        if (item.projectsIntoIndex() && value.length() > QlzgSubjectIndexDO.ATTR_VALUE_STR_MAX_LENGTH) {
            throw invalid(item, "长度 " + value.length() + " 超过投影列 qlzg_subject_index.attr_value_str 的 "
                    + QlzgSubjectIndexDO.ATTR_VALUE_STR_MAX_LENGTH + " 个字符，这一项在品类 schema 里选错了类型");
        }
        return value;
    }

    private String normalizeEnum(QlzgParamSchemaItem item, Object rawValue) {
        if (!(rawValue instanceof String s)) {
            throw invalid(item, "要从可选值里选一个，收到的是 " + QlzgValueShapes.typeName(rawValue));
        }
        String value = s.trim();
        List<String> options = item.getOptions();
        if (options == null || !options.contains(value)) {
            // 🔴 把可选值列进报错：枚举的合法取值是品类定义的一部分，
            //    前端下拉框是照着 schema 渲染的，两边不一致时（缓存、手工调接口）
            //    只有这句话能让用户知道该填什么
            throw invalid(item, "「" + value + "」不在可选值里，可选值：" + options);
        }
        return value;
    }

    /**
     * 🔴 归一化成 ISO 字符串 {@code "yyyy-MM-dd"}，<b>不是</b> {@code LocalDate}
     *
     * <p>{@code attrs} 走 {@code JacksonTypeHandler}，而那个 handler 用的是
     * <b>Spring 容器里的</b> ObjectMapper（{@code EnlevMybatisAutoConfiguration} 把它
     * {@code setObjectMapper} 进去的）：带 JavaTimeModule、关了 {@code WRITE_DATES_AS_TIMESTAMPS}。
     * 所以放一个 {@code LocalDate} 进去会写成 {@code "2026-10-30"}，
     * 而读回来 —— 目标类型是 {@code Map<String, Object>} —— 拿到的是<b>一个 String</b>。
     * 存 LocalDate、读 String，意味着「写进去的类型」和「读出来的类型」不是同一个，
     * 而任何 {@code instanceof LocalDate} 的判断在读的那一侧永远为假、且不报错。
     * 直接存字符串，两侧就一致了。
     *
     * <p>投影那一侧仍然用 {@link LocalDate}（{@code attr_value_date} 是 {@code date} 列），
     * 转换只发生在 {@link #fillValue} 里，且此时字符串已经保证是合法 ISO。
     */
    private String normalizeDate(QlzgParamSchemaItem item, Object rawValue) {
        if (rawValue instanceof LocalDate date) {
            return date.toString();
        }
        if (!(rawValue instanceof String s) || s.isBlank()) {
            throw invalid(item, "要的是日期（yyyy-MM-dd），收到的是 " + QlzgValueShapes.typeName(rawValue));
        }
        String value = s.trim();
        // 🔴 认哪些形状由 QlzgValueShapes#parseDateText 统一决定，与 ext_json 那一份共用同一张表。
        //    这里曾经只有 ISO 的两步解析，而 Element Plus 的 value-format 用空格分隔、不是 ISO 的 'T'，
        //    于是「前端日期时间控件常带时分秒」那一形状恰好是读不出来的那一个
        LocalDateTime parsed = QlzgValueShapes.parseDateText(value);
        if (parsed == null) {
            throw invalid(item, "「" + value + "」不是合法日期，要的是 yyyy-MM-dd");
        }
        return parsed.toLocalDate().toString();
    }

    /**
     * 经纬度。🔴 只认 {@code lng} / {@code lat} 两个键名，<b>不做别名兼容</b>
     *
     * <p>兼容 {@code longitude} / {@code latitude} / {@code lon} 看着是好意，
     * 但 R33 读的是 {@code attrs} 里的这个对象、走 MySQL 8 的 {@code ST_Distance_Sphere}，
     * 而它拼的是 {@code Point(lng, lat)} —— <b>顺序敏感</b>（经度在前）。
     * 多一个别名就多一种「前端传了 {@code lat} 在前」的可能，
     * 而经纬度写反的表现是「算出来的距离是一个很大的数」，不是报错：
     * {@code Point(39.9, 116.4)} 在地球上是合法的一点，只是不在北京。
     * 少一层兼容，就少一个静默错的地方。
     */
    @SuppressWarnings("unchecked")
    private Map<String, BigDecimal> normalizeGeo(QlzgParamSchemaItem item, Object rawValue) {
        if (!(rawValue instanceof Map)) {
            throw invalid(item, "要的是 {lng, lat}，收到的是 " + QlzgValueShapes.typeName(rawValue));
        }
        Map<String, Object> source = (Map<String, Object>) rawValue;
        BigDecimal lng = geoComponent(item, source, "lng", LNG_MIN, LNG_MAX);
        BigDecimal lat = geoComponent(item, source, "lat", LAT_MIN, LAT_MAX);
        Map<String, BigDecimal> result = new LinkedHashMap<>(4);
        result.put("lng", lng);
        result.put("lat", lat);
        return result;
    }

    private BigDecimal geoComponent(QlzgParamSchemaItem item, Map<String, Object> source,
                                    String name, BigDecimal min, BigDecimal max) {
        Object raw = source.get(name);
        if (raw == null) {
            throw invalid(item, "缺 " + name);
        }
        BigDecimal value;
        try {
            value = toBigDecimal(item, raw).setScale(GEO_SCALE, RoundingMode.HALF_UP);
        } catch (RuntimeException ex) {
            throw invalid(item, name + " 不是一个数：" + raw);
        }
        if (value.compareTo(min) < 0 || value.compareTo(max) > 0) {
            throw invalid(item, name + "=" + value.toPlainString() + " 超出 ["
                    + min.toPlainString() + ", " + max.toPlainString() + "]");
        }
        return value;
    }

    // ==================== 投影写入 ====================

    /**
     * 按类型把值填进三个标量列之一（另两列留 NULL）
     *
     * <p>🔴 {@code GEO} 走不到这里：{@code QlzgParamTypeEnum#GEO} 的
     * {@code projectable=false}，而 {@code parseParamSchema} 的自检第 9 条
     * 会在读 schema 的时候就拦下「GEO + indexed=true」。
     * 这里仍然不写 default 分支去兜它 —— 让它落到
     * {@code STRING} 之外的任何一列都是错的，
     * 而 §1.6 铁律 1「规则判定不得落在需要解析的字符串上」正是
     * 「把点塞进 {@code attr_value_str}」要防的事。
     */
    private void fillValue(QlzgSubjectIndexDO row, QlzgParamSchemaItem item, Object value) {
        switch (item.typeEnum()) {
            case STRING, ENUM -> row.setAttrValueStr((String) value);
            case DECIMAL -> row.setAttrValueNum((BigDecimal) value);
            case INT -> row.setAttrValueNum(BigDecimal.valueOf((Long) value));
            case DATE -> row.setAttrValueDate(LocalDate.parse((String) value));
            case GEO -> throw invalid(item, "GEO 类型不能进投影，请检查品类 schema 的 indexed 标记");
        }
    }

    // ==================== 公用小件 ====================

    private BigDecimal toBigDecimal(QlzgParamSchemaItem item, Object rawValue) {
        if (rawValue instanceof BigDecimal value) {
            return value;
        }
        if (rawValue instanceof BigInteger value) {
            return new BigDecimal(value);
        }
        if (rawValue instanceof Integer || rawValue instanceof Long) {
            return BigDecimal.valueOf(((Number) rawValue).longValue());
        }
        if (rawValue instanceof Double || rawValue instanceof Float) {
            double value = ((Number) rawValue).doubleValue();
            if (Double.isNaN(value) || Double.isInfinite(value)) {
                throw invalid(item, "不是一个有限的数：" + value);
            }
            return BigDecimal.valueOf(value);
        }
        if (rawValue instanceof Number value) {
            // 🔴 走 toString 而不是 doubleValue：byte / short 之外，
            //    这里兜的是任何未来出现的 Number 实现，而 toString 是它们唯一的十进制契约
            return new BigDecimal(value.toString());
        }
        if (rawValue instanceof String s) {
            String trimmed = s.trim();
            try {
                return new BigDecimal(trimmed);
            } catch (NumberFormatException ex) {
                throw invalid(item, "「" + trimmed + "」不是一个数");
            }
        }
        throw invalid(item, "要的是一个数，收到的是 " + QlzgValueShapes.typeName(rawValue));
    }

    private RoundingMode roundingOf(QlzgParamSchemaItem item) {
        String rounding = item.getRounding();
        if (rounding == null || rounding.isBlank()) {
            return RoundingMode.HALF_UP;
        }
        try {
            return RoundingMode.valueOf(rounding);
        } catch (IllegalArgumentException ex) {
            // 🔴 走不到这里（自检第 8 条已经拦过），但也绝不回退成默认值：
            //    schema 里写的 rounding 是给人看的承诺，静默换成 HALF_UP
            //    等于「声明了但没用」，而 D5 要求的是可复现，不是可猜测
            throw invalid(item, "品类 schema 里的 rounding「" + rounding + "」不认识，请修正品类定义");
        }
    }

    /**
     * 区间校验
     *
     * <p>🔴 用 {@code compareTo} 不用 {@code equals}：{@code BigDecimal} 的
     * {@code equals} 把 scale 也算进去，{@code 1.0} 不等于 {@code 1.00}。
     *
     * <p>🔴 单位是 {@code %} 时，报错里把区间<b>也</b>换算成百分数。
     * 脚本 06 的四个百分数项（{@code usable_area_ratio} / {@code capitalization_rate} /
     * {@code vacancy_rate} / {@code operating_expense_ratio}）存的都是<b>分数</b>：
     * {@code 0.075} 表示 7.5%，{@code range} 描述的也是这个分数（如 {@code [0.01, 0.30]}）。
     * 用户照着界面上的 {@code %} 提示填 7.5，会看到「超出 [0.01, 0.30]」——
     * 那句话是对的，但它没告诉用户该填什么，而用户的第一反应是「这系统校验太严」
     * 而不是「前端没换算」。见 {@link QlzgParamSchemaItem#storesFraction()}。
     */
    private void validateRange(QlzgParamSchemaItem item, BigDecimal value) {
        QlzgParamSchemaItem.Range range = item.getRange();
        if (range == null) {
            return;
        }
        BigDecimal min = range.getMin();
        BigDecimal max = range.getMax();
        boolean outOfRange = (min != null && value.compareTo(min) < 0)
                || (max != null && value.compareTo(max) > 0);
        if (!outOfRange) {
            return;
        }
        String bounds = "[" + plain(min) + ", " + plain(max) + "]";
        if (item.storesFraction()) {
            throw invalid(item, value.toPlainString() + " 超出 " + bounds + "。"
                    + "本项单位是 %，库里存的是分数（0.075 表示 7.5%），"
                    + "换算成百分数是 [" + percent(min) + ", " + percent(max) + "]");
        }
        throw invalid(item, value.toPlainString() + " 超出 " + bounds);
    }

    private static String plain(BigDecimal value) {
        return value != null ? value.toPlainString() : "不限";
    }

    private static String percent(BigDecimal value) {
        return value != null
                ? value.multiply(HUNDRED).stripTrailingZeros().toPlainString() + "%"
                : "不限";
    }

    private static QlzgParamSchemaItem findItem(List<QlzgParamSchemaItem> schema, String key) {
        for (QlzgParamSchemaItem item : schema) {
            if (item.getKey().equals(key)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 报错里的属性名用「显示名（key）」
     *
     * <p>🔴 两个都要：只显示名的话，开发拿到截图对不上 schema 里的 key；
     * 只显示 key 的话，评估师看到 {@code usable_area_ratio} 不知道说的是哪一栏。
     */
    private static RuntimeException invalid(QlzgParamSchemaItem item, String detail) {
        String label = item.getLabel();
        String name = label != null && !label.isBlank() ? label + "（" + item.getKey() + "）" : item.getKey();
        return exception(SUBJECT_ATTR_INVALID, name, detail);
    }

}
