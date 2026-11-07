package cn.enlev.ainb.module.qlzg.service.fielddef;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.common.util.servlet.ServletUtils;
import cn.enlev.ainb.module.infra.framework.formdesign.core.contract.WidgetContract;
import cn.enlev.ainb.module.infra.framework.formdesign.core.contract.WidgetContractRegistry;
import cn.enlev.ainb.module.infra.framework.formdesign.core.validation.CrossFieldRule;
import cn.enlev.ainb.module.infra.framework.formdesign.core.validation.FormValidationGuard;
import cn.enlev.ainb.module.qlzg.dal.dataobject.fielddef.QlzgFieldDefDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgEntityTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgFieldSceneEnum;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.EXT_FIELD_KEY_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.EXT_FIELD_VALUE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.EXT_FIELD_WIDGET_NOT_STORABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.FIELD_DEF_REQUIRED_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.FIELD_DEF_VALIDATE_FAILED;

/**
 * 机构自定义扩展字段的<b>写入校验与归一化</b>—— {@code ext_json} 唯一的入口
 *
 * <h3>🔴 它是 {@code QlzgSubjectAttrsProcessor} 的孪生，但<b>不是</b>同一件事</h3>
 * 两者都在回答「用户提交的这一坨 Map 能不能原样落库」，处置规则也刻意做成一致的
 * （遍历<b>定义</b>而不是入参、必填没填报错、多出来的键值非空才报错）。
 * 差别在于<b>归一化的依据</b>：
 * <ul>
 *   <li>{@code attrs} 由<b>品类 schema</b> 驱动，逐键声明 {@code scale} / {@code rounding} / {@code range}，
 *       因为它的值要进 {@code qlzg_subject_index} 投影、被 R01–R48 拿去做 SQL 比较，
 *       D5 要求「同输入两次跑结果 bit 级一致」。</li>
 *   <li>{@code ext_json} 由<b>控件契约</b>驱动，只有 {@code valueType} 一个维度，
 *       因为它的值<b>永远不进投影、永远不被规则读</b>（§11.20.4 铁律 1，
 *       由 I29-c 的启动期断言钉死）。没有比较，就不需要规范化到某个精度。</li>
 * </ul>
 * 「没填」的判定抽到 {@link QlzgValueShapes}，两侧共用 —— 那才是真正必须一致的一环，
 * 因为它直接决定<b>必填项报不报错</b>。
 *
 * <h3>🔴 日期<b>不</b>重排格式，这与 {@code attrs} 的 DATE 相反</h3>
 * {@code attrs} 的日期一律归一成 {@code yyyy-MM-dd}，因为投影列 {@code attr_value_date}
 * 是 MySQL 的 {@code date}，带时分秒会被<b>静默截断</b>。
 * {@code ext_json} 没有物理列，而控件的 {@code valueFormat} 是机构自己配的
 * （契约里 {@code datePicker} 的示例就是 {@code "YYYY-MM-DD HH:mm:ss"}）——
 * 这里若统一压成纯日期，等于把机构声明过的精度悄悄丢掉，
 * 而丢掉的表现是「填了 14:30，详情页显示 00:00」。所以只验合法性、原样存。
 *
 * <h3>🔴 输出<b>不含</b>值为 null 的键，但<b>可以是一个空 Map</b></h3>
 * 调用方据此区分两种语义，而这个区分只有它能做：
 * 入参 {@code ext == null} 是「本次不动这一块」（更新时不写这一列）；
 * 入参 {@code ext} 非 null 而归一化结果是空 Map，是「用户把扩展字段全清空了」——
 * 此时<b>必须</b>把 {@code {}} 写进去，否则旧值留在库里，
 * 表现是「明明清空了、保存也成功了，刷新之后又回来了」。
 *
 * <p>⚠️ 「全清空」清的是<b>能编辑的那一部分</b>。停用字段与没有定义的键是只读的，
 *    由 {@link #carryOverReadOnly} 从库里原样带回来，所以那一支的结果可能不是空 Map。
 *    这是刻意的：一次「清空」把 30 年档案里的留痕一起抹掉，比清不干净严重得多。
 *
 * <h3>🔴 返回值的 key 顺序<b>活不过一次落库</b>，与 {@code attrs} 同一件事</h3>
 * {@link #normalize} 输出 {@link LinkedHashMap}、按字段定义的 {@code sort asc, id asc} 排，
 * 写出去的 JSON 串也是这个序。但 {@code ext_json} 是 MySQL 的 {@code json} 列，
 * 而 MySQL 在存储时会<b>规范化并重新排序</b>对象的键 —— <b>先按键长、再按字节序</b>，
 * 与 {@code sort} 无关、也与送进去的顺序无关。实测（{@code SELECT CAST(... AS JSON)}）：
 * {@code {"zzz":1,"a":2,"mm":3,"appraisal_base_date":4,"risk_level":5}} 读回来是
 * {@code {"a":2,"mm":3,"zzz":1,"risk_level":5,"appraisal_base_date":4}}。
 *
 * <p>所以<b>任何展示顺序都必须在渲染时重新从字段定义取</b>，不能沿用 {@code ext} 的迭代顺序：
 * 沿用的话顺序取决于键名的<b>长度</b>，改一个 {@code field_key} 就会重排，
 * 表现是「详情页上扩展字段的行序和字段管理页里配的不一样」，没人会当成后端问题报。
 * 三个出口现在都不依赖它：详情页与表单由前端 {@code extFieldRule.ts#extFieldsFor} 按定义遍历、
 * 按 key 取值；导出由 {@code QlzgExtColumnExporter#resolveExportColumns} 直接拿
 * {@code getVisibleFieldDefList} 的返回序（那个序<b>不</b>经过 {@code ext_json}）。
 *
 * <p>⚠️ 别把这条当成「那就别用 LinkedHashMap 了」的理由：内存里的可预期顺序仍然有用
 *    （测试能断言、{@link #carryOverReadOnly} 的补位序也靠它），
 *    而 {@code json} 列换成 {@code text} 会一并失去 MySQL 对它的合法性校验。
 *    详见 {@code QlzgSubjectAttrsProcessor} 类注释里的同一条。
 *
 * @author 走进新时代
 */
