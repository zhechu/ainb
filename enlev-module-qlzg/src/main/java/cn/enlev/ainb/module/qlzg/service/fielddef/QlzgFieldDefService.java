package cn.enlev.ainb.module.qlzg.service.fielddef;

import cn.enlev.ainb.module.qlzg.controller.admin.fielddef.vo.QlzgFieldDefSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.fielddef.QlzgFieldDefDO;

import java.util.List;
import java.util.Map;

/**
 * 机构自定义扩展字段定义 Service —— {@code qlzg_field_def}
 *
 * <h3>🔴 本 Service 只管「定义」，不管「值」</h3>
 * 值落在宿主表的 {@code ext_json} 列上，读写与校验在 {@code QlzgExtFieldValidator}。
 * 两者刻意分开：定义是机构管理员在字段管理页上配的（低频、要留痕），
 * 值是评估师在项目 / 标的 / 委托方 / 资料表单上填的（高频、走宿主的 create/update）。
 * 合成一个 Service 会得到一个「改定义的方法里夹着校验值的逻辑」的类，
 * 而那一类混淆的表现是<b>权限点也跟着混</b>：
 * 「能改字段定义」与「能填项目」是两个完全不同的授权。
 *
 * <h3>🔴 刻意不提供物理删除</h3>
 * 见 {@link QlzgFieldDefDO#getEnabled()}：30 年档案里的报告可能引用了这个字段，
 * 删掉定义之后那些报告上的字段就成了「没有名字的值」。只提供停用。
 *
 * @author 走进新时代
 */
public interface QlzgFieldDefService {

    /**
     * 列出当前机构在某个宿主实体上可见的字段定义（平台预置 + 自建），按 {@code sort} 排
     *
     * <p>🔴 <b>含停用的行</b>。渲染表单的调用方必须自己按 {@link QlzgFieldDefDO#usable()} 过滤，
     * 而渲染详情的调用方<b>不能</b>过滤 —— 停用字段的历史值仍然要显示并标注「（已停用字段）」。
     * 两个需求都真实存在，所以这里不做取舍。
     *
     * @param entityType 宿主实体类型，见 {@code QlzgEntityTypeEnum}
     * @param scene      渲染场景（{@code FORM} / {@code DETAIL}）；传 {@code null} 表示不按场景过滤
     *                   （字段管理页要的就是 {@code null}）
     */
    List<QlzgFieldDefDO> getVisibleFieldDefList(String entityType, String scene);

    /**
     * 列出<b>全部</b>字段定义（含停用的），按 {@code field_key} 建索引
     *
     * <p>🔴 给 {@code QlzgExtFieldValidator} 的<b>写入</b>路径用。它需要停用行的原因是：
     * 五个宿主的写路径都是 {@code setExtJson(normalize(...))} —— 整列覆盖，
     * 而停用的字段不在表单里渲染、前端交上来的 payload 里没有它那个 key。
     * 只拿启用行的后果是「停用一个字段 = 下一次任何人编辑这一行就删掉它的历史值」，
     * 与 {@link QlzgFieldDefDO#usable()} 那条注释（「停用的行仍然要能查出来」）直接矛盾。
     *
     * <p>⚠️ 渲染表单的调用方<b>不要</b>用这个方法，用 {@link #getEnabledFieldDefMap}；
     *    渲染详情页的用 {@link #getVisibleFieldDefList}（要保序、要标注「已停用」）。
     */
    Map<String, QlzgFieldDefDO> getFieldDefMap(String entityType);

    /**
     * 列出启用的字段定义，按 {@code field_key} 建索引 —— 给复核规则的引用校验与导出取列用
     *
     * <p>🔴 返回 {@code Map} 而不是 {@code List}：校验器要按 key 查定义，
     * 而一次表单提交可能带十几个 key。让它自己 {@code stream().collect(toMap)} 的话，
     * 第二个调用方（导出取列）会再写一遍，两处的<b>冲突处理</b>就可能不一样 ——
     * 这里固定为「平台预置优先」（与 {@code QlzgFieldDefMapper#selectVisibleByKey} 同口径）。
     */
    Map<String, QlzgFieldDefDO> getEnabledFieldDefMap(String entityType);

