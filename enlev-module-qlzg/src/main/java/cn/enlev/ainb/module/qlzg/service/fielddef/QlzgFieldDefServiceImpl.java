package cn.enlev.ainb.module.qlzg.service.fielddef;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.infra.framework.formdesign.core.contract.WidgetContract;
import cn.enlev.ainb.module.infra.framework.formdesign.core.contract.WidgetContractRegistry;
import cn.enlev.ainb.module.infra.framework.formdesign.core.logic.LogicRule;
import cn.enlev.ainb.module.infra.framework.formdesign.core.validation.CrossFieldRule;
import cn.enlev.ainb.module.qlzg.controller.admin.fielddef.vo.QlzgFieldDefSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.fielddef.QlzgFieldDefDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.fielddef.QlzgFieldDefMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgEntityTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgFieldSceneEnum;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.*;

/**
 * 机构自定义扩展字段定义 Service 实现
 *
 * <h3>🔴 写路径一律用 {@code LambdaUpdateWrapper} 指定列，不用 {@code updateById(DO)}</h3>
 * 两个理由，一个是纪律、一个是能力：
 * <ul>
 *   <li><b>纪律</b>：本表有三列<b>永远不该出现在 UPDATE 的 SET 里</b> ——
 *       {@code field_key}、{@code entity_type}、{@code rule_visible}。
 *       {@code updateById(DO)} 会把它们一起带上，于是「不该改的列不被改」就退化成
 *       「靠调用方记得别 set」—— 与 {@code QlzgCategoryDO} 那条「只允许指定列更新」同源。</li>
 *   <li><b>能力</b>：{@code options_json} / {@code validate_json} 必须<b>能被清空</b>
 *       （机构删掉一条校验规则是正常操作）。而 MP 的默认字段策略是 {@code NOT_NULL}，
 *       DO 上为 null 的字段根本不出现在 SET 清单里，{@code updateById} 写不出 SQL NULL ——
 *       表现是「规则删了、界面也空了、库里还在，下一次提交照样按旧规则拦」，
 *       与 {@code QlzgClientServiceImpl} 清空身份证号撞的是同一堵墙。</li>
 * </ul>
 *
 * <h3>🔴 控件的「族」判据取自契约，不硬编码一张族表</h3>
 * 见 {@link #validateWidgetFamily}。硬编码的话会与 {@code form-widget-contracts.json} 漂移，
 * 而漂移的两个方向都静默：「明明同族却被拒」让用户以为功能坏了，
 * 「换了族却放过」让历史数据里的值类型对不上 —— 后者更坏，
 * 因为它要到详情页渲染那一刻才炸，而那时离配置已经过了几个月。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgFieldDefServiceImpl implements QlzgFieldDefService {

    @Resource
    private QlzgFieldDefMapper fieldDefMapper;

    @Resource
    private WidgetContractRegistry widgetContractRegistry;

    /**
     * 🔴 两个入参都在<b>这里</b>校验，不在 Controller 里
     *
     * <p>本方法的调用方除了 Controller 还有 {@code QlzgExtFieldValidator}（I29-b）与
     * 导出取列（I29-d），它们传的都是宿主自己那个常量。校验放在 Service 里，
     * 于是「某个宿主把 {@code entityType} 写错了」会在<b>第一次调用</b>时报
     * {@code FIELD_DEF_ENTITY_TYPE_INVALID}，而不是静默返回一个空清单 ——
     * 后者的表现是「这个页面的扩展字段整块没了」，而日志里一行都没有。
     */
    @Override
    public List<QlzgFieldDefDO> getVisibleFieldDefList(String entityType, String scene) {
        validateEntityType(entityType);
        validateScene(scene);
        return fieldDefMapper.selectVisibleList(TenantContextHolder.getRequiredTenantId(), entityType, scene);
    }

    @Override
    public Map<String, QlzgFieldDefDO> getFieldDefMap(String entityType) {
        return indexByFieldKey(getVisibleFieldDefList(entityType, null), false);
    }

    @Override
    public Map<String, QlzgFieldDefDO> getEnabledFieldDefMap(String entityType) {
        return indexByFieldKey(getVisibleFieldDefList(entityType, null), true);
    }

    /**
     * 按 {@code field_key} 建索引，顺序沿用入参的 {@code sort asc, id asc}
     *
     * @param onlyUsable true 时跳过停用的行
     */
    private static Map<String, QlzgFieldDefDO> indexByFieldKey(List<QlzgFieldDefDO> list, boolean onlyUsable) {
        Map<String, QlzgFieldDefDO> result = new LinkedHashMap<>();
        for (QlzgFieldDefDO fieldDef : list) {
            if (onlyUsable && !fieldDef.usable()) {
                continue;
            }
            QlzgFieldDefDO existing = result.get(fieldDef.getFieldKey());
            // 🔴 同名时平台预置优先，与 QlzgFieldDefMapper#selectVisibleByKey 同口径。
            //    创建时会拦住机构建一个与平台同名的 key，所以这一支看着像防御性代码 ——
            //    但它不是：平台预置行是 tenant_id = 0 的形状，将来真要种一批预置字段时
            //    （QlzgFieldDefDO 的类注释记着为什么现在一行都不种），
            //    灌进一个已经被某机构占用过的 key，那家机构的自建行就还在库里。
            //    此时若让自建行赢，「这个 key 是什么字段」取决于遍历顺序，
            //    而两处配置单看都合法。
            if (existing == null || (fieldDef.platformPreset() && !existing.platformPreset())) {
                result.put(fieldDef.getFieldKey(), fieldDef);
            }
        }
        return result;
    }

    @Override
    public QlzgFieldDefDO getFieldDef(Long id) {
        return fieldDefMapper.selectById(id);
    }

    @Override
    public QlzgFieldDefDO validateFieldDefExists(Long id) {
        QlzgFieldDefDO fieldDef = fieldDefMapper.selectById(id);
        if (fieldDef == null) {
            throw exception(FIELD_DEF_NOT_EXISTS);
        }
        return fieldDef;
    }

    @Override
    public Long createFieldDef(QlzgFieldDefSaveReqVO reqVO) {
        validateEntityType(reqVO.getEntityType());
        validateFieldKey(reqVO.getFieldKey());
        // 🔴 判重紧跟在格式校验之后：key 本身就用不了时，先说这件事，
        //    而不是先报一条引用了这个 key 的校验规则哪里不对
        validateKeyNotUsed(reqVO.getEntityType(), reqVO.getFieldKey());
        validateWidgetType(reqVO.getWidgetType());
        validateScene(reqVO.getScene());
        validateValidateRule(reqVO.getValidateRule(), reqVO.getEntityType(),
                reqVO.getFieldKey(), reqVO.getFieldLabel());

        QlzgFieldDefDO fieldDef = new QlzgFieldDefDO();
        fieldDef.setEntityType(reqVO.getEntityType());
        fieldDef.setFieldKey(reqVO.getFieldKey().trim());
        fieldDef.setFieldLabel(reqVO.getFieldLabel());
        fieldDef.setWidgetType(reqVO.getWidgetType());
        fieldDef.setRequired(Boolean.TRUE.equals(reqVO.getRequired()));
        fieldDef.setOptionsJson(toJsonOrNull(reqVO.getOptions()));
        fieldDef.setValidateJson(toJsonOrNull(reqVO.getValidateRule()));
        fieldDef.setSort(reqVO.getSort() != null ? reqVO.getSort() : nextSort(reqVO.getEntityType()));
        fieldDef.setScene(resolveScene(reqVO.getScene(), QlzgFieldSceneEnum.BOTH.getScene()));
        // 🔴 恒写 0，不看入参（VO 上也没有这一项）。理由见 QlzgFieldDefDO 的类注释第三条
        fieldDef.setRuleVisible(QlzgFieldDefDO.RULE_VISIBLE_NEVER);
        fieldDef.setExportable(Boolean.TRUE.equals(reqVO.getExportable()));
        fieldDef.setEnabled(reqVO.getEnabled() == null || reqVO.getEnabled());
        fieldDefMapper.insert(fieldDef);
        return fieldDef.getId();
    }

    @Override
    public void updateFieldDef(QlzgFieldDefSaveReqVO reqVO) {
        // 🔴 先跨租户探一次：平台预置行（tenant_id = 0）在普通 selectById 下查不到，
        //    于是会落 FIELD_DEF_NOT_EXISTS ——「明明列表里看得见，点编辑却说不存在」，
        //    而真实原因是「这是平台的字段，机构不能改」。那句话必须能把字段名说出来，
        //    所以要先拿到这一行
        QlzgFieldDefDO acrossTenants = fieldDefMapper.selectByIdAcrossTenants(reqVO.getId());
        if (acrossTenants != null && acrossTenants.platformPreset()) {
            throw exception(FIELD_DEF_PLATFORM_ROW_IMMUTABLE, acrossTenants.getFieldLabel(), "不能修改");
        }
        QlzgFieldDefDO existing = validateFieldDefExists(reqVO.getId());

        validateEntityType(reqVO.getEntityType());
        if (!Objects.equals(existing.getEntityType(), reqVO.getEntityType())) {
            throw exception(FIELD_DEF_ENTITY_TYPE_IMMUTABLE,
                    entityLabel(existing.getEntityType()), entityLabel(reqVO.getEntityType()));
        }
        validateFieldKey(reqVO.getFieldKey());
        if (!existing.getFieldKey().equals(reqVO.getFieldKey().trim())) {
            throw exception(FIELD_DEF_KEY_IMMUTABLE);
        }
        validateWidgetType(reqVO.getWidgetType());
        validateWidgetFamily(existing.getWidgetType(), reqVO.getWidgetType());
        validateScene(reqVO.getScene());
        validateValidateRule(reqVO.getValidateRule(), reqVO.getEntityType(),
                reqVO.getFieldKey(), reqVO.getFieldLabel());
        // 🔴 只在「本来启用、这一改要停用」时查引用：已经停着的字段再保存一次
        //    （改显示名、改排序）不该被这条拦住，否则它会永远改不动
        if (Boolean.FALSE.equals(reqVO.getEnabled()) && existing.usable()) {
            validateNotReferencedBySiblingRules(existing);
        }

        // 🔴 SET 清单里刻意没有 field_key / entity_type / rule_visible，
        //    而 eq(id) 之外租户拦截器还会补 tenant_id = 当前租户 —— 双保险
        fieldDefMapper.update(null, new LambdaUpdateWrapper<QlzgFieldDefDO>()
                .eq(QlzgFieldDefDO::getId, reqVO.getId())
                .set(QlzgFieldDefDO::getFieldLabel, reqVO.getFieldLabel())
                .set(QlzgFieldDefDO::getWidgetType, reqVO.getWidgetType())
                .set(QlzgFieldDefDO::getRequired, Boolean.TRUE.equals(reqVO.getRequired()))
                // 传 null / 空对象就是要清空，所以这里【必须】能写出 SQL NULL
                .set(QlzgFieldDefDO::getOptionsJson, toJsonOrNull(reqVO.getOptions()))
                .set(QlzgFieldDefDO::getValidateJson, toJsonOrNull(reqVO.getValidateRule()))
                .set(QlzgFieldDefDO::getSort,
                        reqVO.getSort() != null ? reqVO.getSort() : existing.getSort())
                .set(QlzgFieldDefDO::getScene, resolveScene(reqVO.getScene(), existing.getScene()))
                .set(QlzgFieldDefDO::getExportable, Boolean.TRUE.equals(reqVO.getExportable()))
                .set(QlzgFieldDefDO::getEnabled,
                        reqVO.getEnabled() != null ? reqVO.getEnabled() : existing.getEnabled()));
    }

    @Override
    public void updateFieldDefEnabled(Long id, boolean enabled) {
        QlzgFieldDefDO acrossTenants = fieldDefMapper.selectByIdAcrossTenants(id);
        if (acrossTenants != null && acrossTenants.platformPreset()) {
            throw exception(FIELD_DEF_PLATFORM_ROW_IMMUTABLE, acrossTenants.getFieldLabel(),
                    enabled ? "不能由机构启用" : "不能由机构停用");
        }
        QlzgFieldDefDO fieldDef = validateFieldDefExists(id);
        if (!enabled && fieldDef.usable()) {
            validateNotReferencedBySiblingRules(fieldDef);
        }
        fieldDefMapper.update(null, new LambdaUpdateWrapper<QlzgFieldDefDO>()
                .eq(QlzgFieldDefDO::getId, id)
                .set(QlzgFieldDefDO::getEnabled, enabled));
    }

    @Override
    public void deleteFieldDef(Long id) {
        // 🔴 不查存在性，一律拒绝。查了再拒会让「不存在」与「不许删」变成两个不同的回答，
        //    而调用方关心的是后者
        throw exception(FIELD_DEF_DELETE_FORBIDDEN);
    }

    // ==================== 校验 ====================

    private void validateEntityType(String entityType) {
        if (!QlzgEntityTypeEnum.isSupported(entityType)) {
            throw exception(FIELD_DEF_ENTITY_TYPE_INVALID, entityType);
        }
    }

    private void validateFieldKey(String fieldKey) {
        if (fieldKey == null || !QlzgFieldDefDO.FIELD_KEY_PATTERN.matcher(fieldKey.trim()).matches()) {
            throw exception(FIELD_DEF_KEY_INVALID, fieldKey);
        }
    }

    /**
     * 控件类型必须在契约里、被支持、是一个「字段」，<b>且它的值能落进 {@code ext_json}</b>
     *
     * <p>🔴 {@code isField()} 这一条挡掉的是布局与展示型控件（{@code card} / {@code divider} /
     * {@code htmlText} 等 22 个 {@code caps.field=false} 的）。它们<b>没有值</b>，
     * 放进扩展字段的后果是：字段管理页能配出来、宿主表单渲染出一个分隔线、
     * 提交时 {@code ext_json} 里没有对应的 key —— 而「必填」还勾着，
     * 于是这个项目<b>永远保存不了</b>，报错是「『分割线』为必填项」。
     *
     * <p>🔴 {@code group} 单独拦，因为它在契约里 {@code supported=true} 且 {@code caps.field=true}，
     * 靠上面两条查不出来。见 {@link QlzgEntityTypeEnum#MATERIAL} 的注释。
     *
     * <p>🔴 最后一道「能不能存」的判据放在 {@code QlzgExtFieldValidator#unsupportedReason}，
     * 而不是抄一份在这里：<b>写入校验器认不得的形状，定义层就不许配出来</b>。
     * 两处各写一份的后果是「配得出来、填不进去」—— 字段管理页保存成功，
     * 宿主表单提交时报一句「控件不能用作扩展字段」，而那时用户已经拿它建过几个项目了。
     */
    private void validateWidgetType(String widgetType) {
        WidgetContract widget = widgetContractRegistry.get(widgetType);
        if (widget == null || !widget.isSupported() || !widget.isField()) {
            throw exception(FIELD_DEF_WIDGET_UNSUPPORTED, widgetType);
        }
        if (widget.isSubTableStorage()) {
            throw exception(EXT_FIELD_USE_FORM_DESIGN);
        }
        String reason = QlzgExtFieldValidator.unsupportedReason(widgetContractRegistry, widgetType);
        if (reason != null) {
            throw exception(EXT_FIELD_WIDGET_NOT_STORABLE, widgetType, reason);
        }
    }

    /**
     * 改控件类型只允许<b>同族</b>
     *
     * <h3>🔴 族的判据是契约里的 {@code (valueType, storage)} 二元组，不是硬编码一张表</h3>
     * 二元组相同 ⟺ 已存数据的 JSON 形状仍然读得出来。
     * 实测这个判据复现了 §11.20.5 举的全部例子：
     * {@code input↔textarea}（string/scalar）✓、{@code inputNumber↔slider}（number/scalar）✓、
     * {@code select↔radio}（string/scalar）✓、{@code input→inputNumber} ✗、
     * {@code select→checkbox} ✗（scalar → delimited）。
     *
     * <h3>🔴 {@code storage=delimited} 在这里只是<b>族的判别位</b>，不是落库方式</h3>
     * 契约里的 {@code delimited} 说的是「form-design 把它拼成逗号串写进物理列」；
     * 而扩展字段的值落在 {@code ext_json} 里，是<b>原生 JSON 数组</b>，不拼串。
     * 别有人看到这条注释就去 {@code QlzgExtFieldValidator} 里把数组 join 成字符串 ——
     * 那会让「存进去 3 项、读回来 1 项」。
     */
    private void validateWidgetFamily(String fromType, String toType) {
        if (Objects.equals(fromType, toType)) {
            return;
        }
        WidgetContract from = widgetContractRegistry.get(fromType);
        WidgetContract to = widgetContractRegistry.get(toType);
        // from 为 null 说明库里存着一个契约已不认识的控件（契约回滚过），此时一律拒绝改动：
        // 判不出族就判不出兼容性，而放过一次的代价是历史数据静默失配
        if (from == null || to == null
                || !Objects.equals(from.getValueType(), to.getValueType())
                || !Objects.equals(from.getStorage(), to.getStorage())) {
            throw exception(FIELD_DEF_WIDGET_INCOMPATIBLE, fromType, toType);
        }
    }

    private void validateScene(String scene) {
        if (scene != null && QlzgFieldSceneEnum.of(scene) == null) {
            throw exception(FIELD_DEF_SCENE_INVALID, scene);
        }
    }

    /**
     * 校验规则的形状必须能落成 {@link CrossFieldRule} 且 {@code isUsable()}，
     * 且它引用的字段<b>都是同一宿主上的扩展字段</b>
     *
     * <p>🔴 <b>写入时严格、读出时降级</b>，两侧刻意不对称：
     * 这里拒收一条残缺的规则，是因为「配了但不生效」比「配不了」坏得多 ——
     * 一条没有 {@code message} 的规则在提交时会被跳过，界面上看着配了校验，
     * 实际什么也没拦。而读出时（{@code QlzgFieldDefController#parseQuietly}）
     * 拿不到就退回空对象并记 WARN，因为让一行坏数据把整张字段清单打不开，
     * 代价远大于「少显示一条规则」。
     *
     * <p>🔴 空 / null 是合法的，含义是「这个字段没有额外校验」，不是「校验规则为空字符串」。
     *
     * @param fieldKey 本字段自己的标识。🔴 也要算进「已知字段」里 ——
     *                 「本字段不能为空」这类规则引用的就是它自己，
     *                 而创建时它还没落库，查库查不到
     */
    private void validateValidateRule(Map<String, Object> validateRule, String entityType,
                                     String fieldKey, String fieldLabel) {
        if (validateRule == null || validateRule.isEmpty()) {
            return;
        }
        String json = JsonUtils.toJsonString(validateRule);
        CrossFieldRule rule;
        try {
            rule = JsonUtils.parseObject(json, CrossFieldRule.class);
        } catch (Exception ex) {
            throw exception(FIELD_DEF_VALIDATE_JSON_INVALID, fieldLabel,
                    StrUtil.maxLength(ex.getMessage(), 120));
        }
        if (rule == null || !rule.isUsable()) {
            throw exception(FIELD_DEF_VALIDATE_JSON_INVALID, fieldLabel,
                    "must 里没有条件项，或 message 为空");
        }

        Set<String> referenced = collectRuleReferences(rule);
        if (referenced.isEmpty()) {
            return;
        }
        Set<String> known = new LinkedHashSet<>(getEnabledFieldDefMap(entityType).keySet());
        known.add(fieldKey.trim());
        for (String ref : referenced) {
            if (!known.contains(ref)) {
                throw exception(FIELD_DEF_VALIDATE_REF_UNKNOWN, fieldLabel, ref);
            }
        }
    }

    /**
     * 🔴 停用之前先看有没有<b>兄弟字段</b>的校验规则引用着它
     *
     * <p>与 {@link #validateValidateRule} 是同一件事的两个方向：那边拦「配一条引用了
     * 不存在 / 已停用字段的规则」，这边拦「把一个正被引用着的字段停用掉」。
     * 只做一个方向的话，从另一个方向就能走到同一个坏状态里。
     *
     * <p>🔴 坏状态是<b>静默</b>的，这是必须拦下来而不是记一条 WARN 的全部理由：
     * 停用之后 {@code QlzgExtFieldValidator} 遍历的定义清单里没有它了，
     * 于是它的值既填不进去、也不出现在求值数据里；引用它的那条规则的断言
     * 拿到的操作数是空的，而 {@code FormValidationGuard} 对「操作数没填」的处置是
     * <b>整条跳过</b>（那是给「填一半的表单不该报错」设计的，在这里正好反噬）。
     * 结果是：字段管理页上那条规则还配着、宿主表单也还渲染着那个字段，
     * 而它<b>一次都不会再拦任何东西</b>。没有任何界面或日志会说这件事。
     *
     * <p>⚠️ 于是「停用」变成一个两步动作（先改掉引用它的规则，再停用它）。
     * 这是有意的：{@code deleteClient} 在名下还有项目时同样拒绝，
     * 而 {@code deleteFieldDef} 干脆一律拒绝 —— 本表的纪律就是
     * 「宁可让用户多点一次，也不留一个自己不会说话的坏状态」。
     *
     * <p>🔴 只在「本来是启用的」时候查：已经停着的字段再保存一次
     * （改显示名、改排序）不该被这条拦住，否则它从此改不动。
     */
    private void validateNotReferencedBySiblingRules(QlzgFieldDefDO fieldDef) {
        // 🔴 用「启用中」的清单而不是全量：已停用的兄弟自己那条规则也已经不生效了，
        //    拿它来拦人等于要求用户去修一条本来就是死的配置
        List<String> referrers = new ArrayList<>();
        for (QlzgFieldDefDO sibling : getEnabledFieldDefMap(fieldDef.getEntityType()).values()) {
            if (Objects.equals(sibling.getId(), fieldDef.getId())
                    || StrUtil.isBlank(sibling.getValidateJson())) {
                continue;
            }
            CrossFieldRule rule = JsonUtils.parseObjectQuietly(sibling.getValidateJson(), CrossFieldRule.class);
            if (rule == null) {
                // 坏配置：那一侧的 validateValidateRule 已经拦过，走到这里说明有人手工改过库。
                // 它本来就不会生效，不该拿它来拦住一次停用
                continue;
            }
            if (collectRuleReferences(rule).contains(fieldDef.getFieldKey())) {
                referrers.add("「" + sibling.getFieldLabel() + "」");
            }
        }
        if (!referrers.isEmpty()) {
            throw exception(FIELD_DEF_DISABLE_REFERENCED,
                    fieldDef.getFieldLabel(), String.join("、", referrers));
        }
    }

    /** 一条校验规则引用到的全部字段名（左值 + {@code valueType=FIELD} 时的右值） */
    private static Set<String> collectRuleReferences(CrossFieldRule rule) {
        Set<String> referenced = new LinkedHashSet<>();
        LogicRule.collectReferencedFields(rule.getWhen(), referenced);
        LogicRule.collectReferencedFields(rule.getMust(), referenced);
        return referenced;
    }

    /**
     * 🔴 判重的口径是「本平台预置 + 本机构自建」里有没有同名的，不是只查本机构
     *
     * <p>{@code uk_tenant_entity_key} 含 {@code tenant_id}，所以数据库<b>不会</b>拦住
     * 机构建一个与平台预置同名的 key。而 {@code selectVisibleByKey} 与
     * {@link #getEnabledFieldDefMap} 在同名时一律<b>平台优先</b>，
     * 于是机构那行<b>永远读不到</b> —— 配得出来、填不进去、也不报错。
     * 与其留一个静默无效的字段，不如在创建时就说明白。
     */
    private void validateKeyNotUsed(String entityType, String fieldKey) {
        QlzgFieldDefDO existing = fieldDefMapper.selectVisibleByKey(
                TenantContextHolder.getRequiredTenantId(), entityType, fieldKey.trim());
        if (existing != null) {
            throw exception(FIELD_DEF_KEY_DUPLICATE, fieldKey);
        }
    }

    /**
     * 新字段排在最后：现有可见行的最大 {@code sort} + 10
     *
     * <p>🔴 默认值不是 0。{@code selectVisibleList} 按 {@code sort asc, id asc} 排，
     * 默认 0 会让新字段<b>插到最前面</b>，而用户的心智模型是「我刚加的东西在末尾」。
     * 步长 10 是为了让后续能在两个字段之间插入而不必重排全部行。
     *
     * <p>⚠️ 这是一次「读全部可见行再取最大值」，不加锁：两个人同时建字段可能拿到同一个 sort。
     * 后果只是两行并列，而 {@code order by sort asc, id asc} 的次级键让它们仍然稳定有序 ——
     * 为配置表上的排序引一把分布式锁不值当。
     */
    private int nextSort(String entityType) {
        int max = 0;
        for (QlzgFieldDefDO fieldDef : getVisibleFieldDefList(entityType, null)) {
            if (fieldDef.getSort() != null && fieldDef.getSort() > max) {
                max = fieldDef.getSort();
            }
        }
        return max + 10;
    }

    private static String resolveScene(String requested, String fallback) {
        return requested != null ? requested : fallback;
    }

    /**
     * 报错文案里的实体类型用中文名
     *
     * <p>🔴 认不出的码<b>原样回显</b>，不退回一个泛化说法：
     * 库里存着一个枚举里没有的 {@code entity_type}（枚举被回滚过、或有人手工改了库）时，
     * 用户至少能拿着这串码去问，而不是看到一句「不支持从『未知』挪到『未知』」。
     */
    private static String entityLabel(String entityType) {
        QlzgEntityTypeEnum item = QlzgEntityTypeEnum.of(entityType);
        return item != null ? item.getDescription() : entityType;
    }

    /**
     * {@code null} 与空对象都变成 SQL {@code NULL}
     *
     * <p>🔴 空对象必须也变 NULL：留一个 {@code "{}"} 在库里，
     * 与 NULL 在语义上没有区别，却会让「这个字段配过东西吗」这个问题
     * 在两处得到不同答案（{@code != null} 判断为真、解析出来是空的）。
     */
    private static String toJsonOrNull(Map<String, Object> value) {
        return value == null || value.isEmpty() ? null : JsonUtils.toJsonString(value);
    }

}