@Component
@Slf4j
public class QlzgExtFieldValidator {

    /**
     * 单个字符串值的长度上限
     *
     * <p>🔴 这个数不是拍脑袋来的，是 <b>Excel 单元格的硬上限 32767</b>。
     * 导出（I29-d）把每个扩展字段的值放进一个单元格，超了 fastexcel 会抛异常 ——
     * 而那是<b>几个月后</b>的一次导出，离「谁往这个字段里粘了一本说明书」已经很远了。
     * 在写入时就拦，报错才落在那个真正该改的人手上。
     */
    public static final int VALUE_MAX_LENGTH = 32767;

    /**
     * 控件契约里能被扩展字段承载的 {@code valueType}
     *
     * <p>🔴 {@code file} 不在里面。文件类控件（{@code UploadFile} / {@code UploadImg} /
     * {@code UploadImgs} / {@code Signature}）的值是一个指向 {@code infra_file} 的引用，
     * 而那个引用需要 {@code biz_type} 绑定与计量登记才有意义 ——
     * 扩展字段两条都没有，于是存进去的是一份<b>对每个租户的账单都不可见、
     * 也删不掉</b>的孤儿字节。要挂附件请走资料登记（{@code qlzg_material}），
     * 那才是本平台里有溯源、有计量、有缺件检测的附件落点。
     */
    private static final Set<String> STORABLE_VALUE_TYPES =
            Set.of("string", "number", "boolean", "date", "array");

    /**
     * 能承载的 {@code storage}
     *
     * <p>🔴 {@code none}（{@code SystemValue}）不在里面：契约说它「不落库」，
     * 而扩展字段的定义就是「落进 {@code ext_json}」—— 两者直接矛盾。
     * 它的值（当前用户 / 当前时间）本来就是渲染时算出来的，存一份反而会在
     * 「三个月后回看这一行」时给出一个<b>过期的</b>当时值。
     *
     * <p>🔴 {@code subTable}（{@code group}）也不在，但那一支走
     * {@code EXT_FIELD_USE_FORM_DESIGN} 单独报，因为它的出路是「改用低代码表单设计器」，
     * 不是一句「不能存」。
     */
    private static final Set<String> STORABLE_STORAGES = Set.of("scalar", "delimited", "json");

    /**
     * 🔴 唯一一处硬编码的控件名，理由见 {@link #unsupportedReason}
     */
    private static final String PASSWORD_WIDGET = "password";

    @Resource
    private QlzgFieldDefService fieldDefService;

    @Resource
    private WidgetContractRegistry widgetContractRegistry;

    @Resource
    private FormValidationGuard validationGuard;

    /**
     * 这个控件能不能承载扩展字段的值
     *
     * @return 能承载返回 {@code null}；不能承载返回<b>一句人能看懂的理由</b>
     */
    public static String unsupportedReason(WidgetContractRegistry registry, String widgetType) {
        WidgetContract widget = registry.get(widgetType);
        // 走不到这里：QlzgFieldDefServiceImpl#validateWidgetType 先判 supported + caps.field
        if (widget == null) {
            return "控件契约里没有这个类型";
        }
        if (widget.isSubTableStorage()) {
            // 交给调用方报 EXT_FIELD_USE_FORM_DESIGN：它的出路是「改用低代码表单设计器」
            return null;
        }
        if (registry.isFileWidget(widgetType)) {
            return "它的值是文件引用，而扩展字段既没有 biz_type 绑定也没有计量登记，"
                    + "存进去会是一份对每个租户账单都不可见的孤儿字节。要挂附件请走资料登记";
        }
        if (registry.isRichTextWidget(widgetType)) {
            return "富文本存的是原始 HTML，而扩展字段在详情页与导出里都是原样渲染的。"
                    + "低代码表单那条路径有 RichContentGuard 清洗，扩展字段没有第二份清洗管线，"
                    + "而复制一份安全关键的清洗逻辑比直接拒绝更危险";
        }
        if (widget.isNoStorage()) {
            return "契约里它的 storage 是 none（不落库），而扩展字段的定义就是落进 ext_json；"
                    + "它的值是渲染时算出来的，存一份会得到一个过期的当时值";
        }
        if (!STORABLE_VALUE_TYPES.contains(widget.getValueType())) {
            return "契约里它的 valueType 是 " + widget.getValueType() + "，扩展字段存不了";
        }
        if (!STORABLE_STORAGES.contains(widget.getStorage())) {
            return "契约里它的 storage 是 " + widget.getStorage() + "，扩展字段存不了";
        }
        if (PASSWORD_WIDGET.equals(widgetType)) {
            return "密码控件的值按定义是机密，而 ext_json 会在详情页显示、会被导进 Excel，"
                    + "且 qlzg_field_def 没有脱敏列（低代码表单的脱敏管线只认 infra_form_design 的提交）";
        }
        return null;
    }