    /**
     * 获得字段定义
     *
     * @return 不存在时返回 {@code null}
     */
    QlzgFieldDefDO getFieldDef(Long id);

    /**
     * 校验字段定义存在，不存在则抛 {@code FIELD_DEF_NOT_EXISTS}
     *
     * <p>🔴 平台预置行（{@code tenant_id = 0}）在这里会落 {@code FIELD_DEF_NOT_EXISTS} ——
     * 租户拦截器让当前机构根本查不到它。这是对的：机构不能改平台的那一份定义。
     * 但<b>不要</b>把这条路径当成「改平台字段」的报错文案，
     * 那个文案在 {@link #updateFieldDef} 里，走的是另一条跨租户探测。
     */
    QlzgFieldDefDO validateFieldDefExists(Long id);

    /**
     * 新建一个机构自建字段
     *
     * <p>🔴 {@code ruleVisible} <b>不从入参取</b>，一律写 0。
     * 让调用方能传这一列的话，「扩展字段不许被规则读」这条铁律就只剩下前端那道拦截，
     * 而一个 {@code curl} 就能绕过 —— 绕过之后的表现不是报错，
     * 是某条复核规则开始依赖一个机构随时可以改名的字段。
     *
     * @return 编号
     */
    Long createFieldDef(QlzgFieldDefSaveReqVO reqVO);

    /**
     * 更新字段定义
     *
     * <p>🔴 四件事在这里被拒绝，都是「不报错就会留下无法解释的历史」那一类：
     * <ul>
     *   <li>改 {@code entityType} → {@code FIELD_DEF_ENTITY_TYPE_IMMUTABLE}（值留在旧宿主表的 {@code ext_json} 里）</li>
     *   <li>改 {@code fieldKey} → {@code FIELD_DEF_KEY_IMMUTABLE}</li>
     *   <li>跨族改 {@code widgetType} → {@code FIELD_DEF_WIDGET_INCOMPATIBLE}</li>
     *   <li>改平台预置行 → {@code FIELD_DEF_PLATFORM_ROW_IMMUTABLE}</li>
     * </ul>
     *
     * <p>🔴 第五件：把 {@code enabled} 从 true 改成 false 而<b>有兄弟字段的校验规则引用着它</b>
     * → {@code FIELD_DEF_DISABLE_REFERENCED}，与 {@link #updateFieldDefEnabled} 同一条。
     */
    void updateFieldDef(QlzgFieldDefSaveReqVO reqVO);

    /**
     * 停用 / 启用字段定义（软开关，不物删）
     *
     * <p>🔴 停用之后：表单不再出现该控件；详情页<b>仍然显示历史值</b>并标注「（已停用字段）」；
     * Excel 导出<b>仍然带</b>这一列。三处口径不一致的话，表现是
     * 「机构停用了这个字段，导出来的表里却还有一列空值」—— 而它其实不是空的，是历史值。
     *
     * <p>🔴 停用<b>不是无条件的</b>：有兄弟字段的校验规则引用着它时抛
     * {@code FIELD_DEF_DISABLE_REFERENCED}，要求先把那些引用改掉。
     * 放过去的后果是那些规则<b>静默失效</b>（求值数据里再也没有这个键，
     * {@code FormValidationGuard} 的「操作数没填就整条跳过」把它吃掉），
     * 而字段管理页上它们看着还配着 —— 全文见实现里那个校验方法的注释。
     */
    void updateFieldDefEnabled(Long id, boolean enabled);

    /**
     * 🔴 一律抛 {@code FIELD_DEF_DELETE_FORBIDDEN}
     *
     * <p>存在这个方法只是为了让 {@code DELETE /qlzg/field-def/delete} 有一句<b>能读懂的</b>回答，
     * 而不是一个 404。前端不会渲染删除按钮；而一个直接调 API 的人拿到 404 时，
     * 无法区分「这个端点不存在」与「这个功能被刻意关掉了」——
     * 后者是需要读到理由的（I6 的退化形态纪律：关掉的功能要自己说清楚关掉了）。
     */
    void deleteFieldDef(Long id);

}