    /**
     * 按宿主上的扩展字段定义归一化一份 {@code ext}
     *
     * @param entityType 宿主实体类型，取 {@code QlzgEntityTypeEnum#getType()}
     * @param raw        前端传来的原始 ext，可为 null（这一行的扩展字段一个都没填）
     * @param stored     库里这一行<b>现有</b>的 ext，可为 null（新增，或那一列还是 NULL）。
     *                   🔴 它是停用字段与「没有定义的键」的唯一来源，理由见 {@link #carryOverReadOnly}
     * @return 归一化后的 ext，key 顺序与字段定义的 {@code sort} 一致
     *         （🔴 落库后 MySQL 会重排，见类注释「返回值的 key 顺序活不过一次落库」），
     *         <b>不含</b>值为 null 的键；
     *         <b>永不为 null</b>，没填任何一项时是空 Map（见类注释第三条）
     *
     * <p>⚠️ <b>副作用</b>：本次提交里「被丢弃的编辑」会经响应头
     * {@code X-Ext-Field-Ignored} 交出去，见 {@link #reportIgnoredEdits}。
     * 返回值本身<b>不</b>携带这份信息 —— 它是 Map，而 V5 §11.20.7 ① 要的是「回传给前端提示」。
     */
    public Map<String, Object> normalize(String entityType, Map<String, Object> raw, Map<String, Object> stored) {
        // 🔴 一次查询拿到全部定义（含停用），key 顺序已经是 sort asc, id asc。
        //    必须含停用：五个宿主的写路径都是整列覆盖，只拿启用行会删掉停用字段的历史值
        Map<String, QlzgFieldDefDO> defs = fieldDefService.getFieldDefMap(entityType);
        Map<String, Object> source = raw != null ? raw : Map.of();
        Map<String, Object> result = new LinkedHashMap<>(Math.max(defs.size() * 2, 4));
        Map<String, QlzgFieldDefDO> enabled = new LinkedHashMap<>();

        for (QlzgFieldDefDO def : defs.values()) {
            if (!def.usable()) {
                continue;
            }
            enabled.put(def.getFieldKey(), def);
            Object rawValue = source.get(def.getFieldKey());
            if (QlzgValueShapes.isAbsent(rawValue)) {
                if (isRequiredOnForm(def)) {
                    throw exception(FIELD_DEF_REQUIRED_MISSING, def.getFieldLabel());
                }
                continue;
            }
            result.put(def.getFieldKey(), normalizeOne(def, rawValue));
        }

        // 🔴 放在定义那一趟之后，让「必填没填」比「多了一个键」先报 ——
        //    前者是用户能改的，后者多半是前端的问题
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            // ⚠️ defs 含停用行，所以「往一个停用字段写值」走的是 continue 这一支：
            //    静默忽略、以库里那份为准。那是只读字段的正确处置 ——
            //    报错的话，任何把详情 payload 原样回传的调用方都会让这个宿主保存不了，
            //    而报错里的键在界面上根本找不到
            if (defs.containsKey(entry.getKey()) || QlzgValueShapes.isAbsent(entry.getValue())) {
                continue;
            }
            throw exception(EXT_FIELD_KEY_UNKNOWN, entry.getKey(), entityLabel(entityType));
        }

        // 🔴 跨字段校验放在最后：值都归一化完了才谈得上「几个字段之间的关系」，
        //    而且一个字段报「类型不对」时再报一条「A 必须大于 B」只会让人更困惑。
        //    只喂启用的那一份：规则的断言对象是用户<b>这次能改</b>的字段，
        //    拿一个停用字段的陈年值去触发断言，用户既看不懂也改不了
        validateCrossFieldRules(enabled, result);

        Map<String, Object> previous = stored != null ? stored : Map.of();
        carryOverReadOnly(entityType, defs, previous, result);
        reportIgnoredEdits(entityType, defs, source, result);
        return result;
    }

    /**
     * 把<b>只读</b>的那一部分值原样带进结果里
     *
     * <p>🔴 「只读」有<b>两种</b>，判据在 {@link #isReadOnlyOnWrite}：停用的字段，
     * 以及 {@code scene} 不覆盖 FORM 的字段（后者是补出来的漏洞，复现路径全在界面上）。
     * 下面这段讲的是第一种，第二种的理由写在那个方法上。
     *
     * <h3>🔴 为什么必须带，而不是让它跟着整列覆盖一起消失</h3>
     * 五个宿主的写路径都是 {@code setExtJson(normalize(...))} —— <b>整列覆盖</b>。
     * 而停用的字段不在表单里渲染，前端交上来的 payload 自然没有它那个 key。
     * 这个方法补上之前，本类只遍历启用的定义，于是「停用一个字段」的真实后果是
     * <b>下一次任何人编辑这一行，那个字段已存的历史值就被删掉了</b>。
     * 三处文档都承诺了相反的行为：{@link QlzgFieldDefDO#usable()} 的注释
     * （「停用的行仍然要能查出来（详情页显示历史值要用）」）、前端
     * {@code QlzgFieldDefVO.enabled} 的注释（「false 不代表可以删：详情页仍显示历史值并标注」），
     * 以及 {@code QlzgExtColumnExporter#resolveExportColumns}（<b>确实</b>还带着这一列）。
     * 最后那条让表现更难认：导出里列还在、值永远是「—」，
     * 而没人想得起是哪一次编辑把它删的 —— 30 年档案期里这句话没法向所长交代。
     *
     * <h3>库里压根没有定义的键同样带过来</h3>
     * 手工写进 JSON 的、或绕过接口删掉定义留下的。看不懂一个键不等于可以删它。
     * 这一支打 WARN：它是「有东西在我们的模型之外」的唯一信号。
     *
     * <h3>🔴 原样带，<b>不</b>重新归一化</h3>
     * 这份值是当初写入时归一化过的。再走一遍 {@link #normalizeOne} 可能失败 ——
     * 契约里那个控件后来被回滚了、或者机构改过选项清单，
     * 于是 {@code validateAgainstOptions} 现在不认这个码。
     * 后果是<b>宿主因为一个用户碰不到的字段而保存不了</b>，报错还指着那个字段。
     */
    private void carryOverReadOnly(String entityType, Map<String, QlzgFieldDefDO> defs,
                                   Map<String, Object> stored, Map<String, Object> result) {
        if (stored.isEmpty()) {
            return;
        }
        // 先按定义顺序带只读的行，保住「key 顺序与字段定义的 sort 一致」这条承诺
        for (QlzgFieldDefDO def : defs.values()) {
            if (!isReadOnlyOnWrite(def)) {
                continue;
            }
            // 🔴 调用方**显式给了值**时以它为准，不覆盖：那一份已经在上面主循环里
            //    走过 normalizeOne 了。这一支只有绕过界面的接口直调才走得到
            //    （详情页是 props.disabled 渲染的，压根不提交），
            //    但静默丢掉一个已经校验通过的值比留着它更坏
            if (result.containsKey(def.getFieldKey())) {
                continue;
            }
            Object old = stored.get(def.getFieldKey());
            if (!QlzgValueShapes.isAbsent(old)) {
                result.put(def.getFieldKey(), old);
            }
        }
        // 没有定义的键排在最后
        for (Map.Entry<String, Object> entry : stored.entrySet()) {
            if (defs.containsKey(entry.getKey()) || QlzgValueShapes.isAbsent(entry.getValue())) {
                continue;
            }
            log.warn("[carryOverReadOnly][宿主({}) 的 ext_json 里有一个没有字段定义的键({})，原样保留]",
                    entityType, entry.getKey());
            result.put(entry.getKey(), entry.getValue());
        }
    }

    /**
     * 把「本次提交里被丢弃的编辑」经响应头 {@code X-Ext-Field-Ignored} 交出去
     *
     * <h3>🔴 为什么必须有这一步：静默丢弃 = 用户以为自己存上了</h3>
     * 停用的字段不在表单里渲染，但它<b>仍然可能被提交上来</b> ——
     * V5 §11.20.7 ① 给的原话场景就是「机构停用了一个字段，而某个用户的浏览器还开着
     * 停用前的表单页」。此时 {@link #carryOverReadOnly} 会拿库里那份盖掉他刚填的，
     * 而保存返回成功、界面上一个提示都没有：他以为自己存上了，那份值<b>从来没进过库</b>。
     * 30 年档案期里「我明明填了」与「系统里没有」这两句话对不上，没法向所长交代。
     *
     * <p>V5 要的是「丢弃 + 回传 {@code droppedKeys} 让前端提示」，<b>丢弃那一半本来就是对的</b>
     * （报错会让什么都没做错的用户看到「保存失败」），这里补的是回传那一半。
     *
     * <h3>🔴 为什么走响应头，而不是改返回值 / 改响应体</h3>
     * {@code normalize} 的调用点是 <b>7 处、分布在 4 个宿主</b>的 create / update 里
     * （{@code QlzgClientServiceImpl}、{@code QlzgProjectServiceImpl}、
     * {@code QlzgSubjectServiceImpl}、{@code QlzgMaterialServiceImpl}），
     * 其中 5 处的返回类型今天是 {@code Long}（新建行的 id）。
     * 要把 droppedKeys 放进响应体，得给 4 个宿主的 RespVO 各加一个字段、再把 7 个调用点的
     * 返回类型一起改掉，前端跟着动。响应头只要前端<b>一处</b> axios 拦截器就覆盖全部宿主 ——
     * 与 {@code X-Export-Truncated} 那一族同一个取舍。
     * ⚠️ 所以这个头<b>必须</b>同时列进 {@code EnlevWebAutoConfiguration#EXPOSED_HEADERS}，
     * 否则它在浏览器里恒为 {@code undefined}、不报错也没有日志
     * （{@code ExposedHeadersGuardTest} 钉着，本仓已经栽过一次）。
     *
     * <h3>🔴 判据是「提交值 ≠ 库里值」，不是「凡停用键就报」</h3>
     * 只报<b>真的丢了东西</b>的那一次。理由：详情页把停用的字段以只读形式显示着，
     * 任何一个把详情 payload 原样回传的调用方（脚本、移动端另写的一份表单）都会带上这些 key，
     * 而值与库里那份<b>完全相同</b> —— 按「凡停用键就报」，那种调用方的<b>每一次保存</b>
     * 都会弹一句「有 N 个字段未保存」。
     * 🔴 一个在正常操作里恒弹的警告，会被下一个人连同它守的那条规则一起删掉。
     *
     * <h3>🔴 头值必须 URL 编码，且报的是 <b>label</b> 不是 key</h3>
     * HTTP 头是 ASCII：中文原样写进去会被按 ISO-8859-1 编一遍，前端拿到的是 mojibake。
     * 报 label 与 {@link #isRequiredOnForm} 抛错时的口径一致 ——
     * 用户在界面上看到的是「合同编号」，不是 {@code contract_no}。
     * ⚠️ {@code URLEncoder} 是<b>表单</b>编码，它把空格编成 {@code +}，
     * 而 {@code decodeURIComponent('+')} 还原出来是加号不是空格 ——
     * 所以这里把 {@code +} 换成 {@code %20}，让前端能直接 {@code decodeURIComponent}。
     *
     * <h3>⚠️ 没有请求上下文时只打 WARN，绝不抛</h3>
     * Excel 导入的异步线程、定时任务里同样会走到 {@code normalize}，
     * 那些场合「往响应上写点东西」压根不成立，而 {@link ServletUtils#getResponse()}
     * 与 {@code getRequest()} 是同一条纪律：拿不到就返回 null。
     * 但「有值被丢了」这件事仍然要留痕，所以那一支打 WARN。
     */
    private void reportIgnoredEdits(String entityType, Map<String, QlzgFieldDefDO> defs,
                                    Map<String, Object> source, Map<String, Object> result) {
        List<String> labels = new ArrayList<>();
        for (QlzgFieldDefDO def : defs.values()) {
            // 🔴 只有【停用】的字段走得到「提交了值、值却没进 result」这一支。
            //    isReadOnlyOnWrite 的第 ② 种（scene 不覆盖 FORM）在主循环里是照常归一化的，
            //    显式给了值就以它为准（理由写在那个方法上），谈不上丢弃
            if (def.usable()) {
                continue;
            }
            Object submitted = source.get(def.getFieldKey());
            if (QlzgValueShapes.isAbsent(submitted)) {
                continue;
            }
            // result 里这一份是 carryOverReadOnly 刚带回来的库里值；库里也没有时是 null
            if (sameValue(submitted, result.get(def.getFieldKey()))) {
                continue;
            }
            labels.add(def.getFieldLabel());
        }
        if (labels.isEmpty()) {
            return;
        }
        HttpServletResponse response = ServletUtils.getResponse();
        if (response == null) {
            log.warn("[reportIgnoredEdits][宿主({}) 提交了 {} 个停用字段的值，已按库里那份为准：{}"
                            + "（当前没有请求上下文，这份提示交不到前端）]",
                    entityType, labels.size(), labels);
            return;
        }
        List<String> encoded = new ArrayList<>(labels.size());
        for (String label : labels) {
            encoded.add(URLEncoder.encode(label, StandardCharsets.UTF_8).replace("+", "%20"));
        }
        // 🔴 头名刻意写成字面量、不收进常量：ExposedHeadersGuardTest 的正则只认字面量，
        //    收进常量之后那条守卫就【静默地】管不到这个头了（QlzgCalcSheetExporter 同一条纪律）
        response.setHeader("X-Ext-Field-Ignored", String.join(",", encoded));
        log.info("[reportIgnoredEdits][宿主({}) 有 {} 个停用字段的提交值被丢弃：{}]",
                entityType, labels.size(), labels);
    }

    /**
     * 「提交上来的这一份」与「库里那一份」是不是同一个值
     *
     * <p>🔴 刻意<b>不</b>把提交值再走一遍 {@link #normalizeOne} 来比：那一趟可能抛
     * （理由与 {@link #carryOverReadOnly} 第三条完全相同 —— 契约回滚过、选项清单改过），
     * 于是「补一句提示」反而会让宿主整个保存失败。这里只做不会失败的比较：
     * 文本比 trim 之后（{@link #normalizeString} 就是 trim 的），
     * 其余一律比 JSON 串（数字、布尔、日期、数组的落库形状都是原样存的，见各自的 normalizeXxx）。
     */
    private static boolean sameValue(Object submitted, Object stored) {
        if (stored == null) {
            return false;
        }
        if (submitted instanceof String s && stored instanceof String t) {
            return s.trim().equals(t.trim());
        }
        return JsonUtils.toJsonString(submitted).equals(JsonUtils.toJsonString(stored));
    }

    /**
     * 这个字段在<b>写路径上</b>是不是只读的
     *
     * <p>两种：① 停用的（{@code !usable()}）；② {@code scene} <b>不覆盖 FORM</b> 的。
     *
     * <h3>🔴 第 ② 种是补出来的漏洞，它当时已经能被界面上点出来</h3>
     * 一个 {@code scene=DETAIL} 的字段不在录入表单里渲染，而前端
     * {@code extFieldRule.ts#loadExtModel} 是<b>按 scene 过滤</b>建模型的
     * （{@code extFieldsFor(defs, scene)}），所以交上来的 payload <b>结构上不可能</b>带它那个 key。
     * 主循环对它的处置是「{@code isAbsent} → {@link #isRequiredOnForm} 为假 → {@code continue}」，
     * 于是 {@code result} 里没有它，整列覆盖就把库里那份删了。
     *
     * <p>⚠️ 复现路径<b>全在界面上</b>，不需要接口直调：建一个 {@code scene=BOTH} 的字段 →
     * 在项目上填个值 → 到字段管理页把「出现位置」从「表单与详情」改成「详情」→
     * 再打开那个项目的编辑弹窗、点确定（<b>哪怕一个字都没改</b>）→ 值没了，
     * 而提示是「修改成功」。30 年档案期里这与停用字段那条是同一类事故。
     *
     * <p>📌 判据与 {@link #isRequiredOnForm} <b>刻意同口径</b>：{@code scene} 认不出来时
     * 一律当「会在表单里出现」。那边是宁可拦下必填，这边是宁可<b>不</b>带过来
     * （当它可编辑）—— 两句都朝「按表单会渲染它」这一个假设走，
     * 否则会出现一个「既必填、又被当只读带过来」的自相矛盾的字段。
     * 而这一支只有手工改库才走得到。
     */
    private static boolean isReadOnlyOnWrite(QlzgFieldDefDO def) {
        if (!def.usable()) {
            return true;
        }
        QlzgFieldSceneEnum scene = QlzgFieldSceneEnum.of(def.getScene());
        return scene != null && !scene.covers(QlzgFieldSceneEnum.FORM.getScene());
    }

    // ==================== 定义层的判定 ====================

    /**
     * 「必填」只在字段<b>会在表单里出现</b>时才成立
     *
     * <p>🔴 少了 {@code scene} 这一半判据会得到一个<b>永远保存不了</b>的宿主：
     * 一个 {@code scene=DETAIL} 的字段在新增 / 编辑表单里压根不渲染，
     * 用户无从填起，而必填判定照样拦 —— 报错是「『XXX』为必填项，请补全」，
     * 界面上却找不到叫 XXX 的那一栏。
     *
     * <p>⚠️ 这也意味着「必填 + 只在详情显示」这个组合在配置上是<b>无效</b>的。
     * 字段管理页（I29-e）应当在那一格上给出提示，但服务端不能依赖它 ——
     * 判据必须落在这里，否则一次接口直调就能建出那样一行。
     */
    private static boolean isRequiredOnForm(QlzgFieldDefDO def) {
        if (!Boolean.TRUE.equals(def.getRequired())) {
            return false;
        }
        QlzgFieldSceneEnum scene = QlzgFieldSceneEnum.of(def.getScene());
        // scene 认不出来时按「会在表单里出现」处理：宁可拦下让用户去改定义，
        // 也不放过一个必填项 —— 而这一支只有手工改库才走得到
        return scene == null || scene.covers(QlzgFieldSceneEnum.FORM.getScene());
    }

    private static String entityLabel(String entityType) {
        QlzgEntityTypeEnum item = QlzgEntityTypeEnum.of(entityType);
        return item != null ? item.getDescription() : entityType;
    }

    // ==================== 单值归一化 ====================

    private Object normalizeOne(QlzgFieldDefDO def, Object rawValue) {
        WidgetContract widget = widgetContractRegistry.get(def.getWidgetType());
        if (widget == null) {
            // 契约回滚过、而定义还在库里。此时判不出值形状，
            // 一律拒绝写入：存一个没人认得形状的值，读出来时只会静默变成一串 JSON
            throw exception(EXT_FIELD_WIDGET_NOT_STORABLE, def.getWidgetType(), "控件契约里已经没有这个类型");
        }
        Object value = switch (widget.getValueType()) {
            case "string" -> normalizeString(def, rawValue);
            case "number" -> normalizeNumber(def, rawValue);
            case "boolean" -> normalizeBoolean(def, rawValue);
            case "date" -> normalizeDate(def, rawValue);
            case "array" -> normalizeArray(def, rawValue);
            default -> throw exception(EXT_FIELD_WIDGET_NOT_STORABLE, def.getWidgetType(),
                    "契约里它的 valueType 是 " + widget.getValueType() + "，扩展字段存不了");
        };
        validateAgainstOptions(def, value);
        return value;
    }

    /**
     * 🔴 只容忍 {@code Integer} / {@code Long} / {@code BigInteger} 转字符串，
     * <b>拒绝</b> {@code Double} / {@code Float} —— 与 {@code QlzgSubjectAttrsProcessor} 同一条纪律
     *
     * <p>{@code Double.toString(1.0E10)} 是 {@code "1.0E10"}：存进一个文本扩展字段之后，
     * 详情页显示 {@code 1.0E10}、导出的 Excel 里也是 {@code 1.0E10}，
     * 而机构会以为系统把它的编号算错了。拒绝转换才能暴露「这一项该配成数字控件」。
     */
    private Object normalizeString(QlzgFieldDefDO def, Object rawValue) {
        String value;
        if (rawValue instanceof String s) {
            value = s.trim();
        } else if (rawValue instanceof Integer || rawValue instanceof Long || rawValue instanceof BigInteger) {
            value = rawValue.toString();
        } else {
            throw invalid(def, "要的是文本，收到的是 " + QlzgValueShapes.typeName(rawValue));
        }
        if (value.length() > VALUE_MAX_LENGTH) {
            throw invalid(def, "长度 " + value.length() + " 超过 " + VALUE_MAX_LENGTH
                    + " 个字符（Excel 单元格的硬上限），导出的时候会炸");
        }
        return value;
    }

    private Object normalizeNumber(QlzgFieldDefDO def, Object rawValue) {
        // 🔴 不做 setScale：扩展字段的值不进投影、不参与 SQL 比较，
        //    替用户舍入只会凭空丢掉他填过的位数（见类注释第二条）
        if (rawValue instanceof Number) {
            return rawValue;
        }
        if (rawValue instanceof String s) {
            try {
                return new BigDecimal(s.trim());
            } catch (NumberFormatException ignored) {
                // 落到下面那句报错
            }
        }
        throw invalid(def, "要的是数字，收到的是 " + QlzgValueShapes.typeName(rawValue));
    }

    /**
     * 🔴 <b>不</b>把字符串 {@code "true"} / {@code "1"} 当布尔值
     *
     * <p>{@code switch} 控件产出的一定是真布尔值。收到字符串说明这一项的控件配错了
     * （配成了单行文本），而转换会把配错这件事藏起来 ——
     * 于是 {@code "1"} 与 {@code "0"} 都存进去了，详情页渲染成两个<b>一模一样</b>的开关状态。
     */
    private Object normalizeBoolean(QlzgFieldDefDO def, Object rawValue) {
        if (rawValue instanceof Boolean b) {
            return b;
        }
        throw invalid(def, "要的是布尔值，收到的是 " + QlzgValueShapes.typeName(rawValue));
    }

    /**
     * 只验合法性，<b>原样存</b>（见类注释第二条）
     *
     * <p>🔴 认哪些形状由 {@link QlzgValueShapes#parseDateText} 统一决定，
     * 与 {@code QlzgSubjectAttrsProcessor} 那一份共用同一张表。
     * 曾经这里只有 ISO 的两步解析，而 Element Plus 的 {@code value-format}
     * 常规写法是 {@code "YYYY-MM-DD HH:mm:ss"}（<b>空格</b>分隔，不是 ISO 的 {@code 'T'}）——
     * 机构把 {@code datePicker} 配成日期时间之后，这个宿主<b>每一次保存都失败</b>，
     * 报错却是「不是合法日期」，看着像用户不会填。
     */
    private Object normalizeDate(QlzgFieldDefDO def, Object rawValue) {
        if (!(rawValue instanceof String s)) {
            throw invalid(def, "要的是日期，收到的是 " + QlzgValueShapes.typeName(rawValue));
        }
        String value = s.trim();
        if (QlzgValueShapes.parseDateText(value) == null) {
            throw invalid(def, "「" + StrUtil.maxLength(value, 40) + "」不是合法日期");
        }
        return value;
    }

    /**
     * 数组。🔴 存的是<b>原生 JSON 数组</b>，不拼成逗号串
     *
     * <p>契约里 {@code checkbox} / {@code cascader} / {@code tree} 这类控件的
     * {@code storage=delimited}，说的是「form-design 把它拼成逗号串写进物理列」。
     * 扩展字段没有物理列，值落在 {@code ext_json} 里，所以拼串只会得到
     * 「存进去 3 项、读回来 1 项」—— 那一项还带着两个逗号。
     * {@code storage} 在扩展字段这一侧只用作<b>族的判别位</b>
     * （见 {@code QlzgFieldDefServiceImpl#validateWidgetFamily}）。
     *
     * <p>🔴 元素里<b>不允许再嵌数组</b>：那意味着控件配成了子表（{@code group}），
     * 而子表在定义层就被 {@code EXT_FIELD_USE_FORM_DESIGN} 拦掉了。
     * 放过嵌套数组的话，详情页的渲染器与导出取列都要多写一层递归，
     * 而那一层没有对应的配置入口 —— 只会被手工构造的请求走到。
     */
    private Object normalizeArray(QlzgFieldDefDO def, Object rawValue) {
        if (!(rawValue instanceof Iterable<?> iterable)) {
            throw invalid(def, "要的是多选（数组），收到的是 " + QlzgValueShapes.typeName(rawValue));
        }
        List<Object> result = new ArrayList<>();
        for (Object element : iterable) {
            if (QlzgValueShapes.isAbsent(element)) {
                throw invalid(def, "多选里有一项是空的");
            }
            if (element instanceof Iterable) {
                throw invalid(def, "多选里不能再嵌套一个数组（那要用低代码表单的子表）");
            }
            if (element instanceof String s) {
                String trimmed = s.trim();
                if (trimmed.length() > VALUE_MAX_LENGTH) {
                    throw invalid(def, "其中一项长度 " + trimmed.length() + " 超过 " + VALUE_MAX_LENGTH);
                }
                result.add(trimmed);
            } else {
                result.add(element);
            }
        }
        return result;
    }

    /**
     * 值必须在字段定义给出的可选值里
     *
     * <p>🔴 <b>递归</b>收集 {@code value}：{@code cascader} / {@code tree} 的选项是带
     * {@code children} 的树，而它们提交的值是一条路径上的若干个节点码 ——
     * 只收集顶层的话，任何二级选项都会被判成「不在可选值里」。
     *
     * <p>🔴 收不到任何 {@code value} 时<b>跳过</b>这一检查，不报错。
     * 那是 {@code DictSelect} / {@code RelationForm} / {@code RemotePicker} / {@code OrgPicker}
     * 的正常形状：它们的值域来自<b>远程数据源</b>（字典 / 另一张表单 / 组织架构），
     * 定义里压根没有静态清单。此时若在写入时去查一次远程源，
     * 「保存一个项目」就会因为「字典服务那一刻不可用」而失败 ——
     * 代价远大于放过一个不在清单里的码。
     */
    private void validateAgainstOptions(QlzgFieldDefDO def, Object value) {
        Set<String> allowed = optionValues(def);
        if (allowed.isEmpty()) {
            return;
        }
        if (value instanceof List<?> list) {
            for (Object element : list) {
                if (!allowed.contains(String.valueOf(element))) {
                    throw invalid(def, "「" + element + "」不在可选值里，可选值：" + allowed);
                }
            }
            return;
        }
        if (!allowed.contains(String.valueOf(value))) {
            throw invalid(def, "「" + value + "」不在可选值里，可选值：" + allowed);
        }
    }

    /**
     * 这个字段声明过的可选值集合
     *
     * <p>🔴 解析与递归都在 {@link QlzgFieldOptions} 里，导出侧的「码 → 标签」用的是同一份
     *    walker。两侧各写一份的话，漂的方向很具体：一边认级联/树的 {@code children}、
     *    另一边不认，于是二级选项在<b>保存时</b>被判成「不在可选值里」——
     *    而那句报错还会把可选值列表印出来，用户看着列表里有它、系统说没有。
     */
    private Set<String> optionValues(QlzgFieldDefDO def) {
        return QlzgFieldOptions.tableOf(def).values();
    }

    // ==================== 跨字段校验 ====================

    /**
     * 逐字段跑它自己的 {@code validate_json}
     *
     * <h3>🔴 复用 {@code FormValidationGuard#validate}，不自己写一遍求值</h3>
     * 那里已经处置好了三件在扩展字段这边同样成立的事：
     * {@code when} 为空视为恒真、断言里有还没填的操作数时<b>整条不检查</b>
     * （「填一半的表单不该报错」）、以及规则不可用时放过并记 WARN。
     * 第二条尤其不能重写：条件求值器对「空值参与比较」的定义是<b>不满足</b>，
     * 那是给联动规则设计的安全默认；到了校验这边语义正好反过来（不满足 = 拒绝提交），
     * 照搬求值器的结果会让「只填了开始日期」的用户被一条日期先后规则拦下。
     * 而它还有一个前端孪生（{@code FormValidation/crossField.ts}）与一份单测在守着。
     *
     * <h3>🔴 一次一个字段，不攒成一趟</h3>
     * 攒成一趟的话 {@code ValidationResult} 只给一串文案、给不出是哪个字段拦的，
     * 而 {@code FIELD_DEF_VALIDATE_FAILED} 的第一个占位符要的就是字段显示名。
     * 扩展字段是「给主表加几个机构自定义列」，数量是个位数，多几次序列化不值一提。
     *
     * <h3>🔴 求值数据<b>只有</b>归一化后的 ext，不含宿主的静态列</h3>
     * 这是 §11.20.4 铁律 1 的落点：规则读不到 {@code ext_json}，
     * {@code ext_json} 里的规则也读不到静态列。定义那一侧已经把
     * 「引用了非兄弟扩展字段」拦在 {@code FIELD_DEF_VALIDATE_REF_UNKNOWN} 上，
     * 这里再把数据面收窄一次 —— 两道防线各挡一个方向：
     * 前者防「配了一条永远判不出来的规则」，后者防「有人手工改库绕过了前者」。
     */
    private void validateCrossFieldRules(Map<String, QlzgFieldDefDO> defs, Map<String, Object> normalized) {
        if (normalized.isEmpty()) {
            // 一个值都没填：所有断言的操作数都是空的，按「填一半不该报错」一律跳过
            return;
        }
        for (QlzgFieldDefDO def : defs.values()) {
            if (StrUtil.isBlank(def.getValidateJson())) {
                continue;
            }
            CrossFieldRule rule = JsonUtils.parseObjectQuietly(def.getValidateJson(), CrossFieldRule.class);
            if (rule == null) {
                log.warn("[validateCrossFieldRules][字段定义({}) 的 validate_json 解析不出来，本次跳过它的校验]",
                        def.getFieldKey());
                continue;
            }
            String rulesJson = JsonUtils.toJsonString(List.of(rule));
            FormValidationGuard.ValidationResult result = validationGuard.validate(null, rulesJson, normalized);
            if (!result.isPassed()) {
                throw exception(FIELD_DEF_VALIDATE_FAILED, def.getFieldLabel(), result.toMessage());
            }
        }
    }

    /**
     * 报错里的字段名用「显示名（标识）」
     *
     * <p>🔴 两个都要：只显示名的话，开发拿到截图对不上 {@code ext_json} 里的 key；
     * 只显示标识的话，机构的人看到 {@code inner_risk_level} 不知道说的是哪一栏。
     * 与 {@code QlzgSubjectAttrsProcessor#invalid} 同一条口径。
     */
    private static RuntimeException invalid(QlzgFieldDefDO def, String detail) {
        return exception(EXT_FIELD_VALUE_INVALID, def.getFieldLabel() + "（" + def.getFieldKey() + "）", detail);
    }

}
